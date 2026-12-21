#pragma once
#include <cmath>
#include <algorithm>
#include "Effects.h"

namespace mdaw {

// Эффект №25: Multiband / Mid-Side Rack
// ext: 0=mode (0=3-Band LR24, 1=Mid/Side), 1=xoverLow (40..1000 Hz), 2=xoverHigh (1000..16000 Hz), 3=outGainDb (-12..+12)
// Полоса b (0..2, база 10 + b*8): +0 on, +1 solo, +2 comp (0..1), +3 drive (0..1), +4 width (0..2, def 1), +5 gainDb (-18..+18)
struct FxMbRack : Effect {
    struct Bq {
        double b0=1, b1=0, b2=0, a1=0, a2=0, z1=0, z2=0;
        inline float tick(float x) { double y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return (float)y; }
        void reset() { z1 = z2 = 0; }
    };
    struct Band {
        bool on = true, solo = false;
        float comp = 0.f, drive = 0.f, width = 1.f, gainDb = 0.f;
        float env = 0.f;
    };

    int mode = 0;
    float xLow = 160.f, xHigh = 2800.f, outDb = 0.f;
    Band bands[3];
    Bq lp1[2][2], lp2[2][2], hp1[2][2], hp2[2][2]; // [xover 0/1][ch L/R], 2 каскада = LR24
    bool dirty = true;

    FxMbRack() { type = 25; applyDefaults(); reset(); }

    void applyDefaults() {
        mode = 0; xLow = 160.f; xHigh = 2800.f; outDb = 0.f;
        for (int b = 0; b < 3; b++) { bands[b].on = true; bands[b].solo = false; bands[b].comp = 0.f; bands[b].drive = 0.f; bands[b].width = 1.f; bands[b].gainDb = 0.f; bands[b].env = 0.f; }
        dirty = true;
    }

    void reset() override {
        for (int x = 0; x < 2; x++) for (int c = 0; c < 2; c++) { lp1[x][c].reset(); lp2[x][c].reset(); hp1[x][c].reset(); hp2[x][c].reset(); }
        for (int b = 0; b < 3; b++) bands[b].env = 0.f;
        dirty = true;
    }

    static void calcButter(Bq& lp, Bq& hp, double f, double sr) {
        f = std::max(25.0, std::min(sr * 0.45, f));
        double w0 = 2.0 * 3.14159265358979323846 * f / sr, cw = std::cos(w0), sw = std::sin(w0);
        double al = sw / (2.0 * 0.7071067811865475);
        double a0 = 1.0 + al;
        lp.b0 = ((1.0 - cw) * 0.5) / a0; lp.b1 = (1.0 - cw) / a0; lp.b2 = lp.b0;
        lp.a1 = (-2.0 * cw) / a0; lp.a2 = (1.0 - al) / a0;
        hp.b0 = ((1.0 + cw) * 0.5) / a0; hp.b1 = -(1.0 + cw) / a0; hp.b2 = hp.b0;
        hp.a1 = lp.a1; hp.a2 = lp.a2;
    }

    void updateXover() {
        double sr = 48000.0;
        float lo = std::min(xLow, xHigh * 0.7f);
        calcButter(lp1[0][0], hp1[0][0], lo, sr); lp1[0][1] = lp1[0][0]; hp1[0][1] = hp1[0][0];
        lp2[0][0] = lp1[0][0]; hp2[0][0] = hp1[0][0]; lp2[0][1] = lp1[0][0]; hp2[0][1] = hp1[0][0];
        calcButter(lp1[1][0], hp1[1][0], xHigh, sr); lp1[1][1] = lp1[1][0]; hp1[1][1] = hp1[1][0];
        lp2[1][0] = lp1[1][0]; hp2[1][0] = hp1[1][0]; lp2[1][1] = lp1[1][0]; hp2[1][1] = hp1[1][0];
        dirty = false;
    }

    void setExt(int i, float val) override {
        if (i == 0) { mode = val > 0.5f ? 1 : 0; reset(); }
        else if (i == 1) { xLow = clampf(val, 40.f, 1200.f); dirty = true; }
        else if (i == 2) { xHigh = clampf(val, 800.f, 16000.f); dirty = true; }
        else if (i == 3) { outDb = clampf(val, -18.f, 18.f); }
        else if (i >= 10 && i < 34) {
            int b = (i - 10) / 8, sub = (i - 10) % 8;
            if (b >= 0 && b < 3) {
                if (sub == 0) bands[b].on = val > 0.5f;
                else if (sub == 1) bands[b].solo = val > 0.5f;
                else if (sub == 2) bands[b].comp = clampf(val, 0.f, 1.f);
                else if (sub == 3) bands[b].drive = clampf(val, 0.f, 1.f);
                else if (sub == 4) bands[b].width = clampf(val, 0.f, 2.f);
                else if (sub == 5) bands[b].gainDb = clampf(val, -18.f, 18.f);
            }
        }
    }

    float getExt(int i) const override {
        if (i == 0) return (float)mode;
        if (i == 1) return xLow;
        if (i == 2) return xHigh;
        if (i == 3) return outDb;
        if (i >= 10 && i < 34) {
            int b = (i - 10) / 8, sub = (i - 10) % 8;
            if (b >= 0 && b < 3) {
                if (sub == 0) return bands[b].on ? 1.f : 0.f;
                if (sub == 1) return bands[b].solo ? 1.f : 0.f;
                if (sub == 2) return bands[b].comp;
                if (sub == 3) return bands[b].drive;
                if (sub == 4) return bands[b].width;
                if (sub == 5) return bands[b].gainDb;
            }
        }
        return 0.f;
    }

    inline void procBand(Band& bd, float& bl, float& br) {
        float pk = std::max(std::fabs(bl), std::fabs(br));
        float coeff = pk > bd.env ? 0.04f : 0.0015f;
        bd.env += coeff * (pk - bd.env);
        if (bd.comp > 0.001f) {
            float thr = 1.f - bd.comp * 0.78f;
            float gr = bd.env > thr ? (thr / std::max(1e-4f, bd.env)) : 1.f;
            float g = (1.f - bd.comp * 0.65f) + bd.comp * 0.65f * gr;
            float mk = 1.f + bd.comp * 0.85f;
            bl *= g * mk; br *= g * mk;
        }
        if (bd.drive > 0.001f) {
            float d = 1.f + bd.drive * 4.5f;
            float inv = 1.f / std::tanh(d);
            bl = std::tanh(bl * d) * inv;
            br = std::tanh(br * d) * inv;
        }
        if (mode == 0 && std::fabs(bd.width - 1.f) > 1e-3f) {
            float m = 0.5f * (bl + br), s = 0.5f * (bl - br) * bd.width;
            bl = m + s; br = m - s;
        }
        float gl = std::pow(10.f, bd.gainDb / 20.f);
        bl *= gl; br *= gl;
    }

    void process(float* l, float* r, int n, const FxCtx& c) override {
        if (dirty) updateXover();
        int nb = (mode == 1) ? 2 : 3;
        bool anySolo = false;
        for (int b = 0; b < nb; b++) if (bands[b].solo) anySolo = true;
        float outLin = std::pow(10.f, outDb / 20.f);

        if (mode == 0) {
            for (int i = 0; i < n; i++) {
                float xl = l[i], xr = r[i];
                float lowL = lp2[0][0].tick(lp1[0][0].tick(xl));
                float lowR = lp2[0][1].tick(lp1[0][1].tick(xr));
                float remL = hp2[0][0].tick(hp1[0][0].tick(xl));
                float remR = hp2[0][1].tick(hp1[0][1].tick(xr));
                float midL = lp2[1][0].tick(lp1[1][0].tick(remL));
                float midR = lp2[1][1].tick(lp1[1][1].tick(remR));
                float hiL  = hp2[1][0].tick(hp1[1][0].tick(remL));
                float hiR  = hp2[1][1].tick(hp1[1][1].tick(remR));

                float bl[3] = {lowL, midL, hiL}, br[3] = {lowR, midR, hiR};
                float sumL = 0.f, sumR = 0.f;
                for (int b = 0; b < 3; b++) {
                    bool active = anySolo ? bands[b].solo : bands[b].on;
                    if (!active) continue;
                    procBand(bands[b], bl[b], br[b]);
                    sumL += bl[b]; sumR += br[b];
                }
                l[i] = sumL * outLin; r[i] = sumR * outLin;
            }
        } else {
            for (int i = 0; i < n; i++) {
                float m = 0.5f * (l[i] + r[i]), s = 0.5f * (l[i] - r[i]);
                float dm = m, ds = s;
                bool actM = anySolo ? bands[0].solo : bands[0].on;
                bool actS = anySolo ? bands[1].solo : bands[1].on;
                if (actM) procBand(bands[0], m, dm); else m = 0.f;
                if (actS) procBand(bands[1], s, ds); else s = 0.f;
                l[i] = (m + s) * outLin; r[i] = (m - s) * outLin;
            }
        }
    }
};

} // namespace mdaw
