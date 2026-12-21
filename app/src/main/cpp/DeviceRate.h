// DeviceRate.h - мост между движком (всегда 48 кГц, DSP.h: SR) и звуковой картой с другой частотой (44.1 кГц и т.п.).
// Вывод: движок рендерит блоками в буфер e[] на 48 кГц, на устройство отдаём кубическую интерполяцию Эрмита.
// Вход (моно): линейный ресемплинг с частоты устройства в 48 кГц, FIFO для блоков движка.
// Все буферы выделяются заранее в setRate() (UI-поток); render() можно звать из аудио-потока: без new/malloc/mutex.
#pragma once
#include <vector>
#include <cmath>
#include <cstring>
#include <algorithm>

namespace mdaw {

struct RateBridge {
    static constexpr int ECAP = 16384;      // кадров движка в e[]
    static constexpr int MICAP = 16384;     // выборок в FIFO микрофона
    static constexpr int CHUNK = 256;       // шаг рендера движка
    static constexpr int MAXN = 4096;       // макс. кадров устройства за вызов render()
    int engineRate = 48000, devRate = 48000;
    double ratio = 1.0;                     // кадров движка на кадр устройства
    double pos = 1.0;                       // позиция чтения в e[] (в кадрах); e[0] - кадр "истории"
    int have = 1;
    double mPos = 0.0; float mPrev = 0.f; int mHave = 0;
    std::vector<float> e, mic;
    float micChunk[CHUNK];

    void setRate(int engRate, int deviceRate) {   // НЕ для аудио-потока
        engineRate = engRate; devRate = std::max(8000, deviceRate);
        ratio = (double)engineRate / (double)devRate;
        e.assign((size_t)(ECAP + 8) * 2, 0.f); mic.assign((size_t)MICAP + 8, 0.f);
        pos = 1.0; have = 1; mPos = 0.0; mPrev = 0.f; mHave = 0;
    }
    bool active() const { return devRate != engineRate; }

    // proc(float* stereoOut, int frames, const float* monoIn /*может быть nullptr*/)
    template <class F>
    void render(float* out, int n, const float* in, F&& proc) {
        while (n > 0) {
            int m = std::min(n, MAXN);
            renderBlock(out, m, in, proc);
            out += (size_t)m * 2; if (in) in += m; n -= m;
        }
    }

private:
    template <class F>
    void renderBlock(float* out, int n, const float* in, F& proc) {
        if (in) {   // микрофон: devRate -> engineRate, линейно
            const double step = (double)devRate / (double)engineRate;   // кадров микрофона на кадр движка
            double x = mPos;
            while (x < (double)(n - 1)) {
                int i = (int)std::floor(x); float t = (float)(x - i);
                float a = i < 0 ? mPrev : in[i], b = in[i + 1];
                if (mHave < MICAP) mic[mHave++] = a + (b - a) * t;
                x += step;
            }
            mPos = x - (double)n; mPrev = in[n - 1];
        }
        const double last = pos + (double)(n - 1) * ratio;
        const int need = (int)std::floor(last) + 3;
        while (have < need && have + CHUNK <= ECAP) {
            const float* mi = nullptr;
            if (in) {
                int k = std::min(mHave, CHUNK);
                std::memcpy(micChunk, mic.data(), (size_t)k * sizeof(float));
                if (k < CHUNK) std::memset(micChunk + k, 0, (size_t)(CHUNK - k) * sizeof(float));
                if (mHave > k) std::memmove(mic.data(), mic.data() + k, (size_t)(mHave - k) * sizeof(float));
                mHave -= k; mi = micChunk;
            }
            proc(e.data() + (size_t)have * 2, CHUNK, mi);
            have += CHUNK;
        }
        for (int i = 0; i < n; i++) {
            double x = pos + (double)i * ratio;
            int i0 = (int)std::floor(x); float t = (float)(x - i0);
            if (i0 + 2 >= have) i0 = have - 3, t = 1.f;          // защита (не должна срабатывать)
            for (int ch = 0; ch < 2; ch++) {
                const float* p = e.data() + (size_t)(i0 - 1) * 2 + ch;
                float y0 = p[0], y1 = p[2], y2 = p[4], y3 = p[6];
                float c1 = 0.5f * (y2 - y0), c2 = y0 - 2.5f * y1 + 2.f * y2 - 0.5f * y3, c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
                out[(size_t)i * 2 + ch] = ((c3 * t + c2) * t + c1) * t + y1;
            }
        }
        pos += (double)n * ratio;
        int drop = (int)std::floor(pos) - 1;
        if (drop > 0) {
            drop = std::min(drop, have - 1);
            std::memmove(e.data(), e.data() + (size_t)drop * 2, (size_t)(have - drop) * 2 * sizeof(float));
            have -= drop; pos -= drop;
        }
    }
};

}  // namespace mdaw
