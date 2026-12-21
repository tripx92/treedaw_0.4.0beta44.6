package com.minidaw.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/**
 * Sound Similarity «≈»: 16-мерный вектор признаков аудиофайла и сходство 0..100 %.
 * Вектор: [0] log10(длительность, с), [1] crest (RMS/пик), [2] ZCR, [3] центроид, [4] rolloff 85 %, [5..15] 11 L2-нормированных логарифмических полос 40 Гц .. 16 кГц.
 * Центроид и rolloff хранятся как log10(Гц)/4.5. Кэш: cacheDir/sim_index.json (ключ путь + размер + mtime). Всё считается в Dispatchers.Default.
 */
object Similarity {
    const val DIM = 16; private const val NBANDS = 11; private const val FN = 2048

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size; var j = 0
        for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len; val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci; val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Признаки из моно-сигнала [mono] (frames отсчётов, частота rate). */
    fun features(mono: FloatArray, frames: Int, rate: Int): FloatArray {
        val f = FloatArray(DIM); if (frames < 64 || rate <= 0) return f
        var pk = 1e-9; var e = 0.0; var zc = 0
        for (i in 0 until frames) { val a = abs(mono[i].toDouble()); if (a > pk) pk = a; e += a * a; if (i > 0 && (mono[i] >= 0f) != (mono[i - 1] >= 0f)) zc++ }
        val rms = sqrt(e / frames)
        f[0] = log10(frames.toDouble() / rate + 1e-3).toFloat(); f[1] = (rms / pk).toFloat(); f[2] = zc.toFloat() / frames
        val win = DoubleArray(FN) { 0.5 - 0.5 * cos(2.0 * PI * it / (FN - 1)) }
        val mag = DoubleArray(FN / 2); var nf = 0
        val maxF = 48; val hop = max(FN, (frames - FN) / maxF.coerceAtLeast(1))
        var s = 0; val re = DoubleArray(FN); val im = DoubleArray(FN)
        while (s + FN <= frames && nf < maxF) {
            for (i in 0 until FN) { re[i] = mono[s + i] * win[i]; im[i] = 0.0 }
            fft(re, im); for (k in 0 until FN / 2) mag[k] += sqrt(re[k] * re[k] + im[k] * im[k]); nf++; s += hop
        }
        if (nf == 0) { for (i in 0 until min(frames, FN)) re[i] = mono[i] * win[i]; for (i in min(frames, FN) until FN) re[i] = 0.0; java.util.Arrays.fill(im, 0.0)
            fft(re, im); for (k in 0 until FN / 2) mag[k] = sqrt(re[k] * re[k] + im[k] * im[k]); nf = 1 }
        for (k in mag.indices) mag[k] = mag[k] / nf
        val bin = rate.toDouble() / FN; var tot = 0.0; var cen = 0.0
        for (k in 1 until mag.size) { tot += mag[k]; cen += mag[k] * k * bin }
        f[3] = (log10(max(20.0, if (tot > 1e-12) cen / tot else 20.0)) / 4.5).toFloat()
        var acc = 0.0; var ro = 0.0
        for (k in 1 until mag.size) { acc += mag[k]; if (acc >= 0.85 * tot) { ro = k * bin; break } }
        f[4] = (log10(max(20.0, ro)) / 4.5).toFloat()
        val edges = DoubleArray(NBANDS + 1) { 40.0 * (16000.0 / 40.0).pow(it.toDouble() / NBANDS) }
        val bands = DoubleArray(NBANDS)
        for (b in 0 until NBANDS) {
            val k0 = max(1, (edges[b] / bin).toInt()); val k1 = max(k0 + 1, min(mag.size, (edges[b + 1] / bin).toInt()))
            var x = 0.0; for (k in k0 until k1) x += mag[k] * mag[k]; bands[b] = ln(x / (k1 - k0) + 1e-9) / ln(10.0) + 9.0   // log10-энергия со сдвигом
        }
        val mean = bands.average(); var nrm = 0.0; for (b in bands) nrm += (b - mean) * (b - mean); nrm = sqrt(nrm).coerceAtLeast(1e-9)
        for (b in 0 until NBANDS) f[5 + b] = ((bands[b] - mean) / nrm).toFloat()   // центрировано и L2-нормировано: сравнивается форма спектра
        return f
    }

    /** Сходство 0..100 %: косинус по форме спектра и спектральным скалярам + расстояния по длительности и crest. */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in 5 until DIM) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        val cosBands = if (na > 1e-12 && nb > 1e-12) dot / sqrt(na * nb) else 0.0
        val spec01 = ((cosBands + 1.0) / 2.0).pow(2.0)
        val scal = 1.0 - min(1.0, (abs(a[3] - b[3]) + abs(a[4] - b[4])) * 2.0 + abs(a[2] - b[2]) * 4.0)
        val cosine = 0.8 * spec01 + 0.2 * scal
        val durSim = exp(-abs(a[0] - b[0]) * 1.5); val crestSim = exp(-abs(a[1] - b[1]) * 4.0)
        return (100.0 * (0.7 * cosine + 0.15 * durSim + 0.15 * crestSim)).coerceIn(0.0, 100.0).toFloat()
    }

    private fun meta(ctx: Context, uri: Uri): Pair<Long, Long> {
        var size = -1L; var mt = 0L
        runCatching { ctx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            if (c.moveToFirst()) { if (!c.isNull(0)) size = c.getLong(0); if (!c.isNull(1)) mt = c.getLong(1) } } }
        return size to mt
    }
    private fun cacheFile(ctx: Context) = File(ctx.cacheDir, "sim_index.json")
    private fun loadCache(ctx: Context): JSONObject = runCatching { JSONObject(cacheFile(ctx).readText()) }.getOrElse { JSONObject() }

    /** Индекс признаков для файлов [files] (только текущая папка). Блокирующий; вызывать в Dispatchers.Default. */
    fun index(ctx: Context, files: List<Entry>, onProgress: (Int, Int) -> Unit = { _, _ -> }): Map<String, FloatArray> {
        val cache = loadCache(ctx); val out = HashMap<String, FloatArray>(); var dirty = false
        files.forEachIndexed { n, e ->
            val (size, mt) = meta(ctx, e.uri); val key = "${e.uri}|$size|$mt"
            val hit = cache.optJSONArray(key)
            if (hit != null && hit.length() == DIM) out[e.docId] = FloatArray(DIM) { hit.optDouble(it).toFloat() }
            else {
                val d = AudioDecoder.decode(ctx, e.uri, 30)
                if (d != null) {
                    val mono = if (d.channels >= 2) FloatArray(d.frames) { 0.5f * (d.data[it * 2] + d.data[it * 2 + 1]) } else d.data
                    val v = features(mono, d.frames, d.rate); out[e.docId] = v
                    cache.put(key, JSONArray().apply { v.forEach { put(it.toDouble()) } }); dirty = true
                }
            }
            onProgress(n + 1, files.size)
        }
        if (dirty) runCatching { cacheFile(ctx).writeText(cache.toString()) }
        return out
    }
}

/** ≈: проанализировать аудиофайлы только текущей папки и показать % сходства с файлом [ref]. */
fun UiState.browserSimilar(ref: Entry) {
    val b = browser; val files = b.entries.filter { !it.isDir && it.name.substringAfterLast('.', "").lowercase().let { x -> x != "mid" && x != "midi" } }.toList()
    if (files.none { it.docId == ref.docId }) return
    b.simBusy = true; b.simRef = ref.docId; b.simScore.clear()
    scope.launch(Dispatchers.Default) {
        val idx = Similarity.index(ctx, files)
        val r = idx[ref.docId]
        withContext(Dispatchers.Main) {
            b.simScore.clear()
            if (r != null) for (e in files) { val v = idx[e.docId] ?: continue; b.simScore[e.docId] = if (e.docId == ref.docId) 100f else Similarity.similarity(r, v) }
            else { message = "Cannot analyze ${ref.name}"; b.simRef = null }
            b.simBusy = false
        }
    }
}
fun UiState.browserSimilarReset() { val b = browser; b.simRef = null; b.simScore.clear(); b.simBusy = false }
