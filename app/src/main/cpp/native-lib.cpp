// native-lib.cpp - JNI-мост + полнодуплексный Oboe (вывод + захват), 48 кГц, float, stereo.
#include <jni.h>
#ifndef _WIN32
#include "Platform.h"
#endif
#include <atomic>
#include <mutex>
#include <memory>
#include <thread>
#include <chrono>
#include <algorithm>
#include <vector>
#include <string>
#ifdef __ANDROID__
#include <oboe/Oboe.h>
#endif
#include "Engine.h"
#include "DeviceRate.h"
#include "treedaw_api.h"

using namespace mdaw;

namespace {
std::unique_ptr<Engine> gEngine;

#ifdef __ANDROID__
class AudioIO : public oboe::AudioStreamCallback {
public:
    std::shared_ptr<oboe::AudioStream> out, in;
    std::atomic<bool> running{false};
    std::atomic<bool> wantIn{false};                  // желаемое состояние входа (переживает переоткрытие потоков)
    std::atomic<bool> inputLost{false};               // вход перестал отдавать данные (отключили гарнитуру)
    std::atomic<int> xruns{0};
    std::atomic<oboe::AudioStream*> inRaw{nullptr};   // вход читает только аудиопоток; закрываем с паузой, см. closeInput()
    float inBuf[4096 * 2];
    int cbCount = 0, badReads = 0;
    std::unique_ptr<oboe::LatencyTuner> tuner;        // при xrun увеличивает буфер на burst
    std::mutex ioMtx;                                 // защищает out/tuner между UI-потоком и фоновым восстановлением (аудио-поток его НЕ берёт)
    std::atomic<int> bufMode{1};                      // 0 Low (4 burst), 1 Normal (>=1024 кадров), 2 Safe (>=4096 кадров)
    // Целевой размер буфера в кадрах для режима: музыкальному приложению важнее отсутствие щелчков, чем 5 мс задержки.
    static int targetFrames(int mode, int burst) {
        burst = std::max(1, burst);
        int want = mode == 0 ? burst * 4 : mode == 1 ? 1024 : 4096;
        return ((want + burst - 1) / burst) * burst;
    }
    int applyBufferMode() {                           // под ioMtx; возвращает реальный размер буфера
        if (!out) return 0;
        auto r = out->setBufferSizeInFrames(targetFrames(bufMode.load(), out->getFramesPerBurst()));
        return r ? r.value() : out->getBufferSizeInFrames();
    }

    int pollXruns() {                                  // UI-поток
        std::lock_guard<std::mutex> lk(ioMtx);
        if (out) { auto r = out->getXRunCount(); if (r) xruns.store(r.value(), std::memory_order_relaxed); }
        return xruns.load();
    }
    void perf(float* v) {                              // v[4] burst, v[5] буфер, v[6] xrun, v[7] ёмкость, v[8] задержка, мс
        { std::lock_guard<std::mutex> lk(ioMtx);
          if (out) { v[4] = (float)out->getFramesPerBurst(); v[5] = (float)out->getBufferSizeInFrames(); v[7] = (float)out->getBufferCapacityInFrames();
              auto r = out->getXRunCount(); if (r) xruns.store(r.value(), std::memory_order_relaxed); v[8] = v[5] * 1000.f / (float)SR; } }
        v[6] = (float)xruns.load();
    }
    int setBufferMode(int mode) { bufMode.store(std::max(0, std::min(2, mode))); std::lock_guard<std::mutex> lk(ioMtx); return applyBufferMode(); }
    // Вывод: Shared (системный микшер, без эксклюзивного захвата устройства) + буфер 4 burst - чистый звук без щелчков.
    // Вход по умолчанию НЕ открывается: микрофон нужен только для записи (Arm / Monitor In), иначе он даёт шипение и нагрузку.
    bool open() {
        oboe::AudioStreamBuilder b;
        b.setDirection(oboe::Direction::Output)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(2)->setSampleRate(SR)->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setUsage(oboe::Usage::Media)->setBufferCapacityInFrames(16384)->setCallback(this);
        std::lock_guard<std::mutex> lk(ioMtx);
        if (b.openStream(out) != oboe::Result::OK) { out.reset(); return false; }
        applyBufferMode();
        tuner = std::make_unique<oboe::LatencyTuner>(*out);   // при xrun сам увеличивает буфер на burst (до ёмкости)
        cbCount = 0; xruns = 0;
        return out->requestStart() == oboe::Result::OK;
    }
    bool openInput() {
        if (in) return true;
        oboe::AudioStreamBuilder ib;
        ib.setDirection(oboe::Direction::Input)->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Shared)->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(1)->setSampleRate(SR)->setInputPreset(oboe::InputPreset::Unprocessed)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium);
        if (ib.openStream(in) != oboe::Result::OK) { in.reset(); return false; }
        if (in->requestStart() != oboe::Result::OK) { in->close(); in.reset(); return false; }
        badReads = 0; inputLost = false;
        inRaw.store(in.get());
        return true;
    }
    void closeInput() {
        if (!in) return;
        inRaw.store(nullptr);
        mdaw::plat::sleepMs(40);                                // дать аудиопотоку выйти из read()
        in->stop(); in->close(); in.reset();
    }
    bool setInput(bool on) {                          // из UI-потока: Arm / Monitor In / сворачивание приложения
        wantIn = on;
        if (!running) return false;
        if (on) { closeInput(); return openInput(); }   // переоткрываем: после смены устройства выбирается актуальный микрофон
        closeInput(); return true;
    }
    void close() {
        running = false;
        closeInput();
        std::lock_guard<std::mutex> lk(ioMtx);
        if (out) out->stop();
        tuner.reset();
        if (out) { out->close(); out.reset(); }
    }
    oboe::DataCallbackResult onAudioReady(oboe::AudioStream*, void* audioData, int32_t numFrames) override {
        float* o = static_cast<float*>(audioData);
        if (numFrames <= 0) return oboe::DataCallbackResult::Continue;
        if (tuner) tuner->tune();
        if (!gEngine) { std::fill(o, o + numFrames * 2, 0.f); return oboe::DataCallbackResult::Continue; }
        ++cbCount;   // счётчик xrun читает UI-поток (nativeXRuns): в аудио-потоке системных вызовов нет
        int done = 0;
        while (done < numFrames) {
            int n = std::min(4096, numFrames - done);
            const float* ip = nullptr;
            if (oboe::AudioStream* is = inRaw.load()) {
                auto r = is->read(inBuf, n, 0);
                int got = 0;
                if (r) { got = r.value(); badReads = 0; }
                else if (++badReads > 200) inputLost.store(true, std::memory_order_relaxed);   // ~1 с подряд ошибок чтения
                if (got < 0) got = 0;
                for (int i = got; i < n; i++) inBuf[i] = 0.f;
                ip = inBuf;
            }
            gEngine->process(o + done * 2, n, ip, 1);
            done += n;
        }
        return oboe::DataCallbackResult::Continue;
    }
    // Отключили наушники / Bluetooth / сменили устройство: старый поток закрыт системой. Открываем новый с повторами,
    // потому что сразу после смены маршрута устройство может быть ещё недоступно.
    void onErrorAfterClose(oboe::AudioStream*, oboe::Result) override { if (running) recoverAsync(); }
    void recoverAsync() {
        std::thread([this] {
            inRaw.store(nullptr); mdaw::plat::sleepMs(60);
            if (in) { in->close(); in.reset(); }
            { std::lock_guard<std::mutex> lk(ioMtx); tuner.reset(); out.reset(); }
            for (int a = 0; a < 12 && running; a++) {
                if (open()) { if (wantIn) openInput(); return; }
                mdaw::plat::sleepMs(250);
            }
            running = false;
        }).detach();
    }
};
#else   // ------------------------------------------------------------------ Desktop (Linux / Windows / macOS): miniaudio, 48 кГц, stereo f32
#ifdef TREEDAW_AUDIO
#define MA_NO_DECODING
#define MA_NO_ENCODING
#define MINIAUDIO_IMPLEMENTATION
#ifdef __APPLE__
#ifndef _POSIX_C_SOURCE
#define _POSIX_C_SOURCE 200809L
#endif
#include <cstdio>
#endif
#include "miniaudio.h"
#endif
class AudioIO {
public:
    std::atomic<bool> running{false}, wantIn{false}, inputLost{false};
    std::atomic<int> xruns{0}, bufMode{1};
    std::mutex ioMtx;                                  // UI-поток / фоновое восстановление; аудио-поток его не берёт
    bool inOn = false;
    // Выбор устройств и параметров (beta45): индекс -1 = системное устройство по умолчанию; bufFrames 0 = по режиму Low/Normal/Safe.
    int pbSel = -1, capSel = -1, devRate = SR, bufFrames = 0;
    mdaw::RateBridge bridge;                           // активен, если devRate != SR (движок всегда 48 кГц)
    int periodFrames() const { if (bufFrames > 0) return bufFrames; int m = bufMode.load(); return m == 0 ? 256 : m == 1 ? 1024 : 4096; }
#ifdef TREEDAW_AUDIO
    ma_device dev; bool devOk = false;
    ma_context ctx; bool ctxOk = false;
    std::vector<ma_device_id> pbIds, capIds;           // снимок списка устройств (индексы совпадают с getAudioDevices)
    static void cb(ma_device* d, void* out, const void* in, ma_uint32 frames) { static_cast<AudioIO*>(d->pUserData)->onAudio((float*)out, in ? (const float*)in : nullptr, (int)frames); }
    void onAudio(float* o, const float* in, int numFrames) {
        if (!o || numFrames <= 0) return;
        Engine* e = gEngine.get();                     // один раз: указатель не меняется внутри блока
        if (!e || !running.load(std::memory_order_acquire)) { std::fill(o, o + (size_t)numFrames * 2, 0.f); return; }
        if (bridge.active()) {                         // устройство на 44.1 кГц: движок 48 кГц -> ресемплер
            bridge.render(o, numFrames, in, [e](float* oo, int k, const float* mi) { e->process(oo, k, mi, mi ? 1 : 0); });
            return;
        }
        for (int done = 0; done < numFrames;) {
            int n = std::min(4096, numFrames - done);
            e->process(o + done * 2, n, in ? in + done : nullptr, in ? 1 : 0); done += n;
        }
    }
    // beta44: при выходе процесса gEngine (объявлен раньше) уничтожается ПОСЛЕ gIO; без явной остановки потока miniaudio
    // колбэк мог вызвать process() у уже удалённого движка (SIGSEGV в Engine::process, hs_err_pid937.log).
    ~AudioIO() { running.store(false); std::lock_guard<std::mutex> lk(ioMtx); killDev(); if (ctxOk) { ma_context_uninit(&ctx); ctxOk = false; } }
    bool ensureCtx() { if (!ctxOk) ctxOk = ma_context_init(nullptr, 0, nullptr, &ctx) == MA_SUCCESS; return ctxOk; }
    bool tryInit(bool withInput, bool useSel) {        // под ioMtx
        ma_device_config c = ma_device_config_init(withInput ? ma_device_type_duplex : ma_device_type_playback);
        c.sampleRate = (ma_uint32)devRate; c.playback.format = ma_format_f32; c.playback.channels = 2; c.capture.format = ma_format_f32; c.capture.channels = 1;
        c.periodSizeInFrames = (ma_uint32)periodFrames(); c.periods = 3; c.dataCallback = cb; c.pUserData = this;
        if (useSel) {
            if (pbSel >= 0 && pbSel < (int)pbIds.size()) c.playback.pDeviceID = &pbIds[(size_t)pbSel];
            if (withInput && capSel >= 0 && capSel < (int)capIds.size()) c.capture.pDeviceID = &capIds[(size_t)capSel];
        }
        if (ma_device_init(ctxOk ? &ctx : nullptr, &c, &dev) != MA_SUCCESS) return false;
        devOk = true; inOn = withInput;
        if (ma_device_start(&dev) != MA_SUCCESS) { ma_device_uninit(&dev); devOk = false; return false; }
        return true;
    }
    bool initDev(bool withInput) {                     // под ioMtx
        ensureCtx();
        bridge.setRate(SR, devRate);                   // поток остановлен (killDev), аудио-колбэка нет
        if (tryInit(withInput, true)) return true;
        return (pbSel >= 0 || capSel >= 0) && tryInit(withInput, false);   // выбранное устройство пропало: играем на устройстве по умолчанию
    }
    void killDev() { if (devOk) { ma_device_uninit(&dev); devOk = false; } }
    // Список устройств: "P:<имя>" (вывод) и "C:<имя>" (ввод); индекс внутри своего вида = pbSel / capSel.
    std::vector<std::string> listDevices() {
        std::lock_guard<std::mutex> lk(ioMtx);
        std::vector<std::string> r; pbIds.clear(); capIds.clear();
        if (!ensureCtx()) return r;
        ma_device_info *pi = nullptr, *ci = nullptr; ma_uint32 pn = 0, cn = 0;
        if (ma_context_get_devices(&ctx, &pi, &pn, &ci, &cn) != MA_SUCCESS) return r;
        for (ma_uint32 i = 0; i < pn; i++) { pbIds.push_back(pi[i].id); r.push_back(std::string("P:") + pi[i].name); }
        for (ma_uint32 i = 0; i < cn; i++) { capIds.push_back(ci[i].id); r.push_back(std::string("C:") + ci[i].name); }
        return r;
    }
#else
    bool devOk = false;                                // сборка без звука (тесты JNI): движок можно гонять вручную
    bool initDev(bool withInput) { bridge.setRate(SR, devRate); devOk = true; inOn = withInput; return true; }
    void killDev() { devOk = false; }
    std::vector<std::string> listDevices() { return {"P:Null output", "C:Null input"}; }
#endif
    bool open() { std::lock_guard<std::mutex> lk(ioMtx); killDev(); xruns = 0; return initDev(false); }
    bool openInput() { std::lock_guard<std::mutex> lk(ioMtx); if (devOk && inOn) return true; killDev(); if (initDev(true)) { inputLost = false; return true; } return initDev(false) && false; }
    void closeInput() { std::lock_guard<std::mutex> lk(ioMtx); if (!inOn) return; killDev(); initDev(false); }
    bool setInput(bool on) {
        wantIn = on; if (!running) return false;
        if (on) return openInput();
        closeInput(); return true;
    }
    void close() { running = false; std::lock_guard<std::mutex> lk(ioMtx); killDev(); }
    void recoverAsync() {
        std::thread([this] {
            for (int a = 0; a < 12 && running; a++) { if (open()) { if (wantIn) openInput(); return; } std::this_thread::sleep_for(std::chrono::milliseconds(250)); }
            running = false;
        }).detach();
    }
    int pollXruns() { return xruns.load(); }
    void perf(float* v) { int p = periodFrames(); v[4] = (float)p; v[5] = (float)(p * 3); v[6] = (float)xruns.load(); v[7] = (float)(p * 3); v[8] = v[5] * 1000.f / (float)devRate; }
    int setBufferMode(int mode) {
        bufMode.store(std::max(0, std::min(2, mode)));
        bufFrames = 0;                                 // режим Low/Normal/Safe отменяет явный размер буфера
        if (running) { bool in = inOn; { std::lock_guard<std::mutex> lk(ioMtx); killDev(); initDev(in); } }
        return periodFrames() * 3;
    }
    // Применить выбор: индексы устройств (-1 = по умолчанию), частота 44100/48000, буфер в кадрах (0 = по режиму). До nativeStart только запоминает.
    bool setConfig(int pb, int cap, int rate, int frames) {
        std::lock_guard<std::mutex> lk(ioMtx);
        pbSel = pb < 0 ? -1 : pb; capSel = cap < 0 ? -1 : cap;
        devRate = rate == 44100 ? 44100 : SR;
        bufFrames = frames <= 0 ? 0 : std::max(64, std::min(8192, frames));
        if (!running) return true;
        bool in = inOn; killDev(); xruns = 0; return initDev(in) || initDev(false);
    }
};
#endif
AudioIO gIO;

struct FA {   // RAII доступ к float[]
    JNIEnv* e; jfloatArray a; jfloat* p;
    FA(JNIEnv* env, jfloatArray arr) : e(env), a(arr), p(arr ? env->GetFloatArrayElements(arr, nullptr) : nullptr) {}
    ~FA() { if (p) e->ReleaseFloatArrayElements(a, p, 0); }
};
}  // namespace

#define JF(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_minidaw_app_Native_##name

JF(jboolean, nativeStart)(JNIEnv*, jobject, jboolean input) {
    if (!gEngine) gEngine.reset(new Engine());
    if (gIO.running) return JNI_TRUE;
    (void)input;                       // микрофон открывается лазно: nativeSetInput(true) при Arm/Monitor In
    gIO.running = true;
    if (!gIO.open()) { gIO.recoverAsync(); }       // устройство ещё недоступно (смена маршрута при запуске): пробуем снова в фоне
    return JNI_TRUE;
}
JF(jboolean, paramSet)(JNIEnv*, jobject, jint scope, jint obj, jint idx, jfloat v) { return (gEngine && tdaw_param_set(reinterpret_cast<TdawEngine*>(gEngine.get()), tdaw_param_id(scope, obj, idx), v)) ? JNI_TRUE : JNI_FALSE; }
JF(jstring, paramFormat)(JNIEnv* env, jobject, jint scope, jint idx, jfloat v) {
    char buf[48]; int n = tdaw_param_format(tdaw_param_id(scope, 0, idx), v, buf, sizeof buf);
    return env->NewStringUTF(n >= 0 ? buf : "");
}
JF(jint, nativeXRuns)(JNIEnv*, jobject) {
    return gIO.pollXruns();
}
// Диагностика аудио-потока: [0] CPU среднее, [1] пик блока с прошлого вызова, [2] блоков >70% бюджета, [3] кадров в колбэке,
// [4] burst, [5] размер буфера, [6] xrun, [7] ёмкость буфера, [8] задержка буфера, мс
JF(void, nativePerf)(JNIEnv* env, jobject, jfloatArray o) {
    if (!o || env->GetArrayLength(o) < 9) return;
    float v[9] = {0};
    if (gEngine) gEngine->perfStats(v);
    gIO.perf(v);
    env->SetFloatArrayRegion(o, 0, 9, v);
}
JF(void, nativePerfReset)(JNIEnv*, jobject) { if (gEngine) gEngine->perfReset(); }
JF(jint, nativeSetBufferMode)(JNIEnv*, jobject, jint mode) {
    return gIO.setBufferMode((int)mode);
}
// beta45: перечисление и выбор аудиоустройств (Desktop, miniaudio). Android: пустой список (Oboe сам маршрутизирует).
#ifdef __ANDROID__
JF(jobjectArray, getAudioDevices)(JNIEnv* env, jobject) { return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr); }
JF(jboolean, setAudioConfig)(JNIEnv*, jobject, jint, jint, jint, jint) { return JNI_FALSE; }
#else
JF(jobjectArray, getAudioDevices)(JNIEnv* env, jobject) {
    std::vector<std::string> l = gIO.listDevices();
    jobjectArray r = env->NewObjectArray((jsize)l.size(), env->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; i < l.size(); i++) { jstring js = env->NewStringUTF(l[i].c_str()); env->SetObjectArrayElement(r, (jsize)i, js); env->DeleteLocalRef(js); }
    return r;
}
JF(jboolean, setAudioConfig)(JNIEnv*, jobject, jint pb, jint cap, jint rate, jint frames) { return gIO.setConfig(pb, cap, rate, frames) ? JNI_TRUE : JNI_FALSE; }
#endif
JF(jint, nativeScrubs)(JNIEnv*, jobject) { return gEngine ? gEngine->scrubCount.load() : 0; }
JF(void, nativeCheckInput)(JNIEnv*, jobject) { if (gIO.inputLost.exchange(false)) gIO.setInput(true); }   // потерянный вход открываем заново
JF(jboolean, nativeSetInput)(JNIEnv*, jobject, jboolean on) {
    return gIO.setInput(on == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}
JF(void, nativeStop)(JNIEnv*, jobject) { gIO.close(); }
JF(void, cmd)(JNIEnv*, jobject, jint op, jint a, jint b, jint c, jfloat f1, jfloat f2) { if (gEngine) gEngine->cmd(op, a, b, c, f1, f2); }
JF(void, snapshot)(JNIEnv* env, jobject, jfloatArray out) {
    if (!gEngine) return;
    FA o(env, out); gEngine->snapshot(o.p);
}
JF(jboolean, setClipAudio)(JNIEnv* env, jobject, jint t, jint s, jfloatArray data, jint frames, jint ch, jint rate, jfloat bars) {
    if (!gEngine) return JNI_FALSE;
    FA d(env, data); return gEngine->setClipAudio(t, s, d.p, frames, ch, rate, bars) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, clipStream)(JNIEnv* env, jobject, jint t, jint s, jstring pl, jstring pr, jint frames, jfloat bars) {
    if (!gEngine) return JNI_FALSE;
    const char* a = env->GetStringUTFChars(pl, nullptr); const char* b = pr ? env->GetStringUTFChars(pr, nullptr) : nullptr;
    bool ok = gEngine->setClipStream(t, s, a, b, frames, bars);
    env->ReleaseStringUTFChars(pl, a); if (b) env->ReleaseStringUTFChars(pr, b);
    return ok ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, setClipNotes)(JNIEnv* env, jobject, jint t, jint s, jfloatArray data, jint count, jfloat len) {
    if (!gEngine) return JNI_FALSE;
    const int alen = data ? env->GetArrayLength(data) : 0;
    const int stride = (count > 0 && alen >= count * 6) ? 6 : 4;
    FA d(env, data); return gEngine->setClipNotes(t, s, d.p, count, len, stride) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, seqPut)(JNIEnv* env, jobject, jint t, jint s, jfloatArray data, jfloat len) {
    if (!gEngine) return JNI_FALSE;
    if (!data) return gEngine->seqPut(t, s, nullptr, len) ? JNI_TRUE : JNI_FALSE;
    if (env->GetArrayLength(data) < stq::packedSize()) return JNI_FALSE;
    FA d(env, data); return gEngine->seqPut(t, s, d.p, len) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, seqFromNotes)(JNIEnv*, jobject, jint t, jint s) { return gEngine && gEngine->seqFromNotes(t, s) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, seqToNotes)(JNIEnv*, jobject, jint t, jint s) { return gEngine && gEngine->seqToNotes(t, s) ? JNI_TRUE : JNI_FALSE; }
JF(jint, seqGet)(JNIEnv* env, jobject, jint t, jint s, jfloatArray out) {
    if (!gEngine || !out) return 0;
    FA o(env, out); return gEngine->seqGet(t, s, o.p, env->GetArrayLength(out));
}
JF(void, seqSet)(JNIEnv*, jobject, jint t, jint s, jint packed, jfloat v) { if (gEngine) gEngine->seqSet(t, s, packed, v); }
JF(jint, getNotes)(JNIEnv* env, jobject, jint t, jint s, jfloatArray out) {
    if (!gEngine) return 0;
    const int alen = out ? env->GetArrayLength(out) : 0;
    const int stride = (alen >= 512 * 6) ? 6 : 4;
    FA o(env, out); return gEngine->getNotes(t, s, o.p, alen, stride);
}
JF(jboolean, getClipInfo)(JNIEnv* env, jobject, jint t, jint s, jfloatArray out) {
    if (!gEngine) return JNI_FALSE;
    FA o(env, out); return gEngine->getClipInfo(t, s, o.p) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, trackCfg)(JNIEnv* env, jobject, jint t, jfloatArray out) {
    if (!gEngine) return JNI_FALSE;
    FA o(env, out); return gEngine->getTrackCfg(t, o.p) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, clipEnvPut)(JNIEnv* env, jobject, jint t, jint s, jfloatArray data) { if (!gEngine) return JNI_FALSE; FA d(env, data); return gEngine->putClipEnv(t, s, d.p, (int)env->GetArrayLength(data)) ? JNI_TRUE : JNI_FALSE; }
JF(void, masterFx)(JNIEnv* env, jobject, jfloatArray out) { if (!gEngine) return; FA o(env, out); gEngine->getMasterFx(o.p); }
JF(void, masterFxMeters)(JNIEnv* env, jobject, jfloatArray out) { if (!gEngine) return; FA o(env, out); gEngine->masterFxMeters(o.p); }
JF(void, projectCfg)(JNIEnv* env, jobject, jfloatArray out) { if (!gEngine) return; FA o(env, out); gEngine->getProjectCfg(o.p); }
JF(jboolean, duplicateClip)(JNIEnv*, jobject, jint t, jint s, jint t2, jint s2) { return gEngine && gEngine->duplicateClip(t, s, t2, s2) ? JNI_TRUE : JNI_FALSE; }
JF(void, captureScene)(JNIEnv*, jobject, jint dst) { if (gEngine) gEngine->captureScene(dst); }
// Wavetable: таблицы, превью кадров и спектра (для графиков в интерфейсе)
JF(jint, instTable)(JNIEnv* env, jobject, jint t, jint slot, jfloatArray data, jint len, jint frameSize, jint mode, jstring name) {
    if (!gEngine) return 0;
    const char* nm = name ? env->GetStringUTFChars(name, nullptr) : nullptr; FA d(env, data);
    int r = gEngine->setInstrumentTable(t, slot, d.p, len, frameSize, mode, nm);
    if (nm) env->ReleaseStringUTFChars(name, nm); return r;
}
JF(jboolean, loopletToClip)(JNIEnv*, jobject, jint t, jint slot, jint dt, jint ds) { return gEngine && gEngine->loopletToClip(t, slot, dt, ds) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, fxExt)(JNIEnv* env, jobject, jint t, jint slot, jfloatArray out) { if (!gEngine) return JNI_FALSE; FA o(env, out); return gEngine->getFxExt(t, slot, o.p, env->GetArrayLength(out)) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, instExt)(JNIEnv* env, jobject, jint t, jfloatArray out) { if (!gEngine) return JNI_FALSE; FA o(env, out); return gEngine->getInstExt(t, o.p) ? JNI_TRUE : JNI_FALSE; }
JF(jint, tableEditFrame)(JNIEnv* env, jobject, jint t, jint slot, jint frame, jfloatArray data) { if (!gEngine) return 0; FA d(env, data); return gEngine->editTableFrame(t, slot, frame, d.p); }
JF(void, fxMeters)(JNIEnv* env, jobject, jint t, jfloatArray out) { if (!gEngine) return; FA o(env, out); gEngine->getFxMeters(t, o.p); }
JF(jint, tableFrames)(JNIEnv*, jobject, jint t, jint slot) { return gEngine ? gEngine->tableFrames(t, slot) : 0; }
JF(jboolean, tableFrame)(JNIEnv* env, jobject, jint t, jint slot, jfloat pos, jfloatArray out) { if (!gEngine) return JNI_FALSE; FA o(env, out); return gEngine->tableFrame(t, slot, pos, o.p) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, tableSpectrum)(JNIEnv* env, jobject, jint t, jint slot, jfloat pos, jfloatArray out) { if (!gEngine) return JNI_FALSE; FA o(env, out); return gEngine->tableSpectrum(t, slot, pos, o.p) ? JNI_TRUE : JNI_FALSE; }
JF(void, setInstrument)(JNIEnv*, jobject, jint t, jint type) { if (gEngine) gEngine->setInstrument(t, type); }
JF(void, setEffect)(JNIEnv*, jobject, jint t, jint slot, jint type) { if (gEngine) gEngine->setEffect(t, slot, type); }
JF(jboolean, setInstrumentSample)(JNIEnv* env, jobject, jint t, jfloatArray data, jint frames, jint ch, jint rate, jint root) {
    if (!gEngine) return JNI_FALSE;
    FA d(env, data); return gEngine->setInstrumentSample(t, d.p, frames, ch, rate, root) ? JNI_TRUE : JNI_FALSE;
}
JF(void, armBuffer)(JNIEnv*, jobject, jint t) { if (gEngine) gEngine->armBuffer(t); }
JF(void, buildDemo)(JNIEnv*, jobject) { if (gEngine) gEngine->buildDemo(); }
JF(void, cancelRender)(JNIEnv*, jobject) { if (gEngine) gEngine->cancel.store(true); }

static RenderJob makeJob(jint source, jint srcTrack, jint startScene, jdouble beats, jdouble tail, jboolean pre, jboolean ign, jint bits, jboolean dither, jboolean norm) {
    RenderJob j; j.source = source; j.srcTrack = srcTrack; j.startScene = startScene; j.beats = beats; j.tailSec = tail;
    j.preFader = pre; j.ignoreMute = ign; j.bits = bits; j.dither = dither; j.normalize = norm; return j;
}
// fd передаётся во владение нативной стороне (закрывается здесь).
// Desktop: открыть (создать/обрезать) файл для exportToFd; возвращает дескриптор или -1. На Android не используется (MediaStore отдаёт fd).
JF(jint, openFd)(JNIEnv* env, jobject, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr); if (!p) return -1;
    int fd = mdaw::plat::fileCreate(p); env->ReleaseStringUTFChars(path, p); return fd;
}
JF(jint, exportToFd)(JNIEnv*, jobject, jint fd, jint source, jint srcTrack, jint startScene, jdouble beats, jdouble tail, jboolean pre, jboolean ign, jint bits, jboolean dither, jboolean norm) {
    if (!gEngine) { mdaw::plat::fileClose(fd); return -1; }
    int r = gEngine->renderToFd(makeJob(source, srcTrack, startScene, beats, tail, pre, ign, bits, dither, norm), fd);
    mdaw::plat::fileClose(fd); return r;
}
JF(jint, exportToFd2)(JNIEnv*, jobject, jint fd, jint source, jint srcTrack, jint startScene, jdouble beats, jdouble tail, jboolean pre, jboolean ign, jint bits, jboolean dither, jboolean norm, jint sampleRate) {
    if (!gEngine) { mdaw::plat::fileClose(fd); return -1; }
    RenderJob j = makeJob(source, srcTrack, startScene, beats, tail, pre, ign, bits, dither, norm); j.sampleRate = sampleRate == 44100 ? 44100 : 48000;
    int r = gEngine->renderToFd(j, fd); mdaw::plat::fileClose(fd); return r;
}
JF(jint, bounce)(JNIEnv*, jobject, jint source, jint srcTrack, jint startScene, jdouble beats, jdouble tail, jboolean pre, jint dstTrack, jint dstSlot) {
    if (!gEngine) return -1;
    return gEngine->bounceToClip(makeJob(source, srcTrack, startScene, beats, tail, pre, true, 24, false, false), dstTrack, dstSlot);
}
JF(jint, bounce2)(JNIEnv*, jobject, jint source, jint srcTrack, jint startScene, jdouble beats, jdouble tail, jboolean pre, jint dstTrack, jint dstSlot, jboolean wrap) {
    if (!gEngine) return -1;
    RenderJob j = makeJob(source, srcTrack, startScene, beats, tail, pre, true, 24, false, false); j.wrapTail = wrap;
    return gEngine->bounceToClip(j, dstTrack, dstSlot);
}

// ---------------------------------------------------------------- Strudel / Arrangement
#include "Strudel.h"
// out: [0] ok, [1] lenBeats, [2] voice, [3] shape, [4] lpf, [5] hpf, [6] lpfMod, [7] modLo, [8] modHi, [9] modCycles, [10] modShape, [11] noteCount, [12] gain
//      [16 .. 16+4*512)  ноты (start, len, pitch, vel)      [16+2048 .. +2*512)  позиции в тексте (srcStart, srcEnd)
// Возвращает пустую строку при успехе или текст ошибки.
JF(jstring, strudelCompile)(JNIEnv* env, jobject, jstring code, jfloatArray out) {
    const char* cs = env->GetStringUTFChars(code, nullptr); std::string src = cs ? cs : ""; if (cs) env->ReleaseStringUTFChars(code, cs);
    strudel::Result r = strudel::compile(src);
    FA o(env, out); int cap = env->GetArrayLength(out);
    if (cap >= 16 + 2048 + 1024) {
        for (int i = 0; i < 16; i++) o.p[i] = 0.f;
        o.p[0] = r.ok ? 1.f : 0.f; o.p[1] = r.lenBeats; o.p[2] = (float)r.voice; o.p[3] = (float)r.shape; o.p[4] = r.lpf; o.p[5] = r.hpf;
        o.p[6] = r.lpfMod ? 1.f : 0.f; o.p[7] = r.modLo; o.p[8] = r.modHi; o.p[9] = r.modCycles; o.p[10] = (float)r.modShape;
        o.p[11] = (float)r.notes.size(); o.p[12] = r.gain;
        for (size_t i = 0; i < r.notes.size() && i < 512; i++) {
            const auto& n = r.notes[i];
            o.p[16 + i * 4] = n.start; o.p[17 + i * 4] = n.len; o.p[18 + i * 4] = (float)n.pitch; o.p[19 + i * 4] = (float)n.vel;
            o.p[16 + 2048 + i * 2] = (float)n.srcS; o.p[17 + 2048 + i * 2] = (float)n.srcE;
        }
    }
    return env->NewStringUTF(r.ok ? "" : (r.error.empty() ? "error" : r.error.c_str()));
}
JF(jboolean, arrPut)(JNIEnv* env, jobject, jfloatArray places, jint nPlaces, jfloatArray lanes, jint laneFloats) {
    if (!gEngine) return JNI_FALSE;
    FA p(env, places), l(env, lanes); return gEngine->setArrangement(p.p, nPlaces, l.p, laneFloats) ? JNI_TRUE : JNI_FALSE;
}
JF(void, arrLoop)(JNIEnv*, jobject, jboolean on, jfloat s, jfloat e) { if (gEngine) gEngine->cmd(OP_ARR_LOOP, on == JNI_TRUE ? 1 : 0, 0, 0, s, e, nullptr); }
JF(void, arrPunch)(JNIEnv*, jobject, jboolean on, jfloat in, jfloat out) { if (gEngine) gEngine->cmd(OP_ARR_PUNCH, on == JNI_TRUE ? 1 : 0, 0, 0, in, out, nullptr); }
JF(void, arrBack)(JNIEnv*, jobject) { if (gEngine) gEngine->cmd(OP_ARR_BACK, 0, 0, 0, 0, 0, nullptr); }
JF(jlong, arrTaken)(JNIEnv*, jobject) { return gEngine ? (jlong)gEngine->arrTakenBits() : 0; }
JF(jint, arrPoll)(JNIEnv* env, jobject, jfloatArray out) {
    if (!gEngine) return 0;
    FA o(env, out); return gEngine->pollArrEvents(o.p, env->GetArrayLength(out) / 3);
}
JF(void, analyzerStats)(JNIEnv* env, jobject, jfloatArray out) { if (!gEngine) return; FA o(env, out); gEngine->analyzerStats(o.p); }
JF(void, analyzerScope)(JNIEnv* env, jobject, jfloatArray l, jfloatArray r, jint n) {
    if (!gEngine) return; FA a(env, l), b(env, r); gEngine->analyzerScope(a.p, b.p, n);
}
JF(void, analyzerEnable)(JNIEnv*, jobject, jboolean on) { if (gEngine) gEngine->analyzerOn.store(on == JNI_TRUE); }
JF(void, analyzerReset)(JNIEnv*, jobject) { if (gEngine) gEngine->analyzerReset(); }
JF(jint, sliceClip)(JNIEnv* env, jobject, jint t, jint s, jint mode, jint param, jfloat sens, jintArray out) {
    if (!gEngine || env->GetArrayLength(out) < 64) return 0;
    int tmp[64]; int n = gEngine->sliceClip(t, s, mode, param, sens, tmp); env->SetIntArrayRegion(out, 0, n, tmp); return n;
}
JF(jboolean, clipToSampler)(JNIEnv*, jobject, jint t, jint s, jint dt, jint root, jint playMode, jint sliceMode, jint param, jfloat sens) {
    if (!gEngine) return JNI_FALSE; return gEngine->clipToSampler(t, s, dt, root, playMode, sliceMode, param, sens) ? JNI_TRUE : JNI_FALSE;
}
JF(jboolean, splitStems)(JNIEnv* env, jobject, jint t, jint s, jintArray dst) {
    if (!gEngine) return JNI_FALSE;
    jint d[4]; env->GetIntArrayRegion(dst, 0, 4, d); return gEngine->splitStems(t, s, d) ? JNI_TRUE : JNI_FALSE;
}
JF(jint, waveformRange)(JNIEnv* env, jobject, jint t, jint s, jint from, jint to, jint bins, jfloatArray out) {
    if (!gEngine) return 0; FA o(env, out); if (env->GetArrayLength(out) < bins * 2) return 0; return gEngine->waveformRange(t, s, from, to, bins, o.p);
}
JF(jint, waveform)(JNIEnv* env, jobject, jint t, jint s, jint bins, jfloatArray out) {
    if (!gEngine) return 0; FA o(env, out); if (env->GetArrayLength(out) < bins * 2) return 0; return gEngine->waveform(t, s, bins, o.p);
}
JF(void, setArrExportStart)(JNIEnv*, jobject, jdouble b) { if (gEngine) gEngine->arrExportStart.store(b); }

// ------------------------------------------------------------------ музыкальная теория (UI-поток, см. Theory.h)
#include "Theory.h"
#include "MidiTools.h"
namespace {
std::string jstr(JNIEnv* env, jstring s) { if (!s) return ""; const char* c = env->GetStringUTFChars(s, nullptr); std::string r = c ? c : ""; if (c) env->ReleaseStringUTFChars(s, c); return r; }
}
JF(jstring, theoryScales)(JNIEnv* env, jobject) {
    std::string s; for (int i = 0; i < mdaw::theory::N_SCALES; i++) { if (i) s += "\n"; s += mdaw::theory::SCALES[i].name; }
    return env->NewStringUTF(s.c_str());
}
JF(jint, theoryScaleMask)(JNIEnv*, jobject, jint scale, jint root) { return mdaw::theory::scaleMask(scale, root); }
/** Диатонические аккорды тональности: строки "символ|римская цифра|функция|ноты через запятую". */
JF(jstring, theoryDiatonic)(JNIEnv* env, jobject, jint root, jint scale, jint ext) {
    using namespace mdaw::theory; std::string out;
    for (int d = 0; d < 7; d++) {
        mdaw::theory::Chord c; if (!diatonicChord(root, scale, d, ext, c)) continue;
        std::vector<int> p = chordPitches(c, 48 + c.root); if (!out.empty()) out += "\n";
        out += c.symbol + "|" + c.roman + "|" + c.func + "|";
        for (size_t i = 0; i < p.size(); i++) { if (i) out += ","; out += std::to_string(p[i]); }
    }
    return env->NewStringUTF(out.c_str());
}
/** spec: строки "ключ=значение" через \n: root, scale, prog, beats, voicing, octave, bass, arp, step, rhythm, vel, seed. out[0]=count, out[1]=lenBeats, далее (start,len,pitch,vel). */
JF(jstring, theoryBuild)(JNIEnv* env, jobject, jstring spec, jfloatArray out) {
    using namespace mdaw::theory; BuildSpec sp; std::string text = jstr(env, spec); size_t pos = 0;
    while (pos < text.size()) {
        size_t nl = text.find('\n', pos); if (nl == std::string::npos) nl = text.size();
        std::string line = text.substr(pos, nl - pos); pos = nl + 1; size_t eq = line.find('='); if (eq == std::string::npos) continue;
        std::string k = line.substr(0, eq), v = line.substr(eq + 1);
        if (k == "root") sp.root = std::atoi(v.c_str()); else if (k == "scale") sp.scale = std::atoi(v.c_str()); else if (k == "prog") sp.prog = v;
        else if (k == "beats") sp.beatsPer = (float)std::atof(v.c_str()); else if (k == "voicing") sp.voicing = std::atoi(v.c_str()); else if (k == "octave") sp.octave = std::atoi(v.c_str());
        else if (k == "bass") sp.bass = std::atoi(v.c_str()); else if (k == "arp") sp.arp = std::atoi(v.c_str()); else if (k == "step") sp.arpStep = (float)std::atof(v.c_str());
        else if (k == "rhythm") sp.rhythm = std::atoi(v.c_str()); else if (k == "vel") sp.vel = std::atoi(v.c_str()); else if (k == "seed") sp.seed = (unsigned)std::atoi(v.c_str());
    }
    sp.root = mod12(sp.root); if (sp.scale < 0 || sp.scale >= N_SCALES) sp.scale = 0; sp.beatsPer = std::max(0.5f, std::min(32.f, sp.beatsPer)); sp.arpStep = std::max(0.125f, std::min(2.f, sp.arpStep));
    std::vector<NoteOut> notes; float len = 4.f; std::string summary, err;
    if (!buildProgression(sp, notes, len, summary, err)) return env->NewStringUTF(("ERR " + err).c_str());
    FA o(env, out); int cap = (env->GetArrayLength(out) - 2) / 4; int n = std::min((int)notes.size(), cap);
    o.p[0] = (float)n; o.p[1] = len;
    for (int i = 0; i < n; i++) { o.p[2 + i * 4] = notes[i].start; o.p[3 + i * 4] = notes[i].len; o.p[4 + i * 4] = (float)notes[i].pitch; o.p[5 + i * 4] = (float)notes[i].vel; }
    return env->NewStringUTF(summary.c_str());
}
/** Анализ MIDI-клипа: data = (start,len,pitch,vel)*count. */
JF(jstring, theoryAnalyze)(JNIEnv* env, jobject, jfloatArray data, jint count, jfloat lenBeats, jfloat step) {
    using namespace mdaw::theory; FA d(env, data); std::vector<InNote> n;
    int cap = env->GetArrayLength(data) / 4; for (int i = 0; i < count && i < cap; i++) n.push_back({d.p[i * 4], d.p[i * 4 + 1], (int)d.p[i * 4 + 2]});
    return env->NewStringUTF(analyze(n, lenBeats, step).c_str());
}
JF(jstring, theoryDetect)(JNIEnv* env, jobject, jintArray pitches, jboolean flats) {
    using namespace mdaw::theory; int n = env->GetArrayLength(pitches); std::vector<jint> p(n > 0 ? n : 1); if (n > 0) env->GetIntArrayRegion(pitches, 0, n, p.data());
    std::vector<int> v(p.begin(), p.begin() + n); Detected d = detectChord(v, flats == JNI_TRUE);
    return env->NewStringUTF(d.ok ? d.name.c_str() : "?");
}

// ================= Анализаторы (Meters.h) =================
#include "Meters.h"
namespace {
mdaw::meters::Spectrum gSpec; std::vector<float> gTarget; bool gTargetOn = false; int gCapSr = 48000;
}
JF(void, metersFftSize)(JNIEnv*, jobject, jint n) { gSpec.setSize(n); }
JF(jint, metersFftSizeGet)(JNIEnv*, jobject) { return gSpec.fftN; }
JF(void, scopeSource)(JNIEnv*, jobject, jint src) { if (gEngine) gEngine->scopeSource.store(src < -1 ? -1 : src); }
JF(void, metersCfg)(JNIEnv*, jobject, jint channel, jfloat slope, jfloat attack, jfloat release, jfloat holdFall) {
    gSpec.channel = channel; gSpec.slopeDb = slope; gSpec.attack = attack; gSpec.release = release; gSpec.holdFall = holdFall;
}
// out: [0..255] текущий спектр дБ, [256..511] пик-холд, [512..767] целевая кривая (0 если нет), [768] самая громкая частота Гц, [769] её уровень, [770] нота 0..11 (-1 нет), [771] центы, [772] есть цель
JF(void, metersSpectrum)(JNIEnv* env, jobject, jfloatArray out, jboolean clearPeaks) {
    using namespace mdaw::meters; if (!gEngine || env->GetArrayLength(out) < 3 * NB + 5) return; const bool withS = env->GetArrayLength(out) >= 4 * NB + 5;
    static float l[FFT_MAX], r[FFT_MAX]; gEngine->analyzerScope(l, r, gSpec.fftN);
    if (clearPeaks == JNI_TRUE) gSpec.clearPeaks();
    gSpec.process(l, r); FA o(env, out);
    for (int i = 0; i < NB; i++) { o.p[i] = gSpec.cur[i]; o.p[NB + i] = gSpec.peak[i]; o.p[2 * NB + i] = gTargetOn ? gTarget[i] : 0.f; if (withS) o.p[3 * NB + 5 + i] = gSpec.channel == 5 ? gSpec.curS[i] : -120.f; }
    int cents = 0; const char* nm = noteName(gSpec.loudHz, &cents); int idx = -1;
    static const char* N[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
    for (int i = 0; i < 12; i++) if (std::strcmp(nm, N[i]) == 0) idx = i;
    o.p[3 * NB] = gSpec.loudHz; o.p[3 * NB + 1] = gSpec.loudDb; o.p[3 * NB + 2] = gSpec.loudHz > 0 ? (float)idx : -1.f; o.p[3 * NB + 3] = (float)cents; o.p[3 * NB + 4] = gTargetOn ? 1.f : 0.f;
}
JF(jboolean, metersTargetPcm)(JNIEnv* env, jobject, jfloatArray pcm, jint n, jfloat sr) {
    using namespace mdaw::meters; if (!pcm || n < FFT_N) return JNI_FALSE;
    FA a(env, pcm); gTarget.assign(NB, 0.f); targetFromPcm(a.p, n, sr, gSpec.slopeDb, gTarget.data()); gTargetOn = true; return JNI_TRUE;
}
// Целевая кривая из накопленного среднего спектра мастера («снимок референса»)
JF(jboolean, metersTargetFromAverage)(JNIEnv*, jobject) {
    using namespace mdaw::meters; if (gSpec.avgN < 5) return JNI_FALSE;
    gTarget.assign(NB, 0.f); double m = 0; for (int i = 0; i < NB; i++) m += gSpec.avg[i]; m /= NB; for (int i = 0; i < NB; i++) gTarget[i] = (float)(gSpec.avg[i] - m); gTargetOn = true; return JNI_TRUE;
}
JF(void, metersTargetClear)(JNIEnv*, jobject) { gTargetOn = false; }
JF(void, metersResetAverage)(JNIEnv*, jobject) { gSpec.resetAvg(); }
// out: points значений L, затем points значений R; hz[0] = найденная частота, hz[1] = длительность окна, секунды
JF(void, metersScope)(JNIEnv* env, jobject, jfloatArray out, jint points, jint winLen, jfloat periods, jboolean track, jfloatArray info) {
    using namespace mdaw::meters; if (!gEngine || points < 8 || points > 2048 || env->GetArrayLength(out) < 2 * points) return;
    static float l[8192], r[8192], a[2048], b[2048]; gEngine->scopeCopy(l, r, 8192);
    float hz = 0; float dur = scopeWindow(l, r, 8192, 48000.f, points, winLen, periods, track == JNI_TRUE, a, b, &hz);
    FA o(env, out); for (int i = 0; i < points; i++) { o.p[i] = a[i]; o.p[points + i] = b[i]; }
    if (info && env->GetArrayLength(info) >= 2) { FA f(env, info); f.p[0] = hz; f.p[1] = dur; }
}
// xs, ys, band — по n значений; mode 0 Scaled, 1 Linear, 2 Lissajous
JF(void, metersVector)(JNIEnv* env, jobject, jfloatArray xs, jfloatArray ys, jfloatArray band, jint n, jint mode) {
    using namespace mdaw::meters; if (!gEngine || n < 1 || n > 8192) return;
    static float l[8192], r[8192]; static uint8_t bd[8192]; static float x[8192], y[8192]; gEngine->analyzerScope(l, r, n);
    vectorPoints(l, r, n, mode, x, y, bd); FA a(env, xs), b(env, ys), c(env, band);
    for (int i = 0; i < n; i++) { a.p[i] = x[i]; b.p[i] = y[i]; c.p[i] = (float)bd[i]; }
}
// 0 mom, 1 short, 2 integrated, 3 true peak, 4 peakL, 5 peakR, 6 rmsL, 7 rmsR, 8 corr, 9 balance, 10 width, 11 LRA, 12 PLR, 13 crest, 14 maxPeakL, 15 maxPeakR
JF(void, metersStats)(JNIEnv* env, jobject, jfloatArray out) {
    using namespace mdaw::meters; if (!gEngine || env->GetArrayLength(out) < 16) return;
    mdaw::Analyzer& an = gEngine->analyzer(); FA o(env, out);
    static float l[4096], r[4096]; gEngine->analyzerScope(l, r, 4096); float bal, wid; balanceWidth(l, r, 4096, &bal, &wid);
    float integ = an.integrated(), tp = an.truePeakDb.load();
    o.p[0] = an.momentary.load(); o.p[1] = an.shortTerm.load(); o.p[2] = integ; o.p[3] = tp;
    o.p[4] = an.peakL.load(); o.p[5] = an.peakR.load(); o.p[6] = an.rmsL.load(); o.p[7] = an.rmsR.load();
    o.p[8] = an.corr.load(); o.p[9] = bal; o.p[10] = wid; o.p[11] = loudnessRange(an);
    o.p[12] = (integ > -100.f && tp > -100.f) ? tp - integ : 0.f;
    float mp = std::max(an.maxPeakL.load(), an.maxPeakR.load()), rm = 0.5f * (an.rmsL.load() + an.rmsR.load()); o.p[13] = (rm > -100.f && mp > -100.f) ? mp - rm : 0.f;
    o.p[14] = an.maxPeakL.load(); o.p[15] = an.maxPeakR.load();
}
// Последние cols колонок waveform (старые -> новые), по 5 значений: min, max, rms низ, rms середина, rms верх. Возвращает число колонок.
JF(jint, metersWave)(JNIEnv* env, jobject, jfloatArray out, jint cols) {
    if (!gEngine || cols < 1 || cols > mdaw::Analyzer::WCOLS || env->GetArrayLength(out) < cols * 5) return 0;
    mdaw::Analyzer& an = gEngine->analyzer(); int wc = an.wcol.load(std::memory_order_acquire); FA o(env, out);
    for (int i = 0; i < cols; i++) { int c = wc - cols + i; mdaw::Analyzer::Col k = c >= 0 ? an.cols[c & (mdaw::Analyzer::WCOLS - 1)] : mdaw::Analyzer::Col{0, 0, 0, 0, 0};
        o.p[5 * i] = k.mn > 1e8f ? 0.f : k.mn; o.p[5 * i + 1] = k.mx < -1e8f ? 0.f : k.mx; o.p[5 * i + 2] = k.lo; o.p[5 * i + 3] = k.mid; o.p[5 * i + 4] = k.hi; }
    return std::min(cols, wc);
}
// Side-колонки waveform ((L-R)/2): по 2 значения на колонку (min, max), те же колонки, что у metersWave.
JF(jint, metersWaveSide)(JNIEnv* env, jobject, jfloatArray out, jint cols) {
    if (!gEngine || cols < 1 || cols > mdaw::Analyzer::WCOLS || env->GetArrayLength(out) < cols * 2) return 0;
    mdaw::Analyzer& an = gEngine->analyzer(); int wc = an.wcol.load(std::memory_order_acquire); FA o(env, out);
    for (int i = 0; i < cols; i++) { int c = wc - cols + i; mdaw::Analyzer::Col k = c >= 0 ? an.cols[c & (mdaw::Analyzer::WCOLS - 1)] : mdaw::Analyzer::Col{0, 0, 0, 0, 0, 0, 0};
        o.p[2 * i] = k.smn > 1e8f ? 0.f : k.smn; o.p[2 * i + 1] = k.smx < -1e8f ? 0.f : k.smx; }
    return std::min(cols, wc);
}
// Включает захват последних seconds секунд (выделение один раз, на UI-потоке). seconds = 0 выключает запись.
JF(jboolean, metersCapture)(JNIEnv*, jobject, jint seconds, jint sr) {
    if (!gEngine) return JNI_FALSE; mdaw::Analyzer& an = gEngine->analyzer();
    if (seconds <= 0) { an.cap.store(nullptr); return JNI_TRUE; }
    static float* buf = nullptr; static int lenAlloc = 0; gCapSr = sr > 0 ? sr : 48000; int need = seconds * gCapSr;
    if (buf == nullptr || need > lenAlloc) { an.cap.store(nullptr); buf = new (std::nothrow) float[(size_t)need * 2]; if (!buf) return JNI_FALSE; lenAlloc = need; std::memset(buf, 0, sizeof(float) * (size_t)need * 2); }
    an.capPos.store(0); an.capLen.store(need); an.cap.store(buf); return JNI_TRUE;
}
JF(jint, metersSave)(JNIEnv* env, jobject, jstring path, jfloat seconds) {
    if (!gEngine) return -1; const char* p = env->GetStringUTFChars(path, nullptr); int n = mdaw::meters::saveCapture(gEngine->analyzer(), p, seconds, gCapSr); env->ReleaseStringUTFChars(path, p); return n;
}

#include "Params.h"
// ================= Tree Arrangement =================
JF(jboolean, setSections)(JNIEnv* env, jobject, jfloatArray data, jint count) {
    if (!gEngine) return JNI_FALSE; FA a(env, data); return gEngine->setSections(a.p, count) ? JNI_TRUE : JNI_FALSE;
}
// action: 0 on/off (a = 0/1), 1 launch, 2 queue, 3 branch, 4 fill (a = node, b = held), 5 stop
JF(void, sectionCmd)(JNIEnv*, jobject, jint action, jint a, jint b) {
    if (!gEngine) return;
    switch (action) {
        case 0: gEngine->cmd(mdaw::OP_SEC_ON, a, b, 0, 0, 0); break;
        case 1: gEngine->cmd(mdaw::OP_SEC_LAUNCH, a, 0, 0, 0, 0); break;
        case 2: gEngine->cmd(mdaw::OP_SEC_QUEUE, a, 0, 0, 0, 0); break;
        case 3: gEngine->cmd(mdaw::OP_SEC_BRANCH, a, 0, 0, 0, 0); break;
        case 4: gEngine->cmd(mdaw::OP_SEC_FILL, a, b, 0, 0, 0); break;
        case 5: gEngine->cmd(mdaw::OP_SEC_STOP, 0, 0, 0, 0, 0); break;
    }
}
JF(void, sectionState)(JNIEnv* env, jobject, jfloatArray out) { if (!gEngine || env->GetArrayLength(out) < 4) return; FA o(env, out); gEngine->getSectionState(o.p); }

// Аудио клипа (interleaved стерео, 48 кГц) для сохранения в WAV проекта; null, если клип не аудио
JF(jfloatArray, clipAudio)(JNIEnv* env, jobject, jint t, jint s, jint frames) {
    if (!gEngine || frames <= 0) return nullptr;
    std::vector<float> tmp((size_t)frames * 2); int n = gEngine->copyClipAudio(t, s, tmp.data(), frames); if (n <= 0) return nullptr;
    jfloatArray r = env->NewFloatArray(n * 2); env->SetFloatArrayRegion(r, 0, n * 2, tmp.data()); return r;
}

JF(jstring, paramHint)(JNIEnv* env, jobject, jint scope, jint idx, jboolean ru) {
    const mdaw::params::Desc* d = mdaw::params::find(scope, idx); return env->NewStringUTF(d ? mdaw::params::hintText(*d, ru == JNI_TRUE) : "");
}

// ================= Audio -> MIDI =================
#include "AudioToMidi.h"
// mode: 0 мелодия, 1 ударные. Возвращает число нот; out: (start, len, pitch, vel) на ноту, старт/длина в долях клипа.
JF(jint, audioToMidi)(JNIEnv* env, jobject, jint t, jint s, jint frames, jfloat lenBeats, jint mode, jfloat sens, jfloat grid, jint mask, jfloatArray out) {
    if (!gEngine || frames < 2048 || lenBeats <= 0.f) return 0;
    std::vector<float> st((size_t)frames * 2); int n = gEngine->copyClipAudio(t, s, st.data(), frames); if (n < 2048) return 0;
    std::vector<float> l(n), r(n); for (int i = 0; i < n; i++) { l[i] = st[2 * i]; r[i] = st[2 * i + 1]; }
    mdaw::a2m::Opts o; o.lenBeats = lenBeats; o.sens = sens; o.grid = grid; o.scaleMask = mask;
    std::vector<mdaw::a2m::Note> v = mode == 1 ? mdaw::a2m::drums(l.data(), r.data(), n, 48000, o) : mdaw::a2m::melody(l.data(), r.data(), n, 48000, o);
    int cap = env->GetArrayLength(out) / 4; int cnt = std::min((int)v.size(), cap); FA f(env, out);
    for (int i = 0; i < cnt; i++) { f.p[4 * i] = v[i].start; f.p[4 * i + 1] = v[i].len; f.p[4 * i + 2] = (float)v[i].pitch; f.p[4 * i + 3] = (float)v[i].vel; }
    return cnt;
}

#include <algorithm>
#include <cmath>
#include "MidiFile.h"
// Разбирает .mid: out[0] = число нот, out[1] = длина в долях (вверх до целого такта), out[2] = bpm, далее четвёрки (start, len, pitch, vel), до 512 нот (out >= 3 + 4*512). Возвращает число нот или -1.
JF(jint, midiParse)(JNIEnv* env, jobject, jbyteArray data, jfloatArray out) {
    int n = env->GetArrayLength(data); std::vector<uint8_t> d((size_t)n);
    if (n > 0) env->GetByteArrayRegion(data, 0, n, (jbyte*)d.data());
    smf::Song s; if (!smf::parse(d, s)) return -1;
    std::sort(s.notes.begin(), s.notes.end(), [](const smf::Note& a, const smf::Note& b) { return a.start < b.start; });
    FA o(env, out); int cap = std::min(512, (env->GetArrayLength(out) - 3) / 4); int cnt = std::min((int)s.notes.size(), cap);
    double end = 0; for (int i = 0; i < cnt; i++) { const smf::Note& q = s.notes[i]; o.p[3 + 4 * i] = (float)q.start; o.p[4 + 4 * i] = (float)q.len; o.p[5 + 4 * i] = (float)q.pitch; o.p[6 + 4 * i] = (float)q.vel; end = std::max(end, q.start + q.len); }
    o.p[0] = (float)cnt; o.p[1] = (float)(std::max(1.0, std::ceil(end / 4.0 - 1e-6)) * 4.0); o.p[2] = (float)s.bpm; return cnt;
}
// Собирает Standard MIDI File (Type 1). notes: (track, start, len, pitch, vel) на ноту, старт/длина в долях; names/channels - по дорожкам.
JF(jbyteArray, midiBuild)(JNIEnv* env, jobject, jdouble bpm, jint tsNum, jint tsDen, jstring title, jobjectArray names, jintArray channels, jfloatArray notes, jint count) {
    smf::Song s; s.bpm = bpm; s.tsNum = tsNum; s.tsDen = tsDen;
    const char* tt = env->GetStringUTFChars(title, nullptr); s.title = tt; env->ReleaseStringUTFChars(title, tt);
    int nt = env->GetArrayLength(names); jint* ch = env->GetIntArrayElements(channels, nullptr);
    for (int i = 0; i < nt; i++) { jstring js = (jstring)env->GetObjectArrayElement(names, i); const char* c = env->GetStringUTFChars(js, nullptr);
        smf::Track tr; tr.name = c; tr.channel = ch[i]; s.tracks.push_back(tr); env->ReleaseStringUTFChars(js, c); env->DeleteLocalRef(js); }
    env->ReleaseIntArrayElements(channels, ch, JNI_ABORT);
    { FA f(env, notes); int n = std::min((int)count, env->GetArrayLength(notes) / 5);
      for (int i = 0; i < n; i++) { const float* q = f.p + 5 * i; s.notes.push_back({(int)q[0], q[1], q[2], (int)q[3], (int)q[4]}); } }
    std::vector<uint8_t> b = smf::build(s); jbyteArray o = env->NewByteArray((jsize)b.size()); env->SetByteArrayRegion(o, 0, (jsize)b.size(), (const jbyte*)b.data()); return o;
}

#include "MidiMap.h"
static midimap::Mapper gMidiMap;
static std::atomic<int> gMidiTrack{-1};
static std::atomic<int> gMidiLastCc{-1};
JF(void, midiSetTrack)(JNIEnv*, jobject, jint t) { gMidiTrack.store(t); }
// Вызывается из потока MidiReceiver. Возвращает midimap::Kind (3 = Param, 4 = Learned: привязка создана).
JF(jint, midiIn)(JNIEnv*, jobject, jint status, jint d1, jint d2) {
    if (!gEngine) return 0;
    midimap::Out o = gMidiMap.handle((uint8_t)status, (uint8_t)d1, (uint8_t)d2); int t = gMidiTrack.load();
    switch (o.kind) {
        case midimap::NoteOn: if (t >= 0) gEngine->cmd(mdaw::OP_NOTE_ON, t, o.a, o.b, 0, 0); break;
        case midimap::NoteOff: if (t >= 0) gEngine->cmd(mdaw::OP_NOTE_OFF, t, o.a, 0, 0, 0); break;
        case midimap::AllOff: gEngine->cmd(mdaw::OP_ALL_OFF, 0, 0, 0, 0, 0); break;
        case midimap::Param: tdaw_param_set_norm(reinterpret_cast<TdawEngine*>(gEngine.get()), o.id, o.norm); gMidiLastCc.store(o.a); break;
        case midimap::Learned: tdaw_param_set_norm(reinterpret_cast<TdawEngine*>(gEngine.get()), o.id, o.norm); gMidiLastCc.store(o.a); break;
        default: break;
    }
    return (jint)o.kind;
}
JF(jint, midiLastCc)(JNIEnv*, jobject) { return gMidiLastCc.exchange(-1); }
JF(void, midiLearn)(JNIEnv*, jobject, jint id) { if (id == 0) gMidiMap.cancelLearn(); else gMidiMap.learn((uint32_t)id); }
JF(jint, midiLearning)(JNIEnv*, jobject) { return (jint)gMidiMap.learning(); }
JF(void, midiBind)(JNIEnv*, jobject, jint ch, jint cc, jint id) { gMidiMap.bind(ch, cc, (uint32_t)id); }
JF(void, midiUnbindId)(JNIEnv*, jobject, jint id) { gMidiMap.unbindId((uint32_t)id); }
JF(void, midiMapClear)(JNIEnv*, jobject) { gMidiMap.clear(); }
JF(jint, midiMapList)(JNIEnv* env, jobject, jintArray out) {
    jint* p = env->GetIntArrayElements(out, nullptr); int n = gMidiMap.list(p, env->GetArrayLength(out)); env->ReleaseIntArrayElements(out, p, 0); return n;
}
JF(jint, paramId)(JNIEnv*, jobject, jint scope, jint obj, jint idx) { return (jint)tdaw_param_id(scope, obj, idx); }
JF(jint, paramCount)(JNIEnv*, jobject, jint scope) { return tdaw_param_count(scope); }
JF(jstring, paramName)(JNIEnv* env, jobject, jint scope, jint index) { TdawParamInfo i; return env->NewStringUTF(tdaw_param_info(scope, index, &i) ? i.name : ""); }
JF(jint, paramIdx)(JNIEnv*, jobject, jint scope, jint index) { TdawParamInfo i; return tdaw_param_info(scope, index, &i) ? i.idx : -1; }

// Транзиенты клипа для режима Beats и отрисовки маркеров: detect - пересчёт (UI-поток), get - текущие позиции в кадрах исходника.
JF(jboolean, detectTransients)(JNIEnv*, jobject, jint t, jint s, jfloat sens) { return gEngine && gEngine->detectTransients(t, s, sens) ? JNI_TRUE : JNI_FALSE; }
JF(jint, getTransients)(JNIEnv* env, jobject, jint t, jint s, jfloatArray out) {
    if (!gEngine) return 0; FA o(env, out); return gEngine->getTransients(t, s, o.p, env->GetArrayLength(out));
}

JF(jboolean, cropClip)(JNIEnv*, jobject, jint t, jint s) { return gEngine && gEngine->cropClip(t, s) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, duplicateLoop)(JNIEnv*, jobject, jint t, jint s) { return gEngine && gEngine->duplicateLoop(t, s) ? JNI_TRUE : JNI_FALSE; }
JF(jboolean, swapClips)(JNIEnv*, jobject, jint t, jint s, jint t2, jint s2) { return gEngine && gEngine->swapClips(t, s, t2, s2) ? JNI_TRUE : JNI_FALSE; }

// ---- Genome: Sample Evolve (блокирующий вызов из фонового потока Kotlin; аудио-поток не затрагивается)
namespace { mdaw::gn::EvolveCtl gGnCtl; std::atomic<bool> gGnBusy{false}; }
JF(jint, genomeEvolve)(JNIEnv* env, jobject, jfloatArray target, jint n, jint sr, jfloatArray start, jint seed, jint gens, jfloatArray outGenes, jfloatArray errHist) {
    if (gGnBusy.exchange(true)) return -1;
    int note = -1;
    if (n >= 2048 && gens > 0 && gens <= 200) {
        FA t(env, target); FA s(env, start); FA og(env, outGenes); FA eh(env, errHist);
        if (env->GetArrayLength(start) >= mdaw::gn::NG && env->GetArrayLength(outGenes) >= mdaw::gn::NG && env->GetArrayLength(errHist) >= gens) {
            gGnCtl.cancel = false; gGnCtl.progress = 0;
            note = mdaw::gn::evolve(t.p, n, (float)sr, s.p, (uint32_t)seed, gens, 16, og.p, eh.p, &gGnCtl);
        }
    }
    gGnBusy = false; return note;
}
JF(jint, genomeProgress)(JNIEnv*, jobject) { return gGnCtl.progress.load(); }
JF(void, genomeCancel)(JNIEnv*, jobject) { gGnCtl.cancel = true; }

/** MIDI Tools: op, ноты n×4, параметры, маска гаммы, длина клипа; результат в out (до cap нот), возвращает число нот. */
extern "C" JNIEXPORT jint JNICALL Java_com_minidaw_app_Native_midiTool(JNIEnv* env, jobject, jint op, jfloatArray data, jint n, jfloatArray prm, jint mask, jfloat clipLen, jfloatArray out) {
    jfloat* d = env->GetFloatArrayElements(data, nullptr); jfloat* p = env->GetFloatArrayElements(prm, nullptr); jfloat* o = env->GetFloatArrayElements(out, nullptr);
    const int cap = env->GetArrayLength(out) / 4; const int m = mdaw::mt::run(op, d, std::min(n, env->GetArrayLength(data) / 4), p, mask, clipLen, o, cap);
    env->ReleaseFloatArrayElements(out, o, 0); env->ReleaseFloatArrayElements(prm, p, JNI_ABORT); env->ReleaseFloatArrayElements(data, d, JNI_ABORT);
    return m;
}

// ---- Harmony Engine / Capture MIDI
#include "Harmony.h"
/** Название аккорда по высотам (пусто, если не распознан). */
JF(jstring, harmDetect)(JNIEnv* env, jobject, jintArray pitches, jint n, jboolean flats) {
    jint* p = env->GetIntArrayElements(pitches, nullptr); const int m = std::min((int)n, (int)env->GetArrayLength(pitches));
    mdaw::hm::Detected d = mdaw::hm::detect(p, m, flats); env->ReleaseIntArrayElements(pitches, p, JNI_ABORT);
    return env->NewStringUTF(d.ok ? d.name : "");
}
/** Тональность по 12 весам классов высот: root + 16 * scale (0 мажор, 1 минор). */
JF(jint, harmKey)(JNIEnv* env, jobject, jfloatArray hist) {
    jfloat* h = env->GetFloatArrayElements(hist, nullptr); int r = 0, s = 0; mdaw::hm::detectKey(h, r, s); env->ReleaseFloatArrayElements(hist, h, JNI_ABORT); return r + 16 * s;
}
/** Высоты аккорда пэда; возвращает число нот (с учётом расположения, без голосоведения). */
JF(jint, harmPad)(JNIEnv* env, jobject, jint root, jint scale, jint ext, jboolean borrow, jint pad, jint voicing, jintArray out) {
    int c[mdaw::hm::MAXN]; int n = mdaw::hm::chordForPad(root, scale, borrow, pad, ext, c); mdaw::hm::applyVoicing(c, n, voicing);
    jint* o = env->GetIntArrayElements(out, nullptr); const int m = std::min(n, (int)env->GetArrayLength(out)); for (int i = 0; i < m; i++) o[i] = c[i]; env->ReleaseIntArrayElements(out, o, 0); return m;
}
/** spec: root, scale, ext, voicing, mode, arpDir, rate, strumMs, voiceLead, borrowed, gate, bpm, beatsPerChord. pads: 8 слотов (-1 пусто). */
JF(jint, harmExport)(JNIEnv* env, jobject, jfloatArray spec, jintArray pads, jfloatArray out) {
    jfloat* s = env->GetFloatArrayElements(spec, nullptr); jint* p = env->GetIntArrayElements(pads, nullptr); jfloat* o = env->GetFloatArrayElements(out, nullptr);
    mdaw::hm::ExportSpec sp{ (int)s[0], (int)s[1], (int)s[2], (int)s[3], (int)s[4], (int)s[5], (int)s[6], (int)s[7], s[8] > 0.5f, s[9] > 0.5f, s[10], s[11], (int)s[12] };
    const int n = mdaw::hm::exportProgression(sp, p, std::min(8, (int)env->GetArrayLength(pads)), o, env->GetArrayLength(out) / 4);
    env->ReleaseFloatArrayElements(out, o, 0); env->ReleaseIntArrayElements(pads, p, JNI_ABORT); env->ReleaseFloatArrayElements(spec, s, JNI_ABORT); return n;
}
/** Capture MIDI: ноты дорожки из кольца в виде [start,len,pitch,vel]; lenOut[0] = длина клипа в долях. */
JF(jint, captureGet)(JNIEnv* env, jobject, jint trk, jfloatArray out, jfloatArray lenOut) {
    if (!gEngine) return 0; jfloat* o = env->GetFloatArrayElements(out, nullptr); float L = 0.f;
    const int n = gEngine->captureGet(trk, o, env->GetArrayLength(out) / 4, &L); env->ReleaseFloatArrayElements(out, o, 0);
    jfloat* l = env->GetFloatArrayElements(lenOut, nullptr); l[0] = L; env->ReleaseFloatArrayElements(lenOut, l, 0); return n;
}

JF(jint, harmLast)(JNIEnv* env, jobject, jint trk, jintArray out) {
    if (!gEngine) return 0; jint* o = env->GetIntArrayElements(out, nullptr); int tmp[mdaw::hm::MAXN];
    const int n = gEngine->harmLast(trk, tmp, std::min((int)mdaw::hm::MAXN, (int)env->GetArrayLength(out))); for (int i = 0; i < n; i++) o[i] = tmp[i];
    env->ReleaseIntArrayElements(out, o, 0); return n;
}
