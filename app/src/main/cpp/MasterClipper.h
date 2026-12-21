// MasterClipper.h - студийный мастер-клиппер: Input/Output Gain, Ceiling, Softness (колено), Mix, Link, 4 режима формы и оверсэмплинг 1x/2x/4x.
// Всё в статических массивах: ни одного выделения памяти в аудио-потоке. Оригинальная реализация (полуполосные FIR, Hermite-квинтика).
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace mclip {

enum Mode { HARD = 0, SOFT_CLASSIC, SOFT_PRO, TUBE_TAPE };

inline float dbLin(float d) { return std::pow(10.f, d / 20.f); }

/** Передаточная функция на нормированном входе u = x / ceiling (выход тоже нормирован: |y| <= 1). k = Softness 0..1. */
inline float shape(float u, int mode, float k) {
    const float au = std::fabs(u), s = u < 0.f ? -1.f : 1.f;
    if (mode == HARD || k < 0.01f) return au > 1.f ? s : u;
    if (mode == TUBE_TAPE) {   // асимметрия: положительная полуволна мягче и плотнее, отрицательная жёстче (чётные гармоники)
        const float kp = std::max(0.35f, k), kn = 0.25f * kp + 0.05f; const float kk = u >= 0.f ? kp : kn;
        const float a = 1.f - kk; if (au <= a) return u;
        return s * (a + kk * std::tanh((au - a) / kk));
    }
    if (mode == SOFT_CLASSIC) {
        const float a = 1.f - k; if (au <= a) return u;
        return s * (a + k * std::tanh((au - a) / k));
    }
    // SOFT_PRO: квинтика Эрмита (C2): от (a, a) с наклоном 1 до (1 + k, 1) с наклоном 0, дальше плато
    const float a = 1.f - k, b = 1.f + k; if (au <= a) return u; if (au >= b) return s;
    const float w = b - a, t = (au - a) / w, t2 = t * t, t3 = t2 * t, t4 = t3 * t, t5 = t4 * t;
    const float h00 = 1.f - 10.f * t3 + 15.f * t4 - 6.f * t5, h10 = t - 6.f * t3 + 8.f * t4 - 3.f * t5, h01 = 10.f * t3 - 15.f * t4 + 6.f * t5;
    return s * (a * h00 + w * h10 + h01);
}

/** Полуполосный FIR (47 отсчётов, окно Блэкмана) для двукратного изменения частоты. */
struct HalfBand {
    static constexpr int TAPS = 47, HALF = TAPS / 2;
    static const float* coef() {
        static float c[TAPS]; static bool init = false;   // таблица считается один раз (первый вызов - при создании движка, не в аудио-потоке)
        if (!init) {
            double sum = 0; double tmp[TAPS];
            for (int i = 0; i < TAPS; i++) {
                const int m = i - HALF; const double x = m * 0.5;   // fc = 1/4 от частоты дискретизации верхнего ритма
                const double sinc = (m == 0) ? 0.5 : std::sin(M_PI * x) / (M_PI * m);
                const double w = 0.42 - 0.5 * std::cos(2.0 * M_PI * i / (TAPS - 1)) + 0.08 * std::cos(4.0 * M_PI * i / (TAPS - 1));
                tmp[i] = sinc * w; sum += tmp[i];
            }
            for (int i = 0; i < TAPS; i++) c[i] = (float)(tmp[i] / sum);
            init = true;
        }
        return c;
    }
};

/** Каскад повышения/понижения частоты на один канал: до двух ступеней (x2, x4). */
struct Oversampler {
    static constexpr int T = HalfBand::TAPS;
    float upHist[2][T] = {}, dnHist[2][T] = {}; int upPos[2] = {0, 0}, dnPos[2] = {0, 0};
    void reset() { std::memset(upHist, 0, sizeof upHist); std::memset(dnHist, 0, sizeof dnHist); upPos[0] = upPos[1] = dnPos[0] = dnPos[1] = 0; }
    static inline float fir(const float* h, int pos, const float* c) { float a = 0; int k = pos; for (int i = 0; i < T; i++) { a += c[i] * h[k]; if (--k < 0) k = T - 1; } return a; }
    // один шаг x2 вверх: на входе 1 отсчёт, на выходе 2
    void up(int st, float x, float* o2) {
        const float* c = HalfBand::coef();
        upHist[st][upPos[st]] = 2.f * x; o2[0] = fir(upHist[st], upPos[st], c); upPos[st] = (upPos[st] + 1) % T;
        upHist[st][upPos[st]] = 0.f;     o2[1] = fir(upHist[st], upPos[st], c); upPos[st] = (upPos[st] + 1) % T;
    }
    // один шаг x2 вниз: на входе 2 отсчёта, на выходе 1
    float down(int st, const float* i2) {
        const float* c = HalfBand::coef();
        dnHist[st][dnPos[st]] = i2[0]; dnPos[st] = (dnPos[st] + 1) % T;
        dnHist[st][dnPos[st]] = i2[1]; const float y = fir(dnHist[st], dnPos[st], c); dnPos[st] = (dnPos[st] + 1) % T;
        return y;
    }
    // латентность в отсчётах исходного ритма: каждая ступень вносит HALF отсчётов на своём (верхнем) ритме
    static int latency(int os) { return os == 1 ? 0 : (os == 2 ? HalfBand::HALF : HalfBand::HALF + HalfBand::HALF / 2 + 1); }
};

struct Params {
    float inDb = 0.f, ceilDb = -0.3f, outDb = 0.f, softness = 0.5f, mix = 1.f; bool link = false; int mode = SOFT_CLASSIC; int os = 2;
};

struct Clipper {
    static constexpr int MAXD = 64;
    Params p;
    Oversampler osr[2]; float dry[2][MAXD] = {}; int dpos = 0; float dcX[2] = {}, dcY[2] = {};
    std::atomic<float> preMax{0.f}, postMax{0.f}, clipDb{0.f};   // метры за последний блок (UI читает)
    bool hq = false;                                             // HQ Render: принудительно 4x при экспорте и баунсе
    void reset() { osr[0].reset(); osr[1].reset(); std::memset(dry, 0, sizeof dry); dpos = 0; dcX[0] = dcX[1] = dcY[0] = dcY[1] = 0; }
    int effOs() const { return hq ? 4 : p.os; }
    int latency() const { return Oversampler::latency(effOs()); }

    /** Один канал, один отсчёт. ch: 0/1. */
    inline float proc(int ch, float x) {
        const int os = effOs();
        const float ceil = dbLin(p.ceilDb), g = dbLin(p.inDb);
        const float outG = dbLin(p.outDb + (p.link ? -p.ceilDb : 0.f));   // Link: выходной уровень подстраивается под Ceiling (пик на выходе остаётся около 0 dBFS)
        const float xin = x * g;
        const float u0 = xin / ceil;
        float y;
        if (os == 1) y = shape(u0, p.mode, p.softness);
        else {
            float a[2], b[4], r[4];
            osr[ch].up(0, u0, a);
            if (os == 2) { r[0] = shape(a[0], p.mode, p.softness); r[1] = shape(a[1], p.mode, p.softness); y = osr[ch].down(0, r); }
            else {
                osr[ch].up(1, a[0], b); osr[ch].up(1, a[1], b + 2);
                for (int i = 0; i < 4; i++) r[i] = shape(b[i], p.mode, p.softness);
                float m[2]; m[0] = osr[ch].down(1, r); m[1] = osr[ch].down(1, r + 2);
                y = osr[ch].down(0, m);
            }
        }
        y *= ceil;
        if (p.mode == TUBE_TAPE) { const float yy = y - dcX[ch] + 0.9995f * dcY[ch]; dcX[ch] = y; dcY[ch] = yy; y = yy; }   // убираем постоянную составляющую асимметрии
        // сухой сигнал с выравниванием по латентности
        const int lat = std::min(latency(), MAXD - 1); dry[ch][dpos] = xin;
        const float d = dry[ch][(dpos - lat + MAXD) % MAXD];
        const float o = (y * p.mix + d * (1.f - p.mix)) * outG;
        return o;
    }
    inline void advance() { dpos = (dpos + 1) % MAXD; }

    void process(float* L, float* R, int n) {
        float pre = 0.f, post = 0.f;
        for (int i = 0; i < n; i++) {
            pre = std::max(pre, std::max(std::fabs(L[i]), std::fabs(R[i])) * dbLin(p.inDb));
            L[i] = proc(0, L[i]); R[i] = proc(1, R[i]); advance();
            post = std::max(post, std::max(std::fabs(L[i]), std::fabs(R[i])));
        }
        preMax.store(std::max(preMax.load(), pre)); postMax.store(std::max(postMax.load(), post));
        const float cdb = (pre > 1e-6f && post > 1e-6f) ? 20.f * std::log10(post / pre) : 0.f; clipDb.store(std::min(clipDb.load(), cdb));
    }
};

}  // namespace mclip
