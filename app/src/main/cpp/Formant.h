// Formant.h - сохранение формант для режима Complex Pro. Собственная реализация.
// Сигнал после варпа (его тембральная огибающая сдвинута вместе с высотой) проходит STFT (N = 2048, шаг 512, окно Ганна).
// Спектральная огибающая E(k) = скользящее среднее мощности по Wk бинам. Желаемая огибающая - исходная, т.е. E(k * r) при сдвиге высоты в r раз;
// усиление каждого бина G(k) = (E(k r) / E(k)) ^ amount, ограничено 1/8 .. 8. Оба канала обрабатываются одним комплексным БПФ (L - вещественная часть, R - мнимая).
// Без выделения памяти после конструктора; задержка N - H = 1536 кадров.
#pragma once
#include <algorithm>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>

namespace mdaw { namespace fmt {

constexpr int N = 2048, H = 512, NB = N / 2;
struct Tabs {
    float win[N]; std::complex<float> tw[N / 2]; uint16_t rev[N];
    Tabs() {
        const double PI = 3.14159265358979323846;
        for (int i = 0; i < N; i++) win[i] = (float)(0.5 - 0.5 * std::cos(2.0 * PI * i / N));
        for (int i = 0; i < N / 2; i++) tw[i] = std::complex<float>((float)std::cos(-2.0 * PI * i / N), (float)std::sin(-2.0 * PI * i / N));
        for (int i = 0; i < N; i++) { int r = 0; for (int b = 0; b < 11; b++) if (i & (1 << b)) r |= 1 << (10 - b); rev[i] = (uint16_t)r; }
    }
};
inline const Tabs& tabs() { static const Tabs T; return T; }   // инициализируется из конструктора движка (initTables)
inline void initTables() { (void)tabs(); }

inline void fft(std::complex<float>* a, bool inverse) {
    const Tabs& T = tabs();
    for (int i = 0; i < N; i++) { int j = T.rev[i]; if (i < j) std::swap(a[i], a[j]); }
    for (int len = 2; len <= N; len <<= 1) {
        const int h = len >> 1, st = N / len;
        for (int i = 0; i < N; i += len) for (int j = 0; j < h; j++) {
            std::complex<float> w = T.tw[j * st]; if (inverse) w = std::conj(w);
            std::complex<float> u = a[i + j], v = a[i + j + h] * w; a[i + j] = u + v; a[i + j + h] = u - v;
        }
    }
}

struct Proc {
    float inL[N], inR[N], accL[N], accR[N];
    std::complex<float> z[N];
    float pw[NB + 2], pre[NB + 3], env[NB + 2], gL[NB + 1], gR[NB + 1];
    int t = 0;
    void reset() { std::memset(inL, 0, sizeof inL); std::memset(inR, 0, sizeof inR); std::memset(accL, 0, sizeof accL); std::memset(accR, 0, sizeof accR); t = 0; }
    // сглаженная огибающая канала: pw[k] -> env[k]
    void smooth(int W) {
        pre[0] = 0.f; for (int k = 0; k <= NB; k++) pre[k + 1] = pre[k] + pw[k];
        for (int k = 0; k <= NB; k++) { int a = std::max(0, k - W), b = std::min(NB, k + W); env[k] = std::sqrt((pre[b + 1] - pre[a]) / (float)(b - a + 1)) + 1e-7f; }
    }
    float envAt(float x) const { if (x >= (float)NB) return env[NB] * 0.05f; int i = (int)x; float f = x - (float)i; return env[i] + (env[i + 1] - env[i]) * f; }
    void gains(float r, float amount, float* g) {   // g[k] для k = 0..NB
        const float inv = 1.f;
        for (int k = 0; k <= NB; k++) {
            float want = envAt((float)k * r) * inv, have = env[k]; float q = want / have;
            q = std::max(0.125f, std::min(8.f, q)); g[k] = amount >= 0.999f ? q : std::exp(amount * std::log(q));
        }
    }
    /** Один кадр: вход (iL, iR), r - коэффициент изменения высоты (>1 выше), amount 0..1, env 0..100. Выход со сдвигом задержки. */
    void push(float iL, float iR, float r, float amount, float envPar, float& oL, float& oR) {
        const int pos = t & (N - 1);
        inL[pos] = iL; inR[pos] = iR;
        if (((t + 1) & (H - 1)) == 0) {
            const Tabs& T = tabs(); const int base = (t + 1 - N);
            for (int j = 0; j < N; j++) { const int q = (base + j) & (N - 1); z[j] = std::complex<float>(inL[q] * T.win[j], inR[q] * T.win[j]); }
            fft(z, false);
            const int W = 3 + (int)std::lround(std::max(0.f, std::min(100.f, envPar)) * 0.2f);
            if (amount > 0.001f && std::fabs(r - 1.f) > 1e-4f) {
                for (int k = 0; k <= NB; k++) { std::complex<float> a = z[k], b = std::conj(z[(N - k) & (N - 1)]); pw[k] = std::norm(0.5f * (a + b)); }
                smooth(W); gains(r, amount, gL);
                for (int k = 0; k <= NB; k++) { std::complex<float> a = z[k], b = std::conj(z[(N - k) & (N - 1)]); pw[k] = std::norm(0.5f * (a - b)); }
                smooth(W); gains(r, amount, gR);
                for (int k = 0; k <= NB; k++) {
                    const int m = (N - k) & (N - 1); std::complex<float> a = z[k], b = std::conj(z[m]);
                    std::complex<float> XL = 0.5f * (a + b), XR = std::complex<float>(0.f, -0.5f) * (a - b);
                    XL *= gL[k]; XR *= gR[k];
                    z[k] = XL + std::complex<float>(0.f, 1.f) * XR;
                    if (m != k) z[m] = std::conj(XL) + std::complex<float>(0.f, 1.f) * std::conj(XR);
                }
            }
            fft(z, true);
            const float sc = 1.f / ((float)N * 1.5f);
            for (int j = 0; j < N; j++) { const int q = (base + j) & (N - 1); accL[q] += z[j].real() * T.win[j] * sc; accR[q] += z[j].imag() * T.win[j] * sc; }
        }
        const int rp = (t - (N - H)) & (N - 1);
        oL = accL[rp]; oR = accR[rp]; accL[rp] = accR[rp] = 0.f; t++;
    }
};

}}  // namespace mdaw::fmt
