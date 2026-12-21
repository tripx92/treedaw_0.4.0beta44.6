// Осциллограф с выбранной дорожки (остальные молчат) и размеры FFT 1024..8192.
#include "Engine.h"
#include "Meters.h"
#include <cstdio>
#include <memory>
#include <cmath>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static float rmsOf(const std::vector<float>& v) { double s = 0; for (float x : v) s += x * x; return (float)std::sqrt(s / v.size()); }
int main() {
    {   auto ep = std::make_unique<Engine>(); Engine& e = *ep; const int B = 512;
        for (int t = 0; t < 2; t++) { e.cmd(OP_TRK_CREATE, t, TT_AUDIO, -1, 0, 0); e.cmd(OP_TRK_SET, t, 8, 0, 0.f, 0); }
        e.cmd(OP_TRK_SET, 1, 0, 0, 0.f, 0);   // дорожка 1: фейдер на нуле
        e.analyzerOn.store(true);
        std::vector<float> in(B * 2), out(B * 2); double ph = 0; std::vector<float> l(4096), r(4096);
        auto run = [&](int src) { e.scopeSource.store(src); for (int f = 0; f < 40; f++) {
            for (int i = 0; i < B; i++) { float v = 0.4f * (float)std::sin(ph); ph += 2 * 3.14159265358979 * 440.0 / 48000.0; in[2 * i] = in[2 * i + 1] = v; }
            e.process(out.data(), B, in.data(), 2); } e.scopeCopy(l.data(), r.data(), 4096); return rmsOf(l); };
        float m = run(-1), t0 = run(0), t1 = run(1);
        printf("scope rms master %.4f t0 %.4f t1 %.7f\n", m, t0, t1);
        CK(m > 0.02f, "master scope has signal"); CK(t0 > 0.02f, "track 0 scope has signal"); CK(t1 < 1e-5f, "track 1 scope silent");
    }
    {   using namespace meters; const float f0 = 1000.f; int sizes[4] = {1024, 2048, 4096, 8192};
        for (int k = 0; k < 4; k++) {
            Spectrum sp; sp.setSize(sizes[k]); sp.attack = 1.f; CK(sp.fftN == sizes[k], "size set");
            std::vector<float> a(8192); for (int i = 0; i < 8192; i++) a[i] = (float)std::sin(2 * PI * f0 * i / 48000.0);
            for (int j = 0; j < 3; j++) sp.process(a.data(), a.data());
            float tol = 48000.f / sizes[k]; printf("N=%d peak %.1f Hz %.1f dB (tol %.1f)\n", sizes[k], sp.loudHz, sp.loudDb, tol);
            CK(std::fabs(sp.loudHz - f0) < tol * 0.5f, "FFT peak frequency"); CK(sp.loudDb > -3.f && sp.loudDb < 1.f, "FFT peak level");
        }
        Spectrum a; a.setSize(8000); CK(a.fftN == 8192, "clamp size up"); a.setSize(10); CK(a.fftN == 1024, "clamp size down");
    }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
