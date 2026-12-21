// Warp: тишина перед первым маркером, сдвинутым вправо (маркер с исходной точкой = Start), и звук ровно с маркера.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <cstdio>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static void mk(Engine& e, int t, int s, int i, float cb, float sb) { e.cmd(OP_WARP_MK, t, s, i, cb, sb); }
static void run(int mode) {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(512);
    e.cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); e.process(o.data(), 128, nullptr, 0);
    std::vector<float> clip(2 * 48000 * 8, 0.3f);
    e.setClipAudio(0, 0, clip.data(), 48000 * 8, 2, 48000, 120.f); e.process(o.data(), 128, nullptr, 0);
    e.cmd(OP_BPM, 0, 0, 0, 120.f, 0); e.cmd(OP_CLIP_SET, 0, 0, 17, 1.f, 0); e.cmd(OP_CLIP_SET, 0, 0, 4, (float)mode, 0); e.cmd(OP_CLIP_SET, 0, 0, 5, 8.f, 0);
    mk(e, 0, 0, 0, 2.f, 0.f); mk(e, 0, 0, 1, 8.f, 6.f); mk(e, 0, 0, 255, 2.f, 0.f);
    for (int i = 0; i < 4; i++) e.process(o.data(), 128, nullptr, 0);
    e.cmd(OP_LAUNCH_SCENE, 0, 0, 0, 0, 0);
    double eIntro = 0, eBody = 0; int nI = 0, nB = 0;
    for (int k = 0; k < 4000 && e.beat < 6.0; k++) {
        const double b0 = e.beat; e.process(o.data(), 128, nullptr, 0);
        double sum = 0; for (int i = 0; i < 256; i++) sum += std::fabs(o[i]);
        if (b0 > 0.3 && b0 < 1.7) { eIntro += sum; nI += 256; } else if (b0 > 2.6 && b0 < 5.5) { eBody += sum; nB += 256; }
    }
    const double a = nI ? eIntro / nI : 1, b = nB ? eBody / nB : 0;
    printf("mode %d: intro %.5f body %.5f\n", mode, a, b);
    CK(nI > 1000 && nB > 1000, "enough audio blocks measured");
    CK(a < 0.002, "silence before the shifted first marker");
    CK(b > 0.02, "sound plays after the marker");
}
int main() { run(WM_REPITCH); run(WM_COMPLEX); if (fails == 0) printf("test_warp_intro ALL OK\n"); return fails ? 1 : 0; }
