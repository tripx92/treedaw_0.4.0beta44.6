#pragma once
// Границы клипа Start / Loop / End в музыкальном формате Такт.Доля.Шестнадцатая (4/4, 1.1.1 = 0.0 четвертных долей)
// и кусочно-линейная карта времени Warp-маркеров. Чистые функции без аллокаций (безопасны для аудио-потока).
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
namespace clipb {
struct BBS { int bar, beat, sixteenth; };
inline double bbsToBeats(int bar, int beat, int six) { return (bar - 1) * 4.0 + (beat - 1) + (six - 1) * 0.25; }
inline BBS beatsToBbs(double b) {
    long s = std::lround(std::max(0.0, b) * 4.0);   // шестнадцатые
    return { (int)(s / 16) + 1, (int)((s / 4) % 4) + 1, (int)(s % 4) + 1 };
}
// "2.3.1", "2 3 1", "2,3,1"; неполная запись: "3" = такт, "3.2" = такт.доля. false при мусоре.
inline bool parseBbs(const char* str, double* out) {
    int v[3] = {1, 1, 1}; int n = 0; const char* p = str;
    while (*p && n < 3) {
        while (*p == ' ' || *p == '.' || *p == ',' || *p == ':') p++;
        if (!*p) break;
        if (*p < '0' || *p > '9') return false;
        long x = 0; while (*p >= '0' && *p <= '9') { x = x * 10 + (*p - '0'); if (x > 100000) return false; p++; }
        v[n++] = (int)x;
    }
    while (*p == ' ') p++;
    if (n == 0 || *p) return false;
    if (v[0] < 1 || v[1] < 1 || v[1] > 4 || v[2] < 1 || v[2] > 4) return false;
    *out = bbsToBeats(v[0], v[1], v[2]); return true;
}
// Гарантирует 0 <= Start <= Loop < End <= maxLen (минимум 1/16 между Loop и End). Возвращает true, если пришлось поправить.
inline bool validate(double& start, double& loop, double& end, double maxLen) {
    const double eps = 0.25; double s0 = start, l0 = loop, e0 = end;
    maxLen = std::max(maxLen, eps);
    end = std::min(std::max(end, eps), maxLen);
    loop = std::min(std::max(loop, 0.0), end - eps);
    start = std::min(std::max(start, 0.0), loop);
    return s0 != start || l0 != loop || e0 != end;
}
// Кусочно-линейная карта "позиция в источнике (доли) -> позиция в клипе (доли)" по маркерам (src[i], dst[i]) с возрастанием по обоим осям.
inline double warpMap(const double* src, const double* dst, int n, double s) {
    if (n <= 0) return s;
    if (s <= src[0]) return dst[0] + (s - src[0]);
    for (int i = 1; i < n; i++) if (s <= src[i]) { double d = src[i] - src[i - 1]; return d > 1e-12 ? dst[i - 1] + (s - src[i - 1]) * (dst[i] - dst[i - 1]) / d : dst[i]; }
    return dst[n - 1] + (s - src[n - 1]);
}
inline double warpInv(const double* src, const double* dst, int n, double b) {
    if (n <= 0) return b;
    if (b <= dst[0]) return src[0] + (b - dst[0]);
    for (int i = 1; i < n; i++) if (b <= dst[i]) { double d = dst[i] - dst[i - 1]; return d > 1e-12 ? src[i - 1] + (b - dst[i - 1]) * (src[i] - src[i - 1]) / d : src[i]; }
    return src[n - 1] + (b - dst[n - 1]);
}
// Позиция воспроизведения с учётом петли [loop, end): до первого прохода end идёт линейно от start, затем зациклено.
inline double loopPos(double t, double start, double loop, double end, bool loopOn) {
    double p = start + t;
    if (!loopOn || end <= loop) return p;
    if (p < end) return p;
    return loop + std::fmod(p - loop, end - loop);
}
}
