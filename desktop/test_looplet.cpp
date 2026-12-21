// Looplet: машина состояний, запись в тактах, Overdub + Feedback, Undo/Redo, Reverse, скорость, квантование, Monitor, отсутствие выделений памяти.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <new>
#include <vector>
#include "Effects.h"
#include "Looplet.h"
using namespace mdaw;
static int fails = 0; static long long gAllocs = 0; static bool gCount = false;
void* operator new(size_t n) { if (gCount) gAllocs++; void* p = std::malloc(n ? n : 1); if (!p) throw std::bad_alloc(); return p; }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, size_t) noexcept { std::free(p); }
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct Rig {
    std::unique_ptr<FxLooplet> f; double beat = 0.0, bpm = 120.0; bool run = true; double t = 0; std::vector<float> outL;
    Rig() : f(new FxLooplet()) { f->setExt(4, 0.f); f->setExt(3, 1.f); f->p[0] = 1.f; f->p[2] = 1.f; f->setExt(2, 2.f); }   // без квантования, 1 такт, Mix = только петля, Monitor Never
    // прогнать sec секунд; вход: sin(freq) * amp; возвращает выход
    void go(double sec, double freq, float amp, std::vector<float>* rec = nullptr) {
        const int N = (int)(sec * SR); std::vector<float> l(128), r(128);
        for (int i = 0; i < N; i += 128) {
            const int n = std::min(128, N - i);
            for (int k = 0; k < n; k++) { const float s = amp * (float)std::sin(2 * M_PI * freq * (t + (i + k) / (double)SR)); l[k] = r[k] = s; }
            FxCtx c{bpm, beat}; f->process(l.data(), r.data(), n, c); if (run) beat += n * bpm / 60.0 / SR;
            if (rec) rec->insert(rec->end(), l.begin(), l.begin() + n);
        }
        t += sec;
    }
};
static double rms(const std::vector<float>& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b && i < v.size(); i++) s += v[i] * v[i]; return std::sqrt(s / std::max<size_t>(1, b - a)); }
int main() {
    { Rig g; CK(g.f->getExt(8) == 0.f, "starts empty"); g.f->setExt(150, 1.f); CK(g.f->getExt(8) == 1.f, "main button -> Record");
      std::vector<float> o; g.go(2.2, 440.0, 0.5f, &o);   // 1 такт при 120 BPM = 2 с, дальше уже Play
      CK(g.f->getExt(8) == 2.f, "auto-stops after 1 bar and plays"); CK(std::fabs(g.f->getExt(10) - 2.0f) < 0.002f, "loop is 2 s");
      CK(rms(o, (size_t)(2.05 * SR), (size_t)(2.19 * SR)) > 0.3, "loop plays back the recording"); CK(g.f->getExt(15) == 1.f, "length in bars reported"); }
    { Rig g; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); g.f->setExt(150, 1.f); CK(g.f->getExt(8) == 3.f, "Play -> Overdub (press)");
      std::vector<float> o; g.go(2.0, 880.0, 0.4f, &o); g.f->setExt(150, 1.f); CK(g.f->getExt(8) == 2.f, "Overdub -> Play");
      std::vector<float> a; g.go(2.0, 1.0, 0.f, &a); double ra = rms(a, 1000, a.size() - 1000);
      g.f->setExt(150, 4.f); std::vector<float> b; g.go(2.5, 1.0, 0.f, &b); double rb = rms(b, (size_t)(2.2 * SR), b.size());
      CK(ra > rb * 1.25, "undo removes the overdub layer"); CK(g.f->getExt(12) == 1.f, "redo becomes available");
      g.f->setExt(150, 5.f); std::vector<float> c; g.go(2.5, 1.0, 0.f, &c); double rc = rms(c, (size_t)(2.2 * SR), c.size()); CK(std::fabs(rc - ra) < 0.05 * ra, "redo restores the layer"); }
    { Rig g; g.f->p[0] = 0.5f; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); g.f->setExt(150, 1.f); g.go(2.0, 1.0, 0.f); g.f->setExt(150, 1.f);   // overdub тишины с Feedback 50% - база затухает
      std::vector<float> o; g.go(2.0, 1.0, 0.f, &o); std::vector<float> base; { Rig h; h.f->setExt(150, 1.f); h.go(2.0, 440.0, 0.5f); h.go(2.0, 1.0, 0.f, &base); }
      CK(rms(o, 1000, o.size() - 1000) < rms(base, 1000, base.size() - 1000) * 0.62 && rms(o, 1000, o.size() - 1000) > 0.1, "feedback 50% halves the old layer after one overdub pass"); }
    { Rig g; g.f->setExt(150, 1.f); std::vector<float> in; for (int i = 0; i < 2 * SR; i++) in.push_back(0);   // ramp: растущая амплитуда, чтобы отличить направление
      std::vector<float> l(128), r(128); for (int i = 0; i < 2 * SR; i += 128) { for (int k = 0; k < 128; k++) l[k] = r[k] = (float)(i + k) / (2 * SR); FxCtx c{120.0, g.beat}; g.f->process(l.data(), r.data(), 128, c); g.beat += 128 * 2.0 / SR; }
      CK(g.f->getExt(8) == 2.f, "ramp recorded"); std::vector<float> fw; for (int i = 0; i < 4800; i += 128) { std::vector<float> a(128, 0.f), b(128, 0.f); FxCtx c{120.0, g.beat}; g.f->process(a.data(), b.data(), 128, c); fw.insert(fw.end(), a.begin(), a.end()); }
      g.f->setExt(0, 1.f); std::vector<float> rv; for (int i = 0; i < 9600; i += 128) { std::vector<float> a(128, 0.f), b(128, 0.f); FxCtx c{120.0, g.beat}; g.f->process(a.data(), b.data(), 128, c); rv.insert(rv.end(), a.begin(), a.end()); }
      auto slope = [](const std::vector<float>& v, size_t i0, size_t i1) { return v[i1] - v[i0]; };
      CK(slope(fw, 500, 4000) > 0.0005f, "forward playback of a rising ramp rises"); CK(slope(rv, 500, 4000) < -0.0005f, "reverse playback of the same ramp falls");
    }
    { Rig g; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); g.f->setExt(1, 2.f); double p0 = g.f->getExt(9); g.go(0.5, 1.0, 0.f); double p1 = g.f->getExt(9);
      double adv = std::fmod(p1 - p0 + 2.0, 1.0); CK(std::fabs(adv - 0.5) < 0.02, "2x speed advances twice as fast (0.5 s = half... of the 1 s... loop)"); g.f->setExt(1, 0.f); p0 = g.f->getExt(9); g.go(1.0, 1.0, 0.f); p1 = g.f->getExt(9); adv = std::fmod(p1 - p0 + 2.0, 1.0); CK(std::fabs(adv - 0.25) < 0.02, "0.5x speed advances half as fast"); }
    { Rig g; g.f->setExt(4, 1.f); g.beat = 1.3; g.go(0.01, 1.0, 0.f); g.f->setExt(150, 1.f); CK(g.f->getExt(8) == 0.f && g.f->getExt(14) == 1.f, "quantized: waits for the bar");
      const double need = (4.0 - g.beat) * 60.0 / 120.0; g.go(need - 0.02, 1.0, 0.f); CK(g.f->getExt(8) == 0.f, "still waiting just before the bar"); g.go(0.05, 1.0, 0.f); CK(g.f->getExt(8) == 1.f && g.f->getExt(14) == -1.f, "recording starts at the bar line"); }
    { Rig g; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); g.f->setExt(150, 2.f); CK(g.f->getExt(8) == 4.f, "Stop"); std::vector<float> o; g.go(0.2, 1.0, 0.f, &o); CK(rms(o, 0, o.size()) < 1e-6, "silent when stopped");
      g.f->setExt(150, 6.f); CK(g.f->getExt(8) == 2.f, "Play restarts"); g.f->setExt(150, 3.f); CK(g.f->getExt(8) == 0.f && g.f->getExt(10) == 0.f, "Clear"); }
    { Rig g; g.f->setExt(2, 0.f); g.f->p[2] = 0.5f; std::vector<float> o; g.go(0.2, 440.0, 0.5f, &o); CK(rms(o, 0, o.size()) > 0.3, "Monitor Always passes the input"); g.f->setExt(2, 1.f); o.clear(); g.go(0.2, 440.0, 0.5f, &o); CK(rms(o, 0, o.size()) < 1e-6, "Monitor While Playing is silent when empty"); }
    { Rig g; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); std::vector<float> sn; int fr = 0; CK(g.f->snapshot(sn, fr) && fr == 2 * SR, "snapshot of the loop"); for (int i = 0; i < 200; i++) g.go(0.0, 1.0, 0.f); g.go(0.5, 1.0, 0.f); bool any = false; for (float v : g.f->ovw) if (v > 0.2f) any = true; CK(any, "overview peaks are published"); }
    { Rig g; g.f->setExt(150, 1.f); g.go(2.0, 440.0, 0.5f); g.f->setExt(150, 1.f); std::vector<float> l(128), r(128); gCount = true; gAllocs = 0;
      for (int i = 0; i < 3000; i++) { for (int k = 0; k < 128; k++) l[k] = r[k] = 0.3f; FxCtx c{120.0, g.beat}; g.f->process(l.data(), r.data(), 128, c); g.beat += 128 * 2.0 / SR; if (i == 1000) g.f->setExt(150, 4.f); if (i == 2000) g.f->setExt(150, 5.f); }
      gCount = false; CK(gAllocs == 0, "no allocations in process()"); bool fin = true; for (float v : l) if (!std::isfinite(v)) fin = false; CK(fin, "finite output"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
