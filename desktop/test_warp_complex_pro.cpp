// Хост-тест Complex Pro: при сдвиге высоты +7 st спектральная огибающая (форманта) остаётся на месте, у Formants 0 - сдвигается вместе с высотой.
// Complex: атаки ударных без пред-эха (до удара тишина), без щелчков. Параметры клипа читаются через getClipInfo.
#include "Engine.h"
#include <cmath>
#include <complex>
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static const double PI = 3.14159265358979;
// гармонический тон f0 = 150 Гц с формантой около 1000 Гц (гауссиана по логарифму частоты), 2 с (ровно 300 периодов)
static std::vector<float> voice() {
    std::vector<float> c(2 * 96000); const double f0 = 150.0;
    for (int i = 0; i < 96000; i++) { double v = 0; for (int h = 1; h * f0 < 8000.0; h++) { double f = h * f0, q = std::log2(f / 1000.0); v += std::exp(-q * q / (2 * 0.45 * 0.45)) * std::sin(2 * PI * f * i / 48000.0); } c[2 * i] = c[2 * i + 1] = (float)(0.08 * v); }
    return c;
}
static std::vector<float> render(const std::vector<float>& c, int mode, float st, float formants, float env, double bpm = 120.0, double sec = 3.0) {
    auto e = std::make_unique<Engine>(); e->buildDemo(); int T = 10, S = 0; std::vector<float> b(1024);
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(b.data(), 512, nullptr, 0);
    e->setClipAudio(T, S, c.data(), (int)c.size() / 2, 2, 48000, 1.f); e->process(b.data(), 512, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, S, 4, (float)mode, 0); e->cmd(OP_CLIP_SET, T, S, 1, st, 0); e->cmd(OP_CLIP_SET, T, S, 26, formants, 0); e->cmd(OP_CLIP_SET, T, S, 27, env, 0);
    e->cmd(OP_BPM, 0, 0, 0, (float)bpm, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, S, 0, 0, 0);
    std::vector<float> out; for (int i = 0; i < (int)(sec * 48000 / 512); i++) { e->process(b.data(), 512, nullptr, 0); for (int k = 0; k < 512; k++) out.push_back(b[2 * k]); }
    return out;
}
// центр масс спектральной огибающей в диапазоне 300..4000 Гц (по логарифму частоты), ДПФ окна 0.5 с с шагом 1 Гц через Гёрцель по 1/3-октавным полосам
static double formantCentre(const std::vector<float>& v, size_t a, size_t n) {
    double num = 0, den = 0;
    for (double f = 300.0; f <= 4000.0; f *= 1.0594631) {   // полутоновая сетка
        std::complex<double> s = 0; for (size_t i = 0; i < n; i++) s += (double)v[a + i] * (0.5 - 0.5 * std::cos(2 * PI * i / n)) * std::polar(1.0, -2 * PI * f * i / 48000.0);
        double p = std::norm(s); num += p * std::log2(f); den += p;
    }
    return std::pow(2.0, num / den);
}
int main() {
    auto c = voice(); char m[160];
    auto base = render(c, 5, 0.f, 100.f, 50.f);
    double f0 = formantCentre(base, 48000, 24000); printf("base centre %.0f Hz\n", f0);
    auto keep = render(c, 6, 7.f, 100.f, 50.f), shift = render(c, 5, 7.f, 100.f, 50.f), pro0 = render(c, 6, 7.f, 0.f, 50.f);
    double fk = formantCentre(keep, 48000, 24000), fs = formantCentre(shift, 48000, 24000), f00 = formantCentre(pro0, 48000, 24000);
    printf("Complex +7: %.0f Hz | Pro Formants 100: %.0f Hz | Pro Formants 0: %.0f Hz\n", fs, fk, f00);
    snprintf(m, sizeof m, "Complex shifts the formant up with pitch (%.0f vs %.0f)", fs, f0); CK(fs > f0 * 1.25, m);
    snprintf(m, sizeof m, "Complex Pro Formants 100 keeps the formant (%.0f vs %.0f)", fk, f0); CK(fk < f0 * 1.15 && fk > f0 * 0.87, m);
    snprintf(m, sizeof m, "Complex Pro Formants 0 behaves like Complex (%.0f)", f00); CK(f00 > f0 * 1.25, m);
    // Pro без сдвига высоты: уровень сохраняется (±1.5 дБ), нет щелчков и NaN
    auto p1 = render(c, 6, 0.f, 100.f, 50.f); double r0 = 0, r1 = 0, jmp = 0, jb = 0;
    for (size_t i = 48000; i < 120000; i++) { r0 += (double)base[i] * base[i]; r1 += (double)p1[i] * p1[i]; jmp = std::max(jmp, (double)std::fabs(p1[i] - p1[i - 1])); jb = std::max(jb, (double)std::fabs(base[i] - base[i - 1])); if (!std::isfinite(p1[i])) CK(false, "finite"); }
    snprintf(m, sizeof m, "Complex Pro at 0 st keeps level (%.2f dB)", 10 * std::log10(r1 / r0)); CK(std::fabs(10 * std::log10(r1 / r0)) < 1.5, m);
    snprintf(m, sizeof m, "Complex Pro no clicks (%.3f vs %.3f)", jmp, jb); CK(jmp < jb * 1.6 + 0.02, m);
    // Complex: перед ударом нет пред-эха. Клип: тишина, на 1.0 с удар (бочка), темп 80 BPM (растяжение 1.5x)
    std::vector<float> d(2 * 96000, 0.f); for (int i = 0; i < 12000; i++) { double t = i / 48000.0; double v = 0.9 * std::sin(2 * PI * (50 + 110 * std::exp(-t * 40)) * t) * std::exp(-t * 14); d[2 * (48000 + i)] = d[2 * (48000 + i) + 1] = (float)v; }
    for (int i = 0; i < 40000; i++) { double v = 0.15 * std::sin(2 * PI * 440.0 * i / 48000.0) * (i < 20000 ? 1.0 : 0.0); d[2 * i] = d[2 * i + 1] = (float)v; }   // тихий тон до удара
    auto o = render(d, 5, 0.f, 100.f, 50.f, 80.0, 4.0);
    double hit = 0; size_t at = 0; for (size_t i = 0; i < o.size(); i++) if (std::fabs(o[i]) > 0.5) { hit = o[i]; at = i; break; }
    CK(at > 0, "Complex: the kick is present");
    double pre = 0; for (size_t i = at > 960 ? at - 960 : 0; i + 96 < at; i++) pre = std::max(pre, (double)std::fabs(o[i]));   // 20..2 мс до удара
    snprintf(m, sizeof m, "Complex: no pre-echo of the attack (level before the hit %.3f)", pre); CK(pre < 0.06, m);
    // параметры клипа читаются
    { auto e = std::make_unique<Engine>(); std::vector<float> b(1024); e->cmd(OP_TRK_CREATE, 10, TT_AUDIO, -1, 0, 0); e->process(b.data(), 512, nullptr, 0);
      e->setClipAudio(10, 0, c.data(), 96000, 2, 48000, 1.f); e->process(b.data(), 512, nullptr, 0);
      float i[32] = {}; e->getClipInfo(10, 0, i); CK(i[26] == 100.f && i[27] == 0.f && i[28] == 100.f && i[29] == 50.f, "defaults: Beats env 100, →|, Formants 100, Pro env 50");
      e->cmd(OP_CLIP_SET, 10, 0, 24, 30.f, 0); e->cmd(OP_CLIP_SET, 10, 0, 25, 1.f, 0); e->cmd(OP_CLIP_SET, 10, 0, 26, 250.f, 0); e->cmd(OP_CLIP_SET, 10, 0, 27, 20.f, 0); e->cmd(OP_CLIP_SET, 10, 0, 4, 9.f, 0); e->process(b.data(), 512, nullptr, 0);
      e->getClipInfo(10, 0, i); CK(i[26] == 30.f && i[27] == 1.f && i[28] == 100.f && i[29] == 20.f && i[8] == 6.f, "params stored and clamped (Formants 250 -> 100, warp 9 -> 6)"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
