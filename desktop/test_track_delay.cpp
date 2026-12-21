// Track Delay: +10 мс / -10 мс (через PDC на параллельной дорожке), точность 1 сэмпл; сглаживание без щелчков; нулевая задержка = обход.
#include "Engine.h"
#include <cstdio>
#include <memory>
#include <cmath>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
// Дорожка 0 (pan L) задержка dA мс, дорожка 1 (pan R) задержка dB мс. Импульс на входе; возвращает позиции пиков L и R.
static void run(float dA, float dB, int* pl, int* pr) {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; const int B = 512, TOT = 56000, IMP = 36000;
    for (int t = 0; t < 2; t++) {
        e.cmd(OP_TRK_CREATE, t, TT_AUDIO, -1, 0, 0); e.cmd(OP_TRK_SET, t, 8, 0, 0.f, 0);   // monitor = In
        e.cmd(OP_TRK_SET, t, 1, 0, t == 0 ? -1.f : 1.f, 0);
    }
    e.cmd(OP_TRK_SET, 0, 16, 0, dA, 0); e.cmd(OP_TRK_SET, 1, 16, 0, dB, 0);
    std::vector<float> in(B * 2), out(B * 2); float bl = 0, br = 0; *pl = *pr = -1;
    for (int f = 0; f < TOT; f += B) {
        for (int i = 0; i < B; i++) { float v = (f + i == IMP) ? 0.5f : 0.f; in[2 * i] = v; in[2 * i + 1] = v; }
        e.process(out.data(), B, in.data(), 2);
        for (int i = 0; i < B; i++) {
            if (std::fabs(out[2 * i]) > bl) { bl = std::fabs(out[2 * i]); *pl = f + i; }
            if (std::fabs(out[2 * i + 1]) > br) { br = std::fabs(out[2 * i + 1]); *pr = f + i; }
        }
    }
}
int main() {
    int l0, r0, l, r; run(0, 0, &l0, &r0); printf("base L%d R%d\n", l0, r0);
    CK(l0 > 0 && l0 == r0, "baseline aligned");
    run(10.f, 0, &l, &r); printf("+10: L%d R%d\n", l, r); CK(std::abs(l - l0 - 480) <= 1, "+10 ms shifts A by 480"); CK(r == r0, "B unchanged");
    run(-10.f, 0, &l, &r); printf("-10: L%d R%d\n", l, r); CK(l == l0, "-10 ms: A is reference (leads)"); CK(std::abs(r - r0 - 480) <= 1, "-10 ms: B compensated by +480 (PDC)");
    run(-10.f, 5.f, &l, &r); printf("-10/+5: L%d R%d\n", l, r); CK(l == l0, "A leads at 0"); CK(std::abs(r - r0 - 720) <= 1, "B delayed 5+10 ms");
    run(0.5f, 0, &l, &r); CK(std::abs(l - l0 - 24) <= 1, "0.5 ms = 24 samples");
    run(100.f, 0, &l, &r); CK(std::abs(l - l0 - 4800) <= 1, "+100 ms = 4800");
    // плавность: ручка едет 0 -> 5 мс во время синуса
    {   auto ep = std::make_unique<Engine>(); Engine& e = *ep; const int B = 256;
        e.cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); e.cmd(OP_TRK_SET, 0, 8, 0, 0.f, 0);
        std::vector<float> in(B * 2), out(B * 2); double ph = 0; float prev = 0, mx = 0; bool have = false;
        for (int f = 0; f < 60; f++) {
            if (f == 20) e.cmd(OP_TRK_SET, 0, 16, 0, 5.f, 0);
            for (int i = 0; i < B; i++) { float v = 0.3f * (float)std::sin(ph); ph += 2 * 3.14159265358979 * 1000.0 / 48000.0; in[2 * i] = in[2 * i + 1] = v; }
            e.process(out.data(), B, in.data(), 2);
            if (f >= 10) for (int i = 0; i < B; i++) { if (have) mx = std::max(mx, std::fabs(out[2 * i] - prev)); prev = out[2 * i]; have = true; }
        }
        printf("max step %.4f\n", mx); CK(mx < 0.12f, "no click while delay changes");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
