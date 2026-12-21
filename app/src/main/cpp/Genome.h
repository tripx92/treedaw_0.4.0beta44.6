// Genome.h - генетический синтезатор TreeDAW (инструмент типа 9). Оригинальная реализация.
// Звук задаётся 24 генами 0..1: гибрид FM (2 оператора с обратной связью), субтрактивного голоса (saw/pulse + sub + шум, резонансный ФНЧ с огибающей)
// и настроенного резонатора (гребёнка с демпфированием). Вокруг «семени» (текущего набора генов) строятся 12 ветвей-вариаций.
// Sample Evolve - эволюционный поиск генов под звук-образец (FFT-профиль 32 полосы + огибающая), выполняется в фоновом потоке, не в аудио-потоке.
// p[0] Atonality, p[1] Release, p[2] Tone, p[3] Tuning (±100 центов), p[4] Volume.
// ext (OP_INST_SET b = 16 + id): 0..23 гены, 24 выбранная ветвь (-1 = семя; для прослушивания), 25 seedId (0..16777215),
//   30 = New Seed (значение - число для генератора), 31 = Mutate (значение - сила 0..1), 32 = Plant Selected (значение - номер ветви);
//   чтение: 100 + ветвь*24 + ген - гены ветвей.
#pragma once
#include <atomic>
#include "Instruments.h"

namespace mdaw {
namespace gn {

constexpr int NG = 24, NB = 12;
enum Gene { G_RATIO = 0, G_FMIDX, G_FMDEC, G_FMFB, G_INHARM, G_SHAPE, G_PW, G_FMMIX, G_SUB, G_NOISE, G_CUT, G_RESO, G_FENV, G_FDEC,
            G_RESMIX, G_RESFB, G_RESDAMP, G_RESDET, G_ATK, G_DEC, G_SUS, G_VIB, G_SPREAD, G_DRIVE };
enum GExt { X_BRANCH = 24, X_SEEDID = 25, X_NEWSEED = 30, X_MUTATE = 31, X_PLANT = 32, X_BRANCHES = 100 };
struct Macro { float atonality = 0.3f, release = 0.35f, tone = 0.5f, tuning = 0.5f, volume = 0.7f; };

inline void randomGenes(uint32_t seed, float* g) {
    Rng r; r.seed(seed * 2654435761u + 12345u); for (int i = 0; i < 4; i++) r.next();
    for (int i = 0; i < NG; i++) g[i] = r.uni();
    g[G_ATK] = std::pow(r.uni(), 3.f) * 0.6f; g[G_SUS] = 0.2f + 0.8f * r.uni(); g[G_CUT] = 0.3f + 0.7f * r.uni(); g[G_NOISE] = std::pow(r.uni(), 2.f) * 0.5f;
    g[G_VIB] = std::pow(r.uni(), 2.f) * 0.5f; g[G_DRIVE] = r.uni() * 0.6f; g[G_RESMIX] = r.uni() * 0.7f; g[G_FMIDX] = r.uni() * 0.85f; g[G_DEC] = 0.15f + 0.7f * r.uni();
}
inline void mutate(const float* in, float amt, Rng& r, float* out) { for (int i = 0; i < NG; i++) out[i] = clampf(in[i] + r.next() * amt, 0.f, 1.f); }
// 12 ветвей: каждая - детерминированная вариация семени; ветвь k дополнительно сильнее тянет свою пару генов
inline void branchGenes(const float* seed, uint32_t seedId, int k, float* out) {
    Rng r; r.seed(seedId * 2654435761u + (uint32_t)(k + 1) * 40503u + 99u); for (int i = 0; i < 3; i++) r.next();
    for (int i = 0; i < NG; i++) out[i] = clampf(seed[i] + r.next() * 0.16f, 0.f, 1.f);
    for (int j = 0; j < 2; j++) { int gi = (k * 2 + j) % NG; out[gi] = clampf(out[gi] + r.next() * 0.35f, 0.f, 1.f); }
}

// ----------------------------------------------------------------------------------------- голос
struct Voice {
    bool on = false, gate = false; int note = -1; float vel = 0.f, hz = 220.f; uint32_t age = 0, clk = 0;
    float g[NG]; Macro mc; double phC = 0, phC2 = 0, phM = 0, phO = 0, phO2 = 0, phS = 0; float fb1 = 0.f, ratio = 1.f, lfoPh = 0.f;
    Adsr env; Biquad lp[2]; Rng rng; float dl[2][2048]; int dw = 0, ctl = 0; float damp[2] = {0.f, 0.f};
    void start(const float* genes, const Macro& m, int n, float v) {
        std::memcpy(g, genes, sizeof(float) * NG); mc = m; note = n; vel = v; on = true; gate = true; clk = 0;
        hz = midiToHz((float)n) * std::pow(2.f, (m.tuning - 0.5f) * 2.f / 12.f);
        phC = phC2 = phM = phO = phO2 = phS = 0.0; fb1 = 0.f; lfoPh = 0.f; dw = 0; ctl = 0; damp[0] = damp[1] = 0.f;
        std::memset(dl, 0, sizeof(dl)); lp[0].reset(); lp[1].reset(); rng.seed(1234u + (uint32_t)n);
        env.kill(); env.on();
    }
    void release() { gate = false; env.off(); }
    static float relTime(float v) { return expMap(v, 0.02f, 4.f); }
    // прибавляет в l/r (n сэмплов); false, когда голос затух
    void render(float* l, float* r, int n, const Macro& m) {
        mc = m;
        static const float RAT[8] = {0.5f, 1.f, 1.5f, 2.f, 3.f, 4.f, 5.f, 7.f};
        const float rp = g[G_RATIO] * 7.f; const int ri = std::min(6, (int)rp); const float raw = RAT[ri] + (RAT[ri + 1] - RAT[ri]) * (rp - (float)ri);
        const float snapped = std::max(0.5f, std::floor(raw + 0.5f)); const float at = clampf(m.atonality, 0.f, 1.f);
        ratio = snapped + (raw * (1.f + (g[G_INHARM] - 0.5f) * 0.6f) - snapped) * at;
        const float atk = expMap(g[G_ATK], 0.0008f, 0.5f), dec = expMap(g[G_DEC], 0.03f, 2.5f), sus = g[G_SUS] * g[G_SUS];
        env.set(atk, dec, sus, relTime(m.release));
        const float vibD = g[G_VIB] * g[G_VIB] * 0.02f, spread = g[G_SPREAD] * 0.008f, fbk = g[G_FMFB] * 0.9f, fmw = g[G_FMMIX], idxMax = g[G_FMIDX] * 10.f;
        const float idxTau = 0.01f + g[G_FMDEC] * 1.2f, shape = g[G_SHAPE], pw = 0.1f + g[G_PW] * 0.8f, subL = g[G_SUB] * 0.7f, nzL = g[G_NOISE] * (0.6f + 0.8f * at);
        const float cutBase = expMap(g[G_CUT], 60.f, 16000.f) * std::pow(2.f, (m.tone - 0.5f) * 3.f), fenv = g[G_FENV] * 4.f, fTau = 0.02f + g[G_FDEC] * 1.5f, q = 0.6f + g[G_RESO] * g[G_RESO] * 10.f;
        const float rmix = g[G_RESMIX] * 0.9f, rfb = 0.3f + g[G_RESFB] * 0.67f, rd = 0.15f + g[G_RESDAMP] * 0.7f;
        const float rdet = 1.f + (g[G_RESDET] - 0.5f) * 0.05f * (1.f + 3.f * at), drive = 1.f + g[G_DRIVE] * 5.f, dn = 1.f / (0.5f + 0.5f * drive);
        const float vol = m.volume * m.volume * 1.6f * vel;
        for (int i = 0; i < n; i++) {
            const float sec = (float)clk / SR; clk++;
            lfoPh += 5.5f / SR; if (lfoPh >= 1.f) lfoPh -= 1.f;
            const double hzv = (double)hz * (1.0 + vibD * std::sin(TWO_PI_F * lfoPh));
            const double dt = hzv / SR;
            // FM: модулятор с самообратной связью, индекс затухает по огибающей
            const float idx = idxMax * (0.12f + 0.88f * std::exp(-sec / idxTau));
            const float mod = std::sin(TWO_PI_F * (float)phM + fbk * fb1); fb1 = mod;
            phM += dt * ratio; phM -= std::floor(phM);
            const float cL = std::sin(TWO_PI_F * (float)phC + idx * mod), cR = std::sin(TWO_PI_F * (float)phC2 + idx * mod);
            phC += dt; phC -= std::floor(phC); phC2 += dt * (1.0 + spread); phC2 -= std::floor(phC2);
            // субтрактив: saw -> pulse (PolyBLEP)
            float oc[2];
            for (int c = 0; c < 2; c++) {
                double& ph = c == 0 ? phO : phO2; const float t = (float)ph, d = (float)(dt * (c == 0 ? 1.0 : 1.0 + spread));
                const float saw = 2.f * t - 1.f - polyBlep(t, d);
                float t2 = t + 1.f - pw; t2 -= std::floor(t2);
                const float pul = (t < pw ? 1.f : -1.f) + polyBlep(t, d) - polyBlep(t2, d);
                oc[c] = saw * (1.f - shape) + pul * shape;
                ph += d; ph -= std::floor(ph);
            }
            const float sub = std::sin(TWO_PI_F * (float)phS) * subL; phS += dt * 0.5; phS -= std::floor(phS);
            const float nz = rng.next() * nzL * std::exp(-sec / 0.07f);
            float s[2] = {fmw * cL + (1.f - fmw) * oc[0] * 0.55f + sub + nz, fmw * cR + (1.f - fmw) * oc[1] * 0.55f + sub + nz};
            if (ctl == 0) { const float cut = std::min(cutBase * std::exp2(fenv * std::exp(-sec / fTau)), 18000.f); lp[0].set(BQ_LP, cut, q); lp[1].coefs(lp[0]); }
            ctl = (ctl + 1) & 15;
            const float D = clampf((float)SR / (float)(hzv * rdet), 8.f, 2040.f);
            const float e = env.tick(); float out[2];
            for (int c = 0; c < 2; c++) {
                float y = lp[c].proc(s[c]);
                const float rpos = (float)dw - D; const int i0 = (int)std::floor(rpos); const float fr = rpos - (float)i0;
                const float dly = dl[c][i0 & 2047] * (1.f - fr) + dl[c][(i0 + 1) & 2047] * fr;
                damp[c] += (dly - damp[c]) * (1.f - rd); damp[c] += 1e-18f;
                dl[c][dw & 2047] = softClip(y + damp[c] * rfb);
                y = y + dly * rmix;
                y = softClip(y * drive) * dn;
                out[c] = y * e * vol * 0.5f;
            }
            dw = (dw + 1) & 2047;
            l[i] += out[0]; r[i] += out[1];
        }
        if (env.st == Adsr::IDLE) on = false;
    }
};

// ----------------------------------------------------------------------------------------- анализ и эволюция
constexpr int NBAND = 32, NENV = 8;
struct Feat { float spec[NBAND]; float env[NENV]; float hz = 0.f; };

inline void fft(float* re, float* im, int n) {
    for (int i = 1, j = 0; i < n; i++) { int bit = n >> 1; for (; j & bit; bit >>= 1) j ^= bit; j ^= bit; if (i < j) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); } }
    for (int len = 2; len <= n; len <<= 1) {
        const float ang = -TWO_PI_F / (float)len, wr = std::cos(ang), wi = std::sin(ang);
        for (int i = 0; i < n; i += len) { float cr = 1.f, ci = 0.f;
            for (int k = 0; k < len / 2; k++) {
                const int a = i + k, b = i + k + len / 2; const float xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; const float t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t; } }
    }
}
// Анализ первых 0.6 с: усреднённый 32-полосный спектр в дБ (без среднего уровня), огибающая из 8 окон в дБ относительно максимума, высота (автокорреляция)
inline void analyze(const float* x, int n, float sr, Feat& f, bool pitch) {
    const int L = std::min(n, (int)(0.6f * sr)); const int N = 2048; static const float PI2 = TWO_PI_F;
    float re[N], im[N], pw[N / 2]; for (int i = 0; i < N / 2; i++) pw[i] = 0.f;
    int frames = 0;
    for (int off = 0; off + N / 2 < std::max(L, 1); off += N / 2) {
        for (int i = 0; i < N; i++) { const int k = off + i; const float w = 0.5f - 0.5f * std::cos(PI2 * (float)i / (float)(N - 1)); re[i] = (k < L ? x[k] : 0.f) * w; im[i] = 0.f; }
        fft(re, im, N); for (int i = 0; i < N / 2; i++) pw[i] += re[i] * re[i] + im[i] * im[i]; frames++;
    }
    const float fLo = 40.f, fHi = std::min(16000.f, sr * 0.45f); float mean = 0.f;
    for (int b = 0; b < NBAND; b++) {
        const float a = fLo * std::pow(fHi / fLo, (float)b / NBAND), c = fLo * std::pow(fHi / fLo, (float)(b + 1) / NBAND);
        int i0 = (int)(a * N / sr), i1 = (int)(c * N / sr); if (i1 <= i0) i1 = i0 + 1; if (i1 > N / 2) i1 = N / 2;
        float e = 0.f; for (int i = i0; i < i1; i++) e += pw[i]; e /= (float)(i1 - i0) * (float)std::max(1, frames);
        f.spec[b] = 10.f * std::log10(e + 1e-9f); mean += f.spec[b];
    }
    mean /= NBAND; for (int b = 0; b < NBAND; b++) f.spec[b] -= mean;
    float mx = 1e-9f; const int W = std::max(1, (int)(0.6f * sr) / NENV);
    for (int e = 0; e < NENV; e++) { double s = 0; int c = 0; for (int i = e * W; i < (e + 1) * W && i < n; i++, c++) s += (double)x[i] * x[i]; f.env[e] = c ? (float)std::sqrt(s / c) : 0.f; mx = std::max(mx, f.env[e]); }
    for (int e = 0; e < NENV; e++) f.env[e] = std::max(-60.f, 20.f * std::log10(f.env[e] / mx + 1e-6f));
    f.hz = 0.f;
    if (pitch && n > 4096) {   // автокорреляция по окну 2048 после атаки
        const int st = std::min(n - 3000, (int)(0.04f * sr)); const int lagLo = (int)(sr / 2000.f), lagHi = std::min((int)(sr / 40.f), 1200);
        std::vector<float> ac(lagHi + 1, 0.f); float best = 0.f;
        double e0 = 0; for (int i = 0; i < 1024; i++) e0 += (double)x[st + i] * x[st + i];
        if (e0 > 1e-9) { for (int lag = lagLo; lag <= lagHi; lag++) { double s = 0; for (int i = 0; i < 1024; i++) s += (double)x[st + i] * x[st + i + lag]; ac[lag] = (float)(s / e0); best = std::max(best, ac[lag]); }
            for (int lag = lagLo + 1; lag < lagHi; lag++) if (ac[lag] > 0.85f * best && ac[lag] >= ac[lag - 1] && ac[lag] >= ac[lag + 1]) { f.hz = sr / (float)lag; break; } }
    }
}
inline float distance(const Feat& a, const Feat& b) {
    float s = 0.f, e = 0.f; for (int i = 0; i < NBAND; i++) s += std::fabs(a.spec[i] - b.spec[i]); for (int i = 0; i < NENV; i++) e += std::fabs(a.env[i] - b.env[i]);
    return 0.7f * (s / NBAND / 12.f) + 0.3f * (e / NENV / 20.f);
}
// Офлайн-рендер одной ноты (моно: среднее L и R); gate - длительность удержания в сэмплах
inline void renderNote(const float* genes, const Macro& m, int note, float vel, int n, int gate, float* mono, Voice& v) {
    std::vector<float> l(n, 0.f), r(n, 0.f); v.start(genes, m, note, vel);
    const int B = 256; for (int o = 0; o < n; o += B) { if (o >= gate && v.gate) v.release(); const int c = std::min(B, n - o); v.render(l.data() + o, r.data() + o, c, m); }
    for (int i = 0; i < n; i++) mono[i] = 0.5f * (l[i] + r[i]);
}
struct EvolveCtl { std::atomic<int> progress{0}; std::atomic<bool> cancel{false}; };
// Эволюция: популяция pop, gens поколений, элитизм (лучшие 4 переходят без изменений), кроссовер + мутация с убывающей силой.
// errHist[0..gens-1] - лучшая ошибка в каждом поколении (не возрастает). Возвращает номер ноты, под которую подбирались гены.
inline int evolve(const float* target, int n, float sr, const float* start, uint32_t seed, int gens, int pop, float* best, float* errHist, EvolveCtl* ctl) {
    Feat tf; analyze(target, n, sr, tf, true); int note = 60; if (tf.hz > 20.f) note = (int)clampf(std::round(69.f + 12.f * std::log2(tf.hz / 440.f)), 24.f, 96.f);
    pop = std::max(6, std::min(pop, 32)); const int NR = (int)(0.6f * SR), GATE = (int)(0.45f * SR);
    std::vector<float> P((size_t)pop * NG), fit(pop, 0.f), tmp(NR), Q((size_t)pop * NG); std::vector<int> ord(pop); std::vector<char> known(pop, 0);
    Rng r; r.seed(seed * 7919u + 31u); Voice v; Macro mc;
    std::memcpy(P.data(), start, sizeof(float) * NG);
    for (int i = 1; i < pop; i++) { float* g = &P[(size_t)i * NG]; if (i < pop / 2) mutate(start, 0.2f, r, g); else randomGenes(seed * 977u + (uint32_t)i, g); }
    for (int gen = 0; gen < gens; gen++) {
        if (ctl && ctl->cancel.load()) { if (errHist) for (int k = gen; k < gens; k++) errHist[k] = errHist[std::max(0, gen - 1)]; break; }
        for (int i = 0; i < pop; i++) if (!known[i]) { renderNote(&P[(size_t)i * NG], mc, note, 0.8f, NR, GATE, tmp.data(), v); Feat cf; analyze(tmp.data(), NR, (float)SR, cf, false); fit[i] = distance(tf, cf); known[i] = 1; }
        for (int i = 0; i < pop; i++) ord[i] = i; std::sort(ord.begin(), ord.end(), [&](int a, int b) { return fit[a] < fit[b]; });
        if (errHist) errHist[gen] = fit[ord[0]];
        if (ctl) ctl->progress.store(gen + 1);
        if (gen == gens - 1) break;
        const int elite = 4; const float sig = 0.22f * (1.f - (float)gen / (float)gens) + 0.02f;
        std::vector<float> nf(pop);
        for (int i = 0; i < elite; i++) { std::memcpy(&Q[(size_t)i * NG], &P[(size_t)ord[i] * NG], sizeof(float) * NG); nf[i] = fit[ord[i]]; }
        for (int i = elite; i < pop; i++) {
            const int a = ord[(int)(r.uni() * 5.999f)], b = ord[(int)(r.uni() * 5.999f)]; float* c = &Q[(size_t)i * NG];
            for (int k = 0; k < NG; k++) { float x = r.uni() < 0.5f ? P[(size_t)a * NG + k] : P[(size_t)b * NG + k]; if (r.uni() < 0.4f) x += r.next() * sig; c[k] = clampf(x, 0.f, 1.f); }
        }
        P.swap(Q); for (int i = 0; i < pop; i++) { fit[i] = i < elite ? nf[i] : 0.f; known[i] = i < elite; }
    }
    int bi = 0; for (int i = 1; i < pop; i++) if (fit[i] < fit[bi] && known[i]) bi = i; std::memcpy(best, &P[(size_t)bi * NG], sizeof(float) * NG);
    return note;
}

}  // namespace gn

// ----------------------------------------------------------------------------------------- инструмент
class GenomeSynth : public Instrument {
    static constexpr int NV = 8;
    gn::Voice vs[NV]; float genes[gn::NG]; float bc[gn::NB][gn::NG]; float branchSel = -1.f; uint32_t seedId = 1u, mutCount = 0; uint32_t clockv = 0;
    void rebuild() { for (int k = 0; k < gn::NB; k++) gn::branchGenes(genes, seedId, k, bc[k]); }
    gn::Macro macro() const { gn::Macro m; m.atonality = v(0); m.release = v(1); m.tone = v(2); m.tuning = v(3); m.volume = v(4); return m; }
public:
    GenomeSynth() {
        type = 9; const float d[16] = {0.3f, 0.35f, 0.5f, 0.5f, 0.7f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f}; for (int i = 0; i < 16; i++) p[i] = d[i];
        gn::randomGenes(seedId, genes); rebuild();
    }
    void noteOn(int note, float vel) override {
        int k = -1; for (int i = 0; i < NV; i++) if (!vs[i].on) { k = i; break; }
        if (k < 0) { uint32_t o = 0; for (int i = 0; i < NV; i++) { uint32_t a = clockv - vs[i].age; if (a >= o) { o = a; k = i; } } }
        const int bs = (int)branchSel; const float* g = (bs >= 0 && bs < gn::NB) ? bc[bs] : genes;
        vs[k].start(g, macro(), note, vel); vs[k].age = ++clockv;
    }
    void noteOff(int note) override { for (auto& x : vs) if (x.on && x.gate && x.note == note) x.release(); }
    void allOff() override { for (auto& x : vs) { x.on = false; x.gate = false; x.env.kill(); } }
    void render(float* l, float* r, int n, double) override { const gn::Macro m = macro(); for (auto& x : vs) if (x.on) x.render(l, r, n, m); }
    void setExt(int id, float val) override {
        if (id >= 0 && id < gn::NG) { genes[id] = clampf(val, 0.f, 1.f); rebuild(); }
        else if (id == gn::X_BRANCH) branchSel = val;
        else if (id == gn::X_SEEDID) { seedId = (uint32_t)clampf(val, 0.f, 16777215.f); rebuild(); }
        else if (id == gn::X_NEWSEED) { seedId = ((uint32_t)std::fabs(val) * 2654435761u >> 8) & 0xFFFFFF; if (!seedId) seedId = 1; gn::randomGenes(seedId, genes); branchSel = -1.f; mutCount = 0; rebuild(); }
        else if (id == gn::X_MUTATE) { Rng r; r.seed(seedId * 31u + (++mutCount) * 7919u); float o[gn::NG]; gn::mutate(genes, clampf(val, 0.f, 1.f), r, o); std::memcpy(genes, o, sizeof(o)); rebuild(); }
        else if (id == gn::X_PLANT) { const int k = (int)val; if (k >= 0 && k < gn::NB) { std::memcpy(genes, bc[k], sizeof(genes)); seedId = (seedId * 1664525u + (uint32_t)(k + 1) * 1013904223u) & 0xFFFFFF; if (!seedId) seedId = 1; branchSel = -1.f; mutCount = 0; rebuild(); } }
    }
    float getExt(int id) const override {
        if (id >= 0 && id < gn::NG) return genes[id];
        if (id == gn::X_BRANCH) return branchSel;
        if (id == gn::X_SEEDID) return (float)seedId;
        if (id >= gn::X_BRANCHES && id < gn::X_BRANCHES + gn::NB * gn::NG) { const int k = (id - gn::X_BRANCHES) / gn::NG; return bc[k][(id - gn::X_BRANCHES) % gn::NG]; }
        return 0.f;
    }
};

}  // namespace mdaw
