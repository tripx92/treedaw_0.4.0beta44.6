// Resampler.h - потоковый ресемплер 48000 -> 44100 Гц (дробь 147/160) для экспорта WAV. Собственная реализация.
// Полифазный FIR: окно Кайзера (beta 9) на sinc с частотой среза 20 кГц, 64 отсчёта с каждой стороны (128 коэфф.), 147 фаз.
// Подавление выше 22.05 кГц - более 80 дБ, пассивная полоса до ~19 кГц ровная. Работает офлайн (выделяет память), в аудиопотоке не используется.
#pragma once
#include <cmath>
#include <cstdint>
#include <vector>
#include <algorithm>

namespace mdaw { namespace rs {

constexpr int L = 147, M = 160, HALF = 64;   // позиция выхода n в отсчётах входа: n * M / L

inline double bessel0(double x) { double s = 1, t = 1; for (int k = 1; k < 60; k++) { t *= (x / (2.0 * k)) * (x / (2.0 * k)); s += t; if (t < 1e-14 * s) break; } return s; }

struct Down4441 {
    std::vector<float> tab;                 // [L][2 * HALF]: коэффициент для входного отсчёта i0 + j, j = -HALF+1 .. HALF
    std::vector<float> buf;                 // стерео, чередование; buf[0] = вход с индексом base
    long long base = -HALF, nIn = 0, nOut = 0;
    Down4441() {
        tab.assign((size_t)L * 2 * HALF, 0.f);
        const double fc = 20000.0 / 48000.0, PI = 3.14159265358979323846, beta = 9.0, i0b = bessel0(beta);
        for (int p = 0; p < L; p++) {
            const double frac = (double)p / L; double sum = 0;
            for (int j = -HALF + 1; j <= HALF; j++) {
                const double x = (double)j - frac;                        // расстояние от точки выхода до отсчёта
                const double w = std::fabs(x) >= HALF ? 0.0 : bessel0(beta * std::sqrt(1.0 - (x / HALF) * (x / HALF))) / i0b;
                const double s = std::fabs(x) < 1e-12 ? 2.0 * fc : std::sin(2.0 * PI * fc * x) / (PI * x);
                const double h = s * w; tab[(size_t)p * 2 * HALF + (j + HALF - 1)] = (float)h; sum += h;
            }
            for (int j = 0; j < 2 * HALF; j++) tab[(size_t)p * 2 * HALF + j] = (float)(tab[(size_t)p * 2 * HALF + j] / sum);   // единичное усиление на постоянной составляющей
        }
        buf.assign((size_t)HALF * 2, 0.f);    // HALF нулей до начала сигнала
    }
    void push(const float* in, int n) { buf.insert(buf.end(), in, in + (size_t)n * 2); nIn += n; }
    // выдаёт все готовые выходные кадры; final: вход закончен, дополняем нулями и выдаём ровно floor(nIn * L / M) кадров
    void pull(std::vector<float>& out, bool final) {
        if (final) { std::vector<float> z((size_t)HALF * 2 + 2, 0.f); buf.insert(buf.end(), z.begin(), z.end()); }
        const long long avail = base + (long long)(buf.size() / 2);   // индекс за последним доступным входным отсчётом
        const long long total = final ? (nIn * L) / M : -1;
        for (;;) {
            if (final && nOut >= total) break;
            const long long num = nOut * M, i0 = num / L; const int p = (int)(num % L);
            if (i0 + HALF >= avail) break;                          // нужны отсчёты до i0 + HALF
            const float* h = &tab[(size_t)p * 2 * HALF]; float a = 0.f, b = 0.f;
            const long long first = i0 - HALF + 1 - base;
            for (int j = 0; j < 2 * HALF; j++) { const float* x = &buf[(size_t)(first + j) * 2]; a += h[j] * x[0]; b += h[j] * x[1]; }
            out.push_back(a); out.push_back(b); nOut++;
        }
        const long long keepFrom = (nOut * M) / L - HALF + 1;        // всё левее больше не нужно
        if (keepFrom > base + 4096) { const size_t drop = (size_t)(keepFrom - base); buf.erase(buf.begin(), buf.begin() + (long)drop * 2); base = keepFrom; }
    }
};

}}  // namespace mdaw::rs
