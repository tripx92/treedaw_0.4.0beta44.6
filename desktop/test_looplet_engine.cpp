// Looplet в движке: эффект в слоте дорожки, управление через OP_FX_EXT, запись входа клипа, экспорт петли в аудио-клип другой дорожки.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <cstdio>
#include <memory>
#include <mutex>
#include <sstream>
#include <thread>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
int main() {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; std::vector<float> o(512), src(2 * 48000 * 8);
    for (int i = 0; i < 48000 * 8; i++) src[i * 2] = src[i * 2 + 1] = 0.3f * (float)std::sin(2 * M_PI * 220.0 * i / 48000.0);
    e.cmd(OP_TRK_CREATE, 0, TT_AUDIO, -1, 0, 0); e.cmd(OP_TRK_CREATE, 1, TT_AUDIO, -1, 0, 0); e.process(o.data(), 128, nullptr, 0);
    e.setClipAudio(0, 0, src.data(), 48000 * 8, 2, 48000, 4.f); e.process(o.data(), 128, nullptr, 0);
    CK(e.setEffect(0, 0, 24), "Looplet in an FX slot"); e.process(o.data(), 128, nullptr, 0);
    float x[160]; CK(e.getFxExt(0, 0, x, 160) && x[8] == 0.f, "starts empty"); e.cmd(OP_BPM, 0, 0, 0, 120.f, 0);
    e.cmd(OP_FX_EXT, 0, 0, 4, 0.f, 0); e.cmd(OP_FX_EXT, 0, 0, 3, 1.f, 0);   // без квантования, длина 1 такт
    e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); for (int i = 0; i < 100; i++) e.process(o.data(), 256, nullptr, 0);
    e.cmd(OP_FX_EXT, 0, 0, 150, 1.f, 0); e.process(o.data(), 128, nullptr, 0); e.getFxExt(0, 0, x, 160); CK(x[8] == 1.f, "recording via OP_FX_EXT");
    for (int i = 0; i < 500; i++) e.process(o.data(), 256, nullptr, 0); e.getFxExt(0, 0, x, 160); CK(x[8] == 2.f && std::fabs(x[10] - 2.f) < 0.01f, "1 bar recorded, now playing");
    CK(e.loopletToClip(0, 0, 1, 2), "export to an audio clip"); for (int i = 0; i < 20; i++) e.process(o.data(), 256, nullptr, 0);
    float info[32]; e.getClipInfo(1, 2, info); CK(info[0] == 1.f, "target slot holds an audio clip"); CK(!e.loopletToClip(0, 0, 0, 40 + 100), "invalid scene rejected");
    CK(!e.loopletToClip(0, 1, 1, 3), "no Looplet in slot 1");
    e.setEffect(0, 0, -1); for (int i = 0; i < 10; i++) e.process(o.data(), 256, nullptr, 0); CK(!e.getFxExt(0, 0, x, 160), "slot is empty after removal");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
