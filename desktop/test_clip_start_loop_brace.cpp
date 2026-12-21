// Хост-тест Start / Loop Brace: первый проход идёт со Start (левее петли), затем петля Loop Start..Loop End; Loop Off - играет до конца клипа и замолкает.
#include "Engine.h"
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
// 8 долей по 24000 кадров (120 BPM): доля k = уровень 0.04 (k+1)
static std::vector<float> run(float start, float loopStart, float loopEnd, bool loop, float len, int beatsOut) {
    std::vector<float> c(2 * 24000 * 8); for (int k = 0; k < 8; k++) for (int i = 0; i < 24000; i++) c[2 * (k * 24000 + i)] = c[2 * (k * 24000 + i) + 1] = 0.04f * (k + 1);
    auto e = std::make_unique<Engine>(); int T = 10, S = 0; std::vector<float> b(1024);
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(b.data(), 256, nullptr, 0);
    e->setClipAudio(T, S, c.data(), 24000 * 8, 2, 48000, 2.f); e->process(b.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, S, 4, 0.f, 0); e->cmd(OP_CLIP_SET, T, S, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, S, 14, start, 0); e->cmd(OP_CLIP_SET, T, S, 5, len, 0);
    e->cmd(OP_CLIP_SET, T, S, 2, loop ? 1.f : 0.f, 0); e->cmd(OP_CLIP_SET, T, S, 20, loopStart, 0); e->cmd(OP_CLIP_SET, T, S, 23, loopEnd, 0); e->cmd(OP_CLIP_SET, T, S, 21, 2.f, 0);
    e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, S, 0, 0, 0);
    std::vector<float> o; int total = 24000 * beatsOut + 48000 * 2; for (int d = 0; d < total; d += 192) { e->process(b.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) o.push_back(b[2 * i]); }
    return o;
}
static double at(const std::vector<float>& o, int on, double beat) { int a = on + (int)(beat * 24000) + 6000; double m = 0; for (int i = a; i < a + 12000; i++) m += o[i]; return m / 12000; }
int main() {
    // Start = 1 (вступление до петли), клип длиной 6 долей (источник 1..7), петля 2..5 внутри клипа: доли источника 1 | 3 4 5 | 3 4 5
    auto o = run(1.f, 2.f, 5.f, true, 6.f, 14); int on = -1; for (size_t i = 0; i < o.size(); i++) if (o[i] > 0.002f) { on = (int)i; break; }
    CK(on >= 0, "onset");
    char m[128]; const double K = 2.0;   // усиление тракта при фейдере 1.0
    double L1 = K * 0.04 * 2, L3 = K * 0.04 * 4, L5 = K * 0.04 * 6;   // доля источника k -> 0.04 (k+1)
    snprintf(m, sizeof m, "first pass starts at Start (beat 0 level %.3f vs %.3f)", at(o, on, 0), L1); CK(std::fabs(at(o, on, 0) - L1) < 0.012, m);
    snprintf(m, sizeof m, "intro ends and the brace starts at Loop Start (%.3f vs %.3f)", at(o, on, 2), L3); CK(std::fabs(at(o, on, 2) - L3) < 0.012, m);
    CK(std::fabs(at(o, on, 4) - L5) < 0.012, "brace reaches its last beat");
    snprintf(m, sizeof m, "after Loop End returns to Loop Start, not to Start (%.3f vs %.3f)", at(o, on, 5), L3); CK(std::fabs(at(o, on, 5) - L3) < 0.012, m);
    CK(std::fabs(at(o, on, 8) - L3) < 0.012, "second repeat of the brace");
    int over = 0; for (int i = on + 24000 * 3; i < (int)o.size() - 48000 * 2; i++) if (o[i] > 2.0 * 0.04 * 6 + 0.03) over++;   // допустим только короткий хвост кроссфейда (2 мс) на каждом возврате
    snprintf(m, sizeof m, "no sound beyond Loop End (%d samples over)", over); CK(over < 4 * 200, m);
    // Loop Off: End = конец клипа; после него тишина, Loop Start/End не действуют
    auto q = run(1.f, 2.f, 5.f, false, 6.f, 10); int on2 = -1; for (size_t i = 0; i < q.size(); i++) if (q[i] > 0.002f) { on2 = (int)i; break; }
    CK(std::fabs(at(q, on2, 4) - L5) < 0.012 , "Loop Off: plays through the brace region");
    double tail = 0; for (int i = on2 + 24000 * 6 + 2000; i < (int)q.size(); i++) tail = std::max(tail, (double)std::fabs(q[i]));
    snprintf(m, sizeof m, "Loop Off: silent after End (%.4f)", tail); CK(tail < 0.002, m);
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
