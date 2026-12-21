// MasterLimiter.h - мастер-лимитер с упреждением (Lookahead Brickwall) и True Peak (4x детектор).
// 8 стилей, раздельный Channel Link (Transient / Release), Unity Gain, DC-фильтр. Без выделений памяти в аудио-потоке.
// Принцип: требуемое усиление g_req[n] = ceiling / пик; минимум в скользящем окне B отсчётов, затем среднее по B (гарантирует g <= g_req для любого отсчёта),
// затем двойной релиз-фолловер (быстрый + медленный) с мгновенной атакой: усиление никогда не превышает сглаженную кривую -> потолок не нарушается.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>

namespace mlim {

#ifdef TRANSPARENT
#undef TRANSPARENT
#endif
enum Style { TRANSPARENT = 0, PUNCHY, DYNAMIC, ALLROUND, AGGRESSIVE, MODERN, BUS, SAFE, N_STYLES };

struct StyleDef { float relScale, fastShare, boxScale, fastRel, sat; };
// relScale - множитель Release; fastShare - доля быстрого релиза; boxScale - множитель окна атаки; fastRel - время быстрого релиза (мс); sat - мягкая подсатурация до лимитирования
static const StyleDef STYLES[N_STYLES] = {
    {1.4f, 0.15f, 1.0f, 12.f, 0.f},    // Transparent
    {0.7f, 0.45f, 0.6f, 6.f, 0.f},     // Punchy
    {1.8f, 0.10f, 1.0f, 20.f, 0.f},    // Dynamic
    {1.0f, 0.30f, 0.8f, 10.f, 0.f},    // Allround
    {0.45f, 0.60f, 0.5f, 4.f, 0.05f},  // Aggressive
    {0.9f, 0.35f, 0.7f, 8.f, 0.02f},   // Modern
    {2.2f, 0.20f, 1.0f, 25.f, 0.f},    // Bus
    {1.2f, 0.25f, 1.5f, 15.f, 0.f},    // Safe
};

struct Params {
    float gainDb = 0.f, ceilDb = -1.f, lookMs = 2.f, attackMs = 2.f, releaseMs = 120.f, linkTr = 1.f, linkRel = 1.f;
    int style = ALLROUND; bool truePeak = true, unity = false, dc = false;
};

inline float dbLin(float d) { return std::pow(10.f, d / 20.f); }

struct Limiter {
    static constexpr int RING = 2048, MASK = RING - 1, TPD = 10, MAXB = 480, FIRN = 16;
    Params p;
    float hist[2][RING] = {};                     // входной сигнал после усиления (для задержки и детектора)
    float gr[2][RING] = {};                       // greq
    float mm[2][RING] = {};                       // m[n] = минимум greq по окну B
    long long dq[2][RING] = {}; long long qh[2] = {0, 0}, qt[2] = {0, 0}; long long cnt = 0;   // монотонная очередь абсолютных индексов (минимум в окне B)
    double boxSum[2] = {0, 0};
    float ff[2] = {1, 1}, fs[2] = {1, 1};
    float ipPrev[2] = {0, 0}; float dcx[2] = {}, dcy[2] = {};
    float tpK[3][FIRN];                           // 3 фазы интерполяции 4x (сдвиги 1/4, 1/2, 3/4)
    int curB = 0;
    std::atomic<float> grMax{1.f}, inPk{0.f}, outL{0.f}, outR{0.f};   // метры блока (линейные; UI читает и обнуляет)
    float ipo[2][FIRN] = {}; int ipp[2] = {0, 0};   // история выхода для измерения True Peak

    Limiter() {
        for (int ph = 1; ph <= 3; ph++) {
            double sum = 0; double t[FIRN];
            for (int i = 0; i < FIRN; i++) {
                const double x = (i - (FIRN / 2 - 1)) - ph / 4.0;       // позиция узла относительно интерполируемой точки
                const double sinc = std::fabs(x) < 1e-9 ? 1.0 : std::sin(M_PI * x) / (M_PI * x);
                const double w = 0.42 - 0.5 * std::cos(2.0 * M_PI * (i + 0.5) / FIRN) + 0.08 * std::cos(4.0 * M_PI * (i + 0.5) / FIRN);
                t[i] = sinc * w; sum += t[i];
            }
            for (int i = 0; i < FIRN; i++) tpK[ph - 1][i] = (float)(t[i] / sum);
        }
    }
    void reset() {
        std::memset(hist, 0, sizeof hist); std::memset(gr, 0, sizeof gr); std::memset(mm, 0, sizeof mm); std::memset(dq, 0, sizeof dq);
        qh[0] = qh[1] = qt[0] = qt[1] = 0; cnt = 0; boxSum[0] = boxSum[1] = 0; ff[0] = ff[1] = fs[0] = fs[1] = 1; curB = 0;
        std::memset(dcx, 0, sizeof dcx); std::memset(dcy, 0, sizeof dcy); std::memset(ipo, 0, sizeof ipo);
        for (int i = 0; i < RING; i++) { gr[0][i] = gr[1][i] = mm[0][i] = mm[1][i] = 1.f; }
    }
    int boxLen() const {   // окно B: Lookahead, ограниченный Attack (гарантия brickwall требует окно <= упреждения)
        const float la = std::max(0.1f, std::min(10.f, p.lookMs)) * STYLES[p.style].boxScale * (p.style == SAFE ? 1.f : 1.f);
        const float at = std::max(0.1f, p.attackMs);
        return std::max(2, std::min(MAXB, (int)std::lround(std::min(la, std::max(at, 0.1f)) * 48.f)));
    }
    int latency() const { return TPD + boxLen() - 1; }

    /** Интерполированный пик между отсчётами k-1 и k по истории канала (окно FIRN отсчётов, заканчивающееся отсчётом n). */
    inline float tpInterval(int ch, long long n) const {
        float best = 0.f;
        for (int ph = 0; ph < 3; ph++) { float a = 0; for (int i = 0; i < FIRN; i++) a += tpK[ph][i] * hist[ch][(int)((n - (FIRN - 1) + i) & MASK)]; best = std::max(best, std::fabs(a)); }
        return best;
    }

    /** Обработка блока (in-place). */
    void process(float* L, float* R, int n) {
        const int B = boxLen();
        if (B != curB) { curB = B; for (int ch = 0; ch < 2; ch++) { double sm = 0; for (int k = 1; k <= B; k++) { const long long q = cnt - k; sm += q >= 0 ? mm[ch][(int)(q & MASK)] : 1.f; } boxSum[ch] = sm; } }   // смена окна: пересчёт суммы
        const StyleDef& sd = STYLES[std::max(0, std::min(N_STYLES - 1, p.style))];
        const float gain = dbLin(p.gainDb);
        const float ceilBase = dbLin(p.ceilDb);
        const float ceil = ceilBase * (p.truePeak ? 0.983f : 1.f);        // True Peak: запас 0.15 дБ на погрешность интерполяции
        const float relMs = std::max(10.f, p.releaseMs) * sd.relScale;
        const float cSlow = 1.f - std::exp(-1.f / (relMs * 0.048f)), cFast = 1.f - std::exp(-1.f / (std::max(1.f, sd.fastRel) * 0.048f));
        float* io[2] = {L, R};
        float gMaxRed = 1.f, inPeak = 0.f, oL = 0.f, oR = 0.f;
        const float hp = 1.f - 2.f * 3.14159265f * 8.f / 48000.f;
        const float invGain = p.unity && gain > 1e-6f ? 1.f / gain : 1.f;
        for (int i = 0; i < n; i++) {
            float x[2] = {io[0][i], io[1][i]};
            float greq[2];
            for (int ch = 0; ch < 2; ch++) {
                float v = x[ch];
                if (p.dc) { const float y = v - dcx[ch] + hp * dcy[ch]; dcx[ch] = v; dcy[ch] = y; v = y; }
                v *= gain;
                if (sd.sat > 0.f) { const float a = sd.sat; v = (1.f - a) * v + a * std::tanh(v); }
                hist[ch][(int)(cnt & MASK)] = v; inPeak = std::max(inPeak, std::fabs(v));
            }
            for (int ch = 0; ch < 2; ch++) {
                // пик отсчёта s = cnt - TPD с учётом интервалов (s-1,s) и (s,s+1); окно интерполятора для (s,s+1) заканчивается отсчётом s+8 <= cnt
                const long long sIdx = cnt - TPD;
                float pk = std::fabs(hist[ch][(int)(sIdx & MASK)]);
                if (p.truePeak) { const float iv = tpInterval(ch, sIdx + 8); pk = std::max(pk, std::max(iv, ipPrev[ch])); ipPrev[ch] = iv; }
                greq[ch] = pk > ceil ? ceil / pk : 1.f;
            }
            // Channel Link (Transient): 0 - независимые каналы, 1 - общее усиление
            const float mn = std::min(greq[0], greq[1]);
            for (int ch = 0; ch < 2; ch++) greq[ch] = greq[ch] + (mn - greq[ch]) * p.linkTr;
            float gOut[2], T[2];
            for (int ch = 0; ch < 2; ch++) {
                const int slot = (int)(cnt & MASK);
                gr[ch][slot] = greq[ch];
                while (qt[ch] > qh[ch] && gr[ch][(int)(dq[ch][(qt[ch] - 1) & MASK] & MASK)] >= greq[ch]) qt[ch]--;
                dq[ch][qt[ch] & MASK] = cnt; qt[ch]++;
                while (dq[ch][qh[ch] & MASK] <= cnt - B) qh[ch]++;
                const float m = gr[ch][(int)(dq[ch][qh[ch] & MASK] & MASK)];
                mm[ch][slot] = m; boxSum[ch] += m;
                const long long old = cnt - B; boxSum[ch] -= old >= 0 ? mm[ch][(int)(old & MASK)] : 1.f;   // до начала потока окно считается заполненным единицами
                if (cnt == 0 && false) boxSum[ch] = 0;
                T[ch] = (float)(boxSum[ch] / B);
                if (T[ch] > 1.f) T[ch] = 1.f;
            }
            for (int ch = 0; ch < 2; ch++) {
                // двойной релиз: мгновенная атака, восстановление к T; оба фолловера всегда <= T
                if (T[ch] < ff[ch]) ff[ch] = T[ch]; else ff[ch] = std::min(T[ch], ff[ch] + (1.f - ff[ch]) * cFast);
                if (T[ch] < fs[ch]) fs[ch] = T[ch]; else fs[ch] = std::min(T[ch], fs[ch] + (1.f - fs[ch]) * cSlow);
                gOut[ch] = sd.fastShare * ff[ch] + (1.f - sd.fastShare) * fs[ch];
            }
            // Channel Link (Release): общий минимум по каналам
            const float gm = std::min(gOut[0], gOut[1]);
            for (int ch = 0; ch < 2; ch++) gOut[ch] = gOut[ch] + (gm - gOut[ch]) * p.linkRel;
            const long long ts = cnt - TPD - (B - 1);            // отсчёт аудио, к которому относится gOut
            for (int ch = 0; ch < 2; ch++) {
                const float d = ts >= 0 ? hist[ch][(int)(ts & MASK)] : 0.f;
                float y = d * gOut[ch];
                gMaxRed = std::min(gMaxRed, gOut[ch]);
                io[ch][i] = y * invGain;
            }
            oL = std::max(oL, std::fabs(io[0][i])); oR = std::max(oR, std::fabs(io[1][i]));
            cnt++;
        }
        grMax.store(std::min(grMax.load(), gMaxRed));
        inPk.store(std::max(inPk.load(), inPeak)); outL.store(std::max(outL.load(), oL)); outR.store(std::max(outR.load(), oR));
    }
};

}  // namespace mlim
