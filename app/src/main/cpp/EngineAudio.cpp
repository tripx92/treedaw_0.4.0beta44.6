// EngineAudio.cpp - воспроизведение аудио-клипов (warp/гранулярный стретч), MIDI-планировщик, модуляторы, обработка трека.
#include "Engine.h"
#include "MidiTools.h"

namespace mdaw {

static inline float readH(const float* d, int frames, double pos, bool wrap, int rs, int rl) {
    int i = (int)std::floor(pos); float t = (float)(pos - i);
    auto g = [&](int k) -> float {
        if (wrap) { k = rs + (((k - rs) % rl) + rl) % rl; }
        if (k < 0 || k >= frames) return 0.f;
        return d[k];
    };
    return hermite(g(i - 1), g(i), g(i + 1), g(i + 2), t);
}

// отображение доли клипа -> доля исходника по Warp-маркерам (кусочно-линейное, вне маркеров наклон 1)
static double warpSrcBeat(const ClipCfg& c, double cb) {
    double pa = 0.0, pb = 0.0;
    for (int k = 0; k < c.nMk; k++) {
        double a = c.mk[k][0], b = c.mk[k][1];
        if (cb < a) { double d = a - pa; return d > 1e-9 ? pb + (b - pb) * (cb - pa) / d : b; }
        pa = a; pb = b;
    }
    return pb + (cb - pa);
}

// Тишина перед первым Warp-маркером: маркер сдвинут вправо от начала, а его исходная точка = Start клипа - вступление не растягивается, сэмпл стартует ровно на маркере
static inline bool warpSilentBefore(const ClipCfg& c, double cb) {
    return c.nMk > 0 && cb < c.mk[0][0] - 1e-6 && c.mk[0][1] <= (double)c.startBeat + 1e-5;
}

void Engine::renderAudio(int t, int n, float* L, float* Rr) {
    TrackRT& R = rt[t];
    int cur = -2, frames = 0, mode = 0;
    const ClipCfg* c = nullptr; SampleData* s = nullptr;
    double srcFPB = 1, rs = 0, rl = 1, pitch = 1, gain = 1, basePt = 0; int fadeN = 240; bool envNow = true;
    auto load = [&]() -> bool {
        cur = R.playing;
        if (cur < 0) return false;
        c = &clips[t][cur];
        if (c->type != 1 || !c->sample) return false;
        s = c->sample; frames = s->frames;
        srcFPB = 60.0 * SR / std::max(20.f, c->srcBpm);
        const double winStartB = std::min<double>(c->startBeat, c->loopStart);
        const double winEndB = clipEndBeat(*c);
        rs = std::min<double>(winStartB * srcFPB, std::max(0, frames - 1));
        rl = std::max(64.0, (winEndB - winStartB) * srcFPB);
        basePt = c->transpose + c->detune * 0.01; pitch = std::pow(2.0, basePt / 12.0); envNow = true;
        gain = dbToLin(c->gainDb); mode = c->warpMode;
        fadeN = std::max(1, (int)std::lround(c->fadeMs * SR / 1000.0));
        return true;
    };
    bool have = load();
    const double bpb = bpm / (60.0 * SR);
    if (R.fmtSlot >= 0 && (!have || mode != WM_COMPLEXPRO)) { fmtOwner[R.fmtSlot] = -1; R.fmtSlot = -1; }   // слот формант освобождается, когда клип перестал быть Complex Pro
    if (have && mode == WM_COMPLEXPRO && R.fmtSlot < 0) for (int q = 0; q < FMT_POOL; q++) if (fmtOwner[q] < 0) { fmtOwner[q] = t; R.fmtSlot = q; fmtPool[q]->reset(); break; }
    for (int i = 0; i < n; i++) {
        if (R.playing != cur) have = load();
        if (!have) {   // затухающий хвост (деклик)
            L[i] += R.tailL; Rr[i] += R.tailR; R.tailL *= 0.992f; R.tailR *= 0.992f;
            if (std::fabs(R.tailL) < 1e-7f) R.tailL = 0.f; if (std::fabs(R.tailR) < 1e-7f) R.tailR = 0.f;
            continue;
        }
        if (c->env && (envNow || (i & 15) == 0)) {   // Clip Envelopes: Transposition и Gain обновляются каждые 16 отсчётов, без аллокаций
            envNow = false;
            const float et = std::max(-48.f, std::min(48.f, cenv::sum(c->env, cenv::T_TRANSPOSE, R.clipBeat)));
            const float eg = std::max(-24.f, std::min(24.f, cenv::sum(c->env, cenv::T_GAIN, R.clipBeat)));
            pitch = std::pow(2.0, (basePt + et) / 12.0); gain = dbToLin(c->gainDb + eg);
        }
        const bool rev = c->reverse, mono = (s->l == s->r);
        float oL = 0.f, oR = 0.f; double step = 0.0;
        const double endB = clipEndBeat(*c);
        double ideal = rev ? (endB - R.clipBeat) * srcFPB : R.clipBeat * srcFPB;
        if (c->nMk > 0 && mode != WM_OFF) ideal = warpSrcBeat(*c, rev ? (endB - R.clipBeat) : R.clipBeat) * srcFPB;
        const bool silentIntro = mode != WM_OFF && !rev && warpSilentBefore(*c, R.clipBeat);
        if (mode == WM_OFF || mode == WM_REPITCH) {
            double pos;
            if (mode == WM_OFF) {
                if (R.rdPos < 0) R.rdPos = R.clipBeat * srcFPB;
                pos = rev ? (endB * srcFPB - R.rdPos) : R.rdPos; step = pitch;
            } else { pos = ideal; step = bpb * pitch * srcFPB; }
            oL = readH(s->l, frames, pos, false, 0, 1); oR = mono ? oL : readH(s->r, frames, pos, false, 0, 1);
            if (R.xfN > 0) {   // 5 мс кроссфейд на границе петли
                float w = (float)R.xfN / (float)std::max(1, R.xfTot);
                float aL = readH(s->l, frames, R.xfRd, false, 0, 1), aR = mono ? aL : readH(s->r, frames, R.xfRd, false, 0, 1);
                oL = oL * (1.f - w) + aL * w; oR = oR * (1.f - w) + aR * w;
                R.xfRd += rev ? -step : step; R.xfN--;
            }
            if (mode == WM_OFF) { R.rdPos += step; R.clipBeat = R.rdPos / srcFPB; }
            else R.clipBeat += bpb * pitch;
            if (R.clipBeat >= endB) { R.xfN = R.xfTot = fadeN; R.xfRd = pos + (rev ? -step : step); }
        } else {
            warp::Src S{s->l, s->r, frames, mono, rs, rl, c->tr, (int)c->nTr}; warp::State& W = R.ws; const double stp = rev ? -pitch : pitch;
            bool jumped = false;
            if (!W.haveIdeal || (!rev && ideal < W.lastIdeal - 1000.0)) { W.lastIdeal = (c->loopStart > 0.f ? ideal : std::min(ideal, rs)) - 1.0; W.haveIdeal = true; W.trIdx = 0; jumped = true; }   // старт или переход петли
            if (mode == WM_BEATS && !rev && c->nTr > 0) {   // нарезка по транзиентам: слайсы играют 1.0x от своей атаки
                W.lastIdeal = ideal; warp::beatsRender(W, S, ideal, stp, jumped, c->beatsEnv * 0.01f, c->beatsMode == 1, oL, oR);
            } else {
                const int wm = (mode == WM_BEATS) ? (int)WM_COMPLEX : mode;   // без транзиентов Beats работает как Complex
                bool atk = false; double atkPos = 0;
                if ((mode == WM_BEATS || mode == WM_COMPLEX || mode == WM_COMPLEXPRO) && !rev && c->nTr) {
                    while (W.trIdx < c->nTr && c->tr[W.trIdx] <= W.lastIdeal) W.trIdx++;
                    if (W.trIdx < c->nTr && c->tr[W.trIdx] <= ideal) { atkPos = c->tr[W.trIdx++]; atk = atkPos >= rs - 2.0 && atkPos < rs + rl; }
                }
                W.lastIdeal = ideal;
                if (atk && W.havePrev) warp::launch(W, S, wm, atkPos, stp, true, false);
                else if (!W.havePrev) warp::launch(W, S, wm, ideal, stp, false, true);
                else if (W.timer <= 0) warp::launch(W, S, wm, ideal, stp, false, false);
                warp::render(W, S, stp, oL, oR, !rev && c->nTr > 0 && (wm == WM_COMPLEX || wm == WM_COMPLEXPRO)); W.timer--;
            }
            if (mode == WM_COMPLEXPRO && R.fmtSlot >= 0) { float fl, fr; fmtPool[R.fmtSlot]->push(oL, oR, (float)pitch, c->formants * 0.01f, c->proEnv, fl, fr); oL = fl; oR = fr; }
            R.clipBeat += bpb;
        }
        if (silentIntro) { oL = 0.f; oR = 0.f; }
        oL *= (float)gain; oR *= (float)gain;
        if (!c->loop) {   // выход в конце не зацикленного клипа: короткий фейд (Fade Out)
            const double fb = (double)fadeN * bpb, rem = c->lenBeats - R.clipBeat;
            if (rem < fb) { float g = (float)std::max(0.0, rem / std::max(1e-12, fb)); oL *= g; oR *= g; }
        }
        if (R.fiG < 1.f) { oL *= R.fiG; oR *= R.fiG; R.fiG = std::min(1.f, R.fiG + 1.f / std::max(1.f, c->fadeInMs * (float)SR / 1000.f)); }
        if (c->envShape) { float e = clipEnvGain(c->envShape, c->envDepth, R.clipBeat, c->lenBeats); oL *= e; oR *= e; }
        float w = R.fadeIn;
        if (w < 1.f) { oL = oL * w + R.tailL * (1.f - w); oR = oR * w + R.tailR * (1.f - w); R.fadeIn = std::min(1.f, w + 1.f / 240.f); }
        R.tailL = oL; R.tailR = oR;
        L[i] += oL; Rr[i] += oR;
        if (R.clipBeat >= clipEndBeat(*c)) {
            have = handleWrap(t);
            R.rdPos = -1.0;
            if (have) have = load();
        }
    }
    if (have && s && s->mapped) {   // подсказка потоку предзагрузки: где сейчас плейхед (одна запись на блок)
        s->hintPos.store((long long)(R.clipBeat * srcFPB), std::memory_order_relaxed); s->hintStart.store((long long)rs, std::memory_order_relaxed);
        s->hintTick.store(streamTick.load(std::memory_order_relaxed), std::memory_order_relaxed);
    }
}

void Engine::scheduleMidi(int t, int n) {
    TrackRT& R = rt[t]; Track& T = trk[t];
    if (!T.inst || R.playing < 0) return;
    double bpb = bpm / (60.0 * SR), remain = n * bpb;
    int guard = 0;
    while (remain > 1e-12 && guard++ < 8) {
        if (R.playing < 0) return;
        ClipCfg& c = clips[t][R.playing];
        if (c.type != 2 || (!c.notes && !c.seq)) return;
        double len = clipEndBeat(c), s0 = R.clipBeat;
        if (s0 >= len - 1e-12) { if (!handleWrap(t)) return; continue; }
        double s1 = std::min(len, s0 + remain);
        const bool grooving = swingPct > 50.f || (grooveAmt > 0.f && grooveIdx > 0);
        int cnt = c.seq ? 0 : c.notes->count.load(std::memory_order_acquire);
        int tr = (int)c.transpose + (c.env ? (int)std::lround(std::max(-48.f, std::min(48.f, cenv::sum(c.env, cenv::T_TRANSPOSE, s0)))) : 0); const float vsc = std::min(4.f, std::pow(10.f, c.gainDb / 20.f));   // Gain клипа = масштаб velocity
        for (int i = 0; i < cnt; i++) {
            const NoteEv& e = c.notes->n[i];
            double es = (double)e.start; float gvm = 1.f;
            if (grooving) { es = mt::grooveStart(es, swingPct, grooveIdx, grooveAmt, gvm); es = std::min(es, len - 0.002); }
            if (es >= s0 && es < s1) {
                if (e.prob < 100 && rng.uni() * 100.f >= (float)e.prob) continue;
                int p = std::max(0, std::min(127, e.pitch + tr));
                if (R.noteHeld[p]) emitNoteOff(t, p);
                float baseVel = (float)e.vel + (e.velRange != 0 ? (rng.uni() * 2.f - 1.f) * (float)e.velRange : 0.f);
                baseVel = std::max(1.f, std::min(127.f, baseVel));
                { const float vv = std::min(1.f, baseVel / 127.f * vsc * gvm); emitNoteOn(t, p, vv); R.lastVel = vv; }
                R.noteHeld[p] = true; R.noteOff[p] = (float)std::min(len, es + e.len);
            }
        }
        if (c.seq) {   // Step Sequencer: ноты порождаются сеткой шагов (у него собственный свинг, общий Groove не применяется)
            const uint32_t seed = 0x9E3779B1u * (uint32_t)(t + 1);
            stq::collect(*c.seq, s0, s1, len, seed, [&]() { return rng.uni(); }, [&](int pit, int vel, double ts, double te) {
                const double es = ts; const int p = std::max(0, std::min(127, pit + tr));
                if (R.noteHeld[p]) emitNoteOff(t, p);
                const float vv = std::min(1.f, vel / 127.f * vsc); emitNoteOn(t, p, vv); R.lastVel = vv;
                R.noteHeld[p] = true; R.noteOff[p] = (float)std::min(len, es + (te - ts));
            });
        }
        for (int p = 0; p < 128; p++) if (R.noteHeld[p] && R.noteOff[p] <= s1 + 1e-9) { emitNoteOff(t, p); R.noteHeld[p] = false; }
        remain -= (s1 - s0); R.clipBeat = s1;
        if (s1 >= len - 1e-12) { if (!handleWrap(t)) return; }
    }
}

void Engine::updateMods(int t, int n) {
    Track& T = trk[t]; TrackRT& R = rt[t];
    bool any = false;
    for (int r = 0; r < MOD_ROUTES; r++) if (T.route[r].tgt) { any = true; break; }
    if (!any) {
        if (T.hadMods) {
            T.mVol = T.mPan = T.mSA = T.mSB = T.mCut = 0.f;
            for (auto* f : T.fx) if (f) for (int i = 0; i < 8; i++) f->m[i] = 0.f;
            if (T.inst) for (int i = 0; i < 16; i++) T.inst->m[i] = 0.f;
            for (auto& m : T.mod) m.out = 0.f;
            T.hadMods = false;
        }
        return;
    }
    T.hadMods = true;
    double dt = n / (double)SR;
    for (int s = 0; s < MOD_SLOTS; s++) {
        ModSlot& m = T.mod[s]; float out = 0.f;
        switch (m.type) {
            case 1: {
                float ph;
                if (m.sync) ph = (float)std::fmod(beat / LFO_BEATS[pick(m.rate, 8)], 1.0);
                else { m.phase += (float)(expMap(m.rate, 0.05f, 20.f) * dt); m.phase -= std::floor(m.phase); ph = m.phase; }
                if (ph < m.lastPh) { m.prevRand = m.hold; m.hold = m.rng.next(); }
                m.lastPh = ph;
                switch (m.shape) {
                    case 0: out = std::sin(TWO_PI_F * ph); break;
                    case 1: out = 1.f - 4.f * std::fabs(ph - 0.5f); break;
                    case 2: out = 2.f * ph - 1.f; break;
                    case 3: out = ph < 0.5f ? 1.f : -1.f; break;
                    case 4: out = m.hold; break;
                    default: out = m.prevRand + (m.hold - m.prevRand) * ph; break;
                }
                break;
            }
            case 2: { float ph = (float)std::fmod(beat / LFO_BEATS[pick(m.rate, 8)], 1.0); out = m.steps[(int)(ph * 8.f) & 7]; break; }
            case 3: out = std::min(1.f, R.envF * 2.f); break;
            case 4: out = m.value; break;
            case 5: out = R.lastVel; break;
            case 6: out = R.playing >= 0 ? (float)(std::fmod(R.clipBeat, (double)std::max(0.25f, clips[t][R.playing].lenBeats)) / std::max(0.25f, clips[t][R.playing].lenBeats)) : 0.f; break;
            default: out = 0.f;
        }
        m.out = out;
    }
    T.mVol = T.mPan = T.mSA = T.mSB = T.mCut = 0.f;
    for (auto* f : T.fx) if (f) for (int i = 0; i < 8; i++) f->m[i] = 0.f;
    if (T.inst) for (int i = 0; i < 16; i++) T.inst->m[i] = 0.f;
    for (int r = 0; r < MOD_ROUTES; r++) {
        const Route& ro = T.route[r]; if (!ro.tgt || ro.src >= MOD_SLOTS) continue;
        float v = T.mod[ro.src].out * ro.amount;
        switch (ro.tgt) {
            case 1: T.mVol += v; break; case 2: T.mPan += v; break; case 3: T.mSA += v; break; case 4: T.mSB += v; break;
            case 5: T.mCut += v; break;
            case 6: if (T.fx[ro.slot & 31]) T.fx[ro.slot & 31]->m[ro.param & 7] += v; break;
            case 7: if (T.inst) T.inst->m[ro.param & 15] += v; break;
        }
    }
    if (R.playing >= 0 && clips[t][R.playing].env) {   // Clip Envelopes: добавки к параметрам дорожки / инструмента / FX (как маршруты модуляции)
        const cenv::Set* E = clips[t][R.playing].env; const double cb = R.clipBeat;
        for (int i = 0; i < E->n; i++) {
            const cenv::Lane& L = E->l[i]; if (!L.n) continue;
            const float v = cenv::eval(L, cb);
            switch (L.target) {
                case cenv::T_VOL: T.mVol += v; break; case cenv::T_PAN: T.mPan += v; break;
                case cenv::T_SENDA: T.mSA += v; break; case cenv::T_SENDB: T.mSB += v; break;
                case cenv::T_INST: if (T.inst) T.inst->m[L.param & 15] += v; break;
                case cenv::T_FX: if (T.fx[L.slot & 3]) T.fx[L.slot & 3]->m[L.param & 7] += v; break;
                default: break;
            }
        }
    }
}

void Engine::processTrack(int t, int n, const float* inL, const float* inR) {
    Track& T = trk[t]; TrackRT& R = rt[t];
    float* L = tbL[t]; float* Rr = tbR[t];
    FxCtx fc{bpm, beat};
    if (T.frozen) {   // замороженная дорожка: ни инструмента, ни FX, ни чтения клипов
        std::memset(L, 0, (size_t)n * sizeof(float)); std::memset(Rr, 0, (size_t)n * sizeof(float)); R.gPrev = 0.f;
        for (int s = 0; s < FX_SLOTS; s++) fxMeter[t][s].store(0.f, std::memory_order_relaxed);
        for (int k = 0; k < 2; k++) if (scNeed[k][t]) { std::memset(scBuf[k][0][t], 0, sizeof(float) * CHUNK); std::memset(scBuf[k][1][t], 0, sizeof(float) * CHUNK); }
        if (t == scopeSource.load(std::memory_order_relaxed) && analyzerOn.load(std::memory_order_relaxed)) scopePush(nullptr, nullptr, n);
        return;
    }
    if (T.type == TT_AUDIO) {
        renderAudio(t, n, L, Rr);
        if (R.recState == 2 && T.recBuf) {
            int cap = T.recBuf->cap;
            for (int i = 0; i < n && R.recPos < cap; i++) { T.recBuf->l[R.recPos] = inL[i]; T.recBuf->r[R.recPos] = inR[i]; R.recPos++; }
            R.recBeats += n * bpm / (60.0 * SR);
            if (R.recPos >= cap) finalizeRec(t);
        }
        bool mon = T.monitor == 0 || (T.monitor == 1 && T.arm && R.playing < 0);
        if (mon) for (int i = 0; i < n; i++) { L[i] += inL[i]; Rr[i] += inR[i]; }
    } else if (T.type == TT_INST) {
        scheduleMidi(t, n);
        if (T.hx.on) { T.hx.tick(n, bpm, SR); drainHx(t); }
        if (T.inst) { T.inst->beat = playing ? beat : -1.0; T.inst->render(L, Rr, n, bpm); }
    }
    float pk = 0.f;
    for (int i = 0; i < n; i++) pk = std::max(pk, std::max(std::fabs(L[i]), std::fabs(Rr[i])));
    R.envF = pk > R.envF ? pk : R.envF * 0.93f;
    for (int s = 0; s < FX_SLOTS; s++) { if (T.fx[s] && T.fxOn[s]) {
            FxCtx fx = fc;
            if (T.fx[s]->type == 1 && T.fx[s]->x[0] >= 1.f) { int src = (int)T.fx[s]->x[0] - 1; if (src >= 0 && src < MAX_TRACKS && src != t) { int k = T.fx[s]->x[1] > 0.5f ? 1 : 0; fx.scL = scBuf[k][0][src]; fx.scR = scBuf[k][1][src]; } }
            T.fx[s]->process(L, Rr, n, fx); fxMeter[t][s].store(T.fx[s]->meter, std::memory_order_relaxed); } else fxMeter[t][s].store(0.f, std::memory_order_relaxed); }
    if (T.stripType || T.stripDrive > 0.01f) {
        float cut = expMap(clampf(T.stripCut + T.mCut, 0.f, 1.f), 20.f, 20000.f), q = 0.6f + T.stripRes * T.stripRes * 10.f;
        bool filt = T.stripType != 0; float dg = 1.f + T.stripDrive * 3.f; bool dr = T.stripDrive > 0.01f;
        if (filt) { R.stripL.set(T.stripType == 1 ? BQ_LP : BQ_HP, cut, q); R.stripR.coefs(R.stripL); }
        for (int i = 0; i < n; i++) {
            float a = L[i], b = Rr[i];
            if (dr) { a = softClip(a * dg); b = softClip(b * dg); }
            if (filt) { a = R.stripL.proc(a); b = R.stripR.proc(b); }
            L[i] = a; Rr[i] = b;
        }
    }
    {   // Track Delay: кольцо на дорожку, линейная интерполяция, сглаживание; нулевая задержка = обход
        const double msToSm = SR / 1000.0;
        float tgt = T.type == TT_GROUP ? std::max(0.f, T.delayMs) * (float)msToSm : T.delayMs * (float)msToSm + pdcM;
        if (tgt < 0.f) tgt = 0.f;
        if (tgt > (float)(DLY_N - 4)) tgt = (float)(DLY_N - 4);
        float* bl = dlyBuf.data() + (size_t)t * 2 * DLY_N; float* br = bl + DLY_N;
        if (tgt > 0.f || R.dlyCur > 0.f) {
            if (!R.dlyOn) { std::memset(bl, 0, sizeof(float) * 2 * DLY_N); R.dlyWp = 0; R.dlyCur = 0.f; R.dlyOn = true; }
            int wp = R.dlyWp; float cur = R.dlyCur;
            for (int i = 0; i < n; i++) {
                if (cur < tgt) cur = std::min(tgt, cur + 0.25f); else if (cur > tgt) cur = std::max(tgt, cur - 0.25f);
                bl[wp] = L[i]; br[wp] = Rr[i];
                int di = (int)cur; float fr = cur - (float)di;
                int i0 = wp - di; if (i0 < 0) i0 += DLY_N; int i1 = i0 - 1; if (i1 < 0) i1 += DLY_N;
                L[i] = bl[i0] + (bl[i1] - bl[i0]) * fr; Rr[i] = br[i0] + (br[i1] - br[i0]) * fr;
                if (++wp >= DLY_N) wp = 0;
            }
            R.dlyWp = wp; R.dlyCur = cur;
            if (cur <= 0.f && tgt <= 0.f) R.dlyOn = false;
        } else R.dlyOn = false;
    }
    if (scNeed[0][t]) { std::memcpy(scBuf[0][0][t], L, sizeof(float) * n); std::memcpy(scBuf[0][1][t], Rr, sizeof(float) * n); }
    if (t == capTrack && capPre) for (int i = 0; i < n; i++) { capBufL[i] = L[i]; capBufR[i] = Rr[i]; }
    float vol = faderToGain(clampf(T.vol + T.mVol, 0.f, 1.f)), pan = clampf(T.pan + T.mPan, -1.f, 1.f);
    float gl = pan > 0 ? 1.f - pan : 1.f, gr = pan < 0 ? 1.f + pan : 1.f;
    float xg = 1.f;
    if (T.xf == 0 || T.xf == 2) {
        const bool isA = (T.xf == 0);
        switch (xfCurve) {
            case 1: xg = isA ? (1.f - xfPos) : xfPos; break;
            case 2: xg = isA ? std::min(1.f, 2.f * (1.f - xfPos)) : std::min(1.f, 2.f * xfPos); break;
            case 3: xg = isA ? clampf((0.97f - xfPos) / 0.07f, 0.f, 1.f) : clampf((xfPos - 0.03f) / 0.07f, 0.f, 1.f); break;
            default: xg = isA ? std::cos(xfPos * PI_F * 0.5f) : std::sin(xfPos * PI_F * 0.5f); break;
        }
    }
    bool on = (T.active && R.audible) || (renderIgnoreMute && renderMaskOn && renderMask[t]);
    float target = on ? vol * xg : 0.f;
    float sa = clampf(T.sendA + T.mSA, 0.f, 1.f), sb = clampf(T.sendB + T.mSB, 0.f, 1.f); sa *= sa; sb *= sb;
    float* dL = T.parent >= 0 ? tbL[T.parent] : mixL; float* dR = T.parent >= 0 ? tbR[T.parent] : mixR;
    float g0 = R.gPrev, pl = 0.f, pr = 0.f;
    const bool prA = T.sendPre[0], prB = T.sendPre[1]; const float sg0 = R.sgPrev, sg1 = on ? 1.f : 0.f;
    const bool scT = analyzerOn.load(std::memory_order_relaxed) && t == scopeSource.load(std::memory_order_relaxed);
    for (int i = 0; i < n; i++) {
        float g = g0 + (target - g0) * (float)(i + 1) / (float)n;
        float sg = sg0 + (sg1 - sg0) * (float)(i + 1) / (float)n;
        float l = L[i] * g * gl, r = Rr[i] * g * gr;
        if (t == capTrack && !capPre) { capBufL[i] = l; capBufR[i] = r; }
        pl = std::max(pl, std::fabs(l)); pr = std::max(pr, std::fabs(r));
        if (scNeed[1][t]) { scBuf[1][0][t][i] = l; scBuf[1][1][t][i] = r; }
        dL[i] += l; dR[i] += r;
        if (sa > 0.0001f) { if (prA) { retL[0][i] += L[i] * sg * sa; retR[0][i] += Rr[i] * sg * sa; } else { retL[0][i] += l * sa; retR[0][i] += r * sa; } }
        if (sb > 0.0001f) { if (prB) { retL[1][i] += L[i] * sg * sb; retR[1][i] += Rr[i] * sg * sb; } else { retL[1][i] += l * sb; retR[1][i] += r * sb; } }
        if (scT) { int wq = (scopeW.load(std::memory_order_relaxed) + i) & (SCOPE_N - 1); scopeRing[0][wq] = l; scopeRing[1][wq] = r; }
    }
    if (scT) scopeW.store((scopeW.load(std::memory_order_relaxed) + n) & (SCOPE_N - 1), std::memory_order_release);
    R.sgPrev = sg1;
    R.gPrev = target;
    if (pl > mtr[t][0].load()) mtr[t][0].store(pl);
    if (pr > mtr[t][1].load()) mtr[t][1].store(pr);
}

}  // namespace mdaw
