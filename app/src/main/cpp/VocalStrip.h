// VocalStrip.h - встроенный вокальный канальный стрип (эффект дорожки №22 «Vocal Strip»).
// Цепочка: AutoGain -> HPF 24 дБ/окт -> Pitch (YIN + TD-PSOLA) -> Compressor -> De-Esser -> Tone EQ -> Smooth -> Exciter -> Tube -> Doubler/Unison
//          -> Space (Stereo Delay, Delay->Reverb, Dense Plate / British Spring).
// Реальное время: все буферы - массивы фиксированного размера внутри объекта (создаётся в потоке UI через makeEffect), в process() нет new/malloc/мьютексов.
// Параметры: p0 Output (-12..+12 дБ), p1 Mix; остальное - ext-индексы vs::Ext (значения хранятся в физических единицах). 126..135 - индикаторы (только чтение).
#pragma once
#include "Effects.h"

namespace mdaw {
namespace vs {

enum Ext {
    X_TRIM = 0,        // дБ -24..24: чтение = текущий Input Trim, запись = ручной Trim
    X_AUTOSET = 1,     // запись >0.5 запускает Auto-Set Gain (сам индекс всегда читается как 0 и не сохраняется в сессии)
    X_HPF_HZ = 2, X_HPF_ON = 3,
    X_PITCH_ON = 4, X_ROOT = 5, X_SCALE = 6, X_PMODE = 7 /*0 Transparent, 1 Artificial*/, X_RETUNE = 8, X_PAMT = 9,
    X_COMP_ON = 10, X_VOICE = 11 /*0 Male, 1 Female*/, X_CHAR = 12 /*0 Natural, 1 Trap*/, X_DAMT = 13, X_ATT = 14 /*мс*/, X_REL = 15 /*мс*/, X_MAKEUP = 16 /*дБ*/,
    X_DEESS = 17, X_DEESS_HZ = 18,
    X_TONE_ON = 19, X_PROFILE = 20 /*0 Modern, 1 Vintage*/, X_BODY = 21, X_FOCUS = 22, X_AIR = 23 /* -1..1 */, X_RAP = 24,
    X_SMOOTH = 25 /*0 Off, 1 De-Boom, 2 De-Harsh*/, X_SMOOTH_AMT = 26, X_EXC = 27, X_EXC_HZ = 28,
    X_TUBE = 29, X_MOD = 30 /*0 Off, 1 Doubler, 2 Unison*/, X_MOD_AMT = 31,
    X_DLY_SYNC = 32 /*0 Free, 1 Sync*/, X_DLY_MS = 33, X_DLY_DIV = 34 /*0 1/4, 1 1/8, 2 1/8D, 3 1/16, 4 1/32*/, X_DLY_FB = 35, X_DLY_WIDTH = 36, X_DLY_PP = 37,
    X_DLY_LEVEL = 38, X_DLY_REV = 39 /*Delay -> Reverb*/, X_REV_TYPE = 40 /*0 Dense Plate, 1 British Spring*/, X_REV_SEND = 41, X_REV_DECAY = 42, X_REV_DAMP = 43,
    X_PRESET = 44,     // только для UI
    M_IN_DB = 126, M_ZONE = 127, M_GR = 128, M_CALIB = 129, M_PITCH = 130, M_NOTE = 131, M_DEESS_GR = 132, M_LATENCY = 133
};
enum Zone { Z_SILENT = 0, Z_TOO_QUIET = 1, Z_GOOD = 2, Z_TOO_HOT = 3 };
constexpr int BLK = 64;   // внутренний размер блока (стек)

// ---------------------------------------------------------------- Input: Auto-Set Gain
struct AutoGain {
    float sr = SR, cur = 1.f, tgt = 1.f, aS = 0.f, aM = 0.f, envSq = 0.f;
    double sumSq = 0.0; int active = 0, elapsed = 0; float maxPeak = 0.f;
    bool calib = false; float trimDb = 0.f; int zone = Z_SILENT; float levelDb = -120.f;
    AutoGain() { reset(); }
    void reset();
    void trigger() { sumSq = 0.0; active = 0; elapsed = 0; maxPeak = 0.f; calib = true; }
    void setManual(float db);
    void process(float* l, float* r, int n);
private:
    void finish();
};

// ---------------------------------------------------------------- HPF 24 дБ/окт (два Butterworth-звена)
struct Hpf4 {
    Biquad f[2][2]; float cur = -1.f;
    void reset() { for (auto& a : f) for (auto& b : a) b.reset(); cur = -1.f; }
    void process(float* l, float* r, int n, float hz);
};

// ---------------------------------------------------------------- Pitch: YIN + TD-PSOLA (моно)
struct PitchCorrector {
    static constexpr int N = 8192, M = N - 1;
    static constexpr int LAT = 1536;                 // задержка (сэмплы): кроме неё моно-вход идёт без изменений
    static constexpr int YW = 1024, MINTAU = 48, MAXTAU = 545, SCR = YW + MAXTAU + 8, HOP = 480, MAXMARK = 64;
    float in[N], acc[N], scr[SCR], cmnd[MAXTAU + 4];
    long long wpos = 0, lastMark = -1, marks[MAXMARK]; int nMarks = 0, markHead = 0;
    double nextSynth = 0.0; int tick = 0;
    float freq = 0.f, per = 0.f, avg = 0.f, lr = 0.f, desired = 0.f, wet = 0.f, conf = 0.f, targetNote = 0.f; bool voiced = false; int unvoicedTicks = 0;
    void reset();
    // x: моно-буфер (на месте). Возвращает задержанный и/или скорректированный сигнал.
    void process(float* x, int n, int root, int scaleIdx, float retune, float amount, bool artificial);
    void passthrough(float* x, int n);               // при выключенном модуле буфер не затрагивается, но история копится
    static int maskOf(int scaleIdx);
    static float quantize(float freq, int root, int mask, float* noteOut);
private:
    float yin();
    void tickAnalysis(int root, int mask, float amount, bool artificial);
    void findMark();
    void spawnGrain(long long outTime);
};

// ---------------------------------------------------------------- Dynamics
struct VoiceComp {
    Biquad sc; float scCur = -1.f, env = 0.f, grSm = 0.f, grDb = 0.f, gLin = 1.f;
    void reset() { sc.reset(); scCur = -1.f; env = 0.f; grSm = 0.f; grDb = 0.f; gLin = 1.f; }
    void process(float* l, float* r, int n, int voice, int character, float amount, float attMs, float relMs, float makeupDb);
};
struct DeEsser {
    Biquad bp, bpA[2]; float cur = -1.f, env = 0.f, gSm = 1.f, grDb = 0.f;
    void reset() { bp.reset(); bpA[0].reset(); bpA[1].reset(); cur = -1.f; env = 0.f; gSm = 1.f; grDb = 0.f; }
    void process(float* l, float* r, int n, float amount, float hz);
};

// ---------------------------------------------------------------- Tone: Body / Focus / Air
struct ToneEq {
    Biquad b[2][5]; float key = -1e9f;
    void reset() { for (auto& a : b) for (auto& q : a) q.reset(); key = -1e9f; }
    void process(float* l, float* r, int n, int profile, float body, float focus, float air, bool rap);
};

// ---------------------------------------------------------------- Polish
struct ResonanceSmoother {
    static constexpr int NB = 5;
    struct Band { Biquad det, eq[2]; float env = 0.f; };
    Band b[NB]; float broad = 0.f; int curMode = 0;
    void reset() { for (auto& x : b) { x.det.reset(); x.eq[0].reset(); x.eq[1].reset(); x.env = 0.f; } broad = 0.f; }
    void process(float* l, float* r, int n, int mode, float amount);
};
struct Exciter {
    Biquad hp[2], post[2]; float cur = -1.f;
    void reset() { for (int i = 0; i < 2; i++) { hp[i].reset(); post[i].reset(); } cur = -1.f; }
    void process(float* l, float* r, int n, float amount, float hz);
};

// ---------------------------------------------------------------- Creative FX
struct Tube {
    float dcX[2] = {0, 0}, dcY[2] = {0, 0};
    void reset() { dcX[0] = dcX[1] = dcY[0] = dcY[1] = 0.f; }
    void process(float* l, float* r, int n, float drive);
};
struct StereoModulator {
    static constexpr int DN = 4096, DM = DN - 1, NV = 4;
    float buf[DN]; int w = 0; float ph[NV];
    StereoModulator() { reset(); }
    void reset() { std::memset(buf, 0, sizeof(buf)); w = 0; for (int i = 0; i < NV; i++) ph[i] = 0.23f * (float)i; }
    void process(float* l, float* r, int n, int mode, float amount);
};

// ---------------------------------------------------------------- Space
struct StereoDelay {
    static constexpr int DN = 65536, DM = DN - 1;
    float buf[2][DN]; int w = 0; float tSm = -1.f, fbL = 0.f, fbR = 0.f; Biquad hp[2], lp[2];
    StereoDelay() { reset(); }
    void reset() { std::memset(buf, 0, sizeof(buf)); w = 0; tSm = -1.f; fbL = fbR = 0.f; for (int i = 0; i < 2; i++) { hp[i].reset(); lp[i].reset(); } hp[0].set(BQ_HP, 150.f, 0.7071f); hp[1].coefs(hp[0]); lp[0].set(BQ_LP, 4500.f, 0.7071f); lp[1].coefs(lp[0]); }
    // in - вход (моно/стерео), outL/outR - только эхо (без сухого). timeSamples - целевая задержка.
    void process(const float* inL, const float* inR, float* outL, float* outR, int n, float timeSamples, float feedback, float width, bool pingPong);
};
struct VocalReverb {
    template <int NN> struct Line {
        float b[NN]; int w = 0;
        Line() { std::memset(b, 0, sizeof(b)); }
        void clear() { std::memset(b, 0, sizeof(b)); w = 0; }
        inline void put(float x) { b[w] = x; w = (w + 1) & (NN - 1); }
        inline float at(int d) const { return b[(w - 1 - d) & (NN - 1)]; }   // d = 0 - последний записанный сэмпл
        inline float atF(float d) const { int i = (int)d; float f = d - (float)i; float a = b[(w - 1 - i) & (NN - 1)], c = b[(w - 2 - i) & (NN - 1)]; return a + f * (c - a); }
    };
    Line<1024> id0, id1, id2, id3; Line<2048> maL, maR; Line<8192> dL1, dR1, aL2, aR2, dL2, dR2;
    float bw = 0.f, dampL = 0.f, dampR = 0.f, tailL = 0.f, tailR = 0.f, lfo = 0.f;
    // spring
    static constexpr int SN = 8192, SM = SN - 1, DISP = 16;
    float sBuf[2][SN]; int sW[2] = {0, 0}; float apZ[2][DISP]; float sDamp[2] = {0, 0}; Biquad sHp, sLp; float sLfo = 0.f;
    VocalReverb() { reset(); }
    void reset();
    // inL/inR - уже с учётом посылов; outL/outR - ТОЛЬКО мокрый сигнал
    void process(const float* inL, const float* inR, float* outL, float* outR, int n, int type, float decay, float damping);
private:
    void plate(const float* inL, const float* inR, float* outL, float* outR, int n, float decay, float damping);
    void spring(const float* inL, const float* inR, float* outL, float* outR, int n, float decay, float damping);
};

}  // namespace vs

// ============================================================================================ 22 Vocal Strip
struct FxVocalStrip : Effect {
    float e[136];
    vs::AutoGain ag; vs::Hpf4 hpf; vs::PitchCorrector pitch; vs::VoiceComp comp; vs::DeEsser des; vs::ToneEq tone; vs::ResonanceSmoother smooth; vs::Exciter exc;
    vs::Tube tube; vs::StereoModulator mod; vs::StereoDelay dly; vs::VocalReverb rev;
    FxVocalStrip();
    void reset() override;
    void process(float* l, float* r, int n, const FxCtx& c) override;
    void setExt(int i, float val) override;
    float getExt(int i) const override;
    void applyDefaults();
    bool pitchWasOn = false;
};

}  // namespace mdaw
