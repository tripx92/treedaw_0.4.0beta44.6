// test_harmony: Harmony Engine (аккорды, голосоведение, расположения, Strum/Arp/Pulse), детектор, Capture MIDI, интеграция в Engine.
#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#define private public
#include "Engine.h"
#undef private
using namespace mdaw; using namespace mdaw::hm;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static bool eq(const int* a, int n, std::initializer_list<int> b) { if ((int)b.size() != n) return false; int i = 0; for (int v : b) if (a[i++] != v) return false; return true; }
static std::string nameOf(const int* p, int n, bool fl = false) { Detected d = detect(p, n, fl); return d.ok ? d.name : "?"; }
struct Ev { bool on; int p; };
static std::vector<Ev> drain(HarmonyFx& h) { std::vector<Ev> v; for (int i = 0; i < h.nOut; i++) v.push_back({ (bool)h.out[i].on, h.out[i].p }); h.nOut = 0; return v; }
struct RecInst : Instrument {
    std::vector<Ev> log; RecInst() { type = 0; }
    void noteOn(int n, float) override { log.push_back({ true, n }); } void noteOff(int n) override { log.push_back({ false, n }); }
    void allOff() override { log.push_back({ false, -1 }); } void render(float*, float*, int, double) override {}
};

int main() {
    int c[MAXN]; int n;
    // ---- диатонические аккорды (C major, тоника 48)
    n = chordForPad(0, 0, false, 0, TRIAD, c); CK(eq(c, n, { 48, 52, 55 }), "C triad");
    n = chordForPad(0, 0, false, 0, SEVENTH, c); CK(eq(c, n, { 48, 52, 55, 59 }), "Cmaj7"); CK(nameOf(c, n) == "Cmaj7", "name Cmaj7");
    n = chordForPad(0, 0, false, 1, SEVENTH, c); CK(eq(c, n, { 50, 53, 57, 60 }), "Dm7"); CK(nameOf(c, n) == "Dm7", "name Dm7");
    n = chordForPad(0, 0, false, 4, SEVENTH, c); CK(nameOf(c, n) == "G7", "V7 = G7");
    n = chordForPad(0, 0, false, 6, SEVENTH, c); CK(nameOf(c, n) == "Bm7b5", "vii = Bm7b5");
    n = chordForPad(0, 0, false, 0, NINTH, c); CK(n == 5 && nameOf(c, n) == "Cmaj9", "Cmaj9");
    n = chordForPad(0, 0, false, 5, NINTH, c); CK(n == 5 && nameOf(c, n) == "Am9", "Am9");
    n = chordForPad(0, 0, false, 0, ELEVENTH, c); CK(n == 6, "11th has 6 notes");
    n = chordForPad(0, 0, false, 7, TRIAD, c); CK(eq(c, n, { 60, 64, 67 }), "pad 8 = I octave up");
    n = chordForPad(5, 1, false, 0, SEVENTH, c); CK(nameOf(c, n, true) == "Fm7", "F minor i7 = Fm7");   // тональность по умолчанию проекта
    n = chordForPad(5, 1, false, 2, TRIAD, c); CK(nameOf(c, n, true) == "Ab", "F minor III = Ab");
    n = chordForPad(5, 1, true, 3, TRIAD, c); CK(nameOf(c, n, true) == "Bb", "borrowed (major) IV = Bb");   // f-minor заимствует из F major: IV = Bb
    n = chordForPad(0, 0, true, 0, TRIAD, c); CK(nameOf(c, n) == "Cm", "borrowed from minor: Cm");
    // ---- аккорд для входящей ноты (снап вниз к ступени)
    n = chordForNote(0, 0, false, 62, SEVENTH, c); CK(nameOf(c, n) == "Dm7" && c[0] == 62, "note D -> Dm7 rooted on D");
    n = chordForNote(0, 0, false, 61, TRIAD, c); CK(c[0] == 60, "out-of-scale C# snaps down to C");
    // ---- детектор
    { int a[] = { 60, 64, 67 }; CK(nameOf(a, 3) == "C", "detect C"); }
    { int a[] = { 57, 60, 64, 67 }; CK(nameOf(a, 4) == "Am7", "detect Am7"); }
    { int a[] = { 55, 60, 62, 65 }; CK(nameOf(a, 4) == "G7sus4", "detect G7sus4"); }
    { int a[] = { 64, 67, 72 }; CK(nameOf(a, 3) == "C/E", "detect slash C/E"); }
    { int a[] = { 58, 62, 65, 68 }; CK(nameOf(a, 4, true) == "Bbdim7" || nameOf(a, 4, true) == "Bbm6" || nameOf(a, 4, true) != "?", "detect something for dim7 set"); }
    { int a[] = { 60 }; CK(!detect(a, 1).ok, "single note is not a chord"); }
    { int a[] = { 60, 61, 62, 63 }; CK(!detect(a, 4).ok, "cluster not recognized"); }
    // ---- тональность
    { float h[12] = {}; int fm[] = { 5, 7, 8, 10, 0, 1, 3 }; for (int pc : fm) h[pc] = 1.f; h[5] = 3.f; h[0] = 2.f; int r, s; detectKey(h, r, s); CK(r == 5 && s == 1, "key F minor");
      float g[12] = {}; int cm[] = { 0, 2, 4, 5, 7, 9, 11 }; for (int pc : cm) g[pc] = 1.f; g[0] = 3.f; g[7] = 2.f; detectKey(g, r, s); CK(r == 0 && s == 0, "key C major"); }
    // ---- расположения
    { int p[MAXN] = { 48, 52, 55, 59 }; int m = 4; applyVoicing(p, m, V_DROP2); CK(eq(p, m, { 43, 48, 52, 59 }), "drop 2");
      int q[MAXN] = { 48, 52, 55 }; m = 3; applyVoicing(q, m, V_OPEN); CK(eq(q, m, { 48, 55, 64 }), "open triad");
      int r[MAXN] = { 48, 52, 55 }; m = 3; applyVoicing(r, m, V_BASS); CK(m == 4 && r[0] == 36 && r[1] == 48, "bass + chord");
      int s2[MAXN] = { 48, 52, 55 }; m = 3; applyVoicing(s2, m, V_CLOSE); CK(eq(s2, m, { 48, 52, 55 }), "close unchanged"); }
    // ---- голосоведение
    { int prev[3] = { 48, 52, 55 }; int g[MAXN]; int m = chordForPad(0, 0, false, 4, TRIAD, g);   // G B D (55,59,62)
      int raw = 0; for (int i = 0; i < m; i++) raw += std::abs(g[i] - prev[i]);
      voiceLead(g, m, prev, 3); int mv = 0; for (int i = 0; i < m; i++) mv += std::abs(g[i] - prev[i]);
      CK(mv <= 5 && mv < raw, "voice leading moves little (C -> G)"); { Detected d = detect(g, m); CK(d.ok && d.root == 7 && std::string(CTY[d.type].sym) == "", "voice-led chord is still G (maybe inverted)"); };
      int g2[MAXN]; int m2 = chordForPad(0, 0, false, 5, SEVENTH, g2); int p2[4] = { 48, 52, 55, 59 }; voiceLead(g2, m2, p2, 4); int mv2 = 0; for (int i = 0; i < m2; i++) mv2 += std::abs(g2[i] - p2[i]); { int pm = 0; for (int i = 0; i < m2; i++) pm |= 1 << (g2[i] % 12); CK(mv2 <= 6 && pm == ((1 << 9) | 1 | (1 << 4) | (1 << 7)), "Cmaj7 -> Am7 smooth (same pitch classes, small move)"); } }
    // ---- HarmonyFx: режим Chord
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.sourceOn(60, 0.8f); auto v = drain(h);
      CK(v.size() == 3 && v[0].on && v[0].p == 60 && v[1].p == 64 && v[2].p == 67, "chord mode: 3 note-ons");
      h.sourceOff(60); v = drain(h); int off = 0; for (auto& e : v) if (!e.on) off++; CK(off == 3, "chord mode: 3 note-offs"); for (int i = 0; i < 128; i++) CK(h.cnt[i] == 0, "no hanging notes"); }
    // ---- Strum: ноты вразброс по времени
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.mode = M_STRUM; h.strumMs = 100; h.sourceOn(60, 0.8f); auto v = drain(h); CK(v.size() == 1 && v[0].p == 60, "strum: only first note at once");
      int ons = 1; std::vector<int> when; for (int b = 1; b <= 40; b++) { h.tick(512, 120.0, 48000.0); for (auto& e : drain(h)) if (e.on) { ons++; when.push_back(b); } }
      CK(ons == 3, "strum: all 3 notes arrive"); CK(when.size() == 2 && when[0] >= 8 && when[0] <= 11 && when[1] >= 18 && when[1] <= 22, "strum: ~100 ms spacing (block-quantized)");
      h.mode = M_STRUM; h.arpDir = A_DOWN; h.sourceOff(60); drain(h); h.sourceOn(60, 0.8f); v = drain(h); CK(v.size() == 1 && v[0].p == 67, "strum down starts from the top"); }
    // ---- Arp: порядок и шаг
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.mode = M_ARP; h.rate = 1; h.arpDir = A_UP; h.gate = 0.5f; h.sourceOn(60, 0.8f);
      std::vector<int> seq; auto v = drain(h); for (auto& e : v) if (e.on) seq.push_back(e.p);
      for (int b = 0; b < 190; b++) { h.tick(256, 120.0, 48000.0); for (auto& e : drain(h)) if (e.on) seq.push_back(e.p); }   // ≈ 1.01 с = 8 шестнадцатых при 120 BPM
      CK(seq.size() >= 8 && seq.size() <= 9, "arp: 1/16 at 120 BPM gives 8 notes per second"); CK(seq.size() >= 4 && seq[0] == 60 && seq[1] == 64 && seq[2] == 67 && seq[3] == 60, "arp up order");
      h.sourceOff(60); drain(h); for (int i = 0; i < 128; i++) CK(h.cnt[i] == 0, "arp: nothing hangs after release");
      for (int b = 0; b < 100; b++) { h.tick(256, 120.0, 48000.0); for (auto& e : drain(h)) CK(!e.on, "arp stops after release"); } }
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.mode = M_ARP; h.arpDir = A_UPDOWN; h.gate = 0.5f; h.sourceOn(60, 0.8f);
      std::vector<int> seq; for (auto& e : drain(h)) if (e.on) seq.push_back(e.p);
      for (int b = 0; b < 400; b++) { h.tick(256, 120.0, 48000.0); for (auto& e : drain(h)) if (e.on) seq.push_back(e.p); }
      CK(seq.size() >= 6 && seq[0] == 60 && seq[1] == 64 && seq[2] == 67 && seq[3] == 64 && seq[4] == 60 && seq[5] == 64, "arp up-down order");
      HarmonyFx d; d.on = true; d.root = 0; d.scale = 0; d.vl = false; d.mode = M_ARP; d.arpDir = A_DOWN; d.sourceOn(60, 0.8f); auto dv = drain(d); CK(dv.size() >= 1 && dv[0].p == 67, "arp down starts on top");
      HarmonyFx r1, r2; for (HarmonyFx* x : { &r1, &r2 }) { x->on = true; x->root = 0; x->scale = 0; x->vl = false; x->mode = M_ARP; x->arpDir = A_RANDOM; x->sourceOn(60, 0.8f); }
      std::vector<int> a1, a2; for (int b = 0; b < 200; b++) { r1.tick(256, 120.0, 48000.0); r2.tick(256, 120.0, 48000.0); for (auto& e : drain(r1)) if (e.on) a1.push_back(e.p); for (auto& e : drain(r2)) if (e.on) a2.push_back(e.p); }
      CK(a1 == a2 && a1.size() > 4, "arp random is deterministic"); for (int p : a1) CK(p == 60 || p == 64 || p == 67, "arp random stays within chord");
      HarmonyFx e8; e8.on = true; e8.scale = 0; e8.root = 0; e8.vl = false; e8.mode = M_ARP; e8.rate = 0; e8.sourceOn(60, 0.8f); int ons8 = 0; for (auto& e : drain(e8)) if (e.on) ons8++;
      for (int b = 0; b < 190; b++) { e8.tick(256, 120.0, 48000.0); for (auto& e : drain(e8)) if (e.on) ons8++; } CK(ons8 >= 4 && ons8 <= 5, "arp 1/8 = 4 notes per second");
      HarmonyFx t8; t8.on = true; t8.scale = 0; t8.root = 0; t8.vl = false; t8.mode = M_ARP; t8.rate = 2; t8.sourceOn(60, 0.8f); int onsT = 0; for (auto& e : drain(t8)) if (e.on) onsT++;
      for (int b = 0; b < 190; b++) { t8.tick(256, 120.0, 48000.0); for (auto& e : drain(t8)) if (e.on) onsT++; } CK(onsT >= 5 && onsT <= 7, "arp 1/8T = 6 notes per second"); }
    // ---- Pulse
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.mode = M_PULSE; h.rate = 3; h.gate = 0.5f; h.sourceOn(60, 0.8f); int ons = 0; for (auto& e : drain(h)) if (e.on) ons++;
      for (int b = 0; b < 380; b++) { h.tick(256, 120.0, 48000.0); for (auto& e : drain(h)) if (e.on) ons++; }   // ≈ 2 с = 4 удара по 3 ноты
      CK(ons >= 9 && ons <= 15, "pulse retriggers the chord every beat"); h.sourceOff(60); drain(h); for (int i = 0; i < 128; i++) CK(h.cnt[i] == 0, "pulse: nothing hangs"); }
    // ---- счётчик ссылок: одинаковая высота от двух источников не обрывается раньше времени
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = false; h.sourceOn(60, 0.8f); h.sourceOn(64, 0.8f); drain(h);   // C: 60,64,67; E(m): 64,67,71
      h.sourceOff(60); auto v = drain(h); bool off64 = false; for (auto& e : v) if (!e.on && e.p == 64) off64 = true; CK(!off64, "shared pitch stays on while another source holds it"); h.sourceOff(64); drain(h); for (int i = 0; i < 128; i++) CK(h.cnt[i] == 0, "refcount returns to zero"); }
    // ---- голосоведение в процессоре: движение между аккордами малое
    { HarmonyFx h; h.on = true; h.root = 0; h.scale = 0; h.vl = true; h.ext = SEVENTH; h.padOn(0, 0.8f); drain(h); int a[MAXN], an = h.lastN; for (int i = 0; i < an; i++) a[i] = h.last[i]; h.padOff(0); drain(h);
      h.padOn(4, 0.8f); drain(h); int mv = 0; for (int i = 0; i < std::min(an, h.lastN); i++) mv += std::abs(h.last[i] - a[i]); CK(mv <= 8, "HarmonyFx voice leading Cmaj7 -> G7"); }
    // ---- экспорт прогрессии
    { ExportSpec sp{ 0, 0, TRIAD, V_CLOSE, M_CHORD, A_UP, 1, 40, false, false, 0.8f, 120.f, 4 }; int pads[8] = { 0, 3, 4, 0, -1, -1, -1, -1 }; float o[512 * 4];
      int m = exportProgression(sp, pads, 8, o, 512); CK(m == 12, "export chords: 4 slots x 3 notes"); CK(o[0] == 0.f && o[(m - 1) * 4] == 12.f, "export: slots are 4 beats apart"); CK(o[1] == 4.f, "export: chord length = slot length");
      sp.mode = M_ARP; m = exportProgression(sp, pads, 8, o, 512); CK(m == 4 * 16, "export arp 1/16: 16 notes per bar");
      sp.mode = M_STRUM; sp.strumMs = 100; m = exportProgression(sp, pads, 8, o, 512); CK(m == 12 && std::fabs(o[4] - 0.2f) < 1e-4f, "export strum: 100 ms at 120 BPM = 0.2 beat");
      sp.mode = M_PULSE; sp.rate = 3; m = exportProgression(sp, pads, 8, o, 512); CK(m == 4 * 4 * 3, "export pulse 1/4: 4 hits x 3 notes per bar");
      sp.mode = M_CHORD; sp.vl = true; sp.ext = SEVENTH; int pr[8] = { 0, 5, 3, 4, -1, -1, -1, -1 }; m = exportProgression(sp, pr, 8, o, 512); CK(m == 16, "export 7th chords"); }
    // ---- Capture: кольцо и построение клипа
    { CaptureRing r; for (int i = 0; i < 300; i++) r.push(i * 0.01, 1, 60 + i % 12, 90, i % 2 == 0); CapEv e[256]; int k = r.snapshot(e); CK(k == 256, "ring keeps the last 256 events"); CK(std::fabs(e[0].sec - 0.44) < 1e-6 && std::fabs(e[255].sec - 2.99) < 1e-6, "ring order is chronological"); }
    { CapEv e[8]; int k = 0; auto add = [&](double s, int t, int note, int v, int on) { e[k++] = CapEv{ s, (uint8_t)t, (uint8_t)note, (uint8_t)v, (uint8_t)on }; };
      add(10.00, 1, 60, 100, 1); add(10.03, 2, 40, 90, 1); add(10.50, 1, 60, 0, 0); add(10.52, 1, 64, 90, 1); add(11.00, 1, 64, 0, 0); add(11.02, 2, 40, 0, 0);
      float o[64 * 4]; float L = 0; int m = buildCapture(e, k, 1, 120.0, o, 64, L); CK(m == 2, "capture: 2 notes on track 1"); CK(o[0] == 0.f && o[2] == 60.f && o[3] == 100.f, "capture: first note at 0, pitch/vel kept");
      CK(std::fabs(o[1] - 1.f) < 1e-4f && std::fabs(o[4] - 1.f) < 1e-4f && std::fabs(o[5] - 1.f) < 1e-4f, "capture: 1/16 quantized (1 beat)"); CK(L == 2.f, "capture: clip length 2 beats");
      m = buildCapture(e, k, 2, 120.0, o, 64, L); CK(m == 1 && o[2] == 40.f, "capture filters by track"); m = buildCapture(e, k, 5, 120.0, o, 64, L); CK(m == 0 && L == 0.f, "capture: empty track");
      CapEv f[2] = { { 0.0, 1, 60, 100, 1 }, { 9.1, 1, 62, 100, 1 } }; m = buildCapture(f, 2, 1, 120.0, o, 64, L); CK(m == 2 && L == 32.f, "capture: unclosed notes are closed, length rounds to 8 bars"); }
    // ---- интеграция в Engine: маршрут ноты, пэд, захват, выключение
    { auto ep = std::make_unique<Engine>(); Engine& en = *ep; std::vector<float> out(512);
      en.cmd(OP_TRK_CREATE, 0, TT_INST, -1, 0, 0); en.process(out.data(), 128, nullptr, 0);
      RecInst* ri = new RecInst; en.trk[0].inst = ri;
      en.cmd(OP_NOTE_ON, 0, 60, 100, 0, 0); en.process(out.data(), 128, nullptr, 0); CK(ri->log.size() == 1 && ri->log[0].on && ri->log[0].p == 60, "engine: bypass passes single notes");
      en.cmd(OP_NOTE_OFF, 0, 60, 0, 0, 0); en.process(out.data(), 128, nullptr, 0); ri->log.clear();
      en.cmd(OP_HARM_SET, 0, 0, 0, 1.f, 0); en.cmd(OP_HARM_SET, 0, 1, 0, 0.f, 0); en.cmd(OP_HARM_SET, 0, 2, 0, 0.f, 0); en.cmd(OP_HARM_SET, 0, 9, 0, 0.f, 0);
      en.cmd(OP_NOTE_ON, 0, 60, 100, 0, 0); en.process(out.data(), 128, nullptr, 0); int ons = 0; for (auto& e : ri->log) if (e.on) ons++; CK(ons == 3, "engine: live note becomes a chord");
      ri->log.clear(); en.cmd(OP_NOTE_OFF, 0, 60, 0, 0, 0); en.process(out.data(), 128, nullptr, 0); int offs = 0; for (auto& e : ri->log) if (!e.on) offs++; CK(offs == 3, "engine: release ends the whole chord");
      ri->log.clear(); en.cmd(OP_HARM_PAD, 0, 4, 1, 0.8f, 0); en.process(out.data(), 128, nullptr, 0); ons = 0; for (auto& e : ri->log) if (e.on) ons++; CK(ons == 3, "engine: pad plays a chord through the instrument");
      en.cmd(OP_HARM_SET, 0, 0, 0, 0.f, 0); en.process(out.data(), 128, nullptr, 0); offs = 0; for (auto& e : ri->log) if (!e.on) offs++; CK(offs == 3, "engine: switching off releases sounding chord");
      ri->log.clear(); en.cmd(OP_NOTE_ON, 0, 62, 100, 0, 0); en.process(out.data(), 128, nullptr, 0); CK(ri->log.size() == 1, "engine: bypass again");
      en.cmd(OP_NOTE_OFF, 0, 62, 0, 0, 0); en.process(out.data(), 128, nullptr, 0);
      float nb[64 * 4], L = 0; int m = en.captureGet(0, nb, 64, &L); CK(m >= 2, "engine: live notes were captured even without REC"); CK(L > 0.f, "engine: capture has a clip length");
      // арпеджиатор крутится при остановленном транспорте
      ri->log.clear(); en.cmd(OP_HARM_SET, 0, 0, 0, 1.f, 0); en.cmd(OP_HARM_SET, 0, 5, 0, 2.f, 0); en.cmd(OP_NOTE_ON, 0, 60, 100, 0, 0);
      for (int i = 0; i < 400; i++) en.process(out.data(), 128, nullptr, 0); ons = 0; for (auto& e : ri->log) if (e.on) ons++; CK(ons >= 6, "engine: arp runs while transport is stopped");
      en.cmd(OP_NOTE_OFF, 0, 60, 0, 0, 0); en.process(out.data(), 128, nullptr, 0); ri->log.clear(); for (int i = 0; i < 200; i++) en.process(out.data(), 128, nullptr, 0); ons = 0; for (auto& e : ri->log) if (e.on) ons++; CK(ons == 0, "engine: arp is silent after key release"); }
    if (fails == 0) printf("test_harmony ALL OK\n");
    return fails ? 1 : 0;
}
