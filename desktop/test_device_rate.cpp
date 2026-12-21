// Мост частот: движок 48 кГц -> устройство 44.1 кГц (вывод) и микрофон 44.1 -> 48 кГц. Частота и амплитуда сохраняются, разрывов нет.
#include "DeviceRate.h"
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <cmath>
using namespace mdaw;
static int fails = 0;
#define CHECK(c, ...) do { if (!(c)) { printf("FAIL: " __VA_ARGS__); printf("\n"); fails++; } } while (0)
static double freqOf(const std::vector<float>& v, int rate) {   // по переходам через ноль с интерполяцией
    double first = -1, lastc = -1; int cnt = 0;
    for (size_t i = 1; i < v.size(); i++) if (v[i - 1] < 0 && v[i] >= 0) { double c = (double)(i - 1) + (-v[i - 1]) / (double)(v[i] - v[i - 1]); if (first < 0) first = c; lastc = c; cnt++; }
    return cnt > 1 ? (cnt - 1) * rate / (lastc - first) : 0;
}
int main() {
    for (int R : {44100, 32000, 96000}) {
        RateBridge b; b.setRate(48000, R);
        double ph = 0; std::vector<float> got;
        std::vector<float> out(1500 * 2);
        for (int blk = 0; blk < R / 1000 * 2; blk++) {       // ~2 с блоками по 1500 кадров устройства
            int n = 1500; if (blk % 3 == 1) n = 333;          // непостоянный размер блока
            out.resize((size_t)n * 2);
            b.render(out.data(), n, nullptr, [&](float* o, int k, const float*) { for (int i = 0; i < k; i++) { float s = 0.8f * std::sin(ph); ph += 2 * M_PI * 440.0 / 48000; o[i * 2] = s; o[i * 2 + 1] = -s; } });
            for (int i = 0; i < n; i++) got.push_back(out[i * 2]);
            if (R == 44100 && blk == 5) CHECK(std::fabs(out[1] + out[0]) < 1e-5f, "L/R поменялись местами");
        }
        double f = freqOf(got, R); float mx = 0, jump = 0;
        for (size_t i = 1; i < got.size(); i++) { mx = std::max(mx, std::fabs(got[i])); jump = std::max(jump, std::fabs(got[i] - got[i - 1])); }
        double maxJ = 2 * M_PI * 440.0 / R * 0.8 * 1.05;
        printf("R=%d: f=%.2f Hz, peak %.3f, max step %.4f (limit %.4f)\n", R, f, mx, jump, maxJ);
        CHECK(std::fabs(f - 440.0) < 0.5, "частота %d: %.2f", R, f);
        CHECK(mx > 0.79f && mx < 0.81f, "амплитуда %d: %.3f", R, mx);
        CHECK(jump < maxJ + 0.01, "разрыв %d: %.4f", R, jump);
    }
    {   // микрофон 44.1 кГц, синус 1 кГц -> движок видит 1 кГц при 48 кГц
        RateBridge b; b.setRate(48000, 44100);
        double ph = 0; std::vector<float> micSeen; std::vector<float> out;
        for (int blk = 0; blk < 200; blk++) {
            int n = 441; std::vector<float> in(n);
            for (int i = 0; i < n; i++) { in[i] = 0.5f * std::sin(ph); ph += 2 * M_PI * 1000.0 / 44100; }
            out.assign((size_t)n * 2, 0.f);
            b.render(out.data(), n, in.data(), [&](float* o, int k, const float* mi) { for (int i = 0; i < k; i++) { o[i * 2] = o[i * 2 + 1] = 0; micSeen.push_back(mi ? mi[i] : 0.f); } });
        }
        std::vector<float> tail(micSeen.begin() + 4800, micSeen.end());
        double f = freqOf(tail, 48000); float mx = 0; for (float v : tail) mx = std::max(mx, std::fabs(v));
        printf("mic: f=%.2f Hz, peak %.3f\n", f, mx);
        CHECK(std::fabs(f - 1000.0) < 2.0, "частота микрофона %.2f", f);
        CHECK(mx > 0.48f && mx < 0.51f, "амплитуда микрофона %.3f", mx);
    }
    if (fails) { printf("DEVICE RATE FAILED (%d)\n", fails); return 1; }
    printf("DEVICE RATE OK\n"); return 0;
}
