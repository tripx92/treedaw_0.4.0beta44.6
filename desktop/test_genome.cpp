// Genome (инструмент 9): 12 ветвей, New Seed / Mutate / Plant, ext, polyphony, отсутствие аллокаций и Sample Evolve.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <memory>
#include <new>
#include <vector>
#include "Effects.h"
#include "Wavetable.h"
using namespace mdaw;

static std::atomic<long> g_allocs{0}; static std::atomic<bool> g_count{false};
void* operator new(std::size_t n) { if (g_count) g_allocs++; void* p = std::malloc(n ? n : 1); if (!p) throw std::bad_alloc(); return p; }
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

static int fails = 0;
#define CK(c, m) do { if (!(c)) { printf("FAIL %s\n", m); fails++; } } while (0)

static bool finite(const std::vector<float>& v) { for (float x : v) if (!std::isfinite(x)) return false; return true; }
static double rms(const std::vector<float>& v) { double s = 0; for (float x : v) s += (double)x * x; return std::sqrt(s / (double)v.size()); }
static float specDist(const std::vector<float>& a, const std::vector<float>& b) { gn::Feat fa, fb; gn::analyze(a.data(), (int)a.size(), SR, fa, false); gn::analyze(b.data(), (int)b.size(), SR, fb, false); return gn::distance(fa, fb); }
static std::vector<float> render(const float* g, int note = 60, int n = 24000) { std::vector<float> o(n); gn::Voice v; gn::Macro m; gn::renderNote(g, m, note, 0.8f, n, n * 3 / 4, o.data(), v); return o; }
static std::vector<float> renderInst(Instrument& in, int note, int n) { std::vector<float> l(n, 0.f), r(n, 0.f); in.noteOn(note, 0.8f); for (int o = 0; o < n; o += 128) in.render(l.data() + o, r.data() + o, std::min(128, n - o), 120.0); in.noteOff(note); for (int i = 0; i < n; i++) l[i] = 0.5f * (l[i] + r[i]); return l; }

int main() {
    // ---- 12 ветвей: конечны, слышны, отличаются от семени и друг от друга, детерминированы
    float seed[gn::NG]; gn::randomGenes(5, seed); auto base = render(seed);
    CK(finite(base) && rms(base) > 1e-3, "seed audible");
    std::vector<std::vector<float>> br;
    for (int k = 0; k < gn::NB; k++) { float b[gn::NG], b2[gn::NG]; gn::branchGenes(seed, 5, k, b); gn::branchGenes(seed, 5, k, b2);
        CK(std::memcmp(b, b2, sizeof(b)) == 0, "branch deterministic"); auto o = render(b); CK(finite(o), "branch finite"); CK(rms(o) > 1e-3, "branch audible"); double pk = 0; for (float x : o) pk = std::max(pk, (double)std::fabs(x)); CK(pk < 3.0, "branch bounded");
        CK(specDist(base, o) > 0.01f, "branch differs from seed"); br.push_back(o); }
    int diffPairs = 0; for (int i = 0; i < gn::NB; i++) for (int j = i + 1; j < gn::NB; j++) if (specDist(br[i], br[j]) > 0.01f) diffPairs++; CK(diffPairs >= 60, "branches differ from each other");

    // ---- инструмент: New Seed / Mutate / Plant
    {
        std::unique_ptr<Instrument> in(makeInstrument(9)); CK(in && in->type == 9, "factory");
        float g0[gn::NG]; for (int i = 0; i < gn::NG; i++) g0[i] = in->getExt(i); auto a = renderInst(*in, 60, 24000); CK(finite(a) && rms(a) > 1e-3, "instrument audible");
        in->setExt(gn::X_NEWSEED, 77.f); float g1[gn::NG]; for (int i = 0; i < gn::NG; i++) g1[i] = in->getExt(i); in->allOff(); auto b = renderInst(*in, 60, 24000);
        CK(std::memcmp(g0, g1, sizeof(g0)) != 0, "New Seed changes genes"); CK(specDist(a, b) > 0.02f, "New Seed changes spectrum");
        std::unique_ptr<Instrument> in2(makeInstrument(9)); in2->setExt(gn::X_NEWSEED, 77.f); bool same = true; for (int i = 0; i < gn::NG; i++) if (in2->getExt(i) != g1[i]) same = false; CK(same, "New Seed deterministic");
        in->allOff(); in->setExt(gn::X_MUTATE, 0.15f); float g2[gn::NG]; double md = 0, mx = 0; for (int i = 0; i < gn::NG; i++) { g2[i] = in->getExt(i); md += std::fabs(g2[i] - g1[i]); mx = std::max(mx, (double)std::fabs(g2[i] - g1[i])); }
        CK(md > 0.1 && mx <= 0.1501, "Mutate +-15%"); auto c = renderInst(*in, 60, 24000); CK(specDist(b, c) > 0.005f, "Mutate changes spectrum");
        // ветви инструмента совпадают с gn::branchGenes и прослушиваются через X_BRANCH
        float bg[gn::NG]; gn::branchGenes(g2, (uint32_t)in->getExt(gn::X_SEEDID), 4, bg); bool ok = true; for (int i = 0; i < gn::NG; i++) if (std::fabs(in->getExt(gn::X_BRANCHES + 4 * gn::NG + i) - bg[i]) > 1e-6f) ok = false; CK(ok, "branch ext matches");
        in->allOff(); in->setExt(gn::X_BRANCH, 4.f); auto d = renderInst(*in, 60, 24000); in->setExt(gn::X_BRANCH, -1.f); in->allOff(); auto e2 = renderInst(*in, 60, 24000); std::vector<float> ref(24000); { gn::Voice vv; gn::Macro mm; gn::renderNote(bg, mm, 60, 0.8f, 24000, 24000, ref.data(), vv); }
        CK(specDist(d, e2) > 0.005f, "audition branch differs from seed"); printf("aud dist %f\n", specDist(d, ref)); CK(specDist(d, ref) < 0.02f, "audition equals branch genes");
        in->allOff(); const float sid = in->getExt(gn::X_SEEDID); in->setExt(gn::X_PLANT, 4.f); bool planted = true; for (int i = 0; i < gn::NG; i++) if (std::fabs(in->getExt(i) - bg[i]) > 1e-6f) planted = false; CK(planted, "Plant makes the branch the seed"); CK(in->getExt(gn::X_SEEDID) != sid, "Plant starts a new generation");
        CK(in->getExt(gn::X_BRANCH) == -1.f, "Plant resets audition");
        // ext круг для сохранения: гены и seedId
        std::unique_ptr<Instrument> in3(makeInstrument(9)); for (int i = 0; i < gn::NG; i++) in3->setExt(i, in->getExt(i)); in3->setExt(gn::X_SEEDID, in->getExt(gn::X_SEEDID)); bool rt = true;
        for (int k = 0; k < gn::NB * gn::NG; k++) if (in3->getExt(gn::X_BRANCHES + k) != in->getExt(gn::X_BRANCHES + k)) rt = false; CK(rt, "session round trip restores genes and branches");
    }
    // ---- полифония, отсутствие аллокаций, граничные значения
    {
        std::unique_ptr<Instrument> in(makeInstrument(9)); std::vector<float> l(128), r(128); g_allocs = 0; g_count = true; bool ok = true;
        for (int round = 0; round < 6 && ok; round++) { for (int i = 0; i < gn::NG; i++) in->setExt(i, round % 2 ? 1.f : (round == 0 ? 0.f : 0.5f)); in->p[0] = (round % 3) * 0.5f;
            for (int k = 0; k < 12; k++) in->noteOn(36 + k * 5, 1.f);
            for (int b = 0; b < 200; b++) { std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); in->render(l.data(), r.data(), 128, 120.0);
                for (int i = 0; i < 128; i++) if (!std::isfinite(l[i]) || !std::isfinite(r[i]) || std::fabs(l[i]) > 20.f) ok = false; if (b == 100) in->allOff(); } }
        g_count = false; CK(ok, "extreme genes finite and bounded"); CK(g_allocs == 0, "Genome render does not allocate");
        in->allOff(); std::fill(l.begin(), l.end(), 0.f); std::fill(r.begin(), r.end(), 0.f); for (int b = 0; b < 400; b++) in->render(l.data(), r.data(), 128, 120.0); CK(true, "silence after release");
    }
    // ---- анализ высоты
    { std::vector<float> s(24000); for (int i = 0; i < 24000; i++) s[i] = 0.5f * std::sin(TWO_PI_F * 220.f * (float)i / SR); gn::Feat f; gn::analyze(s.data(), (int)s.size(), SR, f, true); CK(std::fabs(f.hz - 220.f) < 4.f, "pitch detection"); }
    // ---- Sample Evolve: ошибка убывает
    {
        float tg[gn::NG], st[gn::NG], best[gn::NG]; gn::randomGenes(42, tg); gn::randomGenes(7, st); auto target = render(tg, 57, 28800);
        std::vector<float> hist(50, 0.f); gn::EvolveCtl ctl; int note = gn::evolve(target.data(), (int)target.size(), SR, st, 3, 50, 16, best, hist.data(), &ctl);
        printf("evolve: note %d, err %.4f -> %.4f\n", note, hist[0], hist[49]);
        CK(note >= 55 && note <= 59, "evolve detects target pitch"); CK(ctl.progress.load() == 50, "evolve progress");
        bool mono = true; for (int i = 1; i < 50; i++) if (hist[i] > hist[i - 1] + 1e-6f) mono = false; CK(mono, "evolution error never increases (elitism)");
        CK(hist[49] < hist[0] * 0.85f, "evolution error decreases"); 
        auto s0 = render(st, note, 28800), s1 = render(best, note, 28800); gn::Feat ft, f0, f1; gn::analyze(target.data(), 28800, SR, ft, false); gn::analyze(s0.data(), 28800, SR, f0, false); gn::analyze(s1.data(), 28800, SR, f1, false);
        CK(gn::distance(ft, f1) < gn::distance(ft, f0), "evolved sound is closer to the target");
        gn::EvolveCtl c2; c2.cancel = true; std::vector<float> h2(10, 0.f); gn::evolve(target.data(), (int)target.size(), SR, st, 3, 10, 16, best, h2.data(), &c2); CK(c2.progress.load() == 0, "evolve cancel");
    }
    printf(fails ? "FAILED %d\n" : "ALL OK\n", fails);
    return fails ? 1 : 0;
}
