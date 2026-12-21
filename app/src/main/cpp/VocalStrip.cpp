// VocalStrip.cpp - реализация модулей вокального стрипа (см. VocalStrip.h). Без выделения памяти в process().
#include "Effects.h"     // сначала Effects.h: он подключает MultiFx.h -> VocalStrip.h после определения Effect
#include "VocalStrip.h"

namespace mdaw {
namespace vs {

static inline float sat(float x, float a, float b) { return x < a ? a : (x > b ? b : x); }

// ============================================================================================ AutoGain
void AutoGain::reset() {
    cur = tgt = 1.f; envSq = 0.f; trimDb = 0.f; calib = false; zone = Z_SILENT; levelDb = -120.f; sumSq = 0.0; active = 0; elapsed = 0; maxPeak = 0.f;
    aS = 1.f - std::exp(-1.f / (sr * 0.20f));    // плавный переход Trim ~200 мс
    aM = 1.f - std::exp(-1.f / (sr * 0.12f));    // баллистика индикатора ~120 мс
}
void AutoGain::setManual(float db) { calib = false; trimDb = sat(db, -24.f, 24.f); tgt = dbToLin(trimDb); }
void AutoGain::finish() {
    calib = false;
    if (active < (int)(sr * 0.25f) || maxPeak < 1e-5f) return;   // голоса не было - Trim не меняем
    const float rms = (float)std::sqrt(sumSq / (double)active), rmsDb = linToDb(rms), peakDb = linToDb(maxPeak);
    const float want = -16.f - rmsDb, byPeak = -4.5f - peakDb;   // цель -16 dBFS RMS, пики не выше -4.5 dBFS
    trimDb = sat(std::min(want, byPeak), -24.f, 24.f); tgt = dbToLin(trimDb);
}
void AutoGain::process(float* l, float* r, int n) {
    const int needActive = (int)(sr * 1.5f), maxWait = (int)(sr * 5.f);
    const float gate = dbToLin(-48.f);
    for (int i = 0; i < n; i++) {
        const float m = 0.5f * (l[i] + r[i]), a = std::fabs(m);
        if (calib) {
            ++elapsed;
            if (a > gate) { sumSq += (double)m * (double)m; ++active; if (a > maxPeak) maxPeak = a; }
            if (active >= needActive || elapsed >= maxWait) finish();
        }
        cur += aS * (tgt - cur);
        l[i] *= cur; r[i] *= cur;
        const float om = 0.5f * (l[i] + r[i]); envSq += aM * (om * om - envSq);
    }
    levelDb = linToDb(std::sqrt(std::max(0.f, envSq)));
    zone = levelDb < -48.f ? Z_SILENT : levelDb < -22.f ? Z_TOO_QUIET : levelDb <= -10.f ? Z_GOOD : Z_TOO_HOT;
}

// ============================================================================================ HPF
void Hpf4::process(float* l, float* r, int n, float hz) {
    if (hz != cur) {
        cur = hz; static const float q[2] = {0.54119610f, 1.30656296f};   // Butterworth 4-го порядка
        for (int s = 0; s < 2; s++) { f[s][0].set(BQ_HP, hz, q[s]); f[s][1].coefs(f[s][0]); }
    }
    for (int i = 0; i < n; i++) {
        float a = l[i], b = r[i];
        a = f[1][0].proc(f[0][0].proc(a)); b = f[1][1].proc(f[0][1].proc(b));
        l[i] = a; r[i] = b;
    }
}

// ============================================================================================ Pitch
void PitchCorrector::reset() {
    std::memset(in, 0, sizeof(in)); std::memset(acc, 0, sizeof(acc));
    wpos = 0; lastMark = -1; nMarks = 0; markHead = 0; nextSynth = 0.0; tick = 0;
    freq = per = avg = lr = desired = wet = conf = targetNote = 0.f; voiced = false; unvoicedTicks = 0;
}
int PitchCorrector::maskOf(int s) {
    static const int m[6] = {0xFFF, 0xAB5, 0x5AD, 0x295, 0x4A9, 0x4E9};   // Chromatic, Major, Minor, Pent Maj, Pent Min, Blues
    return m[s < 0 ? 0 : (s > 5 ? 5 : s)];
}
float PitchCorrector::quantize(float f, int root, int mask, float* noteOut) {
    const float midi = 69.f + 12.f * std::log2(f / 440.f);
    const int nearest = (int)std::lround(midi);
    int best = nearest; float bd = 1e9f;
    for (int o = -6; o <= 6; o++) {
        const int cand = nearest + o, pc = (((cand - root) % 12) + 12) % 12;
        if (mask & (1 << pc)) { const float d = std::fabs(midi - (float)cand); if (d < bd) { bd = d; best = cand; } }
    }
    if (noteOut) *noteOut = (float)best;
    return 440.f * std::pow(2.f, ((float)best - 69.f) / 12.f);
}
float PitchCorrector::yin() {
    const long long start = wpos - (YW + MAXTAU + 4);
    if (start < 0) return -1.f;
    for (int j = 0; j < YW + MAXTAU + 4; j++) scr[j] = in[(start + j) & M];
    float en = 0.f; for (int j = MAXTAU; j < MAXTAU + YW; j++) en += scr[j] * scr[j];
    if (en / (float)YW < 1e-6f) return -1.f;                       // тише ~ -60 dBFS RMS
    cmnd[0] = 1.f; float run = 0.f, gmin = 1e9f; int cand = -1, gmini = -1, last = MAXTAU;
    for (int tau = 1; tau <= MAXTAU; tau++) {
        float d = 0.f; const float* a = scr; const float* b = scr + tau;
        for (int j = 0; j < YW; j++) { const float x = a[j] - b[j]; d += x * x; }
        run += d; cmnd[tau] = run > 1e-12f ? d * (float)tau / run : 1.f;
        if (tau >= MINTAU) {
            if (cmnd[tau] < gmin) { gmin = cmnd[tau]; gmini = tau; }
            if (cand < 0) { if (cmnd[tau] < 0.15f) cand = tau; }
            else if (cmnd[tau] < cmnd[cand]) cand = tau;
            else { last = tau; break; }
        }
    }
    (void)last;
    if (cand < 0) { if (gmin < 0.28f) cand = gmini; else return -1.f; }
    conf = 1.f - cmnd[cand];
    float better = (float)cand;
    if (cand > 1 && cand < MAXTAU) {
        const float s0 = cmnd[cand - 1], s1 = cmnd[cand], s2 = cmnd[cand + 1], den = 2.f * (2.f * s1 - s2 - s0);
        if (std::fabs(den) > 1e-6f) better += (s2 - s0) / den;
    }
    const float f = (float)SR / better;
    return (f >= 80.f && f <= 1000.f) ? f : -1.f;
}
void PitchCorrector::tickAnalysis(int root, int mask, float amount, bool artificial) {
    const float f = yin();
    if (f > 0.f) {
        unvoicedTicks = 0; freq = f; per = (float)SR / f;
        if (!voiced) { voiced = true; lastMark = -1; nMarks = 0; markHead = 0; nextSynth = (double)(wpos - LAT) + 0.5 * per; avg = f; }
        if (avg <= 0.f || std::fabs(std::log2(f / avg)) > 0.06f) avg = f; else avg += 0.07f * (f - avg);
        float note = 0.f, lratio;
        if (artificial) { const float q = quantize(f, root, mask, &note); lratio = std::log2(q / f); }
        else { const float q = quantize(avg, root, mask, &note); lratio = std::log2(q / avg); }   // сохраняет естественный дрейф/вибрато
        lratio = sat(lratio * amount, -1.f, 1.f); targetNote = note;
        if (wet < 0.01f) lr = lratio;
        desired = lratio;
    } else if (voiced && ++unvoicedTicks >= 3) { voiced = false; freq = 0.f; lastMark = -1; nMarks = 0; }
}
void PitchCorrector::findMark() {
    auto pushMark = [&](long long m) { marks[markHead] = m; markHead = (markHead + 1) & (MAXMARK - 1); if (nMarks < MAXMARK) nMarks++; lastMark = m; };
    auto peak = [&](long long lo, long long hi) { long long bi = lo; float bv = -1e9f; for (long long k = lo; k <= hi; k++) { const float v = in[k & M]; if (v > bv) { bv = v; bi = k; } } return bi; };
    if (lastMark < 0) {
        const long long hi = wpos - 1 - (long long)(0.3f * per), lo = hi - (long long)per;
        if (lo < 0) return;
        pushMark(peak(lo, hi)); return;
    }
    if ((double)(wpos - 1 - lastMark) > 3.0 * per) { lastMark = -1; nMarks = 0; return; }
    const double exp0 = (double)lastMark + per;
    if ((double)(wpos - 1) < exp0 + 0.3 * per) return;
    pushMark(peak((long long)(exp0 - 0.3 * per), (long long)(exp0 + 0.3 * per)));
}
void PitchCorrector::spawnGrain(long long outT) {
    const float ratio = std::exp2(sat(lr, -1.f, 1.f)), S = per / ratio;
    long long best = -1; double bd = 1e18;
    for (int k = 0; k < nMarks; k++) {
        const long long m = marks[(markHead - 1 - k) & (MAXMARK - 1)]; const double d = std::fabs((double)m - nextSynth);
        if (d < bd) { bd = d; best = m; } else if ((double)m < nextSynth - 2.0 * per) break;
    }
    const int P = (int)(per + 0.5f);
    if (best >= 0 && bd <= per && best + P <= wpos - 1 && best - P >= wpos - N + 4) {
        const int len = 2 * P; const long long start = (long long)(nextSynth - (double)P); const float scale = S / per;
        const float dw = TWO_PI_F / (float)len;
        for (int k = 0; k < len; k++) {
            const long long o = start + k; if (o < outT) continue;
            acc[o & M] += in[(best - P + k) & M] * (0.5f - 0.5f * std::cos(dw * (float)k)) * scale;
        }
    }
    nextSynth += (double)S;
}
void PitchCorrector::passthrough(float*, int) {}
void PitchCorrector::process(float* x, int n, int root, int scaleIdx, float retune, float amount, bool artificial) {
    const int mask = maskOf(scaleIdx);
    const float rt = sat(retune, 0.f, 1.f), tauMs = 1.f + (1.f - rt) * (1.f - rt) * 200.f * (artificial ? 0.6f : 1.3f);
    const float alpha = 1.f - std::exp(-1.f / ((float)SR * tauMs * 0.001f));
    const bool wantWet = amount > 0.001f;
    for (int i = 0; i < n; i++) {
        in[wpos & M] = x[i]; ++wpos;
        if (++tick >= HOP) { tick = 0; tickAnalysis(root, mask, amount, artificial); }
        lr += alpha * (desired - lr);
        const long long outT = wpos - LAT;
        if (voiced && per > 0.f) {
            findMark();
            if (wantWet && nMarks >= 2) {
                if (nextSynth < (double)outT - 2.0 * per || nextSynth > (double)outT + 6.0 * per) nextSynth = (double)outT + 0.5 * per;
                while (nextSynth - (double)per <= (double)outT + 1.0) spawnGrain(outT);
            }
        }
        float dry = 0.f, w = 0.f;
        if (outT >= 0) { dry = in[outT & M]; w = acc[outT & M]; acc[outT & M] = 0.f; }
        const float target = (voiced && wantWet && nMarks >= 2) ? 1.f : 0.f;
        wet += (target - wet) * 0.003f;
        x[i] = dry + (w - dry) * wet;
    }
}

// ============================================================================================ Dynamics
void VoiceComp::process(float* l, float* r, int n, int voice, int character, float amount, float attMs, float relMs, float makeupDb) {
    const float hz = voice == 0 ? 90.f : 150.f;
    if (hz != scCur) { sc.set(BQ_HP, hz, 0.7071f); scCur = hz; }
    const bool trap = character == 1;
    amount = sat(amount, 0.f, 1.f);
    const float thr = -6.f - 28.f * amount, ratio = trap ? 3.f + 9.f * amount : 1.6f + 3.4f * amount, knee = trap ? 2.f : 9.f;
    const float att = std::max(0.05f, attMs * (trap ? 0.5f : 1.f) * (voice == 1 ? 0.85f : 1.f));
    const float aA = std::exp(-1.f / ((float)SR * att * 0.001f));
    const float aDet = std::exp(-1.f / ((float)SR * 0.00025f)), rDet = std::exp(-1.f / ((float)SR * 0.040f));
    const float slope = 1.f - 1.f / ratio; float maxGr = 0.f;
    for (int i = 0; i < n; i++) {
        const float a = std::fabs(sc.proc(0.5f * (l[i] + r[i])));
        env = a > env ? aDet * env + (1.f - aDet) * a : rDet * env + (1.f - rDet) * a;
        const float over = linToDb(env) - thr; float gr;
        if (over <= -0.5f * knee) gr = 0.f; else if (over >= 0.5f * knee) gr = over * slope;
        else { const float xk = over + 0.5f * knee; gr = slope * xk * xk / (2.f * knee); }
        if (gr > grSm) grSm = aA * grSm + (1.f - aA) * gr;
        else {   // Natural: программно-зависимый release (быстрее при малом GR)
            const float rel = trap ? relMs : relMs * (0.45f + 0.55f * std::min(1.f, grSm / 10.f));
            const float aR = std::exp(-1.f / ((float)SR * std::max(5.f, rel) * 0.001f)); grSm = aR * grSm + (1.f - aR) * gr;
        }
        if (grSm > maxGr) maxGr = grSm;
        const float g = dbToLin(makeupDb - grSm); l[i] *= g; r[i] *= g;
    }
    grDb = maxGr;
}
void DeEsser::process(float* l, float* r, int n, float amount, float hz) {
    if (hz != cur) { bp.set(BQ_BP, hz, 1.4f); bpA[0].coefs(bp); bpA[1].coefs(bp); cur = hz; }
    const float aA = std::exp(-1.f / ((float)SR * 0.00025f)), aR = std::exp(-1.f / ((float)SR * 0.025f));
    const float gA = std::exp(-1.f / ((float)SR * 0.001f)), gR = std::exp(-1.f / ((float)SR * 0.015f));
    float maxRed = 0.f;
    for (int i = 0; i < n; i++) {
        const float a = std::fabs(bp.proc(0.5f * (l[i] + r[i])));
        env = a > env ? aA * env + (1.f - aA) * a : aR * env + (1.f - aR) * a;
        const float red = sat(linToDb(env) + 32.f, 0.f, 20.f) * 0.7f * amount;
        const float tg = dbToLin(-red);
        gSm = tg < gSm ? gA * gSm + (1.f - gA) * tg : gR * gSm + (1.f - gR) * tg;
        if (red > maxRed) maxRed = red;
        const float k = 1.f - gSm;   // уменьшается только полоса сибилянтов
        l[i] -= bpA[0].proc(l[i]) * k; r[i] -= bpA[1].proc(r[i]) * k;
    }
    grDb = maxRed;
}

// ============================================================================================ Tone
void ToneEq::process(float* l, float* r, int n, int profile, float body, float focus, float air, bool rap) {
    body = sat(body, -1.f, 1.f); focus = sat(focus, -1.f, 1.f); air = sat(air, -1.f, 1.f);
    Biquad q[5];
    if (profile == 0) { q[0].set(BQ_PEAK, 200.f, 0.9f, body * 5.f); q[1].set(BQ_PEAK, 2800.f, 1.0f, focus * 4.5f); q[2].set(BQ_HSHELF, 11000.f, 0.7f, air * 6.f); }
    else { q[0].set(BQ_LSHELF, 160.f, 0.7f, body * 6.f); q[1].set(BQ_PEAK, 3200.f, 0.55f, focus * 3.5f); q[2].set(BQ_HSHELF, 8000.f, 0.6f, air * 5.f); }
    q[3].set(BQ_PEAK, 330.f, 1.2f, rap ? -2.f : 0.f); q[4].set(BQ_PEAK, 4500.f, 0.9f, rap ? 2.f : 0.f);   // Dynamic Rap Lead: меньше бубна, больше читаемости
    for (int c = 0; c < 2; c++) for (int s = 0; s < 5; s++) b[c][s].coefs(q[s]);
    for (int i = 0; i < n; i++) {
        float a = l[i], d = r[i];
        for (int s = 0; s < 5; s++) { a = b[0][s].proc(a); d = b[1][s].proc(d); }
        l[i] = a; r[i] = d;
    }
}

// ============================================================================================ Polish
void ResonanceSmoother::process(float* l, float* r, int n, int mode, float amount) {
    if (mode <= 0 || amount <= 0.001f) return;
    static const float BOOM[NB] = {160.f, 230.f, 320.f, 430.f, 560.f}, HARSH[NB] = {2100.f, 2700.f, 3400.f, 4200.f, 5100.f};
    const float* fq = mode == 1 ? BOOM : HARSH;
    if (mode != curMode) { for (int k = 0; k < NB; k++) b[k].det.set(BQ_BP, fq[k], 4.5f); curMode = mode; }
    const float att = std::exp(-1.f / ((float)SR * 0.008f)), rel = std::exp(-1.f / ((float)SR * 0.080f));
    for (int i = 0; i < n; i++) {
        const float m = 0.5f * (l[i] + r[i]), am = std::fabs(m);
        broad = am > broad ? att * broad + (1.f - att) * am : rel * broad + (1.f - rel) * am;
        const bool upd = (i & 15) == 0;
        float oL = l[i], oR = r[i];
        for (int k = 0; k < NB; k++) {
            Band& s = b[k]; const float ab = std::fabs(s.det.proc(m));
            s.env = ab > s.env ? att * s.env + (1.f - att) * ab : rel * s.env + (1.f - rel) * ab;
            if (upd) {
                const float ratio = (s.env + 1e-6f) / (broad * 0.32f + 1e-5f), ex = ratio > 1.f ? 20.f * std::log10(ratio) : 0.f;
                const float cut = -std::min(12.f, ex * amount * 1.4f);
                if (cut > -0.05f) { Biquad id; s.eq[0].coefs(id); s.eq[1].coefs(id); }
                else { Biquad t; t.set(BQ_PEAK, fq[k], 5.5f, cut); s.eq[0].coefs(t); s.eq[1].coefs(t); }
            }
            oL = s.eq[0].proc(oL); oR = s.eq[1].proc(oR);
        }
        l[i] = oL; r[i] = oR;
    }
}
void Exciter::process(float* l, float* r, int n, float amount, float hz) {
    if (amount <= 0.001f) return;
    if (hz != cur) { hp[0].set(BQ_HP, hz, 0.7071f); hp[1].coefs(hp[0]); post[0].set(BQ_HP, hz, 0.7071f); post[1].coefs(post[0]); cur = hz; }
    const float k = 6.f, bias = 0.25f, tb = std::tanh(bias), lin = k * (1.f - tb * tb);
    float* ch[2] = {l, r};
    for (int c = 0; c < 2; c++) for (int i = 0; i < n; i++) {
        const float h = hp[c].proc(ch[c][i]);
        const float harm = (std::tanh(k * h + bias) - tb - lin * h) / k;   // только нелинейная часть (гармоники), асимметрия даёт чётные
        ch[c][i] += amount * 2.f * post[c].proc(harm);
    }
}

// ============================================================================================ Creative
void Tube::process(float* l, float* r, int n, float drive) {
    if (drive <= 0.001f) return;
    const float g = 1.f + drive * 7.f, bias = 0.12f * drive, tb = std::tanh(bias), comp = 1.f / std::sqrt(g), wetAmt = std::min(1.f, drive * 3.f);
    float* ch[2] = {l, r};
    for (int c = 0; c < 2; c++) for (int i = 0; i < n; i++) {
        const float x = ch[c][i], y = (std::tanh(g * x + bias) - tb) * comp;
        const float dc = y - dcX[c] + 0.995f * dcY[c]; dcX[c] = y; dcY[c] = dc;   // DC-блок после асимметрии (2-я гармоника)
        ch[c][i] = x + (dc - x) * wetAmt;
    }
}
void StereoModulator::process(float* l, float* r, int n, int mode, float amount) {
    if (mode <= 0 || amount <= 0.001f) return;
    static const float baseD[2][4] = {{17.f, 29.f, 0.f, 0.f}, {11.f, 15.f, 19.f, 24.f}};
    static const float rate[4] = {0.31f, 0.43f, 0.27f, 0.37f};
    static const float pan[2][4] = {{-1.f, 1.f, 0.f, 0.f}, {-1.f, -0.35f, 0.35f, 1.f}};
    const int nv = mode == 1 ? 2 : 4, mi = mode == 1 ? 0 : 1; const float depth = (mode == 1 ? 1.2f : 1.8f) * 0.001f * (float)SR, gain = amount * (mode == 1 ? 0.8f : 0.45f);
    for (int i = 0; i < n; i++) {
        buf[w] = 0.5f * (l[i] + r[i]);
        float oL = 0.f, oR = 0.f;
        for (int v = 0; v < nv; v++) {
            ph[v] += rate[v] / (float)SR; if (ph[v] >= 1.f) ph[v] -= 1.f;
            const float d = baseD[mi][v] * 0.001f * (float)SR + depth * std::sin(TWO_PI_F * ph[v]);
            const int di = (int)d; const float f = d - (float)di;
            const float y = buf[(w - di) & DM] + f * (buf[(w - di - 1) & DM] - buf[(w - di) & DM]);
            const float p = pan[mi][v]; oL += y * std::sqrt(0.5f * (1.f - p)); oR += y * std::sqrt(0.5f * (1.f + p));
        }
        l[i] += oL * gain; r[i] += oR * gain; w = (w + 1) & DM;
    }
}

// ============================================================================================ Space
void StereoDelay::process(const float* inL, const float* inR, float* oL, float* oR, int n, float timeSamples, float fb, float width, bool pp) {
    timeSamples = sat(timeSamples, 16.f, (float)(DN - 4096)); fb = sat(fb, 0.f, 0.92f); width = sat(width, 0.f, 1.f);
    if (tSm < 0.f) tSm = timeSamples;
    const float k = 1.f - std::exp(-1.f / ((float)SR * 0.05f)), sw = 0.2f + 1.6f * width;
    for (int i = 0; i < n; i++) {
        tSm += (timeSamples - tSm) * k;
        const float dL = tSm, dR = pp ? tSm : tSm * (1.f + 0.05f * width);
        auto rd = [&](int c, float d) { const int di = (int)d; const float f = d - (float)di; const float a = buf[c][(w - di) & DM], b = buf[c][(w - di - 1) & DM]; return a + f * (b - a); };
        const float yL = rd(0, dL), yR = rd(1, dR);
        const float fL = lp[0].proc(hp[0].proc(yL)) * fb, fR = lp[1].proc(hp[1].proc(yR)) * fb;   // HPF 150 Гц + LPF 4.5 кГц в петле
        const float im = 0.5f * (inL[i] + inR[i]);
        if (pp) { buf[0][w] = im + fR; buf[1][w] = fL; } else { buf[0][w] = im + fL; buf[1][w] = im + fR; }
        const float m = 0.5f * (yL + yR), s = 0.5f * (yL - yR) * sw;
        oL[i] = m + s; oR[i] = m - s; w = (w + 1) & DM;
    }
}
void VocalReverb::reset() {
    id0.clear(); id1.clear(); id2.clear(); id3.clear(); maL.clear(); maR.clear(); dL1.clear(); dR1.clear(); aL2.clear(); aR2.clear(); dL2.clear(); dR2.clear();
    bw = dampL = dampR = tailL = tailR = lfo = sLfo = 0.f;
    std::memset(sBuf, 0, sizeof(sBuf)); std::memset(apZ, 0, sizeof(apZ)); sW[0] = sW[1] = 0; sDamp[0] = sDamp[1] = 0.f;
    sHp.reset(); sLp.reset(); sHp.set(BQ_HP, 280.f, 0.7071f); sLp.set(BQ_LP, 3800.f, 0.85f);
}
void VocalReverb::process(const float* inL, const float* inR, float* oL, float* oR, int n, int type, float decay, float damping) {
    decay = sat(decay, 0.1f, 0.94f); damping = sat(damping, 0.05f, 0.95f);
    if (type == 0) plate(inL, inR, oL, oR, n, decay, damping); else spring(inL, inR, oL, oR, n, decay, damping);
}
void VocalReverb::plate(const float* inL, const float* inR, float* oL, float* oR, int n, float decay, float damping) {
    const float s = (float)SR / 29761.f; auto L = [&](int v) { return (int)((float)v * s); };
    const int l0 = L(142), l1 = L(107), l2 = L(379), l3 = L(277), lmL = L(672), lmR = L(908), lD1 = L(4453), lD2 = L(4217), lA1 = L(1800), lA2 = L(2656), lE1 = L(3720), lE2 = L(3163);
    auto ap = [](auto& ln, int len, float g, float x) { const float d = ln.at(len - 1), v = x - g * d; ln.put(v); return d + g * v; };
    auto mod = [](auto& ln, float len, float g, float x) { const float d = ln.atF(len - 1.f), v = x - g * d; ln.put(v); return d + g * v; };
    const float lfoInc = TWO_PI_F * 0.8f / (float)SR, depth = 6.f, lpA = 1.f - damping;
    for (int i = 0; i < n; i++) {
        const float in = 0.5f * (inL[i] + inR[i]);
        bw += 0.7f * (in - bw);
        float x = ap(id0, l0, 0.75f, bw); x = ap(id1, l1, 0.75f, x); x = ap(id2, l2, 0.625f, x); x = ap(id3, l3, 0.625f, x);
        lfo += lfoInc; if (lfo > TWO_PI_F) lfo -= TWO_PI_F;
        const float sm = std::sin(lfo) * depth, cm = std::cos(lfo) * depth, pL = tailL, pR = tailR;
        float a = x + decay * pR;                       // левый танк
        a = mod(maL, (float)lmL + sm, -0.7f, a); dL1.put(a);
        float y = dL1.at(lD1 - 1); dampL += lpA * (y - dampL); y = ap(aL2, lA1, 0.5f, dampL * decay); dL2.put(y); tailL = dL2.at(lE1 - 1);
        float b = x + decay * pL;                       // правый танк
        b = mod(maR, (float)lmR + cm, -0.7f, b); dR1.put(b);
        float z = dR1.at(lD2 - 1); dampR += lpA * (z - dampR); z = ap(aR2, lA2, 0.5f, dampR * decay); dR2.put(z); tailR = dR2.at(lE2 - 1);
        const float yl = dR1.at(L(266)) + dR1.at(L(2974)) - aR2.at(L(1913)) + dR2.at(L(1996)) - dL1.at(L(1990)) - aL2.at(L(187)) - dL2.at(L(1066));
        const float yr = dL1.at(L(353)) + dL1.at(L(3627)) - aL2.at(L(1228)) + dL2.at(L(2673)) - dR1.at(L(2111)) - aR2.at(L(335)) - dR2.at(L(121));
        oL[i] = 0.5f * yl; oR[i] = 0.5f * yr;
    }
}
void VocalReverb::spring(const float* inL, const float* inR, float* oL, float* oR, int n, float decay, float damping) {
    const float len[2] = {0.043f * (float)SR, 0.051f * (float)SR}, chirp = 0.62f, fb = sat(decay * 0.88f, 0.1f, 0.86f), lpA = 0.12f + 0.75f * (1.f - damping), lfoInc = TWO_PI_F * 1.4f / (float)SR;
    for (int i = 0; i < n; i++) {
        const float band = sLp.proc(sHp.proc(0.5f * (inL[i] + inR[i])));
        sLfo += lfoInc; if (sLfo > TWO_PI_F) sLfo -= TWO_PI_F;
        const float md = std::sin(sLfo) * 3.f; float out[2];
        for (int c = 0; c < 2; c++) {
            const float d = len[c] + (c == 0 ? md : -md); const int di = (int)d; const float f = d - (float)di;
            const float a = sBuf[c][(sW[c] - di) & SM], b2 = sBuf[c][(sW[c] - di - 1) & SM];
            float disp = a + f * (b2 - a);
            for (int k = 0; k < DISP; k++) { const float y = chirp * disp + apZ[c][k]; apZ[c][k] = disp - chirp * y; disp = y; }   // дисперсия -> «щелчок» пружины
            sDamp[c] += lpA * (disp - sDamp[c]);
            sBuf[c][sW[c]] = std::tanh((band + fb * sDamp[c]) * 1.1f) * 0.9f; sW[c] = (sW[c] + 1) & SM;
            out[c] = sDamp[c];
        }
        oL[i] = 3.2f * (0.85f * out[0] + 0.25f * out[1]); oR[i] = 3.2f * (0.85f * out[1] + 0.25f * out[0]);   // пружина тише пластины: выравниваем уровень
    }
}

}  // namespace vs

// ============================================================================================ FxVocalStrip
using namespace vs;
FxVocalStrip::FxVocalStrip() { p[0] = 0.5f; p[1] = 1.f; applyDefaults(); reset(); }
void FxVocalStrip::applyDefaults() {
    std::memset(e, 0, sizeof(e));
    e[X_HPF_HZ] = 80.f; e[X_HPF_ON] = 1.f; e[X_ROOT] = 0.f; e[X_SCALE] = 1.f; e[X_RETUNE] = 0.5f; e[X_PAMT] = 1.f;
    e[X_COMP_ON] = 1.f; e[X_DAMT] = 0.4f; e[X_ATT] = 10.f; e[X_REL] = 120.f; e[X_MAKEUP] = 3.f; e[X_DEESS] = 0.3f; e[X_DEESS_HZ] = 7000.f;
    e[X_TONE_ON] = 1.f; e[X_FOCUS] = 0.2f; e[X_AIR] = 0.2f; e[X_EXC] = 0.1f; e[X_EXC_HZ] = 4000.f;
    e[X_DLY_MS] = 250.f; e[X_DLY_DIV] = 1.f; e[X_DLY_FB] = 0.3f; e[X_DLY_WIDTH] = 0.6f; e[X_REV_SEND] = 0.12f; e[X_REV_DECAY] = 0.55f; e[X_REV_DAMP] = 0.5f;
}
void FxVocalStrip::reset() {
    ag.reset(); hpf.reset(); pitch.reset(); comp.reset(); des.reset(); tone.reset(); smooth.reset(); exc.reset(); tube.reset(); mod.reset(); dly.reset(); rev.reset();
    e[M_IN_DB] = -120.f; e[M_ZONE] = 0.f; e[M_GR] = 0.f; e[M_CALIB] = 0.f; e[M_PITCH] = 0.f; e[M_NOTE] = 0.f; e[M_DEESS_GR] = 0.f; e[M_LATENCY] = 0.f;
}
void FxVocalStrip::setExt(int i, float val) {
    if (i < 0 || i >= 126 || !(val == val)) return;
    if (i == X_AUTOSET) { if (val > 0.5f) ag.trigger(); e[i] = 0.f; return; }
    if (i == X_TRIM) { ag.setManual(val); e[i] = ag.trimDb; return; }
    e[i] = val;
}
float FxVocalStrip::getExt(int i) const {
    if (i < 0 || i >= 136) return 0.f;
    if (i == X_TRIM) return ag.trimDb;
    if (i == M_CALIB) return ag.calib ? 1.f : 0.f;
    return e[i];
}
void FxVocalStrip::process(float* l, float* r, int n, const FxCtx& c) {
    const float outG = dbToLin((v(0) * 2.f - 1.f) * 12.f), mix = v(1);
    const bool hpfOn = e[X_HPF_ON] > 0.5f, pitchOn = e[X_PITCH_ON] > 0.5f, compOn = e[X_COMP_ON] > 0.5f, toneOn = e[X_TONE_ON] > 0.5f;
    const float dlyLevel = sat(e[X_DLY_LEVEL], 0.f, 1.f), d2r = sat(e[X_DLY_REV], 0.f, 1.f), send = sat(e[X_REV_SEND], 0.f, 1.f) * 0.8f;
    static const float DIVS[5] = {1.f, 0.5f, 0.75f, 0.25f, 0.125f};   // в долях: 1/4, 1/8, 1/8D, 1/16, 1/32
    const double bpm = c.bpm > 1.0 ? c.bpm : 120.0;
    const float dlySamples = e[X_DLY_SYNC] > 0.5f ? (float)(60.0 / bpm * (double)DIVS[(int)sat(e[X_DLY_DIV], 0.f, 4.f)] * (double)SR) : sat(e[X_DLY_MS], 1.f, 1000.f) * 0.001f * (float)SR;
    const bool dlyOn = dlyLevel > 0.001f, revOn = send > 0.001f || (dlyOn && d2r > 0.001f);
    float grMax = 0.f, dgrMax = 0.f;
    if (!pitchOn && pitchWasOn) pitch.reset();
    pitchWasOn = pitchOn;
    for (int off = 0; off < n; off += BLK) {
        const int cnt = std::min(BLK, n - off);
        float bl[BLK], br[BLK], zl[BLK], zr[BLK], xl[BLK], xr[BLK], ql[BLK], qr[BLK];
        std::memcpy(bl, l + off, sizeof(float) * cnt); std::memcpy(br, r + off, sizeof(float) * cnt);
        ag.process(bl, br, cnt);
        if (hpfOn) hpf.process(bl, br, cnt, sat(e[X_HPF_HZ], 20.f, 250.f));
        if (pitchOn) {
            for (int i = 0; i < cnt; i++) bl[i] = 0.5f * (bl[i] + br[i]);
            pitch.process(bl, cnt, (int)e[X_ROOT], (int)e[X_SCALE], e[X_RETUNE], sat(e[X_PAMT], 0.f, 1.f), e[X_PMODE] > 0.5f);
            std::memcpy(br, bl, sizeof(float) * cnt);
        }
        if (compOn) { comp.process(bl, br, cnt, (int)e[X_VOICE], (int)e[X_CHAR], e[X_DAMT], sat(e[X_ATT], 0.1f, 80.f), sat(e[X_REL], 20.f, 800.f), sat(e[X_MAKEUP], 0.f, 18.f)); grMax = std::max(grMax, comp.grDb); }
        if (e[X_DEESS] > 0.001f) { des.process(bl, br, cnt, sat(e[X_DEESS], 0.f, 1.f), sat(e[X_DEESS_HZ], 4500.f, 10000.f)); dgrMax = std::max(dgrMax, des.grDb); }
        if (toneOn) tone.process(bl, br, cnt, (int)e[X_PROFILE], e[X_BODY], e[X_FOCUS], e[X_AIR], e[X_RAP] > 0.5f);
        smooth.process(bl, br, cnt, (int)e[X_SMOOTH], sat(e[X_SMOOTH_AMT], 0.f, 1.f));
        exc.process(bl, br, cnt, sat(e[X_EXC], 0.f, 1.f), sat(e[X_EXC_HZ], 1200.f, 8000.f));
        tube.process(bl, br, cnt, sat(e[X_TUBE], 0.f, 1.f));
        mod.process(bl, br, cnt, (int)e[X_MOD], sat(e[X_MOD_AMT], 0.f, 1.f));
        // Space: эхо пишется в отдельный буфер и подмешивается в реверб
        if (dlyOn) { dly.process(bl, br, zl, zr, cnt, dlySamples, e[X_DLY_FB], e[X_DLY_WIDTH], e[X_DLY_PP] > 0.5f); for (int i = 0; i < cnt; i++) { zl[i] *= dlyLevel; zr[i] *= dlyLevel; } }
        else for (int i = 0; i < cnt; i++) zl[i] = zr[i] = 0.f;
        if (revOn) {
            for (int i = 0; i < cnt; i++) { xl[i] = bl[i] * send + zl[i] * d2r; xr[i] = br[i] * send + zr[i] * d2r; }
            rev.process(xl, xr, ql, qr, cnt, (int)e[X_REV_TYPE], e[X_REV_DECAY] * 0.9f + 0.05f, e[X_REV_DAMP]);
        } else for (int i = 0; i < cnt; i++) ql[i] = qr[i] = 0.f;
        for (int i = 0; i < cnt; i++) {
            const float oL = (bl[i] + zl[i] + ql[i]) * outG, oR = (br[i] + zr[i] + qr[i]) * outG;
            l[off + i] += (oL - l[off + i]) * mix; r[off + i] += (oR - r[off + i]) * mix;
        }
    }
    e[M_IN_DB] = ag.levelDb; e[M_ZONE] = (float)ag.zone; e[M_GR] = std::max(grMax, e[M_GR] * 0.9f); e[M_DEESS_GR] = std::max(dgrMax, e[M_DEESS_GR] * 0.9f);
    e[M_PITCH] = pitchOn && pitch.voiced ? pitch.freq : 0.f; e[M_NOTE] = pitchOn && pitch.voiced ? pitch.targetNote : 0.f; e[M_LATENCY] = pitchOn ? (float)PitchCorrector::LAT : 0.f;
    meter = e[M_GR];
}

}  // namespace mdaw
