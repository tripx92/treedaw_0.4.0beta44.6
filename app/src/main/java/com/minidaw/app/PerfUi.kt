package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Диагностика аудио-потока: загрузка, пик блока, xrun и выбор размера буфера. */
@Composable
fun PerfDialog(ui: UiState) {
    val p = remember { FloatArray(9) }
    var tick by remember { mutableIntStateOf(0) }
    var peak by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { Native.nativePerf(p); peak = maxOf(peak * 0.85f, p[1]); tick++; delay(400) } }
    val tk = tick
    LiveDialog(L("Аудио-поток & CPU", "Audio Engine & CPU"), { ui.dialog = null }, accent = Pal.green, width = 390.dp, actions = {
        Btn(L("Сброс пика", "Reset peak"), false, Modifier.width(84.dp).height(26.dp), Pal.blue) { Native.nativePerfReset(); peak = 0f }
        Btn(L("Закрыть", "Close"), true, Modifier.width(74.dp).height(26.dp), Pal.orange) { ui.dialog = null }
    }) {
        Text(L("Нагрузка среднее / пик блока: ${(p[0] * 100).toInt()}% / ${(peak * 100).toInt()}%", "Load avg / block peak: ${(p[0] * 100).toInt()}% / ${(peak * 100).toInt()}%"), fontSize = 11.sp, color = Pal.text)
        Text(L("Блоков >70% бюджета: ${p[2].toInt()}   ·   xrun: ${p[6].toInt()}${if (tk < 0) "!" else ""}", "Blocks >70% budget: ${p[2].toInt()}   ·   xrun: ${p[6].toInt()}${if (tk < 0) "!" else ""}"), fontSize = 11.sp, color = Pal.text)
        Text(L("Колбэк: ${p[3].toInt()} кадров, burst ${p[4].toInt()}   ·   Буфер: ${p[5].toInt()} (${"%.1f".format(p[8])} мс)", "Callback: ${p[3].toInt()} frames, burst ${p[4].toInt()}   ·   Buffer: ${p[5].toInt()} (${"%.1f".format(p[8])} ms)"), fontSize = 10.sp, color = Pal.dim)
        Text(L("Режим буфера", "Buffer preset"), fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((i, n) in listOf(L("Low ≈5 мс", "Low ≈5 ms"), L("Normal ≈21 мс", "Normal ≈21 ms"), L("Safe ≈85 мс", "Safe ≈85 ms")).withIndex()) {
                Btn(n, ui.bufMode == i, Modifier.weight(1f).height(26.dp), Pal.orange) { ui.setBufferMode(i) }
            }
        }
        if (AudioSettings.available) AudioDeviceSection(ui)
        Text(L("Если слышны щелчки или растёт xrun, выберите Normal или Safe.", "If you hear clicks or xrun grows, choose Normal or Safe."), fontSize = 10.sp, color = Pal.dim)
    }
}

@Composable
private fun AudioDeviceSection(ui: UiState) {
    val a = AudioSettings
    LaunchedEffect(Unit) { a.refresh() }
    val outOpts = listOf(L("Системное по умолчанию", "System default")) + a.outputs
    val inOpts = listOf(L("Системное по умолчанию", "System default")) + a.inputs
    var status by remember { mutableStateOf("") }
    fun go(out: String = a.outName, inp: String = a.inName, rate: Int = a.rate, frames: Int = a.frames) {
        status = if (a.applyConfig(ui.ctx, out, inp, rate, frames)) "" else L("Не удалось открыть устройство, использовано системное", "Could not open the device; using the system default")
    }
    Text(L("Устройство вывода (Output)", "Output device"), fontSize = 10.sp, color = Pal.dim)
    Chooser(outOpts, if (a.outName.isEmpty()) 0 else (a.outputs.indexOf(a.outName) + 1).coerceAtLeast(0), { i -> go(out = if (i == 0) "" else a.outputs[i - 1]) }, Modifier.fillMaxWidth())
    Text(L("Устройство ввода (Input)", "Input device"), fontSize = 10.sp, color = Pal.dim)
    Chooser(inOpts, if (a.inName.isEmpty()) 0 else (a.inputs.indexOf(a.inName) + 1).coerceAtLeast(0), { i -> go(inp = if (i == 0) "" else a.inputs[i - 1]) }, Modifier.fillMaxWidth())
    Text(L("Размер буфера, сэмплов", "Buffer size, samples"), fontSize = 10.sp, color = Pal.dim)
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (n in a.bufferSizes) Btn("$n", a.frames == n, Modifier.weight(1f).height(24.dp), Pal.orange) { go(frames = n) }
    }
    Text(L("Частота дискретизации", "Sample rate"), fontSize = 10.sp, color = Pal.dim)
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (r in a.rates) Btn(if (r == 44100) "44.1 kHz" else "48 kHz", a.rate == r, Modifier.weight(1f).height(24.dp), Pal.blue) { go(rate = r) }
    }
    if (status.isNotEmpty()) Text(status, fontSize = 10.sp, color = Pal.orange)
}
