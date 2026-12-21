package com.minidaw.app

import android.content.Context
import androidx.compose.runtime.*

/** Выбор аудиоустройств (Desktop, miniaudio): вывод, ввод, размер буфера, частота. Хранится в SharedPreferences("treedaw_audio") по ИМЕНАМ устройств (порядок в системе может меняться). */
object AudioSettings {
    var outputs by mutableStateOf(listOf<String>())
    var inputs by mutableStateOf(listOf<String>())
    var outName by mutableStateOf("")          // "" = системное устройство по умолчанию
    var inName by mutableStateOf("")
    var rate by mutableIntStateOf(48000)       // 44100 / 48000
    var frames by mutableIntStateOf(0)         // 0 = режим Low/Normal/Safe, иначе 128..2048
    val bufferSizes = listOf(128, 256, 512, 1024, 2048)
    val rates = listOf(44100, 48000)
    val available: Boolean get() = outputs.isNotEmpty() || inputs.isNotEmpty()

    fun refresh() {
        val l = runCatching { Native.getAudioDevices().toList() }.getOrDefault(emptyList())
        outputs = l.filter { it.startsWith("P:") }.map { it.substring(2) }
        inputs = l.filter { it.startsWith("C:") }.map { it.substring(2) }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("treedaw_audio", Context.MODE_PRIVATE)

    /** Загрузить сохранённый выбор и передать его движку (вызывается до nativeStart). На Android список устройств пуст - ничего не делает. */
    fun restore(ctx: Context) {
        refresh()
        if (!available) return
        runCatching {
            val p = prefs(ctx)
            outName = p.getString("out", "") ?: ""; inName = p.getString("in", "") ?: ""
            rate = p.getInt("rate", 48000).let { if (it == 44100) 44100 else 48000 }
            frames = p.getInt("frames", 0).let { if (it in bufferSizes) it else 0 }
        }
        push()
    }

    private fun idx(names: List<String>, n: String) = if (n.isEmpty()) -1 else names.indexOf(n)   // пропавшее устройство -> по умолчанию

    private fun push(): Boolean = runCatching { Native.setAudioConfig(idx(outputs, outName), idx(inputs, inName), rate, frames) }.getOrDefault(false)

    private fun save(ctx: Context) {
        runCatching { prefs(ctx).edit().putString("out", outName).putString("in", inName).putInt("rate", rate).putInt("frames", frames).apply() }
    }

    /** Применить новый выбор (переоткрывает поток) и сохранить. */
    fun applyConfig(ctx: Context, out: String = outName, inp: String = inName, rate: Int = this.rate, frames: Int = this.frames): Boolean {
        outName = out; inName = inp; this.rate = rate; this.frames = frames
        save(ctx); val ok = push(); Native.nativePerfReset(); return ok
    }

    /** Пользователь выбрал режим Low/Normal/Safe: явный размер буфера отменяется. */
    fun onBufferModePicked(ctx: Context) { if (frames != 0) { frames = 0; save(ctx) } }
}
