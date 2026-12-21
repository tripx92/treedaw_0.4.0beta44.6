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
import kotlin.math.*

// Карточки эффектов этапа 3: 19 Phase Disperser, 20 Morph Rack, 21 Beat Repeat. Ядро - StageFx.h, ext-индексы описаны там же.

private val US = java.util.Locale.US
private fun f2(fmt: String, vararg a: Any) = String.format(US, fmt, *a)

/** Ext-параметры эффекта слота; обновляются на каждом тике UI (индикаторы 126..135 приходят из ядра). */
@Composable
private fun rememberExt(ui: UiState, t: TrackUi, slot: Int): FloatArray {
    val buf = remember(t.id, slot) { FloatArray(136) }
    ui.tick; Native.fxExt(t.id, slot, buf)
    return buf
}

// ------------------------------------------------------------------ 19 Phase Disperser
/** Групповая задержка каскада из n одинаковых all-pass звеньев 2-го порядка на частоте f (мс), численно по фазе. */
internal fun dispGroupDelayMs(f0: Float, q: Float, n: Int, f: Float): Float {
    val sr = 48000.0; val w0 = 2.0 * PI * min(f0.toDouble(), 21600.0) / sr; val al = sin(w0) / (2.0 * q); val a0 = 1.0 + al
    val b0 = (1.0 - al) / a0; val b1 = -2.0 * cos(w0) / a0; val b2 = (1.0 + al) / a0; val a1 = b1; val a2 = (1.0 - al) / a0
    fun ph(fr: Double): Double {
        val w = 2.0 * PI * fr / sr; val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        return atan2(-(b1 * s1 + b2 * s2), b0 + b1 * c1 + b2 * c2) - atan2(-(a1 * s1 + a2 * s2), 1.0 + a1 * c1 + a2 * c2)
    }
    val d = f * 0.01; var dp = ph(f + d) - ph(f - d)
    while (dp > PI) dp -= 2 * PI; while (dp < -PI) dp += 2 * PI
    val dw = 2.0 * PI * (2 * d) / sr
    return max(0.0, -dp / dw * n / 48.0).toFloat()
}

private fun dispAmount(v: Float) = 1 + (v.coerceIn(0f, 1f) * 31f + 0.5f).toInt()
private fun dispFreq(v: Float) = 20f * 1000f.pow(v.coerceIn(0f, 1f))
private fun dispQ(v: Float) = 0.1f * 100f.pow(v.coerceIn(0f, 1f))

@Composable
fun DisperserPanel(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val n = dispAmount(p[0]); val f0 = dispFreq(p[1]); val q = dispQ(p[2])
    Box(Modifier.fillMaxWidth().height(92.dp)) {
        Canvas(Modifier.fillMaxSize().background(Pal.bg, RoundedCornerShape(2.dp))
            .pointerInput(t.id, slot) {
                detectTapGestures(onTap = { o -> ui.setFx(t, slot, 1, (o.x / size.width).coerceIn(0f, 1f)); ui.setFx(t, slot, 2, (1f - o.y / size.height).coerceIn(0f, 1f)) })
            }
            .pointerInput(t.id, slot) {
                detectDragGestures { ch, _ -> ch.consume(); val o = ch.position
                    ui.setFx(t, slot, 1, (o.x / size.width).coerceIn(0f, 1f)); ui.setFx(t, slot, 2, (1f - o.y / size.height).coerceIn(0f, 1f)) }
            }) {
            val w = size.width; val h = size.height
            for (fr in listOf(100f, 1000f, 10000f)) { val x = w * ln(fr / 20f) / ln(1000f); drawLine(Pal.panel2, Offset(x, 0f), Offset(x, h), 1f) }
            fun yOf(g: Float) = h - (h - 6f) * (ln(1f + g / 0.05f) / ln(1f + 3000f / 0.05f)).coerceIn(0f, 1f) - 2f
            val path = Path(); val pts = 140
            for (i in 0..pts) { val fr = 20f * 1000f.pow(i / pts.toFloat()); val x = w * i / pts.toFloat(); val y = yOf(dispGroupDelayMs(f0, q, n, fr))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            drawPath(path, Pal.yellow, style = Stroke(2f))
            val px = w * ln(f0 / 20f) / ln(1000f); val py = yOf(dispGroupDelayMs(f0, q, n, f0))
            drawLine(Pal.yellow.copy(alpha = 0.35f), Offset(px, py), Offset(px, h), 1f); drawCircle(Pal.red, 6f, Offset(px, py)); drawCircle(Color.White, 2.5f, Offset(px, py))
        }
        Text(f2("group delay  %.1f ms @ %.0f Hz", dispGroupDelayMs(f0, q, n, f0), f0), color = Pal.dim, fontSize = 9.sp, modifier = Modifier.padding(4.dp))
        Text("20 Hz", color = Pal.dim, fontSize = 8.sp, modifier = Modifier.align(Alignment.BottomStart).padding(2.dp))
        Text("20 kHz", color = Pal.dim, fontSize = 8.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp))
    }
}

// ------------------------------------------------------------------ 20 Morph Rack
private val MR_ALGOS = listOf("Bypass", "Freq Shifter", "Comb Res", "Ring / FM", "Grain Delay", "Glitch Stutter", "Vowel", "Wavefolder")
private val MR_P1 = listOf("-", "Shift", "Pitch", "Carrier", "Time", "Step", "Vowel", "Fold")
private val MR_P2 = listOf("-", "Feedback", "Feedback", "Ring>FM", "Grain Pt", "Chance", "Sharp", "Bias")
private val MR_ROUTES = listOf("Serial 1>2>3>4", "Parallel 1+2+3+4", "Split 1>2 || 3>4")
private val MR_SRC = listOf("Off", "LFO 1", "LFO 2", "Step Seq", "Env")
private val MR_DST = listOf("Off", "Morph") + (1..4).flatMap { k -> listOf("S$k P1", "S$k P2", "S$k Mix") }
private val MR_SHAPES = listOf("Sine", "Tri", "Saw", "Square", "S&H")
private val MR_LFO_DIV = listOf("16", "8", "4", "2", "1", "1/2", "1/4", "1/8")
private val MR_SEQ_DIV = listOf("1/4", "1/8", "1/16", "1/32")

@Composable
fun MorphRackPanel(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val x = rememberExt(ui, t, slot)
    var tab by remember(t.id, slot) { mutableIntStateOf(0) }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    val live = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v); ui.setFxExt(t, slot, 4, 1f) }   // правка ручки слота -> режим Live
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Chooser(MR_ROUTES, x[0].toInt().coerceIn(0, 2), { set(0, it.toFloat()) }, Modifier.width(130.dp))
        Text(if (x[4] > 0.5f) "LIVE" else "A⇄B", color = if (x[4] > 0.5f) Pal.green else Pal.yellow, fontSize = 10.sp)
    }
    // ---- 4 слота
    for (k in 0 until 4) {
        val b = 8 + k * 4; val al = x[b].toInt().coerceIn(0, 7)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${k + 1}", color = Pal.yellow, fontSize = 11.sp, modifier = Modifier.width(10.dp))
            Chooser(MR_ALGOS, al, { live(b, it.toFloat()) }, Modifier.width(92.dp))
            if (al > 0) {
                Knob(MR_P1[al], x[b + 1], f2("%.0f%%", x[b + 1] * 100f), Pal.yellow, { live(b + 1, it) }, knob = 34.dp)
                Knob(MR_P2[al], x[b + 2], f2("%.0f%%", x[b + 2] * 100f), Pal.yellow, { live(b + 2, it) }, knob = 34.dp)
                Knob("Mix", x[b + 3], f2("%.0f%%", x[b + 3] * 100f), Pal.green, { live(b + 3, it) }, default = 1f, knob = 34.dp)
            }
        }
    }
    // ---- MORPH A ⇄ B
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("Set A", false, Modifier.width(48.dp).height(26.dp), Pal.green) { set(100, 1f) }
            Text("MORPH A ⇄ B", color = Pal.yellow, fontSize = 11.sp)
            Btn("Set B", false, Modifier.width(48.dp).height(26.dp), Pal.green) { set(101, 1f) }
            Text(f2("%.0f%%", p[0] * 100f), color = Pal.text, fontSize = 10.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(30.dp).background(Pal.bg, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp))
            .pointerInput(t.id, slot) { detectTapGestures(onTap = { o -> ui.setFx(t, slot, 0, (o.x / size.width).coerceIn(0f, 1f)) }) }
            .pointerInput(t.id, slot) { detectDragGestures { ch, _ -> ch.consume(); ui.setFx(t, slot, 0, (ch.position.x / size.width).coerceIn(0f, 1f)) } }) {
            val w = size.width; val h = size.height; val m = p[0].coerceIn(0f, 1f)
            drawRect(Pal.yellow.copy(alpha = 0.55f * (1f - m) + 0.1f), Offset(0f, 0f), Size(w * 0.5f, h)); drawRect(Pal.green.copy(alpha = 0.55f * m + 0.1f), Offset(w * 0.5f, 0f), Size(w * 0.5f, h))
            val eff = x[131].coerceIn(0f, 1f); drawRect(Color.White.copy(alpha = 0.5f), Offset(w * eff - 1f, 0f), Size(2f, h))   // итоговое (сглаженное) положение с учётом модуляции
            drawRect(Color.White, Offset(w * m - 3f, 0f), Size(6f, h))
        }
    }
    // ---- модуляторы
    Chooser(listOf("LFO 1", "LFO 2", "Step Seq", "Env", "Matrix"), tab, { tab = it }, Modifier.fillMaxWidth())
    when (tab) {
        0, 1 -> { val b = 60 + tab * 4
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                Knob("Rate", x[b], if (x[b + 1] > 0.5f) MR_LFO_DIV[(x[b] * 8f).toInt().coerceIn(0, 7)] else f2("%.2f Hz", 0.05f * 400f.pow(x[b])), Pal.yellow, { set(b, it) }, knob = 40.dp)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Btn(if (x[b + 1] > 0.5f) "Sync" else "Hz", x[b + 1] > 0.5f, Modifier.width(52.dp).height(24.dp), Pal.green) { set(b + 1, if (x[b + 1] > 0.5f) 0f else 1f) }
                    Chooser(MR_SHAPES, x[b + 2].toInt().coerceIn(0, 4), { set(b + 2, it.toFloat()) }, Modifier.width(76.dp))
                }
                Canvas(Modifier.width(60.dp).height(36.dp).background(Pal.bg)) { val v = x[126 + tab]; val cx = size.width * 0.5f; drawLine(Pal.panel2, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1f)
                    drawRect(Pal.yellow, Offset(cx - 5f, size.height / 2 - v * size.height / 2f), Size(10f, max(2f, abs(v) * size.height / 2f)).let { Size(it.width, it.height) }) }
            } }
        2 -> {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Chooser(MR_SEQ_DIV, (x[68] * 4f).toInt().coerceIn(0, 3), { set(68, (it + 0.5f) / 4f) }, Modifier.width(54.dp))
                Knob("Glide", x[69], f2("%.0f%%", x[69] * 100f), Pal.yellow, { set(69, it) }, knob = 34.dp)
            }
            Canvas(Modifier.fillMaxWidth().height(58.dp).background(Pal.bg, RoundedCornerShape(2.dp))
                .pointerInput(t.id, slot) { detectTapGestures(onTap = { o -> val i = (o.x / size.width * 16f).toInt().coerceIn(0, 15); set(70 + i, (1f - o.y / size.height).coerceIn(0f, 1f)) }) }
                .pointerInput(t.id, slot) { detectDragGestures { ch, _ -> ch.consume(); val o = ch.position; val i = (o.x / size.width * 16f).toInt().coerceIn(0, 15); set(70 + i, (1f - o.y / size.height).coerceIn(0f, 1f)) } }) {
                val cw = size.width / 16f; val cur = x[130].toInt()
                for (i in 0 until 16) { val v = x[70 + i].coerceIn(0f, 1f); val hh = size.height * v
                    drawRect(if (i == cur) Pal.green else Pal.yellow.copy(alpha = 0.8f), Offset(cw * i + 1.5f, size.height - hh), Size(cw - 3f, max(2f, hh))) }
            } }
        3 -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Knob("Attack", x[90], f2("%.1f ms", 1f * 200f.pow(x[90])), Pal.yellow, { set(90, it) }, knob = 38.dp)
            Knob("Release", x[91], f2("%.0f ms", 20f * 75f.pow(x[91])), Pal.yellow, { set(91, it) }, knob = 38.dp)
            Knob("Gain", x[92], f2("%.0f%%", x[92] * 100f), Pal.yellow, { set(92, it) }, knob = 38.dp)
            Canvas(Modifier.width(12.dp).height(44.dp).background(Pal.bg)) { val v = x[129].coerceIn(0f, 1f); drawRect(Pal.green, Offset(0f, size.height * (1f - v)), Size(size.width, size.height * v)) }
        }
        else -> for (s in 0 until 8) { val b = 102 + s * 3
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Chooser(MR_SRC, x[b].toInt().coerceIn(0, 4), { set(b, it.toFloat()) }, Modifier.width(66.dp))
                Chooser(MR_DST, x[b + 1].toInt().coerceIn(0, 13), { set(b + 1, it.toFloat()) }, Modifier.width(68.dp))
                Knob("Amt", x[b + 2] * 0.5f + 0.5f, f2("%+.0f%%", x[b + 2] * 100f), Pal.yellow, { set(b + 2, it * 2f - 1f) }, default = 0.5f, bipolar = true, knob = 30.dp)
            } }
    }
}

// ------------------------------------------------------------------ 21 Beat Repeat
private val BR_INTERVAL = listOf("1/4 Bar", "1/2 Bar", "1 Bar", "2 Bars", "4 Bars")
private val BR_GRID = listOf("1/2", "1/4", "1/8", "1/12", "1/16", "1/24", "1/32", "1/64")
private val BR_GATE = listOf("1/16", "1/8", "1/4", "1/2", "1 Bar", "2 Bars", "4 Bars")
private val BR_MODE = listOf("Mix", "Insert", "Gate")
private val BR_INT_B = floatArrayOf(1f, 2f, 4f, 8f, 16f)
private val BR_GATE_B = floatArrayOf(0.25f, 0.5f, 1f, 2f, 4f, 8f, 16f)

internal fun brPick(v: Float, n: Int) = (v * n).toInt().coerceIn(0, n - 1)

@Composable
fun BeatRepeatPanel(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val x = rememberExt(ui, t, slot)
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    val intB = BR_INT_B[brPick(p[0], 5)]; val offStep = (p[1] * 15f + 0.5f).toInt().coerceIn(0, 15); val gateB = BR_GATE_B[brPick(p[5], 7)]
    val gateSteps = (gateB / intB * 16f).coerceIn(1f, 16f)
    val beat = ui.snap[0].toDouble(); val phase = (((beat - intB * offStep / 16.0) % intB) + intB) % intB
    val cursor = (phase / intB * 16.0).toInt().coerceIn(0, 15); val active = x[126] > 0.5f
    // 16-шаговая шкала интервала: зона Offset..Gate, бегущий курсор; тап по ячейке задаёт Offset
    Canvas(Modifier.fillMaxWidth().height(40.dp).background(Pal.bg, RoundedCornerShape(2.dp))
        .pointerInput(t.id, slot) { detectTapGestures(onTap = { o -> val i = (o.x / size.width * 16f).toInt().coerceIn(0, 15); ui.setFx(t, slot, 1, i / 15f) }) }) {
        val cw = size.width / 16f
        for (i in 0 until 16) {
            val rel = (i - offStep + 16) % 16; val inZone = rel < gateSteps.toInt().coerceAtLeast(1)
            val col = when { active && i == (offStep + (x[127] * gateSteps).toInt()) % 16 -> Pal.red; i == cursor -> Pal.green; inZone -> Pal.yellow.copy(alpha = 0.7f); else -> Pal.panel2 }
            drawRect(col, Offset(cw * i + 1.5f, 3f), Size(cw - 3f, size.height - 6f))
        }
        drawRect(Pal.orange, Offset(cw * offStep, 0f), Size(2f, size.height))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        // HOLD REPEAT: пока палец на кнопке - принудительный захват и зацикливание; отпустили - серия заканчивается
        Box(Modifier.weight(1f).height(36.dp).background(if (x[5] > 0.5f) Pal.red else Pal.btn, RoundedCornerShape(4.dp)).border(1.dp, Pal.red, RoundedCornerShape(4.dp))
            .pointerInput(t.id, slot) {
                detectTapGestures(onPress = { set(5, 1f); try { tryAwaitRelease() } finally { set(5, 0f) } })
            }, contentAlignment = Alignment.Center) {
            Text("HOLD REPEAT", color = if (x[5] > 0.5f) Color.Black else Pal.text, fontSize = 12.sp)
        }
        Chooser(BR_MODE, x[1].toInt().coerceIn(0, 2), { set(1, it.toFloat()) }, Modifier.width(76.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Knob("Decay", x[0], f2("%.0f%%", x[0] * 100f), Pal.yellow, { set(0, it) }, default = 0.2f, knob = 40.dp)
        Knob("Filter", x[2], if (x[2] in 0.48f..0.52f) "off" else if (x[2] < 0.5f) "LP" else "HP", Pal.yellow, { set(2, it) }, default = 0.5f, bipolar = true, knob = 40.dp)
        Knob("Volume", x[3], f2("%+.1f dB", 20f * log10(max(1e-3f, x[3] * 2f))), Pal.yellow, { set(3, it) }, default = 0.5f, knob = 40.dp)
        Knob("Mix", x[4], f2("%.0f%%", x[4] * 100f), Pal.green, { set(4, it) }, default = 1f, knob = 40.dp)
    }
}

/** Подписи ручек новых эффектов для fxText. */
internal fun stageFxText(type: Int, i: Int, v: Float): String? = when (type) {
    19 -> when (i) { 0 -> "${dispAmount(v)}"; 1 -> dispFreq(v).let { if (it >= 1000f) f2("%.2fk", it / 1000f) else f2("%.0f Hz", it) }; 2 -> f2("%.2f", dispQ(v)); 3 -> f2("%+.0f%%", (v * 2f - 1f) * 100f); else -> null }
    20 -> when (i) { 0 -> f2("%.0f%% B", v * 100f); 2 -> f2("%+.1f dB", 20f * log10(max(1e-3f, v * 2f))); else -> null }
    21 -> when (i) { 0 -> BR_INTERVAL[brPick(v, 5)]; 1 -> "${(v * 15f + 0.5f).toInt()}/16"; 2 -> BR_GRID[brPick(v, 8)]; 3 -> "${(v * 10f + 0.5f).toInt()}"; 5 -> BR_GATE[brPick(v, 7)]; 6 -> f2("-%.0f st", v * 24f); else -> null }
    else -> null
}
