// StepSeq.h - Step Sequencer клип (MIDI-клип, в котором ноты порождаются сеткой шагов).
// Каждая дорожка-линия (lane) = одна высота ноты со своим числом шагов (1..128), скоростью, направлением и свингом;
// линии с разной длиной дают полиритмию. У шага: вкл, velocity, смещение по времени, длина, повторы (ratchet), шанс (Chance).
// Генерация нот - чистая функция collect(): без выделения памяти, безопасна для аудио-потока, одинаково работает для игры и для экспорта.
#pragma once
#include <cstdint>
#include <cmath>
#include <algorithm>

namespace stq {

constexpr int MAX_LANES = 16, MAX_STEPS = 128, N_RATES = 6;
constexpr float RATE_BEATS[N_RATES] = {1.f, 0.5f, 1.f / 3.f, 0.25f, 1.f / 6.f, 0.125f};   // 1/4, 1/8, 1/8T, 1/16, 1/16T, 1/32
enum Dir { FWD = 0, BACK, PINGPONG, RANDOM };

struct Cell { uint8_t on = 0, vel = 100, chance = 100, rep = 1, len = 100; int8_t off = 0; };   // len: % шага (5..200), off: % шага (-50..+50)
struct Lane { uint8_t pitch = 60, steps = 16, dir = FWD, rate = 3, mute = 0; int8_t swing = 0; Cell c[MAX_STEPS]; };   // swing: 0..50 % шага для нечётных шагов
struct Seq { uint8_t nLanes = 0; Lane lane[MAX_LANES]; };

// поля для Engine::seqSet / OP_SEQ_SET
enum StepField { F_ON = 0, F_VEL, F_OFF, F_LEN, F_REP, F_CHANCE };
enum LaneField { L_PITCH = 0, L_STEPS, L_DIR, L_RATE, L_SWING, L_MUTE, L_CLEAR, L_ADD, L_DEL };
constexpr int LANE_ONLY = 255;   // «номер шага» для параметров линии

inline uint32_t hash3(uint32_t a, uint32_t b, uint32_t c) {
    uint32_t h = a * 2654435761u ^ (b + 0x9E3779B9u) * 2246822519u ^ (c + 0x85EBCA6Bu) * 3266489917u;
    h ^= h >> 15; h *= 2246822519u; h ^= h >> 13; h *= 3266489917u; h ^= h >> 16; return h;
}

// какой шаг рисунка играется в «глобальном» шаге k (k считается от начала клипа)
inline int patternIndex(const Lane& L, long long k, int laneNo, uint32_t seed) {
    const int n = std::max(1, std::min<int>(L.steps, MAX_STEPS));
    switch (L.dir) {
        case BACK: return n - 1 - (int)(k % n);
        case PINGPONG: { if (n == 1) return 0; const int per = 2 * n - 2; const int m = (int)(k % per); return m < n ? m : per - m; }
        case RANDOM: return (int)(hash3((uint32_t)k, (uint32_t)laneNo, seed) % (uint32_t)n);
        default: return (int)(k % n);
    }
}

// Обходит все ноты, чьё начало лежит в [s0, s1) (в долях от начала клипа), и вызывает emit(pitch, vel, start, end).
// rnd() - равномерное случайное в [0,1) для Chance. len - длина клипа: ноты не стартуют за её пределами.
template <class Rnd, class Emit>
inline void collect(const Seq& S, double s0, double s1, double len, uint32_t seed, Rnd&& rnd, Emit&& emit) {
    for (int li = 0; li < S.nLanes && li < MAX_LANES; li++) {
        const Lane& L = S.lane[li]; if (L.mute) continue;
        const double sb = RATE_BEATS[std::min<int>(L.rate, N_RATES - 1)];
        long long k0 = (long long)std::floor(s0 / sb) - 2; if (k0 < 0) k0 = 0;
        const long long k1 = (long long)std::ceil(s1 / sb) + 1;
        for (long long k = k0; k <= k1; k++) {
            const int idx = patternIndex(L, k, li, seed);
            const Cell& C = L.c[idx]; if (!C.on) continue;
            const double swing = (k & 1) ? (double)L.swing * 0.01 * sb : 0.0;
            const double t0 = (double)k * sb + swing + (double)C.off * 0.01 * sb;
            const int rep = std::max<int>(1, std::min<int>(C.rep, 8));
            for (int j = 0; j < rep; j++) {
                const double t = t0 + (double)j * sb / rep;
                if (t < s0 || t >= s1 || t >= len || t < 0.0) continue;
                if (C.chance < 100 && rnd() * 100.f >= (float)C.chance) continue;
                const double gate = std::max(0.02, (double)C.len * 0.01 * sb / rep);
                emit((int)L.pitch, (int)C.vel, t, std::min(len, t + gate));
            }
        }
    }
}

// ---- преобразования MIDI <-> Step Sequencer
// ноты (start, len, pitch, vel по 4 float) -> секвенсор: до 16 самых используемых высот, шаг подбирается так, чтобы клип поместился в 128 шагов
inline void fromNotes(const float* d, int count, double clipLen, Seq& out) {
    out = Seq();
    int cnt[128] = {0};
    for (int i = 0; i < count; i++) { const int p = (int)d[i * 4 + 2]; if (p >= 0 && p < 128) cnt[p]++; }
    int pitches[MAX_LANES]; int n = 0;
    for (int pass = 0; pass < MAX_LANES; pass++) {
        int best = -1; for (int p = 0; p < 128; p++) if (cnt[p] > 0 && (best < 0 || cnt[p] > cnt[best])) best = p;
        if (best < 0) break; pitches[n++] = best; cnt[best] = 0;
    }
    std::sort(pitches, pitches + n);
    int rate = 3; double sb = RATE_BEATS[rate];
    while (clipLen / sb > MAX_STEPS && rate > 0) { rate--; sb = RATE_BEATS[rate]; }
    const int steps = std::max(1, std::min<int>(MAX_STEPS, (int)std::lround(clipLen / sb)));
    out.nLanes = (uint8_t)n;
    for (int li = 0; li < n; li++) { Lane& L = out.lane[li]; L.pitch = (uint8_t)pitches[li]; L.steps = (uint8_t)steps; L.rate = (uint8_t)rate; }
    for (int i = 0; i < count; i++) {
        const int p = (int)d[i * 4 + 2]; int li = -1; for (int q = 0; q < n; q++) if (pitches[q] == p) li = q;
        if (li < 0) continue;
        const double st = d[i * 4]; long long k = std::llround(st / sb); if (k < 0 || k >= steps) continue;
        Cell& C = out.lane[li].c[k]; if (C.on) continue;
        C.on = 1; C.vel = (uint8_t)std::max(1, std::min(127, (int)d[i * 4 + 3]));
        C.off = (int8_t)std::max(-50.0, std::min(50.0, (st - (double)k * sb) / sb * 100.0));
        C.len = (uint8_t)std::max(5.0, std::min(200.0, (double)d[i * 4 + 1] / sb * 100.0));
    }
}

// секвенсор -> ноты на длину клипа (Chance не применяется: все шаги с шансом > 0 попадают в MIDI). Возвращает число нот (не больше cap).
inline int toNotes(const Seq& S, double clipLen, float* out, int cap) {
    int n = 0;
    collect(S, 0.0, clipLen, clipLen, 1u, []() { return 0.f; }, [&](int p, int v, double t, double e) {
        if (n < cap) { out[n * 4] = (float)t; out[n * 4 + 1] = (float)(e - t); out[n * 4 + 2] = (float)p; out[n * 4 + 3] = (float)v; n++; }
    });
    return n;
}

// стартовый рисунок нового клипа: бочка / малый / закрытый и открытый хэт
inline void defaultSeq(Seq& S) {
    S = Seq(); S.nLanes = 4; const uint8_t pit[4] = {36, 38, 42, 46};
    for (int i = 0; i < 4; i++) { S.lane[i].pitch = pit[i]; S.lane[i].steps = 16; S.lane[i].rate = 3; }
    for (int s = 0; s < 16; s += 4) { S.lane[0].c[s].on = 1; S.lane[0].c[s].vel = 110; }
    for (int s = 4; s < 16; s += 8) { S.lane[1].c[s].on = 1; S.lane[1].c[s].vel = 105; }
    for (int s = 2; s < 16; s += 4) { S.lane[2].c[s].on = 1; S.lane[2].c[s].vel = 90; }
}

// выгрузка в плоский массив для UI: [nLanes] + на каждую линию 8 заголовочных значений + 6 значений на каждый шаг
constexpr int LANE_HDR = 8, CELL_N = 6;
inline int packedSize() { return 1 + MAX_LANES * (LANE_HDR + MAX_STEPS * CELL_N); }
inline void pack(const Seq& S, float* o) {
    o[0] = (float)S.nLanes; int p = 1;
    for (int li = 0; li < MAX_LANES; li++) {
        const Lane& L = S.lane[li];
        o[p++] = L.pitch; o[p++] = L.steps; o[p++] = L.dir; o[p++] = L.rate; o[p++] = L.swing; o[p++] = L.mute; o[p++] = 0; o[p++] = 0;
        for (int s = 0; s < MAX_STEPS; s++) { const Cell& C = L.c[s]; o[p++] = C.on; o[p++] = C.vel; o[p++] = C.off; o[p++] = C.len; o[p++] = C.rep; o[p++] = C.chance; }
    }
}
inline void unpack(const float* o, Seq& S) {
    S = Seq(); S.nLanes = (uint8_t)std::max(0, std::min<int>(MAX_LANES, (int)o[0])); int p = 1;
    for (int li = 0; li < MAX_LANES; li++) {
        Lane& L = S.lane[li];
        L.pitch = (uint8_t)std::max(0.f, std::min(127.f, o[p++])); L.steps = (uint8_t)std::max(1.f, std::min<float>(MAX_STEPS, o[p++]));
        L.dir = (uint8_t)std::max(0.f, std::min(3.f, o[p++])); L.rate = (uint8_t)std::max(0.f, std::min<float>(N_RATES - 1, o[p++]));
        L.swing = (int8_t)std::max(0.f, std::min(50.f, o[p++])); L.mute = o[p++] > 0.5f ? 1 : 0; p += 2;
        for (int s = 0; s < MAX_STEPS; s++) {
            Cell& C = L.c[s]; C.on = o[p++] > 0.5f ? 1 : 0; C.vel = (uint8_t)std::max(1.f, std::min(127.f, o[p++])); C.off = (int8_t)std::max(-50.f, std::min(50.f, o[p++]));
            C.len = (uint8_t)std::max(5.f, std::min(200.f, o[p++])); C.rep = (uint8_t)std::max(1.f, std::min(8.f, o[p++])); C.chance = (uint8_t)std::max(0.f, std::min(100.f, o[p++]));
        }
    }
}

// изменение одного поля (шаг или линия) - вызывается в аудио-потоке из OP_SEQ_SET; f - значение; packed: lane | step<<5 | field<<13
inline void apply(Seq& S, int packed, float f) {
    const int li = packed & 31, st = (packed >> 5) & 255, fld = (packed >> 13) & 31;
    if (st == LANE_ONLY) {
        if (fld == L_ADD) { if (S.nLanes < MAX_LANES) { Lane& L = S.lane[S.nLanes]; L = Lane(); L.pitch = (uint8_t)std::max(0.f, std::min(127.f, f)); S.nLanes++; } return; }
        if (li >= S.nLanes) return;
        Lane& L = S.lane[li]; const int iv = (int)std::lround(f);
        switch (fld) {
            case L_PITCH: L.pitch = (uint8_t)std::max(0, std::min(127, iv)); break;
            case L_STEPS: L.steps = (uint8_t)std::max(1, std::min(MAX_STEPS, iv)); break;
            case L_DIR: L.dir = (uint8_t)std::max(0, std::min(3, iv)); break;
            case L_RATE: L.rate = (uint8_t)std::max(0, std::min(N_RATES - 1, iv)); break;
            case L_SWING: L.swing = (int8_t)std::max(0, std::min(50, iv)); break;
            case L_MUTE: L.mute = f > 0.5f ? 1 : 0; break;
            case L_CLEAR: for (int s = 0; s < MAX_STEPS; s++) L.c[s] = Cell(); break;
            case L_DEL: { for (int q = li; q + 1 < S.nLanes; q++) S.lane[q] = S.lane[q + 1]; S.lane[S.nLanes - 1] = Lane(); S.nLanes--; break; }
        }
        return;
    }
    if (li >= S.nLanes || st >= MAX_STEPS) return;
    Cell& C = S.lane[li].c[st]; const int iv = (int)std::lround(f);
    switch (fld) {
        case F_ON: C.on = f > 0.5f ? 1 : 0; break;
        case F_VEL: C.vel = (uint8_t)std::max(1, std::min(127, iv)); break;
        case F_OFF: C.off = (int8_t)std::max(-50, std::min(50, iv)); break;
        case F_LEN: C.len = (uint8_t)std::max(5, std::min(200, iv)); break;
        case F_REP: C.rep = (uint8_t)std::max(1, std::min(8, iv)); break;
        case F_CHANCE: C.chance = (uint8_t)std::max(0, std::min(100, iv)); break;
    }
}

}  // namespace stq
