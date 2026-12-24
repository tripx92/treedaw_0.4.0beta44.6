// VortexSynth.h - 4-осцилляторный гибридный унисон-синтезатор (type = 11)
#pragma once
#include "Instruments.h"
#include <cmath>
#include <algorithm>

namespace mdaw {

class VortexSynth : public Instrument {
public:
    // Расширенные параметры через setExt(id, val):
    // Для каждого осциллятора o in 0..3 (база = o * 12):
    //   +0: on (0/1), +1: mode (0=Classic, 1=FM, 2=Sync, 3=Fold), +2: unison (1..9 -> 0..1),
    //   +3: detune (0..1), +4: wide (0..1), +5: ctrlA (0..1), +6: ctrlB (0..1),
    //   +7: octave (-2..+2 -> 0..1), +8: semi (-12..+12 -> 0..1), +9: fine (0..1), +10: phase (0..1), +11: level (0..1)
    // Секция фильтров и эффектов (id 48..79):
    //   48: fltRoute (0=Serial, 1=Parallel), 49: flt1Type (0=Perfecto, 1=Infecto, 2=Scorpio),
    //   50: flt1Mode (0=LP12, 1=LP24, 2=BP, 3=HP), 51: flt1Cut, 52: flt1Res,
    //   53: flt2Type, 54: flt2Mode, 55: flt2Cut, 56: flt2Res, 57: fltBalance (0=F1..1=F2),
    //   58: env2A, 59: env2D, 60: env2S, 61: env2R, 62: env2ToCut, 63: env2ToFm,
    //   64: lfo1Rate, 65: lfo1Shape, 66: lfo1ToCut, 67: lfo1ToPitch,
    //   68: xcompAmt (0..1), 69: warmDrive (0..1), 70: glide (0..1)
    // Телеметрия getExt(id):
    //   100..163: 64 полосы живого спектра выхода (0..1)
    //   164: активных голосов (0..12)
    float ext[96]{};
    float specBins[64]{};
    float specAcc[64]{};
    int specCount = 0;

    struct OscVoice {
        double ph[9]{};
        double modPh[9]{};
    };
    struct Voice {
        bool on = false, gate = false;
        int note = 60;
        float vel = 0.8f;
        double curNote = 60.0;
        uint32_t age = 0;
        OscVoice osc[4];
        Adsr env1, env2;
        float f1Lp1 = 0.f, f1Bp1 = 0.f, f1Lp2 = 0.f, f1Bp2 = 0.f;
        float f1Lp1R = 0.f, f1Bp1R = 0.f, f1Lp2R = 0.f, f1Bp2R = 0.f;
        float f2Lp1 = 0.f, f2Bp1 = 0.f, f2Lp2 = 0.f, f2Bp2 = 0.f;
        float f2Lp1R = 0.f, f2Bp1R = 0.f, f2Lp2R = 0.f, f2Bp2R = 0.f;
    };

    static constexpr int MAX_VOICES = 10;
    Voice vs[MAX_VOICES];
    uint32_t clock = 0;
    double lfoPhase = 0.0;
    float xcEnvLow = 0.f, xcEnvMid = 0.f, xcEnvHigh = 0.f;
    float xcLp1L = 0.f, xcLp1R = 0.f, xcLp2L = 0.f, xcLp2R = 0.f;
    Rng rng;

    VortexSynth() {
        type = 11;
        rng.seed(7741);
        // Базовые 16 макро-параметров p[0..15] для совместимости и быстрой модуляции:
        // 0: Cutoff1, 1: Reso1, 2: Cutoff2, 3: Reso2, 4: Env2>Cut, 5: Osc1 Detune, 6: Osc2 Detune,
        // 7: FM/CtrlA, 8: X-Comp, 9: Warm, 10: Amp A, 11: Amp D, 12: Amp S, 13: Amp R, 14: LFO Amt, 15: Volume
        float defP[16] = { 0.82f, 0.22f, 0.75f, 0.15f, 0.45f, 0.32f, 0.28f, 0.25f, 0.45f, 0.25f, 0.01f, 0.35f, 0.72f, 0.28f, 0.15f, 0.82f };
        for (int i = 0; i < 16; i++) p[i] = defP[i];

        // Инициализация 4 осцилляторов
        for (int o = 0; o < 4; o++) {
            int b = o * 12;
            ext[b + 0] = (o < 2) ? 1.f : 0.f; // OSC 1 и OSC 2 включены по умолчанию
            ext[b + 1] = (o == 1) ? 0.35f : 0.f; // OSC 1 Classic, OSC 2 FM
            ext[b + 2] = (o == 0) ? 0.75f : 0.5f; // 7 голосов унисона на OSC 1, 5 на OSC 2
            ext[b + 3] = (o == 0) ? 0.32f : 0.28f; // Detune
            ext[b + 4] = 0.78f; // Wide stereo
            ext[b + 5] = (o == 1) ? 0.28f : 0.15f; // Ctrl A (Saw/Pulse mix или FM Index)
            ext[b + 6] = 0.50f; // Ctrl B (PWM или FM Ratio)
            ext[b + 7] = (o == 2) ? 0.25f : 0.50f; // Octave (-1 на OSC 3 для саба)
            ext[b + 8] = 0.50f; // Semitone 0
            ext[b + 9] = 0.50f; // Fine 0
            ext[b + 10] = 0.35f; // Phase random/spread
            ext[b + 11] = (o == 0) ? 0.85f : (o == 1 ? 0.65f : 0.55f); // Level
        }
        ext[48] = 0.f;   // Serial routing
        ext[49] = 0.f;   // Perfecto
        ext[50] = 0.35f; // LP24
        ext[51] = 0.82f; // F1 Cutoff
        ext[52] = 0.22f; // F1 Reso
        ext[53] = 0.4f;  // Infecto
        ext[54] = 0.35f; // LP24
        ext[55] = 0.75f; // F2 Cutoff
        ext[56] = 0.15f; // F2 Reso
        ext[57] = 0.50f; // Balance
        ext[58] = 0.01f; ext[59] = 0.32f; ext[60] = 0.25f; ext[61] = 0.25f; // ENV 2
        ext[62] = 0.45f; ext[63] = 0.20f; // ENV2 -> Cut / FM
        ext[64] = 0.35f; ext[65] = 0.f; ext[66] = 0.15f; ext[67] = 0.05f; // LFO 1
        ext[68] = 0.45f; // X-Comp
        ext[69] = 0.25f; // Warm drive
        ext[70] = 0.f;   // Glide
    }
    void setExt(int id, float val) override {
        if (id >= 0 && id < 96) {
            ext[id] = clampf(val, 0.f, 1.f);
            if (id == 51) p[0] = ext[id]; else if (id == 52) p[1] = ext[id];
            else if (id == 55) p[2] = ext[id]; else if (id == 56) p[3] = ext[id];
            else if (id == 62) p[4] = ext[id]; else if (id == 3)  p[5] = ext[id];
            else if (id == 15) p[6] = ext[id]; else if (id == 5)  p[7] = ext[id];
            else if (id == 68) p[8] = ext[id]; else if (id == 69) p[9] = ext[id];
        }
    }
    float getExt(int id) const override {
        if (id >= 0 && id < 96) return ext[id];
        if (id >= 100 && id < 164) return specBins[id - 100];
        if (id == 164) { int c = 0; for (const auto& v : vs) if (v.on) c++; return (float)c; }
        return 0.f;
    }
    void noteOn(int note, float vel) override {
        int k = -1; uint32_t oldest = 0; double prevNote = (double)note;
        for (int i = 0; i < MAX_VOICES; i++) { if (vs[i].on) prevNote = vs[i].curNote; if (!vs[i].on && k < 0) k = i; }
        if (k < 0) for (int i = 0; i < MAX_VOICES; i++) { uint32_t a = clock - vs[i].age; if (a >= oldest) { oldest = a; k = i; } }
        Voice& x = vs[k]; x.on = true; x.gate = true; x.note = note; x.vel = clampf(vel, 0.02f, 1.f);
        x.curNote = (ext[70] > 0.01f) ? prevNote : (double)note; x.age = ++clock;
        x.env1.kill(); x.env1.on(); x.env2.kill(); x.env2.on();
        x.f1Lp1 = x.f1Bp1 = x.f1Lp2 = x.f1Bp2 = x.f1Lp1R = x.f1Bp1R = x.f1Lp2R = x.f1Bp2R = 0.f;
        x.f2Lp1 = x.f2Bp1 = x.f2Lp2 = x.f2Bp2 = x.f2Lp1R = x.f2Bp1R = x.f2Lp2R = x.f2Bp2R = 0.f;
        for (int o = 0; o < 4; o++) {
            float sp = ext[o * 12 + 10];
            for (int u = 0; u < 9; u++) { double bp = (sp > 0.02f) ? ((rng.next() & 0xFFFF) / 65536.0) * sp : 0.0; x.osc[o].ph[u] = bp; x.osc[o].modPh[u] = bp * 0.5; }
        }
    }
    void noteOff(int note) override { for (auto& x : vs) if (x.on && x.gate && x.note == note) { x.gate = false; x.env1.off(); x.env2.off(); } }
    void allOff() override { for (auto& x : vs) { x.on = false; x.gate = false; x.env1.kill(); x.env2.kill(); } }
    static inline float polyBlep(double t, double dt) {
        if (t < dt) { t /= dt; return (float)(t + t - t * t - 1.0); }
        if (t > 1.0 - dt) { t = (t - 1.0) / dt; return (float)(t * t + t + t + 1.0); }
        return 0.f;
    }
    void render(float* l, float* r, int n, double) override {
        float a1 = expMap(v(10), 0.001f, 3.0f), d1 = expMap(v(11), 0.015f, 4.0f), s1 = v(12), r1 = expMap(v(13), 0.005f, 5.0f);
        float a2 = expMap(ext[58], 0.001f, 3.0f), d2 = expMap(ext[59], 0.015f, 4.0f), s2 = ext[60], r2 = expMap(ext[61], 0.005f, 5.0f);
        float cut1Base = clampf(v(0), 0.f, 1.f), res1 = clampf(v(1), 0.f, 0.96f);
        float cut2Base = clampf(v(2), 0.f, 1.f), res2 = clampf(v(3), 0.f, 0.96f);
        float env2Cut = (v(4) - 0.25f) * 1.3f, env2Fm = ext[63];
        float lfoRate = expMap(ext[64], 0.1f, 24.f), lfoCut = ext[66] * v(14) * 2.5f, lfoPitch = ext[67] * v(14) * 2.0f;
        float xcomp = clampf(v(8), 0.f, 1.f), warm = clampf(v(9), 0.f, 1.f), vol = clampf(v(15), 0.f, 1.f);
        float glideCoeff = ext[70] > 0.005f ? (1.f - std::exp(-1.f / (SR * expMap(ext[70], 0.002f, 0.6f)))) : 1.f;
        bool parallel = ext[48] > 0.5f;
        int f1Type = (int)(ext[49] * 2.5f), f1Mode = (int)(ext[50] * 3.5f);
        int f2Type = (int)(ext[53] * 2.5f), f2Mode = (int)(ext[54] * 3.5f);
        float fBal = ext[57];
        bool oscOn[4]; int oscMode[4], oscUni[4];
        float oscDet[4], oscWide[4], oscCtrlA[4], oscCtrlB[4], oscSemiOff[4], oscLvl[4];
        for (int o = 0; o < 4; o++) {
            int b = o * 12;
            oscOn[o] = ext[b + 0] > 0.5f && ext[b + 11] > 0.002f;
            oscMode[o] = (int)(ext[b + 1] * 3.5f);
            oscUni[o] = std::max(1, std::min(9, 1 + (int)std::round(ext[b + 2] * 8.f)));
            float md = (o == 0) ? v(5) : (o == 1 ? v(6) : ext[b + 3]);
            oscDet[o] = md * md * 0.55f; oscWide[o] = ext[b + 4];
            oscCtrlA[o] = (o == 1) ? clampf(v(7), 0.f, 1.f) : ext[b + 5]; oscCtrlB[o] = ext[b + 6];
            oscSemiOff[o] = (float)((int)std::round((ext[b + 7] - 0.5f) * 4.f) * 12 + (int)std::round((ext[b + 8] - 0.5f) * 24.f)) + (ext[b + 9] - 0.5f);
            oscLvl[o] = ext[b + 11] * 0.42f;
        }
        static const float UNI_OFF[9] = { 0.f, -0.35f, 0.35f, -0.68f, 0.68f, -0.92f, 0.92f, -1.0f, 1.0f };
        static const float UNI_PAN[9] = { 0.f, -0.55f, 0.55f, -0.82f, 0.82f, -0.95f, 0.95f, -1.0f, 1.0f };
        for (int i = 0; i < n; i++) {
            lfoPhase += lfoRate / SR; if (lfoPhase >= 1.0) lfoPhase -= 1.0;
            float lfoVal = std::sin((float)(lfoPhase * TWO_PI_F)), blkL = 0.f, blkR = 0.f;
            for (auto& x : vs) {
                if (!x.on) continue;
                x.env1.set(a1, d1, s1, r1); x.env2.set(a2, d2, s2, r2);
                float e1 = x.env1.tick(), e2 = x.env2.tick();
                if (x.env1.st == Adsr::IDLE) { x.on = false; continue; }
                x.curNote += ((double)x.note - x.curNote) * glideCoeff;
                double baseMidi = x.curNote + (double)(lfoVal * lfoPitch);
                float vL = 0.f, vR = 0.f;
                for (int o = 0; o < 4; o++) {
                    if (!oscOn[o]) continue;
                    int uN = oscUni[o]; float uNorm = 1.f / std::sqrt((float)uN);
                    float cA = clampf(oscCtrlA[o] + (oscMode[o] == 1 ? e2 * env2Fm * 0.6f : 0.f), 0.f, 1.f), cB = oscCtrlB[o];
                    double oscMidi = baseMidi + (double)oscSemiOff[o];
                    for (int u = 0; u < uN; u++) {
                        double freq = 440.0 * std::pow(2.0, (oscMidi + (double)(UNI_OFF[u] * oscDet[o]) - 69.0) / 12.0);
                        double dt = clampf((float)(freq / SR), 0.00001f, 0.45f), ph = x.osc[o].ph[u];
                        float smp = 0.f;
                        if (oscMode[o] == 0) {
                            float saw = (float)(2.0 * ph - 1.0) - polyBlep(ph, dt);
                            double pw = 0.5 + (cB - 0.5) * 0.88;
                            float sq = (ph < pw ? 1.f : -1.f) + polyBlep(ph, dt) - polyBlep(std::fmod(ph + 1.0 - pw, 1.0), dt);
                            smp = saw * (1.f - cA) + sq * cA;
                        } else if (oscMode[o] == 1) {
                            double ratio = 1.0 + std::floor(cB * 7.0 + 0.5), mph = x.osc[o].modPh[u];
                            smp = std::sin((float)(ph * TWO_PI_F) + std::sin((float)(mph * TWO_PI_F)) * cA * 4.5f);
                            mph += dt * ratio; if (mph >= 1.0) mph -= std::floor(mph); x.osc[o].modPh[u] = mph;
                        } else if (oscMode[o] == 2) {
                            double mph = x.osc[o].modPh[u] + dt * (1.0 + cA * 5.0);
                            if (ph + dt >= 1.0) mph = 0.0; if (mph >= 1.0) mph -= std::floor(mph); x.osc[o].modPh[u] = mph;
                            smp = (float)(2.0 * mph - 1.0) * (1.f - cB * 0.5f) + std::sin((float)(ph * TWO_PI_F)) * (cB * 0.5f);
                        } else {
                            smp = std::sin(std::sin((float)(ph * TWO_PI_F)) * (1.f + cA * 5.5f)) + 0.45f * cB * std::sin((float)(ph * PI_F));
                        }
                        ph += dt; if (ph >= 1.0) ph -= 1.0; x.osc[o].ph[u] = ph;
                        float pan = (uN == 1) ? 0.f : (UNI_PAN[u] * oscWide[o]);
                        float gain = oscLvl[o] * uNorm;
                        vL += smp * gain * 0.707f * (1.f - pan * 0.65f);
                        vR += smp * gain * 0.707f * (1.f + pan * 0.65f);
                    }
                }
                float c1Norm = clampf(cut1Base + e2 * env2Cut + lfoVal * lfoCut, 0.01f, 0.99f);
                float f1 = std::min(0.85f, 2.f * std::sin(PI_F * expMap(c1Norm, 28.f, 18500.f) / SR)), q1 = 1.f - res1 * 0.92f;
                float drv1 = (f1Type == 1) ? 1.55f : (f1Type == 2 ? 1.9f : 1.05f);
                auto runSvf = [](float in, float f, float q, float drv, int mode, float& lp1, float& bp1, float& lp2, float& bp2) -> float {
                    float xIn = std::tanh(in * drv), hp1 = xIn - lp1 - q * bp1; bp1 += f * hp1; lp1 += f * bp1;
                    float out1 = (mode == 2) ? bp1 : (mode == 3 ? hp1 : lp1);
                    if (mode == 0) return out1;
                    float hp2 = out1 - lp2 - q * bp2; bp2 += f * hp2; lp2 += f * bp2;
                    return (mode == 2) ? bp2 : (mode == 3 ? hp2 : lp2);
                };
                float f1OutL = runSvf(vL, f1, q1, drv1, f1Mode, x.f1Lp1, x.f1Bp1, x.f1Lp2, x.f1Bp2);
                float f1OutR = runSvf(vR, f1, q1, drv1, f1Mode, x.f1Lp1R, x.f1Bp1R, x.f1Lp2R, x.f1Bp2R);
                float c2Norm = clampf(cut2Base + e2 * env2Cut * 0.8f + lfoVal * lfoCut, 0.01f, 0.99f);
                float f2 = std::min(0.85f, 2.f * std::sin(PI_F * expMap(c2Norm, 28.f, 18500.f) / SR)), q2 = 1.f - res2 * 0.92f;
                float drv2 = (f2Type == 1) ? 1.55f : (f2Type == 2 ? 1.9f : 1.05f);
                float f2OutL = runSvf(parallel ? vL : f1OutL, f2, q2, drv2, f2Mode, x.f2Lp1, x.f2Bp1, x.f2Lp2, x.f2Bp2);
                float f2OutR = runSvf(parallel ? vR : f1OutR, f2, q2, drv2, f2Mode, x.f2Lp1R, x.f2Bp1R, x.f2Lp2R, x.f2Bp2R);
                float fltL = parallel ? (f1OutL * (1.f - fBal) + f2OutL * fBal) : (f1OutL * (1.f - fBal * 0.35f) + f2OutL * (0.65f + fBal * 0.35f));
                float fltR = parallel ? (f1OutR * (1.f - fBal) + f2OutR * fBal) : (f1OutR * (1.f - fBal * 0.35f) + f2OutR * (0.65f + fBal * 0.35f));
                blkL += fltL * e1 * x.vel; blkR += fltR * e1 * x.vel;
            }
            if (warm > 0.005f) { float g = 1.f + warm * 2.2f; blkL = std::tanh(blkL * g) / std::tanh(g); blkR = std::tanh(blkR * g) / std::tanh(g); }
            if (xcomp > 0.005f) {
                xcLp1L += 0.032f * (blkL - xcLp1L); xcLp1R += 0.032f * (blkR - xcLp1R);
                xcLp2L += 0.24f * (blkL - xcLp2L);  xcLp2R += 0.24f * (blkR - xcLp2R);
                float lowL = xcLp1L, lowR = xcLp1R, midL = xcLp2L - xcLp1L, midR = xcLp2R - xcLp1R, hiL = blkL - xcLp2L, hiR = blkR - xcLp2R;
                float eL = 0.5f * (std::fabs(lowL) + std::fabs(lowR)), eM = 0.5f * (std::fabs(midL) + std::fabs(midR)), eH = 0.5f * (std::fabs(hiL) + std::fabs(hiR));
                xcEnvLow += (eL - xcEnvLow) * (eL > xcEnvLow ? 0.04f : 0.0015f);
                xcEnvMid += (eM - xcEnvMid) * (eM > xcEnvMid ? 0.06f : 0.002f);
                xcEnvHigh += (eH - xcEnvHigh) * (eH > xcEnvHigh ? 0.08f : 0.003f);
                float gL = clampf(0.18f / std::max(0.025f, xcEnvLow), 0.55f, 2.2f);
                float gM = clampf(0.16f / std::max(0.022f, xcEnvMid), 0.55f, 2.3f);
                float gH = clampf(0.12f / std::max(0.015f, xcEnvHigh), 0.55f, 2.5f);
                blkL += (lowL * gL + midL * gM + hiL * gH - blkL) * xcomp;
                blkR += (lowR * gL + midR * gM + hiR * gH - blkR) * xcomp;
            }
            float outL = blkL * vol, outR = blkR * vol; l[i] += outL; r[i] += outR;
            int bIdx = (specCount * 3 + i) & 63;
            specAcc[bIdx] = std::max(specAcc[bIdx], 0.5f * (std::fabs(outL) + std::fabs(outR)));
            if (++specCount >= 256) {
                for (int k = 0; k < 64; k++) { specBins[k] = std::max(specBins[k] * 0.78f, clampf(specAcc[k] * 2.2f, 0.f, 1.f)); specAcc[k] = 0.f; }
                specCount = 0;
            }
        }
    }
};

}  // namespace mdaw
