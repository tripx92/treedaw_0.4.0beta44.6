// Хост-тест Beats (нарезка по транзиентам): атака слайса играется 1.0x (не размывается), Envelope укорачивает слайс, →| оставляет тишину, ⇄ заполняет хвост.
#include "Engine.h"
#include <cmath>
#include <cstdio>
#include <memory>
#include <vector>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static const double PI = 3.14159265358979;
// 4 доли по 24000 кадров (120 BPM): на каждой щелчок-атака (3 мс шума, пик 0.9) + ровный тон 300 Гц 0.3 длиной 0.2 с
static std::vector<float> clip() {
    std::vector<float> c(2 * 96000, 0.f); unsigned r = 5;
    for (int b = 0; b < 4; b++) for (int i = 0; i < 9600; i++) {
        size_t k = (size_t)b * 24000 + i; double v = 0.3 * std::sin(2 * PI * 300.0 * i / 48000.0);
        if (i < 144) { r = r * 1664525u + 1013904223u; v += 0.9 * ((r >> 9) / 4194304.0 - 1.0) * (1.0 - i / 144.0); }
        c[2 * k] = c[2 * k + 1] = (float)v;
    }
    return c;
}
struct Opt { int env = 100, mode = 0; double bpm = 90.0; int wm = 2; };
static std::vector<float> run(const Opt& o, int* nTr = nullptr) {
    auto e = std::make_unique<Engine>(); e->buildDemo(); int T = 10, S = 0; std::vector<float> b(1024);
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(b.data(), 512, nullptr, 0);
    auto c = clip(); e->setClipAudio(T, S, c.data(), 96000, 2, 48000, 1.f); e->process(b.data(), 512, nullptr, 0);
    if (nTr) { float tr[64]; *nTr = e->getTransients(T, S, tr, 64); }
    e->cmd(OP_CLIP_SET, T, S, 4, (float)o.wm, 0); e->cmd(OP_CLIP_SET, T, S, 24, (float)o.env, 0); e->cmd(OP_CLIP_SET, T, S, 25, (float)o.mode, 0);
    e->cmd(OP_BPM, 0, 0, 0, (float)o.bpm, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0); e->cmd(OP_PLAY, 0, 0, 0, 0, 0); e->cmd(OP_LAUNCH, T, S, 0, 0, 0);
    std::vector<float> out; for (int i = 0; i < 380; i++) { e->process(b.data(), 512, nullptr, 0); for (int k = 0; k < 512; k++) out.push_back(b[2 * k]); }
    return out;
}
static double rms(const std::vector<float>& v, double a, double b) { size_t i0 = (size_t)(a * 48000), i1 = std::min(v.size(), (size_t)(b * 48000)); double s = 0; for (size_t i = i0; i < i1; i++) s += (double)v[i] * v[i]; return std::sqrt(s / std::max<size_t>(1, i1 - i0)); }
static double peak(const std::vector<float>& v, double a, double b) { size_t i0 = (size_t)(a * 48000), i1 = std::min(v.size(), (size_t)(b * 48000)); double m = 0; for (size_t i = i0; i < i1; i++) m = std::max(m, (double)std::fabs(v[i])); return m; }
int main() {
    int nTr = 0; Opt o; auto full = run(o, &nTr);
    CK(nTr >= 4 && nTr <= 8, "transients found for 4 clicks");
    double beat = 60.0 / 90.0;   // темп 90 BPM: слайс исходника 0.5 с, интервал между ударами 0.667 с
    for (int k = 0; k < 3; k++) {
        double t0 = k * beat;
        CK(peak(full, t0, t0 + 0.004) > 0.7, "attack of each slice is sharp (peak kept, 1.0x)");
        CK(rms(full, t0 + 0.10, t0 + 0.18) > 0.15, "tone body plays after attack");
        CK(rms(full, t0 + 0.30, t0 + 0.45) < 0.01, "source silence after the 0.2 s tone");
    }
    // Envelope: короткий слайс (10 %) - тон обрывается раньше, чем при 100
    Opt s = o; s.env = 10; auto sh = run(s);
    CK(rms(sh, 0.10, 0.18) < 0.4 * rms(full, 0.10, 0.18), "Envelope 10 shortens the slice tail");
    CK(peak(sh, 0.0, 0.004) > 0.7, "Envelope keeps the attack");
    // замедление: клип с тоном на всю долю - →| оставляет паузу, ⇄ заполняет её
    // (тон 0.2 с, поэтому используем хвост после конца слайса: 0.5..0.667 с)
    CK(rms(full, 0.52, 0.64) < 0.01, "→| : gap after the slice end is silent");
    // ровные темпы: Beats == Off (нет шва между слайсами)
    Opt eq; eq.bpm = 120.0; auto be = run(eq); Opt off; off.bpm = 120.0; off.wm = 0; auto of = run(off);
    double d = 0; for (size_t i = 3000; i < 90000; i++) d = std::max(d, (double)std::fabs(be[i] - of[i])); char m[96]; snprintf(m, sizeof m, "Beats == Off at equal tempo (diff %.4f)", d); CK(d < 0.02, m);
    // быстрее: слайсы обрываются следующей атакой без щелчков
    Opt fa; fa.bpm = 160.0; auto ff = run(fa); double j = 0; for (size_t i = 4800; i < 100000; i++) j = std::max(j, (double)std::fabs(ff[i] - ff[i - 1]));
    snprintf(m, sizeof m, "faster tempo finite, bounded steps (%.3f)", j); CK(j < 1.9 && peak(ff, 0.0, 0.01) > 0.7, m);
    for (float x : ff) if (!std::isfinite(x)) { CK(false, "finite"); break; }
    // пинг-понг: хвост слайса не пуст (при env 20 % слайс 0.1 с, дальше отражение вместо тишины)
    Opt p1 = o; p1.env = 20; p1.mode = 0; auto a1 = run(p1); Opt p2 = o; p2.env = 20; p2.mode = 1; auto a2 = run(p2);
    CK(rms(a1, 0.25, 0.40) < 0.01, "→| env 20: silent after the shortened slice");
    CK(rms(a2, 0.25, 0.40) > 0.03, "⇄ env 20: tail ping-pongs instead of silence");
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
