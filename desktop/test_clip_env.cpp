// Хост-тест Clip Envelopes: вычисление кривых, Transposition (непрерывно, без щелчков), Gain, MIDI-транспонирование, глубокая копия при передаче клипа.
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
static std::vector<float> sine(int frames, double hz) { std::vector<float> v(2 * frames); for (int i = 0; i < frames; i++) v[2 * i] = v[2 * i + 1] = 0.5f * (float)std::sin(6.283185307179586 * hz * i / 48000.0); return v; }
static double freqOf(const std::vector<float>& x, int a, int b) { int zc = 0; for (int i = a + 1; i < b; i++) if (x[i - 1] <= 0 && x[i] > 0) zc++; return zc * 48000.0 / (b - a); }
static std::vector<float> play(const std::vector<float>& env, int mode = 0) {
    auto e = std::make_unique<Engine>(); std::vector<float> o(2048); int T = 10, s = 0;
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    auto clip = sine(48000 * 4, 220.0); e->setClipAudio(T, s, clip.data(), 48000 * 4, 2, 48000, 2.f); e->process(o.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, s, 4, (float)mode, 0); e->cmd(OP_CLIP_SET, T, s, 16, 120.f, 0); e->cmd(OP_CLIP_SET, T, s, 5, 8.f, 0); e->cmd(OP_CLIP_SET, T, s, 2, 0.f, 0);
    if (!env.empty()) e->putClipEnv(T, s, env.data(), (int)env.size());
    e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, s, 0, 0, 0);
    std::vector<float> r;
    for (int done = 0; done < 48000 * 4; done += 192) { e->process(o.data(), 192, nullptr, 0); for (int i = 0; i < 192; i++) r.push_back(o[2 * i]); }
    return r;
}
static void run(Engine& e, double beats) { std::vector<float> o(1024); int n = (int)(beats * 60.0 / e.bpm * 48000.0 / 512.0) + 1; for (int i = 0; i < n; i++) e.process(o.data(), 512, nullptr, 0); }
struct Probe : Instrument { std::vector<int> on; void noteOn(int n, float) override { on.push_back(n); } void noteOff(int) override {} void allOff() override {} void render(float*, float*, int, double) override {} };
int main() {
    // --- кривые
    { cenv::Lane L; L.target = cenv::T_TRANSPOSE; L.n = 2; L.p[0] = {0, 0, 0}; L.p[1] = {4, 12, 0};
      CK(std::fabs(cenv::eval(L, 2.0) - 6.f) < 1e-5f, "linear mid"); CK(cenv::eval(L, -1.0) == 0.f && cenv::eval(L, 9.0) == 12.f, "clamped ends");
      L.p[0].curve = 0.8f; CK(cenv::eval(L, 2.0) < 6.f, "positive tension bends down"); L.p[0].curve = -0.8f; CK(cenv::eval(L, 2.0) > 6.f, "negative tension bends up");
      L.p[0].curve = 0; L.linked = 0; L.loopLen = 2.f; CK(std::fabs(cenv::eval(L, 5.0) - cenv::eval(L, 1.0)) < 1e-5f, "unlinked loops with own length");
      CK(std::fabs(cenv::eval(L, 1.0) - 3.f) < 1e-5f, "unlinked value at 1 beat of 4-beat curve"); }
    // --- Transposition постоянная +12: частота x2 (Varispeed / Re-Pitch)
    { std::vector<float> base = play({}); std::vector<float> up = play({1, 1, 0, 0, 1, 4, 2, 0, 12, 0, 4, 12, 0}); (void)up;
      double f0 = freqOf(base, 12000, 60000), f1 = freqOf(up, 12000, 60000);
      printf("const +12: %.1f -> %.1f Hz\n", f0, f1); CK(std::fabs(f1 / f0 - 2.0) < 0.05, "const +12 st doubles frequency"); }
    // --- Transposition-рампа 0 -> +12 за 8 долей клипа (4 с): плавный рост частоты, без щелчков
    { std::vector<float> r = play({1, 1, 0, 0, 1, 8, 2, 0, 0, 0, 8, 12, 0});
      double fa = freqOf(r, 4000, 28000), fb = freqOf(r, 80000, 104000); printf("ramp: early %.1f late %.1f\n", fa, fb);
      CK(fb > fa * 1.3, "transposition ramp raises pitch continuously");
      double jump = 0; for (size_t i = 1; i < r.size(); i++) jump = std::max<double>(jump, std::fabs(r[i] - r[i - 1])); CK(jump < 0.2, "no clicks while pitch moves"); }
    // --- Gain -24 дБ
    { std::vector<float> r = play({1, 2, 0, 0, 1, 8, 2, 0, -24, 0, 8, -24, 0}); float pk = 0; for (int i = 20000; i < 60000; i++) pk = std::max(pk, std::fabs(r[i]));
      printf("gain -24 dB peak %.4f\n", pk); CK(pk < 0.08f && pk > 0.05f, "gain lane -24 dB scales to ~0.063"); }
    // --- MIDI: Transposition +5 на весь клип
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; float nt[8] = {0, 1, 60, 100, 1, 1, 62, 100};
      e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); run(e, 0.1); e.setClipNotes(0, 0, nt, 2, 4.f); run(e, 0.1);
      float env[] = {1, 1, 0, 0, 1, 4, 2, 0, 5, 0, 4, 5, 0}; e.putClipEnv(0, 0, env, 13); run(e, 0.1);
      Probe* pr = new Probe(); delete e.trk[0].inst; e.trk[0].inst = pr;
      e.cmd(OP_GLOBALQ, 0, 0, 0, 0, 0); e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); run(e, 3.0);
      CK(pr->on.size() >= 2 && pr->on[0] == 65 && pr->on[1] == 67, "midi notes transposed by +5 via envelope");
      // глубокая копия: клип, переданный на другую дорожку, имеет собственные огибающие
      ClipCfg* n = e.newCfgFrom(0, 0); CK(n->env && n->env != e.clips[0][0].env && n->env->n == 1, "newCfgFrom deep-copies envelopes"); delete n->env; delete n->notes; delete n;
      e.putClipEnv(0, 0, nullptr, 0); run(e, 0.2); for (int i = 0; i < 20; i++) e.drainRetired(); CK(e.clips[0][0].env == nullptr, "empty put removes envelopes"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
