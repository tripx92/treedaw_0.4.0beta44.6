// Harmony.h — Harmony Engine (MIDI-процессор перед инструментом), детектор аккордов/тональности, Capture MIDI.
// Оригинальный код TreeDAW. Всё, что вызывается из аудиопотока (HarmonyFx, CaptureRing::push), не выделяет память и не блокируется.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include "Theory.h"

namespace mdaw { namespace hm {

enum Ext { TRIAD = 0, SEVENTH = 1, NINTH = 2, ELEVENTH = 3 };
enum Voicing { V_CLOSE = 0, V_DROP2 = 1, V_OPEN = 2, V_BASS = 3 };
enum Mode { M_CHORD = 0, M_STRUM = 1, M_ARP = 2, M_PULSE = 3 };
enum ArpDir { A_UP = 0, A_DOWN = 1, A_UPDOWN = 2, A_RANDOM = 3 };
constexpr int MAXN = 8;

inline float rateBeats(int r) { static const float v[4] = { 0.5f, 0.25f, 1.f / 3.f, 1.f }; return v[(r < 0 || r > 3) ? 1 : r]; }   // 1/8, 1/16, 1/8T, 1/4

// ---- гамма: ступени как интервалы от тоники (для заимствованных аккордов берётся параллельный лад)
inline int borrowedScale(int sc) { return (sc == 0 || sc == 6 || sc == 7 || sc == 9 || sc == 12) ? 1 : 0; }
inline int scaleIv(int sc, bool borrow, int* iv) {
    if (borrow) sc = borrowedScale(sc);
    if (sc < 0 || sc >= theory::N_SCALES) sc = 0;
    const auto& d = theory::SCALES[sc]; for (int i = 0; i < d.n; i++) iv[i] = d.iv[i]; return d.n;
}
/** Высота ступени k (может быть больше n или отрицательной) от тоники tonic. */
inline int degPitch(const int* iv, int n, int tonic, int k) {
    int oct = k >= 0 ? k / n : -((-k + n - 1) / n); int i = k - oct * n; return tonic + oct * 12 + iv[i];
}
inline int extCount(int ext) { return 3 + std::max(0, std::min(3, ext)); }

/** Аккорд на ступени deg (0..n-1) гаммы; tonic — высота тоники. Возвращает число нот (по возрастанию, терции подряд). */
inline int chordOnDegree(int scale, bool borrow, int tonic, int deg, int ext, int* out) {
    int iv[8]; const int n = scaleIv(scale, borrow, iv); const int cnt = extCount(ext);
    for (int j = 0; j < cnt; j++) out[j] = degPitch(iv, n, tonic, deg + 2 * j);
    return cnt;
}
/** Аккорд для входящей MIDI-ноты: нота снапится вниз к ступени гаммы, аккорд строится от неё. */
inline int chordForNote(int root, int scale, bool borrow, int note, int ext, int* out) {
    int iv[8]; const int n = scaleIv(scale, borrow, iv);
    const int rel = theory::mod12(note - root); const int tonic = note - rel; int d = 0;
    for (int i = 0; i < n; i++) if (iv[i] <= rel) d = i;
    return chordOnDegree(scale, borrow, tonic, d, ext, out);
}
/** Пэд p = 0..7: ступени I..VII и VIII (= I октавой выше). */
inline int chordForPad(int root, int scale, bool borrow, int pad, int ext, int* out, int base = 48) {
    int iv[8]; const int n = scaleIv(scale, borrow, iv); const int tonic = base + theory::mod12(root); int d = pad;
    int t = tonic; if (pad >= n) { d = pad - n; t += 12; }
    return chordOnDegree(scale, borrow, t, d, ext, out);
}

// ---- голосоведение: инверсии и сдвиг по октавам, минимизирующие движение голосов относительно предыдущего аккорда
inline void sortAsc(int* p, int n) { std::sort(p, p + n); }
inline int moveCost(const int* c, int n, const int* prev, int pn) {
    int cost = 0;
    for (int i = 0; i < n; i++) { int best = 999; for (int j = 0; j < pn; j++) best = std::min(best, std::abs(c[i] - prev[j])); cost += best; }
    int mc = 0, mp = 0; for (int i = 0; i < n; i++) mc += c[i]; for (int j = 0; j < pn; j++) mp += prev[j];
    return cost * 4 + std::abs(mc * pn - mp * n) / std::max(1, n * pn) ;
}
inline void voiceLead(int* p, int n, const int* prev, int pn) {
    if (pn <= 0 || n <= 0) return;
    int base[MAXN]; for (int i = 0; i < n; i++) base[i] = p[i]; sortAsc(base, n);
    int bestC = 1 << 30, best[MAXN];
    for (int r = 0; r < n; r++) {
        int c[MAXN]; for (int i = 0; i < n; i++) c[i] = base[i];
        for (int k = 0; k < r; k++) c[k] += 12; sortAsc(c, n);
        for (int sh = -24; sh <= 24; sh += 12) {
            int d[MAXN]; for (int i = 0; i < n; i++) d[i] = c[i] + sh;
            const int cost = moveCost(d, n, prev, pn);
            if (cost < bestC) { bestC = cost; for (int i = 0; i < n; i++) best[i] = d[i]; }
        }
    }
    for (int i = 0; i < n; i++) p[i] = best[i];
}

/** Расположение. p — по возрастанию, n — число нот (может вырасти на 1 для Bass+Chord; ёмкость MAXN). */
inline void applyVoicing(int* p, int& n, int voicing) {
    sortAsc(p, n);
    switch (voicing) {
        case V_DROP2: if (n >= 3) { p[n - 2] -= 12; sortAsc(p, n); } break;
        case V_OPEN: for (int i = 1; i < n; i += 2) p[i] += 12; sortAsc(p, n); break;
        case V_BASS: if (n < MAXN) { const int root = p[0] - 12; for (int i = n; i > 0; i--) p[i] = p[i - 1]; p[0] = root; n++; } break;
        default: break;
    }
    for (int i = 0; i < n; i++) p[i] = std::max(0, std::min(127, p[i]));
}

// ---- детектор аккордов
struct ChordTy { const char* sym; int mask; };
static const ChordTy CTY[] = {
    {"", 0x091}, {"m", 0x089}, {"dim", 0x049}, {"aug", 0x111}, {"sus2", 0x085}, {"sus4", 0x0A1},
    {"7", 0x491}, {"maj7", 0x891}, {"m7", 0x489}, {"m7b5", 0x449}, {"dim7", 0x249}, {"mMaj7", 0x889},
    {"6", 0x291}, {"m6", 0x289}, {"add9", 0x095}, {"madd9", 0x08D}, {"9", 0x495}, {"maj9", 0x895}, {"m9", 0x48D}, {"7sus4", 0x4A1},
    {"11", 0x4B5}, {"m11", 0x4AD}, {"7(no5)", 0x411}, {"maj7(no5)", 0x811}, {"m7(no5)", 0x409}, {"5", 0x081},
};
static const int N_CTY = (int)(sizeof(CTY) / sizeof(CTY[0]));
struct Detected { bool ok = false; int root = 0, type = -1, bass = 0; char name[20] = {0}; };
inline int rotMask(int m, int r) { r = theory::mod12(r); return ((m >> r) | (m << (12 - r))) & 0xFFF; }
inline Detected detect(const int* pitches, int n, bool flats = false) {
    Detected d; if (n < 2) return d;
    int mask = 0, low = 999; for (int i = 0; i < n; i++) { mask |= 1 << theory::mod12(pitches[i]); low = std::min(low, pitches[i]); }
    d.bass = theory::mod12(low);
    int order[12], no = 0; order[no++] = d.bass; for (int pc = 0; pc < 12; pc++) if ((mask >> pc & 1) && pc != d.bass) order[no++] = pc;
    for (int k = 0; k < no; k++) { const int r = order[k]; const int rel = rotMask(mask, r);
        for (int t = 0; t < N_CTY; t++) if (CTY[t].mask == rel) { d.ok = true; d.root = r; d.type = t; goto found; } }
    return d;
found:
    { std::string nm = theory::pcName(d.root, flats); std::snprintf(d.name, sizeof d.name, "%s%s", nm.c_str(), CTY[d.type].sym);
      if (d.bass != d.root) { std::string b = theory::pcName(d.bass, flats); size_t l = std::strlen(d.name); std::snprintf(d.name + l, sizeof d.name - l, "/%s", b.c_str()); } }
    return d;
}
/** Тональность по гистограмме классов высот (12 значений): мажор или натуральный минор, 24 кандидата. */
inline void detectKey(const float* h, int& root, int& scale) {
    float best = -1e9f; root = 0; scale = 0;
    for (int sc = 0; sc < 2; sc++) for (int r = 0; r < 12; r++) {
        const int m = theory::scaleMask(sc, r); float s = 0.f;
        for (int pc = 0; pc < 12; pc++) s += ((m >> pc) & 1) ? h[pc] : -0.6f * h[pc];
        s += 0.9f * h[r] + 0.4f * h[theory::mod12(r + 7)] + (sc == 0 ? 0.25f * h[theory::mod12(r + 4)] : 0.25f * h[theory::mod12(r + 3)]);
        if (s > best + 1e-6f) { best = s; root = r; scale = sc; }
    }
}

// ---- Real-time процессор
struct Out { uint8_t on; uint8_t p; float v; };
struct HarmonyFx {
    // параметры
    bool on = false, vl = true, borrow = false;
    int root = 5, scale = 1, ext = 0, voicing = 0, mode = 0, arpDir = 0, rate = 1, strumMs = 40; float gate = 0.8f;
    // выход
    static constexpr int NOUT = 128, NEV = 64, NSRC = 12;
    Out out[NOUT]; int nOut = 0;
    // состояние
    struct Src { bool used = false; int id = 0, n = 0, ch[MAXN]; float vel = 0.8f; int snd[MAXN * 2]; int ns = 0; };
    struct Ev { bool used = false; double due = 0; int p = 0; uint8_t kind = 0; float v = 0; int src = -1; };
    Src src[NSRC]; Ev ev[NEV]; int cnt[128]; int prev[MAXN]; int prevN = 0;
    double clk = 0, nextStep = 0, bpmNow = 120.0; int active = -1; int arpIdx = 0; uint32_t rng = 12345u;
    int lastN = 0, last[MAXN];   // последний сыгранный аккорд (для детектора в UI)

    HarmonyFx() { std::memset(cnt, 0, sizeof cnt); }
    void emit(bool o, int p, float v) { if (nOut < NOUT) { out[nOut].on = o; out[nOut].p = (uint8_t)p; out[nOut].v = v; nOut++; } }
    void emitOn(int p, float v) { if (cnt[p]++ == 0) emit(true, p, v); else { emit(false, p, 0); emit(true, p, v); } }   // повтор той же высоты: переигрываем ноту
    void emitOff(int p) { if (cnt[p] > 0 && --cnt[p] == 0) emit(false, p, 0); }
    void sndAdd(Src& s, int p) { if (s.ns < MAXN * 2) s.snd[s.ns++] = p; }
    void sndDel(Src& s, int p) { for (int i = 0; i < s.ns; i++) if (s.snd[i] == p) { s.snd[i] = s.snd[--s.ns]; return; } }
    int findSrc(int id) { for (int i = 0; i < NSRC; i++) if (src[i].used && src[i].id == id) return i; return -1; }
    void schedule(double due, int p, int kind, int s, float v) {
        for (auto& e : ev) if (!e.used) { e.used = true; e.due = due; e.p = p; e.kind = (uint8_t)kind; e.src = s; e.v = v; return; }
        if (kind == 1) { emitOff(p); sndDel(src[s], p); }   // нет места: гасим сразу
    }
    void cancelEv(int s) { for (auto& e : ev) if (e.used && e.src == s) e.used = false; }
    bool busy() const { if (!on) return false; if (active >= 0) return true; for (const auto& e : ev) if (e.used) return true; return false; }
    double stepBeats() const { return rateBeats(rate); }

    void releaseSrc(int s) {
        Src& S = src[s]; cancelEv(s);
        for (int i = 0; i < S.ns; i++) emitOff(S.snd[i]);
        S.ns = 0; S.used = false; if (active == s) active = -1;
    }
    void allOff() { for (int s = 0; s < NSRC; s++) if (src[s].used) releaseSrc(s); for (int p = 0; p < 128; p++) while (cnt[p] > 0) emitOff(p); active = -1; for (auto& e : ev) e.used = false; }

    void fireArp(int s, double at) {
        Src& S = src[s]; const int n = S.n; if (n <= 0) return;
        for (int i = S.ns - 1; i >= 0; i--) { emitOff(S.snd[i]); S.ns--; }
        int k = 0;
        switch (arpDir) {
            case A_DOWN: k = n - 1 - (arpIdx % n); break;
            case A_UPDOWN: if (n < 2) k = 0; else { const int per = 2 * n - 2; const int q = arpIdx % per; k = q < n ? q : per - q; } break;
            case A_RANDOM: rng ^= rng << 13; rng ^= rng >> 17; rng ^= rng << 5; k = (int)(rng % (uint32_t)n); break;
            default: k = arpIdx % n; break;
        }
        arpIdx++;
        const int p = S.ch[k]; emitOn(p, S.vel); sndAdd(S, p);
        schedule(at + std::max(0.05, (double)gate) * stepBeats(), p, 1, s, 0);
    }
    void firePulse(int s, double at) {
        Src& S = src[s];
        for (int i = S.ns - 1; i >= 0; i--) { emitOff(S.snd[i]); S.ns--; }
        for (int i = 0; i < S.n; i++) { emitOn(S.ch[i], S.vel); sndAdd(S, S.ch[i]); schedule(at + std::max(0.05, (double)gate) * stepBeats(), S.ch[i], 1, s, 0); }
    }
    /** Запуск аккорда из готового набора нот. */
    void start(int id, const int* chord, int n, float vel) {
        int old = findSrc(id); if (old >= 0) releaseSrc(old);
        int s = -1; for (int i = 0; i < NSRC; i++) if (!src[i].used) { s = i; break; }
        if (s < 0) { s = 0; releaseSrc(0); }
        Src& S = src[s]; S = Src(); S.used = true; S.id = id; S.vel = vel;
        int c[MAXN]; n = std::min(n, MAXN); for (int i = 0; i < n; i++) c[i] = chord[i];
        sortAsc(c, n);
        if (vl) voiceLead(c, n, prev, prevN);
        for (int i = 0; i < n; i++) prev[i] = c[i]; prevN = n;     // голосоведение хранит close-вариант
        applyVoicing(c, n, voicing);
        S.n = n; for (int i = 0; i < n; i++) S.ch[i] = c[i];
        lastN = n; for (int i = 0; i < n; i++) last[i] = c[i];
        switch (mode) {
            case M_STRUM: {
                const double sb = (double)strumMs * 0.001 * bpmNow / 60.0;
                for (int i = 0; i < n; i++) { const int k = (arpDir == A_DOWN) ? n - 1 - i : i; const double at = clk + i * sb;
                    if (i == 0) { emitOn(c[k], vel); sndAdd(S, c[k]); } else schedule(at, c[k], 0, s, vel); }
                break; }
            case M_ARP: arpIdx = 0; active = s; fireArp(s, clk); nextStep = clk + stepBeats(); break;
            case M_PULSE: active = s; firePulse(s, clk); nextStep = clk + stepBeats(); break;
            default: for (int i = 0; i < n; i++) { emitOn(c[i], vel); sndAdd(S, c[i]); } break;
        }
    }
    void sourceOn(int note, float vel) { int c[MAXN]; const int n = chordForNote(root, scale, borrow, note, ext, c); start(note, c, n, vel); }
    void sourceOff(int note) { const int s = findSrc(note); if (s >= 0) releaseSrc(s); }
    void padOn(int pad, float vel) { int c[MAXN]; const int n = chordForPad(root, scale, borrow, pad, ext, c); start(128 + pad, c, n, vel); }
    void padOff(int pad) { const int s = findSrc(128 + pad); if (s >= 0) releaseSrc(s); }

    /** Продвинуть часы на блок; события с временем < конца блока срабатывают в начале блока (джиттер ≤ длины блока). */
    void tick(int frames, double bpm, double sr) {
        bpmNow = bpm; const double end = clk + frames * bpm / (60.0 * sr);
        for (int guard = 0; guard < 256; guard++) {
            int bi = -1; double bt = end;
            for (int i = 0; i < NEV; i++) if (ev[i].used && ev[i].due < bt) { bt = ev[i].due; bi = i; }
            const bool stepOk = active >= 0 && src[active].used && nextStep < bt && nextStep < end && (mode == M_ARP || mode == M_PULSE);
            if (stepOk) { const double at = nextStep; nextStep += stepBeats(); if (mode == M_ARP) fireArp(active, at); else firePulse(active, at); continue; }
            if (bi < 0) break;
            Ev e = ev[bi]; ev[bi].used = false;
            if (!src[e.src].used) continue;
            if (e.kind == 0) { emitOn(e.p, e.v); sndAdd(src[e.src], e.p); } else { emitOff(e.p); sndDel(src[e.src], e.p); }
        }
        clk = end;
    }
};

// ---- экспорт прогрессии в ноты клипа (UI-поток): тот же алгоритм аккордов, голосоведения и исполнения
struct ExportSpec { int root, scale, ext, voicing, mode, arpDir, rate, strumMs; bool vl, borrow; float gate, bpm; int beatsPerChord; };
/** pads[8] — номера пэдов (0..7) или -1 для пустого слота. out — по 4 float; возвращает число нот. */
inline int exportProgression(const ExportSpec& sp, const int* pads, int nSlots, float* out, int cap) {
    int cnt = 0, prev[MAXN], pn = 0; const float per = (float)std::max(1, sp.beatsPerChord);
    auto add = [&](float s, float l, int p, float v) { if (cnt < cap) { out[cnt * 4] = s; out[cnt * 4 + 1] = std::max(0.0625f, l); out[cnt * 4 + 2] = (float)p; out[cnt * 4 + 3] = v; cnt++; } };
    for (int sl = 0; sl < nSlots; sl++) {
        if (pads[sl] < 0) continue;
        int c[MAXN]; int n = chordForPad(sp.root, sp.scale, sp.borrow, pads[sl], sp.ext, c);
        sortAsc(c, n); if (sp.vl) voiceLead(c, n, prev, pn);
        for (int i = 0; i < n; i++) prev[i] = c[i]; pn = n;
        applyVoicing(c, n, sp.voicing);
        const float t0 = sl * per; const float step = rateBeats(sp.rate); const float vel = 96.f;
        switch (sp.mode) {
            case M_STRUM: { const float sb = sp.strumMs * 0.001f * sp.bpm / 60.f;
                for (int i = 0; i < n; i++) { const int k = sp.arpDir == A_DOWN ? n - 1 - i : i; add(t0 + i * sb, per - i * sb, c[k], vel); } break; }
            case M_ARP: { int idx = 0; uint32_t r = 7u; for (float t = 0; t < per - 1e-4f; t += step, idx++) { int k;
                    if (sp.arpDir == A_DOWN) k = n - 1 - (idx % n); else if (sp.arpDir == A_UPDOWN) { const int pr = n < 2 ? 1 : 2 * n - 2; const int q = idx % pr; k = q < n ? q : pr - q; }
                    else if (sp.arpDir == A_RANDOM) { r ^= r << 13; r ^= r >> 17; r ^= r << 5; k = (int)(r % (uint32_t)n); } else k = idx % n;
                    add(t0 + t, std::min(step * std::max(0.05f, sp.gate), per - t), c[k], vel); } break; }
            case M_PULSE: for (float t = 0; t < per - 1e-4f; t += step) for (int i = 0; i < n; i++) add(t0 + t, std::min(step * std::max(0.05f, sp.gate), per - t), c[i], vel); break;
            default: for (int i = 0; i < n; i++) add(t0, per, c[i], vel); break;
        }
    }
    return cnt;
}

// ---- Capture MIDI: кольцо последних 256 событий (пишет аудиопоток, читает UI-поток снимком)
struct CapEv { double sec; uint8_t trk, note, vel, on; };
struct CaptureRing {
    static constexpr int N = 256;
    CapEv ev[N]; std::atomic<uint32_t> w{0};
    void push(double sec, int trk, int note, int vel, bool on) { const uint32_t i = w.load(std::memory_order_relaxed); ev[i % N] = CapEv{ sec, (uint8_t)trk, (uint8_t)note, (uint8_t)vel, (uint8_t)on }; w.store(i + 1, std::memory_order_release); }
    /** Снимок в хронологическом порядке; повторяется, если во время копирования писал аудиопоток. */
    int snapshot(CapEv* o) const {
        for (int tries = 0; tries < 4; tries++) {
            const uint32_t a = w.load(std::memory_order_acquire); const int n = (int)std::min<uint32_t>(a, N);
            for (int i = 0; i < n; i++) o[i] = ev[(a - n + i) % N];
            const uint32_t b = w.load(std::memory_order_acquire); if (b - a < (uint32_t)(N - n) || b == a) return n;
        }
        return 0;
    }
};
/** События дорожки -> ноты клипа: старты квантуются к 1/16, первая нота = начало клипа, длина клипа округляется вверх до 2 долей / 1 / 2 / 4 / 8 / 16 тактов. */
inline int buildCapture(const CapEv* e, int n, int trk, double bpm, float* out, int cap, float& lenBeats) {
    double t0 = -1, lastSec = 0; int cnt = 0; double openAt[128]; int openVel[128]; bool open[128]; for (int i = 0; i < 128; i++) open[i] = false;
    auto q = [&](double beats) { return (float)(std::floor(beats * 4.0 + 0.5) / 4.0); };
    float endMax = 0.f;
    auto close = [&](int note, double sec) {
        const float s = q((openAt[note] - t0) * bpm / 60.0), l = std::max(0.25f, q((sec - openAt[note]) * bpm / 60.0));
        if (cnt < cap) { out[cnt * 4] = s; out[cnt * 4 + 1] = l; out[cnt * 4 + 2] = (float)note; out[cnt * 4 + 3] = (float)openVel[note]; cnt++; endMax = std::max(endMax, s + l); }
        open[note] = false;
    };
    for (int i = 0; i < n; i++) {
        if (e[i].trk != trk) continue; lastSec = e[i].sec;
        if (e[i].on) { if (t0 < 0) t0 = e[i].sec; if (open[e[i].note]) close(e[i].note, e[i].sec); open[e[i].note] = true; openAt[e[i].note] = e[i].sec; openVel[e[i].note] = std::max(1, (int)e[i].vel); }
        else if (open[e[i].note]) close(e[i].note, e[i].sec);
    }
    if (t0 < 0) { lenBeats = 0.f; return 0; }
    for (int p = 0; p < 128; p++) if (open[p]) close(p, std::max(lastSec, openAt[p] + 0.25 * 60.0 / bpm));
    static const float L[] = { 2.f, 4.f, 8.f, 16.f, 32.f, 64.f };
    lenBeats = 64.f; for (float l : L) if (endMax <= l + 1e-4f) { lenBeats = l; break; }
    int m = 0; for (int i = 0; i < cnt; i++) if (out[i * 4] < lenBeats) { if (m != i) std::memcpy(out + m * 4, out + i * 4, 4 * sizeof(float)); m++; }
    return m;
}
}}  // namespace mdaw::hm
