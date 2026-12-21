// Looplet.h - живой многослойный лупер (эффект типа 24): запись входа дорожки, воспроизведение, Overdub с Feedback, Undo/Redo последнего наложения,
// Reverse, скорость 0.5x/1x/2x, Monitor, длина в тактах (привязка к сетке проекта) или свободная, экспорт петли как аудио (UI-поток).
//
// Реальное время: все буферы выделяются в конструкторе (поток UI, makeEffect). В process() нет new/malloc/мьютексов.
// Undo без копирования всего буфера: перед записью наложения старое значение каждого сэмпла сохраняется в undo-буфер (copy-on-write, штамп поколения),
// а Undo/Redo применяются лениво - обмен main<->undo происходит по мере того, как проходит указатель воспроизведения (за один круг петли).
//
// ext-параметры (OP_FX_EXT): 0 Reverse, 1 Speed (0=0.5x,1=1x,2=2x), 2 Monitor (0 Always,1 While Playing,2 Never), 3 Length (0 Free,1,2,4,8 тактов), 4 Quantize (0/1);
//   150 = команда: 1 главная кнопка (Record/Play/Overdub), 2 Stop, 3 Clear, 4 Undo, 5 Redo, 6 Play.
// чтение (getExt): 8 состояние (0 Empty,1 Record,2 Play,3 Overdub,4 Stop), 9 позиция в петле 0..1, 10 длина петли, с, 11 undo доступен, 12 redo доступен,
//   13 пик входа, 14 ожидающее состояние (-1 нет), 15 длина в тактах (0 - свободная), 32..127 - обзор формы волны (96 столбцов, пик).
#pragma once
#include <vector>
#include <cmath>
#include <cstring>
#include <algorithm>
#include <cstdint>
#include "Effects.h"

namespace mdaw {

struct FxLooplet : Effect {
    static constexpr int MAXF = 32 * SR;      // 32 с
    static constexpr int OVW = 96;
    enum State { EMPTY = 0, REC, PLAY, OVERDUB, STOP };
    enum Cmd { C_MAIN = 1, C_STOP, C_CLEAR, C_UNDO, C_REDO, C_PLAY };

    std::vector<float> bl, br, ul, ur; std::vector<uint16_t> stamp; std::vector<uint8_t> swp;
    int state = EMPTY, pending = -1, loopLen = 0, recPos = 0, barsFrames = 0, targetFrames = 0;
    double pos = 0.0; uint16_t gen = 1; bool haveLayer = false, undone = false, swapPendingAll = false;
    float odGain = 0.f, inPeak = 0.f, ovw[OVW]; float acc[OVW]; int scanPos = 0, scanBuckets = 0;
    double lastBeat = -1.0, barsWanted = 0.0; int monState = 0;

    FxLooplet() {
        type = 24; p[0] = 1.f; p[1] = 0.667f; p[2] = 0.5f; x[1] = 1.f; x[3] = 3.f; x[4] = 1.f;   // 1x, 4 такта, квантование вкл.
        bl.assign(MAXF, 0.f); br.assign(MAXF, 0.f); ul.assign(MAXF, 0.f); ur.assign(MAXF, 0.f); stamp.assign(MAXF, 0); swp.assign(MAXF, 0);
        for (int i = 0; i < OVW; i++) { ovw[i] = 0.f; acc[i] = 0.f; }
    }
    void reset() override {}   // содержимое петли переживает остановку транспорта и перестройку цепочки

    // ---- параметры
    int speedIdx() const { return std::min(2, std::max(0, (int)std::lround(x[1]))); }
    double speed() const { static const double S[3] = {0.5, 1.0, 2.0}; return S[speedIdx()]; }
    bool reversed() const { return x[0] > 0.5f; }
    int barsIdx() const { return std::min(4, std::max(0, (int)std::lround(x[3]))); }
    int barsOf() const { static const int B[5] = {0, 1, 2, 4, 8}; return B[barsIdx()]; }
    bool quant() const { return x[4] > 0.5f; }

    void setExt(int i, float val) override {
        if (i >= 0 && i < 8) { x[i] = val; return; }
        if (i == 150) command((int)std::lround(val));
    }
    float getExt(int i) const override {
        if (i >= 0 && i < 8) return x[i];
        switch (i) {
            case 8: return (float)state; case 9: return loopLen > 0 ? (float)(pos / loopLen) : 0.f; case 10: return (float)loopLen / SR;
            case 11: return loopLen > 0 && !(haveLayer && undone) ? 1.f : 0.f; case 12: return haveLayer && undone ? 1.f : 0.f;
            case 13: return inPeak; case 14: return (float)pending; case 15: return (float)barsOfLoop;
            default: break;
        }
        if (i >= 32 && i < 32 + OVW) return ovw[i - 32];
        return 0.f;
    }
    int barsOfLoop = 0;

    // ---- команды (выполняются в аудио-потоке)
    void command(int c) {
        switch (c) {
            case C_MAIN: {
                int to = EMPTY;
                switch (state) { case EMPTY: to = REC; break; case REC: to = PLAY; break; case PLAY: to = OVERDUB; break; case OVERDUB: to = PLAY; break; default: to = PLAY; break; }
                request(to); break;
            }
            case C_STOP: pending = -1; enter(STOP); break;
            case C_CLEAR: pending = -1; clearAll(); break;
            case C_PLAY: request(PLAY); break;
            case C_UNDO: undoOp(true); break;
            case C_REDO: undoOp(false); break;
            default: break;
        }
    }
    void request(int to) { if (quant() && transportRunning) pending = to; else { pending = -1; enter(to); } }
    bool transportRunning = false;

    void clearAll() {
        state = EMPTY; loopLen = 0; recPos = 0; pos = 0.0; haveLayer = false; undone = false; barsOfLoop = 0; odGain = 0.f;
        std::fill(bl.begin(), bl.end(), 0.f); std::fill(br.begin(), br.end(), 0.f);
        for (int i = 0; i < OVW; i++) { ovw[i] = 0.f; acc[i] = 0.f; } scanPos = 0;
    }
    void finishSwaps() {   // если предыдущий Undo/Redo ещё не дошёл до всех сэмплов - добиваем синхронно (редкий случай)
        if (!swapPendingAll) return;
        const bool wantOld = undone;
        for (int i = 0; i < loopLen; i++) if (stamp[i] == gen && (swp[i] != 0) != wantOld) { std::swap(bl[i], ul[i]); std::swap(br[i], ur[i]); swp[i] = wantOld ? 1 : 0; }
        swapPendingAll = false;
    }
    void enter(int to) {
        if (to == state) return;
        if (to == REC) {
            clearAll(); state = REC; recPos = 0; pos = 0.0;
            const int b = barsOf(); targetFrames = b > 0 ? std::min(MAXF, (int)std::lround(b * 4.0 * 60.0 / std::max(20.0, bpmNow) * SR)) : 0; barsOfLoop = b;
            return;
        }
        if (state == REC) {   // конец записи базового слоя
            if (recPos < 256) { clearAll(); return; }
            loopLen = recPos; const int f = std::min(64, loopLen / 4);   // короткие фейды на стыке петли
            for (int i = 0; i < f; i++) { const float g = (float)i / f; bl[i] *= g; br[i] *= g; bl[loopLen - 1 - i] *= g; br[loopLen - 1 - i] *= g; }
            if (barsOfLoop == 0 && bpmNow > 0.0) { const double fb = 4.0 * 60.0 / bpmNow * SR; const double nb = loopLen / fb; if (std::fabs(nb - std::round(nb)) < 0.02 && nb >= 1.0) barsOfLoop = (int)std::lround(nb); }
            pos = 0.0; haveLayer = false; undone = false; scanPos = 0;
        }
        if (to == OVERDUB) { if (loopLen <= 0) return; finishSwaps(); if (++gen == 0) { std::fill(stamp.begin(), stamp.end(), 0); gen = 1; } haveLayer = true; undone = false; }
        if (to == PLAY && state == STOP) pos = reversed() ? std::max(0, loopLen - 1) : 0.0;
        if ((to == PLAY || to == OVERDUB) && loopLen <= 0) return;
        state = to;
    }
    void undoOp(bool undo) {
        if (state == REC) { pending = -1; clearAll(); return; }
        if (undo) {
            if (haveLayer && !undone) { undone = true; swapPendingAll = true; }
            else if (!haveLayer && loopLen > 0) { clearAll(); }   // нет слоёв поверх базы: Undo удаляет базовую запись
        } else if (haveLayer && undone) { undone = false; swapPendingAll = true; }
        if (state == OVERDUB) state = PLAY;
    }
    double bpmNow = 120.0;

    // ---- аудио
    inline void touch(int i) {   // сохранить старое значение перед правкой и применить отложенный Undo/Redo
        if (stamp[i] != gen) { ul[i] = bl[i]; ur[i] = br[i]; stamp[i] = gen; swp[i] = 0; }
    }
    inline void lazySwap(int i) {
        if (swapPendingAll && stamp[i] == gen && ((swp[i] != 0) != undone)) { std::swap(bl[i], ul[i]); std::swap(br[i], ur[i]); swp[i] = undone ? 1 : 0; }
    }

    void process(float* l, float* r, int n, const FxCtx& c) override {
        bpmNow = c.bpm > 1.0 ? c.bpm : 120.0;
        const double inc = bpmNow / 60.0 / SR; transportRunning = lastBeat >= 0.0 && std::fabs(c.beat - lastBeat) > 1e-9; lastBeat = c.beat;
        int boundary = -1;   // индекс сэмпла в блоке, где начинается такт (для квантованной смены состояния)
        if (pending >= 0) {
            if (!transportRunning) { enter(pending); pending = -1; }
            else { const double fr = c.beat / 4.0 - std::floor(c.beat / 4.0 + 1e-9); boundary = fr < 1e-6 ? 0 : (int)std::ceil((1.0 - fr) * 4.0 / inc - 1e-6); if (boundary >= n) boundary = -1; }
        }
        const int mon = std::min(2, std::max(0, (int)std::lround(x[2])));
        const float g = std::pow(10.f, (v(1) * 36.f - 24.f) / 20.f), fb = v(0), mix = v(2);
        const float dryA = std::min(1.f, 2.f * (1.f - mix)), wetA = std::min(1.f, 2.f * mix);
        const double sp = speed() * (reversed() ? -1.0 : 1.0);
        float pk = 0.f;
        for (int i = 0; i < n; i++) {
            if (i == boundary) { enter(pending); pending = -1; }
            const float inL = l[i] * g, inR = r[i] * g; pk = std::max(pk, std::max(std::fabs(inL), std::fabs(inR)));
            float oL = 0.f, oR = 0.f;
            if (state == REC) {
                if (recPos < MAXF) { bl[recPos] = inL; br[recPos] = inR; recPos++; }
                if ((targetFrames > 0 && recPos >= targetFrames) || recPos >= MAXF) enter(PLAY);   // авто-завершение по длине в тактах
            } else if ((state == PLAY || state == OVERDUB) && loopLen > 0) {
                const int i0 = (int)pos; const int ia = std::min(loopLen - 1, std::max(0, i0)); const int ib = (ia + 1) % loopLen; const float fr = (float)(pos - std::floor(pos));
                lazySwap(ia); lazySwap(ib);
                oL = bl[ia] + (bl[ib] - bl[ia]) * fr; oR = br[ia] + (br[ib] - br[ia]) * fr;
                const double prev = pos, npu = pos + sp; double np = npu;
                while (np >= loopLen) np -= loopLen; while (np < 0.0) np += loopLen;
                if (state == OVERDUB || odGain > 1e-4f) {
                    odGain += ((state == OVERDUB ? 1.f : 0.f) - odGain) * 0.02f;
                    auto wr = [&](long long j) { int q = (int)(((j % loopLen) + loopLen) % loopLen); lazySwap(q); touch(q); bl[q] = bl[q] * fb + inL * odGain; br[q] = br[q] * fb + inR * odGain; };
                    const long long f0 = (long long)std::floor(prev), f1 = (long long)std::floor(npu);   // целые ячейки, которые пересёк указатель
                    if (sp > 0) { for (long long j = f0 + 1; j <= f1 && j <= f0 + 4; j++) wr(j); }
                    else { for (long long j = f0 - 1; j >= f1 && j >= f0 - 4; j--) wr(j); }
                }
                pos = np;
            }
            if (state == STOP || state == EMPTY) { oL = oR = 0.f; }
            const bool monOn = mon == 0 || (mon == 1 && (state == REC || state == PLAY || state == OVERDUB));
            const float dl = monOn ? l[i] : 0.f, dr = monOn ? r[i] : 0.f;
            l[i] = dl * dryA + oL * wetA; r[i] = dr * dryA + oR * wetA;
        }
        inPeak = pk;
        scanOverview(n);
        meter = state == EMPTY ? 0.f : 1.f;
    }
    void scanOverview(int n) {   // обзор формы волны: сканируем часть петли за блок, публикуем после полного круга
        const int len = state == REC ? recPos : loopLen;
        if (len <= 0) { if (ovw[0] != 0.f || ovw[OVW / 2] != 0.f) for (int i = 0; i < OVW; i++) ovw[i] = 0.f; return; }
        const int chunk = std::max(4096, n * 32);
        for (int k = 0; k < chunk && scanPos < len; k++, scanPos++) { const int b = (int)((int64_t)scanPos * OVW / len); const float a = std::max(std::fabs(bl[scanPos]), std::fabs(br[scanPos])); if (a > acc[b]) acc[b] = a; }
        if (scanPos >= len) { for (int i = 0; i < OVW; i++) { ovw[i] = acc[i]; acc[i] = 0.f; } scanPos = 0; }
    }

    /** Копия петли (интерливленная) для экспорта в клип. Вызывается из потока UI; frames - длина; false, если петли нет. */
    bool snapshot(std::vector<float>& out, int& frames) const {
        if (loopLen <= 0 || state == REC) return false;
        frames = loopLen; out.resize((size_t)frames * 2);
        for (int i = 0; i < frames; i++) { out[(size_t)i * 2] = bl[i]; out[(size_t)i * 2 + 1] = br[i]; }
        return true;
    }
};

}  // namespace mdaw
