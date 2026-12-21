// StageFx.h - три студийных эффекта дорожки: 19 Phase Disperser, 20 Morph Rack, 21 Beat Repeat.
// Реальное время: все буферы выделяются в конструкторе (поток UI, makeEffect), в process() нет new/malloc, мьютексов и системных вызовов.
// Расширенные параметры (ext, до 126 значений) сохраняются в сессии; индексы 126..135 - только чтение (индикаторы для UI).
#pragma once
#include "Effects.h"

namespace mdaw {

// ============================================================================================ 19 Phase Disperser
// p0 Amount (1..32 звена), p1 Frequency (20 Гц..20 кГц, лог), p2 Pinch/Q (0.1..10, лог), p3 Spread (-100..+100 %), p4 Mix.
// Каскад одинаковых all-pass биквадов 2-го порядка на канал: энергия сохраняется, а групповая задержка собирается у частоты Frequency.
struct FxDisperser : Effect {
    static constexpr int MAXN = 32;
    Biquad apL[MAXN], apR[MAXN];
    int nAct = 1; float fSm = -1.f, qSm = -1.f, spSm = 0.f, cF = -1.f, cQ = -1.f, cS = 9.f;
    FxDisperser() { p[0] = 0.3f; p[1] = 0.5f; p[2] = 0.35f; p[3] = 0.5f; p[4] = 1.f; }
    static int amountOf(float v) { return 1 + (int)(clampf(v, 0.f, 1.f) * 31.f + 0.5f); }
    static float freqOf(float v) { return expMap(v, 20.f, 20000.f); }
    static float qOf(float v) { return expMap(v, 0.1f, 10.f); }
    void reset() override { for (int i = 0; i < MAXN; i++) { apL[i].reset(); apR[i].reset(); } cF = -1.f; }
    void process(float* l, float* r, int n, const FxCtx&) override {
        const int na = amountOf(v(0)); const float f = freqOf(v(1)), q = qOf(v(2)), sp = v(3) * 2.f - 1.f, mix = v(4);
        if (fSm < 0.f) { fSm = f; qSm = q; spSm = sp; }
        const float k = 1.f - std::exp(-(float)n / (0.004f * SR));   // сглаживание параметров (~4 мс), без щелчков при автоматизации
        fSm += (f - fSm) * k; qSm += (q - qSm) * k; spSm += (sp - spSm) * k;
        if (na < nAct) for (int i = na; i < nAct; i++) { apL[i].reset(); apR[i].reset(); }
        nAct = na;
        if (std::fabs(fSm - cF) > cF * 4e-4f || std::fabs(qSm - cQ) > cQ * 4e-4f || std::fabs(spSm - cS) > 4e-4f) {
            cF = fSm; cQ = qSm; cS = spSm;
            Biquad a, b; a.set(BQ_AP, fSm * std::pow(2.f, spSm), qSm); b.set(BQ_AP, fSm * std::pow(2.f, -spSm), qSm);
            for (int i = 0; i < MAXN; i++) { apL[i].coefs(a); apR[i].coefs(b); }
        }
        for (int i = 0; i < n; i++) {
            float yl = l[i], yr = r[i];
            for (int k2 = 0; k2 < nAct; k2++) { yl = apL[k2].proc(yl); yr = apR[k2].proc(yr); }
            l[i] += (yl - l[i]) * mix; r[i] += (yr - r[i]) * mix;
        }
    }
};

// ============================================================================================ 21 Beat Repeat
// p0 Interval (1/4 Bar..4 Bars), p1 Offset (0..15/16 интервала), p2 Grid, p3 Variation (0..10), p4 Chance, p5 Gate (1/16 такта..4 такта),
// p6 Pitch (0..-24 пт), p7 Pitch Decay. ext: 0 Decay, 1 Mix Mode (0 Mix, 1 Insert, 2 Gate), 2 Filter (0.5 = выкл, ниже - LP, выше - HP),
// 3 Volume (0..1 -> 0..2x), 4 Mix, 5 Hold Repeat (0/1). Индикаторы: 126 активность, 127 прогресс сегмента, 128 номер повтора.
struct FxBeatRepeat : Effect {
    static constexpr int RING = 576000;      // 4 такта при 80 BPM (12 с) на канал
    static constexpr int SLICE_MAX = 192000; // 4 с
    std::vector<float> rL, rR, sL, sR;
    float e[136]; std::atomic<float> out[8];
    int wp = 0, sliceLen = 0, segLen = 0, segPos = 0, repIdx = 0, gridLen = 0; float rp = 0.f, rate = 1.f, gainRep = 1.f, origAmp = 1.f;
    double lastPhase = -1.0, seriesLeft = 0.0; bool active = false, ending = false, holdOn = false;
    Biquad flt[2]; float fltCur = -1.f; Rng rng;
    static constexpr float INTERVAL_B[5] = {1.f, 2.f, 4.f, 8.f, 16.f};
    static constexpr float GRID_B[8] = {2.f, 1.f, 0.5f, 1.f / 3.f, 0.25f, 1.f / 6.f, 0.125f, 0.0625f};
    static constexpr float GATE_B[7] = {0.25f, 0.5f, 1.f, 2.f, 4.f, 8.f, 16.f};
    FxBeatRepeat() : rL(RING, 0.f), rR(RING, 0.f), sL(SLICE_MAX, 0.f), sR(SLICE_MAX, 0.f) {
        p[0] = 0.4f; p[1] = 0.f; p[2] = 0.3f; p[3] = 0.f; p[4] = 1.f; p[5] = 0.3f; p[6] = 0.f; p[7] = 0.f;
        for (int i = 0; i < 136; i++) e[i] = 0.f;
        for (int i = 0; i < 8; i++) out[i].store(0.f);
        e[0] = 0.2f; e[1] = 0.f; e[2] = 0.5f; e[3] = 0.5f; e[4] = 1.f;
        for (int i = 0; i < 8; i++) x[i] = e[i];
        rng.seed(777u);
    }
    void reset() override { active = false; ending = false; holdOn = false; lastPhase = -1.0; origAmp = 1.f; flt[0].reset(); flt[1].reset(); out[0].store(0.f); }
    void setExt(int i, float val) override { if (i >= 0 && i < 126) { e[i] = val; if (i < 8) x[i] = val; } }
    float getExt(int i) const override { return i >= 0 && i < 126 ? e[i] : (i >= 126 && i < 134 ? out[i - 126].load() : 0.f); }
    void startSeries(double gateSamples, const FxCtx& c) {
        const double bpm = c.bpm > 1.0 ? c.bpm : 120.0;
        gridLen = (int)clampf((float)(GRID_B[pick(v(2), 8)] * 60.0 / bpm * SR), 64.f, (float)SLICE_MAX);
        sliceLen = gridLen;
        int src = wp - 1 - gridLen; while (src < 0) src += RING;   // последние gridLen сэмплов входа
        for (int i = 0; i < gridLen; i++) { sL[i] = rL[src]; sR[i] = rR[src]; if (++src >= RING) src = 0; }
        repIdx = 0; ending = false; active = true; seriesLeft = gateSamples;
        pickSegment();
    }
    void pickSegment() {   // Variation: с заданной вероятностью повтор короче сетки
        segLen = gridLen; const float vr = clampf(v(3), 0.f, 1.f);
        if (rng.uni() < vr) { static const float fac[3] = {0.5f, 0.25f, 0.75f}; segLen = std::max(32, (int)(gridLen * fac[(int)(rng.uni() * 2.999f)])); }
        const float st = std::min(24.f, v(6) * 24.f + v(7) * 2.f * (float)repIdx);   // Pitch + Pitch Decay за повтор
        rate = std::pow(2.f, -st / 12.f);
        const float dc = clampf(e[0], 0.f, 1.f); gainRep = std::pow(1.f - dc * 0.6f, (float)repIdx);
        segPos = 0; rp = 0.f;
    }
    void process(float* l, float* r, int n, const FxCtx& c) override {
        const double bpm = c.bpm > 1.0 ? c.bpm : 120.0, bps = bpm / 60.0 / SR;
        const float intB = INTERVAL_B[pick(v(0), 5)], offB = intB * (float)((int)(clampf(v(1), 0.f, 1.f) * 15.f + 0.5f)) / 16.f;
        const float gateB = GATE_B[pick(v(5), 7)], chance = v(4);
        const int mode = pick(e[1] / 3.f + 0.01f, 3); const float vol = clampf(e[3], 0.f, 1.f) * 2.f, mixF = clampf(e[4], 0.f, 1.f);
        const bool wantHold = e[5] > 0.5f;
        const float fv = clampf(e[2], 0.f, 1.f);   // фильтр ветки повторов: 0.5 = выключен
        if (std::fabs(fv - fltCur) > 1e-4f) { fltCur = fv;
            if (fv < 0.48f) { flt[0].set(BQ_LP, expMap(fv / 0.48f, 150.f, 20000.f), 0.8f); flt[1].coefs(flt[0]); }
            else if (fv > 0.52f) { flt[0].set(BQ_HP, expMap((fv - 0.52f) / 0.48f, 20.f, 8000.f), 0.8f); flt[1].coefs(flt[0]); } }
        const bool fOn = fv < 0.48f || fv > 0.52f;
        const float F = 240.f;   // 5 мс антиклик
        const float ra = 1.f - std::exp(-1.f / (0.005f * SR));
        for (int i = 0; i < n; i++) {
            const float inL = l[i], inR = r[i];
            rL[wp] = inL; rR[wp] = inR; if (++wp >= RING) wp = 0;
            const double beat = c.beat + (double)i * bps;   // триггеры: серия по сетке интервала и принудительный захват Hold Repeat
            double ph = std::fmod(beat - offB, (double)intB); if (ph < 0) ph += intB;
            if (lastPhase >= 0.0 && ph < lastPhase - 1e-9 && !wantHold && !active && rng.uni() < chance) startSeries(gateB * 60.0 / bpm * SR, c);
            lastPhase = ph;
            if (wantHold && !holdOn) { holdOn = true; if (active) { ending = false; seriesLeft = 1e18; } else startSeries(1e18, c); }
            if (!wantHold && holdOn) { holdOn = false; if (active) ending = true; }
            float repL = 0.f, repR = 0.f;
            if (active) {
                const float fl = std::max(1.f, std::min(F, segLen * 0.25f));
                const float fi = std::min(1.f, std::min((float)segPos / fl, (float)(segLen - segPos) / fl));
                int i0 = (int)rp; if (i0 >= sliceLen - 1) i0 = sliceLen - 2; if (i0 < 0) i0 = 0; const float fr = std::min(1.f, rp - (float)i0);
                repL = (sL[i0] + (sL[i0 + 1] - sL[i0]) * fr) * fi * gainRep * vol; repR = (sR[i0] + (sR[i0 + 1] - sR[i0]) * fr) * fi * gainRep * vol;
                rp += rate; if (rp > (float)(sliceLen - 1)) rp = (float)(sliceLen - 1);
                if (seriesLeft < 1e17) { seriesLeft -= 1.0; if (seriesLeft <= 0.0) ending = true; }
                if (++segPos >= segLen) {
                    ++repIdx;
                    if (ending) { active = false; ending = false; }
                    else pickSegment();
                }
            }
            if (fOn) { repL = flt[0].proc(repL); repR = flt[1].proc(repR); }
            const float tgt = (mode == 2) ? 0.f : (mode == 1 && active ? 0.f : 1.f);
            origAmp += (tgt - origAmp) * ra;
            const float oL = inL * origAmp + repL, oR = inR * origAmp + repR;
            l[i] = inL + (oL - inL) * mixF; r[i] = inR + (oR - inR) * mixF;
        }
        out[0].store(active ? 1.f : 0.f); out[1].store(segLen > 0 ? (float)segPos / (float)segLen : 0.f); out[2].store((float)repIdx);
    }
};

// ============================================================================================ 20 Morph Rack
// p0 Morph (A..B), p1 Mix, p2 Output (0..2x). ext:
//   0 маршрутизация (0 Serial, 1 Parallel, 2 Split 1>2 || 3>4); 4 режим Live (1 - играют «живые» ручки, 0 - интерполяция снимков A/B;
//   сбрасывается в 0 при движении ручки Morph)
//   8 + k*4 + {algo, P1, P2, mix} - живое состояние слота k;  24 + k*4 - снимок A;  40 + k*4 - снимок B;
//   60..63 LFO1 {rate, sync, shape}; 64..67 LFO2; 68 Seq rate, 69 Seq glide, 70..85 шаги секвенсора; 90 Env attack, 91 release, 92 gain;
//   100 = «записать живое в A», 101 = «записать живое в B»; 102 + s*3 + {src, dst, amount}, s = 0..7 (src: 0 off, 1 LFO1, 2 LFO2, 3 Seq, 4 Env;
//   dst: 0 off, 1 Morph, 2 + k*3 + {P1, P2, Mix}).   Индикаторы: 126 LFO1, 127 LFO2, 128 Seq, 129 Env, 130 шаг секвенсора, 131 Morph (итог).
struct MrSlot {
    static constexpr int BN = 65536, BM = BN - 1;
    std::vector<float> b[2];
    int algo = 0, w = 0, fade = 256, hw = 0, stepIdx = -1, loopStart = 0, loopPos = 0, loopLen = 0; bool looping = false;
    float ph = 0.f, lpMix = 0.f, dc[2] = {0.f, 0.f}, dcx[2] = {0.f, 0.f}, lpf[2] = {0.f, 0.f}, fb[2] = {0.f, 0.f};
    float hb[2][64]; float hh[63]; Biquad fm[2][3];
    MrSlot() {
        b[0].assign(BN, 0.f); b[1].assign(BN, 0.f);
        const float pi = 3.14159265f;   // КИХ-преобразователь Гильберта, 63 отсчёта, окно Блэкмана (рассчитан здесь)
        for (int m = 0; m < 63; m++) { int k = m - 31; float wv = 0.42f - 0.5f * std::cos(2.f * pi * m / 62.f) + 0.08f * std::cos(4.f * pi * m / 62.f);
            hh[m] = (k & 1) ? 2.f / (pi * (float)k) * wv : 0.f; }
        clear();
    }
    void clear() {
        std::fill(b[0].begin(), b[0].end(), 0.f); std::fill(b[1].begin(), b[1].end(), 0.f); std::memset(hb, 0, sizeof(hb));
        w = 0; hw = 0; ph = 0.f; lpMix = 0.f; looping = false; stepIdx = -1;
        for (int c = 0; c < 2; c++) { dc[c] = dcx[c] = lpf[c] = fb[c] = 0.f; for (int j = 0; j < 3; j++) fm[c][j].reset(); }
    }
    void switchTo(int a) { algo = a; clear(); fade = 0; }
};

struct FxMorphRack : Effect {
    static constexpr int NS = 4, SUB = 32;
    MrSlot sl[NS];
    float e[136]; std::atomic<float> out[10];
    float sm[NS][3]; float morphSm = 0.f, lastMorph = -1.f, env = 0.f, lfoPh[2] = {0.f, 0.f}, lfoSh[2] = {0.f, 0.f}, seqSm = 0.f;
    Rng rng;
    FxMorphRack() {
        p[0] = 0.f; p[1] = 1.f; p[2] = 0.5f;
        for (int i = 0; i < 136; i++) e[i] = 0.f;
        for (int i = 0; i < 10; i++) out[i].store(0.f);
        for (int k = 0; k < NS; k++) sm[k][0] = sm[k][1] = sm[k][2] = -1.f;
        e[4] = 1.f;
        static const int dalgo[4] = {7, 2, 4, 5}; static const float dp1[4] = {0.35f, 0.5f, 0.4f, 0.5f};
        for (int k = 0; k < NS; k++) { e[8 + k * 4] = (float)dalgo[k]; e[9 + k * 4] = dp1[k]; e[10 + k * 4] = 0.4f; e[11 + k * 4] = 0.5f; }
        for (int k = 0; k < NS * 4; k++) { e[24 + k] = e[8 + k]; e[40 + k] = e[8 + k]; }
        for (int k = 0; k < NS; k++) { e[40 + k * 4 + 1] = 1.f - e[40 + k * 4 + 1]; e[40 + k * 4 + 2] = 0.8f; }
        e[60] = 0.4f; e[61] = 1.f; e[64] = 0.3f; e[65] = 1.f; e[68] = 0.5f; e[90] = 0.1f; e[91] = 0.5f; e[92] = 0.4f;
        static const float pat[16] = {0.2f, 0.8f, 0.5f, 1.f, 0.f, 0.6f, 0.3f, 0.9f, 0.1f, 0.7f, 0.4f, 1.f, 0.2f, 0.5f, 0.8f, 0.3f};
        for (int i = 0; i < 16; i++) e[70 + i] = pat[i];
        for (int i = 0; i < 8; i++) x[i] = e[i];
        rng.seed(4242u);
    }
    void reset() override { for (int k = 0; k < NS; k++) { sl[k].clear(); sm[k][0] = sm[k][1] = sm[k][2] = -1.f; } env = 0.f; lastMorph = -1.f; }
    void setExt(int i, float val) override {
        if (i < 0 || i >= 126) return;
        if (i == 100) { if (val > 0.5f) { for (int k = 0; k < 16; k++) e[24 + k] = e[8 + k]; e[4] = 0.f; } return; }
        if (i == 101) { if (val > 0.5f) { for (int k = 0; k < 16; k++) e[40 + k] = e[8 + k]; e[4] = 0.f; } return; }
        e[i] = val; if (i < 8) x[i] = val;
    }
    float getExt(int i) const override { return i >= 0 && i < 126 ? e[i] : (i >= 126 && i < 136 ? out[i - 126].load() : 0.f); }

    static float lfoShape(int sh, float ph, float held) { return sh == 0 ? std::sin(TWO_PI_F * ph) : sh == 1 ? 1.f - 4.f * std::fabs(ph - 0.5f) : sh == 2 ? 2.f * ph - 1.f : sh == 3 ? (ph < 0.5f ? 1.f : -1.f) : held; }

    // ---------------------------------------------------------------- 8 алгоритмов слота
    void runAlgo(MrSlot& s, float* l, float* r, int n, float P1, float P2, double bpm, double beat0) {
        float* ch[2] = {l, r};
        switch (s.algo) {
        case 1: {   // Pitch / Freq Shifter: сдвиг спектра в Гц (боковая полоса) с обратной связью
            const float vv = P1 * 2.f - 1.f, hz = (vv < 0 ? -1.f : 1.f) * (std::fabs(vv) < 0.02f ? 0.f : expMap(std::fabs(vv), 0.5f, 1500.f)), fbk = P2 * 0.85f;
            const float dph = TWO_PI_F * hz / SR;
            for (int i = 0; i < n; i++) {
                const float c = std::cos(s.ph), sn = std::sin(s.ph); s.ph += dph; if (s.ph > TWO_PI_F) s.ph -= TWO_PI_F; if (s.ph < -TWO_PI_F) s.ph += TWO_PI_F;
                const int wi = s.hw; s.hw = (s.hw + 1) & 63;
                for (int c2 = 0; c2 < 2; c2++) {
                    float in = ch[c2][i] + softClip(s.fb[c2]) * fbk; s.hb[c2][wi] = in;
                    float im = 0.f; for (int m = 0; m < 63; m += 2) im += s.hh[m] * s.hb[c2][(wi - m) & 63];
                    const float re = s.hb[c2][(wi - 31) & 63];
                    const float y = re * c - im * sn; s.fb[c2] = y; ch[c2][i] = y;
                }
            }
        } break;
        case 2: {   // Comb Resonator: настроенный гребенчатый резонатор с демпфированием
            const float f = midiToHz(28.f + P1 * 72.f), d = clampf((float)SR / f, 8.f, 4000.f), fbk = P2 * 0.97f;
            for (int i = 0; i < n; i++) {
                for (int c = 0; c < 2; c++) {
                    float rpos = (float)s.w - d; int i0 = (int)std::floor(rpos); float fr = rpos - (float)i0;
                    float dl = s.b[c][i0 & MrSlot::BM] * (1.f - fr) + s.b[c][(i0 + 1) & MrSlot::BM] * fr;
                    s.lpf[c] += (dl - s.lpf[c]) * 0.55f;
                    float y = ch[c][i] + fbk * s.lpf[c]; s.b[c][s.w & MrSlot::BM] = softClip(y);
                    ch[c][i] = y * (1.f - fbk * 0.5f);
                }
                s.w = (s.w + 1) & MrSlot::BM;
            }
        } break;
        case 3: {   // Ring / FM Mod: P2 = 0 кольцевая модуляция, P2 = 1 частотная (вибрато с несущей)
            const float f = expMap(P1, 20.f, 4000.f), dph = TWO_PI_F * f / SR, depth = 8.f + 440.f * P2 * P2;
            for (int i = 0; i < n; i++) {
                const float sn = std::sin(s.ph); s.ph += dph; if (s.ph > TWO_PI_F) s.ph -= TWO_PI_F;
                for (int c = 0; c < 2; c++) {
                    s.b[c][s.w & 2047] = ch[c][i];
                    float rpos = (float)s.w - (500.f + depth * sn); int i0 = (int)std::floor(rpos); float fr = rpos - (float)i0;
                    float fmv = s.b[c][i0 & 2047] * (1.f - fr) + s.b[c][(i0 + 1) & 2047] * fr;
                    ch[c][i] = ch[c][i] * sn * (1.f - P2) + fmv * P2;
                }
                s.w = (s.w + 1) & 2047;
            }
        } break;
        case 4: {   // Grain Delay: два окна Хэнна со сдвигом фазы 0.5, задержка плывёт со скоростью (1 - ratio); P2 = питч зёрен ±12 пт
            const float D = expMap(P1, 0.01f, 0.85f) * SR, W = 0.06f * SR, ratio = std::pow(2.f, (P2 * 2.f - 1.f)), dph = (1.f - ratio) / W;
            for (int i = 0; i < n; i++) {
                float p0 = s.ph, p1 = s.ph + 0.5f; if (p1 >= 1.f) p1 -= 1.f;
                s.ph += dph; if (s.ph >= 1.f) s.ph -= 1.f; if (s.ph < 0.f) s.ph += 1.f;
                const float w0 = std::sin(PI_F * p0), w1 = std::sin(PI_F * p1); const float g0 = w0 * w0, g1 = w1 * w1;
                for (int c = 0; c < 2; c++) {
                    float t0 = (float)s.w - (D + W * p0), t1 = (float)s.w - (D + W * p1);
                    int a0 = (int)std::floor(t0), a1 = (int)std::floor(t1); float f0 = t0 - (float)a0, f1 = t1 - (float)a1;
                    float y0 = s.b[c][a0 & MrSlot::BM] * (1.f - f0) + s.b[c][(a0 + 1) & MrSlot::BM] * f0;
                    float y1 = s.b[c][a1 & MrSlot::BM] * (1.f - f1) + s.b[c][(a1 + 1) & MrSlot::BM] * f1;
                    float y = y0 * g0 + y1 * g1;
                    s.b[c][s.w & MrSlot::BM] = softClip(ch[c][i] + 0.35f * y); ch[c][i] = y;
                }
                s.w = (s.w + 1) & MrSlot::BM;
            }
        } break;
        case 5: {   // Glitch Stutter: темпо-синхронный микро-лупер, P1 = длина шага, P2 = вероятность зацикливания
            static const float divB[5] = {1.f, 0.5f, 0.25f, 0.125f, 0.0625f};
            const float db = divB[pick(P1, 5)]; const int stepLen = (int)clampf((float)(db * 60.0 / bpm * SR), 64.f, 60000.f); const double bps = bpm / 60.0 / SR;
            for (int i = 0; i < n; i++) {
                const int st = (int)std::floor((beat0 + (double)i * bps) / db);
                if (st != s.stepIdx) {
                    s.stepIdx = st; const bool hit = rng.uni() < P2;
                    if (!s.looping && hit) { s.looping = true; s.loopLen = stepLen; s.loopStart = s.w - stepLen; s.loopPos = 0; }
                    else if (s.looping && !hit) s.looping = false;
                    else if (s.looping) s.loopPos = 0;
                }
                s.lpMix += ((s.looping ? 1.f : 0.f) - s.lpMix) * 0.02f;
                float fe = 1.f; if (s.looping) fe = std::min(1.f, std::min((float)s.loopPos / 48.f, (float)(s.loopLen - s.loopPos) / 48.f));
                for (int c = 0; c < 2; c++) {
                    const float inp = ch[c][i]; float lv = 0.f;
                    if (s.looping) lv = s.b[c][(s.loopStart + s.loopPos) & MrSlot::BM] * fe; else s.b[c][s.w & MrSlot::BM] = inp;
                    ch[c][i] = inp * (1.f - s.lpMix) + lv * s.lpMix;
                }
                if (s.looping) { if (++s.loopPos >= s.loopLen) s.loopPos = 0; } else s.w = (s.w + 1) & MrSlot::BM;
            }
        } break;
        case 6: {   // Vowel Formant: A E I O U, три формантные полосы, P1 = гласная, P2 = резкость
            static const float F[5][3] = {{800, 1150, 2900}, {400, 1700, 2600}, {350, 1800, 2700}, {450, 800, 2830}, {325, 700, 2530}};
            static const float G[3] = {1.f, 0.6f, 0.35f};
            const float vp = clampf(P1, 0.f, 1.f) * 4.f; int vi = (int)vp; if (vi > 3) vi = 3; const float fr = vp - (float)vi, q = 4.f + P2 * 14.f;
            for (int j = 0; j < 3; j++) { s.fm[0][j].set(BQ_BP, F[vi][j] + (F[vi + 1][j] - F[vi][j]) * fr, q); s.fm[1][j].coefs(s.fm[0][j]); }
            for (int i = 0; i < n; i++) for (int c = 0; c < 2; c++) { float in = ch[c][i], y = 0.f; for (int j = 0; j < 3; j++) y += s.fm[c][j].proc(in) * G[j]; ch[c][i] = y * 1.6f; }
        } break;
        case 7: {   // Wavefolder: синусоидальная фальцовка, P1 = драйв, P2 = смещение; ФВЧ убирает постоянную составляющую
            const float g = 1.f + P1 * 15.f, bias = (P2 - 0.5f);
            for (int i = 0; i < n; i++) for (int c = 0; c < 2; c++) {
                float y = std::sin((ch[c][i] * g + bias) * 1.5707963f);
                float o = y - s.dcx[c] + 0.995f * s.dc[c]; s.dcx[c] = y; s.dc[c] = o;
                ch[c][i] = softClip(o * 1.1f) * 0.9f;
            }
        } break;
        default: break;
        }
    }
    void runSlot(int k, float* l, float* r, int n, float P1, float P2, float mixv, int algo, double bpm, double beat0) {
        MrSlot& s = sl[k]; if (algo != s.algo) s.switchTo(algo);
        if (algo == 0 || n <= 0) return;
        float dl[SUB], dr[SUB]; std::memcpy(dl, l, sizeof(float) * n); std::memcpy(dr, r, sizeof(float) * n);
        runAlgo(s, l, r, n, P1, P2, bpm, beat0);
        for (int i = 0; i < n; i++) {
            const float fd = s.fade < 256 ? (float)(s.fade++) / 256.f : 1.f, m = mixv * fd;
            l[i] = dl[i] + (l[i] - dl[i]) * m; r[i] = dr[i] + (r[i] - dr[i]) * m;
        }
    }

    void process(float* l, float* r, int n, const FxCtx& c) override {
        const double bpm = c.bpm > 1.0 ? c.bpm : 120.0, bps = bpm / 60.0 / SR;
        const int route = pick(e[0] / 3.f + 0.01f, 3);
        const float mixAll = v(1), outG = v(2) * 2.f;
        for (int off = 0; off < n; off += SUB) {
            const int cnt = std::min(SUB, n - off); float* L = l + off; float* R = r + off; const double beat0 = c.beat + (double)off * bps;
            // ---- источники модуляции: LFO 1/2, секвенсор, огибающая входа
            float lv[2];
            for (int k = 0; k < 2; k++) {
                const int b = 60 + k * 4; const bool sync = e[b + 1] > 0.5f; const int sh = (int)clampf(e[b + 2], 0.f, 4.f);
                float ph;
                if (sync) { ph = (float)std::fmod(beat0 / LFO_BEATS[pick(e[b], 8)], 1.0); if (ph < lfoPh[k]) lfoSh[k] = rng.next(); lfoPh[k] = ph; }
                else { ph = lfoPh[k] + expMap(e[b], 0.05f, 20.f) * (float)cnt / SR; if (ph >= 1.f) { ph -= std::floor(ph); lfoSh[k] = rng.next(); } lfoPh[k] = ph; }
                lv[k] = lfoShape(sh, ph, lfoSh[k]);
            }
            static const float stepB[4] = {1.f, 0.5f, 0.25f, 0.125f};
            const int stepI = ((int)std::floor(beat0 / stepB[pick(e[68], 4)])) & 15; const float seqTarget = clampf(e[70 + stepI], 0.f, 1.f);
            seqSm += (seqTarget - seqSm) * (1.f - clampf(e[69], 0.f, 0.98f)); const float seqV = seqSm;
            float pk = 0.f; for (int i = 0; i < cnt; i++) pk = std::max(pk, std::max(std::fabs(L[i]), std::fabs(R[i])));
            const float at = 1.f - std::exp(-(float)cnt / (expMap(e[90], 0.001f, 0.2f) * SR)), rl = 1.f - std::exp(-(float)cnt / (expMap(e[91], 0.02f, 1.5f) * SR));
            env += (pk - env) * (pk > env ? at : rl);
            const float envV = clampf(env * (1.f + e[92] * 20.f), 0.f, 1.f), src[5] = {0.f, lv[0], lv[1], seqV, envV};
            float delta[14] = {0.f}; bool morphMod = false;
            for (int s = 0; s < 8; s++) {   // матрица на 8 назначений
                const int si = (int)e[102 + s * 3], di = (int)e[103 + s * 3]; const float am = e[104 + s * 3];
                if (si <= 0 || si > 4 || di <= 0 || di > 13 || am == 0.f) continue;
                delta[di] += src[si] * am; if (di == 1) morphMod = true;
            }
            // ---- Morph и параметры слотов
            if (lastMorph < 0.f) lastMorph = v(0);
            if (std::fabs(v(0) - lastMorph) > 0.002f || morphMod) e[4] = 0.f;   // ручка Morph (или модуляция) переводит в режим снимков
            lastMorph = v(0);
            const bool live = e[4] > 0.5f;
            const float mT = clampf(v(0) + delta[1], 0.f, 1.f); morphSm += (mT - morphSm) * 0.15f;
            int algoE[NS]; float P1[NS], P2[NS], MX[NS];
            for (int k = 0; k < NS; k++) {
                const float* A = &e[24 + k * 4]; const float* B = &e[40 + k * 4]; const float* Lv = &e[8 + k * 4];
                float a1, a2, am; int al;
                if (live) { al = (int)Lv[0]; a1 = Lv[1]; a2 = Lv[2]; am = Lv[3]; }
                else { al = morphSm < 0.5f ? (int)A[0] : (int)B[0]; a1 = A[1] + (B[1] - A[1]) * morphSm; a2 = A[2] + (B[2] - A[2]) * morphSm; am = A[3] + (B[3] - A[3]) * morphSm; }
                algoE[k] = (int)clampf((float)al, 0.f, 7.f);
                const float t1 = clampf(a1 + delta[2 + k * 3], 0.f, 1.f), t2 = clampf(a2 + delta[3 + k * 3], 0.f, 1.f), t3 = clampf(am + delta[4 + k * 3], 0.f, 1.f);
                if (sm[k][0] < 0.f) { sm[k][0] = t1; sm[k][1] = t2; sm[k][2] = t3; }
                sm[k][0] += (t1 - sm[k][0]) * 0.25f; sm[k][1] += (t2 - sm[k][1]) * 0.25f; sm[k][2] += (t3 - sm[k][2]) * 0.25f;
                P1[k] = sm[k][0]; P2[k] = sm[k][1]; MX[k] = sm[k][2];
            }
            float dl[SUB], dr[SUB]; std::memcpy(dl, L, sizeof(float) * cnt); std::memcpy(dr, R, sizeof(float) * cnt);
            if (route == 0) {   // Serial 1>2>3>4
                for (int k = 0; k < NS; k++) runSlot(k, L, R, cnt, P1[k], P2[k], MX[k], algoE[k], bpm, beat0);
            } else if (route == 1) {   // Parallel: среднее четырёх слотов
                float aL[SUB] = {0.f}, aR[SUB] = {0.f};
                for (int k = 0; k < NS; k++) {
                    float tl[SUB], tr[SUB]; std::memcpy(tl, dl, sizeof(float) * cnt); std::memcpy(tr, dr, sizeof(float) * cnt);
                    runSlot(k, tl, tr, cnt, P1[k], P2[k], MX[k], algoE[k], bpm, beat0);
                    for (int i = 0; i < cnt; i++) { aL[i] += tl[i]; aR[i] += tr[i]; }
                }
                for (int i = 0; i < cnt; i++) { L[i] = aL[i] * 0.25f; R[i] = aR[i] * 0.25f; }
            } else {   // Split: 1>2 || 3>4
                float bL[SUB], bR[SUB]; std::memcpy(bL, dl, sizeof(float) * cnt); std::memcpy(bR, dr, sizeof(float) * cnt);
                runSlot(0, L, R, cnt, P1[0], P2[0], MX[0], algoE[0], bpm, beat0); runSlot(1, L, R, cnt, P1[1], P2[1], MX[1], algoE[1], bpm, beat0);
                runSlot(2, bL, bR, cnt, P1[2], P2[2], MX[2], algoE[2], bpm, beat0); runSlot(3, bL, bR, cnt, P1[3], P2[3], MX[3], algoE[3], bpm, beat0);
                for (int i = 0; i < cnt; i++) { L[i] = (L[i] + bL[i]) * 0.5f; R[i] = (R[i] + bR[i]) * 0.5f; }
            }
            for (int i = 0; i < cnt; i++) { L[i] = (dl[i] + (L[i] - dl[i]) * mixAll) * outG; R[i] = (dr[i] + (R[i] - dr[i]) * mixAll) * outG; }
            out[0].store(lv[0]); out[1].store(lv[1]); out[2].store(seqV); out[3].store(envV); out[4].store((float)stepI); out[5].store(morphSm);
        }
    }
};

}  // namespace mdaw
