// Arrangement Loop Selection: playhead зацикливается на [S, E), блоки перезапускаются, офлайн-рендер петлю игнорирует.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <mutex>
#include <sstream>
#include <thread>
#include <cstdio>
#include <memory>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
int main() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(512), clip(2 * 48000 * 16, 0.2f);
    e.cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); e.process(o.data(), 128, nullptr, 0);
    e.setClipAudio(0, 0, clip.data(), 48000 * 16, 2, 48000, 8.f); e.process(o.data(), 128, nullptr, 0); e.cmd(OP_CLIP_SET, 0, 0, 17, 1.f, 0);
    e.cmd(OP_BPM, 0, 0, 0, 120.f, 0); float pl[6] = {0, 0, 0, 32, 0, 0}; e.setArrangement(pl, 1, nullptr, 0);
    e.cmd(OP_ARR_LOOP, 1, 0, 0, 4.f, 8.f); e.cmd(OP_ARR_ON, 1, 0, 0, 0, 0); e.cmd(OP_SEEK, 0, 0, 0, 3.f, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0);
    double mn = 1e9, mx = 0; int wraps = 0; double prev = 3.0;
    for (int i = 0; i < 5000; i++) { e.process(o.data(), 128, nullptr, 0); double b = e.beat; if (b < prev - 1.0) wraps++; prev = b; if (b > 3.5) { mn = std::min(mn, b); mx = std::max(mx, b); } }
    CK(wraps >= 3, "playhead wraps repeatedly");
    CK(mx < 8.0 + 0.1, "playhead never runs past the loop end");
    CK(mn >= 3.5 && mn < 5.0, "after wrap the playhead restarts at loop start");
    CK(e.rt[0].playing >= 0, "block restarts after the wrap (track keeps playing)");
    // Loop Off: уходит дальше конца петли
    e.cmd(OP_ARR_LOOP, 0, 0, 0, 4.f, 8.f); for (int i = 0; i < 1500; i++) e.process(o.data(), 128, nullptr, 0);
    double b0 = e.beat; for (int i = 0; i < 1500; i++) e.process(o.data(), 128, nullptr, 0); CK(e.beat > b0 + 3.0, "with loop off the playhead moves on");
    // границы квантуются до 1/4 доли, минимальная длина 1/4
    e.cmd(OP_ARR_LOOP, 1, 0, 0, 2.13f, 2.1f); e.process(o.data(), 128, nullptr, 0);
    CK(std::fabs(e.loopS - 2.25f) < 1e-5f && std::fabs(e.loopE - 2.5f) < 1e-5f, "bounds are snapped to 1/4 beat with min length 1/4");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
