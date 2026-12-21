package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import javax.sound.midi.MidiDevice
import javax.sound.midi.MidiMessage
import javax.sound.midi.MidiSystem
import javax.sound.midi.Receiver
import javax.sound.midi.ShortMessage
import javax.sound.midi.Transmitter
import javax.swing.SwingUtilities

/** Приём MIDI с USB / Bluetooth клавиатур и контроллеров через javax.sound.midi. Ноты идут на выбранную MIDI-дорожку, CC - по таблице MIDI Learn (MidiMap.h). */
class MidiInput(private val ui: UiState) {
    val devices = mutableStateListOf<String>()
    var bindings by mutableStateOf(IntArray(0))        // тройки (канал, cc, id параметра)
    var learnId by mutableIntStateOf(0)
    var lastCc by mutableIntStateOf(-1)
    private class Conn(val dev: MidiDevice, val tx: Transmitter, val label: String)
    private val conns = HashMap<String, Conn>()
    @Volatile private var running = false

    private inner class Rx : Receiver {
        override fun send(m: MidiMessage, ts: Long) {
            if (m !is ShortMessage) return
            val st = m.status; if (st >= 0xf0) return
            if (Native.midiIn(st, m.data1 and 0x7f, m.data2 and 0x7f) == 4) SwingUtilities.invokeLater { refresh() }
        }
        override fun close() {}
    }

    fun start() {
        if (running) return; running = true
        Thread({ while (running) { runCatching { scan() }; try { Thread.sleep(2000) } catch (_: InterruptedException) { return@Thread } } }, "midi-scan").apply { isDaemon = true; start() }
        refresh()
    }
    fun stop() { running = false; synchronized(conns) { conns.values.forEach { runCatching { it.tx.close() }; runCatching { it.dev.close() } }; conns.clear() }; SwingUtilities.invokeLater { devices.clear() } }

    /** Опрос подключённых устройств: открываем всё, что умеет отправлять MIDI (кроме встроенных синтезатора и секвенсора). */
    private fun scan() {
        val infos = MidiSystem.getMidiDeviceInfo(); val seen = HashSet<String>(); var changed = false
        synchronized(conns) {
            for (info in infos) {
                val key = info.name + "|" + info.vendor + "|" + info.description; seen.add(key)
                if (conns.containsKey(key)) continue
                val dev = runCatching { MidiSystem.getMidiDevice(info) }.getOrNull() ?: continue
                if (dev.maxTransmitters == 0 || dev is javax.sound.midi.Sequencer || dev is javax.sound.midi.Synthesizer) continue
                runCatching { dev.open(); val tx = dev.transmitter; tx.receiver = Rx(); conns[key] = Conn(dev, tx, info.name); changed = true }
            }
            val gone = conns.keys.filter { it !in seen }
            for (k in gone) { conns.remove(k)?.let { runCatching { it.tx.close() }; runCatching { it.dev.close() } }; changed = true }
        }
        if (changed) { val names = synchronized(conns) { conns.values.map { it.label } }; SwingUtilities.invokeLater { devices.clear(); devices.addAll(names) } }
    }

    /** Вызывается из poll(): адрес для нот - выбранная MIDI-дорожка (или первая MIDI-дорожка) и подсветка последнего CC. */
    fun sync() {
        val t = ui.selectedTrack?.takeIf { it.isInst } ?: ui.tracks.firstOrNull { it.isInst }
        Native.midiSetTrack(t?.id ?: -1)
        val c = Native.midiLastCc(); if (c >= 0) lastCc = c
        learnId = Native.midiLearning()
    }
    fun refresh() { val a = IntArray(17 * 128 * 3); val n = Native.midiMapList(a); bindings = a.copyOf(n * 3) }
    fun bindingFor(id: Int): Pair<Int, Int>? { val b = bindings; var i = 0; while (i + 2 < b.size) { if (b[i + 2] == id) return b[i] to b[i + 1]; i += 3 }; return null }
    fun learn(id: Int) { Native.midiLearn(if (learnId == id) 0 else id); learnId = Native.midiLearning() }
    fun unbind(id: Int) { Native.midiUnbindId(id); refresh() }
    fun clearAll() { Native.midiMapClear(); refresh() }
}

// ---- сохранение в сессию: [канал, cc, область, объект, индекс]; объект-дорожка переназначается при загрузке
fun UiState.midiMapToJson(): JSONArray {
    val a = JSONArray(); val b = midi.bindings; var i = 0
    while (i + 2 < b.size) { val id = b[i + 2]; a.put(JSONArray().put(b[i]).put(b[i + 1]).put(id ushr 28).put((id ushr 12) and 0xffff).put(id and 0xfff)); i += 3 }
    return a
}
fun UiState.midiMapFromJson(a: JSONArray?, idMap: Map<Int, Int>) {
    Native.midiMapClear()
    if (a != null) for (k in 0 until a.length()) {
        val r = a.getJSONArray(k); if (r.length() < 5) continue
        val scope = r.getInt(2); val obj = if (scope == 0) (idMap[r.getInt(3)] ?: continue) else r.getInt(3)
        Native.midiBind(r.getInt(0), r.getInt(1), Native.paramId(scope, obj, r.getInt(4)))
    }
    midi.refresh()
}

@Composable
fun MidiDialog(ui: UiState) {
    val m = ui.midi; val sel = ui.selectedTrack
    var scope by remember { mutableIntStateOf(0) }
    val obj = if (scope == 0) (sel?.id ?: -1) else 0
    val names = listOf("Track", "Return A", "Return B", "Master")
    AlertDialog(onDismissRequest = { Native.midiLearn(0); ui.dialog = null }, title = { Text("MIDI") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.heightIn(max = 420.dp)) {
                Text(if (m.devices.isEmpty()) L("Устройств нет. Подключите USB-клавиатуру (через OTG) или спарьте Bluetooth MIDI в системных настройках.", "No devices. Plug in a USB keyboard (OTG) or pair a Bluetooth MIDI device in system settings.")
                     else L("Устройства: ", "Devices: ") + m.devices.joinToString(", "), fontSize = 11.sp)
                Text(L("Ноты → ", "Notes → ") + (sel?.takeIf { it.isInst }?.name ?: ui.tracks.firstOrNull { it.isInst }?.name ?: "-") + (if (m.lastCc >= 0) "   CC ${m.lastCc}" else ""), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { names.forEachIndexed { i, n -> FilterChip(scope == i, { scope = i }, { Text(n, fontSize = 11.sp) }) } }
                if (m.learnId != 0) Text(L("Покрутите ручку на контроллере…", "Move a knob on your controller…"), fontSize = 12.sp)
                if (obj < 0) Text(L("Выберите дорожку в Session", "Select a track in Session"), fontSize = 11.sp)
                else Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
                    for (i in 0 until Native.paramCount(scope)) {
                        val id = Native.paramId(scope, obj, Native.paramIdx(scope, i)); val b = m.bindingFor(id)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(Native.paramName(scope, i), Modifier.weight(1f), fontSize = 12.sp, maxLines = 1)
                            Text(if (b != null) "CC${b.second}" + (if (b.first < 16) " ch${b.first + 1}" else "") else "-", fontSize = 11.sp, modifier = Modifier.width(78.dp))
                            TextButton(onClick = { m.learn(id) }) { Text(if (m.learnId == id) "…" else "Learn", fontSize = 11.sp) }
                            TextButton(onClick = { m.unbind(id) }, enabled = b != null) { Text("×", fontSize = 13.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Native.midiLearn(0); ui.dialog = null }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { m.clearAll() }) { Text(L("Сбросить всё", "Clear all")) } })
}
