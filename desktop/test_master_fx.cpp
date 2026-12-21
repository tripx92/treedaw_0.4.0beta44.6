// Хост-тест Master Clipper / Master Limiter: True Peak потолок, алиасинг 1x vs 4x, конечность выхода для всех режимов и стилей, отсутствие щелчков.
#include "MasterClipper.h"
#include "MasterLimiter.h"
#include <cstdio>
#include <vector>
#include <complex>
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static bool finite(const std::vector<float>& v) { for (float x : v) if (!std::isfinite(x)) return false; return true; }
// истинный пик: 8x интерполяция независимым оконным sinc (64 узла)
static float truePeak(const std::vector<float>& x) {
    float best = 0; const int K = 32, R = 8;
    for (size_t n = K; n + K < x.size(); n++) { best = std::max(best, std::fabs(x[n]));
        for (int ph = 1; ph < R; ph++) { double a = 0; for (int k = -K + 1; k <= K; k++) { const double t = k - ph / (double)R; const double s = std::fabs(t) < 1e-9 ? 1.0 : std::sin(M_PI * t) / (M_PI * t); const double w = 0.5 + 0.5 * std::cos(M_PI * t / K); a += x[n - k + 0] * s * w; } best = std::max(best, (float)std::fabs(a)); } }
    return best;
}
static double binPower(const std::vector<float>& x, int N, int k) { std::complex<double> a = 0; for (int n = 0; n < N; n++) a += (double)x[n] * std::polar(1.0, -2.0 * M_PI * k * n / N); return std::norm(a) / ((double)N * N); }
// энергия вне ±w бинов вокруг основной частоты (по DFT N точек, только положительные частоты, шаг 8 для скорости)
static double outOfBand(const std::vector<float>& x, int N, int kf, int w) { double e = 0; for (int k = 8; k < N / 2; k += 3) if (std::abs(k - kf) > w) e += binPower(x, N, k); return e; }
int main() {
    // ---- 1) True Peak: потолок -1.0 dBTP не нарушается (в т.ч. межотсчётные пики)
    {
        mlim::Limiter lim; lim.reset(); lim.p.gainDb = 12.f; lim.p.ceilDb = -1.f; lim.p.truePeak = true; lim.p.style = mlim::ALLROUND;
        const int N = 48000 * 3; std::vector<float> L(N), R(N);
        for (int i = 0; i < N; i++) { double t = i / 48000.0; double v = 0.5 * std::sin(2 * M_PI * 440 * t) + 0.45 * std::sin(2 * M_PI * 11025.0 * t + 0.7) + 0.4 * std::sin(2 * M_PI * 7919 * t); if ((i / 4000) % 3 == 0) v += 0.9 * std::sin(2 * M_PI * 15000 * t); L[i] = (float)v; R[i] = (float)(0.8 * v + 0.1 * std::sin(2 * M_PI * 3100 * t)); }
        for (int off = 0; off < N; off += 480) lim.process(L.data() + off, R.data() + off, std::min(480, N - off));
        const int skip = 4800; std::vector<float> a(L.begin() + skip, L.end()), b(R.begin() + skip, R.end());
        const float tp = std::max(truePeak(a), truePeak(b)); const float lim1 = std::pow(10.f, -1.f / 20.f);
        printf("limiter TP: %.3f dBTP (ceiling -1.000)\n", 20 * std::log10(tp));
        CK(tp <= lim1 * 1.0005f, "True Peak ceiling -1.0 dBTP never exceeded"); CK(finite(a) && finite(b), "limiter output finite");
        float mx = 0; for (float v : a) mx = std::max(mx, std::fabs(v)); CK(mx > 0.5f, "limiter output is not silent");
    }
    // ---- 2) Все 8 стилей лимитера и 4 режима клиппера: конечный выход, без щелчков
    for (int st = 0; st < mlim::N_STYLES; st++) {
        mlim::Limiter lim; lim.reset(); lim.p.gainDb = 9.f; lim.p.ceilDb = -0.5f; lim.p.style = st; lim.p.releaseMs = 80.f; lim.p.lookMs = 3.f; lim.p.attackMs = 3.f;
        const int N = 48000 * 2; std::vector<float> L(N), R(N);
        for (int i = 0; i < N; i++) { double t = i / 48000.0; double env = ((i / 12000) % 2) ? 1.0 : 0.15; L[i] = (float)(env * 0.9 * std::sin(2 * M_PI * 110 * t)); R[i] = (float)(env * 0.9 * std::sin(2 * M_PI * 165 * t)); }
        for (int off = 0; off < N; off += 256) lim.process(L.data() + off, R.data() + off, std::min(256, N - off));
        double jump = 0; for (int i = 5000; i < N; i++) jump = std::max(jump, (double)std::fabs(L[i] - L[i - 1]));
        float pk = 0; for (int i = 5000; i < N; i++) pk = std::max(pk, std::fabs(L[i]));
        char m[96]; snprintf(m, sizeof m, "limiter style %d finite", st); CK(finite(L) && finite(R), m);
        snprintf(m, sizeof m, "limiter style %d: no clicks (jump %.3f)", st, jump); CK(jump < 0.25, m);
        snprintf(m, sizeof m, "limiter style %d: ceiling respected (%.3f)", st, pk); CK(pk <= std::pow(10.f, -0.5f / 20.f) * 1.001f, m);
    }
    for (int mode = 0; mode < 4; mode++) for (int os : {1, 2, 4}) {
        mclip::Clipper c; c.reset(); c.p.mode = mode; c.p.os = os; c.p.inDb = 12.f; c.p.ceilDb = -1.f; c.p.softness = 0.6f; c.p.mix = 1.f;
        const int N = 48000; std::vector<float> L(N), R(N);
        for (int i = 0; i < N; i++) { L[i] = (float)(0.8 * std::sin(2 * M_PI * 220.0 * i / 48000.0)); R[i] = (float)(0.8 * std::sin(2 * M_PI * 333.0 * i / 48000.0)); }
        c.process(L.data(), R.data(), N);
        double jump = 0; float pk = 0; for (int i = 2000; i < N; i++) { jump = std::max(jump, (double)std::fabs(L[i] - L[i - 1])); pk = std::max(pk, std::fabs(L[i])); }
        char m[96]; snprintf(m, sizeof m, "clipper mode %d os %d finite", mode, os); CK(finite(L) && finite(R), m);
        snprintf(m, sizeof m, "clipper mode %d os %d: no clicks (jump %.3f)", mode, os, jump); CK(jump < 0.25, m);
        snprintf(m, sizeof m, "clipper mode %d os %d: ceiling (%.3f)", mode, os, pk); CK(pk <= std::pow(10.f, -1.f / 20.f) * 1.06f, m);   // фильтры оверсэмплера дают малый овершут Гиббса
    }
    // ---- 3) Алиасинг: 4x заметно чище 1x (синус с высокой частотой, жёсткий клиппинг)
    {
        const int N = 8192; const int kf = 2047;   // 11992 Гц
        double res[3]; int idx = 0;
        for (int os : {1, 2, 4}) {
            mclip::Clipper c; c.reset(); c.p.mode = mclip::HARD; c.p.os = os; c.p.inDb = 14.f; c.p.ceilDb = -3.f; c.p.mix = 1.f;
            std::vector<float> L(N + 2048), R(N + 2048); for (int i = 0; i < N + 2048; i++) { L[i] = R[i] = (float)(0.7 * std::sin(2 * M_PI * kf * i / (double)N)); }
            c.process(L.data(), R.data(), N + 2048);
            std::vector<float> w(L.begin() + 2048, L.end());
            const double fund = binPower(w, N, kf); res[idx++] = outOfBand(w, N, kf, 40) / fund;
        }
        printf("aliasing (out-of-band / fundamental): 1x=%.3g 2x=%.3g 4x=%.3g (%.1f dB better at 4x)\n", res[0], res[1], res[2], 10 * std::log10(res[0] / std::max(res[2], 1e-30)));
        CK(res[2] < res[0] * 0.1, "4x oversampling gives clearly less aliasing than 1x (>10 dB)");
        CK(res[1] < res[0], "2x better than 1x");
    }
    // ---- 4) Mix 0 = сухой сигнал с выравниванием латентности (без гребенчатости)
    {
        mclip::Clipper c; c.reset(); c.p.os = 4; c.p.mix = 0.f; c.p.inDb = 0.f; c.p.ceilDb = 0.f; const int N = 4800; std::vector<float> L(N), R(N);
        for (int i = 0; i < N; i++) L[i] = R[i] = (float)(0.3 * std::sin(2 * M_PI * 1000.0 * i / 48000.0));
        std::vector<float> ref = L; c.process(L.data(), R.data(), N); double e = 0; for (int i = 100; i < N; i++) { double d = L[i] - ref[i - c.latency()]; e += d * d; }
        CK(e / N < 1e-6, "mix=0 returns the latency-aligned dry signal");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
