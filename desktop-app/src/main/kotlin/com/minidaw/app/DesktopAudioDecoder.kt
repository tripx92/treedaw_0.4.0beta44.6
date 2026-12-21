package com.minidaw.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Декодированный PCM (float, interleaved). */
class Decoded(val data: FloatArray, val frames: Int, val channels: Int, val rate: Int, val name: String)

/** Результат потокового декодирования: планарные float32-файлы (48 кГц) и карта пиков волны (2048 бинов, значения 0..1). */
class StreamDecoded(val name: String, val frames: Int, val channels: Int, val pathL: String, val pathR: String?, val peaks: FloatArray)

/** Фоновый декодер WAV / MP3 / OGG / FLAC через MediaExtractor + MediaCodec -> PCM float. */
object AudioDecoder {
    /** Файлы длиннее этого порога не загружаются в ОЗУ целиком, а декодируются в дисковый кэш (Disk Streaming). */
    const val STREAM_AFTER_SEC = 45

    fun displayName(ctx: Context, uri: Uri): String {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0).substringBeforeLast('.')
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Clip"
    }

    // ---------------------------------------------------------------- Desktop: WAV встроенным парсером, остальное через ffmpeg (если есть в PATH)
    private fun fileOf(uri: Uri): File? = uri.path?.let { File(it) }?.takeIf { it.isFile }
    private val ffmpeg: String? by lazy { listOf("ffmpeg", "/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/homebrew/bin/ffmpeg", "ffmpeg.exe").firstOrNull { runCatching { ProcessBuilder(it, "-version").redirectErrorStream(true).start().also { p -> p.inputStream.readBytes(); p.waitFor() }.exitValue() == 0 }.getOrDefault(false) } }

    /** Заголовок WAV: (каналы, частота, бит, формат(1 PCM / 3 float / 0xFFFE ext), смещение данных, длина данных) или null. */
    private class WavInfo(val ch: Int, val rate: Int, val bits: Int, val fmt: Int, val dataOff: Long, val dataLen: Long)
    private fun wavInfo(f: File): WavInfo? = runCatching {
        java.io.RandomAccessFile(f, "r").use { r ->
            val h = ByteArray(12); if (r.read(h) < 12 || String(h, 0, 4) != "RIFF" || String(h, 8, 4) != "WAVE") return null
            var ch = 0; var rate = 0; var bits = 0; var fmt = 0
            while (r.filePointer + 8 <= r.length()) {
                val ck = ByteArray(8); r.readFully(ck); val id = String(ck, 0, 4); val sz = ByteBuffer.wrap(ck, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                if (id == "fmt ") {
                    val b = ByteArray(minOf(sz, 40L).toInt()); r.readFully(b); val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
                    fmt = bb.short.toInt() and 0xffff; ch = bb.short.toInt(); rate = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                    if (fmt == 0xFFFE && b.size >= 26) fmt = ByteBuffer.wrap(b, 24, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
                    r.seek(r.filePointer + (sz - b.size) + (sz and 1L))
                } else if (id == "data") { val len = if (sz == 0L || r.filePointer + sz > r.length()) r.length() - r.filePointer else sz; return@use if (ch > 0) WavInfo(ch, rate, bits, fmt, r.filePointer, len) else null }
                else r.seek(r.filePointer + sz + (sz and 1L))
            }
            null
        }
    }.getOrNull()

    /** Длительность файла в секундах по заголовку (или -1). */
    fun probeSeconds(ctx: Context, uri: Uri): Double {
        val f = fileOf(uri) ?: return -1.0
        wavInfo(f)?.let { w -> val bps = (w.bits / 8) * w.ch; return if (bps > 0 && w.rate > 0) w.dataLen.toDouble() / bps / w.rate else -1.0 }
        val ff = ffmpeg ?: return -1.0
        return runCatching {
            val p = ProcessBuilder(ff, "-hide_banner", "-i", f.absolutePath).redirectErrorStream(true).start(); val txt = p.inputStream.readBytes().toString(Charsets.UTF_8); p.waitFor()
            val m = Regex("Duration: (\\d+):(\\d+):(\\d+(?:\\.\\d+)?)").find(txt) ?: return -1.0
            m.groupValues[1].toDouble() * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble()
        }.getOrDefault(-1.0)
    }

    /** Отдаёт PCM порциями (interleaved float, каналов <= 2) в [sink]; false, если sink остановил или формат не поддержан. */
    private fun decodeCore(ctx: Context, uri: Uri, onFormat: (rate: Int, ch: Int) -> Unit, sink: (FloatArray, Int, Int) -> Boolean): Boolean {
        val f = fileOf(uri) ?: return false
        val w = wavInfo(f)
        if (w != null && (w.fmt == 1 || w.fmt == 3) && w.bits in intArrayOf(8, 16, 24, 32) && w.ch in 1..8) return decodeWav(f, w, onFormat, sink)
        return decodeFfmpeg(f, onFormat, sink)
    }
    private fun decodeWav(f: File, w: WavInfo, onFormat: (Int, Int) -> Unit, sink: (FloatArray, Int, Int) -> Boolean): Boolean {
        val outCh = minOf(2, w.ch); onFormat(w.rate, outCh)
        val bytesPer = w.bits / 8; val frameBytes = bytesPer * w.ch; val chunkFrames = 8192
        val buf = ByteArray(chunkFrames * frameBytes); val out = FloatArray(chunkFrames * outCh)
        java.io.RandomAccessFile(f, "r").use { r ->
            r.seek(w.dataOff); var left = w.dataLen / frameBytes
            while (left > 0) {
                val n = minOf(chunkFrames.toLong(), left).toInt(); r.readFully(buf, 0, n * frameBytes); val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) for (c in 0 until outCh) {
                    val o = (i * w.ch + c) * bytesPer
                    out[i * outCh + c] = when {
                        w.fmt == 3 && w.bits == 32 -> bb.getFloat(o)
                        w.bits == 8 -> ((buf[o].toInt() and 0xff) - 128) / 128f
                        w.bits == 16 -> bb.getShort(o) / 32768f
                        w.bits == 24 -> (((buf[o + 2].toInt() shl 16) or ((buf[o + 1].toInt() and 0xff) shl 8) or (buf[o].toInt() and 0xff))) / 8388608f
                        else -> bb.getInt(o) / 2147483648f
                    }
                }
                if (!sink(out, n * outCh, outCh)) return false
                left -= n
            }
        }
        return true
    }
    private fun decodeFfmpeg(f: File, onFormat: (Int, Int) -> Unit, sink: (FloatArray, Int, Int) -> Boolean): Boolean {
        val ff = ffmpeg ?: return false; onFormat(48000, 2)
        val p = ProcessBuilder(ff, "-v", "error", "-i", f.absolutePath, "-vn", "-f", "f32le", "-ac", "2", "-ar", "48000", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val ins = p.inputStream; val buf = ByteArray(8192 * 8); val out = FloatArray(8192 * 2); var carry = 0; var any = false
        try {
            while (true) {
                val n = ins.read(buf, carry, buf.size - carry); if (n < 0) break
                val have = carry + n; val whole = have / 8 * 8; val bb = ByteBuffer.wrap(buf, 0, whole).order(ByteOrder.LITTLE_ENDIAN)
                var i = 0; var o = 0
                while (i < whole) { out[o++] = bb.getFloat(i); i += 4; if (o == out.size) { any = true; if (!sink(out, o, 2)) return false; o = 0 } }
                if (o > 0) { any = true; if (!sink(out, o, 2)) return false }
                carry = have - whole; if (carry > 0) System.arraycopy(buf, whole, buf, 0, carry)
            }
        } finally { runCatching { p.destroy() } }
        return any
    }

    /** Блокирующий вызов: запускать только вне главного потока. Для файлов дольше [maxSeconds] читает только начало. */
    fun decode(ctx: Context, uri: Uri, maxSeconds: Int = 600): Decoded? {
        var buf = FloatArray(48000 * 2 * 4); var n = 0; var rate = 44100; var ch = 2; var limit = Long.MAX_VALUE
        val ok = decodeCore(ctx, uri, { r, c -> rate = r; ch = c; limit = maxSeconds.toLong() * r * c }, { data, cnt, c ->
            if (n + cnt > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + cnt))
            System.arraycopy(data, 0, buf, n, cnt); n += cnt; ch = c; n < limit
        })
        if (!ok && n == 0) return null
        if (ch < 1 || n < ch * 16) return null
        if (ch > 2) {   // многоканальные -> стерео (первые два канала)
            val fr = n / ch; val o = FloatArray(fr * 2)
            for (i in 0 until fr) { o[i * 2] = buf[i * ch]; o[i * 2 + 1] = buf[i * ch + 1] }
            return Decoded(o, fr, 2, rate, displayName(ctx, uri))
        }
        val fr = n / ch
        return Decoded(if (buf.size == fr * ch) buf else buf.copyOf(fr * ch), fr, ch, rate, displayName(ctx, uri))
    }

    /** Потоковый ресемплер в 48 кГц (кубический Эрмит) без накопления всего файла: хранит несколько кадров из предыдущей порции. */
    private class Resampler(val rateIn: Int) {
        val step = rateIn / 48000.0; var pos = 1.0; var wl = FloatArray(0); var wr = FloatArray(0); var first = true
        fun process(inL: FloatArray, inR: FloatArray, n: Int, outL: FloatArray, outR: FloatArray): Int {
            if (rateIn == 48000) { System.arraycopy(inL, 0, outL, 0, n); System.arraycopy(inR, 0, outR, 0, n); return n }
            val carry = if (first) 1 else wl.size
            val tl = FloatArray(carry + n); val tr = FloatArray(carry + n)
            if (first) { tl[0] = inL[0]; tr[0] = inR[0]; first = false } else { System.arraycopy(wl, 0, tl, 0, carry); System.arraycopy(wr, 0, tr, 0, carry) }
            System.arraycopy(inL, 0, tl, carry, n); System.arraycopy(inR, 0, tr, carry, n)
            var o = 0
            while (pos + 2 < tl.size && o < outL.size) {
                val i0 = pos.toInt(); val t = (pos - i0).toFloat()
                outL[o] = herm(tl[i0 - 1], tl[i0], tl[i0 + 1], tl[i0 + 2], t); outR[o] = herm(tr[i0 - 1], tr[i0], tr[i0 + 1], tr[i0 + 2], t); o++; pos += step
            }
            val drop = (pos.toInt() - 1).coerceAtLeast(0); wl = tl.copyOfRange(drop, tl.size); wr = tr.copyOfRange(drop, tr.size); pos -= drop
            return o
        }
        private fun herm(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
            val c1 = 0.5f * (c - a); val c2 = a - 2.5f * b + 2f * c - 0.5f * d; val c3 = 0.5f * (d - a) + 1.5f * (b - c)
            return ((c3 * t + c2) * t + c1) * t + b
        }
    }

    /**
     * Декодирует длинный файл чанками прямо на диск: два планарных float32-файла (L и R, 48 кГц) в cacheDir/streams/ и карта пиков на 2048 бинов.
     * ОЗУ при этом занимает лишь пара мегабайт, длина файла не ограничена. Повторный вызов для того же файла берёт готовый кэш.
     */
    fun decodeToStream(ctx: Context, uri: Uri, onProgress: (Float) -> Unit = {}): StreamDecoded? {
        val dir = File(ctx.cacheDir, "streams").apply { mkdirs() }
        val dur = probeSeconds(ctx, uri)
        val key = (uri.toString().hashCode().toLong() and 0xffffffffL).toString(16) + "_" + (if (dur > 0) (dur * 1000).toLong() else 0L)
        val fl = File(dir, "$key.l.f32"); val fr = File(dir, "$key.r.f32"); val meta = File(dir, "$key.meta"); val pk = File(dir, "$key.peaks")
        val name = displayName(ctx, uri)
        if (meta.exists() && fl.exists()) runCatching {
            val m = meta.readText().trim().split(' '); val frames = m[0].toInt(); val chs = m[1].toInt()
            if (fl.length() >= frames * 4L && (chs == 1 || (fr.exists() && fr.length() >= frames * 4L))) {
                val bb = ByteBuffer.wrap(pk.readBytes()).order(ByteOrder.nativeOrder()).asFloatBuffer(); val peaks = FloatArray(bb.remaining()); bb.get(peaks)
                return StreamDecoded(name, frames, chs, fl.path, if (chs >= 2) fr.path else null, peaks)
            }
        }
        var rs: Resampler? = null; var ch = 2; var rate = 48000
        val outL = FloatArray(1 shl 17); val outR = FloatArray(1 shl 17); val inL = FloatArray(1 shl 16); val inR = FloatArray(1 shl 16)
        var frames = 0L; var maxCh = 1
        val blocks = ArrayList<Float>(); var blockMax = 0f; var blockCnt = 0
        val fosL = FileOutputStream(fl); val fosR = FileOutputStream(fr)
        val bytesL = ByteBuffer.allocate(outL.size * 4).order(ByteOrder.nativeOrder()); val bytesR = ByteBuffer.allocate(outL.size * 4).order(ByteOrder.nativeOrder())
        fun emit(o: Int) {
            bytesL.clear(); bytesR.clear(); bytesL.asFloatBuffer().put(outL, 0, o); bytesR.asFloatBuffer().put(outR, 0, o)
            fosL.write(bytesL.array(), 0, o * 4); fosR.write(bytesR.array(), 0, o * 4)
            for (i in 0 until o) { val a = maxOf(kotlin.math.abs(outL[i]), kotlin.math.abs(outR[i])); if (a > blockMax) blockMax = a; if (++blockCnt == 1024) { blocks.add(blockMax); blockMax = 0f; blockCnt = 0 } }
            frames += o
        }
        val ok = try {
            decodeCore(ctx, uri, { r, c -> rate = r; ch = c; if (c > maxCh) maxCh = minOf(2, c); if (rs == null || rs!!.rateIn != r) rs = Resampler(r) }) { data, cnt, c ->
                val stride = c; val total = cnt / stride; var off = 0
                while (off < total) {
                    val m = minOf(inL.size, total - off)
                    for (i in 0 until m) { val b = (off + i) * stride; inL[i] = data[b]; inR[i] = if (stride >= 2) data[b + 1] else data[b] }
                    val o = rs!!.process(inL, inR, m, outL, outR); if (o > 0) emit(o); off += m
                }
                if (dur > 0) onProgress((frames / 48000.0 / dur).toFloat().coerceIn(0f, 1f)); true
            }
        } finally { runCatching { fosL.close() }; runCatching { fosR.close() } }
        if (!ok && frames == 0L) { fl.delete(); fr.delete(); return null }
        if (blockCnt > 0) blocks.add(blockMax)
        val peaks = FloatArray(2048); if (blocks.isNotEmpty()) for (b in 0 until 2048) { val a = (b.toLong() * blocks.size / 2048).toInt(); val e = maxOf(a + 1, ((b + 1).toLong() * blocks.size / 2048).toInt()); var mx = 0f; for (i in a until minOf(e, blocks.size)) mx = maxOf(mx, blocks[i]); peaks[b] = mx }
        val pb = ByteBuffer.allocate(peaks.size * 4).order(ByteOrder.nativeOrder()); pb.asFloatBuffer().put(peaks); pk.writeBytes(pb.array())
        val chs = if (maxCh >= 2) 2 else 1
        meta.writeText("$frames $chs")
        if (chs == 1) fr.delete()
        return StreamDecoded(name, frames.toInt(), chs, fl.path, if (chs >= 2) fr.path else null, peaks)
    }
}
