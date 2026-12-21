// Vocal Strip (эффект 22): Auto-Set Gain, HPF, Pitch (YIN + TD-PSOLA), компрессор, де-эссер, тон, Smooth, дилей (sync), реверберация (Plate/Spring),
// маршрут Delay->Reverb, сохранение ext, отсутствие аллокаций в process(), устойчивость и производительность.
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <new>
#include <vector>
#include "Effects.h"
using namespace mdaw;
using namespace mdaw::vs;

static std::atomic<long> g_allocs{0};
static std::atomic<bool> g_count{false};
void* operator new(std::size_t n) { if (g_count) g_allocs++; void* p = std::malloc(n ? n : 1); if (!p) throw std::bad_alloc(); return p; }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
typedef std::vector<float> V;

static bool finite(const V& v) { for (float x : v) if (!std::isfinite(x) || std::fabs(x) > 50.f) return false; return true; }
static double rms(const V& v, size_t a, size_t b) { double s = 0; for (size_t i = a; i < b; i++) s += (double)v[i] * v[i]; return std::sqrt(s / (double)(b - a)); }
static double db(double x) { return 20.0 * std::log10(std::max(x, 1e-12)); }
static double freqZc(const V& v, size_t a, size_t b) { int c = 0; for (size_t i = a + 1; i < b; i++) if ((v[i - 1] < 0) != (v[i] < 0)) c++; return c * 0.5 * SR / (double)(b - a); }
static V sine(int n, float hz, float amp) { V v(n); for (int i = 0; i < n; i++) v[i] = amp * std::sin(TWO_PI_F * hz * (float)i / SR); return v; }
static V noise(int n, float amp, uint32_t seed = 9) { Rng r; r.seed(seed); V v(n); for (auto& x : v) x = r.next() * amp; return v; }

// прогон блоками по 128 (стерео, оба канала = вход)
static void run(Effect& fx, const V& in, V& oL, V& oR, double bpm = 120.0) {
    const size_t N = in.size(); oL = in; oR = in; double beat = 0;
    for (size_t o = 0; o < N; o += 128) { int n = (int)std::min<size_t>(128, N - o); FxCtx c; c.bpm = bpm; c.beat = beat; beat += n * bpm / 60.0 / SR; fx.process(oL.data() + o, oR.data() + o, n, c); }
}
// «чистая» конфигурация: все модули выключены, только нужный включается в тесте
static void clean(FxVocalStrip& f) {
    f.setExt(X_HPF_ON, 0); f.setExt(X_COMP_ON, 0); f.setExt(X_DEESS, 0); f.setExt(X_TONE_ON, 0); f.setExt(X_EXC, 0); f.setExt(X_REV_SEND, 0); f.setExt(X_DLY_LEVEL, 0);
    f.setExt(X_PITCH_ON, 0); f.setExt(X_SMOOTH, 0); f.setExt(X_TUBE, 0); f.setExt(X_MOD, 0);
}

int main() {
    // ------------------------------------------------------------------ фабрика, ext
    CK(FX_COUNT == 26, "FX_COUNT");
    Effect* made = makeEffect(22); CK(made && made->type == 22, "makeEffect(22)"); delete made;
    {
        FxVocalStrip f; f.setExt(X_ROOT, 7); CK(f.getExt(X_ROOT) == 7.f, "ext roundtrip");
        f.setExt(X_TRIM, 6.f); CK(std::fabs(f.getExt(X_TRIM) - 6.f) < 1e-4f, "manual trim");
        f.setExt(X_AUTOSET, 1.f); CK(f.getExt(X_AUTOSET) == 0.f, "autoset trigger reads 0"); CK(f.getExt(M_CALIB) == 1.f, "calibrating flag");
        f.setExt(X_TRIM, 0.f); CK(f.getExt(M_CALIB) == 0.f, "manual trim cancels calibration");
        f.setExt(X_SCALE, 3.f); f.setExt(X_SCALE, NAN); CK(f.getExt(X_SCALE) == 3.f, "NaN ext ignored");
    }
    // ------------------------------------------------------------------ Mix = 0 -> сухой сигнал
    {
        FxVocalStrip f; f.p[1] = 0.f; V in = sine(24000, 300.f, 0.3f), a, b; run(f, in, a, b);
        double d = 0; for (size_t i = 0; i < in.size(); i++) d = std::max(d, (double)std::fabs(a[i] - in[i])); CK(d < 1e-6, "Mix 0 = dry");
    }
    // ------------------------------------------------------------------ Auto-Set Gain
    {
        FxVocalStrip f; clean(f); f.p[0] = 0.5f; f.setExt(X_AUTOSET, 1.f);
        V in = sine(SR * 4, 220.f, 0.02f), a, b; run(f, in, a, b);   // -37 dBFS RMS
        const float t = f.getExt(X_TRIM);
        CK(t > 19.f && t < 23.f, "auto trim ~ +21 dB"); printf("auto trim %.2f dB zone %.0f level %.1f\n", t, f.getExt(M_ZONE), f.getExt(M_IN_DB));
        CK(f.getExt(M_ZONE) == (float)Z_GOOD, "zone Good after auto-set"); CK(f.getExt(M_CALIB) == 0.f, "calibration finished");
        const double r = db(rms(a, SR * 3, SR * 4)); CK(r > -19.0 && r < -13.0, "RMS ~ -16 dBFS after trim");
        FxVocalStrip g; clean(g); g.setExt(X_AUTOSET, 1.f); V sil(SR * 6, 0.f), c, d; run(g, sil, c, d);
        CK(g.getExt(X_TRIM) == 0.f && g.getExt(M_CALIB) == 0.f, "silence: trim unchanged, timeout");
        FxVocalStrip h; clean(h); h.setExt(X_AUTOSET, 1.f); V hot = sine(SR * 3, 220.f, 0.9f), e2, f2; run(h, hot, e2, f2);
        CK(h.getExt(X_TRIM) < -8.f, "hot signal: trim reduces (peak guard)"); printf("hot trim %.2f\n", h.getExt(X_TRIM));
    }
    // ------------------------------------------------------------------ HPF 24 дБ/окт
    {
        FxVocalStrip f; clean(f); f.setExt(X_HPF_ON, 1); f.setExt(X_HPF_HZ, 250); V lo = sine(SR, 60.f, 0.3f), hi = sine(SR, 2000.f, 0.3f), a, b, c, d;
        run(f, lo, a, b); FxVocalStrip g; clean(g); g.setExt(X_HPF_ON, 1); g.setExt(X_HPF_HZ, 250); run(g, hi, c, d);
        const double gl = db(rms(a, SR / 2, SR) / rms(lo, SR / 2, SR)), gh = db(rms(c, SR / 2, SR) / rms(hi, SR / 2, SR));
        printf("HPF 250: 60 Hz %.1f dB, 2k %.2f dB\n", gl, gh); CK(gl < -30.0, "HPF cuts 60 Hz > 30 dB"); CK(std::fabs(gh) < 0.5, "HPF passband flat");
    }
    // ------------------------------------------------------------------ Pitch: 224 Гц (+31 цент) -> A3 (220 Гц)
    {
        for (int mode = 0; mode < 2; mode++) {
            FxVocalStrip f; clean(f); f.setExt(X_PITCH_ON, 1); f.setExt(X_ROOT, 0); f.setExt(X_SCALE, 0); f.setExt(X_RETUNE, 1.f); f.setExt(X_PAMT, 1.f); f.setExt(X_PMODE, (float)mode);
            V in = sine(SR * 3, 224.f, 0.3f), a, b; run(f, in, a, b);
            const double fo = freqZc(a, SR * 2, SR * 3), lv = rms(a, SR * 2, SR * 3) / rms(in, SR * 2, SR * 3);
            printf("pitch mode %d: 224 -> %.2f Hz, level x%.2f, note %.0f\n", mode, fo, lv, f.getExt(M_NOTE));
            CK(std::fabs(fo - 220.0) < 3.0, "pitch corrected to 220 Hz"); CK(lv > 0.8 && lv < 1.25, "pitch level preserved"); CK(f.getExt(M_NOTE) == 57.f, "target note A3 (57)");
            CK(finite(a), "pitch finite"); CK(f.getExt(M_LATENCY) == (float)PitchCorrector::LAT, "latency reported");
        }
        // гармонически богатый сигнал (8 парциалов) 224 Гц: основная частота по автокорреляции -> 220 Гц, уровень сохраняется
        {
            FxVocalStrip h; clean(h); h.setExt(X_PITCH_ON, 1); h.setExt(X_SCALE, 0); h.setExt(X_RETUNE, 1.f); h.setExt(X_PAMT, 1.f); V in(SR * 3, 0.f);
            for (int k = 1; k <= 8; k++) for (size_t i = 0; i < in.size(); i++) in[i] += 0.12f / (float)k * std::sin(TWO_PI_F * 224.f * (float)k * (float)i / SR);
            V a, b; run(h, in, a, b); size_t s0 = SR * 2; double best = -1; int bl = 0;
            for (int lag = 150; lag < 400; lag++) { double c = 0; for (size_t i = s0; i < s0 + 9600; i++) c += (double)a[i] * a[i + lag]; if (c > best) { best = c; bl = lag; } }
            printf("harmonic: period %d -> %.2f Hz, level x%.2f\n", bl, (double)SR / bl, rms(a, s0, s0 + 9600) / rms(in, s0, s0 + 9600));
            CK(std::fabs((double)SR / bl - 220.0) < 2.5, "harmonic signal corrected to 220 Hz"); const double lv = rms(a, s0, s0 + 9600) / rms(in, s0, s0 + 9600); CK(lv > 0.75 && lv < 1.3, "harmonic level preserved");
        }
        // вибрато +-30 цент, 5 Гц: Artificial подавляет, Transparent сохраняет
        {
            double sd[2];
            for (int mode = 0; mode < 2; mode++) {
                FxVocalStrip h; clean(h); h.setExt(X_PITCH_ON, 1); h.setExt(X_SCALE, 0); h.setExt(X_RETUNE, 1.f); h.setExt(X_PAMT, 1.f); h.setExt(X_PMODE, (float)mode);
                V in(SR * 4); double ph = 0; for (size_t i = 0; i < in.size(); i++) { const double t = (double)i / SR, f = 220.0 * std::pow(2.0, 0.3 * std::sin(TWO_PI_F * 5.0 * t) / 12.0); ph += f / SR; in[i] = 0.3f * std::sin(TWO_PI_F * (float)std::fmod(ph, 1.0)); }
                V a, b; run(h, in, a, b); double m = 0, m2 = 0; int cnt = 0; double prev = -1;   // частота каждого периода по восходящим переходам через ноль (с интерполяцией)
                for (size_t i = SR * 2; i + 1 < (size_t)SR * 4; i++) if (a[i] <= 0.f && a[i + 1] > 0.f) {
                    const double t = (double)i + (double)(-a[i]) / (double)(a[i + 1] - a[i]);
                    if (prev > 0) { const double f = SR / (t - prev), c = 1200.0 * std::log2(f / 220.0); m += c; m2 += c * c; cnt++; } prev = t; }
                m /= cnt; sd[mode] = std::sqrt(std::max(0.0, m2 / cnt - m * m));
            }
            printf("vibrato std: Transparent %.1f cents, Artificial %.1f cents\n", sd[0], sd[1]); CK(sd[1] < sd[0] * 0.6, "Artificial suppresses vibrato more than Transparent"); CK(sd[0] > 8.0, "Transparent keeps natural vibrato");
        }
        FxVocalStrip f; clean(f); f.setExt(X_PITCH_ON, 1); f.setExt(X_PAMT, 0.f); V in = sine(SR * 2, 228.f, 0.3f), a, b; run(f, in, a, b);
        CK(std::fabs(freqZc(a, SR, SR * 2) - 228.0) < 2.0, "amount 0: pitch unchanged");
        FxVocalStrip g; clean(g); g.setExt(X_PITCH_ON, 1); g.setExt(X_SCALE, 1); g.setExt(X_ROOT, 0); g.setExt(X_RETUNE, 1.f); g.setExt(X_PAMT, 1.f);   // C major: 233 Гц (A#3) -> A3 или B3? ближайшая в ладу
        V in2 = sine(SR * 3, 311.f, 0.3f), c, d; run(g, in2, c, d); const double f2 = freqZc(c, SR * 2, SR * 3); printf("C major: 311 -> %.1f Hz\n", f2);
        CK(std::fabs(f2 - 293.66) < 4.0 || std::fabs(f2 - 329.63) < 4.0, "scale quantizer lands on a scale note");
        FxVocalStrip s; clean(s); s.setExt(X_PITCH_ON, 1); V ns = noise(SR * 2, 0.3f), x, y; run(s, ns, x, y); CK(finite(x), "noise through pitch finite");
        CK(PitchCorrector::maskOf(1) == 0xAB5 && PitchCorrector::maskOf(2) == 0x5AD, "scale masks");
    }
    // ------------------------------------------------------------------ компрессор
    {
        FxVocalStrip f; clean(f); f.setExt(X_COMP_ON, 1); f.setExt(X_DAMT, 0.9f); f.setExt(X_MAKEUP, 0.f); f.setExt(X_ATT, 1.f); f.setExt(X_REL, 100.f);
        V loud = sine(SR * 2, 400.f, 0.7f), a, b; run(f, loud, a, b);
        const double gr = db(rms(loud, SR, SR * 2) / rms(a, SR, SR * 2)); printf("comp GR %.1f dB (meter %.1f)\n", gr, f.getExt(M_GR));
        CK(gr > 6.0, "compressor reduces loud signal"); CK(f.getExt(M_GR) > 3.f, "GR meter"); CK(finite(a), "comp finite");
        FxVocalStrip g; clean(g); g.setExt(X_COMP_ON, 1); g.setExt(X_DAMT, 0.9f); g.setExt(X_MAKEUP, 0.f); V quiet = sine(SR * 2, 400.f, 0.01f), c, d; run(g, quiet, c, d);
        CK(std::fabs(db(rms(c, SR, SR * 2) / rms(quiet, SR, SR * 2))) < 1.0, "quiet signal below threshold untouched");
        FxVocalStrip t; clean(t); t.setExt(X_COMP_ON, 1); t.setExt(X_CHAR, 1); t.setExt(X_VOICE, 1); t.setExt(X_DAMT, 0.9f); t.setExt(X_MAKEUP, 0.f); V e3, e4; run(t, loud, e3, e4);
        CK(db(rms(loud, SR, SR * 2) / rms(e3, SR, SR * 2)) > gr - 0.5, "Trap is at least as strong as Natural");
    }
    // ------------------------------------------------------------------ де-эссер
    {
        auto lvl = [&](float hz, float amt) { FxVocalStrip f; clean(f); f.setExt(X_DEESS, amt); f.setExt(X_DEESS_HZ, 7000); V in = sine(SR * 2, hz, 0.3f), a, b; run(f, in, a, b); return db(rms(a, SR, SR * 2) / rms(in, SR, SR * 2)); };
        const double s8 = lvl(7000.f, 1.f), s8off = lvl(7000.f, 0.f), lo = lvl(200.f, 1.f); printf("de-ess 7k: %.1f dB (off %.1f), 200 Hz %.2f dB\n", s8, s8off, lo);
        CK(s8 < s8off - 4.0, "de-esser attenuates sibilance band"); CK(std::fabs(lo) < 0.5, "de-esser leaves low band");
    }
    // ------------------------------------------------------------------ тон
    {
        auto gain = [&](int profile, float body, float focus, float air, float hz) { FxVocalStrip f; clean(f); f.setExt(X_TONE_ON, 1); f.setExt(X_PROFILE, (float)profile); f.setExt(X_BODY, body); f.setExt(X_FOCUS, focus); f.setExt(X_AIR, air);
            V in = sine(SR, hz, 0.2f), a, b; run(f, in, a, b); return db(rms(a, SR / 2, SR) / rms(in, SR / 2, SR)); };
        const double body = gain(0, 1, 0, 0, 200), focus = gain(0, 0, 1, 0, 2800), air = gain(0, 0, 0, 1, 14000), airV = gain(1, 0, 0, 1, 12000), bodyV = gain(1, 1, 0, 0, 80);
        printf("tone Modern body %.1f focus %.1f air %.1f | Vintage air %.1f body %.1f\n", body, focus, air, airV, bodyV);
        CK(body > 3.5 && body < 6.0, "Modern Body +"); CK(focus > 3.5 && focus < 5.5, "Modern Focus +"); CK(air > 3.5, "Modern Air +"); CK(airV > 2.5, "Vintage Air +"); CK(bodyV > 3.0, "Vintage Body shelf +");
        CK(gain(0, -1, 0, 0, 200) < -3.5, "Body -");
    }
    // ------------------------------------------------------------------ Smooth (De-Boom)
    {
        V in = sine(SR * 3, 320.f, 0.25f); V nz = noise(SR * 3, 0.05f); for (size_t i = 0; i < in.size(); i++) in[i] += nz[i];
        auto run1 = [&](int mode) { FxVocalStrip f; clean(f); f.setExt(X_SMOOTH, (float)mode); f.setExt(X_SMOOTH_AMT, 1.f); V a, b; run(f, in, a, b); return std::make_pair(rms(a, SR * 2, SR * 3), finite(a)); };
        auto off = run1(0), boom = run1(1), harsh = run1(2); printf("smooth: off %.4f boom %.4f harsh %.4f\n", off.first, boom.first, harsh.first);
        CK(boom.first < off.first * 0.85, "De-Boom suppresses 320 Hz resonance"); CK(std::fabs(harsh.first - off.first) < off.first * 0.1, "De-Harsh leaves low resonance"); CK(boom.second && harsh.second, "smooth finite");
    }
    // ------------------------------------------------------------------ Delay (Tempo Sync 1/8 @ 120 BPM = 12000 сэмплов) и Free
    {
        for (int free = 0; free < 2; free++) {
            FxVocalStrip f; clean(f); f.setExt(X_DLY_LEVEL, 1.f); f.setExt(X_DLY_FB, 0.f); f.setExt(X_DLY_WIDTH, 0.f); f.setExt(X_DLY_PP, 0);
            if (!free) { f.setExt(X_DLY_SYNC, 1); f.setExt(X_DLY_DIV, 1); } else { f.setExt(X_DLY_SYNC, 0); f.setExt(X_DLY_MS, 100.f); }
            V in(SR, 0.f); in[100] = 0.5f; V a, b; run(f, in, a, b, 120.0);
            size_t pk = 0; float pv = 0; for (size_t i = 1000; i < a.size(); i++) if (std::fabs(a[i]) > pv) { pv = std::fabs(a[i]); pk = i; }
            const size_t want = 100 + (free ? 4800 : 12000); printf("delay %s: echo at %zu (want %zu) amp %.3f\n", free ? "free 100ms" : "sync 1/8", pk, want, pv);
            CK(pk + 3 >= want && pk <= want + 3, free ? "free delay time" : "sync delay time"); CK(pv > 0.15f, "echo level");
        }
        // 1/4, 1/16 при 90 BPM
        FxVocalStrip f; clean(f); f.setExt(X_DLY_LEVEL, 1.f); f.setExt(X_DLY_FB, 0.f); f.setExt(X_DLY_SYNC, 1); f.setExt(X_DLY_DIV, 3); V in(SR, 0.f); in[50] = 0.5f; V a, b; run(f, in, a, b, 90.0);
        size_t pk = 0; float pv = 0; for (size_t i = 1000; i < a.size(); i++) if (std::fabs(a[i]) > pv) { pv = std::fabs(a[i]); pk = i; }
        CK(pk + 3 >= 50 + 8000 && pk <= 50 + 8000 + 3, "sync 1/16 @ 90 BPM = 8000 samples");
        // ping-pong: первое эхо слева, второе справа
        FxVocalStrip p; clean(p); p.setExt(X_DLY_LEVEL, 1.f); p.setExt(X_DLY_FB, 0.6f); p.setExt(X_DLY_WIDTH, 1.f); p.setExt(X_DLY_PP, 1); p.setExt(X_DLY_SYNC, 0); p.setExt(X_DLY_MS, 100.f);
        V imp(SR, 0.f); imp[100] = 0.5f; V l, r; run(p, imp, l, r);
        double e1L = 0, e1R = 0, e2L = 0, e2R = 0; for (int i = -20; i < 20; i++) { e1L += std::fabs(l[100 + 4800 + i]); e1R += std::fabs(r[100 + 4800 + i]); e2L += std::fabs(l[100 + 9600 + i]); e2R += std::fabs(r[100 + 9600 + i]); }
        printf("ping-pong: 1st L %.3f R %.3f | 2nd L %.3f R %.3f\n", e1L, e1R, e2L, e2R); CK(e1L > e1R * 1.5, "ping-pong 1st echo left"); CK(e2R > e2L * 1.5, "ping-pong 2nd echo right");
    }
    // ------------------------------------------------------------------ Reverb: Plate / Spring, Delay -> Reverb
    {
        for (int type = 0; type < 2; type++) {
            FxVocalStrip f; clean(f); f.setExt(X_REV_TYPE, (float)type); f.setExt(X_REV_SEND, 0.8f); f.setExt(X_REV_DECAY, 0.7f); f.setExt(X_REV_DAMP, 0.4f);
            V in(SR * 5, 0.f); for (int i = 0; i < 200; i++) in[i] = 0.3f * std::sin(i * 0.4f); V a, b; run(f, in, a, b);
            const double e1 = rms(a, SR / 4, SR / 2), e2 = rms(a, SR * 4, SR * 5), er = rms(b, SR / 4, SR / 2);
            printf("reverb %s: tail %.1f dB, late %.1f dB, R %.1f dB\n", type ? "spring" : "plate", db(e1), db(e2), db(er));
            CK(db(e1) > -80.0, "reverb tail present"); CK(e2 < e1, "reverb decays"); CK(finite(a), "reverb finite"); CK(rms(a, 5000, SR / 4) > 0.0, "reverb produces output");
        }
        auto tail = [&](float d2r) { FxVocalStrip f; clean(f); f.setExt(X_DLY_LEVEL, 0.5f); f.setExt(X_DLY_FB, 0.f); f.setExt(X_DLY_SYNC, 0); f.setExt(X_DLY_MS, 100.f); f.setExt(X_DLY_REV, d2r); f.setExt(X_REV_SEND, 0.f);
            f.setExt(X_REV_DECAY, 0.8f); f.setExt(X_REV_DAMP, 0.3f); V in(SR * 2, 0.f); in[10] = 0.5f; for (int i = 11; i < 400; i++) in[i] = 0.3f * std::sin(i * 0.3f); V a, b; run(f, in, a, b); return rms(a, SR / 2, SR * 3 / 2); };
        const double t0 = tail(0.f), t1 = tail(1.f); printf("delay->reverb tail: %.2e vs %.2e\n", t0, t1); CK(t1 > t0 * 3.0, "Delay -> Reverb feeds reverb");
        CK(t0 < 1e-6, "no reverb tail when send = 0 and d2r = 0");
    }
    // ------------------------------------------------------------------ Doubler / Unison / Tube / Exciter
    {
        for (int m = 1; m <= 2; m++) { FxVocalStrip f; clean(f); f.setExt(X_MOD, (float)m); f.setExt(X_MOD_AMT, 1.f); V in = sine(SR * 2, 330.f, 0.3f), a, b; run(f, in, a, b);
            CK(finite(a), "modulator finite"); double d = 0; for (size_t i = SR; i < a.size(); i++) d += std::fabs(a[i] - b[i]); CK(d > 1.0, m == 1 ? "doubler is stereo" : "unison is stereo"); }
        FxVocalStrip t; clean(t); t.setExt(X_TUBE, 0.8f); V in = sine(SR, 200.f, 0.4f), a, b; run(t, in, a, b);
        // вторая гармоника: корреляция с sin(2wt)/cos
        double c2 = 0, c1 = 0; for (size_t i = SR / 2; i < SR; i++) { c2 += a[i] * std::cos(TWO_PI_F * 400.f * (float)i / SR); c1 += a[i] * std::sin(TWO_PI_F * 200.f * (float)i / SR); }
        printf("tube: 2nd %.3f 1st %.3f\n", std::fabs(c2) / (SR / 2), c1 / (SR / 2)); CK(std::fabs(c2) / (SR / 2) > 0.003, "tube adds 2nd harmonic"); CK(finite(a), "tube finite");
        FxVocalStrip x; clean(x); x.setExt(X_EXC, 1.f); x.setExt(X_EXC_HZ, 3000.f); V in2 = sine(SR, 4000.f, 0.2f), c, d; run(x, in2, c, d); CK(finite(c), "exciter finite");
        double h = 0; for (size_t i = SR / 2; i < SR; i++) h += c[i] * std::sin(TWO_PI_F * 8000.f * (float)i / SR); CK(std::fabs(h) / (SR / 2) > 0.001, "exciter adds 2nd harmonic of 4 kHz");
    }
    // ------------------------------------------------------------------ всё включено: устойчивость, отсутствие аллокаций, производительность
    {
        FxVocalStrip f; f.setExt(X_PITCH_ON, 1); f.setExt(X_PMODE, 1); f.setExt(X_RETUNE, 1.f); f.setExt(X_DAMT, 1.f); f.setExt(X_CHAR, 1); f.setExt(X_DEESS, 1.f); f.setExt(X_SMOOTH, 1); f.setExt(X_SMOOTH_AMT, 1.f);
        f.setExt(X_EXC, 1.f); f.setExt(X_TUBE, 1.f); f.setExt(X_MOD, 2); f.setExt(X_MOD_AMT, 1.f); f.setExt(X_DLY_LEVEL, 1.f); f.setExt(X_DLY_FB, 0.92f); f.setExt(X_DLY_PP, 1); f.setExt(X_DLY_SYNC, 1); f.setExt(X_DLY_DIV, 4);
        f.setExt(X_DLY_REV, 1.f); f.setExt(X_REV_SEND, 1.f); f.setExt(X_REV_TYPE, 1); f.setExt(X_REV_DECAY, 1.f); f.setExt(X_BODY, 1); f.setExt(X_FOCUS, 1); f.setExt(X_AIR, 1); f.setExt(X_RAP, 1); f.setExt(X_AUTOSET, 1.f);
        V in(SR * 10); { V s = sine(SR * 10, 190.f, 0.4f), n = noise(SR * 10, 0.2f); for (size_t i = 0; i < in.size(); i++) in[i] = (i / SR) % 2 == 0 ? s[i] + n[i] * 0.3f : n[i]; }
        V a = in, b = in; g_allocs = 0; double beat = 0; double sec = 0;
        for (size_t o = 0; o < in.size(); o += 128) {
            int n = (int)std::min<size_t>(128, in.size() - o); FxCtx c; c.bpm = 128.0; c.beat = beat; beat += n * 128.0 / 60.0 / SR;
            g_count = true; auto t0 = std::chrono::steady_clock::now(); f.process(a.data() + o, b.data() + o, n, c); auto t1 = std::chrono::steady_clock::now(); g_count = false;
            sec += std::chrono::duration<double>(t1 - t0).count();
        }
        printf("full chain: 10 s audio in %.2f s (x%.1f realtime), allocs in process %ld\n", sec, 10.0 / sec, (long)g_allocs);
        CK(finite(a) && finite(b), "full chain finite and bounded"); CK(sec < 10.0, "full chain faster than realtime");
        CK((long)g_allocs == 0, "no allocations in process()");
    }
    printf(fails ? "VOCAL STRIP: %d FAILURES\n" : "VOCAL STRIP OK\n", fails);
    return fails ? 1 : 0;
}
