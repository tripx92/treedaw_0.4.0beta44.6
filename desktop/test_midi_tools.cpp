// test_midi_tools: генераторы/трансформации нот, Swing/Groove (UI-поток + чистые функции).
#include <cstdio>
#include <cmath>
#include <vector>
#include <set>
#include <string>
#include "MidiTools.h"
using namespace mdaw::mt;
static int fails = 0;
#define CHECK(c, m) do { if (!(c)) { printf("FAIL: %s\n", m); fails++; } } while (0)
static const int MAJ = 0xAB5;   // C major: C D E F G A B

int main() {
    // Euclid E(3,8): ровно 3 импульса, расстояния 3-3-2
    auto e = euclid(8, 3, 0); int c = 0; for (bool b : e) c += b; CHECK(c == 3, "E(3,8) pulses");
    for (int st = 1; st <= 16; st++) for (int pu = 0; pu <= st; pu++) { auto v = euclid(st, pu, 0); int k = 0; for (bool b : v) k += b; CHECK(k == pu, "euclid count"); }
    { auto a = euclid(8, 3, 0), b = euclid(8, 3, 2); int shiftOk = 1; for (int i = 0; i < 8; i++) if (a[i] != b[(i + 2) % 8]) shiftOk = 0; CHECK(shiftOk, "euclid rotation"); }
    { float p[6] = { 8, 3, 0, 0.5f, 36, 100 }; auto o = genEuclid(p, 4.f); CHECK(o.size() == 3, "genEuclid 8 steps*0.5=4 beats => 3 notes"); }
    // Rhythm детерминирован, в границах
    { float p[5] = { 0.25f, 0.6f, 7, 36, 100 }; auto a = genRhythm(p, 4.f), b = genRhythm(p, 4.f); CHECK(a.size() == b.size() && a.size() > 3, "rhythm det");
      bool same = true; for (size_t i = 0; i < a.size(); i++) if (a[i].s != b[i].s || a[i].v != b[i].v) same = false; CHECK(same, "rhythm same");
      bool inb = true; for (auto& n : a) if (n.s < 0 || n.s >= 4.f || n.v < 1 || n.v > 127) inb = false; CHECK(inb, "rhythm bounds");
      p[2] = 8; auto d = genRhythm(p, 4.f); bool diff = d.size() != a.size(); for (size_t i = 0; !diff && i < a.size(); i++) if (a[i].s != d[i].s) diff = true; CHECK(diff, "rhythm seed differs"); }
    // Seed melody: все ноты в гамме, детерминизм
    { float p[6] = { 0.5f, 0.8f, 3, 60, 100, 3 }; auto a = genSeed(p, 8.f, MAJ), b = genSeed(p, 8.f, MAJ); CHECK(a.size() == b.size() && a.size() > 2, "seed det");
      bool ok = true; for (auto& n : a) if (!inKey((int)n.p, MAJ)) ok = false; CHECK(ok, "seed in scale");
      bool ord = true; for (size_t i = 1; i < a.size(); i++) if (a[i].s < a[i - 1].s) ord = false; (void)ord; }
    // Arp: порядок up/down/updown
    std::vector<Note> ch = { {0, 2, 60, 100}, {0, 2, 64, 100}, {0, 2, 67, 100} };
    { float p[5] = { 0, 0.5f, 0.8f, 1, 1 }; auto o = arpeggiate(ch, p); CHECK(o.size() == 4, "arp count");
      CHECK(o[0].p == 60 && o[1].p == 64 && o[2].p == 67 && o[3].p == 60, "arp up order");
      CHECK(std::fabs(o[1].s - 0.5f) < 1e-5 && std::fabs(o[0].l - 0.4f) < 1e-5, "arp timing/gate");
      p[0] = 1; o = arpeggiate(ch, p); CHECK(o[0].p == 67 && o[1].p == 64, "arp down");
      p[0] = 2; p[1] = 0.25f; o = arpeggiate(ch, p); CHECK(o.size() == 8 && o[3].p == 64 && o[4].p == 60, "arp updown");
      p[0] = 0; p[4] = 2; p[1] = 0.25f; o = arpeggiate(ch, p); CHECK(o[3].p == 72, "arp 2 octaves");
      p[0] = 3; o = arpeggiate(ch, p); auto o2 = arpeggiate(ch, p); CHECK(o.size() == o2.size() && o[2].p == o2[2].p, "arp random det"); }
    // Strum
    { float p[2] = { 0.1f, 0 }; auto o = strum(ch, p); CHECK(o.size() == 3, "strum n");
      CHECK(std::fabs(o[0].s) < 1e-6 && std::fabs(o[1].s - 0.1f) < 1e-5 && std::fabs(o[2].s - 0.2f) < 1e-5, "strum offsets");
      CHECK(std::fabs((o[2].s + o[2].l) - 2.f) < 1e-4, "strum keeps end");
      p[1] = 1; o = strum(ch, p); int hi = 0; for (auto& n : o) if (n.p == 67) hi = (int)std::lround(n.s * 10); CHECK(hi == 0, "strum down starts top"); }
    // Humanize границы и in-scale
    { std::vector<Note> in; for (int i = 0; i < 32; i++) in.push_back({ i * 0.25f, 0.2f, (float)(60 + (i % 7)), 90 });
      for (auto& n : in) n.p = (float)snapKey((int)n.p, MAJ);
      float p[5] = { 0.03f, 0.2f, 0.3f, 0.5f, 5 }; auto o = humanize(in, p, MAJ); CHECK(o.size() == in.size(), "human n");
      bool ok = true, sc = true; for (size_t i = 0; i < o.size(); i++) { if (std::fabs(o[i].s - in[i].s) > 0.0301f && in[i].s > 0.04f) ok = false; if (std::fabs(o[i].v - 90) > 10.01f) ok = false; if (!inKey((int)o[i].p, MAJ)) sc = false; }
      CHECK(ok, "human bounds"); CHECK(sc, "human in scale"); }
    // Connect
    { std::vector<Note> in = { {0, 0.1f, 60, 90}, {1, 0.1f, 62, 90}, {2.5f, 0.1f, 64, 90} }; float p[1] = { 0 }; auto o = connect(in, p);
      CHECK(std::fabs(o[0].l - 1.f) < 1e-5 && std::fabs(o[1].l - 1.5f) < 1e-5 && std::fabs(o[2].l - 0.1f) < 1e-5, "connect legato"); }
    // Ornament
    { std::vector<Note> in = { {1, 1, 60, 100} }; float p[1] = { 0 }; CHECK(ornament(in, p, MAJ).size() == 2, "flam 2");
      p[0] = 1; auto m = ornament(in, p, MAJ); CHECK(m.size() == 3 && m[1].p == 62, "mordent 3, upper in scale");
      p[0] = 2; auto t = ornament(in, p, MAJ); CHECK(t.size() == 4 && t[0].p == 62 && t[2].p == 59, "turn 4");
      float tot = 0; for (auto& n : t) tot += n.l; CHECK(std::fabs(tot - 1.f) < 1e-4, "turn keeps length"); }
    // Chop
    { std::vector<Note> in = { {0, 2, 60, 100}, {4, 1, 62, 90} }; float p[1] = { 4 }; auto o = chop(in, p); CHECK(o.size() == 8, "chop count");
      float tot = 0; for (auto& n : o) tot += n.l; CHECK(std::fabs(tot - 3.f) < 1e-4, "chop sums"); }
    // Groove / Swing
    { float vm; CHECK(std::fabs(grooveStart(0.5, 50, 0, 0, vm) - 0.5) < 1e-9 && vm == 1.f, "straight");
      CHECK(std::fabs(grooveStart(0.5, 66.7f, 0, 0, vm) - (0.5 + 0.167)) < 1e-3, "swing 8th delayed to triplet");
      CHECK(std::fabs(grooveStart(0.0, 70, 0, 0, vm) - 0.0) < 1e-9, "swing leaves downbeat");
      CHECK(std::fabs(grooveStart(0.25, 70, 0, 0, vm) - (0.25 + 0.10)) < 1e-6, "swing 16th half");
      CHECK(std::fabs(grooveStart(0.4, 75, 0, 0, vm) - 0.4) < 1e-9, "off-grid untouched");
      float o, g; grooveStep(1, 2, o, g); CHECK(o > 0.6f && g < 1.f, "swing8 preset");
      double a = grooveStart(0.5, 50, 1, 0.5f, vm); CHECK(std::fabs(a - (0.5 + 0.5 * 0.667 * 0.25)) < 1e-4 && vm < 1.f && vm > 0.9f, "groove amount scales");
      CHECK(grooveStart(0.0, 50, 4, 1.f, vm) >= 0.0, "never negative");
      grooveStep(5, 3, o, g); CHECK(o < 0, "push early");
      // Drunk детерминирован
      float o1, g1, o2, g2; grooveStep(7, 5, o1, g1); grooveStep(7, 5, o2, g2); CHECK(o1 == o2 && g1 == g2 && std::fabs(o1) <= 0.3f + 1e-6, "drunk det");
      std::set<std::string> nm; for (int i = 0; i < GROOVE_N; i++) nm.insert(grooveName(i)); CHECK((int)nm.size() == GROOVE_N, "unique names");
      std::vector<Note> in = { {0, 0.25f, 36, 100}, {0.5f, 0.25f, 36, 100} }; float bp[3] = { 66.7f, 1, 1 };
      auto b = bakeGroove(in, bp); CHECK(b[1].s > 0.5f + 0.1f && b[1].v < 100, "bake groove"); }
    // run() точка входа
    { float out[64 * 4]; float in[8] = { 0, 2, 60, 100, 0, 2, 64, 100 }; float p[5] = { 0, 0.5f, 1, 1, 1 };
      int n = run(OP_ARP, in, 2, p, MAJ, 4.f, out, 64); CHECK(n == 4, "run arp"); n = run(OP_ARP, in, 2, p, MAJ, 4.f, out, 2); CHECK(n == 2, "run cap"); CHECK(run(99, in, 2, p, MAJ, 4.f, out, 64) == 0, "run bad op"); }
    if (fails == 0) printf("test_midi_tools ALL OK\n");
    return fails ? 1 : 0;
}
