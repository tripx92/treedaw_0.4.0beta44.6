// Global Record: запись запусков сцен в Arrangement (точные метки старта и смены), захват уже играющих клипов, Back to Arrangement.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <sstream>
#include <thread>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct Ev { int t, slot; float beat; };
static std::vector<Ev> drain(Engine& e) { float b[96]; std::vector<Ev> v; int n; while ((n = e.pollArrEvents(b, 32)) > 0) for (int i = 0; i < n; i++) v.push_back({(int)b[i * 3], (int)b[i * 3 + 1], b[i * 3 + 2]}); return v; }
static void runTo(Engine& e, double beat) { std::vector<float> o(512); while (e.beat < beat) e.process(o.data(), 128, nullptr, 0); }
static void setup(Engine& e, int nt) {
    std::vector<float> o(512); std::vector<float> clip(2 * 48000 * 10, 0.2f);
    for (int t = 0; t < nt; t++) {
        e.cmd(OP_TRK_CREATE, t, TT_AUDIO, -1, 0, 0); e.process(o.data(), 128, nullptr, 0);
        for (int s = 0; s < 2; s++) { e.setClipAudio(t, s, clip.data(), 48000 * 10, 2, 48000, 4.f); e.process(o.data(), 128, nullptr, 0); e.cmd(OP_CLIP_SET, t, s, 17, 1.f, 0); }
    }
    e.cmd(OP_BPM, 0, 0, 0, 120.f, 0); e.process(o.data(), 128, nullptr, 0);
}
int main() {
    { // запись: сцена 0 с нуля, сцена 1 на доле 16
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 3);
        e.cmd(OP_ARR_REC, 1, 0, 0, 0, 0); e.cmd(OP_LAUNCH_SCENE, 0, 0, 0, 0, 0);
        runTo(e, 15.5); auto ev0 = drain(e);
        int starts0 = 0; for (auto& v : ev0) if (v.slot == 0 && std::fabs(v.beat) < 0.05f) starts0++;
        CK(starts0 == 3, "scene 0: three tracks start at 1.1.1 (beat 0.0)");
        e.cmd(OP_LAUNCH_SCENE, 1, 0, 0, 0, 0); runTo(e, 20.0); auto ev1 = drain(e);
        int sw = 0; for (auto& v : ev1) if (v.slot == 1 && std::fabs(v.beat - 16.f) < 0.05f) sw++;
        CK(sw == 3, "scene 1: all three tracks switch exactly at beat 16.0");
        e.cmd(OP_ARR_REC, 0, 0, 0, 0, 0); runTo(e, 20.5);
    }
    { // старт записи при уже играющих клипах: блоки открываются на текущей доле
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 2);
        e.cmd(OP_LAUNCH_SCENE, 0, 0, 0, 0, 0); runTo(e, 5.0); drain(e);
        double b0 = e.beat; e.cmd(OP_ARR_REC, 1, 0, 0, 0, 0); runTo(e, b0 + 0.5); auto ev = drain(e);
        int open = 0; for (auto& v : ev) if (v.slot == 0 && std::fabs(v.beat - b0) < 0.1f) open++;
        CK(open == 2, "REC pressed while clips play: engine captures both running clips");
        // остановка дорожки при записи закрывается событием slot = -1
        e.cmd(OP_STOP_TRACK, 0, 0, 0, 0, 0); runTo(e, b0 + 8.5); auto ev2 = drain(e);
        bool closed = false; for (auto& v : ev2) if (v.t == 0 && v.slot == -1) closed = true; CK(closed, "stop is recorded as slot -1");
    }
    { // Back to Arrangement: запуск в Session при играющем Arrangement перехватывает дорожку, ARR_BACK возвращает
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 2);
        e.cmd(OP_ARR_ON, 1, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); runTo(e, 1.0);
        CK(e.arrTakenMask.load() == 0, "nothing taken at start");
        e.cmd(OP_LAUNCH, 1, 0, 0, 0, 0); runTo(e, 2.0); CK((e.arrTakenMask.load() & 2) && !(e.arrTakenMask.load() & 1), "session launch takes over only that track");
        e.cmd(OP_ARR_BACK, 0, 0, 0, 0, 0); runTo(e, 3.0); CK(e.arrTakenMask.load() == 0, "Back to Arrangement releases all tracks");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
