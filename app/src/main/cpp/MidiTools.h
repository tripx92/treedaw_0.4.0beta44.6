// MidiTools.h — генераторы и трансформации нот + Swing/Groove (оригинальный код TreeDAW).
// Генераторы/трансформации работают в UI-потоке (std::vector допустим); groove* — чистые функции, безопасные для аудиопотока.
#pragma once
#include <vector>
#include <algorithm>
#include <cmath>
#include <cstdint>
namespace mdaw { namespace mt {

struct Note { float s, l, p, v; };
enum Op { OP_RHYTHM = 1, OP_SEED = 2, OP_EUCLID = 3, OP_ARP = 10, OP_STRUM = 11, OP_HUMAN = 12, OP_CONNECT = 13, OP_ORN = 14, OP_SPLIT = 15, OP_GROOVE = 16 };

struct Rng { uint32_t x; explicit Rng(uint32_t sd) : x(sd * 2654435761u + 0x9E3779B9u) { if (!x) x = 1; for (int i = 0; i < 4; i++) next(); }
    uint32_t next() { x ^= x << 13; x ^= x >> 17; x ^= x << 5; return x; }
    float f() { return (next() >> 8) * (1.f / 16777216.f); }
    float bi() { return f() * 2.f - 1.f; } };

// ---- Groove -------------------------------------------------------------------------------------------------
constexpr int GROOVE_N = 8;
inline const char* grooveName(int i) { static const char* n[GROOVE_N] = { "Straight", "Swing 8th", "Swing 16th", "Shuffle", "Laid Back", "Push", "Tight Hats", "Drunk" }; return n[(i < 0 || i >= GROOVE_N) ? 0 : i]; }
// смещение (в 16-х шагах) и усиление скорости для 16-шагового индекса k
inline void grooveStep(int gi, int k, float& off, float& gain) {
    off = 0.f; gain = 1.f; k &= 15; const int q = k & 3;
    switch (gi) {
        case 1: if (q == 2) off = 0.667f; gain = (q == 0) ? 1.f : 0.88f; break;
        case 2: if (k & 1) { off = 0.333f; gain = 0.85f; } break;
        case 3: if (q >= 2) off = 0.667f; { static const float g[4] = { 1.f, 0.8f, 0.95f, 0.8f }; gain = g[q]; } break;
        case 4: off = (k == 4 || k == 12) ? 0.3f : (q == 0 ? 0.05f : 0.15f); break;
        case 5: if (q == 1 || q == 3) off = -0.15f; if (q == 3) gain = 1.05f; break;
        case 6: if (k & 1) { off = -0.05f; gain = 0.7f; } else if (q == 2) gain = 0.9f; break;
        case 7: { uint32_t h = (uint32_t)(k + 1) * 2246822519u; h ^= h >> 15; h *= 2654435761u; h ^= h >> 13;
                  off = ((h & 1023) / 1023.f * 2.f - 1.f) * 0.3f; gain = 0.8f + ((h >> 10) & 1023) / 1023.f * 0.3f; break; }
        default: break;
    }
}
// Новое время начала ноты (доли), vmul — множитель скорости. Ноты вне 1/16-сетки (допуск 0.07 доли) не трогаются.
inline double grooveStart(double start, float swingPct, int gi, float gAmt, float& vmul) {
    vmul = 1.f; if (start < 0) return start;
    const int k = (int)std::lround(start / 0.25); if (std::fabs(start - k * 0.25) > 0.07) return start;
    double sh = 0; const int kk = k & 15;
    if (swingPct > 50.f) { const double d = (std::min(75.f, swingPct) - 50.f) / 100.0; if ((kk & 3) == 2) sh += d; else if (kk & 1) sh += d * 0.5; }
    if (gAmt > 0.f && gi > 0) { float o, g; grooveStep(gi, kk, o, g); sh += gAmt * o * 0.25; vmul = 1.f + gAmt * (g - 1.f); }
    return std::max(0.0, start + sh);
}

// ---- вспомогательное ---------------------------------------------------------------------------------------
inline bool inKey(int p, int mask) { return (mask >> (((p % 12) + 12) % 12)) & 1; }
inline int scaleStep(int p, int dir, int mask) { int q = p; for (int i = 0; i < 13; i++) { q += dir; if (q < 0 || q > 127) return p; if (inKey(q, mask) || mask == 0) return q; } return p + dir; }
inline int snapKey(int p, int mask) { if (inKey(p, mask) || mask == 0) return p; for (int d = 1; d < 7; d++) { if (p + d <= 127 && inKey(p + d, mask)) return p + d; if (p - d >= 0 && inKey(p - d, mask)) return p - d; } return p; }
inline float cl(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }
inline Note mk(float s, float l, int p, float v) { return Note{ s, std::max(0.03125f, l), (float)std::min(127, std::max(0, p)), cl(v, 1.f, 127.f) }; }
// группы аккордов: ноты с почти одинаковым стартом
inline std::vector<std::vector<Note>> groups(std::vector<Note> in) {
    std::sort(in.begin(), in.end(), [](const Note& a, const Note& b) { return a.s < b.s || (a.s == b.s && a.p < b.p); });
    std::vector<std::vector<Note>> g;
    for (const Note& n : in) { if (!g.empty() && n.s - g.back().front().s < 0.03f) g.back().push_back(n); else g.push_back({ n }); }
    for (auto& v : g) std::sort(v.begin(), v.end(), [](const Note& a, const Note& b) { return a.p < b.p; });
    return g;
}

// ---- генераторы ---------------------------------------------------------------------------------------------
// prm: 0 шаг(доли) 1 плотность 2 seed 3 высота 4 громкость
inline std::vector<Note> genRhythm(const float* prm, float clipLen) {
    std::vector<Note> o; const float st = std::max(0.0625f, prm[0]); Rng r((uint32_t)prm[2]);
    const int n = (int)std::floor(clipLen / st + 1e-4f); const float dens = cl(prm[1], 0.f, 1.f);
    for (int i = 0; i < n; i++) {
        const float pos = i * st; const bool down = std::fmod(pos, 1.f) < 1e-4f, bar = std::fmod(pos, 4.f) < 1e-4f;
        const float pr = bar ? 1.f : (down ? 0.5f + 0.5f * dens : dens * 0.8f);
        if (r.f() < pr) o.push_back(mk(pos, st * 0.8f, (int)prm[3], prm[4] * (bar ? 1.f : (down ? 0.9f : 0.72f)) * (0.9f + 0.1f * r.f())));
    }
    return o;
}
// prm: 0 шаг 1 плотность 2 seed 3 центральная высота 4 громкость 5 макс. скачок (ступеней)
inline std::vector<Note> genSeed(const float* prm, float clipLen, int mask) {
    std::vector<Note> o; const float st = std::max(0.0625f, prm[0]); Rng r((uint32_t)prm[2]);
    const int n = (int)std::floor(clipLen / st + 1e-4f); const float dens = cl(prm[1], 0.05f, 1.f); const int leap = std::max(1, (int)prm[5]);
    const int c = snapKey((int)prm[3], mask), lo = c - 9, hi = c + 14; int p = c;
    int i = 0;
    while (i < n) {
        if (r.f() > dens && i > 0) { i++; continue; }
        const int steps = (int)(r.f() * (leap + 1)) - (leap / 2 > 0 ? leap / 2 : 0); const int dir = steps >= 0 ? 1 : -1;
        for (int k = 0, m = std::abs(steps); k < m; k++) p = scaleStep(p, dir, mask);
        if (p > hi) p = scaleStep(p, -1, mask) - 0; if (p < lo) p = scaleStep(p, 1, mask);
        if (p > hi || p < lo) p = c;
        int hold = 1; while (i + hold < n && r.f() < 0.25f && hold < 3) hold++;
        o.push_back(mk(i * st, hold * st * 0.9f, p, prm[4] * (0.8f + 0.2f * r.f()) * ((i % (int)std::max(1.f, 1.f / st) == 0) ? 1.f : 0.85f)));
        i += hold;
    }
    return o;
}
// prm: 0 шагов 1 импульсов 2 сдвиг 3 длина шага (доли) 4 высота 5 громкость
inline std::vector<bool> euclid(int steps, int pulses, int rot) {
    steps = std::max(1, std::min(64, steps)); pulses = std::max(0, std::min(steps, pulses));
    std::vector<bool> v(steps, false); if (pulses == 0) return v;
    for (int i = 0; i < steps; i++) v[i] = ((i * pulses) % steps) < pulses;   // равномерное распределение (Bjorklund-эквивалент по остаткам)
    std::vector<bool> w(steps); for (int i = 0; i < steps; i++) w[((i + rot) % steps + steps) % steps] = v[i];
    return w;
}
inline std::vector<Note> genEuclid(const float* prm, float clipLen) {
    std::vector<Note> o; const int steps = std::max(1, (int)prm[0]); const std::vector<bool> e = euclid(steps, (int)prm[1], (int)prm[2]);
    const float st = std::max(0.0625f, prm[3]);
    for (int i = 0; (i + 0) * st < clipLen - 1e-4f; i++) if (e[i % steps]) o.push_back(mk(i * st, st * 0.8f, (int)prm[4], prm[5]));
    return o;
}

// ---- трансформации ------------------------------------------------------------------------------------------
// prm: 0 режим (0 вверх,1 вниз,2 вверх-вниз,3 случайно) 1 шаг 2 гейт(0..1) 3 seed 4 октавы(1..3)
inline std::vector<Note> arpeggiate(const std::vector<Note>& in, const float* prm) {
    std::vector<Note> o; const int mode = (int)prm[0]; const float st = std::max(0.0625f, prm[1]), gate = cl(prm[2], 0.1f, 1.f); const int oct = std::max(1, std::min(3, (int)prm[4]));
    Rng r((uint32_t)prm[3]);
    for (auto& g : groups(in)) {
        std::vector<int> base; for (const Note& n : g) base.push_back((int)n.p);
        std::vector<int> L; for (int k = 0; k < oct; k++) for (int p : base) L.push_back(p + 12 * k);
        std::vector<int> seq;
        if (mode == 1) seq.assign(L.rbegin(), L.rend()); else seq = L;
        if (mode == 2 && L.size() > 2) { for (int i = (int)L.size() - 2; i >= 1; i--) seq.push_back(L[i]); }
        float end = 0, vel = 0; for (const Note& n : g) { end = std::max(end, n.s + n.l); vel += n.v; } vel /= (float)g.size();
        const float s0 = g.front().s; const int cnt = std::max(1, (int)std::floor((end - s0) / st + 1e-4f));
        for (int i = 0; i < cnt; i++) { const int p = (mode == 3) ? L[r.next() % L.size()] : seq[i % seq.size()]; o.push_back(mk(s0 + i * st, st * gate, p, vel)); }
    }
    return o;
}
// prm: 0 смещение между нотами (доли) 1 направление (0 вверх, 1 вниз)
inline std::vector<Note> strum(const std::vector<Note>& in, const float* prm) {
    std::vector<Note> o; const float off = std::max(0.f, prm[0]);
    for (auto& g : groups(in)) {
        const int m = (int)g.size();
        for (int i = 0; i < m; i++) { Note n = g[prm[1] > 0.5f ? m - 1 - i : i]; const float d = i * off; n.s += d; n.l = std::max(0.03125f, n.l - d); o.push_back(n); }
    }
    return o;
}
// prm: 0 время (доли ±) 1 громкость (0..1 → ±50) 2 длина (доля ±) 3 вероятность смены высоты 4 seed
inline std::vector<Note> humanize(const std::vector<Note>& in, const float* prm, int mask) {
    std::vector<Note> o; Rng r((uint32_t)prm[4]);
    for (Note n : in) {
        n.s = std::max(0.f, n.s + r.bi() * prm[0]); n.v = cl(n.v + r.bi() * prm[1] * 50.f, 1.f, 127.f);
        n.l = std::max(0.03125f, n.l * (1.f + r.bi() * cl(prm[2], 0.f, 0.9f)));
        if (r.f() < prm[3]) n.p = (float)scaleStep((int)n.p, r.f() < 0.5f ? -1 : 1, mask);
        o.push_back(n);
    }
    return o;
}
// prm: 0 зазор (доли). Нота тянется до начала следующей ноты (по времени), последняя не меняется
inline std::vector<Note> connect(const std::vector<Note>& in, const float* prm) {
    std::vector<Note> o = in; std::sort(o.begin(), o.end(), [](const Note& a, const Note& b) { return a.s < b.s; });
    const float gap = std::max(0.f, prm[0]);
    for (size_t i = 0; i < o.size(); i++) { float nx = -1; for (size_t j = i + 1; j < o.size(); j++) if (o[j].s > o[i].s + 1e-4f) { nx = o[j].s; break; } if (nx > 0) o[i].l = std::max(0.03125f, nx - o[i].s - gap); }
    return o;
}
// prm: 0 тип (0 форшлаг, 1 мордент, 2 группетто)
inline std::vector<Note> ornament(const std::vector<Note>& in, const float* prm, int mask) {
    std::vector<Note> o; const int ty = (int)prm[0];
    for (const Note& n : in) {
        const int p = (int)n.p, up = scaleStep(p, 1, mask), dn = scaleStep(p, -1, mask);
        if (ty == 0) { const float gs = std::max(0.f, n.s - 0.0625f); o.push_back(mk(gs, 0.0625f, dn, n.v * 0.6f)); o.push_back(n); }
        else if (ty == 1) { const float q = n.l / 4; o.push_back(mk(n.s, q, p, n.v)); o.push_back(mk(n.s + q, q, up, n.v * 0.85f)); o.push_back(mk(n.s + 2 * q, n.l - 2 * q, p, n.v)); }
        else { const float q = n.l / 4; o.push_back(mk(n.s, q, up, n.v * 0.9f)); o.push_back(mk(n.s + q, q, p, n.v)); o.push_back(mk(n.s + 2 * q, q, dn, n.v * 0.9f)); o.push_back(mk(n.s + 3 * q, n.l - 3 * q, p, n.v)); }
    }
    return o;
}
// prm: 0 число частей (2..16)
inline std::vector<Note> chop(const std::vector<Note>& in, const float* prm) {
    std::vector<Note> o; const int N = std::max(2, std::min(16, (int)prm[0]));
    for (const Note& n : in) { const float q = n.l / N; for (int i = 0; i < N; i++) o.push_back(mk(n.s + i * q, q, (int)n.p, n.v)); }
    return o;
}
// prm: 0 swing % 1 groove idx 2 groove amount — запекание в ноты
inline std::vector<Note> bakeGroove(const std::vector<Note>& in, const float* prm) {
    std::vector<Note> o;
    for (Note n : in) { float vm; n.s = (float)grooveStart(n.s, prm[0], (int)prm[1], prm[2], vm); n.v = cl(n.v * vm, 1.f, 127.f); o.push_back(n); }
    return o;
}

// Единая точка входа. in: n×4 [start,len,pitch,vel]; out: ёмкость cap нот; возвращает число нот.
inline int run(int op, const float* in, int n, const float* prm, int mask, float clipLen, float* out, int cap) {
    std::vector<Note> src; for (int i = 0; i < n; i++) src.push_back(Note{ in[i * 4], in[i * 4 + 1], in[i * 4 + 2], in[i * 4 + 3] });
    std::vector<Note> r;
    switch (op) {
        case OP_RHYTHM: r = genRhythm(prm, clipLen); break;
        case OP_SEED: r = genSeed(prm, clipLen, mask); break;
        case OP_EUCLID: r = genEuclid(prm, clipLen); break;
        case OP_ARP: r = arpeggiate(src, prm); break;
        case OP_STRUM: r = strum(src, prm); break;
        case OP_HUMAN: r = humanize(src, prm, mask); break;
        case OP_CONNECT: r = connect(src, prm); break;
        case OP_ORN: r = ornament(src, prm, mask); break;
        case OP_SPLIT: r = chop(src, prm); break;
        case OP_GROOVE: r = bakeGroove(src, prm); break;
        default: return 0;
    }
    std::sort(r.begin(), r.end(), [](const Note& a, const Note& b) { return a.s < b.s || (a.s == b.s && a.p < b.p); });
    int m = std::min((int)r.size(), cap);
    for (int i = 0; i < m; i++) { out[i * 4] = r[i].s; out[i * 4 + 1] = r[i].l; out[i * 4 + 2] = r[i].p; out[i * 4 + 3] = r[i].v; }
    return m;
}
}}  // namespace mdaw::mt
