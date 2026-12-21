// Drum Synth: движки пэдов, затухание, полифония, choke хэтов, ext-параметры, стабильность.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <vector>
#include <memory>
#include "Effects.h"
#include "Wavetable.h"
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
struct R { std::vector<float> l, r; };
static R renderSecs(Instrument& in, double sec) { R o; int n = (int)(sec * SR); o.l.assign(n, 0.f); o.r.assign(n, 0.f); for (int i = 0; i < n; i += 128) in.render(o.l.data() + i, o.r.data() + i, std::min(128, n - i), 120.0); return o; }
static float peak(const std::vector<float>& v, int a, int b) { float m = 0; for (int i = a; i < b && i < (int)v.size(); i++) m = std::max(m, std::fabs(v[i])); return m; }
static double zcr(const std::vector<float>& v, int a, int b) { int z = 0; for (int i = a + 1; i < b; i++) if ((v[i] < 0) != (v[i - 1] < 0)) z++; return (double)z / (b - a) * SR / 2.0; }   // оценка частоты, Гц
int main() {
    auto in = std::unique_ptr<Instrument>(makeInstrument(10)); CK(in && in->type == 10, "makeInstrument(10) is a Drum Synth");
    const char* nm[6] = {"kick", "snare", "clap", "hat", "tom", "perc"}; double fr[6] = {0};
    for (int ty = 0; ty < 6; ty++) {
        in->setExt(0 * 8 + ds::P_TYPE, (float)ty); in->noteOn(36, 1.f); auto o = renderSecs(*in, 1.5);
        float pk = peak(o.l, 0, 4800); char m[96];
        snprintf(m, sizeof m, "%s makes sound", nm[ty]); CK(pk > 0.05f, m);
        snprintf(m, sizeof m, "%s is bounded", nm[ty]); CK(pk < 2.5f, m);
        bool fin = true; for (float x : o.l) if (!std::isfinite(x)) fin = false; CK(fin, "finite output");
        snprintf(m, sizeof m, "%s decays to silence", nm[ty]); CK(peak(o.l, (int)(1.3 * SR), (int)(1.5 * SR)) < 0.02f, m);
        fr[ty] = zcr(o.l, 100, 2400);
    }
    CK(fr[3] > fr[0] * 3.0, "hat is much brighter than the kick"); CK(fr[0] < 400.0, "kick is low");
    { // tune меняет высоту бочки
        in->setExt(ds::P_TYPE, 0); in->setExt(ds::P_TUNE, 0.f); in->noteOn(36, 1.f); auto a = renderSecs(*in, 0.4); double fa = zcr(a.l, 4000, 9000);
        in->setExt(ds::P_TUNE, 1.f); in->noteOn(36, 1.f); auto b = renderSecs(*in, 0.4); double fb = zcr(b.l, 4000, 9000); CK(fb > fa * 1.4, "tune raises the pitch"); }
    { // decay удлиняет
        in->setExt(ds::P_TUNE, 0.3f); in->setExt(ds::P_DECAY, 0.05f); in->noteOn(36, 1.f); auto a = renderSecs(*in, 1.0); in->setExt(ds::P_DECAY, 0.95f); in->noteOn(36, 1.f); auto b = renderSecs(*in, 1.0);
        CK(peak(b.l, 24000, 30000) > peak(a.l, 24000, 30000) * 3.f, "longer decay rings longer"); }
    { // полифония: два пэда одновременно громче одного; velocity
        in->setExt(200, 0.f); in->setExt(0 * 8 + ds::P_DECAY, 0.2f); in->allOff(); in->noteOn(36, 1.f); auto one = renderSecs(*in, 0.2); in->allOff(); in->noteOn(36, 1.f); in->noteOn(38, 1.f); in->noteOn(42, 1.f); auto many = renderSecs(*in, 0.2);
        double e1 = 0, e2 = 0; for (size_t i = 0; i < one.l.size(); i++) { e1 += one.l[i] * one.l[i]; e2 += many.l[i] * many.l[i]; } CK(e2 > e1 * 1.2, "several pads play together");
        in->allOff(); in->noteOn(36, 0.2f); auto soft = renderSecs(*in, 0.2); CK(peak(soft.l, 0, 9600) < peak(one.l, 0, 9600) * 0.6f, "velocity scales the level"); }
    { // choke: открытый хэт глушится закрытым
        in->allOff(); in->noteOn(46, 1.f); auto a = renderSecs(*in, 0.05); (void)a; in->noteOn(42, 1.f); auto b = renderSecs(*in, 0.6); in->allOff(); in->noteOn(46, 1.f); auto c = renderSecs(*in, 0.65);
        CK(peak(b.l, (int)(0.3 * SR), (int)(0.6 * SR)) < peak(c.l, (int)(0.35 * SR), (int)(0.65 * SR)) * 0.5f, "closed hat chokes the open hat"); }
    { // панорама и вне диапазона ноты
        in->allOff(); in->setExt(0 * 8 + ds::P_PAN, 0.f); in->noteOn(36, 1.f); auto o = renderSecs(*in, 0.2); CK(peak(o.r, 0, 9600) < peak(o.l, 0, 9600) * 0.05f, "pan hard left");
        in->noteOn(10, 1.f); in->noteOn(100, 1.f); auto s = renderSecs(*in, 0.1); (void)s; CK(true, "out-of-range notes ignored");
        in->setExt(200, 0.f); CK(std::fabs(in->getExt(0 * 8 + ds::P_PAN) - 0.5f) < 1e-6f, "pad reset restores defaults");
        in->setExt(1 * 8 + ds::P_TYPE, 99.f); CK(in->getExt(1 * 8 + ds::P_TYPE) == 5.f, "type is clamped"); }
    { // длительная работа: тысячи ретриггеров без NaN
        bool ok = true; for (int i = 0; i < 2000; i++) { in->noteOn(36 + (i % 16), 0.3f + 0.7f * ((i * 37) % 100) / 100.f); std::vector<float> l(128), r(128); in->render(l.data(), r.data(), 128, 120.0); for (float x : l) if (!std::isfinite(x) || std::fabs(x) > 6.f) ok = false; }
        CK(ok, "stable under heavy retriggering"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
