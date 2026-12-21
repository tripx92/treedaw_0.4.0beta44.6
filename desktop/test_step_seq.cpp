// Step Sequencer клип: порождение нот, полиритмия, направления, свинг, ratchet, Chance, конвертация, интеграция в движок.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <cstdio>
#include <memory>
#include <mutex>
#include <set>
#include <sstream>
#include <thread>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct Ev { int p, v; double t, e; };
static std::vector<Ev> gather(const stq::Seq& S, double a, double b, double len, float chanceRoll = 0.f) {
    std::vector<Ev> o; stq::collect(S, a, b, len, 7u, [&]() { return chanceRoll; }, [&](int p, int v, double t, double e) { o.push_back({p, v, t, e}); });
    std::sort(o.begin(), o.end(), [](const Ev& x, const Ev& y) { return x.t < y.t || (x.t == y.t && x.p < y.p); }); return o;
}
struct Probe : Instrument {
    std::vector<int> on; void noteOn(int n, float) override { on.push_back(n); } void noteOff(int) override {} void allOff() override {}
    void render(float*, float*, int, double) override {}
};
static void run(Engine& e, double beats) { std::vector<float> o(1024); int n = (int)(beats * 60.0 / e.bpm * 48000.0 / 512.0) + 1; for (int i = 0; i < n; i++) e.process(o.data(), 512, nullptr, 0); }
int main() {
    { stq::Seq S; stq::defaultSeq(S); auto v = gather(S, 0, 4, 4);   // 4 бочки + 2 малых + 4 хэта = 10 нот
      int k = 0; for (auto& e : v) if (e.p == 36) k++;
      CK(k == 4, "default: 4 kicks per bar"); CK(v.size() == 10, "default pattern has 10 hits in the bar");
      for (auto& e : v) if (e.p == 36) CK(std::fabs(e.t - std::round(e.t)) < 1e-9, "kicks on beats");
      auto w = gather(S, 4, 8, 4); CK(w.empty(), "nothing outside clip length"); }
    { stq::Seq S; S.nLanes = 2; S.lane[0].pitch = 60; S.lane[0].steps = 5; S.lane[1].pitch = 61; S.lane[1].steps = 16;   // полиритмия 5 против 16, шаг 1/16
      for (int i = 0; i < 5; i++) S.lane[0].c[i].on = 1; S.lane[1].c[0].on = 1;
      auto v = gather(S, 0, 8, 8); int a = 0, b = 0; for (auto& e : v) { if (e.p == 60) a++; else b++; }
      CK(a == 32, "lane of 5 steps fires every 16th"); CK(b == 2, "lane of 16 steps fires once per 4 beats");
      S.lane[0].c[1].on = 0; S.lane[0].c[3].on = 0; auto u = gather(S, 0, 4, 4); int c = 0; for (auto& e : u) if (e.p == 60) { c++; double ph = std::fmod(e.t / 0.25, 5.0); CK(std::fabs(ph - std::round(ph)) < 1e-6 && ((int)std::lround(ph) % 5 == 0 || (int)std::lround(ph) % 5 == 2 || (int)std::lround(ph) % 5 == 4), "pattern index follows k mod 5"); }
      CK(c == 16 * 3 / 5 + 1 || c == 10 || c == 9 || c == 11, "polyrhythm hit count plausible"); }
    { stq::Seq S; S.nLanes = 1; S.lane[0].steps = 4; for (int i = 0; i < 4; i++) { S.lane[0].c[i].on = 1; S.lane[0].c[i].vel = (uint8_t)(10 + i); }
      auto fw = gather(S, 0, 1, 4); CK(fw.size() == 4 && fw[0].v == 10 && fw[3].v == 13, "forward order");
      S.lane[0].dir = stq::BACK; auto bw = gather(S, 0, 1, 4); CK(bw[0].v == 13 && bw[3].v == 10, "backward order");
      S.lane[0].dir = stq::PINGPONG; auto pp = gather(S, 0, 1.75, 4); int ex[7] = {10, 11, 12, 13, 12, 11, 10}; bool ok = pp.size() == 7; for (int i = 0; ok && i < 7; i++) ok = pp[i].v == ex[i]; CK(ok, "ping-pong 0 1 2 3 2 1 0");
      S.lane[0].dir = stq::RANDOM; auto r1 = gather(S, 0, 4, 8), r2 = gather(S, 0, 4, 8); bool same = r1.size() == r2.size(); for (size_t i = 0; same && i < r1.size(); i++) same = r1[i].v == r2[i].v; CK(same, "random direction is deterministic for a given seed"); }
    { stq::Seq S; S.nLanes = 1; S.lane[0].steps = 4; for (int i = 0; i < 4; i++) S.lane[0].c[i].on = 1; S.lane[0].swing = 25; S.lane[0].c[2].off = 10;
      auto v = gather(S, 0, 1, 4); CK(std::fabs(v[0].t) < 1e-9, "step 0 straight"); CK(std::fabs(v[1].t - (0.25 + 0.0625)) < 1e-9, "odd step delayed by swing 25% of a step... of step size");
      CK(std::fabs(v[2].t - (0.5 + 0.025)) < 1e-9, "per-step offset 10% of the step"); CK(std::fabs(v[3].t - (0.75 + 0.0625)) < 1e-9, "swing on step 3"); }
    { stq::Seq S; S.nLanes = 1; S.lane[0].steps = 1; S.lane[0].c[0].on = 1; S.lane[0].c[0].rep = 4; S.lane[0].c[0].len = 50;
      auto v = gather(S, 0, 0.25, 4); CK(v.size() == 4, "ratchet x4"); if (v.size() == 4) { CK(std::fabs(v[1].t - 0.0625) < 1e-9, "ratchet spacing"); CK(std::fabs((v[0].e - v[0].t) - 0.25 * 0.5 / 4) < 1e-9, "ratchet gate = len% of sub-step"); } }
    { stq::Seq S; S.nLanes = 1; S.lane[0].steps = 1; S.lane[0].c[0].on = 1; S.lane[0].c[0].chance = 50;
      int hit = 0, tot = 0; uint32_t st = 12345; std::vector<Ev> o;
      stq::collect(S, 0, 400, 400, 1u, [&]() { st = st * 1664525u + 1013904223u; return (float)((st >> 8) * (1.0 / 16777216.0)); }, [&](int, int, double, double) { hit++; }); tot = 400 * 4;
      CK(hit > tot * 0.42 && hit < tot * 0.58, "chance 50% gives about half"); S.lane[0].c[0].chance = 0; CK(gather(S, 0, 4, 4, 0.5f).empty(), "chance 0 never fires"); S.lane[0].c[0].chance = 100; CK(gather(S, 0, 1, 4, 0.99f).size() == 4, "chance 100 always fires"); }
    { float d[12] = {0, 0.25f, 36, 100,  1, 0.25f, 38, 90,  2.5f, 0.25f, 36, 80}; stq::Seq S; stq::fromNotes(d, 3, 4.0, S);
      CK(S.nLanes == 2 && S.lane[0].pitch == 36 && S.lane[1].pitch == 38, "fromNotes: lanes sorted by pitch"); CK(S.lane[0].steps == 16, "fromNotes: 16 steps for one bar");
      float o[64]; int n = stq::toNotes(S, 4.0, o, 16); CK(n == 3, "toNotes: 3 notes"); std::set<int> got; for (int i = 0; i < n; i++) got.insert((int)std::lround(o[i * 4] * 4) * 1000 + (int)o[i * 4 + 2]);
      CK(got.count(0 * 1000 + 36) && got.count(4 * 1000 + 38) && got.count(10 * 1000 + 36), "round trip keeps positions and pitches"); }
    { stq::Seq S; stq::defaultSeq(S); S.lane[1].swing = 12; S.lane[2].dir = stq::PINGPONG; S.lane[0].c[3].rep = 3; S.lane[0].c[3].off = -20; std::vector<float> pk(stq::packedSize()); stq::pack(S, pk.data());
      stq::Seq U; stq::unpack(pk.data(), U); CK(U.nLanes == S.nLanes && U.lane[1].swing == 12 && U.lane[2].dir == stq::PINGPONG && U.lane[0].c[3].rep == 3 && U.lane[0].c[3].off == -20, "pack/unpack round trip");
      stq::apply(U, 1 | (5 << 5) | (stq::F_ON << 13), 1.f); CK(U.lane[1].c[5].on == 1, "apply: step on"); stq::apply(U, 1 | (5 << 5) | (stq::F_VEL << 13), 200.f); CK(U.lane[1].c[5].vel == 127, "apply: velocity clamped");
      stq::apply(U, 0 | (stq::LANE_ONLY << 5) | (stq::L_STEPS << 13), 200.f); CK(U.lane[0].steps == 128, "apply: steps clamped to 128");
      stq::apply(U, 0 | (stq::LANE_ONLY << 5) | (stq::L_ADD << 13), 48.f); CK(U.nLanes == 5 && U.lane[4].pitch == 48, "apply: add lane");
      stq::apply(U, 4 | (stq::LANE_ONLY << 5) | (stq::L_DEL << 13), 0.f); CK(U.nLanes == 4, "apply: delete lane"); }
    { // движок: клип играет, правки шагов командой, конвертация, session round trip
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.bpm = 240; e.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); run(e, 0.1);
        CK(e.seqPut(0, 0, nullptr, 4.f), "seqPut default"); run(e, 0.1);
        float info[32]; e.getClipInfo(0, 0, info); CK(info[0] == 2 && info[30] == 1.f && info[31] == 4.f, "clip info reports a seq clip with 4 lanes");
        Probe* pr = new Probe(); delete e.trk[0].inst; e.trk[0].inst = pr;
        e.cmd(OP_GLOBALQ, 0, 0, 0, 0, 0); e.cmd(OP_LAUNCH, 0, 0, 0, 0, 0); e.cmd(OP_PLAY, 0, 0, 0, 0, 0); run(e, 3.9);
        int kicks = 0; for (int p : pr->on) if (p == 36) kicks++; CK(kicks >= 3 && kicks <= 5, "engine plays the kicks of the first bar"); CK(pr->on.size() >= 8, "engine plays the whole pattern");
        size_t before = pr->on.size(); e.seqSet(0, 0, 0 | (stq::LANE_ONLY << 5) | (stq::L_MUTE << 13), 1.f); run(e, 4.0);
        int k2 = 0; for (size_t i = before; i < pr->on.size(); i++) if (pr->on[i] == 36) k2++; CK(k2 == 0, "muting a lane silences it");
        std::vector<float> pk(stq::packedSize()); CK(e.seqGet(0, 0, pk.data(), (int)pk.size()) == stq::packedSize(), "seqGet size"); CK(pk[1 + 5] == 1.f, "seqGet reflects mute");
        { float gn[64 * 4]; int gc = e.getNotes(0, 0, gn, 64 * 4); CK(gc >= 5, "getNotes on a seq clip returns the expanded pattern (for export / save)"); }
        CK(e.seqToNotes(0, 0), "seq -> notes"); run(e, 0.2); e.getClipInfo(0, 0, info); CK(info[30] == 0.f && info[5] > 5.f, "after conversion: plain MIDI clip with notes");
        CK(e.seqFromNotes(0, 0), "notes -> seq"); run(e, 0.2); e.getClipInfo(0, 0, info); CK(info[30] == 1.f && info[31] == 2.f, "back to seq: only the non-empty unmuted lanes (snare, hat) survive");
        CK(e.seqPut(0, 0, pk.data(), 8.f), "seqPut with data"); run(e, 0.2); e.getClipInfo(0, 0, info); CK(info[1] == 8.f, "length 8 beats");
        e.cmd(OP_CLIP_CLEAR, 0, 0, 0, 0, 0); run(e, 0.2); e.getClipInfo(0, 0, info); CK(info[0] == 0 && info[30] == 0.f, "clear removes the seq");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
