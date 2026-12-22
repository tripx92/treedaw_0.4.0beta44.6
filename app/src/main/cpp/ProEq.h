// ProEq.h - Pro-Q Studio (FX type 26): 16-полосный параметрический динамический эквалайзер.
// Аудио-поток: только фиксированные массивы (без выделений и блокировок). Параметры приходят через очередь команд движка
// (setExt выполняется в аудио-потоке), сглаживаются блоками по 16 сэмплов; смена типа / крутизны / стерео-режима идёт кроссфейдом.
// Телеметрия (спектр, АЧХ, динамический гейн) считается в UI-потоке из getExt(); с аудио-потоком связана только атомиками.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <vector>
#include "Effects.h"

namespace mdaw {

struct FxProEq : Effect {
    static constexpr int BANDS = 16, PER = 10, BASE = 16, STATE_N = BASE + BANDS * PER;   // 176 параметров сессии
    static constexpr int NPTS = 160, MAXSEC = 8, CTL = 16, RING = 2048;
    // раскладка телеметрии в getExt()
    static constexpr int T_DYN = 200, T_PRE = 256, T_POST = T_PRE + NPTS, T_RESP = T_POST + NPTS, T_BAND = T_RESP + NPTS, T_END = T_BAND + BANDS * NPTS;
    enum Type { BELL, LOWSHELF, HIGHSHELF, LOWCUT, HIGHCUT, NOTCH, BANDPASS, TILT, TYPES };
    enum Stereo { ST, LEFT, RIGHT, MID, SIDE };
    enum Field { F_USED, F_ON, F_TYPE, F_FREQ, F_GAIN, F_Q, F_SLOPE, F_STEREO, F_DYNRANGE, F_DYNTHRESH };

    struct Params {
        bool used = false, on = true; int type = BELL; float freq = 1000.f, gain = 0.f, q = 1.f; int slope = 1, stereo = ST;
        float dynRange = 0.f, dynThresh = -24.f;
    };
    /** Секция: SVF 2-го порядка (Cytomic) или TPT-звено 1-го порядка. y = m0*x + m1*band + m2*low. */
    struct Sec { double g = 0.1, k = 1.4, m0 = 1, m1 = 0, m2 = 0; bool one = false; double a1 = 0, a2 = 0, a3 = 0;
        void prep() { if (one) { a1 = g / (1.0 + g); } else { a1 = 1.0 / (1.0 + g * (g + k)); a2 = g * a1; a3 = g * a2; } }
        inline double tick(double x, double& z1, double& z2) const {
            if (one) { const double v = (x - z1) * a1, lp = v + z1; z1 = lp + v; return m0 * x + m2 * lp; }
            const double v3 = x - z2, v1 = a1 * z1 + a2 * v3, v2 = z2 + a2 * z1 + a3 * v3; z1 = 2 * v1 - z1; z2 = 2 * v2 - z2;
            return m0 * x + m1 * v1 + m2 * v2;
        }
    };
    struct Design { Sec s[MAXSEC]; int n = 0; double out = 1.0; };

    static int orderOf(int slope) { static const int o[7] = {1, 2, 3, 4, 6, 8, 16}; return o[std::max(0, std::min(6, slope))]; }
    static bool hasDynamics(int type) { return type == BELL || type == LOWSHELF || type == HIGHSHELF || type == TILT; }

    static void design(Design& d, int type, double freq, double gainDb, double q, int slope, double sr = SR) {
        constexpr double pi = 3.14159265358979323846, bwQ = 0.70710678118654752;
        freq = std::max(10.0, std::min(freq, sr * 0.49)); q = std::max(0.1, std::min(q, 30.0));
        const double t = std::tan(pi * freq / sr);
        const int N = orderOf(slope);
        d.n = 0; d.out = 1.0;
        auto add = [&](double g, double k, double m0, double m1, double m2, bool one) {
            Sec& s = d.s[d.n++]; s.g = g; s.k = k; s.m0 = m0; s.m1 = m1; s.m2 = m2; s.one = one; s.prep(); };
        // добротности Баттерворта; пользовательская Q масштабирует самую резонансную пару (Q = 0.707 -> плоский Баттерворт)
        auto butterQ = [&](int pair) { double v = 1.0 / (2.0 * std::sin((2 * pair + 1) * pi / (2.0 * N))); return pair == 0 ? v * (q / bwQ) : v; };
        if (type == BELL) { const double A = std::pow(10.0, gainDb / 40.0), k = 1.0 / (q * A); add(t, k, 1, k * (A * A - 1), 0, false); }
        else if (type == LOWCUT || type == HIGHCUT) {
            const bool hp = type == LOWCUT;
            for (int p = 0; p < N / 2; p++) { const double k = 1.0 / butterQ(p); if (hp) add(t, k, 1, -k, -1, false); else add(t, k, 0, 0, 1, false); }
            if (N & 1) { if (hp) add(t, 0, 1, 0, -1, true); else add(t, 0, 0, 0, 1, true); }
        } else if (type == NOTCH || type == BANDPASS) {
            const int n = std::max(1, (N + 1) / 2); const double k = 1.0 / q;
            for (int p = 0; p < n; p++) { if (type == NOTCH) add(t, k, 1, -k, 0, false); else add(t, k, 0, k, 0, false); }
        } else {   // Low / High Shelf и Tilt: полка Баттерворта порядка N, усиление делится между секциями
            const bool low = type == LOWSHELF;
            const double V = std::pow(10.0, gainDb / 20.0), shift = std::pow(V, 1.0 / (2.0 * N)), g = low ? t / shift : t * shift;
            const double A = std::pow(10.0, gainDb * 2.0 / N / 40.0);
            for (int p = 0; p < N / 2; p++) { const double k = 1.0 / butterQ(p);
                if (low) add(g, k, 1, k * (A - 1), A * A - 1, false); else add(g, k, A * A, k * (1 - A) * A, 1 - A * A, false); }
            if (N & 1) { const double V1 = std::pow(V, 1.0 / N); if (low) add(g, 0, 1, 0, V1 - 1, true); else add(g, 0, V1, 0, 1 - V1, true); }
            if (type == TILT) d.out = std::pow(10.0, -gainDb / 40.0);   // низы -G/2, верхи +G/2, на опорной частоте 0 дБ
        }
    }
    static double magDb(const Design& d, double f, double sr = SR) {
        constexpr double pi = 3.14159265358979323846;
        const double t = std::tan(pi * std::min(f, sr * 0.499) / sr);
        std::complex<double> h(d.out, 0.0);
        for (int i = 0; i < d.n; i++) {
            const Sec& s = d.s[i]; const double W = t / s.g; const std::complex<double> jw(0.0, W);
            if (s.one) h *= s.m0 + s.m2 / (1.0 + jw);
            else h *= s.m0 + (s.m1 * jw + s.m2) / std::complex<double>(1.0 - W * W, s.k * W);
        }
        return 20.0 * std::log10(std::max(std::abs(h), 1e-22));
    }
    static double pointFreq(int i) { return 20.0 * std::pow(1000.0, i / double(NPTS - 1)); }

    // ---------------- состояние
    Params prm[BANDS];
    int analyzerMode = 0, scaleIdx = 1, soloReq = 0;   // soloReq: 0 нет, k = полоса k-1

    struct Chain { Design d; int stereo = ST, type = BELL, slope = 1; double z1[2][MAXSEC] = {}, z2[2][MAXSEC] = {};
        void clear() { for (int c = 0; c < 2; c++) for (int s = 0; s < MAXSEC; s++) z1[c][s] = z2[c][s] = 0; }
        inline double run(int c, double x) { for (int s = 0; s < d.n; s++) x = d.s[s].tick(x, z1[c][s], z2[c][s]); return x * d.out; }
    };
    struct BandRt {
        Chain ch[2]; int cur = 0; float fade = 1.f, wet = 0.f;
        float lf = 0, gain = 0, lq = 0;                       // сглаженные log2(freq), gain, log2(q)
        float dF = -1e9f, dG = -1e9f, dQ = -1e9f;             // значения, для которых посчитаны коэффициенты
        Sec det; double dz1[2] = {}, dz2[2] = {}; double env = 0; float dyn = 0.f; bool live = false;
    } rt[BANDS];
    std::atomic<float> dynUi[BANDS];
    std::atomic<float> preRing[RING], postRing[RING];
    std::atomic<uint32_t> ringPos{0};
    float soloAmt = 0.f, gOut = 1.f, gMix = 1.f; int soloCur = -1; Sec soloSec[2]; double soloZ1[2][2] = {}, soloZ2[2][2] = {}; bool primed = false;

    FxProEq() {
        type = 27; p[0] = 0.5f; p[1] = 1.f;
        for (auto& a : dynUi) a.store(0.f);
        for (int i = 0; i < RING; i++) { preRing[i].store(0.f); postRing[i].store(0.f); }
    }
    void reset() override {
        for (auto& r : rt) { r.ch[0].clear(); r.ch[1].clear(); r.live = false; r.wet = 0; r.fade = 1; r.env = 0; r.dyn = 0; r.dz1[0] = r.dz1[1] = r.dz2[0] = r.dz2[1] = 0; }
        for (auto& a : dynUi) a.store(0.f);
        soloAmt = 0; soloCur = -1; primed = false;
    }

    // ---------------- параметры
    void setExt(int i, float v) override {
        if (!std::isfinite(v)) return;
        if (i == 0) analyzerMode = std::max(0, std::min(2, (int)std::lround(v)));
        else if (i == 1) scaleIdx = std::max(0, std::min(2, (int)std::lround(v)));
        else if (i == 2) soloReq = std::max(0, std::min(BANDS, (int)std::lround(v)));
        else if (i >= BASE && i < STATE_N) {
            Params& b = prm[(i - BASE) / PER];
            switch ((i - BASE) % PER) {
                case F_USED: b.used = v > 0.5f; break;
                case F_ON: b.on = v > 0.5f; break;
                case F_TYPE: b.type = std::max(0, std::min(TYPES - 1, (int)std::lround(v))); break;
                case F_FREQ: b.freq = clampf(v, 10.f, 22000.f); break;
                case F_GAIN: b.gain = clampf(v, -30.f, 30.f); break;
                case F_Q: b.q = clampf(v, 0.1f, 30.f); break;
                case F_SLOPE: b.slope = std::max(0, std::min(6, (int)std::lround(v))); break;
                case F_STEREO: b.stereo = std::max(0, std::min(4, (int)std::lround(v))); break;
                case F_DYNRANGE: b.dynRange = clampf(v, -24.f, 24.f); break;
                case F_DYNTHRESH: b.dynThresh = clampf(v, -60.f, 0.f); break;
            }
        }
    }
    float paramValue(int i) const {
        if (i == 0) return (float)analyzerMode;
        if (i == 1) return (float)scaleIdx;
        if (i == 2) return (float)soloReq;
        if (i < BASE || i >= STATE_N) return 0.f;
        const Params& b = prm[(i - BASE) / PER];
        switch ((i - BASE) % PER) {
            case F_USED: return b.used; case F_ON: return b.on; case F_TYPE: return (float)b.type; case F_FREQ: return b.freq;
            case F_GAIN: return b.gain; case F_Q: return b.q; case F_SLOPE: return (float)b.slope; case F_STEREO: return (float)b.stereo;
            case F_DYNRANGE: return b.dynRange; default: return b.dynThresh;
        }
    }

    // ---------------- аудио
    static inline void route(int stereo, float l, float r, float& a, float& b, int& nch) {
        nch = 1; b = 0;
        switch (stereo) { case LEFT: a = l; break; case RIGHT: a = r; break; case MID: a = 0.5f * (l + r); break; case SIDE: a = 0.5f * (l - r); break;
            default: a = l; b = r; nch = 2; }
    }
    static inline void unroute(int stereo, float d0, float d1, float& dl, float& dr) {
        switch (stereo) { case LEFT: dl = d0; dr = 0; break; case RIGHT: dl = 0; dr = d0; break; case MID: dl = d0; dr = d0; break; case SIDE: dl = d0; dr = -d0; break;
            default: dl = d0; dr = d1; }
    }
    static inline void chainDelta(Chain& c, float l, float r, float& dl, float& dr) {
        float a, b; int nch; route(c.stereo, l, r, a, b, nch);
        const float d0 = (float)(c.run(0, a) - a), d1 = nch == 2 ? (float)(c.run(1, b) - b) : 0.f;
        unroute(c.stereo, d0, d1, dl, dr);
    }
    static void flush(double& z) { if (!(std::fabs(z) > 1e-20) || !std::isfinite(z)) z = 0; }

    void processBand(int i, float* l, float* r, int n, float sm) {
        const Params& b = prm[i]; BandRt& s = rt[i];
        const float target = (b.used && b.on) ? 1.f : 0.f;
        if (target == 0.f && s.wet <= 0.f) { s.live = false; s.dyn = 0; s.env = 0; dynUi[i].store(0.f, std::memory_order_relaxed); return; }
        const float tlf = std::log2(b.freq), tlq = std::log2(b.q);
        if (!s.live) {   // полоса только что включилась: без пролёта параметров, чистые состояния
            s.lf = tlf; s.gain = b.gain; s.lq = tlq; s.cur = 0; s.fade = 1.f; s.env = 0; s.dyn = 0;
            s.ch[0].clear(); s.ch[0].type = b.type; s.ch[0].slope = b.slope; s.ch[0].stereo = b.stereo; s.dF = -1e9f;
            s.dz1[0] = s.dz1[1] = s.dz2[0] = s.dz2[1] = 0; s.live = true;
        }
        s.lf += (tlf - s.lf) * sm; s.gain += (b.gain - s.gain) * sm; s.lq += (tlq - s.lq) * sm;
        if (std::fabs(tlf - s.lf) < 1e-4f) s.lf = tlf;
        if (std::fabs(b.gain - s.gain) < 1e-3f) s.gain = b.gain;
        if (std::fabs(tlq - s.lq) < 1e-4f) s.lq = tlq;
        const float freq = std::pow(2.f, s.lf), q = std::pow(2.f, s.lq);

        {   // смена структуры: новая цепь стартует с нуля и плавно вытесняет старую
            Chain& c = s.ch[s.cur];
            if (s.fade >= 1.f && (c.type != b.type || c.slope != b.slope || c.stereo != b.stereo)) {
                s.cur ^= 1; Chain& nc = s.ch[s.cur]; nc.clear(); nc.type = b.type; nc.slope = b.slope; nc.stereo = b.stereo; s.fade = 0.f; s.dF = -1e9f;
            }
        }
        Chain& c = s.ch[s.cur];

        // динамика: детектор на частоте полосы, атака и релиз по периоду частоты
        float dynT = 0.f;
        if (b.dynRange != 0.f && hasDynamics(c.type)) {
            const double t = std::tan(3.14159265358979323846 * std::min<double>(freq, SR * 0.45) / SR);
            Sec& d = s.det; d.one = false; d.g = t;
            if (c.type == LOWSHELF) { d.k = 1.41421356; d.m0 = 0; d.m1 = 0; d.m2 = 1; }
            else if (c.type == HIGHSHELF) { d.k = 1.41421356; d.m0 = 1; d.m1 = -d.k; d.m2 = -1; }
            else { d.k = 1.0 / std::max(0.1f, c.type == TILT ? 0.5f : q); d.m0 = 0; d.m1 = d.k; d.m2 = 0; }
            d.prep();
            const float atS = clampf(2.f / freq, 0.003f, 0.030f), rlS = clampf(10.f / freq, 0.060f, 0.300f);
            const double at = 1.0 - std::exp(-1.0 / (atS * SR)), rl = 1.0 - std::exp(-1.0 / (rlS * SR));
            for (int k = 0; k < n; k++) {
                float a, bb; int nch; route(c.stereo, l[k], r[k], a, bb, nch);
                double y = d.tick(a, s.dz1[0], s.dz2[0]), pw = y * y;
                if (nch == 2) { const double y2 = d.tick(bb, s.dz1[1], s.dz2[1]); pw = std::max(pw, y2 * y2); }
                s.env += (pw - s.env) * (pw > s.env ? at : rl);
            }
            for (int k = 0; k < 2; k++) { flush(s.dz1[k]); flush(s.dz2[k]); }
            flush(s.env);
            const float over = 10.f * std::log10((float)(2.0 * s.env) + 1e-12f) - b.dynThresh;
            const float amt = over < -3.f ? 0.f : over < 3.f ? (over + 3.f) * (over + 3.f) / 12.f : over;
            dynT = std::copysign(std::min(std::fabs(b.dynRange), amt), b.dynRange);
        } else s.env = 0;
        s.dyn += (dynT - s.dyn) * std::min(1.f, sm * 4.f);
        if (std::fabs(s.dyn) < 1e-3f && dynT == 0.f) s.dyn = 0.f;
        dynUi[i].store(s.dyn, std::memory_order_relaxed);

        const float g = clampf(s.gain + s.dyn, -36.f, 36.f);
        if (s.dF != s.lf || std::fabs(s.dG - g) > 0.005f || s.dQ != s.lq) { design(c.d, c.type, freq, g, q, c.slope); s.dF = s.lf; s.dG = g; s.dQ = s.lq; }

        const float wStep = 1.f / (0.010f * SR), fStep = 1.f / (0.015f * SR);
        for (int k = 0; k < n; k++) {
            float dl, dr; chainDelta(c, l[k], r[k], dl, dr);
            if (s.fade < 1.f) { float ol, orr; chainDelta(s.ch[s.cur ^ 1], l[k], r[k], ol, orr); dl = ol + (dl - ol) * s.fade; dr = orr + (dr - orr) * s.fade; s.fade = std::min(1.f, s.fade + fStep); }
            s.wet = target > s.wet ? std::min(target, s.wet + wStep) : std::max(target, s.wet - wStep);
            l[k] += dl * s.wet; r[k] += dr * s.wet;
        }
        for (int ch = 0; ch < 2; ch++) for (int q2 = 0; q2 < MAXSEC; q2++) { flush(c.z1[ch][q2]); flush(c.z2[ch][q2]); }
        if (!std::isfinite(l[n - 1]) || !std::isfinite(r[n - 1])) { s.live = false; s.wet = 0; for (int k = 0; k < n; k++) l[k] = r[k] = 0.f; }
    }

    void process(float* l, float* r, int n, const FxCtx&) override {
        const float outT = std::pow(10.f, (v(0) - 0.5f) * 48.f / 20.f), mixT = v(1);
        if (!primed) { gOut = outT; gMix = mixT; primed = true; }
        float maxGr = 0.f;
        for (int off = 0; off < n; off += CTL) {
            const int m = std::min(CTL, n - off); float* L = l + off; float* R = r + off; float dl[CTL], dr[CTL];
            const float sm = 1.f - std::exp(-(float)m / (0.012f * SR));
            uint32_t wp = ringPos.load(std::memory_order_relaxed);
            for (int k = 0; k < m; k++) {
                if (!std::isfinite(L[k])) L[k] = 0.f;
                if (!std::isfinite(R[k])) R[k] = 0.f;
                dl[k] = L[k]; dr[k] = R[k];
                preRing[(wp + k) & (RING - 1)].store(0.5f * (L[k] + R[k]), std::memory_order_relaxed);
            }
            for (int i = 0; i < BANDS; i++) { processBand(i, L, R, m, sm); maxGr = std::max(maxGr, -rt[i].dyn); }
            const float go = gOut + (outT - gOut) * sm, mx = gMix + (mixT - gMix) * sm;
            for (int k = 0; k < m; k++) {
                const float a = (float)(k + 1) / m, og = gOut + (go - gOut) * a, mg = gMix + (mx - gMix) * a;
                L[k] = (dl[k] + (L[k] - dl[k]) * mg) * og; R[k] = (dr[k] + (R[k] - dr[k]) * mg) * og;
            }
            gOut = std::fabs(outT - go) < 1e-5f ? outT : go; gMix = std::fabs(mixT - mx) < 1e-5f ? mixT : mx;
            processSolo(L, R, dl, dr, m);
            for (int k = 0; k < m; k++) {
                if (std::fabs(L[k]) < 1e-15f) L[k] = 0.f;
                if (std::fabs(R[k]) < 1e-15f) R[k] = 0.f;
                postRing[(wp + k) & (RING - 1)].store(0.5f * (L[k] + R[k]), std::memory_order_relaxed);
            }
            ringPos.store(wp + m, std::memory_order_release);
        }
        meter = maxGr;
    }

    /** Band Solo: слушаем область полосы, выделенную из входного (сухого) сигнала. */
    void processSolo(float* l, float* r, const float* dl, const float* dr, int n) {
        const int want = (soloReq > 0 && prm[soloReq - 1].used) ? soloReq - 1 : -1;
        if (soloCur != want && soloAmt <= 0.f) { soloCur = want; for (int c = 0; c < 2; c++) for (int k = 0; k < 2; k++) soloZ1[c][k] = soloZ2[c][k] = 0; }
        const float target = (want >= 0 && soloCur == want) ? 1.f : 0.f;
        if (soloCur < 0 || (target == 0.f && soloAmt <= 0.f)) return;
        const Params& b = prm[soloCur];
        Design d;   // на стеке
        if (b.type == LOWCUT || b.type == LOWSHELF) design(d, HIGHCUT, b.freq, 0, 0.70710678, 3);
        else if (b.type == HIGHCUT || b.type == HIGHSHELF) design(d, LOWCUT, b.freq, 0, 0.70710678, 3);
        else design(d, BANDPASS, b.freq, 0, b.type == TILT ? 0.5f : b.q, 1);
        const float step = 1.f / (0.010f * SR);
        for (int k = 0; k < n; k++) {
            float a, bb; int nch; route(b.stereo, dl[k], dr[k], a, bb, nch);
            double y0 = a, y1 = bb;
            for (int s = 0; s < d.n && s < 2; s++) { y0 = d.s[s].tick(y0, soloZ1[0][s], soloZ2[0][s]); if (nch == 2) y1 = d.s[s].tick(y1, soloZ1[1][s], soloZ2[1][s]); }
            float sl, sr_; unroute(b.stereo, (float)y0, (float)y1, sl, sr_);
            soloAmt = target > soloAmt ? std::min(1.f, soloAmt + step) : std::max(0.f, soloAmt - step);
            l[k] += (sl - l[k]) * soloAmt; r[k] += (sr_ - r[k]) * soloAmt;
        }
        for (int c = 0; c < 2; c++) for (int s = 0; s < 2; s++) { flush(soloZ1[c][s]); flush(soloZ2[c][s]); }
    }

    // ---------------- телеметрия (только UI-поток)
    mutable std::vector<float> tele;
    mutable uint32_t lastPos = 0;

    void spectrum(const std::atomic<float>* ring, uint32_t pos, float* out) const {
        std::vector<std::complex<float>> a(RING);
        for (int i = 0; i < RING; i++) a[i] = ring[(pos + i) & (RING - 1)].load(std::memory_order_relaxed) * (0.5f - 0.5f * std::cos(TWO_PI_F * i / (RING - 1)));
        for (int i = 1, j = 0; i < RING; i++) { int bit = RING >> 1; for (; j & bit; bit >>= 1) j ^= bit; j ^= bit; if (i < j) std::swap(a[i], a[j]); }
        for (int len = 2; len <= RING; len <<= 1) {
            const std::complex<float> wl(std::cos(-TWO_PI_F / len), std::sin(-TWO_PI_F / len));
            for (int i = 0; i < RING; i += len) { std::complex<float> w(1, 0);
                for (int j = 0; j < len / 2; j++) { auto u = a[i + j], t = a[i + j + len / 2] * w; a[i + j] = u + t; a[i + j + len / 2] = u - t; w *= wl; } }
        }
        const float binHz = (float)SR / RING, norm = 4.f / RING;
        auto mag = [&](int k) { return std::abs(a[std::max(0, std::min(RING / 2, k))]) * norm; };
        const double half = std::pow(1000.0, 0.5 / (NPTS - 1));
        for (int i = 0; i < NPTS; i++) {
            const double f = pointFreq(i); const int k0 = (int)std::ceil(f / half / binHz), k1 = (int)std::floor(f * half / binHz);
            float m = 0.f;
            if (k1 >= k0) { for (int k = k0; k <= k1; k++) m = std::max(m, mag(k)); }
            else { const double x = f / binHz; const int k = (int)x; const float fr = (float)(x - k); m = mag(k) * (1.f - fr) + mag(k + 1) * fr; }
            out[i] = std::max(-120.f, linToDb(m));
        }
    }
    void refreshTelemetry() const {
        tele.assign(T_END - T_PRE, 0.f);
        const uint32_t pos = ringPos.load(std::memory_order_acquire);
        float* pre = tele.data(); float* post = pre + NPTS; float* resp = post + NPTS; float* bands = resp + NPTS;
        if (pos != lastPos) { spectrum(preRing, pos, pre); spectrum(postRing, pos, post); lastPos = pos; }
        else for (int i = 0; i < NPTS; i++) pre[i] = post[i] = -120.f;   // эффект не обрабатывается: спектра нет
        for (int b = 0; b < BANDS; b++) {
            const Params& p_ = prm[b]; if (!p_.used) continue;
            Design d; design(d, p_.type, p_.freq, clampf(p_.gain + dynUi[b].load(std::memory_order_relaxed), -36.f, 36.f), p_.q, p_.slope);
            for (int i = 0; i < NPTS; i++) { const float db = (float)magDb(d, pointFreq(i)); bands[b * NPTS + i] = db; if (p_.on) resp[i] += db; }
        }
    }
    float getExt(int i) const override {
        if (i >= 0 && i < STATE_N) return paramValue(i);
        if (i >= T_DYN && i < T_DYN + BANDS) return dynUi[i - T_DYN].load(std::memory_order_relaxed);
        if (i >= T_PRE && i < T_END) { if (i == T_PRE || tele.empty()) refreshTelemetry(); return tele[i - T_PRE]; }
        return 0.f;
    }
};

}  // namespace mdaw
