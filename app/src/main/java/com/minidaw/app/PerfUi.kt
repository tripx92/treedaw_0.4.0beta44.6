package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Диагностика аудио-потока: загрузка, пик блока, xrun и выбор размера буфера. Открывается тапом по «CPU» в верхней панели. */
@Composable
fun PerfDialog(ui: UiState) {
    val p = remember { FloatArray(9) }
    var tick by remember { mutableIntStateOf(0) }
    var peak by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { Native.nativePerf(p); peak = maxOf(peak * 0.85f, p[1]); tick++; delay(400) } }
    val tk = tick
    AlertDialog(onDismissRequest = { ui.dialog = null },
        title = { Text(L("Аудио-поток", "Audio engine"), fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(L("Нагрузка среднее / пик блока: ${(p[0] * 100).toInt()}% / ${(peak * 100).toInt()}%", "Load avg / block peak: ${(p[0] * 100).toInt()}% / ${(peak * 100).toInt()}%"), fontSize = 13.sp)
                Text(L("Блоков >70% бюджета: ${p[2].toInt()}", "Blocks >70% of budget: ${p[2].toInt()}"), fontSize = 13.sp)
                Text("xrun: ${p[6].toInt()}${if (tk < 0) "!" else ""}", fontSize = 13.sp)
                Text(L("Колбэк: ${p[3].toInt()} кадров, burst ${p[4].toInt()}", "Callback: ${p[3].toInt()} frames, burst ${p[4].toInt()}"), fontSize = 13.sp)
                Text(L("Буфер: ${p[5].toInt()} кадров (${"%.1f".format(p[8])} мс) из ${p[7].toInt()}", "Buffer: ${p[5].toInt()} frames (${"%.1f".format(p[8])} ms) of ${p[7].toInt()}"), fontSize = 13.sp)
                Text(L("Размер буфера", "Buffer size"), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((i, n) in listOf(L("Low ≈5 мс", "Low ≈5 ms"), L("Normal ≈21 мс", "Normal ≈21 ms"), L("Safe ≈85 мс", "Safe ≈85 ms")).withIndex()) {
                        if (ui.bufMode == i) Button({ ui.setBufferMode(i) }, contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f).height(36.dp)) { Text(n, fontSize = 11.sp) }
                        else OutlinedButton({ ui.setBufferMode(i) }, contentPadding = PaddingValues(4.dp), modifier = Modifier.weight(1f).height(36.dp)) { Text(n, fontSize = 11.sp) }
                    }
                }
                if (AudioSettings.available) AudioDeviceSection(ui)
                Text(L("Если слышны щелчки или растёт xrun, выберите Normal или Safe. Буфер сам увеличивается при каждом xrun.", "If you hear clicks or xrun keeps growing, choose Normal or Safe. The buffer also grows automatically after each xrun."), fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton({ ui.dialog = null }) { Text(L("Закрыть", "Close")) } },
        dismissButton = { TextButton({ Native.nativePerfReset(); peak = 0f }) { Text(L("Сброс пика", "Reset peak")) } })
}

/** Desktop: устройство вывода/ввода, размер буфера и частота дискретизации. Выбор сохраняется и применяется сразу (поток переоткрывается). */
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
    Text(L("Устройство вывода (Output)", "Output device"), fontSize = 12.sp)
    Chooser(outOpts, if (a.outName.isEmpty()) 0 else (a.outputs.indexOf(a.outName) + 1).coerceAtLeast(0), { i -> go(out = if (i == 0) "" else a.outputs[i - 1]) }, Modifier.fillMaxWidth())
    Text(L("Устройство ввода (Input): микрофон / интерфейс", "Input device: microphone / interface"), fontSize = 12.sp)
    Chooser(inOpts, if (a.inName.isEmpty()) 0 else (a.inputs.indexOf(a.inName) + 1).coerceAtLeast(0), { i -> go(inp = if (i == 0) "" else a.inputs[i - 1]) }, Modifier.fillMaxWidth())
    Text(L("Размер буфера, сэмплов", "Buffer size, samples"), fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (n in a.bufferSizes) {
            if (a.frames == n) Button({ go(frames = n) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.weight(1f).height(32.dp)) { Text("$n", fontSize = 11.sp) }
            else OutlinedButton({ go(frames = n) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.weight(1f).height(32.dp)) { Text("$n", fontSize = 11.sp) }
        }
    }
    Text(L("Частота дискретизации", "Sample rate"), fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (r in a.rates) {
            val t = if (r == 44100) "44.1 kHz" else "48 kHz"
            if (a.rate == r) Button({ go(rate = r) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.weight(1f).height(32.dp)) { Text(t, fontSize = 11.sp) }
            else OutlinedButton({ go(rate = r) }, contentPadding = PaddingValues(2.dp), modifier = Modifier.weight(1f).height(32.dp)) { Text(t, fontSize = 11.sp) }
        }
    }
    if (status.isNotEmpty()) Text(status, fontSize = 11.sp, color = androidx.compose.ui.graphics.Color(0xFFFF764D))
    Text(L("Движок считает на 48 кГц; при 44.1 кГц звук ресемплируется (кубическая интерполяция). Меньше буфер - меньше задержка, но выше риск щелчков.", "The engine runs at 48 kHz; at 44.1 kHz the audio is resampled (cubic). Smaller buffer = lower latency but more risk of clicks."), fontSize = 10.sp)
}
