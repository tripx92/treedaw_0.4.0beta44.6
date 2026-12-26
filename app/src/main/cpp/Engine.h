// Engine.h - сессионный движок: клипы, сцены, треки (до 128), группы, модуляторы, рендер/экспорт.
#pragma once
#include "Harmony.h"
#include "ClipEnv.h"
#include "StepSeq.h"
#include <functional>
#include <mutex>
#include <thread>
#include "DSP.h"
#include <memory>
#include "Warp.h"
#include "Formant.h"
#include "Effects.h"
#include "Stream.h"
#include "Instruments.h"
#include "Wavetable.h"
#include "Analyzer.h"
#include "MasterClipper.h"
#include "MasterLimiter.h"

namespace mdaw {

constexpr int MAX_TRACKS = 128, MAX_SCENES = 128, CHUNK = 64, FX_SLOTS = 32, MOD_SLOTS = 12, MOD_ROUTES = 24;
constexpr int MAX_NOTES = 512, SNAP_HDR = 16, SNAP_TRK = 9, SNAP_SIZE = SNAP_HDR + MAX_TRACKS * SNAP_TRK;
constexpr int REC_SECONDS = 32;
constexpr int IDLE_CHUNKS = 8 * 48000 / 64;  // ~8 с хвоста эффектов, затем дорожка спит

enum TrackType { TT_AUDIO = 0, TT_INST = 1, TT_GROUP = 2 };
enum LaunchMode { LM_TRIGGER = 0, LM_GATE = 1, LM_TOGGLE = 2, LM_REPEAT = 3 };
enum Legato { LG_OFF = 0, LG_CONTINUE = 1, LG_SYNCED = 2 };
enum WarpMode { WM_OFF = 0, WM_REPITCH = 1, WM_BEATS = 2, WM_TONES = 3, WM_TEXTURE = 4, WM_COMPLEX = 5, WM_COMPLEXPRO = 6 };
// Next/Follow Actions (объединяют Follow Actions и Next Actions)
enum Action { ACT_NONE = 0, ACT_STOP, ACT_AGAIN, ACT_PREV, ACT_NEXT, ACT_FIRST, ACT_LAST, ACT_ANY, ACT_OTHER };
enum ReleaseAct { REL_NONE = 0, REL_STOP, REL_RETURN, REL_NEXT, REL_PREV };

enum Op {
    OP_PLAY = 1, OP_STOP, OP_BPM, OP_GLOBALQ, OP_METRO,
    OP_LAUNCH = 10, OP_RELEASE, OP_STOP_TRACK, OP_STOP_ALL, OP_LAUNCH_SCENE,
    OP_TRK_SET = 20, OP_RET_SET, OP_MASTER_SET, OP_SCENE_BPM, OP_PROJECT, OP_TRK_CREATE, OP_TRK_DELETE,
    OP_CLIP_SET = 30, OP_CLIP_CLEAR, OP_CLIP_PUT,
    OP_INST_SET = 40, OP_INST_PUT, OP_NOTE_ON, OP_NOTE_OFF, OP_ALL_OFF, OP_INST_SAMPLE, OP_MIDI_REC,
    OP_FX_PUT = 50, OP_FX_SET, OP_FX_BYPASS, OP_FX_EXT,
    OP_MOD_SET = 60, OP_ROUTE_SET, OP_ROUTE_CLEAR,
    OP_REC_BUF = 70,
    OP_ARR_PUT = 80, OP_ARR_ON, OP_ARR_REC, OP_SEEK, OP_WARP_MK, OP_INST_SLICES, OP_INST_TABLE,
    OP_MASTER_FX = 120,   // a = 0 клиппер / 1 лимитер, b = индекс параметра, f1 = значение
    OP_SEC_PUT, OP_SEC_ON, OP_SEC_LAUNCH, OP_SEC_QUEUE, OP_SEC_BRANCH, OP_SEC_FILL, OP_SEC_STOP, OP_CLIP_TR, OP_CLIP_ENV_PUT, OP_ARR_BACK, OP_ARR_PUNCH,
    OP_HARM_SET = 132, OP_HARM_PAD, OP_ARR_LOOP, OP_SEQ_SET   // a = дорожка, b = параметр / пэд, c = 1 нажать / 0 отпустить (пэд), f1 = значение
};

// ---- Arrangement: размещение клипов на линейном таймлайне + кривые автоматизации
constexpr int ARR_MAX_PLACE = 1024, ARR_MAX_LANES = 128, ARR_MAX_PTS = 64;
struct ArrPlace { int track, scene; float start, len, off = 0.f; int fade = 0; };   // off: смещение внутри клипа (доли) после разреза; fade: 5-мс фейд на стыке
struct ArrPt { float beat, value; uint8_t hold = 0; };   // hold: ступенька (значение держится до следующей точки)
struct ArrLane { int track, param, n; ArrPt pts[ARR_MAX_PTS]; };   // param: 0 vol, 1 pan, 2 sendA, 3 sendB, 4 strip cutoff, 5 master volume, 6 project tempo (0..1 = 60..200 BPM), 7 track delay (0..1 = -100..+100 ms), 8/9 send A/B PRE (>=0.5)
struct Arr { int nPlace = 0, nLane = 0; ArrPlace pl[ARR_MAX_PLACE]; ArrLane lane[ARR_MAX_LANES]; };
// ---- Tree Arrangement: дерево секций (нелинейная структура композиции)
constexpr int SEC_MAX_NODES = 64, SEC_MAX_PLACE = 48;
enum SecFlag { SF_FILL = 1, SF_ONESHOT = 2 };
struct SecMacro { int track = -1; int param = 0; float value = 0.f, glideBeats = 0.f; };      // param: индекс OP_TRK_SET (0 vol, 2 sendA, 3 sendB, 10 cutoff, 11 res, 12 drive)
struct SecNode {
    uint8_t repeats = 0; float nextChance = 0.f;                                   // repeats: сколько раз сыграть секцию до решения о переходе (0 - бесконечно); nextChance: вероятность перехода
    int nMacro = 0; SecMacro macro[4];                                             // макро-переходы (glide) при входе в секцию
    bool used = false; int parent = -1, variantOf = -1; uint8_t flags = 0; float tempoScale = 1.f, len = 16.f;   // len - длина секции в долях
    int nPlace = 0; ArrPlace pl[SEC_MAX_PLACE];                                                                  // start - относительно начала секции
};
constexpr int SEC_ROW = 26 + SEC_MAX_PLACE * 4;   // floats на узел в setSections
struct SecTree { SecNode node[SEC_MAX_NODES]; };
struct ArrEv { int track, slot; float beat; };   // событие Global Record (slot -1 = стоп)

struct TrSet { int n = 0; float p[64] = {}; };
struct NoteEv { float start, len; uint8_t pitch, vel, prob = 100; int8_t velRange = 0; };
struct NoteList { std::atomic<int> count{0}; NoteEv n[MAX_NOTES]; };

struct ClipCfg {
    uint8_t type = 0;  // 0 пусто, 1 аудио, 2 MIDI
    bool loop = true, reverse = false;
    uint8_t warpMode = WM_COMPLEX, launchMode = LM_TRIGGER, legato = LG_OFF, launchQ = 255;  // 255 = глобальное
    uint8_t actA = ACT_NONE, actB = ACT_NONE, chance = 100, repeats = 1, releaseAct = REL_NONE;
    uint8_t nTr = 0; float tr[64] = {};     // позиции транзиентов исходника (кадры), для режима Beats
    uint8_t nMk = 0; float mk[16][2] = {};   // Warp-маркеры: (доля клипа, доля исходника), по возрастанию
    uint8_t beatsMode = 0;                     // Beats: 0 = →| (один проход с затуханием), 1 = ⇄ (пинг-понг хвоста)
    float beatsEnv = 100.f, proEnv = 50.f, formants = 100.f;   // Beats Envelope 0..100; Complex Pro: Envelope 0..100, Formants 0..100 %
    float lenBeats = 8.f, startBeat = 0.f, srcBpm = 120.f, gainDb = 0.f, transpose = 0.f, detune = 0.f;
    float loopEnd = 0.f;     // Loop End (доли клипа; 0 = до конца клипа): петля крутится в Loop Start .. Loop End внутри клипа
    float loopStart = 0.f;   // Loop Start (доли клипа): после конца петли воспроизведение возвращается сюда, а не в 0 (первый проход идёт с Start)
    float fadeInMs = 0.f;    // Fade In при запуске (линейный подъём громкости, 0 = выкл: атаки ударных сохраняются)
    float fadeMs = 5.f;      // короткие фейды на краях: вход при запуске, кроссфейд на стыке петли, выход в конце не зацикленного клипа
    uint8_t envShape = 0; float envDepth = 1.f;   // огибающая громкости внутри клипа (0 выкл, см. clipEnvGain)
    SampleData* sample = nullptr;
    NoteList* notes = nullptr;
    stq::Seq* seq = nullptr;     // Step Sequencer клип: MIDI-клип (type 2) с пустым NoteList и сеткой шагов вместо нот
    cenv::Set* env = nullptr;   // огибающие клипа (владеет клип; меняется только командой OP_CLIP_ENV_PUT)
};

/** Эффективный конец петли: Loop End внутри клипа при включённом Loop, иначе конец клипа. */
inline double clipEndBeat(const ClipCfg& c) {
    const double len = std::max(0.25f, c.lenBeats);
    if (c.loop && c.loopEnd > 0.f && c.type != 0) { const double ls = std::max(0.f, c.loopStart); if (c.loopEnd > ls + 0.25f && c.loopEnd < len - 1e-6) return c.loopEnd; }
    return len;
}

struct ModSlot {
    uint8_t type = 0, shape = 0, sync = 1;
    float rate = 0.5f, value = 0.5f, steps[8] = {0.f, 0.5f, 1.f, 0.5f, 0.25f, 0.75f, 0.5f, 0.1f};
    float phase = 0, out = 0, hold = 0, prevRand = 0, lastPh = 0;
    Rng rng;
};
struct Route { uint8_t src = 0, tgt = 0, slot = 0, param = 0; float amount = 0.f; };

struct Track {
    bool exists = false;
    uint8_t type = TT_AUDIO; int parent = -1, depth = 0;
    float vol = 0.85f, pan = 0.f, sendA = 0.f, sendB = 0.f;
    bool frozen = false;   // Freeze: дорожка не обрабатывается (инструмент, FX, клипы) - экономия CPU
    bool active = true, solo = false, arm = false; uint8_t xf = 1, monitor = 1, stripType = 0;
    float stripCut = 0.6f, stripRes = 0.2f, stripDrive = 0.f;
    Instrument* inst = nullptr; Effect* fx[FX_SLOTS] = {};
    bool fxOn[FX_SLOTS] = {}; Track() { for (int i = 0; i < FX_SLOTS; i++) fxOn[i] = true; for (int m = 4; m < MOD_SLOTS; m++) { mod[m].type = 4; mod[m].value = 0.f; } }
    ModSlot mod[MOD_SLOTS]; Route route[MOD_ROUTES]; bool hadMods = false;
    SampleData* recBuf = nullptr;
    float mVol = 0, mPan = 0, mSA = 0, mSB = 0, mCut = 0;
    hm::HarmonyFx hx;   // Harmony Engine: MIDI-процессор перед инструментом
    float delayMs = 0.f;               // Track Delay -100..+100 мс (минус = через PDC)
    bool sendPre[2] = {false, false};   // посыл снимается до фейдера (PRE) или после (POST)
};

struct Grain { double pos = 0; int age = 0, len = 1; bool on = false; };

struct TrackRT {
    int playing = -1, queued = -1, prev = -1;
    bool qAlt = false, qRec = false, qNow = false, held = false, altLaunched = false, audible = true;
    int loops = 0;
    double clipBeat = 0, rdPos = 0, idealPos = 0;
    warp::State ws; int fmtSlot = -1;   // fmtSlot: слот пула обработчиков формант (Complex Pro)
    float xfPos = 0, tailL = 0, tailR = 0, fadeIn = 1.f, gPrev = 0.f, fiG = 1.f;
    int xfN = 0, xfTot = 240; double xfRd = 0;
    // MIDI
    bool noteHeld[128]; float noteOff[128]; bool midiRec = false; int recIdx[128]; float lastVel = 0;
    // запись аудио
    int recState = 0, recSlot = -1, recPos = 0; double recBeats = 0, recBpm = 120;
    // DSP-состояния
    int dlyWp = 0; float dlyCur = 0.f; bool dlyOn = false; float sgPrev = 1.f;   // Track Delay / PRE-гейт
    Biquad stripL, stripR; float envF = 0, mtrL = 0, mtrR = 0;
    int idle = 0;  // чанков подряд без активности (для пропуска неактивных дорожек)
};

struct Cmd { int op, a, b, c; float f1, f2; void* ptr; };
struct Retired { int kind; void* p; };

template <typename T, int N>
struct Ring {
    T buf[N]; std::atomic<int> r{0}, w{0};
    bool push(const T& v) {
        int ww = w.load(std::memory_order_relaxed), nx = (ww + 1) % N;
        if (nx == r.load(std::memory_order_acquire)) return false;
        buf[ww] = v; w.store(nx, std::memory_order_release); return true;
    }
    bool pop(T& v) {
        int rr = r.load(std::memory_order_relaxed);
        if (rr == w.load(std::memory_order_acquire)) return false;
        v = buf[rr]; r.store((rr + 1) % N, std::memory_order_release); return true;
    }
};

struct RenderJob {
    int source = 0;          // 0 мастер, 1 трек/группа (с потомками)
    int srcTrack = 0;
    int startScene = -1;     // -1 = с текущего состояния сессии
    double beats = 16;       // длина в долях
    double tailSec = 0;
    bool preFader = false;   // для source=1: снимать до фейдера
    bool ignoreMute = false; // для source=1
    int bits = 24;           // 16 / 24 / 32f
    int sampleRate = 48000;  // частота файла экспорта: 48000 (как внутри) или 44100 (полифазный ресемплинг)
    bool dither = true, normalize = false;
    bool wrapTail = false;   // Bounce: хвост эффектов накладывается на начало петли (для зацикленных клипов)
};

class Engine {
public:
    Engine();
    ~Engine();
    // ---- реальное время ----
    void process(float* out, int frames, const float* in, int inCh);
    // ---- UI-поток ----
    void cmd(int op, int a, int b, int c, float f1, float f2, void* ptr = nullptr);
    void snapshot(float* out);
    void drainRetired();
    bool setClipAudio(int t, int s, const float* interleaved, int frames, int ch, int rate, float bars);
    bool setClipNotes(int t, int s, const float* data, int count, float lenBeats, int stride = 4);
    int getNotes(int t, int s, float* out, int cap, int stride = 4);
    // Step Sequencer клип (Live 13): UI-поток создаёт/преобразует клип, правки шагов идут командой OP_SEQ_SET
    bool seqPut(int t, int s, const float* packed, float lenBeats);   // packed: stq::pack(); nullptr = стартовый рисунок
    bool seqFromNotes(int t, int s);   // MIDI -> Step Sequencer (до 16 высот)
    bool seqToNotes(int t, int s);     // Step Sequencer -> обычные ноты
    int seqGet(int t, int s, float* out, int cap);   // 0 - клип не секвенсорный
    void seqSet(int t, int s, int packed, float v) { cmd(OP_SEQ_SET, t, s, packed, v, 0, nullptr); }
    int captureGet(int trk, float* out, int cap, float* lenBeats);
    int harmLast(int trk, int* out, int cap);   // последний аккорд Harmony Engine дорожки (для детектора в UI; чтение без блокировок)   // Capture MIDI: ноты дорожки из кольца последних 256 событий
    bool swapClips(int t, int s, int t2, int s2);   // UI-поток: меняет содержимое двух слотов местами (пустой слот тоже допустим)
    /** UI-поток: упаковка огибающих клипа в cenv::Set и атомарная передача (data: [nLanes, {target, slot, param, linked, loopLen, nPts, {beat, value, curve}*}*]). n == 0 или nLanes == 0 удаляет. */
    bool putClipEnv(int t, int s, const float* data, int n);
    bool cropClip(int t, int s);        // UI-поток: оставляет в аудиоклипе только область Start..Start+Length (данные обрезаются)
    bool duplicateLoop(int t, int s);   // UI-поток: удваивает длину клипа, содержимое (аудио или ноты) повторяется
    bool detectTransients(int t, int s, float sens = 0.5f);   // UI-поток: ищет атаки и передаёт в клип (режим Beats)
    int getTransients(int t, int s, float* out, int cap);
    bool getClipInfo(int t, int s, float* out);
    bool duplicateClip(int t, int s, int t2, int s2);
    bool getTrackCfg(int t, float* out);   // out[208]
    void getProjectCfg(float* out);        // out[64]
    void getMasterFx(float* out);          // out[48]: клиппер 0..8, лимитер 16..27
    void masterFxMeters(float* out);       // out[16]: метры клиппера и лимитера (чтение обнуляет пики)
    void captureScene(int dst);
    bool setInstrument(int t, int type);
    bool setEffect(int t, int slot, int type);
    std::atomic<int> scrubCount{0};   // сколько раз найдены NaN/Inf на выходе (эффекты сброшены)
    std::atomic<bool> analyzerOn{false};   // анализаторы считаются только пока открыта панель TEL (экономия CPU)
    void analyzerStats(float* out);                 // out[4]: momentary, short-term, integrated LUFS, true peak dBTP
    void analyzerScope(float* l, float* r, int n) { an.copy(l, r, n); }
    /** Осциллограф: источник scopeSource (-1 = Master, 0..N-1 = дорожка после FX и фейдера). */
    std::atomic<int> scopeSource{-1};
    static constexpr int SCOPE_N = 8192;
    void scopeCopy(float* l, float* r, int n) {
        int src = scopeSource.load(std::memory_order_relaxed);
        if (src < 0 || src >= MAX_TRACKS) { an.copy(l, r, n); return; }
        if (n > SCOPE_N) n = SCOPE_N; int wp = scopeW.load(std::memory_order_acquire);
        for (int i = 0; i < n; i++) { int idx = (wp - n + i) & (SCOPE_N - 1); l[i] = scopeRing[0][idx]; r[i] = scopeRing[1][idx]; }
    }
    void analyzerReset() { an.reset(); }
    /** Профайлер аудио-потока: o[0] среднее, o[1] пик блока (сбрасывается чтением), o[2] блоков >70% бюджета, o[3] размер блока. */
    void perfStats(float* o) { o[0] = cpu.load(); o[1] = cpuPeak.exchange(0.f); o[2] = (float)slowCalls.load(); o[3] = (float)lastFrames.load(); }
    void perfReset() { cpuPeak.store(0.f); slowCalls.store(0); }
    Analyzer& analyzer() { return an; }
    // Разделение клипа (t,s) на 4 стэма в клипы dst[0..3] сцены s (Drums, Bass, Vocals, Other). Тяжёлая операция: вызывать вне UI-потока.
    bool splitStems(int t, int s, const int* dst);
    int waveformRange(int t, int s, int from, int to, int bins, float* out);   // то же для диапазона кадров [from,to)
    int waveform(int t, int s, int bins, float* out);   // out[bins*2] = (min,max) по бинам; возвращает число кадров
    bool setArrangement(const float* places, int nPlaces, const float* lanes, int laneFloats);
    int pollArrEvents(float* out, int maxEv);
    uint64_t arrTakenBits() const { return arrTakenMask.load(); }
    /** Дерево секций: nodes - по SEC_ROW floats на узел: used, parent, variantOf, flags, tempoScale, len, nPlace, затем nPlace*(track,scene,start,len). */
    bool setSections(const float* data, int count);
    /** Копирует аудио клипа в interleaved-стерео буфер (UI-поток, для сохранения проекта). Возвращает число кадров. */
    int copyClipAudio(int t, int s, float* out, int capFrames);
    void getSectionState(float* out) { for (int i = 0; i < 4; i++) out[i] = secState[i].load(); }   // тройки (track, slot, beat)
    bool setInstrumentSample(int t, const float* interleaved, int frames, int ch, int rate, int rootNote);
    /** Wavetable: импорт моно-PCM как таблицы в слот 8..15 (mode 0 покадрово, 1 спектрально). Возвращает число кадров или 0. Вызывать не из аудио-потока. */
    int setInstrumentTable(int t, int slot, const float* mono, int len, int frameSize, int mode, const char* name);
    int tableFrames(int t, int slot);
    /** Редактирование: заменяет кадр frame пользовательской таблицы (слот 8..15) формой волны из 2048 точек. Возвращает число кадров или 0. */
    int editTableFrame(int t, int slot, int frame, const float* wave2048);
    /** Копия расширенных параметров Wavetable (WTX_N значений); false, если на дорожке другой инструмент. */
    bool getInstExt(int t, float* out);
    /** Потоковый клип: pathL/pathR - планарные float32-файлы (48 кГц, frames кадров), mmap + предзагрузка; bars <= 0 - по BPM проекта. */
    bool setClipStream(int t, int s, const char* pathL, const char* pathR, int frames, float bars);
    StreamPrefetcher stream; std::atomic<unsigned> streamTick{0};
    bool getFxExt(int t, int slot, float* out, int n);
    bool loopletToClip(int t, int slot, int dt, int ds);   // готовая петля Looplet -> аудио-клип в слот (dt - аудио-дорожка, ds - сцена)   // расширенные параметры эффекта (Multi-FX до 136, OTT: полосы)
    /** out8[0..3]: снижение уровня (дБ) слотов эффектов (Compressor / Gate; остальные 0); out8[4..7]: текущие выходы четырёх модуляторов (-1..1). */
    void getFxMeters(int t, float* out8);
    /** Один кадр таблицы (2048 точек, уровень 0) для графика; pos 0..1. */
    bool tableFrame(int t, int slot, float pos, float* out2048);
    /** Амплитудный спектр кадра (первые 128 гармоник) для графика. */
    bool tableSpectrum(int t, int slot, float pos, float* out128);
    /** Режим сэмплера для аудиоклипа: позиции слайсов клипа (кадры), возвращает их число (<=64). mode: 0 транзиенты, 1..3 сетка 1/4,1/8,1/16 доли, 4 равные регионы (param = число). */
    int sliceClip(int t, int s, int mode, int param, float sens, int* out);
    /** Передаёт сэмпл аудиоклипа (t,s) в сэмплер дорожки dt (без копирования, по счётчику ссылок): playMode 0 Classic, 1 One-Shot, 2 Slice; слайсы считаются по sliceMode/param/sens. */
    bool clipToSampler(int t, int s, int dt, int rootNote, int playMode, int sliceMode, int param, float sens);
    void armBuffer(int t);
    void buildDemo();
    // ---- рендер/экспорт ----
    int renderToFd(const RenderJob& job, int fd);
    int bounceToClip(const RenderJob& job, int dstTrack, int dstSlot);
    std::atomic<float> progress{0.f};
    std::atomic<bool> cancel{false};
    std::atomic<double> arrExportStart{0.0};   // для startScene = -2: рендер с таймлайна Arrangement с этой доли
    // для тестов
    void renderBlock(float* out, int frames) { runFrames(out, frames, nullptr, 0); }
    int sceneCount = 8;
    long long renderCore(const RenderJob& job, const std::function<void(const float*, int)>& sink);

private:
    friend struct EngineTest;
    // состояние
    Track trk[MAX_TRACKS]; TrackRT rt[MAX_TRACKS]; ClipCfg clips[MAX_TRACKS][MAX_SCENES];
    std::atomic<float> fxMeter[MAX_TRACKS][FX_SLOTS] = {};   // GR (дБ) эффектов дорожки для индикаторов
    float sceneBpm[MAX_SCENES];
    int order[MAX_TRACKS], nOrder = 0; bool orderDirty = true;
    double bpm = 120.0, beat = 0.0; bool playing = false; int globalQ = 5; bool emptyStop = true, recQuant = true;
    long long lastQ = -1, lastBi = -1;
    // миксер
    float tbL[MAX_TRACKS][CHUNK], tbR[MAX_TRACKS][CHUNK];
    float scBuf[2][2][MAX_TRACKS][CHUNK] = {};   // сайдчейн-копии дорожек: [pre/post][L/R]; живут между чанками (источник обработан позже -> берётся прошлый чанк)
    bool scNeed[2][MAX_TRACKS] = {};
    float retL[2][CHUNK], retR[2][CHUNK], mixL[CHUNK], mixR[CHUNK];
    float retVol[2] = {0.85f, 0.85f}, retP[2][3] = {{0.6f, 0.4f, 1.f}, {0.2f, 0.45f, 0.6f}};
    float masterVol = 0.85f, xfPos = 0.5f, metroVol = 0.5f, limCeil = 0.98f; bool metroOn = false, limOn = true; bool clipOn = false; float clipDriveDb = 0.f, clipGain = 1.f; float swingPct = 50.f, grooveAmt = 0.f; int grooveIdx = 0; int xfCurve = 0;
    Reverb reverb; PingPong pingpong; Limiter limiter; Rng rng;
    mclip::Clipper mclp; mlim::Limiter mlm;   // студийные Master Clipper и Master Limiter (clipOn / limOn - их включение)
    float clickPh = 0, clickEnv = 0, clickHz = 1000.f;
    // мониторинг
    std::atomic<float> mtr[MAX_TRACKS][2], mtrM[2], mtrR[4], inPeak{0.f}; std::atomic<int> clipRev{0};
    std::atomic<float> cpu{0.f};
    std::atomic<float> cpuPeak{0.f};       // пик загрузки одного блока (доля бюджета) с последнего чтения
    std::atomic<int> slowCalls{0};         // блоков, занявших >70% своего бюджета времени
    std::atomic<int> lastFrames{0};        // размер последнего блока (кадров)
    void scrubOutput(float* out, int frames);
    // рендер
    std::atomic<bool> offline{false}, busy{false};
    std::mutex uiTabMtx; WTable* uiTab[MAX_TRACKS][WT_SLOTS] = {};   // пользовательские таблицы (копия ссылки для UI-графиков)
    float* capOut = nullptr; int capTrack = -1; bool capPre = false; bool renderMaskOn = false; bool renderMask[MAX_TRACKS]; bool renderIgnoreMute = false;
    float passOff = 0.f, passScale = 1.f;
    float capBufL[CHUNK], capBufR[CHUNK];
    // очереди
    Analyzer an;
    float scopeRing[2][8192]; std::atomic<int> scopeW{0}; int scopeLast = -2;
    void scopePush(const float* l, const float* r, int n) {
        int wp = scopeW.load(std::memory_order_relaxed);
        for (int i = 0; i < n; i++) { scopeRing[0][(wp + i) & (SCOPE_N - 1)] = l ? l[i] : 0.f; scopeRing[1][(wp + i) & (SCOPE_N - 1)] = r ? r[i] : 0.f; }
        scopeW.store((wp + n) & (SCOPE_N - 1), std::memory_order_release);
    }
    // Track Delay: кольца задержки (предвыделены в конструкторе), PDC
    static constexpr int DLY_N = 10240;
    std::vector<float> dlyBuf; float pdcM = 0.f;
    static constexpr int FMT_POOL = 8; std::unique_ptr<fmt::Proc> fmtPool[FMT_POOL]; int fmtOwner[FMT_POOL];   // обработчики формант Complex Pro (выделены в конструкторе)
    void recalcPdc();
    bool loopOn = false; float loopS = 0.f, loopE = 16.f;   // Loop Selection Arrangement: при достижении loopE playhead возвращается на loopS
    bool punchOn = false; float punchIn = 0.f, punchOut = 0.f; double punchPrev = -1.0;   // Punch In/Out: запись Arrangement только внутри [in, out]
    void arrEmit(int t, int slot, double b) { if (punchOn && (b < punchIn - 1e-6 || b > punchOut + 1e-6)) return; ArrEv e{t, slot, (float)b}; arrEv.push(e); }
    void punchStep(double b0, double b1);
    bool arrTaken[MAX_TRACKS] = {}; std::atomic<uint64_t> arrTakenMask{0};   // дорожки, перехваченные Session во время воспроизведения Arrangement
    void markTaken(int t) { if (arrOn && t >= 0 && t < MAX_TRACKS && !arrTaken[t]) { arrTaken[t] = true; if (t < 64) arrTakenMask.fetch_or(1ull << t); } }
    void arrBack() { for (int t = 0; t < MAX_TRACKS; t++) arrTaken[t] = false; arrTakenMask.store(0); arrPrev = -1.0; }
    Arr* arr = nullptr; bool arrOn = false, arrRec = false; double arrPrev = -1.0; Ring<ArrEv, 2048> arrEv;
    void arrangementStep(double b0, double b1);
    // --- Tree Arrangement (Sections.cpp, аудио-поток)
    SecTree* sec = nullptr; bool secOn = false; double secPrev = -1.0, secBaseBpm = 120.0;
    int secCur = -1; double secStart = 0.0;                                   // активная секция и глобальная доля её фазы 0
    int secPend = -1, secPendKind = 0; bool secPendFill = false;               // отложенный переход: 1 queue, 2 branch
    int secOv = -1; double secOvStart = 0.0, secOvRetPhase = 0.0; int secOvRet = -1, secOvTarget = -1; bool secOvHeld = false, secOvRelease = false, secOvPendStart = false;
    int secOvQueued = -1; bool secOvQueuedHeld = false;                       // fill ждёт ближайшей доли
    void sectionStep(double b0, double b1);
    uint32_t secRng = 12345u; int secLoops = 0;
    struct SecGlide { bool on = false; int t = 0, p = 0; float from = 0, to = 0; double start = 0, dur = 0; } secGlide[8];
    float secRand() { secRng ^= secRng << 13; secRng ^= secRng >> 17; secRng ^= secRng << 5; return (float)(secRng >> 8) * (1.0f / 16777216.0f); }
    void secGlideStep(double b);
    void secApplyParam(int t, int p, float v);
    void secEnter(int node, double atBeat, double phase, double b0);
    void secSyncTracks(int node, double phase, double b0, bool onlyCovered = false);
    double secPhase(int node, double b) const;
    void secCommand(const Cmd& c);
    std::atomic<float> secState[4] = {{-1.f}, {-1.f}, {-1.f}, {0.f}};         // cur, overlay, pending, phase
    void applyAutomation(double b);
    Ring<Cmd, 8192> cmds; Ring<Retired, 4096> retired; std::mutex pushMx;
    void retire(int kind, void* p);

    void runFrames(float* out, int frames, const float* in, int inCh);
    void processChunk(int n, const float* inL, const float* inR, float* outL, float* outR);
    void applyCmd(const Cmd& c);
    void rebuildOrder();
    void computeAudible();
    void fireQuant(long long q);
    int unitFor(int t, bool stop) const;
    void doLaunch(int t, int slot, bool alt, bool rec);
    void queueStop(int t);
    void doRelease(int t, int slot);
    void startClip(int t, int slot, int legato);
    void stopNow(int t);
    void releaseMidi(int t);
    bool handleWrap(int t);
    int pickTarget(int t, int cur, int act);
    void launchScene(int s, bool immediate, const bool* mask);
    void finalizeRec(int t);
    void updateMods(int t, int n);
    void processTrack(int t, int n, const float* inL, const float* inR);
    void renderAudio(int t, int n, float* L, float* R);
    void scheduleMidi(int t, int n);
    void midiNoteOn(int t, int pitch, int vel);
    void midiNoteOff(int t, int pitch);
    void drainHx(int t); void emitNoteOn(int t, int p, float v); void emitNoteOff(int t, int p); void hxSet(int t, int id, float v);
    hm::CaptureRing capture; double capClock = 0.0;   // Capture MIDI: последние 256 сыгранных событий; capClock - свободные часы (с), идут и при остановленном транспорте
    void resetTrackRT(int t);
    void resetAllFx();
    ClipCfg* newCfgFrom(int t, int s);
};

}  // namespace mdaw
