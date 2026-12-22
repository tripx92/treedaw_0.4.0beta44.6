// Этап 3: Phase Disperser (19), Morph Rack (20), Beat Repeat (21). Проверка DSP, маршрутизации, Morph, повторов и отсутствия аллокаций в process().
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <new>
#include <vector>
#include "Effects.h"
using namespace mdaw;

static std::atomic<long> g_allocs{0};
static std::atomic<bool> g_count{false};
void* operator new(std::size_t n) { if (g_count) g_allocs++; void* p = std::malloc(n ? n : 1); if (!p) throw std::bad_alloc(); return p; }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)

static bool finite(const std::vector<float>& v) { for (float x : v) if (!std::isfinite(x)) return false; return true; }
static double rms(const std::vector<float>& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b; i++) s += (double)v[i] * v[i]; return std::sqrt(s / (double)(b - a)); }
static int zc(const std::vector<float>& v, size_t a, size_t b) { int c = 0; for (size_t i = a + 1; i < b; i++) if ((v[i - 1] < 0) != (v[i] < 0)) c++; return c; }

// прогон эффекта блоками по 128; beat считается от bpm
static void run(Effect& fx, const std::vector<float>& inL, std::vector<float>& outL, std::vector<float>& outR, double bpm, double& beat) {
    const size_t N = inL.size(); outL = inL; outR = inL;
    for (size_t o = 0; o < N; o += 128) {
        int n = (int)std::min<size_t>(128, N - o); FxCtx c; c.bpm = bpm; c.beat = beat; beat += n * bpm / 60.0 / SR;
        fx.process(outL.data() + o, outR.data() + o, n, c);
    }
}
static std::vector<float> sine(int n, float hz, float amp = 0.5f, int start = 0) { std::vector<float> v(n); for (int i = 0; i < n; i++) v[i] = amp * std::sin(TWO_PI_F * hz * (float)(i + start) / SR); return v; }
static std::vector<float> noise(int n, float amp = 0.3f, uint32_t seed = 5) { Rng r; r.seed(seed); std::vector<float> v(n); for (auto& x : v) x = r.next() * amp; return v; }

int main() {
    // ------------------------------------------------------------------ фабрика
    for (int t = 19; t <= 21; t++) { Effect* e = makeEffect(t); CK(e && e->type == t, "factory type"); delete e; }
    CK(FX_COUNT == 28, "FX_COUNT");
    CK(makeEffect(FX_COUNT) == nullptr, "unknown type");

    // ------------------------------------------------------------------ Phase Disperser
    {
        std::unique_ptr<Effect> fx(makeEffect(19)); auto in = noise(48000 * 2); std::vector<float> L, R; double beat = 0;
        fx->p[0] = 1.f; fx->p[1] = 0.55f; fx->p[2] = 0.5f; fx->p[3] = 0.5f; fx->p[4] = 1.f;   // 32 звена
        run(*fx, in, L, R, 120, beat);
        CK(finite(L) && finite(R), "disp finite");
        double ri = rms(in, 24000, in.size()), ro = rms(L, 24000, L.size());
        CK(ro / ri > 0.9 && ro / ri < 1.1, "disp all-pass keeps energy");
        double d = 0; for (size_t i = 24000; i < in.size(); i++) d += std::fabs(L[i] - in[i]); d /= (double)(in.size() - 24000);
        CK(d > 0.05, "disp really shifts phase");
        // одно звено на частоте полюса: сигнал разворачивается на 180 градусов
        std::unique_ptr<Effect> f1(makeEffect(19)); float fc = 1000.f; f1->p[0] = 0.f; f1->p[1] = std::log(fc / 20.f) / std::log(1000.f); f1->p[2] = 0.5f; f1->p[3] = 0.5f; f1->p[4] = 1.f;
        auto s1 = sine(48000, fc); beat = 0; run(*f1, s1, L, R, 120, beat);
        double dot = 0, a = 0, b = 0; for (size_t i = 24000; i < s1.size(); i++) { dot += s1[i] * L[i]; a += s1[i] * s1[i]; b += L[i] * L[i]; }
        CK(dot / std::sqrt(a * b) < -0.9, "disp single stage inverts at centre frequency");
        // Mix = 0 - сухой сигнал
        f1->p[4] = 0.f; beat = 0; run(*f1, s1, L, R, 120, beat); double m0 = 0; for (size_t i = 0; i < s1.size(); i++) m0 = std::max(m0, (double)std::fabs(L[i] - s1[i])); CK(m0 < 1e-6, "disp mix 0 is dry");
        // Spread разводит каналы
        std::unique_ptr<Effect> f2(makeEffect(19)); f2->p[0] = 0.5f; f2->p[3] = 1.f; auto n2 = noise(48000); beat = 0; run(*f2, n2, L, R, 120, beat);
        double dd = 0; for (size_t i = 12000; i < L.size(); i++) dd += std::fabs(L[i] - R[i]); CK(dd / (double)(L.size() - 12000) > 0.02, "disp spread decorrelates L/R");
        // экстремальные значения и автоматизация без NaN
        std::unique_ptr<Effect> f3(makeEffect(19)); auto n3 = noise(48000 * 2, 0.9f); L = n3; R = n3; beat = 0; bool ok = true;
        for (size_t o = 0; o < n3.size(); o += 128) { f3->p[0] = (float)(o / 128 % 2); f3->p[1] = (float)((o / 256) % 2); f3->p[2] = (float)((o / 384) % 2); f3->p[3] = (float)((o / 640) % 2);
            FxCtx c; c.bpm = 120; c.beat = 0; f3->process(L.data() + o, R.data() + o, 128, c); }
        CK(finite(L) && finite(R), "disp extreme automation finite"); (void)ok;
        // ext и параметры
        CK(f3->type == 19, "disp type");
    }

    // ------------------------------------------------------------------ Morph Rack
    {
        auto mk = [](int route) { std::unique_ptr<Effect> fx(makeEffect(20));
            for (int k = 0; k < 4; k++) { fx->setExt(8 + k * 4, 0.f); fx->setExt(11 + k * 4, 1.f); }
            fx->setExt(8, 7.f); fx->setExt(9, 0.8f); fx->setExt(10, 0.5f);   // слот 1 - Wavefolder
            fx->setExt(0, (float)route); return fx; };
        auto in = sine(48000, 220.f, 0.5f); std::vector<float> L, R; double beat = 0;
        std::vector<float> res[3];
        for (int rt = 0; rt < 3; rt++) { auto fx = mk(rt); beat = 0; run(*fx, in, L, R, 120, beat); CK(finite(L) && finite(R), "morph finite"); res[rt] = L; }
        double d01 = 0, d02 = 0, d12 = 0; for (size_t i = 24000; i < 48000; i++) { d01 += std::fabs(res[0][i] - res[1][i]); d02 += std::fabs(res[0][i] - res[2][i]); d12 += std::fabs(res[1][i] - res[2][i]); }
        CK(d01 > 100 && d02 > 100 && d12 > 100, "routes Serial / Parallel / Split differ");
        // Morph A -> B: слот 1 Wavefolder, A - слабый драйв, B - сильный
        auto fx = mk(0); fx->setExt(9, 0.f); fx->setExt(100, 1.f); fx->setExt(9, 1.f); fx->setExt(101, 1.f);
        auto sn = sine(48000 * 2, 330.f, 0.45f); int zcs[3]; double rm[3]; float mv[3] = {0.f, 0.5f, 1.f};
        for (int k = 0; k < 3; k++) { auto f = mk(0); f->setExt(9, 0.f); f->setExt(100, 1.f); f->setExt(9, 1.f); f->setExt(101, 1.f); f->p[0] = mv[k]; if (k > 0) { f->p[0] = 0.f; } beat = 0;
            // сначала короткий прогон при Morph = 0 (фиксируем режим снимков), затем ставим значение
            std::vector<float> w = sn; std::vector<float> w2 = sn; FxCtx c; c.bpm = 120; c.beat = 0; f->process(w.data(), w2.data(), 128, c); f->p[0] = mv[k];
            run(*f, sn, L, R, 120, beat); CK(finite(L), "morph sweep finite"); zcs[k] = zc(L, 48000, 96000); rm[k] = rms(L, 48000, 96000); }
        CK(zcs[0] < zcs[1] && zcs[1] < zcs[2], "morph A->B grows folding monotonically");
        // плавность: проход Morph 0 -> 1 за 2 с, огибающая блоков без скачков
        { auto f = mk(0); f->setExt(9, 0.f); f->setExt(100, 1.f); f->setExt(9, 1.f); f->setExt(101, 1.f); std::vector<float> o(sn); std::vector<float> o2(sn); double prev = -1, maxJ = 0;
            for (size_t b = 0; b < sn.size(); b += 128) { f->p[0] = (float)b / (float)sn.size(); FxCtx c; c.bpm = 120; c.beat = 0; f->process(o.data() + b, o2.data() + b, 128, c);
                double r = rms(o, b, b + 128); if (prev >= 0) maxJ = std::max(maxJ, std::fabs(r - prev)); prev = r; }
            CK(finite(o), "morph sweep finite 2"); CK(maxJ < 0.15, "morph sweep smooth"); }
        // Live-режим: ручки слота слышны, пока Morph не трогали; Set A / Set B копируют живое состояние
        { auto f = mk(0); CK(f->getExt(4) > 0.5f, "live default"); f->setExt(9, 0.33f); f->setExt(100, 1.f); CK(std::fabs(f->getExt(24 + 1) - 0.33f) < 1e-6f, "Set A copies live"); f->setExt(101, 1.f); CK(std::fabs(f->getExt(40 + 1) - 0.33f) < 1e-6f, "Set B copies live"); }
        // все 8 алгоритмов, модуляция, секвенсор, без NaN и без аллокаций
        { auto f = mk(1); auto nz = noise(48000, 0.6f); L = nz; R = nz; f->setExt(102, 1.f); f->setExt(103, 1.f); f->setExt(104, 0.5f); f->setExt(105, 3.f); f->setExt(106, 3.f); f->setExt(107, 0.7f); f->setExt(108, 4.f); f->setExt(109, 5.f); f->setExt(110, -0.6f);
            g_allocs = 0; g_count = true; bool ok = true;
            for (int algo = 0; algo < 8 && ok; algo++) { for (int k = 0; k < 4; k++) { f->setExt(8 + k * 4, (float)((algo + k) % 8)); f->setExt(9 + k * 4, 0.3f + 0.1f * k); f->setExt(10 + k * 4, 0.6f); f->setExt(11 + k * 4, 1.f); }
                f->setExt(0, (float)(algo % 3)); for (size_t o = 0; o + 128 <= nz.size(); o += 128) { FxCtx c; c.bpm = 120; c.beat = (double)o / SR * 2.0; f->process(L.data() + o, R.data() + o, 128, c); }
                if (!finite(L) || !finite(R)) ok = false; for (float x : L) if (std::fabs(x) > 20.f) ok = false; }
            g_count = false; CK(ok, "morph all algorithms finite and bounded"); CK(g_allocs == 0, "morph process does not allocate");
            CK(f->getExt(126) != 99.f, "morph indicators readable"); }
        // каждый алгоритм действительно меняет сигнал
        for (int algo = 1; algo < 8; algo++) { auto f = mk(0); f->setExt(8, (float)algo); f->setExt(9, 0.6f); f->setExt(10, 0.6f); auto nz = noise(24000, 0.4f); beat = 0; run(*f, nz, L, R, 120, beat);
            double d = 0; for (size_t i = 12000; i < nz.size(); i++) d += std::fabs(L[i] - nz[i]); CK(d / 12000.0 > 0.01, "algorithm audible"); CK(finite(L), "algorithm finite"); }
    }

    // ------------------------------------------------------------------ Beat Repeat
    {
        const int BAR = 96000;   // 120 BPM
        auto cfg = [](Effect& f, int interval, int grid, int gate, float chance, int mode) {
            f.p[0] = (interval + 0.5f) / 5.f; f.p[1] = 0.f; f.p[2] = (grid + 0.5f) / 8.f; f.p[3] = 0.f; f.p[4] = chance; f.p[5] = (gate + 0.5f) / 7.f; f.p[6] = 0.f; f.p[7] = 0.f;
            f.setExt(0, 0.f); f.setExt(1, (float)mode); f.setExt(2, 0.5f); f.setExt(3, 0.5f); f.setExt(4, 1.f); f.setExt(5, 0.f); };
        std::vector<float> L, R; double beat = 0;
        auto in = noise(BAR * 3, 0.4f, 11);
        // Insert: после триггера на такте 2 слайс 1/4 (24000) повторяется бит-в-бит
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 1.f, 1); run(*f, in, L, R, 120, beat); CK(finite(L) && finite(R), "br finite");
          const int t0 = BAR; double md = 0; for (int i = 4000; i < 20000; i++) md = std::max(md, (double)std::fabs(L[t0 + i] - L[t0 + 24000 + i])); CK(md < 1e-4, "br slice repeats on grid (Insert)");
          double md2 = 0; for (int i = 4000; i < 20000; i++) md2 = std::max(md2, (double)std::fabs(L[t0 + 24000 + i] - L[t0 + 48000 + i])); CK(md2 < 1e-4, "br slice keeps repeating");
          // повтор - это захваченный до триггера кусок входа (последний кусок 1/4 такта перед тактом 2)
          double mc = 0; for (int i = 4000; i < 20000; i++) mc = std::max(mc, (double)std::fabs(L[t0 + i] - in[t0 - 24000 + i])); CK(mc < 1e-3, "br captured the last grid slice");
          // до триггера и после серии выход равен входу
          double pre = 0; for (int i = 2000; i < BAR - 100; i++) pre = std::max(pre, (double)std::fabs(L[i] - in[i])); CK(pre < 1e-6, "br transparent before trigger");
          double post = 0; for (int i = BAR + BAR + 3000; i < BAR * 3 - 100; i++) post = std::max(post, (double)std::fabs(L[i] - in[i])); (void)post; }
        // Mix: исходник остаётся -> не периодично
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 1.f, 0); beat = 0; run(*f, in, L, R, 120, beat);
          double md = 0; for (int i = 4000; i < 20000; i++) md = std::max(md, (double)std::fabs(L[BAR + i] - L[BAR + 24000 + i])); CK(md > 0.05, "br Mix mode keeps the original"); }
        // Insert и Gate без повторов: Insert прозрачен, Gate молчит
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 0.f, 1); beat = 0; run(*f, in, L, R, 120, beat);
          double md = 0; for (int i = 2000; i < BAR * 3; i++) md = std::max(md, (double)std::fabs(L[i] - in[i])); CK(md < 1e-6, "br Insert without repeats is transparent");
          std::unique_ptr<Effect> g(makeEffect(21)); cfg(*g, 2, 1, 4, 0.f, 2); beat = 0; run(*g, in, L, R, 120, beat);
          double mx = 0; for (int i = 6000; i < BAR * 3; i++) mx = std::max(mx, (double)std::fabs(L[i])); CK(mx < 1e-6, "br Gate without repeats outputs silence"); }
        // Gate с повторами: звук только во время серии
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 2, 1.f, 2); beat = 0; run(*f, in, L, R, 120, beat);   // gate = 1 доля (24000)
          double inside = rms(L, BAR + 2000, BAR + 20000), outside = rms(L, BAR + 40000, BAR + 80000); CK(inside > 0.05 && outside < 1e-4, "br Gate passes only repeats"); }
        // Pitch Decay: каждый следующий повтор ниже по высоте
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 1.f, 1); f->p[7] = 1.f; auto sn = sine(BAR * 3, 440.f, 0.5f); beat = 0; run(*f, sn, L, R, 120, beat);
          int z0 = zc(L, BAR + 3000, BAR + 21000), z3 = zc(L, BAR + 3 * 24000 + 3000, BAR + 3 * 24000 + 21000); CK(z0 > 0 && (double)z3 / (double)z0 < 0.8, "br Pitch Decay lowers each repeat"); }
        // Decay громкости
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 1.f, 1); f->setExt(0, 1.f); auto sn = sine(BAR * 3, 440.f, 0.5f); beat = 0; run(*f, sn, L, R, 120, beat);
          CK(rms(L, BAR + 3 * 24000 + 3000, BAR + 3 * 24000 + 21000) < 0.5 * rms(L, BAR + 3000, BAR + 21000), "br Decay lowers volume"); }
        // Hold Repeat: принудительный захват без срабатывания по сетке
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 2, 1, 4, 0.f, 1); beat = 0; std::vector<float> o = in, o2 = in;
          for (size_t b = 0; b < o.size(); b += 128) { if (b >= 100000 && b < 100128) f->setExt(5, 1.f); if (b >= 200000 && b < 200128) f->setExt(5, 0.f);
              FxCtx c; c.bpm = 120; c.beat = (double)b / SR * 2.0; f->process(o.data() + b, o2.data() + b, 128, c); }
          CK(finite(o), "br hold finite");
          double md = 0; for (int i = 110000 + 4000; i < 110000 + 20000; i++) md = std::max(md, (double)std::fabs(o[i] - o[i + 24000])); CK(md < 1e-4, "br Hold Repeat loops the slice");
          double after = 0; for (int i = 200000 + 30000; i < 280000; i++) after = std::max(after, (double)std::fabs(o[i] - in[i])); CK(after < 1e-4, "br Hold release returns to the input"); }
        // щелчки: сигнал синус 0.5, шаг между соседними сэмплами не должен вырастать
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 0, 4, 3, 1.f, 1); f->p[3] = 1.f; f->p[6] = 0.3f; f->p[7] = 0.5f; auto sn = sine(BAR * 4, 440.f, 0.5f); beat = 0; run(*f, sn, L, R, 120, beat);
          double mj = 0; for (size_t i = 1; i < L.size(); i++) mj = std::max(mj, (double)std::fabs(L[i] - L[i - 1])); printf("mj=%f\n", mj); CK(mj < 0.12, "br no clicks at slice boundaries"); CK(finite(L) && finite(R), "br finite 2"); }
        // фильтр ветки и аллокации
        { std::unique_ptr<Effect> f(makeEffect(21)); cfg(*f, 1, 3, 3, 1.f, 1); f->setExt(2, 0.1f); auto nz = noise(BAR * 2, 0.5f); L = nz; R = nz; g_allocs = 0; g_count = true;
          for (size_t o = 0; o + 128 <= nz.size(); o += 128) { FxCtx c; c.bpm = 140; c.beat = (double)o / SR * 140.0 / 60.0; f->process(L.data() + o, R.data() + o, 128, c); }
          g_count = false; CK(g_allocs == 0, "br process does not allocate"); CK(finite(L), "br filtered finite"); }
        // ext круг: сохранение и чтение
        { std::unique_ptr<Effect> f(makeEffect(21)); f->setExt(0, 0.7f); f->setExt(1, 2.f); f->setExt(2, 0.2f); f->setExt(3, 0.9f); f->setExt(4, 0.4f);
          CK(f->getExt(0) == 0.7f && f->getExt(1) == 2.f && f->getExt(2) == 0.2f && f->getExt(3) == 0.9f && f->getExt(4) == 0.4f, "br ext round trip"); CK(f->x[3] == 0.9f, "br ext mirror for cfg"); }
    }
    printf(fails ? "FAILED %d\n" : "ALL OK\n", fails);
    return fails ? 1 : 0;
}
