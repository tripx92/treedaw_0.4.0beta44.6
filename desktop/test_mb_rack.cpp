// Multiband / Mid-Side Rack: прозрачность по умолчанию, Mute/Solo полос, Mid/Side, конечность выхода.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
#include "Effects.h"
#include "MbRack.h"
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static double run(FxMbRack& f, double freq, bool mono = true, double* rmsR = nullptr) {
    f.reset(); std::vector<float> l(256), r(256); double s = 0, sr2 = 0; long cnt = 0; double t = 0;
    for (int b = 0; b < 200; b++) {
        for (int i = 0; i < 256; i++, t += 1.0) { const float v = 0.5f * (float)std::sin(2 * M_PI * freq * t / SR); l[i] = v; r[i] = mono ? v : -v; }
        FxCtx c{120.0, 0.0}; f.process(l.data(), r.data(), 256, c);
        if (b >= 100) for (int i = 0; i < 256; i++) { s += l[i] * l[i]; sr2 += r[i] * r[i]; cnt++; if (!std::isfinite(l[i]) || !std::isfinite(r[i])) fails++; }
    }
    if (rmsR) *rmsR = std::sqrt(sr2 / cnt);
    return std::sqrt(s / cnt);
}
int main() {
    const double ref = 0.5 / std::sqrt(2.0);
    for (double fr : {60.0, 1000.0, 8000.0}) { std::unique_ptr<FxMbRack> f(new FxMbRack()); const double o = run(*f, fr); CK(std::fabs(o - ref) < 0.08 * ref, "default is near-transparent"); }
    { std::unique_ptr<FxMbRack> f(new FxMbRack()); f->setExt(10, 0.f); CK(run(*f, 60.0) < 0.1 * ref, "mute low removes 60 Hz"); CK(run(*f, 8000.0) > 0.8 * ref, "mute low keeps highs"); }
    { std::unique_ptr<FxMbRack> f(new FxMbRack()); f->setExt(19, 1.f); CK(run(*f, 1000.0) > 0.8 * ref, "solo mid keeps mids"); CK(run(*f, 60.0) < 0.15 * ref, "solo mid drops lows"); }
    { std::unique_ptr<FxMbRack> f(new FxMbRack()); f->setExt(0, 1.f); double rr; double l = run(*f, 1000.0, false, &rr); CK(l > 0.05 && rr > 0.05, "mid/side runs"); }
    { std::unique_ptr<FxMbRack> f(new FxMbRack()); f->setExt(12, 1.f); f->setExt(13, 1.f); f->setExt(3, 18.f); const double o = run(*f, 100.0); CK(std::isfinite(o), "extreme settings finite"); }
    printf(fails ? "FAILED %d\n" : "ok\n", fails); return fails ? 1 : 0;
}
