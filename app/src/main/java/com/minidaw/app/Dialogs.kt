package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
private fun LiveField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 9.sp, color = Pal.dim)
        Box(Modifier.fillMaxWidth().height(28.dp).background(Pal.bg, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(horizontal = 7.dp), contentAlignment = Alignment.CenterStart) {
            androidx.compose.foundation.text.BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(color = Pal.text, fontSize = 12.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Pal.orange), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun LiveChip(label: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, accent: Color = Pal.orange, onClick: () -> Unit) {
    Btn(label, on, modifier.height(24.dp), onColor = accent, offColor = if (enabled) Pal.btn else Pal.bg) { if (enabled) onClick() }
}

@Composable
fun Dialogs(ui: UiState) {
    ui.message?.let { m ->
        LiveDialog("TreeDAW", { ui.message = null }, width = 320.dp, actions = {
            Btn("OK", true, Modifier.width(64.dp).height(26.dp), Pal.orange) { ui.message = null }
        }) { Text(m, fontSize = 11.sp, color = Pal.text) }
    }
    when (ui.dialog) {
        "bpm" -> {
            var v by remember { mutableStateOf(String.format("%.2f", ui.bpm)) }
            fun apply(x: Float) { ui.setBpm(x); v = String.format("%.2f", ui.bpm) }
            LiveDialog("Tempo (60–200 BPM)", { ui.dialog = null }, width = 320.dp, actions = {
                Btn("Close", false, Modifier.width(64.dp).height(26.dp)) { ui.dialog = null }
                Btn("Set", true, Modifier.width(64.dp).height(26.dp), Pal.orange) { v.replace(',', '.').toFloatOrNull()?.let { ui.setBpm(it) }; ui.dialog = null }
            }) {
                LiveField("BPM", v, { v = it })
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { for (p in intArrayOf(90, 110, 120, 128, 140, 175)) Btn("$p", false, Modifier.weight(1f).height(26.dp)) { apply(p.toFloat()) } }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for ((label, d) in listOf("−1" to -1f, "−0.1" to -0.1f, "+0.1" to 0.1f, "+1" to 1f))
                        Btn(label, false, Modifier.weight(1f).height(26.dp)) { apply(ui.bpm + d) }
                }
            }
        }
        "renameClip" -> {
            val t = ui.selectedTrack
            val c = if (t != null && ui.selScene in 0 until Native.MAX_SCENES) t.clips[ui.selScene] else null
            if (c != null && !c.empty) {
                var v by remember { mutableStateOf(c.name) }
                LiveDialog(L("Переименовать клип", "Rename clip"), { ui.dialog = null }, width = 300.dp, actions = {
                    Btn("Cancel", false, Modifier.width(64.dp).height(26.dp)) { ui.dialog = null }
                    Btn("OK", true, Modifier.width(64.dp).height(26.dp), Pal.orange) { if (v.isNotBlank()) c.name = v.trim(); ui.dialog = null }
                }) { LiveField("Name", v, { v = it }) }
            } else ui.dialog = null
        }
        "rename" -> {
            val t = ui.selectedTrack
            if (t != null) {
                var v by remember { mutableStateOf(t.name) }
                LiveDialog("Rename track", { ui.dialog = null }, width = 300.dp, actions = {
                    Btn("Cancel", false, Modifier.width(64.dp).height(26.dp)) { ui.dialog = null }
                    Btn("OK", true, Modifier.width(64.dp).height(26.dp), Pal.orange) { if (v.isNotBlank()) t.name = v.trim(); ui.dialog = null }
                }) { LiveField("Name", v, { v = it }) }
            } else ui.dialog = null
        }
        "export" -> ExportDialog(ui, arrangement = false)
        "exportArr" -> ExportDialog(ui, arrangement = true)
        "stemsArr" -> StemsDialog(ui)
        "arrBounce" -> ArrBounceDialog(ui)
        "midiExport" -> MidiExportDialog(ui)
        "midi" -> MidiDialog(ui)
        "perf" -> PerfDialog(ui)
        "clipMove" -> ClipMoveDialog(ui)
        "stemsBundle" -> StemsBundleDialog(ui)
        "harmony" -> HarmonyDialog(ui)
        "course" -> CourseDialog(ui)
    }
}

@Composable
private fun ExportDialog(ui: UiState, arrangement: Boolean) {
    var name by remember { mutableStateOf(if (arrangement) "TreeDAW arrangement" else "TreeDAW mix") }
    var bits by remember { mutableIntStateOf(24) }
    var rate by remember { mutableIntStateOf(48000) }
    var exportVideo by remember { mutableStateOf(arrangement && ui.videoTrack.clips.isNotEmpty()) }
    var source by remember { mutableIntStateOf(0) }
    val sceneBeats = if (arrangement || ui.selScene < 0) 0f else ui.tracks.maxOfOrNull { tr -> tr.clips.getOrNull(ui.selScene)?.takeIf { !it.empty }?.lenBeats ?: 0f } ?: 0f
    var beatsTxt by remember { mutableStateOf(if (arrangement) String.format(java.util.Locale.US, "%.1f", (ui.arr.selEnd - ui.arr.selStart).coerceAtLeast(4f)) else if (sceneBeats > 0f) fmtBeats(sceneBeats) else "16") }
    var tail by remember { mutableStateOf("2") }
    var dither by remember { mutableStateOf(true) }; var norm by remember { mutableStateOf(false) }; var pre by remember { mutableStateOf(false) }
    val sel = ui.selectedTrack
    LiveDialog(if (arrangement) "Export Arrangement → WAV" else "Export Session → WAV (${if (rate == 44100) "44.1" else "48"} kHz)", { ui.dialog = null }, width = 390.dp, actions = {
        Btn("Cancel", false, Modifier.width(68.dp).height(26.dp)) { ui.dialog = null }
        Btn("Export", true, Modifier.width(74.dp).height(26.dp), Pal.orange) {
            val beats = beatsTxt.replace(',', '.').toDoubleOrNull() ?: 16.0; val tl = tail.replace(',', '.').toDoubleOrNull() ?: 0.0
            ui.dialog = null; ui.busy = true
            ui.scope.launch {
                if (arrangement) { ui.arrPush(); Native.setArrExportStart(ui.arr.selStart.toDouble()) }
                val r = ui.exportFile(name, bits, source, sel?.id ?: 0, if (arrangement) -2 else ui.selScene.coerceAtLeast(-1), beats, tl, pre, source == 1, dither, norm, sampleRate = rate)
                val mp4Out = if (r >= 0 && arrangement && exportVideo) exportArrangementVideoMp4(ui, name, ui.arr.selStart, beats, tl) else null
                ui.busy = false; ui.message = when { r < 0 -> "Export failed or cancelled"; mp4Out != null -> "Saved WAV + Video: $mp4Out"; arrangement && exportVideo -> "Saved WAV (video needs ffmpeg + active clip)"; else -> "Saved to Music/MiniDAW/${name}.wav" }
            }
        }
    }) {
        LiveField("File name", name, { name = it }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (b in intArrayOf(16, 24, 32)) LiveChip(if (b == 32) "32f" else "$b-bit", bits == b, Modifier.weight(1f)) { bits = b }
            Spacer(Modifier.width(4.dp))
            for (r in intArrayOf(44100, 48000)) LiveChip(if (r == 44100) "44.1 kHz" else "48 kHz", rate == r, Modifier.weight(1.2f), accent = Pal.blue) { rate = r }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LiveChip("Master", source == 0, Modifier.weight(1f)) { source = 0 }
            LiveChip(if (sel != null) (if (sel.isGroup) "Group: ${sel.name}" else "Track: ${sel.name}") else "Track (select)", source == 1, Modifier.weight(1.5f), enabled = sel != null) { source = 1 }
        }
        if (source == 1) LiveChip("Pre-fader", pre, Modifier.width(86.dp), accent = Pal.yellow) { pre = !pre }
        Text(if (arrangement) "From beat ${"%.1f".format(ui.arr.selStart)}" else "Starts from scene ${ui.selScene + 1}", fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { LiveField("Length (beats)", beatsTxt, { beatsTxt = it }, Modifier.weight(1f)); LiveField("Tail (s)", tail, { tail = it }, Modifier.weight(1f)) }
        val secs = (beatsTxt.replace(',', '.').toDoubleOrNull() ?: 0.0) * 60.0 / ui.bpm.coerceAtLeast(1f)
        Text("≈ " + (if (secs >= 3600) String.format("%d:%02d:%02d", (secs / 3600).toInt(), ((secs % 3600) / 60).toInt(), (secs % 60).toInt()) else String.format("%02d:%02d", (secs / 60).toInt(), (secs % 60).toInt())) + "  @ ${ui.bpm.toInt()} BPM", fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (!arrangement) LiveChip("Scene", false, Modifier.weight(1f), enabled = sceneBeats > 0f) { if (sceneBeats > 0f) beatsTxt = fmtBeats(sceneBeats) }
            for (bars in intArrayOf(4, 8, 16)) LiveChip("$bars bars", false, Modifier.weight(1f)) { beatsTxt = (bars * 4).toString() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LiveChip("Dither (16-bit)", dither && bits == 16, Modifier.weight(1f), enabled = bits == 16) { dither = !dither }
            LiveChip("Normalize", norm, Modifier.weight(1f)) { norm = !norm }
        }
        if (arrangement) LiveChip("Export Video (.mp4)", exportVideo, Modifier.fillMaxWidth()) { exportVideo = !exportVideo }
    }
}

@Composable
private fun StemsDialog(ui: UiState) {
    var bits by remember { mutableIntStateOf(24) }
    val tracks = ui.tracks.filter { !it.isGroup && ui.arr.places.any { p -> p.track == it.id } }
    LiveDialog("Export stems (${"%.1f".format(ui.arr.selStart)}–${"%.1f".format(ui.arr.selEnd)})", { ui.dialog = null }, width = 340.dp, actions = {
        Btn("Cancel", false, Modifier.width(68.dp).height(26.dp)) { ui.dialog = null }
        Btn("Export", tracks.isNotEmpty(), Modifier.width(74.dp).height(26.dp), Pal.orange) {
            if (tracks.isEmpty()) return@Btn
            ui.dialog = null; ui.busy = true
            ui.scope.launch {
                ui.arrPush(); val beats = (ui.arr.selEnd - ui.arr.selStart).toDouble().coerceAtLeast(1.0); var ok = 0
                for (t in tracks) {
                    Native.setArrExportStart(ui.arr.selStart.toDouble())
                    if (ui.exportFile("stem_${t.id + 1}_${t.name}", bits, 1, t.id, -2, beats, 2.0, false, true, true, false) >= 0) ok++
                }
                ui.busy = false; ui.message = "$ok stem(s) saved to Music/MiniDAW"
            }
        }
    }) {
        Text("${tracks.size} track(s) with clips on the timeline", fontSize = 11.sp, color = Pal.text)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (b in intArrayOf(16, 24, 32)) LiveChip(if (b == 32) "32f" else "$b-bit", bits == b, Modifier.weight(1f)) { bits = b } }
    }
}

private fun fmtBeats(b: Float): String = if (b == b.toInt().toFloat()) b.toInt().toString() else String.format(java.util.Locale.US, "%.2f", b)
