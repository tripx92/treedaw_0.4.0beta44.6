#pragma once
// Огибающие клипа (Clip Envelopes): до 8 кривых на клип, до 64 точек (доля, значение, натяжение сегмента) на кривую.
// Объект неизменяемый для аудио-потока: UI собирает новый ClipEnvSet и передаёт его атомарно (OP_CLIP_ENV_PUT + retire).
#include <algorithm>
#include <cmath>
#include <cstdint>
namespace cenv {
constexpr int MAX_LANES = 8, MAX_PTS = 64;
enum Target : uint8_t { T_NONE = 0, T_TRANSPOSE = 1, T_GAIN = 2, T_VOL = 3, T_PAN = 4, T_SENDA = 5, T_SENDB = 6, T_INST = 7, T_FX = 8 };
// Диапазоны значений: Transposition -48..+48 полутонов, Gain -24..+24 дБ, Vol/Pan/Send/Inst/FX - добавка -1..+1 к параметру
struct Pt { float beat, value, curve; };   // curve -1..+1: натяжение сегмента до следующей точки (0 = линия)
struct Lane {
    uint8_t target = T_NONE, slot = 0, param = 0, linked = 1, n = 0;
    float loopLen = 4.f;                   // длина петли огибающей в долях (только при linked = 0)
    Pt p[MAX_PTS];
};
struct Set { uint8_t n = 0; Lane l[MAX_LANES]; };

inline float shape(float t, float k) {
    if (k > 1e-4f) return std::pow(t, 1.f + 3.f * k);
    if (k < -1e-4f) return 1.f - std::pow(1.f - t, 1.f - 3.f * k);
    return t;
}
/** Значение кривой в точке x (доли клипа). Без аллокаций. */
inline float eval(const Lane& L, double clipBeat) {
    if (L.n == 0) return 0.f;
    double x = clipBeat;
    if (!L.linked && L.loopLen > 0.0625f) { x = std::fmod(clipBeat, (double)L.loopLen); if (x < 0) x += L.loopLen; }
    if (x <= L.p[0].beat) return L.p[0].value;
    if (x >= L.p[L.n - 1].beat) return L.p[L.n - 1].value;
    int lo = 0, hi = L.n - 1;
    while (hi - lo > 1) { int m = (lo + hi) >> 1; if (L.p[m].beat <= x) lo = m; else hi = m; }
    const Pt& a = L.p[lo]; const Pt& b = L.p[hi];
    float d = b.beat - a.beat; if (d < 1e-6f) return b.value;
    float t = (float)((x - a.beat) / d);
    return a.value + (b.value - a.value) * shape(t, a.curve);
}
/** Сумма всех кривых с заданной целью (и slot/param для Inst/FX). */
inline float sum(const Set* s, uint8_t target, double clipBeat, int slot = 0, int param = 0) {
    if (!s) return 0.f;
    float v = 0.f;
    for (int i = 0; i < s->n; i++) { const Lane& L = s->l[i]; if (L.target != target) continue;
        if ((target == T_INST || target == T_FX) && L.param != param) continue;
        if (target == T_FX && L.slot != slot) continue;
        v += eval(L, clipBeat); }
    return v;
}
inline bool has(const Set* s, uint8_t target) { if (!s) return false; for (int i = 0; i < s->n; i++) if (s->l[i].target == target && s->l[i].n) return true; return false; }
}
