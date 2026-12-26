#pragma once
#include "Instruments.h"
#include <atomic>

namespace mdaw {

class SuperSlicerInst : public Instrument {
public:
    static constexpr int MAX_SLOTS = 4;
    static constexpr int MAX_STEPS = 16;
    static constexpr int MAX_VOICES = 8;

    struct Voice {
        bool on = false;
        int slot = 0, slice = 0;
        double pos = 0.0, startPos = 0.0, endPos = 0.0, rate = 1.0;
        bool rev = false;
        float gain = 1.f, fadeIn = 0.f, fadeOut = 0.f;
        int age = 0, totalSamples = 0, playedSamples = 0;
    };

private:
    SampleData* smp[MAX_SLOTS] = {};
    SliceSet* slc[MAX_SLOTS] = {};
    float ext[160] = {};
    Voice vs[MAX_VOICES];
    int voiceClock = 0, lastStep = -1, lastSub = -1;
    std::atomic<int> curStep{-1}, activeSlot{0};
    Rng rng;

    void triggerSlice(int slot, int sliceIdx, float vel, float pitchSt, bool rev, float gateFrac, float fadeAmt, double stepSamples) {
        if (slot < 0 || slot >= MAX_SLOTS) return;
        SampleData* s = smp[slot];
        if (!s || s->frames < 16) return;
        SliceSet* ss = slc[slot];
        int nSl = (ss && ss->n > 0) ? ss->n : 1;
        int idx = ((sliceIdx % nSl) + nSl) % nSl;
        int st = (ss && ss->n > 0) ? clampf((float)ss->pos[idx], 0.f, (float)(s->frames - 16)) : 0;
        int en = (ss && ss->n > 0 && idx + 1 < ss->n) ? clampf((float)ss->pos[idx + 1], (float)(st + 16), (float)s->frames) : s->frames;
        int vi = 0, bestAge = 1e9;
        for (int i = 0; i < MAX_VOICES; i++) {
            if (!vs[i].on) { vi = i; break; }
            if (vs[i].age < bestAge) { bestAge = vs[i].age; vi = i; }
        }
        Voice& vc = vs[vi];
        vc.on = true; vc.slot = slot; vc.slice = idx; vc.age = ++voiceClock; vc.rev = rev;
        vc.startPos = (double)st; vc.endPos = (double)en;
        vc.pos = rev ? (double)(en - 1) : (double)st;
        double basePitch = (v(4) - 0.5f) * 24.0 + (double)pitchSt;
        vc.rate = std::pow(2.0, basePitch / 12.0);
        vc.gain = vel * v(7) * 1.15f;
        int maxWin = std::max(64, (int)(stepSamples * clampf(gateFrac, 0.08f, 1.0f)));
        int sliceLen = std::max(64, (int)((en - st) / std::max(0.1, vc.rate)));
        vc.totalSamples = std::min(maxWin, sliceLen);
        vc.playedSamples = 0;
        float f = clampf(fadeAmt, 0.f, 1.f);
        vc.fadeIn = std::max(48.f, vc.totalSamples * (0.01f + 0.25f * f));
        vc.fadeOut = std::max(64.f, vc.totalSamples * (0.03f + 0.45f * f));
    }

    int quantizePitchToMask(int rawSt, int mask, bool upOnly) {
        if (mask <= 0) return rawSt;
        int best = rawSt, bestDist = 999, lo = upOnly ? 0 : -12;
        for (int d = lo; d <= 12; d++) {
            int pc = ((d % 12) + 12) % 12;
            if ((mask & (1 << pc)) != 0) {
                int dist = std::abs(d - rawSt);
                if (dist < bestDist) { bestDist = dist; best = d; }
            }
        }
        return best;
    }
public:
    SuperSlicerInst() {
        type = 12; rng.seed(90210);
        p[0] = 1.0f; p[1] = 0.0f; p[2] = 0.0f; p[3] = 0.0f;
        p[4] = 0.5f; p[5] = 1.0f; p[6] = 1.0f; p[7] = 0.85f;
        ext[0] = 0.f; ext[1] = 1.f; ext[2] = 0.f; ext[3] = 0.f;
        for (int s = 0; s < MAX_STEPS; s++) {
            int b = 16 + s * 8;
            ext[b + 0] = 0.f; ext[b + 1] = (float)s; ext[b + 2] = 1.0f; ext[b + 3] = 0.0f;
            ext[b + 4] = 1.0f; ext[b + 5] = 0.0f; ext[b + 6] = 1.0f; ext[b + 7] = 0.0f;
        }
    }
    ~SuperSlicerInst() override {
        for (int i = 0; i < MAX_SLOTS; i++) { sampleRelease(smp[i]); delete slc[i]; }
    }
    SampleData* swapSample(SampleData* s, int slotHint) override {
        int sl = (slotHint >= 0 && slotHint < MAX_SLOTS) ? slotHint : clampf(ext[0], 0.f, (float)(MAX_SLOTS - 1));
        for (auto& vc : vs) if (vc.slot == sl) vc.on = false;
        SampleData* old = smp[sl]; smp[sl] = s; return old;
    }
    SliceSet* swapSlices(SliceSet* s) override {
        int sl = clampf(ext[0], 0.f, (float)(MAX_SLOTS - 1));
        SliceSet* old = slc[sl]; slc[sl] = s; return old;
    }
    void setExt(int id, float val) override {
        if (id >= 0 && id < 160) {
            ext[id] = val;
            if (id == 0) activeSlot.store((int)clampf(val, 0.f, (float)(MAX_SLOTS - 1)));
        }
    }
    float getExt(int id) const override {
        if (id == 150) return (float)curStep.load();
        if (id >= 152 && id < 156) { int k = id - 152; return smp[k] ? (float)smp[k]->frames : 0.f; }
        if (id >= 156 && id < 160) { int k = id - 156; return slc[k] ? (float)slc[k]->n : 0.f; }
        if (id >= 200 && id < 264) {
            int sl = activeSlot.load(); SampleData* s = smp[sl];
            if (!s || s->frames < 64) return 0.f;
            int bin = id - 200;
            int a = (int)((long long)bin * s->frames / 64);
            int b = std::min(s->frames, std::max(a + 1, (int)((long long)(bin + 1) * s->frames / 64)));
            int step = std::max(1, (b - a) / 16);
            float pk = 0.f;
            for (int i = a; i < b; i += step) {
                float v = std::fabs(s->l[i]);
                if (s->r) v = std::max(v, std::fabs(s->r[i]));
                if (v > pk) pk = v;
            }
            return pk;
        }
        if (id >= 264 && id < 328) {
            int sl = activeSlot.load(); SampleData* s = smp[sl]; SliceSet* ss = slc[sl];
            int idx = id - 264;
            if (!s || s->frames < 16 || !ss || idx >= ss->n) return -1.f;
            return (float)ss->pos[idx] / (float)s->frames;
        }
        return (id >= 0 && id < 160) ? ext[id] : 0.f;
    }
    void noteOn(int note, float vel) override {
        if (note < 36) return;
        int sl = activeSlot.load();
        if (!smp[sl]) for (int k = 0; k < MAX_SLOTS; k++) if (smp[k]) { sl = k; break; }
        triggerSlice(sl, note - 36, vel, 0.f, false, v(0), v(1), SR * 0.5);
    }
    void noteOff(int) override {}
    void allOff() override { for (auto& vc : vs) vc.on = false; lastStep = -1; lastSub = -1; curStep.store(-1); }
    void render(float* l, float* r, int n, double bpm) override {
        const bool seqOn = ext[1] > 0.5f;
        const int numSteps = std::max(4, std::min(MAX_STEPS, (int)std::lround(4.0 + v(6) * 12.0)));
        const double stepBeats = (v(5) >= 0.5f) ? 0.25 : 0.5;
        const double stepSamples = (60.0 / std::max(20.0, bpm)) * stepBeats * SR;
        if (!seqOn || beat < 0.0) {
            lastStep = -1; lastSub = -1; curStep.store(-1);
        } else {
            double totalSteps = beat / stepBeats;
            int stepIdx = ((int)std::floor(totalSteps)) % numSteps;
            if (stepIdx < 0) stepIdx += numSteps;
            double fracInStep = totalSteps - std::floor(totalSteps);
            int b = 16 + stepIdx * 8;
            int rep = std::max(1, std::min(4, (int)std::lround(ext[b + 4])));
            int subIdx = (int)std::floor(fracInStep * rep);
            if (stepIdx != lastStep || subIdx != lastSub) {
                lastStep = stepIdx; lastSub = subIdx; curStep.store(stepIdx);
                int smpSlot = (int)std::lround(ext[b + 0]);
                int slcIdx = (int)std::lround(ext[b + 1]);
                float stGate = ext[b + 2], stFade = ext[b + 3], stPitch = ext[b + 5], stChance = ext[b + 6];
                int flags = (int)std::lround(ext[b + 7]);
                bool rev = (flags & 1) != 0;
                float effChance = clampf(stChance * (1.0f - v(3) * 0.45f), 0.f, 1.f);
                if (smpSlot >= 0 && smpSlot < MAX_SLOTS && (rng.next() * 0.5f + 0.5f) <= effChance) {
                    float rndP = v(2);
                    if (rndP > 0.02f && (rng.next() * 0.5f + 0.5f) < rndP) {
                        bool upOnly = ext[3] > 0.5f;
                        int raw = upOnly ? (int)std::lround((rng.next() * 0.5f + 0.5f) * 12.f) : (int)std::lround(((rng.next() * 0.5f + 0.5f) - 0.5f) * 24.f);
                        stPitch += (float)quantizePitchToMask(raw, (int)std::lround(ext[2]), upOnly);
                    }
                    if (v(3) > 0.35f && (rng.next() * 0.5f + 0.5f) < (v(3) - 0.35f) * 0.5f) rev = !rev;
                    float effGate = clampf(stGate * v(0), 0.08f, 1.0f) / (float)rep;
                    float effFade = clampf(std::max(stFade, v(1)), 0.f, 1.f);
                    triggerSlice(smpSlot, slcIdx, 0.92f, stPitch, rev, effGate, effFade, stepSamples);
                }
            }
        }
        for (auto& vc : vs) {
            if (!vc.on) continue;
            SampleData* s = smp[vc.slot];
            if (!s || s->frames < 4) { vc.on = false; continue; }
            for (int i = 0; i < n; i++) {
                if (vc.playedSamples >= vc.totalSamples) { vc.on = false; break; }
                int idx0 = (int)vc.pos;
                if (idx0 < 0 || idx0 >= s->frames - 1) { vc.on = false; break; }
                float frac = (float)(vc.pos - idx0);
                float outL = s->l[idx0] + (s->l[idx0 + 1] - s->l[idx0]) * frac;
                float outR = s->r ? (s->r[idx0] + (s->r[idx0 + 1] - s->r[idx0]) * frac) : outL;
                float env = 1.f;
                if (vc.playedSamples < vc.fadeIn) env *= (float)vc.playedSamples / vc.fadeIn;
                int rem = vc.totalSamples - vc.playedSamples;
                if (rem < vc.fadeOut) env *= (float)rem / vc.fadeOut;
                float g = vc.gain * env;
                l[i] += outL * g; r[i] += outR * g;
                vc.playedSamples++;
                if (vc.rev) { vc.pos -= vc.rate; if (vc.pos <= vc.startPos) { vc.on = false; break; } }
                else { vc.pos += vc.rate; if (vc.pos >= vc.endPos) { vc.on = false; break; } }
            }
        }
    }
};

}  // namespace mdaw
