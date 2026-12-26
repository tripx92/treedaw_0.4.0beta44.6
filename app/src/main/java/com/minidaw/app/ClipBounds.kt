package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.*

/** Сетка и режим Warp-маркеров Clip View (общие для волны и панели границ). */
object ClipGrid {
    val NAMES = listOf("Off", "1/4", "1/8", "1/16", "1/32", "1/8T", "1/16T")
    private val STEPS = floatArrayOf(0f, 1f, 0.5f, 0.25f, 0.125f, 1f / 3f, 1f / 6f)
    var idx by mutableIntStateOf(3)
    var snap by mutableStateOf(true)
    var cursor by mutableFloatStateOf(-1f)     // курсор правки Clip View (доли клипа), для кнопок Set
    var warpEdit by mutableStateOf(false)      // серый: маркеры не редактируются; жёлтый: расстановка и правка
    /** Шаг сетки в долях; при Off - 1/16. */
    fun step(): Float = if (idx == 0) 0.25f else STEPS[idx]
    /** Шаг линий сетки на экране: выбранный, пока линии не ближе 8 px, иначе авто-шаг по масштабу. */
    fun drawStep(ppb: Float, auto: Float): Float = if (idx != 0 && STEPS[idx] * ppb >= 8f) STEPS[idx] else auto
}

// --------- 1.1.1 <-> доли (зеркало clipb:: из ClipBounds.h; 4/4, 1.1.1 = 0.0)
fun bbsText(b: Float): String { val s = Math.round(max(0f, b) * 4f); return "${s / 16 + 1}.${(s / 4) % 4 + 1}.${s % 4 + 1}" }
fun parseBbs(str: String): Float? {
    val nums = str.trim().split(Regex("[\\s.,:]+")).filter { it.isNotEmpty() }
    if (nums.isEmpty() || nums.size > 3) return null
    val v = intArrayOf(1, 1, 1)
    for ((i, n) in nums.withIndex()) v[i] = n.toIntOrNull() ?: return null
    if (v[0] < 1 || v[1] !in 1..4 || v[2] !in 1..4) return null
    return (v[0] - 1) * 4f + (v[1] - 1) + (v[2] - 1) * 0.25f
}
/** 0 <= Start <= Loop < End <= maxLen (между Loop и End минимум 1/16). */
fun validateBounds(s: Float, l: Float, e: Float, maxLen: Float): Triple<Float, Float, Float> {
    val m = max(0.25f, maxLen); val e2 = e.coerceIn(0.25f, m); val l2 = l.coerceIn(0f, e2 - 0.25f); val s2 = s.coerceIn(0f, l2)
    return Triple(s2, l2, e2)
}

private fun boundsOf(clip: ClipUi): Triple<Float, Float, Float> {
    val len = max(0.25f, clip.lenBeats)
    val ls = if (clip.type == 1) clip.info[22].coerceIn(0f, max(0f, len - 0.25f)) else 0f
    val le = if (clip.info[25] > ls + 0.25f && clip.info[25] < len - 1e-4f) clip.info[25] else len
    return Triple(if (clip.type == 1) clip.info[4] else 0f, ls, le)
}

/** Применить границы: Start в источнике (аудио), Loop Start и Loop End - внутри клипа. */
private fun applyBounds(ui: UiState, t: TrackUi, s: Int, clip: ClipUi, st: Float, ls: Float, le: Float) {
    val len = max(0.25f, clip.lenBeats)
    val v = validateBounds(st, ls, le, len)
    if (clip.type == 1) ui.setClip(t, s, Native.C_START, v.first)
    ui.setClip(t, s, Native.C_LSTART, v.second)
    ui.setClip(t, s, Native.C_LEND, if (v.third >= len - 1e-4f) 0f else v.third)
}

@Composable
fun ClipToolbar(ui: UiState, t: TrackUi, s: Int, clip: ClipUi) {
    val (st, ls, le) = boundsOf(clip)
    var dlg by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        // Set: ставит границу в позицию курсора (тап по волне) или, если курсора нет, в позицию воспроизведения
        ui.tick
        val pr = if (t.playing == s) ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] else -1f
        val here = if (ClipGrid.cursor >= 0f) ClipGrid.cursor else if (pr >= 0f) pr * max(0.25f, clip.lenBeats) else -1f
        @Composable fun setBtn(en: Boolean, apply: (Float) -> Unit) = Box(Modifier.width(26.dp).height(24.dp).clip(RoundedCornerShape(3.dp)).background(Pal.btn)
            .pointerInput(en, here) { if (en) detectTapGestures { if (here >= 0f) apply((Math.round(here * 4f) / 4f)) else ui.message = L("Поставьте курсор тапом по волне или запустите клип", "Tap the wave to place the cursor or play the clip") } }, contentAlignment = Alignment.Center) {
            Text("Set", fontSize = 10.sp, color = if (en) Pal.text else Pal.dim)
        }
        Plate("▶ Start", bbsText(st), clip.type == 1, Pal.orange, { dlg = true }) { d -> applyBounds(ui, t, s, clip, st + d, ls, le) }
        setBtn(clip.type == 1) { v -> applyBounds(ui, t, s, clip, v, ls, le) }
        Plate("Loop", bbsText(ls), true, Pal.green, { dlg = true }) { d -> applyBounds(ui, t, s, clip, st, ls + d, le) }
        setBtn(true) { v -> applyBounds(ui, t, s, clip, st, v, le) }
        Plate("End ◀", bbsText(le), true, Pal.blue, { dlg = true }) { d -> applyBounds(ui, t, s, clip, st, ls, le + d) }
        setBtn(true) { v -> applyBounds(ui, t, s, clip, st, ls, v) }
        Text("Grid", color = Pal.dim, fontSize = 10.sp)
        Chooser(ClipGrid.NAMES, ClipGrid.idx, { ClipGrid.idx = it }, Modifier.width(70.dp).height(22.dp))
        Btn("∿ Env", EnvUi.open, Modifier.width(60.dp).height(22.dp), Pal.orange) { EnvUi.open = !EnvUi.open }
        Btn("Snap", ClipGrid.snap, Modifier.width(48.dp).height(22.dp), Pal.orange) { ClipGrid.snap = !ClipGrid.snap }
        if (clip.type == 1) Box(Modifier.width(72.dp).height(22.dp).clip(RoundedCornerShape(3.dp)).background(if (ClipGrid.warpEdit) Pal.yellow else Pal.btn)
            .pointerInput(Unit) { detectTapGestures { ClipGrid.warpEdit = !ClipGrid.warpEdit } }, contentAlignment = Alignment.Center) {
            Text("▼ WARP", fontSize = 11.sp, color = if (ClipGrid.warpEdit) Color.Black else Pal.dim)
        }
    }
    if (dlg) BoundsDialog(ui, t, s, clip) { dlg = false }
}

/** Плашка границы: вертикальный свайп сдвигает на шаг сетки, тап открывает общее окно ввода. */
@Composable
private fun Plate(name: String, text: String, enabled: Boolean, color: Color, onTap: () -> Unit, onStep: (Float) -> Unit) {
    val step by rememberUpdatedState(onStep)
    val bgCol = if (Pal.live) Color(0xFF2B2F36) else Pal.panel2
    val valCol = if (!enabled) Pal.dim else if (Pal.live) Color(0xFFF4F6F8) else Pal.text
    Column(Modifier.width(78.dp).height(36.dp).clip(RoundedCornerShape(3.dp)).background(bgCol).border(1.dp, if (enabled) color else Pal.line, RoundedCornerShape(3.dp))
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            var acc = 0f; val px = 14.dp.toPx()
            detectVerticalDragGestures(onDragStart = { acc = 0f }) { ch, dy ->
                ch.consume(); acc += dy
                while (abs(acc) >= px) { val dir = if (acc < 0) 1f else -1f; acc -= dir * -px; step(dir * ClipGrid.step()) }
            }
        }
        .pointerInput(enabled) { if (enabled) detectTapGestures { onTap() } },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(name, color = if (enabled) color else Pal.dim, fontSize = 9.sp)
        Text(text, color = valCol, fontSize = 13.sp)
    }
}

@Composable
private fun BoundsDialog(ui: UiState, t: TrackUi, s: Int, clip: ClipUi, onClose: () -> Unit) {
    val (st0, ls0, le0) = remember { boundsOf(clip) }
    var st by remember { mutableFloatStateOf(st0) }; var ls by remember { mutableFloatStateOf(ls0) }; var le by remember { mutableFloatStateOf(le0) }
    val len = max(0.25f, clip.lenBeats)
    var texts by remember { mutableStateOf(listOf(bbsText(st0), bbsText(ls0), bbsText(le0))) }
    var err by remember { mutableStateOf("") }
    fun fix() { val v = validateBounds(st, ls, le, len); st = v.first; ls = v.second; le = v.third; texts = listOf(bbsText(st), bbsText(ls), bbsText(le)) }
    fun shift(i: Int, d: Float) { when (i) { 0 -> st += d; 1 -> ls += d; else -> le += d }; fix(); err = "" }
    fun commit() {
        val p = texts.map { parseBbs(it) }
        if (p.any { it == null }) { err = L("Формат: такт.доля.16-я, например 2.3.1", "Format: bar.beat.sixteenth, e.g. 2.3.1"); return }
        st = p[0]!!; ls = p[1]!!; le = p[2]!!; fix(); err = ""
    }
    Dialog(onDismissRequest = onClose, properties = wideDialogProperties()) {
        Column(Modifier.fillMaxWidth(0.96f).clip(RoundedCornerShape(6.dp)).background(Pal.panel).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(L("Границы клипа  (такт.доля.16-я)", "Clip bounds  (bar.beat.16th)"), color = Pal.orange, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0..2) {
                    val name = listOf("Start", "Loop", "End")[i]; val col = listOf(Pal.orange, Pal.green, Pal.blue)[i]
                    val en = !(i == 0 && clip.type != 1)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(name, color = col, fontSize = 11.sp)
                        TextField(texts[i], { v -> texts = texts.toMutableList().also { it[i] = v } }, enabled = en, singleLine = true,
                            textStyle = TextStyle(fontSize = 22.sp, color = Pal.text), keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Text), modifier = Modifier.fillMaxWidth())
                        if (en) {
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Btn("−1 Bar", false, Modifier.weight(1f).height(30.dp)) { commit(); shift(i, -4f) }
                                Btn("+1 Bar", false, Modifier.weight(1f).height(30.dp)) { commit(); shift(i, 4f) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Btn("−Grid", false, Modifier.weight(1f).height(30.dp)) { commit(); shift(i, -ClipGrid.step()) }
                                Btn("+Grid", false, Modifier.weight(1f).height(30.dp)) { commit(); shift(i, ClipGrid.step()) }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(L("Длина петли (End − Loop): ", "Loop length (End − Loop): ") + String.format(java.util.Locale.US, "%.2f", le - ls) + L(" долей", " beats"), color = Pal.dim, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Btn("÷2", false, Modifier.width(52.dp).height(30.dp), Pal.orange) { commit(); le = ls + max(0.25f, Math.round((le - ls) / 2f * 4f) / 4f); fix() }
                Btn("×2", false, Modifier.width(52.dp).height(30.dp), Pal.orange) { commit(); le = ls + (le - ls) * 2f; fix() }
            }
            if (err.isNotEmpty()) Text(err, color = Pal.red, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.align(Alignment.End)) {
                Btn(L("Отмена", "Cancel"), false, Modifier.width(80.dp).height(34.dp)) { onClose() }
                Btn("OK", true, Modifier.width(80.dp).height(34.dp), Pal.orange) { commit(); if (err.isEmpty()) { applyBounds(ui, t, s, clip, st, ls, le); onClose() } }
            }
        }
    }
}
