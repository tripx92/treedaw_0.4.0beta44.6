package android.media

import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

class AudioAttributes private constructor() {
    class Builder { fun setUsage(u: Int) = this; fun setContentType(c: Int) = this; fun build() = AudioAttributes() }
    companion object { const val USAGE_MEDIA = 1; const val CONTENT_TYPE_MUSIC = 2 }
}

class AudioFormat private constructor(val rate: Int) {
    class Builder { private var r = 48000; fun setEncoding(e: Int) = this; fun setSampleRate(v: Int) = apply { r = v }; fun setChannelMask(m: Int) = this; fun build() = AudioFormat(r) }
    companion object { const val CHANNEL_OUT_STEREO = 12; const val ENCODING_PCM_FLOAT = 4 }
}

/** Предпрослушивание браузера: float stereo -> 16-bit через javax.sound.sampled. */
class AudioTrack private constructor(private val rate: Int) {
    private var line: SourceDataLine? = null
    @Volatile private var vol = 1f
    class Builder {
        private var f: AudioFormat? = null
        fun setAudioAttributes(a: AudioAttributes) = this
        fun setAudioFormat(a: AudioFormat) = apply { f = a }
        fun setBufferSizeInBytes(n: Int) = this
        fun setTransferMode(m: Int) = this
        fun build() = AudioTrack(f?.rate ?: 48000)
    }
    fun setVolume(v: Float) { vol = v }
    fun play() {
        val fmt = javax.sound.sampled.AudioFormat(rate.toFloat(), 16, 2, true, false)
        line = AudioSystem.getSourceDataLine(fmt).also { it.open(fmt, 16384 * 2); it.start() }
    }
    fun write(data: FloatArray, off: Int, n: Int, mode: Int): Int {
        val l = line ?: return 0; val b = ByteArray(n * 2); var k = 0
        for (i in 0 until n) { val v = (data[off + i] * vol).coerceIn(-1f, 1f); val s = (v * 32767f).toInt(); b[k++] = (s and 0xff).toByte(); b[k++] = ((s shr 8) and 0xff).toByte() }
        l.write(b, 0, b.size); return n
    }
    fun stop() { line?.let { runCatching { it.flush(); it.stop() } } }
    fun release() { line?.let { runCatching { it.close() } }; line = null }
    companion object {
        const val MODE_STREAM = 1; const val WRITE_BLOCKING = 0
        @JvmStatic fun getMinBufferSize(rate: Int, ch: Int, enc: Int): Int = 8192
    }
}
