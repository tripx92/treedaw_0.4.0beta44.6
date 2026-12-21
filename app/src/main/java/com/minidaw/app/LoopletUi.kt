@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/** Looplet: живой многослойный лупер. Состояние и обзор волны читаются из движка 30 раз в секунду (ext-id см. Looplet.h). */
object Lp {
    const val X_REV = 0; const val X_SPEED = 1; const val X_MON = 2; const val X_LEN = 3; const val X_QUANT = 4; const val CMD = 150
    const val C_MAIN = 1; const val C_STOP = 2; const val C_CLEAR = 3; const val C_UNDO = 4; const val C_REDO = 5; const val C_PLAY = 6
    const val R_STATE = 8; const val R_POS = 9; const val R_SEC = 10; const val R_UNDO = 11; const val R_REDO = 12; const val R_IN = 13; const val R_PEND = 14; const val R_BARS = 15; const val R_WAVE = 32; const val WAVE_N = 96
    val STATE_NAMES = listOf("EMPTY", "REC", "PLAY", "OVERDUB", "STOP")
    val LENGTHS = listOf("Free", "1 Bar", "2 Bars", "4 Bars", "8 Bars")
    val MONITOR = listOf("Always", "While Playing", "Never")
}

@Composable
fun LoopletPanel(ui: UiState, t: TrackUi, slot: Int) {
    val buf = remember(t.id, slot) { FloatArray(160) }
    var tk by remember(t.id, slot) { mutableIntStateOf(0) }          // читается только внутри draw-лямбд: перерисовка без рекомпозиции
    var stateV by remember(t.id, slot) { mutableIntStateOf(0) }
    var pendV by remember(t.id, slot) { mutableIntStateOf(-1) }
    var canUndo by remember(t.id, slot) { mutableStateOf(false) }
    var canRedo by remember(t.id, slot) { mutableStateOf(false) }
    var secV by remember(t.id, slot) { mutableFloatStateOf(0f) }
    var barsV by remember(t.id, slot) { mutableIntStateOf(0) }
    var target by remember(t.id, slot) { mutableIntStateOf(-1) }
    LaunchedEffect(t.id, slot) {
        while (true) {
            if (Native.fxExt(t.id, slot, buf)) {
                val s = buf[Lp.R_STATE].toInt(); if (s != stateV) stateV = s
                val p = buf[Lp.R_PEND].toInt(); if (p != pendV) pendV = p
                val u = buf[Lp.R_UNDO] > 0.5f; if (u != canUndo) canUndo = u
                val r = buf[Lp.R_REDO] > 0.5f; if (r != canRedo) canRedo = r
                val sc = (buf[Lp.R_SEC] * 100f).roundToInt() / 100f; if (sc != secV) secV = sc
                val b = buf[Lp.R_BARS].toInt(); if (b != barsV) barsV = b
                tk++
            }
            delay(33)
        }
    }
    fun cmd(c: Int) { Native.c(Native.OP_FX_EXT, t.id, slot, Lp.CMD, c.toFloat()) }
    val xs = FloatArray(8) { t.cfg[176 + slot * 8 + it] }
    val rev = xs[Lp.X_REV] > 0.5f; val spd = xs[Lp.X_SPEED].roundToInt().coerceIn(0, 2); val lenIdx = xs[Lp.X_LEN].roundToInt().coerceIn(0, 4)
    val mon = xs[Lp.X_MON].roundToInt().coerceIn(0, 2); val quant = xs[Lp.X_QUANT] > 0.5f
    val col = when (stateV) { 1 -> Pal.red; 2 -> Pal.green; 3 -> Pal.orange; else -> Pal.dim }
    val audioTracks = ui.tracks.filter { !it.isInst && !it.isGroup }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // большая кнопка: Record -> Play -> Overdub; кольцо показывает позицию в петле
            Box(Modifier.size(104.dp).pointerInput(t.id, slot) { detectTapGestures(onTap = { cmd(Lp.C_MAIN) }) }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    tk
                    val sw = 9.dp.toPx(); val inset = sw / 2f; val sz = Size(size.width - sw, size.height - sw)
                    drawCircle(Pal.panel2, radius = size.minDimension / 2f)
                    drawArc(Pal.line, 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(sw))
                    if (stateV != 0) drawArc(col, -90f, if (stateV == 1) 360f else 360f * buf[Lp.R_POS].coerceIn(0f, 1f), false, Offset(inset, inset), sz, style = Stroke(sw, cap = StrokeCap.Butt))
                    if (stateV == 1) drawCircle(col.copy(alpha = 0.35f + 0.25f * sin(tk * 0.4f)), radius = size.minDimension / 2f - sw * 1.4f)
                    val g = buf[Lp.R_IN].coerceIn(0f, 1f); drawRect(if (g > 0.95f) Pal.red else Pal.green, Offset(size.width * 0.3f, size.height - 6.dp.toPx()), Size(size.width * 0.4f * g, 3.dp.toPx()))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Lp.STATE_NAMES.getOrElse(stateV) { "-" }, color = if (stateV == 0 || stateV == 4) Pal.text else col, fontSize = 14.sp)
                    val sub = if (pendV >= 0) "→ " + Lp.STATE_NAMES.getOrElse(pendV) { "" } else if (secV > 0f) (if (barsV > 0) "$barsV bar" + (if (barsV > 1) "s" else "") else "%.2f s".format(java.util.Locale.US, secV)) else ""
                    if (sub.isNotEmpty()) Text(sub, color = Pal.dim, fontSize = 9.sp)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(3.dp)).background(Pal.bg)) {
                    tk
                    val n = Lp.WAVE_N; val w = size.width / n; val mid = size.height / 2f
                    for (i in 0 until n) { val a = buf[Lp.R_WAVE + i].coerceIn(0f, 1f); if (a > 0.002f) drawRect(col.copy(alpha = 0.85f), Offset(i * w, mid - a * mid), Size(max(1f, w - 1f), max(1.5f, a * size.height))) }
                    drawLine(Pal.line, Offset(0f, mid), Offset(size.width, mid), 1f)
                    if (stateV >= 2) { val x = buf[Lp.R_POS].coerceIn(0f, 1f) * size.width; drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2f) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Btn("Undo", false, Modifier.width(44.dp).height(26.dp), Pal.orange, if (canUndo) Pal.btn else Pal.panel) { cmd(Lp.C_UNDO) }
                    Btn("Redo", false, Modifier.width(44.dp).height(26.dp), Pal.orange, if (canRedo) Pal.btn else Pal.panel) { cmd(Lp.C_REDO) }
                    Btn("Clear", false, Modifier.width(44.dp).height(26.dp), Pal.red) { cmd(Lp.C_CLEAR) }
                    Btn("Stop", stateV == 4, Modifier.width(40.dp).height(26.dp), Pal.yellow) { cmd(Lp.C_STOP) }
                    Btn("Rev", rev, Modifier.width(38.dp).height(26.dp), Pal.blue) { ui.setFxExt(t, slot, Lp.X_REV, if (rev) 0f else 1f) }
                    Btn("½×", spd == 0, Modifier.width(34.dp).height(26.dp), Pal.blue) { ui.setFxExt(t, slot, Lp.X_SPEED, if (spd == 0) 1f else 0f) }
                    Btn("2×", spd == 2, Modifier.width(34.dp).height(26.dp), Pal.blue) { ui.setFxExt(t, slot, Lp.X_SPEED, if (spd == 2) 1f else 2f) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Length", color = Pal.dim, fontSize = 9.sp); Chooser(Lp.LENGTHS, lenIdx, { ui.setFxExt(t, slot, Lp.X_LEN, it.toFloat()) }, Modifier.width(66.dp))
            Btn("Quant", quant, Modifier.width(44.dp).height(26.dp), Pal.green) { ui.setFxExt(t, slot, Lp.X_QUANT, if (quant) 0f else 1f) }
            Text("Monitor", color = Pal.dim, fontSize = 9.sp); Chooser(Lp.MONITOR, mon, { ui.setFxExt(t, slot, Lp.X_MON, it.toFloat()) }, Modifier.width(96.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val names = audioTracks.map { it.name }
            val sel = audioTracks.indexOfFirst { it.id == target }.let { if (it < 0) audioTracks.indexOfFirst { a -> a.id != t.id }.coerceAtLeast(0) else it }
            Btn("→ Clip", false, Modifier.width(54.dp).height(26.dp), Pal.green) {
                val dst = audioTracks.getOrNull(sel)
                if (dst == null) ui.message = L("Нет аудио-дорожки для клипа", "No audio track to receive the clip")
                else {
                    var sc = ui.selScene.coerceIn(0, ui.sceneCount - 1)
                    while (sc < ui.sceneCount && !dst.clips[sc].empty) sc++   // первый свободный слот, начиная с выбранной сцены
                    if (sc >= ui.sceneCount) ui.message = L("На дорожке «${dst.name}» нет свободных слотов", "No free slot on “${dst.name}”")
                    else if (Native.loopletToClip(t.id, slot, dst.id, sc)) { dst.clips[sc].name = "Loop ${sc + 1}"; ui.scope.launchRefresh(ui); ui.message = L("Петля → «${dst.name}», сцена ${sc + 1}", "Loop → “${dst.name}”, scene ${sc + 1}") }
                    else ui.message = L("Петля пуста или идёт запись", "The loop is empty or still recording")
                }
            }
            if (names.isNotEmpty()) Chooser(names, sel, { target = audioTracks[it].id }, Modifier.width(110.dp))
            Text(L("в первый свободный слот; живая запись не сохраняется в сессии - сделайте → Clip", "to the first free slot; the live buffer is not saved in the session - use → Clip"), color = Pal.dim, fontSize = 8.sp)
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchRefresh(ui: UiState) { launch { delay(200); ui.refreshClips(); ui.noteRev++ } }
