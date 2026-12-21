#pragma once
#include <cmath>
#include <algorithm>
#include "Effects.h"

namespace mdaw {

struct FxEq8 : Effect {
    struct Bq {
        double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0, z1 = 0, z2 = 0;
        inline float tick(float x) { double y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return (float)y; }
        void reset() { z1 = z2 = 0; }
    };
    struct Band { bool on = true; int ftype = 3; float freq = 1000.f, gain = 0.f, q = 0.71f; Bq c1[2], c2[2]; bool dirty = true; };
    int mode = 0; bool adaptQ = false; float scale = 1.f, outGainDb = 0.f, editSide = 0.f;
    Band bands[2][8]; double lastSr = 48000.0;

    FxEq8() { type = 23; applyDefaults(); reset(); }
    void applyDefaults() {
        mode = 0; adaptQ = false; scale = 1.f; outGainDb = 0.f; editSide = 0.f;
        const float df[8] = {40.f, 100.f, 250.f, 600.f, 1500.f, 3500.f, 8000.f, 14000.f};
        const int dt[8] = {1, 2, 3, 3, 3, 3, 5, 6};
        for (int s = 0; s < 2; s++) for (int b = 0; b < 8; b++) {
            bands[s][b].on = (b >= 1 && b <= 6); bands[s][b].ftype = dt[b];
            bands[s][b].freq = df[b]; bands[s][b].gain = 0.f; bands[s][b].q = 0.71f; bands[s][b].dirty = true;
        }
    }
    void reset() override {
        for (int s = 0; s < 2; s++) for (int b = 0; b < 8; b++) for (int c = 0; c < 2; c++) { bands[s][b].c1[c].reset(); bands[s][b].c2[c].reset(); bands[s][b].dirty = true; }
    }
    void markAllDirty() { for (int s = 0; s < 2; s++) for (int b = 0; b < 8; b++) bands[s][b].dirty = true; }
    void setExt(int i, float val) override {
        if (i == 0) { mode = val > 0.5f ? 1 : 0; reset(); }
        else if (i == 1) { adaptQ = val > 0.5f; markAllDirty(); }
        else if (i == 2) { scale = clampf(val, 0.f, 2.f); markAllDirty(); }
        else if (i == 3) { outGainDb = clampf(val, -18.f, 18.f); }
        else if (i == 4) { editSide = val > 0.5f ? 1.f : 0.f; }
        else if (i >= 10 && i < 110) {
            int s = (i >= 60) ? 1 : 0, rem = i - (s ? 60 : 10), b = rem / 6, sub = rem % 6;
            if (b >= 0 && b < 8) {
                Band& bd = bands[s][b];
                if (sub == 0) bd.on = val > 0.5f; else if (sub == 1) bd.ftype = std::max(0, std::min(7, (int)std::lround(val)));
                else if (sub == 2) bd.freq = clampf(val, 16.f, 21000.f); else if (sub == 3) bd.gain = clampf(val, -15.f, 15.f);
                else if (sub == 4) bd.q = clampf(val, 0.1f, 18.f);
                bd.dirty = true;
            }
        }
    }
    float getExt(int i) const override {
        if (i == 0) return (float)mode; if (i == 1) return adaptQ ? 1.f : 0.f; if (i == 2) return scale; if (i == 3) return outGainDb; if (i == 4) return editSide;
        if (i >= 10 && i < 110) {
            int s = (i >= 60) ? 1 : 0, rem = i - (s ? 60 : 10), b = rem / 6, sub = rem % 6;
            if (b >= 0 && b < 8) {
                const Band& bd = bands[s][b];
                if (sub == 0) return bd.on ? 1.f : 0.f; if (sub == 1) return (float)bd.ftype; if (sub == 2) return bd.freq; if (sub == 3) return bd.gain; if (sub == 4) return bd.q;
            }
        }
        return 0.f;
    }
    static void calcBq(Bq& q, int ftype, double freq, double gainDb, double Q, double sr) {
        freq = std::max(16.0, std::min(sr * 0.48, freq));
        double w0 = 2.0 * 3.14159265358979323846 * freq / sr, cw = std::cos(w0), sw = std::sin(w0);
        double A = std::pow(10.0, gainDb / 40.0), alpha = sw / (2.0 * std::max(0.05, Q));
        double b0 = 1, b1 = 0, b2 = 0, a0 = 1, a1 = 0, a2 = 0;
        if (ftype == 0 || ftype == 1) { b0 = (1 + cw) * 0.5; b1 = -(1 + cw); b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; }
        else if (ftype == 2) { double sq = 2 * std::sqrt(A) * alpha; b0 = A*((A+1)-(A-1)*cw+sq); b1 = 2*A*((A-1)-(A+1)*cw); b2 = A*((A+1)-(A-1)*cw-sq); a0 = (A+1)+(A-1)*cw+sq; a1 = -2*((A-1)+(A+1)*cw); a2 = (A+1)+(A-1)*cw-sq; }
        else if (ftype == 4) { b0 = 1; b1 = -2 * cw; b2 = 1; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; }
        else if (ftype == 5) { double sq = 2 * std::sqrt(A) * alpha; b0 = A*((A+1)+(A-1)*cw+sq); b1 = -2*A*((A-1)+(A+1)*cw); b2 = A*((A+1)+(A-1)*cw-sq); a0 = (A+1)-(A-1)*cw+sq; a1 = 2*((A-1)-(A+1)*cw); a2 = (A+1)-(A-1)*cw-sq; }
        else if (ftype == 6 || ftype == 7) { b0 = (1 - cw) * 0.5; b1 = 1 - cw; b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha; }
        else { b0 = 1 + alpha * A; b1 = -2 * cw; b2 = 1 - alpha * A; a0 = 1 + alpha / A; a1 = -2 * cw; a2 = 1 - alpha / A; }
        q.b0 = b0 / a0; q.b1 = b1 / a0; q.b2 = b2 / a0; q.a1 = a1 / a0; q.a2 = a2 / a0;
    }
    void updateBand(Band& bd, double sr) {
        double g = bd.gain * scale, eq = (adaptQ && bd.ftype == 3) ? bd.q * (1.0 + std::fabs(g) * 0.08) : bd.q;
        calcBq(bd.c1[0], bd.ftype, bd.freq, g, eq, sr); bd.c1[1] = bd.c1[0]; bd.c1[1].reset();
        if (bd.ftype == 0 || bd.ftype == 7) { calcBq(bd.c2[0], bd.ftype, bd.freq, g, eq, sr); bd.c2[1] = bd.c2[0]; bd.c2[1].reset(); }
        bd.dirty = false;
    }
    void process(float* l, float* r, int n, const FxCtx& c) override {
        for (int s = 0; s < (mode == 1 ? 2 : 1); s++) for (int b = 0; b < 8; b++) if (bands[s][b].dirty) updateBand(bands[s][b], 48000.0);
        float outLin = std::pow(10.f, outGainDb / 20.f);
        if (mode == 0) {
            for (int b = 0; b < 8; b++) { Band& bd = bands[0][b]; if (!bd.on) continue; bool st = (bd.ftype == 0 || bd.ftype == 7);
                for (int i = 0; i < n; i++) { float xl = bd.c1[0].tick(l[i]), xr = bd.c1[1].tick(r[i]); if (st) { xl = bd.c2[0].tick(xl); xr = bd.c2[1].tick(xr); } l[i] = xl; r[i] = xr; } }
            for (int i = 0; i < n; i++) { l[i] *= outLin; r[i] *= outLin; }
        } else {
            for (int i = 0; i < n; i++) { float m = 0.5f * (l[i] + r[i]), s = 0.5f * (l[i] - r[i]);
                for (int b = 0; b < 8; b++) { Band& bm = bands[0][b]; if (bm.on) { m = bm.c1[0].tick(m); if (bm.ftype == 0 || bm.ftype == 7) m = bm.c2[0].tick(m); }
                    Band& bs = bands[1][b]; if (bs.on) { s = bs.c1[1].tick(s); if (bs.ftype == 0 || bs.ftype == 7) s = bs.c2[1].tick(s); } }
                l[i] = (m + s) * outLin; r[i] = (m - s) * outLin; }
        }
    }
};
}
