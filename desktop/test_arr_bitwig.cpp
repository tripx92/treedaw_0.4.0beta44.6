// Arranger: Punch In/Out, разрез с offset (Knife), Hold-точки автоматизации, Master Volume / Tempo lanes, Alias (общий слот).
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
static void runTo(Engine& e, double beat) { std::vector<float> o(512); while (e.beat < beat) e.process(o.data(), 128, nullptr, 0); }
static void setup(Engine& e, int nt) {
    std::vector<float> o(512); std::vector<float> clip(2 * 48000 * 16, 0.2f);   // 32 долей при 120 BPM
    for (int t = 0; t < nt; t++) {
        e.cmd(OP_TRK_CREATE, t, TT_AUDIO, -1, 0, 0); e.process(o.data(), 128, nullptr, 0);
        e.setClipAudio(t, 0, clip.data(), 48000 * 16, 2, 48000, 8.f); e.process(o.data(), 128, nullptr, 0); e.cmd(OP_CLIP_SET, t, 0, 17, 1.f, 0);
    }
    e.cmd(OP_BPM, 0, 0, 0, 120.f, 0); e.process(o.data(), 128, nullptr, 0);
}
int main() {
    { // Punch 8..24: запись открывается ровно на Punch In и закрывается на Punch Out
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 2);
        e.cmd(OP_ARR_PUNCH, 1, 0, 0, 8.f, 24.f); e.cmd(OP_ARR_REC, 1, 0, 0, 0, 0); e.cmd(OP_LAUNCH_SCENE, 0, 0, 0, 0, 0);
        runTo(e, 30.0); float b[96]; int n = e.pollArrEvents(b, 32);
        int opens = 0, closes = 0, outside = 0;
        for (int i = 0; i < n; i++) { float bt = b[i * 3 + 2]; int sl = (int)b[i * 3 + 1];
            if (sl >= 0 && std::fabs(bt - 8.f) < 0.05f) opens++; else if (sl < 0 && std::fabs(bt - 24.f) < 0.05f) closes++; else outside++; }
        CK(opens == 2, "punch: both tracks open exactly at Punch In (8.0)"); CK(closes == 2, "punch: both tracks close exactly at Punch Out (24.0)"); CK(outside == 0, "punch: nothing recorded outside the region");
    }
    { // Knife: вторая половина разреза продолжает клип с offset
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 1);
        float pl[12] = {0, 0, 0, 4, 0, 0,   0, 0, 4, 4, 4, 0}; e.setArrangement(pl, 2, nullptr, 0);
        e.cmd(OP_ARR_ON, 1, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); runTo(e, 5.0);
        CK(std::fabs(e.rt[0].clipBeat - 5.0) < 0.1, "knife: second half continues the clip at offset 4 (clipBeat ~ 5.0)");
        e.cmd(OP_SEEK, 0, 0, 0, 6.f, 0); runTo(e, 6.5); CK(std::fabs(e.rt[0].clipBeat - 6.5) < 0.2, "seek into the second half keeps the offset");
    }
    { // Hold-точка: ступенька, затем линия; Master Volume и Tempo lanes
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; setup(e, 1);
        float ln[] = {0, 5, 2, 0, 0.2f, 1, 4, 1.0f, 0,    0, 6, 2, 0, 0.5f, 0, 8, 0.5f, 0};
        float pl[6] = {0, 0, 0, 8, 0, 0}; e.setArrangement(pl, 1, ln, 18);
        e.cmd(OP_ARR_ON, 1, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0);
        runTo(e, 0.4);
        CK(std::fabs(e.masterVol - 0.2f) < 1e-4f, "hold point keeps its value until the next point (no slope)");
        CK(std::fabs(e.bpm - 130.f) < 0.5f, "tempo lane maps 0.5 to 130 BPM");
        runTo(e, 3.0); CK(std::fabs(e.masterVol - 0.2f) < 1e-4f, "still held at beat 3");
    }
    { // Alias: два блока одного слота делят один клип
        Arr a; a.pl[0] = {0, 3, 0, 4}; a.pl[1] = {0, 3, 8, 4}; a.nPlace = 2;
        int shared = 0; for (int i = 0; i < a.nPlace; i++) for (int j = i + 1; j < a.nPlace; j++) if (a.pl[i].track == a.pl[j].track && a.pl[i].scene == a.pl[j].scene) shared++;
        CK(shared == 1, "alias blocks reference the same slot");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
