package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

// Инструмент 9 «Genome» (Genome.h): круг из 12 ветвей вокруг семени, 24 гена, New Seed / Mutate / Plant Selected, Sample Evolve.
object Gn {
    const val NG = 24; const val NB = 12; const val BRANCH = 24; const val SEEDID = 25; const val NEWSEED = 30; const val MUTATE = 31; const val PLANT = 32; const val BRANCHES = 100
    val geneNames = listOf("FM Ratio", "FM Index", "FM Decay", "FM Feedback", "Inharmonic", "Osc Shape", "Pulse Width", "FM / Osc Mix", "Sub", "Noise", "Cutoff", "Reso",
        "Filter Env", "Filter Decay", "Resonator Mix", "Res Feedback", "Res Damping", "Res Detune", "Attack", "Decay", "Sustain", "Vibrato", "Stereo Spread", "Drive")
    val instParams = listOf("Atonality", "Release", "Tone", "Tuning", "Volume")
}

/** Состояние панели: выбранная ветвь, ход эволюции и история ошибки. */
private class GnState { var sel by mutableIntStateOf(-1); var running by mutableStateOf(false); var progress by mutableIntStateOf(0); var hist by mutableStateOf(FloatArray(0)); var info by mutableStateOf(""); var srcIdx by mutableIntStateOf(0) }

private fun noteName(n: Int) = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")[n % 12] + (n / 12 - 1)

@Composable
fun GenomePanel(ui: UiState, t: TrackUi) {
    val st = remember(t.id) { GnState() }
    LaunchedEffect(t.id) { ui.refreshExt(t) }
    val x = t.wtX
    fun refresh() { ui.scope.launch { delay(60); ui.refreshExt(t) } }
    fun audition(k: Int) {   // прослушивание ветви (k >= 0) или семени (k = -1) нотой C4
        st.sel = k; ui.setExt(t, Gn.BRANCH, k.toFloat()); Native.c(Native.OP_NOTE_ON, t.id, 60, 100)
        ui.scope.launch { delay(650); Native.c(Native.OP_NOTE_OFF, t.id, 60, 0); delay(40); ui.setExt(t, Gn.BRANCH, -1f) }
    }
    // кандидаты для Sample Evolve: аудио-клипы текущей сцены
    val sc = ui.selScene
    val srcs = if (sc >= 0) ui.tracks.filter { !it.isInst && !it.isGroup && it.clips.getOrNull(sc)?.empty == false } else emptyList()
    DeviceCardPublic("GENOME", Pal.green, Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---- круг: семя в центре, 12 ветвей
            Canvas(Modifier.size(200.dp).background(Pal.bg, RoundedCornerShape(100.dp)).border(1.dp, Pal.line, RoundedCornerShape(100.dp))
                .pointerInput(t.id) {
                    detectTapGestures(onTap = { o ->
                        val c = Offset(size.width / 2f, size.height / 2f); val dx = o.x - c.x; val dy = o.y - c.y; val dist = hypot(dx, dy)
                        if (dist < size.width * 0.16f) audition(-1)
                        else { var a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 90.0; if (a < 0) a += 360.0; audition(((a + 15.0) / 30.0).toInt() % 12) }
                    })
                }) {
                val c = Offset(size.width / 2f, size.height / 2f); val r0 = size.width * 0.16f
                var sd = 0f; for (k in 0 until Gn.NB) { var d = 0f; for (g in 0 until Gn.NG) d += abs(x[Gn.BRANCHES + k * Gn.NG + g] - x[g]); sd = max(sd, d / Gn.NG) }
                for (k in 0 until Gn.NB) {
                    val ang = Math.toRadians(-90.0 + k * 30.0); var d = 0f; for (g in 0 until Gn.NG) d += abs(x[Gn.BRANCHES + k * Gn.NG + g] - x[g]); d /= Gn.NG
                    val len = size.width * (0.30f + 0.12f * (if (sd > 0f) d / sd else 0f)); val ex = c.x + cos(ang).toFloat() * len; val ey = c.y + sin(ang).toFloat() * len
                    val hue = (x[Gn.BRANCHES + k * Gn.NG + 0] * 200f + x[Gn.BRANCHES + k * Gn.NG + 10] * 160f) % 360f; val col = Color.hsv(hue, 0.65f, 0.55f + 0.4f * x[Gn.BRANCHES + k * Gn.NG + 10])
                    val selected = st.sel == k
                    drawLine(col.copy(alpha = 0.7f), Offset(c.x + cos(ang).toFloat() * r0, c.y + sin(ang).toFloat() * r0), Offset(ex, ey), if (selected) 5f else 3f)
                    drawCircle(col, size.width * 0.045f, Offset(ex, ey)); if (selected) drawCircle(Color.White, size.width * 0.06f, Offset(ex, ey), style = Stroke(3f))
                }
                val sh = (x[0] * 200f + x[10] * 160f) % 360f
                drawCircle(Color.hsv(sh, 0.7f, 0.9f), r0); drawCircle(Color.White.copy(alpha = if (st.sel == -1) 1f else 0.3f), r0, style = Stroke(3f))
                drawCircle(Color.Black.copy(alpha = 0.35f), r0 * 0.45f, Offset(c.x - r0 * 0.15f, c.y - r0 * 0.1f))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Btn("New Seed", false, Modifier.width(78.dp).height(28.dp), Pal.green) { ui.setExt(t, Gn.NEWSEED, (System.nanoTime() and 0xFFFFFF).toFloat()); st.sel = -1; refresh() }
                    Btn("Mutate ±15%", false, Modifier.width(92.dp).height(28.dp), Pal.green) { ui.setExt(t, Gn.MUTATE, 0.15f); refresh() }
                    Btn("Plant Selected", st.sel >= 0, Modifier.width(104.dp).height(28.dp), Pal.orange) { if (st.sel >= 0) { ui.setExt(t, Gn.PLANT, st.sel.toFloat()); st.sel = -1; refresh() } else ui.message = L("Сначала нажмите на ветвь", "Tap a branch first") }
                }
                Text(L("Тап по ветви - прослушать вариацию (C4), по центру - семя. «Plant Selected» делает ветвь новым семенем и выращивает новые ветви.", "Tap a branch to audition the variation (C4), the centre plays the seed. “Plant Selected” makes the branch the new seed and grows new branches."), color = Pal.dim, fontSize = 9.sp)
                // ---- 24 гена: столбики, тянуть пальцем
                Text("GENES", color = Pal.dim, fontSize = 9.sp)
                var hover by remember { mutableIntStateOf(-1) }
                Canvas(Modifier.fillMaxWidth().height(54.dp).background(Pal.bg, RoundedCornerShape(2.dp))
                    .pointerInput(t.id) {
                        detectTapGestures(onTap = { o -> val i = (o.x / size.width * Gn.NG).toInt().coerceIn(0, Gn.NG - 1); hover = i; ui.setExt(t, i, (1f - o.y / size.height).coerceIn(0f, 1f)) })
                    }
                    .pointerInput(t.id) {
                        detectDragGestures(onDragEnd = { refresh() }) { ch, _ -> ch.consume(); val i = (ch.position.x / size.width * Gn.NG).toInt().coerceIn(0, Gn.NG - 1); hover = i; ui.setExt(t, i, (1f - ch.position.y / size.height).coerceIn(0f, 1f)) }
                    }) {
                    val cw = size.width / Gn.NG
                    for (i in 0 until Gn.NG) { val v = x[i].coerceIn(0f, 1f); val col = if (i == hover) Pal.green else Pal.yellow.copy(alpha = 0.85f)
                        drawRect(col, Offset(cw * i + 1.5f, size.height * (1f - v)), Size(cw - 3f, max(2f, size.height * v))) }
                }
                Text(if (hover >= 0) "${Gn.geneNames[hover]}: ${"%.0f".format(x[hover] * 100f)}%" else "seed #${x[Gn.SEEDID].toInt()}", color = Pal.text, fontSize = 10.sp)
                // ---- Sample Evolve
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (srcs.isNotEmpty()) Chooser(srcs.map { it.name }, st.srcIdx.coerceIn(0, srcs.size - 1), { st.srcIdx = it }, Modifier.width(100.dp))
                    Btn(if (st.running) "Cancel" else "Sample Evolve", st.running, Modifier.width(100.dp).height(28.dp), Pal.red) {
                        if (st.running) Native.genomeCancel()
                        else {
                            val src = srcs.getOrNull(st.srcIdx.coerceIn(0, max(0, srcs.size - 1)))
                            if (src == null) ui.message = L("Выберите сцену с аудио-клипом (в SESSION)", "Select a scene with an audio clip (in SESSION)")
                            else {
                                val clip = src.clips[sc]; val frames = min(clip.frames, 48000)
                                st.running = true; st.progress = 0; st.info = ""
                                val start = FloatArray(Gn.NG) { x[it] }
                                ui.scope.launch {
                                    val res = withContext(Dispatchers.Default) {
                                        val pcm = Native.clipAudio(src.id, sc, frames)
                                        if (pcm == null || pcm.size < 4096) null else {
                                            val n = pcm.size / 2; val mono = FloatArray(n) { 0.5f * (pcm[it * 2] + pcm[it * 2 + 1]) }
                                            val out = FloatArray(Gn.NG); val hist = FloatArray(50)
                                            val note = Native.genomeEvolve(mono, n, 48000, start, (System.nanoTime() and 0x7FFFFFFF).toInt(), 50, out, hist)
                                            Triple(note, out, hist)
                                        }
                                    }
                                    st.running = false
                                    if (res == null || res.first < 0) { st.info = L("Не удалось: слишком короткий клип или эволюция уже идёт", "Failed: clip too short or evolution already running") }
                                    else { for (g in 0 until Gn.NG) ui.setExt(t, g, res.second[g]); ui.setExt(t, Gn.BRANCH, -1f); st.hist = res.third; st.sel = -1; refresh()
                                        st.info = L("Готово: подобрано под ${noteName(res.first)}, ошибка ${"%.2f".format(res.third[0])} → ${"%.2f".format(res.third.last())}", "Done: matched at ${noteName(res.first)}, error ${"%.2f".format(res.third[0])} → ${"%.2f".format(res.third.last())}") }
                                }
                                ui.scope.launch { while (st.running) { st.progress = Native.genomeProgress(); delay(120) } }
                            }
                        }
                    }
                    if (st.running) Text("${st.progress}/50", color = Pal.yellow, fontSize = 10.sp)
                }
                if (srcs.isEmpty()) Text(L("Sample Evolve: выберите сцену с аудио-клипом - Genome подберёт гены под его тембр.", "Sample Evolve: select a scene with an audio clip and Genome will match its timbre."), color = Pal.dim, fontSize = 9.sp)
                if (st.info.isNotEmpty()) Text(st.info, color = Pal.green, fontSize = 10.sp)
                if (st.hist.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(26.dp).background(Pal.bg)) {
                    val h = st.hist; val mx = max(1e-3f, h.max()); val p = Path()
                    for (i in h.indices) { val px = size.width * i / (h.size - 1).coerceAtLeast(1); val py = size.height * (1f - 0.9f * h[i] / mx) - 2f; if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
                    drawPath(p, Pal.green, style = Stroke(2f))
                }
            }
        }
    }
}
