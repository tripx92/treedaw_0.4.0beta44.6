// Хост-тест границ клипа Start/Loop/End (1.1.1), валидации и кусочно-линейной карты Warp-маркеров.
#include <cstdio>
#include <cmath>
#include "ClipBounds.h"
using namespace clipb;
static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)
static bool nr(double a, double b) { return std::fabs(a - b) < 1e-9; }
int main() {
    CK(nr(bbsToBeats(1, 1, 1), 0.0), "1.1.1 = 0");
    CK(nr(bbsToBeats(2, 3, 1), 6.0), "2.3.1 = 6 beats");
    CK(nr(bbsToBeats(1, 1, 2), 0.25), "1.1.2 = 0.25");
    CK(nr(bbsToBeats(3, 2, 4), 8 + 1 + 0.75), "3.2.4");
    for (double b = 0; b < 64; b += 0.25) { BBS x = beatsToBbs(b); CK(nr(bbsToBeats(x.bar, x.beat, x.sixteenth), b), "roundtrip"); }
    double v;
    CK(parseBbs("2.3.1", &v) && nr(v, 6.0), "parse 2.3.1");
    CK(parseBbs("2 3 1", &v) && nr(v, 6.0), "parse spaces");
    CK(parseBbs("2,3,1", &v) && nr(v, 6.0), "parse commas");
    CK(parseBbs("5", &v) && nr(v, 16.0), "parse bar only");
    CK(parseBbs("1.2", &v) && nr(v, 1.0), "parse bar.beat");
    CK(!parseBbs("", &v) && !parseBbs("abc", &v) && !parseBbs("1.5.1", &v) && !parseBbs("0.1.1", &v) && !parseBbs("1.1.1 x", &v), "parse rejects garbage");
    double s = 5, l = 3, e = 2; CK(validate(s, l, e, 16) && s <= l && l < e && e <= 16 && s >= 0, "validate order");
    s = -1; l = 0; e = 100; validate(s, l, e, 8); CK(nr(s, 0) && nr(e, 8), "validate clamp to length");
    s = 0; l = 7.9; e = 8; validate(s, l, e, 8); CK(l <= e - 0.25, "loop < end by 1/16");
    s = 1; l = 2; e = 4; CK(!validate(s, l, e, 8), "valid stays");
    // маркеры: два участка по 4 доли источника; первый сжат вдвое (4 -> 2), второй растянут вдвое (4 -> 8)
    double src[3] = {0, 4, 8}, dst[3] = {0, 2, 10};
    CK(nr(warpMap(src, dst, 3, 2), 1), "compress x2");
    CK(nr(warpMap(src, dst, 3, 4), 2), "marker exact");
    CK(nr(warpMap(src, dst, 3, 6), 6), "stretch x2");
    CK(nr(warpMap(src, dst, 3, 8), 10), "last marker");
    CK(nr(warpMap(src, dst, 3, 9), 11), "after last: slope 1");
    for (double x = 0; x <= 9; x += 0.37) CK(std::fabs(warpInv(src, dst, 3, warpMap(src, dst, 3, x)) - x) < 1e-9, "inverse");
    CK(nr(warpMap(src, dst, 0, 3.3), 3.3), "no markers = identity");
    // петля 4..8 при старте 1: после end возвращаемся в loop
    CK(nr(loopPos(0, 1, 4, 8, true), 1), "start");
    CK(nr(loopPos(7, 1, 4, 8, true), 4), "reaches end -> wraps to loop");
    CK(nr(loopPos(9, 1, 4, 8, true), 4 + 2), "past end wraps (1+9=10 -> 4+(10-4)%4=6)");
    CK(nr(loopPos(30, 1, 4, 8, true), 4 + std::fmod(27.0, 4.0)), "multi wrap");
    CK(nr(loopPos(9, 1, 4, 8, false), 10), "loop off runs on");
    printf(fails ? "FAILED %d\n" : "ALL OK\n", fails); return fails ? 1 : 0;
}
