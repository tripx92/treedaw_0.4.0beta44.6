// DrumSynth.h - Drum Synth (инструмент типа 10): 16 пэдов (ноты 36..51), у каждого свой синтез-движок:
// Kick, Snare, Clap, Hat, Tom, Perc. Параметры пэда: Tune, Decay, Tone, Punch, Drive, Level, Pan. Полифония = 16 независимых голосов
// (по одному на пэд, повторная нота перезапускает голос), Hat-пэды образуют choke-группу (закрытый глушит открытый).
// Все голоса - собственный синтез, без сэмплов и без выделения памяти в аудио-потоке.
#pragma once
#include <cmath>
#include <cstring>
#include "Instruments.h"

namespace mdaw {

namespace ds {
constexpr int PADS = 16, PN = 8, BASE_NOTE = 36;
enum Type { KICK = 0, SNARE, CLAP, HAT, TOM, PERC, N_TYPES };
enum Par { P_TYPE = 0, P_TUNE, P_DECAY, P_TONE, P_PUNCH, P_DRIVE, P_LEVEL, P_PAN };
constexpr int X_AUDITION = PADS * PN;   // зарезервировано для UI

struct PadCfg { float v[PN]; };
inline PadCfg defaultPad(int pad) {
    // порядок пэдов как в стандартной раскладке: 36 бочка, 37 rim (perc), 38 малый, 39 клэп, 40 малый-2, 41 том, 42 хэт закр., 43 том, 44 хэт-педаль, 45 том, 46 хэт откр., 47 том, 48 том, 49..51 perc
    static const int ty[PADS] = {KICK, PERC, SNARE, CLAP, SNARE, TOM, HAT, TOM, HAT, TOM, HAT, TOM, TOM, PERC, PERC, PERC};
    static const float tune[PADS] = {0.30f, 0.55f, 0.35f, 0.45f, 0.60f, 0.10f, 0.40f, 0.25f, 0.30f, 0.40f, 0.40f, 0.55f, 0.70f, 0.30f, 0.50f, 0.75f};
    static const float dec[PADS] = {0.45f, 0.20f, 0.40f, 0.45f, 0.25f, 0.45f, 0.08f, 0.45f, 0.14f, 0.45f, 0.55f, 0.45f, 0.45f, 0.35f, 0.30f, 0.30f};
    static const float pan[PADS] = {0.5f, 0.42f, 0.5f, 0.55f, 0.5f, 0.35f, 0.62f, 0.42f, 0.6f, 0.5f, 0.66f, 0.58f, 0.65f, 0.4f, 0.5f, 0.6f};
    PadCfg c; c.v[P_TYPE] = (float)ty[pad]; c.v[P_TUNE] = tune[pad]; c.v[P_DECAY] = dec[pad]; c.v[P_TONE] = 0.5f; c.v[P_PUNCH] = 0.5f; c.v[P_DRIVE] = ty[pad] == KICK ? 0.25f : 0.1f; c.v[P_LEVEL] = 0.75f; c.v[P_PAN] = pan[pad];
    return c;
}

struct Voice {
    bool on = false; int type = KICK; float vel = 1.f, t = 0.f, ph = 0.f, ph2 = 0.f, ph3 = 0.f;
    float hp1 = 0.f, hp2 = 0.f, lp1 = 0.f, bpL = 0.f, bpB = 0.f, last = 0.f, gl = 0.7f, gr = 0.7f;
    float tune = 0.5f, decay = 0.5f, tone = 0.5f, punch = 0.5f, drive = 0.f, level = 1.f; uint32_t rs = 1u; float hph[6] = {0, 0, 0, 0, 0, 0};
    float noise() { rs = rs * 1664525u + 1013904223u; return ((rs >> 8) * (1.f / 8388608.f)) - 1.f; }
    void start(const PadCfg& c, float velocity, uint32_t seed) {
        type = std::min(N_TYPES - 1, std::max(0, (int)std::lround(c.v[P_TYPE]))); tune = c.v[P_TUNE]; decay = c.v[P_DECAY]; tone = c.v[P_TONE]; punch = c.v[P_PUNCH]; drive = c.v[P_DRIVE];
        level = c.v[P_LEVEL]; const float pn = c.v[P_PAN] * 1.5707963f; gl = std::cos(pn); gr = std::sin(pn);
        vel = std::pow(std::max(0.f, std::min(1.f, velocity)), 1.2f); t = 0.f; ph = ph2 = ph3 = 0.f; hp1 = hp2 = lp1 = bpL = bpB = last = 0.f; for (float& h : hph) h = 0.f; rs = seed * 2654435761u + 12345u; on = true;
    }
    static float env(float t, float tau) { return std::exp(-t / tau); }
    inline float sample() {
        const float dt = 1.f / (float)SR; float o = 0.f; float e = 0.f;
        switch (type) {
            case KICK: {
                const float f0 = 30.f + tune * 70.f, depth = 0.6f + punch * 7.f, fp = f0 * (1.f + depth * env(t, 0.018f)), tau = 0.04f + decay * 0.4f;
                ph += fp * dt; ph -= std::floor(ph); e = env(t, tau);
                float body = std::sin(6.2831853f * ph) + tone * 0.22f * std::sin(12.5663706f * ph);
                const float cl = noise() * env(t, 0.0022f) * (0.15f + tone * 0.9f); lp1 += 0.35f * (cl - lp1);
                o = body * e + lp1 * 0.6f; if (e < 1e-4f && t > 0.02f) on = false; break;
            }
            case SNARE: {
                const float f0 = 150.f + tune * 150.f; ph += f0 * (1.f + 0.35f * env(t, 0.012f)) * dt; ph -= std::floor(ph); ph2 += f0 * 1.58f * dt; ph2 -= std::floor(ph2);
                const float eb = env(t, 0.035f + decay * 0.1f), en = env(t, 0.05f + decay * 0.28f);
                const float body = (std::sin(6.2831853f * ph) * 0.7f + std::sin(6.2831853f * ph2) * 0.3f) * eb;
                const float nz = noise(); const float a = 0.12f + tone * 0.5f; hp1 += a * (nz - hp1); float hpN = nz - hp1; lp1 += 0.55f * (hpN - lp1);
                const float snap = noise() * env(t, 0.003f) * punch * 0.7f;
                o = body * (1.f - tone * 0.55f) + lp1 * en * (0.45f + tone * 0.65f) + snap; e = std::max(eb, en); if (e < 1e-4f && t > 0.02f) on = false; break;
            }
            case CLAP: {
                const float fc = 900.f + tune * 1800.f, q = 0.9f + tone * 2.2f, f = 2.f * std::sin(3.14159265f * fc * dt);
                const float nz = noise(); bpL += f * bpB; const float hpv = nz - bpL - bpB / q; bpB += f * hpv;
                float g = 0.f; static const float BT[4] = {0.f, 0.009f, 0.018f, 0.028f};
                for (int k = 0; k < 4; k++) if (t >= BT[k]) g += env(t - BT[k], 0.004f + (k == 3 ? 0.0f : 0.f)) * (0.6f + punch * 0.4f);
                const float tail = t >= 0.028f ? env(t - 0.028f, 0.05f + decay * 0.35f) : 0.f;
                e = std::max(g, tail); o = bpB * (std::min(1.f, g) * 0.8f + tail * 0.9f) * 1.6f; if (t > 0.04f && tail < 1e-4f) on = false; break;
            }
            case HAT: {
                const float fb = 280.f + tune * 300.f; static const float R[6] = {1.f, 1.4471f, 1.617f, 1.9265f, 2.5028f, 2.6637f}; float s = 0.f;
                for (int k = 0; k < 6; k++) { hph[k] += fb * R[k] * dt; hph[k] -= std::floor(hph[k]); s += hph[k] < 0.5f ? 1.f : -1.f; }
                s = s * 0.16f + noise() * (0.25f + tone * 0.25f); const float a = 0.55f + tone * 0.3f;   // двухкаскадный HP (однополюсный)
                hp1 += a * (s - hp1); const float h1 = s - hp1; hp2 += a * (h1 - hp2); const float h2 = h1 - hp2;
                e = env(t, 0.018f + decay * 0.55f); o = h2 * e * (1.f + punch * env(t, 0.004f) * 1.5f); if (e < 1e-4f && t > 0.01f) on = false; break;
            }
            case TOM: {
                const float f0 = 70.f + tune * 200.f, fp = f0 * (1.f + (0.3f + punch * 1.2f) * env(t, 0.03f));
                ph += fp * dt; ph -= std::floor(ph); e = env(t, 0.06f + decay * 0.4f);
                o = (std::sin(6.2831853f * ph) + tone * 0.25f * std::sin(12.5663706f * ph * 1.0f)) * e + noise() * env(t, 0.004f) * (0.1f + tone * 0.3f); if (e < 1e-4f && t > 0.02f) on = false; break;
            }
            default: {   // PERC: двухоператорная FM с быстро падающим индексом
                const float fc = 150.f + tune * 1500.f, ratio = 1.f + tone * 5.f, idx = punch * 6.f * env(t, 0.02f) + tone * 0.6f;
                ph2 += fc * ratio * dt; ph2 -= std::floor(ph2); ph += fc * dt + 0.f; ph -= std::floor(ph);
                e = env(t, 0.03f + decay * 0.35f); o = std::sin(6.2831853f * (ph + idx * std::sin(6.2831853f * ph2) / 6.2831853f * 1.0f)) * e + noise() * env(t, 0.0015f) * 0.3f; if (e < 1e-4f && t > 0.01f) on = false; break;
            }
        }
        t += dt;
        if (drive > 0.001f) { const float k = 1.f + drive * 9.f; o = std::tanh(o * k) / std::tanh(k) * (1.f + drive * 0.2f); }
        return o * vel * (level * level * 1.4f);
    }
};
}  // namespace ds

class DrumSynth : public Instrument {
    ds::Voice vs[ds::PADS]; ds::PadCfg cfg[ds::PADS]; uint32_t trig = 0;
public:
    DrumSynth() { type = 10; for (int i = 0; i < 16; i++) p[i] = 0.5f; p[0] = 0.8f; for (int k = 0; k < ds::PADS; k++) cfg[k] = ds::defaultPad(k); }
    void noteOn(int note, float vel) override {
        const int k = note - ds::BASE_NOTE; if (k < 0 || k >= ds::PADS) return;
        if (std::lround(cfg[k].v[ds::P_TYPE]) == ds::HAT) for (int q = 0; q < ds::PADS; q++) if (q != k && vs[q].on && vs[q].type == ds::HAT) vs[q].on = false;   // choke-группа хэтов
        vs[k].start(cfg[k], vel, ++trig * 7919u + (uint32_t)k);
    }
    void noteOff(int) override {}
    void allOff() override { for (auto& v : vs) v.on = false; }
    void render(float* l, float* r, int n, double) override {
        const float m = v(0) * 1.25f;
        for (auto& x : vs) if (x.on) for (int i = 0; i < n; i++) { if (!x.on) break; const float s = x.sample() * m; l[i] += s * x.gl * 1.41f; r[i] += s * x.gr * 1.41f; }
    }
    void setExt(int id, float val) override {
        if (id >= 0 && id < ds::PADS * ds::PN) { const int k = id / ds::PN, q = id % ds::PN; cfg[k].v[q] = q == ds::P_TYPE ? clampf(std::round(val), 0.f, (float)(ds::N_TYPES - 1)) : clampf(val, 0.f, 1.f); }
        else if (id >= 200 && id < 200 + ds::PADS) { cfg[id - 200] = ds::defaultPad(id - 200); }   // сброс пэда к значениям по умолчанию
    }
    float getExt(int id) const override { if (id >= 0 && id < ds::PADS * ds::PN) return cfg[id / ds::PN].v[id % ds::PN]; return 0.f; }
};

}  // namespace mdaw
