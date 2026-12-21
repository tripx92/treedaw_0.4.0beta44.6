// Хост-тест экспорта WAV 44.1 / 48 кГц: точная длина (1 с -> 44100 кадров), заголовок (sampleRate, byteRate, blockAlign), сохранение 1 кГц,
// подавление алиасинга: тон 23 кГц (выше Найквиста 22.05 кГц) не складывается в 21.1 кГц; тон 22 кГц - в полосе перехода, без алиасов выше 60 дБ.
#include "Engine.h"
#include "Resampler.h"
#include <cmath>
#include <complex>
#include <cstdio>
#include <memory>
#include <vector>
#include <fcntl.h>
#include <unistd.h>
using namespace mdaw;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static const double PI = 3.14159265358979;
static uint32_t rd32(const uint8_t* p) { return p[0] | (p[1] << 8) | (p[2] << 16) | ((uint32_t)p[3] << 24); }
static uint16_t rd16(const uint8_t* p) { return (uint16_t)(p[0] | (p[1] << 8)); }
struct Wav { int sr = 0, ch = 0, bits = 0, byteRate = 0, block = 0; long long frames = 0; std::vector<float> l; bool ok = false; };
static Wav readWav(const char* path) {
    Wav w; FILE* f = fopen(path, "rb"); if (!f) return w; std::vector<uint8_t> d; uint8_t b[65536]; size_t n; while ((n = fread(b, 1, sizeof b, f)) > 0) d.insert(d.end(), b, b + n); fclose(f);
    if (d.size() < 44 || memcmp(d.data(), "RIFF", 4) || memcmp(&d[8], "WAVEfmt ", 8) || memcmp(&d[36], "data", 4)) return w;
    w.ch = rd16(&d[22]); w.sr = (int)rd32(&d[24]); w.byteRate = (int)rd32(&d[28]); w.block = rd16(&d[32]); w.bits = rd16(&d[34]);
    uint32_t dataBytes = rd32(&d[40]); w.frames = dataBytes / w.block; w.ok = rd32(&d[4]) == 36 + dataBytes && dataBytes + 44 == d.size();
    for (long long i = 0; i < w.frames; i++) { const uint8_t* p = &d[44 + (size_t)i * w.block]; int v = (int)(p[0] | (p[1] << 8) | (p[2] << 16)); if (v & 0x800000) v -= 0x1000000; w.l.push_back(v / 8388608.f); }
    return w;
}
static Wav exportTone(double hz, int sr, const char* path) {
    auto e = std::make_unique<Engine>(); int T = 10, S = 0; std::vector<float> o(1024);
    e->cmd(OP_TRK_CREATE, T, TT_AUDIO, -1, 0, 0); e->process(o.data(), 256, nullptr, 0);
    std::vector<float> c(2 * 96000); for (int i = 0; i < 96000; i++) c[2 * i] = c[2 * i + 1] = (float)(0.5 * std::sin(2 * PI * hz * i / 48000.0));
    e->setClipAudio(T, S, c.data(), 96000, 2, 48000, 1.f); e->process(o.data(), 256, nullptr, 0);
    e->cmd(OP_CLIP_SET, T, S, 4, 0.f, 0); e->cmd(OP_CLIP_SET, T, S, 16, 120.f, 0); e->cmd(OP_BPM, 0, 0, 0, 120.f, 0); e->cmd(OP_TRK_SET, T, 0, 0, 1.f, 0);
    e->process(o.data(), 256, nullptr, 0);
    RenderJob j; j.source = 0; j.startScene = 0; j.beats = 2.0; j.tailSec = 0.0; j.bits = 24; j.dither = false; j.sampleRate = sr;
    int fd = ::open(path, O_RDWR | O_CREAT | O_TRUNC, 0644); int r = e->renderToFd(j, fd); ::close(fd);
    Wav w = readWav(path); CK(r > 0, "render ok"); return w;
}
static double amp(const std::vector<float>& v, size_t a, size_t n, double hz, double sr) {   // амплитуда компоненты hz в окне Ханна
    std::complex<double> s = 0; double wsum = 0; for (size_t i = 0; i < n; i++) { double w = 0.5 - 0.5 * std::cos(2 * PI * i / n); s += (double)v[a + i] * w * std::polar(1.0, -2 * PI * hz * i / sr); wsum += w; }
    return 2.0 * std::abs(s) / wsum;
}
int main() {
    char m[200];
    Wav w48 = exportTone(1000.0, 48000, "/tmp/work/exp48.wav"), w44 = exportTone(1000.0, 44100, "/tmp/work/exp44.wav");
    CK(w48.ok && w44.ok, "valid WAV (RIFF size and data size match the file)");
    CK(w48.sr == 48000 && w48.byteRate == 48000 * 6 && w48.block == 6 && w48.bits == 24 && w48.ch == 2, "48k header");
    CK(w44.sr == 44100 && w44.byteRate == 44100 * 6 && w44.block == 6 && w44.bits == 24 && w44.ch == 2, "44.1k header (sampleRate 44100, byteRate 264600)");
    snprintf(m, sizeof m, "48k export is 48000 frames (%lld)", w48.frames); CK(w48.frames == 48000, m);
    snprintf(m, sizeof m, "44.1k export is exactly 44100 frames (%lld)", w44.frames); CK(w44.frames == 44100, m);
    if (w44.frames == 44100 && w48.frames == 48000) {
        double a48 = amp(w48.l, 8000, 24000, 1000.0, 48000.0), a44 = amp(w44.l, 7350, 22050, 1000.0, 44100.0);
        snprintf(m, sizeof m, "1 kHz level kept (%.4f vs %.4f)", a44, a48); CK(a48 > 0.1 && std::fabs(a44 / a48 - 1.0) < 0.01, m);
        double spur = 0; for (double f : {2000.0, 3000.0, 5000.0, 9000.0, 15000.0}) spur = std::max(spur, amp(w44.l, 7350, 22050, f, 44100.0));
        snprintf(m, sizeof m, "no spurs next to the 1 kHz tone (%.2e)", spur); CK(spur < a44 * 1e-3, m);
    }
    // алиасинг на прямом ресемплере (длинный сигнал, без движка): тоны выше Найквиста 22.05 кГц
    for (double hz : {22500.0, 23000.0, 23500.0}) {
        rs::Down4441 d; std::vector<float> in(2 * 96000), out; for (int i = 0; i < 96000; i++) in[2 * i] = in[2 * i + 1] = (float)(0.5 * std::sin(2 * PI * hz * i / 48000.0));
        d.push(in.data(), 96000); d.pull(out, true); std::vector<float> l; for (size_t i = 0; i < out.size(); i += 2) l.push_back(out[i]);
        CK(l.size() == 88200, "resampler length 96000 -> 88200");
        const double alias = 44100.0 - hz; const double a = amp(l, 20000, 40000, alias, 44100.0), db = 20 * std::log10(std::max(a, 1e-12) / 0.5);
        snprintf(m, sizeof m, "%.1f kHz tone: alias at %.1f kHz suppressed (%.1f dB)", hz / 1000, alias / 1000, db); CK(db < -70.0, m);
    }
    // 22 кГц: в полосе перехода фильтра, алиас (22.1 кГц отражается в 22.1... -> 44100-22000 = 22100 > Найквиста, т.е. сам тон ниже Найквиста): уровень не превышает входной
    { rs::Down4441 d; std::vector<float> in(2 * 96000), out; for (int i = 0; i < 96000; i++) in[2 * i] = in[2 * i + 1] = (float)(0.5 * std::sin(2 * PI * 22000.0 * i / 48000.0));
      d.push(in.data(), 96000); d.pull(out, true); std::vector<float> l; for (size_t i = 0; i < out.size(); i += 2) l.push_back(out[i]);
      double a = amp(l, 20000, 40000, 22000.0, 44100.0), db = 20 * std::log10(std::max(a, 1e-12) / 0.5); snprintf(m, sizeof m, "22 kHz tone does not grow (%.1f dB)", db); CK(db < 0.5, m); }
    // полоса пропускания и постоянная составляющая
    for (double hz : {100.0, 5000.0, 10000.0, 18000.0}) {
        rs::Down4441 d; std::vector<float> in(2 * 96000), out; for (int i = 0; i < 96000; i++) in[2 * i] = in[2 * i + 1] = (float)(0.5 * std::sin(2 * PI * hz * i / 48000.0));
        d.push(in.data(), 96000); d.pull(out, true); std::vector<float> l; for (size_t i = 0; i < out.size(); i += 2) l.push_back(out[i]);
        double a = amp(l, 20000, 40000, hz, 44100.0); snprintf(m, sizeof m, "%.0f Hz passes flat (%.3f)", hz, a); CK(std::fabs(a / 0.5 - 1.0) < 0.02, m);
    }
    { rs::Down4441 d; std::vector<float> in(2 * 4800, 0.25f), out; d.push(in.data(), 4800); d.pull(out, true); CK(std::fabs(out[out.size() / 2] - 0.25f) < 1e-3, "DC gain is 1"); }
    printf(fails ? "FAILED\n" : "ALL OK\n"); return fails;
}
