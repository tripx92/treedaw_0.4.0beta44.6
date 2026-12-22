// Pro-Q Studio (FX 26): устойчивость, точность АЧХ, Mid/Side, динамика, соло, телеметрия, отсутствие выделений в process().
#include "Engine.h"
#include "MultiFx.h"
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <new>
using namespace mdaw;

static std::atomic<long> gAllocs{0};
static bool gCount = false;
void* operator new(std::size_t n) { if (gCount) gAllocs++; void* p = std::malloc(n ? n : 1); if (!p) std::abort(); return p; }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
using EQ = FxProEq;
using Ptr = std::unique_ptr<EQ>;

static Ptr make() { return Ptr(static_cast<EQ*>(makeEffect(27))); }
static void band(EQ& e, int b, int type, float freq, float gain = 0, float q = 1.f, int slope = 1, int stereo = EQ::ST, float range = 0, float thresh = -24) {
    const int o = EQ::BASE + b * EQ::PER;
    const float v[EQ::PER] = {1, 1, (float)type, freq, gain, q, (float)slope, (float)stereo, range, thresh};
    for (int i = 0; i < EQ::PER; i++) e.setExt(o + i, v[i]);
}
static void run(EQ& e, std::vector<float>& l, std::vector<float>& r, int block = 256) {
    FxCtx c{120.0, 0.0};
    for (size_t o = 0; o < l.size(); o += block) e.process(&l[o], &r[o], (int)std::min<size_t>(block, l.size() - o), c);
}
static std::vector<float> sine(double f, float amp, int n) { std::vector<float> v(n); for (int i = 0; i < n; i++) v[i] = amp * (float)std::sin(2 * 3.14159265358979323846 * f * i / 48000.0); return v; }
static double rmsTail(const std::vector<float>& v) { double s = 0; size_t a = v.size() / 2; for (size_t i = a; i < v.size(); i++) s += (double)v[i] * v[i]; return std::sqrt(s / (v.size() - a)); }
/** Измеренное по звуку усиление на частоте f, дБ. */
static double gainAt(EQ& e, double f, float amp = 0.25f) {
    e.reset(); auto l = sine(f, amp, 48000), r = l; const double in = rmsTail(l); run(e, l, r);
    return 20 * std::log10(rmsTail(l) / in + 1e-12);
}
static bool clean(const std::vector<float>& v) {
    for (float x : v) if (!std::isfinite(x) || (x != 0.f && std::fpclassify(x) == FP_SUBNORMAL)) return false;
    return true;
}

int main() {
    CK(FX_COUNT == 28, "FX_COUNT");
    // ---------------- 1. все типы, крутизны и стерео-режимы: шум, импульс, тишина
    {
        bool ok = true; unsigned rng = 1;
        for (int type = 0; type < EQ::TYPES; type++) for (int slope = 0; slope < 7; slope++) {
            auto e = make();
            for (int b = 0; b < EQ::BANDS; b++) band(*e, b, type, b == 0 ? 10.f : b == 1 ? 22000.f : 40.f * (b + 1) * (b + 1), 30.f, b % 2 ? 30.f : 0.1f, slope, b % 5, b % 3 ? 24.f : -24.f, -60.f);
            std::vector<float> l(4096), r(4096);
            for (auto& x : l) x = (float)((rng = rng * 1664525u + 1013904223u) >> 8) / 8388608.f - 1.f;
            r = l; std::reverse(r.begin(), r.end()); run(*e, l, r, 97); ok &= clean(l) && clean(r);
            std::fill(l.begin(), l.end(), 0.f); r = l; l[0] = r[0] = 1.f; run(*e, l, r); ok &= clean(l) && clean(r);
        }
        CK(ok, "no NaN/Inf/denormals on noise and impulse");
        auto e = make(); band(*e, 0, EQ::BELL, 30.f, 24.f, 5.f); band(*e, 1, EQ::LOWCUT, 20.f, 0, 0.7f, 6);
        std::vector<float> l(48000 * 20, 0.f), r = l; l[0] = r[0] = 1.f; run(*e, l, r); CK(clean(l) && clean(r), "tail into silence is denormal-free");
        CK(l.back() == 0.f, "silence settles to exact zero");
        std::vector<float> bad(512, std::nanf("")), bad2(512, INFINITY); run(*e, bad, bad2); CK(clean(bad) && clean(bad2), "NaN/Inf input is sanitised");
    }
    // ---------------- 2. точность АЧХ (измерение по звуку и телеметрия)
    {
        auto e = make(); band(*e, 0, EQ::BELL, 1000.f, 6.f, 1.f);
        const double g1 = gainAt(*e, 1000), g2 = gainAt(*e, 50), g3 = gainAt(*e, 16000);
        printf("bell +6: 1k %.3f  50 %.3f  16k %.3f dB\n", g1, g2, g3);
        CK(std::fabs(g1 - 6.0) < 0.1 && std::fabs(g2) < 0.15 && std::fabs(g3) < 0.15, "bell +6 dB at 1 kHz");

        auto hp = make(); band(*hp, 0, EQ::LOWCUT, 100.f, 0, 0.70710678f, 3);   // 24 дБ/окт
        const double a = gainAt(*hp, 100), b = gainAt(*hp, 50), c = gainAt(*hp, 25), d = gainAt(*hp, 1000);
        printf("lowcut 24: 100 %.2f  50 %.2f  25 %.2f  1k %.2f dB\n", a, b, c, d);
        CK(std::fabs(a + 3.01) < 0.15, "low cut -3 dB at corner");
        CK(std::fabs(b + 24.1) < 0.4 && std::fabs(c + 48.2) < 0.6 && std::fabs(d) < 0.05, "low cut 24 dB/oct");

        for (int slope = 0; slope < 7; slope++) {   // наклон каждой ступени: на двух октавах ниже среза
            EQ::Design ds; EQ::design(ds, EQ::LOWCUT, 1000, 0, 0.70710678, slope);
            const double per = EQ::magDb(ds, 125) - EQ::magDb(ds, 62.5), want = 6.02 * EQ::orderOf(slope);
            CK(std::fabs(per - want) < want * 0.03 + 0.2, "cut slope per octave");
            CK(std::fabs(EQ::magDb(ds, 1000) + 3.01) < 0.05, "cut -3 dB at corner for every slope");
        }
        for (int slope = 0; slope < 7; slope++) {
            auto t = make(); band(*t, 0, EQ::TILT, 1000.f, 12.f, 0.70710678f, slope);
            const double lo = gainAt(*t, 30), mid = gainAt(*t, 1000), hi = gainAt(*t, 18000);
            CK(std::fabs(lo + 6) < 0.3 && std::fabs(mid) < 0.1 && std::fabs(hi - 6) < 0.3, "tilt shelf -G/2, 0, +G/2");
        }
        auto ls = make(); band(*ls, 0, EQ::LOWSHELF, 200.f, 9.f, 0.70710678f, 1); CK(std::fabs(gainAt(*ls, 25) - 9) < 0.2 && std::fabs(gainAt(*ls, 8000)) < 0.1 && std::fabs(gainAt(*ls, 200) - 4.5) < 0.2, "low shelf");
        auto nt = make(); band(*nt, 0, EQ::NOTCH, 1000.f, 0, 2.f); CK(gainAt(*nt, 1000) < -40, "notch");

        // АЧХ из телеметрии совпадает со звуком
        std::vector<float> tb(EQ::T_END); for (int i = 0; i < EQ::T_END; i++) tb[i] = e->getExt(i);
        double worst = 0;
        for (int i = 10; i < EQ::NPTS - 10; i += 13) worst = std::max(worst, std::fabs(tb[EQ::T_RESP + i] - gainAt(*e, EQ::pointFreq(i))));
        CK(worst < 0.15, "telemetry response matches audio");
    }
    // ---------------- 3. Mid/Side и L/R
    {
        auto e = make(); band(*e, 0, EQ::BELL, 1000.f, 12.f, 1.f, 1, EQ::MID);
        auto l = sine(1000, 0.3f, 24000), r = l; for (auto& x : r) x = -x; const auto l0 = l, r0 = r; run(*e, l, r);
        double diff = 0; for (size_t i = 0; i < l.size(); i++) diff = std::max(diff, (double)std::max(std::fabs(l[i] - l0[i]), std::fabs(r[i] - r0[i])));
        CK(diff < 1e-6, "Mid band leaves a Side-only signal untouched");
        auto s = make(); band(*s, 0, EQ::BELL, 1000.f, 12.f, 1.f, 1, EQ::SIDE);
        auto a = sine(1000, 0.1f, 24000), b = a; run(*s, a, b); CK(std::fabs(rmsTail(a) - 0.1 / std::sqrt(2.0)) < 1e-5, "Side band leaves a Mid-only signal untouched");
        auto c = sine(1000, 0.1f, 24000), d = c; for (auto& x : d) x = -x; s->reset(); run(*s, c, d);
        CK(std::fabs(20 * std::log10(rmsTail(c) / (0.1 / std::sqrt(2.0))) - 12) < 0.1, "Side band boosts Side");
        auto lf = make(); band(*lf, 0, EQ::BELL, 1000.f, 12.f, 1.f, 1, EQ::LEFT);
        auto p = sine(1000, 0.1f, 24000), q = p; run(*lf, p, q);
        CK(rmsTail(p) > 0.25 && std::fabs(rmsTail(q) - 0.1 / std::sqrt(2.0)) < 1e-6, "Left only");
    }
    // ---------------- 4. динамика
    {
        auto e = make(); band(*e, 0, EQ::BELL, 1000.f, 0.f, 1.f, 1, EQ::ST, -12.f, -30.f);
        const double loud = gainAt(*e, 1000, 0.8f);
        CK(std::fabs(e->getExt(EQ::T_DYN) + 12) < 0.5 && e->meter > 11.f, "dynamic telemetry reports the reduction");
        const double quiet = gainAt(*e, 1000, 0.003f);
        printf("dynamic: loud %.2f dB, quiet %.2f dB\n", loud, quiet);
        CK(std::fabs(loud + 12) < 0.5, "loud input is reduced"); CK(std::fabs(quiet) < 0.05, "quiet input is untouched");
        auto up = make(); band(*up, 0, EQ::BELL, 1000.f, 0.f, 1.f, 1, EQ::ST, 9.f, -30.f); CK(std::fabs(gainAt(*up, 1000, 0.2f) - 9) < 0.5, "upward expansion");
    }
    // ---------------- соло, Output / Mix, плавность переключений
    {
        auto e = make(); band(*e, 0, EQ::BELL, 1000.f, 6.f, 4.f);
        e->setExt(2, 1.f); CK(std::fabs(gainAt(*e, 1000)) < 0.1 && gainAt(*e, 100) < -30, "solo passes only the band region");
        e->setExt(2, 0.f); e->p[1] = 0.f; CK(std::fabs(gainAt(*e, 1000)) < 0.01, "mix 0% is dry");
        e->p[1] = 1.f; e->p[0] = 0.75f; CK(std::fabs(gainAt(*e, 1000) - 18) < 0.1, "output +12 dB");

        auto z = make(); band(*z, 0, EQ::BELL, 200.f, 0.f, 2.f);
        auto l = sine(200, 0.25f, 48000), r = l; FxCtx c{120.0, 0.0};
        for (int o = 0, k = 0; o < 48000; o += 480, k++) {
            if (k == 20) z->setExt(EQ::BASE + EQ::F_GAIN, 18.f);
            if (k == 45) z->setExt(EQ::BASE + EQ::F_TYPE, (float)EQ::NOTCH);
            if (k == 70) z->setExt(EQ::BASE + EQ::F_ON, 0.f);
            z->process(&l[o], &r[o], 480, c);
        }
        float step = 0; for (int i = 1; i < 48000; i++) step = std::max(step, std::fabs(l[i] - l[i - 1]));
        CK(step < 0.075f, "no clicks on gain / type / bypass changes");   // синус 2.0 (+18 дБ) на 200 Гц даёт шаг ~0.052
    }
    // ---------------- телеметрия спектра и отсутствие выделений памяти
    {
        auto e = make(); for (int b = 0; b < EQ::BANDS; b++) band(*e, b, b % EQ::TYPES, 50.f * (b + 1), 6.f, 1.f, b % 7, b % 5, -6.f);
        auto l = sine(1000, 0.5f, 48000), r = l; FxCtx c{120.0, 0.0};
        gCount = true; for (int o = 0; o < 48000; o += 192) e->process(&l[o], &r[o], 192, c); e->setExt(2, 3.f); e->process(&l[0], &r[0], 4096, c); gCount = false;
        CK(gAllocs.load() == 0, "process() does not allocate");
        auto f = make(); auto a = sine(1000, 0.5f, 9600), b2 = a; run(*f, a, b2);
        std::vector<float> tb(EQ::T_END); for (int i = 0; i < EQ::T_END; i++) tb[i] = f->getExt(i);
        int best = 0; for (int i = 1; i < EQ::NPTS; i++) if (tb[EQ::T_POST + i] > tb[EQ::T_POST + best]) best = i;
        CK(std::fabs(EQ::pointFreq(best) / 1000.0 - 1.0) < 0.06 && std::fabs(tb[EQ::T_POST + best] + 6) < 2.0, "spectrum peak at 1 kHz / -6 dBFS");
        CK(f->getExt(EQ::T_PRE) <= -119.f, "spectrum goes silent when processing stops");
    }
    // ---------------- через движок: слот, команды, getFxExt
    {
        auto en = std::make_unique<Engine>();
        std::vector<float> out(512 * 2); en->process(out.data(), 512, nullptr, 0);
        en->cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); en->setEffect(0, 0, 27);
        const int last = EQ::BASE + 15 * EQ::PER + EQ::F_DYNTHRESH;
        en->cmd(OP_FX_EXT, 0, 0, last, -33.f, 0); en->process(out.data(), 512, nullptr, 0);
        std::vector<float> tb(EQ::T_END);
        CK(en->getFxExt(0, 0, tb.data(), EQ::T_END), "getFxExt"); CK(tb[last] == -33.f, "all 16 bands reachable through the command queue");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
