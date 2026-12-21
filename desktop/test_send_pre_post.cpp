// Pre/Post посылы: при trackGain = 0 на Return приходит сигнал только в режиме PRE.
#include "Engine.h"
#include <cstdio>
#include <memory>
#include <cmath>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static float rms(int sendIdx, bool pre, float vol) {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; const int B = 512;
    e.cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); e.cmd(OP_TRK_SET, 0, 8, 0, 0.f, 0);
    e.cmd(OP_TRK_SET, 0, 0, 0, vol, 0); e.cmd(OP_TRK_SET, 0, 2 + sendIdx, 0, 1.f, 0);
    if (pre) e.cmd(OP_TRK_SET, 0, 17 + sendIdx, 0, 1.f, 0);
    float c[208]; std::vector<float> in(B * 2), out(B * 2); double ph = 0, s = 0; int n = 0;
    for (int f = 0; f < 120; f++) {
        for (int i = 0; i < B; i++) { float v = 0.4f * (float)std::sin(ph); ph += 2 * 3.14159265358979 * 220.0 / 48000.0; in[2 * i] = in[2 * i + 1] = v; }
        e.process(out.data(), B, in.data(), 2);
        if (f >= 60) for (int i = 0; i < B; i++) { s += out[2 * i] * out[2 * i]; n++; }
    }
    e.getTrackCfg(0, c); CK(c[174 + sendIdx] == (pre ? 1.f : 0.f), "cfg reports sendPre");
    return (float)std::sqrt(s / n);
}
int main() {
    for (int k = 0; k < 2; k++) {
        float post = rms(k, false, 0.f), pre = rms(k, true, 0.f), preUp = rms(k, true, 0.85f), postUp = rms(k, false, 0.85f);
        printf("send %d: POST(vol0) %.6f PRE(vol0) %.6f PRE(vol.85) %.6f POST(vol.85) %.6f\n", k, post, pre, preUp, postUp);
        CK(post < 1e-4f, "POST with zero gain is silent"); CK(pre > 1e-3f, "PRE with zero gain reaches the return");
        CK(postUp > 1e-3f, "POST audible with gain");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
