// Хост-тест Loop End: петля внутри клипа Loop Start..Loop End (аудио и MIDI), без выхода за Loop End, периодично; Loop Off — играет до конца клипа.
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
#include <sys/mman.h>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
// 8 долей по 24000 кадров (120 BPM): доля k имеет уровень 0.04*(k+1)
static std::vector<float> makeClip() { std::vector<float> v(2 * 24000 * 8); for (int k = 0; k < 8; k++) for (int i = 0; i < 24000; i++) v[2 * (k * 24000 + i)] = v[2 * (k * 24000 + i) + 1] = 0.04f * (k + 1); return v; }
struct Run { std::vector<float> out; int onset = -1; };
static Run play(float loopStart, float loopEnd, bool loop, int beats) {
    auto e = std::make_unique<Engine>(); std::vector<float> o(2048); int T = 10, s = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    auto clip = makeClip(); e->setClipAudio(T, s, clip.data(), 24000 * 8, 2, 48000, 2.f); e->process(o.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, s, 4, 0.f, 0); e->cmd(OP_CLIP_SET, T, s, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, s, 5, 8.f, 0);
    e->cmd(OP_CLIP_SET, T, s, 2, loop ? 1.f : 0.f, 0); e->cmd(OP_CLIP_SET, T, s, 20, loopStart, 0); e->cmd(OP_CLIP_SET, T, s, 23, loopEnd, 0); e->cmd(OP_CLIP_SET, T, s, 21, 5.f, 0);
    e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
    Run r; int total = 24000 * beats + 48000 * 4;
    for (int done = 0; done < total; done += 192) { e->process(o.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) r.out.push_back(o[2 * i]); }
    for (size_t i = 0; i < r.out.size(); i++) if (r.out[i] > 0.002f) { r.onset = (int)i; break; }
    return r;
}
static double meanAt(const Run& r, double beat) { int a = r.onset + (int)(beat * 24000) + 6000, b = a + 12000; double m = 0; for (int i = a; i < b; i++) m += r.out[i]; return m / (b - a); }
struct Probe : Instrument {
    std::vector<int> on; void noteOn(int n, float) override { on.push_back(n); } void noteOff(int) override {} void allOff() override {}
    void render(float*, float*, int, double) override {}
};
static void run(Engine& e, double beats) { std::vector<float> o(1024); int n = (int)(beats * 60.0 / e.bpm * 48000.0 / 512.0) + 1; for (int i = 0; i < n; i++) e.process(o.data(), 512, nullptr, 0); }
int main() {
    // Аудио: Loop Start = 2, Loop End = 6 -> уровни долей: 0,1,2,3,4,5 | 2,3,4,5 | 2,3,4,5 ; долей 6 и 7 нет
    { Run r = play(2.f, 6.f, true, 14); CK(r.onset >= 0, "audio onset");
      double L2 = meanAt(r, 2), L5 = meanAt(r, 5);
      printf("audio brace: b0=%.3f b2=%.3f b5=%.3f b6=%.3f b7=%.3f b9=%.3f b10=%.3f\n", meanAt(r, 0), L2, L5, meanAt(r, 6), meanAt(r, 7), meanAt(r, 9), meanAt(r, 10));
      CK(meanAt(r, 0) < L2 * 0.6, "first pass starts at clip start");
      CK(std::fabs(meanAt(r, 6) / L2 - 1.0) < 0.06, "after Loop End returns to Loop Start (beat 6 = level of beat 2)");
      CK(std::fabs(meanAt(r, 9) / L5 - 1.0) < 0.06, "second pass beat 3 of the brace reaches Loop End-1");
      CK(std::fabs(meanAt(r, 10) / L2 - 1.0) < 0.06, "periodic with a 4-beat brace");
      int over = 0; for (int i = r.onset + 24000 * 3; i < (int)r.out.size() - 48000 * 4; i++) if (r.out[i] > 0.04 * 2 * 6 + 0.015) over++;   // допустим только 5-мс хвост кроссфейда на каждом возврате
      printf("samples past Loop End level: %d\n", over); CK(over < 3 * 300, "never plays past Loop End (only the 5 ms crossfade tail)");
      double jump = 0; for (size_t i = r.onset + 1; i < r.out.size(); i++) jump = std::max<double>(jump, std::fabs(r.out[i] - r.out[i - 1])); CK(jump < 0.25, "no clicks at loop wrap (crossfade)"); }
    // Loop End = 0: поведение как раньше (до конца клипа, уровень доли 8 достигается)
    { Run r = play(0.f, 0.f, true, 10); double b7 = meanAt(r, 7), b0 = meanAt(r, 0); CK(b7 / b0 > 7.0, "loopEnd=0 plays to clip end"); }
    // Loop Off: Loop End игнорируется
    { Run r = play(2.f, 6.f, false, 10); double b7 = meanAt(r, 7), b0 = meanAt(r, 0); CK(b7 / b0 > 7.0, "loop off ignores Loop End"); }
    // MIDI: ноты 60..63 на долях 0..3 в клипе на 4 доли; Loop Start = 1, Loop End = 3 -> 60 61 62 | 61 62 | 61 62
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; float nt[16] = {0, 1, 60, 100, 1, 1, 61, 100, 2, 1, 62, 100, 3, 1, 63, 100};
      e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); run(e, 0.1); e.setClipNotes(0, 0, nt, 4, 4.f); run(e, 0.1);
      e.cmd(OP_CLIP_SET, 0, 0, 20, 1.f, 0); e.cmd(OP_CLIP_SET, 0, 0, 23, 3.f, 0); run(e, 0.1);
      float info[32]; e.getClipInfo(0, 0, info); CK(std::fabs(info[25] - 3.f) < 1e-4f && std::fabs(info[22] - 1.f) < 1e-4f, "getClipInfo exposes loopEnd (25) and loopStart (22)");
      Probe* pr = new Probe(); delete e.trk[0].inst; e.trk[0].inst = pr;
      e.cmd(OP_GLOBALQ, 0, 0, 0, 0, 0); e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); run(e, 9.0);
      printf("midi brace:"); for (int x : pr->on) printf(" %d", x); printf("\n");
      CK(pr->on.size() >= 7, "midi brace: enough notes");
      if (pr->on.size() >= 7) CK(pr->on[0] == 60 && pr->on[1] == 61 && pr->on[2] == 62 && pr->on[3] == 61 && pr->on[4] == 62 && pr->on[5] == 61 && pr->on[6] == 62, "midi: 60 61 62 | 61 62 | 61 62");
      bool no63 = true; for (int x : pr->on) if (x == 63) no63 = false; CK(no63, "midi: note after Loop End never plays"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
