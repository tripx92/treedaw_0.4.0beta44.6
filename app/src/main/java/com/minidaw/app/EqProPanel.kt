package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.*

// Studio EQ (FX type 26). Раскладка параметров и телеметрии повторяет FxProEq из ProEq.h.
internal const val PRO_EQ_TYPE = 27
internal object Pq {
    const val BANDS = 16; const val PER = 10; const val BASE = 16; const val STATE_N = BASE + BANDS * PER
    const val NPTS = 160
    const val T_DYN = 200; const val T_PRE = 256; const val T_POST = T_PRE + NPTS; const val T_RESP = T_POST + NPTS; const val T_BAND = T_RESP + NPTS; const val T_END = T_BAND + BANDS * NPTS
    const val G_ANALYZER = 0; const val G_SCALE = 1; const val G_SOLO = 2
    const val USED = 0; const val ON = 1; const val TYPE = 2; const val FREQ = 3; const val GAIN = 4; const val Q = 5; const val SLOPE = 6; const val STEREO = 7; const val DYNR = 8; const val DYNT = 9
    const val BELL = 0; const val LOWSHELF = 1; const val HIGHSHELF = 2; const val LOWCUT = 3; const val HIGHCUT = 4; const val NOTCH = 5; const val BANDPASS = 6; const val TILT = 7
    val TYPES = listOf("Bell", "Low Shelf", "High Shelf", "Low Cut", "High Cut", "Notch", "Band Pass", "Tilt")
    val SLOPES = listOf("6 dB/oct", "12 dB/oct", "18 dB/oct", "24 dB/oct", "36 dB/oct", "48 dB/oct", "96 dB/oct")
    val STEREO_NAMES = listOf("Stereo", "Mid", "Side", "L", "R")
    val STEREO_IDS = intArrayOf(0, 3, 4, 1, 2)
    val ANALYZER = listOf("Analyzer: Pre+Post", "Analyzer: Post", "Analyzer: Off")
    val SCALES = listOf("Scale: ±6 dB", "Scale: ±12 dB", "Scale: ±30 dB")
    val RANGE = floatArrayOf(6f, 12f, 30f)
    val COLS = listOf(0xFFFF6B4A, 0xFFFFB020, 0xFFFFE033, 0xFF9BE03A, 0xFF52E06B, 0xFF28D7B4, 0xFF35D6F5, 0xFF38B6FF, 0xFF5C8CFF, 0xFF7B7BFF, 0xFFA873FF, 0xFFD966FF, 0xFFFF5CCB, 0xFFFF5C8A, 0xFFE0A070, 0xFFB8C4D0).map { Color(it) }
    fun hasGain(type: Int) = type == BELL || type == LOWSHELF || type == HIGHSHELF || type == TILT
    fun hasSlope(type: Int) = type != BELL
}

private const val FMIN = 20f
private fun f2n(f: Float) = (ln(f.coerceAtLeast(1f) / FMIN) / ln(1000f))
private fun n2f(n: Float) = FMIN * 1000f.pow(n)
private fun hzText(f: Float) = if (f >= 1000f) String.format(java.util.Locale.US, "%.2f kHz", f / 1000f) else String.format(java.util.Locale.US, "%.0f Hz", f)
private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private fun midiOf(f: Float) = (69f + 12f * ln(f / 440f) / ln(2f)).roundToInt()
private fun noteText(f: Float): String { val m = midiOf(f); return NOTE_NAMES[((m % 12) + 12) % 12] + (m / 12 - 1) }

/** Зеркало состояния эффекта в UI. Источник правды - движок: после паузы в правках значения перечитываются (загрузка сессии, два окна). */
private class PqModel(val ui: UiState, val t: TrackUi, val slot: Int) {
    val v = FloatArray(Pq.STATE_N)
    val tele = FloatArray(Pq.T_END)
    val pre = FloatArray(Pq.NPTS) { -120f }; val post = FloatArray(Pq.NPTS) { -120f }
    var rev by mutableIntStateOf(0)
    var frame by mutableIntStateOf(0)
    var sel by mutableIntStateOf(-1)
    private var lastEdit = 0L

    fun poll() {
        if (!Native.fxExt(t.id, slot, tele)) return
        if (System.currentTimeMillis() - lastEdit > 300L) {
            var diff = false
            for (i in 0 until Pq.STATE_N) if (v[i] != tele[i]) { v[i] = tele[i]; diff = true }
            if (diff) rev++
        }
        for (i in 0 until Pq.NPTS) { pre[i] = max(tele[Pq.T_PRE + i], pre[i] - 2.5f); post[i] = max(tele[Pq.T_POST + i], post[i] - 2.5f) }
        if (sel < 0 || !used(sel)) { val f = firstUsed(); if (f != sel) sel = f }
        frame++
    }
    private fun idx(b: Int, field: Int) = Pq.BASE + b * Pq.PER + field
    operator fun get(b: Int, field: Int) = v[idx(b, field)]
    fun used(b: Int) = b in 0 until Pq.BANDS && this[b, Pq.USED] > 0.5f
    fun on(b: Int) = this[b, Pq.ON] > 0.5f
    fun type(b: Int) = this[b, Pq.TYPE].toInt().coerceIn(0, Pq.TYPES.size - 1)
    fun usedBands() = (0 until Pq.BANDS).filter { used(it) }
    fun firstUsed() = (0 until Pq.BANDS).firstOrNull { used(it) } ?: -1
    fun dyn(b: Int) = tele[Pq.T_DYN + b]

    fun global(i: Int, x: Float) { v[i] = x; lastEdit = System.currentTimeMillis(); ui.setFxExt(t, slot, i, x); rev++ }
    fun set(b: Int, field: Int, x: Float) { global(idx(b, field), x) }

    /** Новая полоса в свободном слоте; тип по умолчанию зависит от позиции клика. Возвращает номер или -1. */
    fun create(freq: Float, gain: Float): Int {
        val b = (0 until Pq.BANDS).firstOrNull { !used(it) } ?: return -1
        val type = if (freq < 40f) Pq.LOWCUT else if (freq > 12000f) Pq.HIGHCUT else Pq.BELL
        val cut = type != Pq.BELL
        set(b, Pq.TYPE, type.toFloat()); set(b, Pq.FREQ, freq); set(b, Pq.GAIN, if (cut) 0f else gain); set(b, Pq.Q, if (cut) 0.707f else 1f)
        set(b, Pq.SLOPE, if (cut) 3f else 1f); set(b, Pq.STEREO, 0f); set(b, Pq.DYNR, 0f); set(b, Pq.DYNT, -24f)
        set(b, Pq.ON, 1f); set(b, Pq.USED, 1f)
        sel = b
        return b
    }
    fun delete(b: Int) {
        if (!used(b)) return
        if (v[Pq.G_SOLO].toInt() == b + 1) global(Pq.G_SOLO, 0f)
        set(b, Pq.USED, 0f); sel = firstUsed()
    }
}

@Composable
private fun rememberPqModel(ui: UiState, t: TrackUi, slot: Int): PqModel {
    val m = remember(t.id, slot) { PqModel(ui, t, slot) }
    LaunchedEffect(m) { while (true) { m.poll(); delay(33) } }
    return m
}

private fun dispBg() = if (Pal.live) Color(0xFF2B2E33) else Color(0xFF0A0D12)

private fun DrawScope.label(tm: TextMeasurer, text: String, x: Float, y: Float, color: Color = Color(0xFF8C96A3)) {
    if (x < 0f || y < 0f || x > size.width - 8f || y > size.height - 8f) return
    drawText(tm, text, Offset(x, y), TextStyle(fontSize = 8.sp, color = color), softWrap = false, maxLines = 1)
}

private fun DrawScope.spectrumPath(data: FloatArray, path: Path, close: Boolean) {
    val w = size.width; val h = size.height
    path.reset()
    for (i in 0 until Pq.NPTS) {
        val x = w * i / (Pq.NPTS - 1f); val y = h * (1f - ((data[i] + 90f) / 90f).coerceIn(0f, 1f))
        if (i == 0) { if (close) { path.moveTo(0f, h); path.lineTo(x, y) } else path.moveTo(x, y) } else path.lineTo(x, y)
    }
    if (close) { path.lineTo(w, h); path.close() }
}
private fun DrawScope.dbCurve(data: FloatArray, from: Int, range: Float, path: Path) {
    val w = size.width; val h = size.height
    path.reset()
    for (i in 0 until Pq.NPTS) {
        val x = w * i / (Pq.NPTS - 1f); val y = h * (0.5f - (data[from + i] / range).coerceIn(-1.2f, 1.2f) * 0.46f)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
}
private fun DrawScope.analyzer(m: PqModel, a: Path, b: Path) {
    val mode = m.v[Pq.G_ANALYZER].toInt()
    if (mode == 2) return
    if (mode == 0) { spectrumPath(m.pre, a, false); drawPath(a, Color(0xFF9AA4B2).copy(alpha = 0.45f), style = Stroke(1.dp.toPx())) }
    spectrumPath(m.post, b, true); drawPath(b, Color(0xFF38B6FF).copy(alpha = 0.16f))
    spectrumPath(m.post, b, false); drawPath(b, Color(0xFF38B6FF).copy(alpha = 0.7f), style = Stroke(1.dp.toPx()))
}

/** Компактный вид в карточке устройства: спектр + суммарная АЧХ, ручки Output / Mix. */
@Composable
internal fun ProEqMini(ui: UiState, t: TrackUi, slot: Int) {
    val m = rememberPqModel(ui, t, slot)
    val a = remember { Path() }; val b = remember { Path() }; val c = remember { Path() }
    Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(3.dp)).background(dispBg()).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).clipToBounds()) {
        m.frame; m.rev
        val range = Pq.RANGE[m.v[Pq.G_SCALE].toInt().coerceIn(0, 2)]
        drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1f)
        analyzer(m, a, b)
        dbCurve(m.tele, Pq.T_RESP, range, c); drawPath(c, Color(0xFFFFD34D), style = Stroke(1.8f.dp.toPx()))
        for (i in m.usedBands()) {
            val g = if (Pq.hasGain(m.type(i))) m[i, Pq.GAIN] else 0f
            val o = Offset(f2n(m[i, Pq.FREQ]).coerceIn(0f, 1f) * size.width, size.height * (0.5f - (g / range).coerceIn(-1f, 1f) * 0.46f))
            drawCircle(if (m.on(i)) Pq.COLS[i] else Color.Gray, 3.dp.toPx(), o)
        }
    }
    OutputMix(ui, t, slot, 40.dp)
}

@Composable
private fun OutputMix(ui: UiState, t: TrackUi, slot: Int, knob: androidx.compose.ui.unit.Dp) {
    val out = t.cfg[fxParamIdx(slot, 0)]; val mix = t.cfg[fxParamIdx(slot, 1)]
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val db = (out - 0.5f) * 48f
        Knob("Output", out, String.format(java.util.Locale.US, "%+.1f dB", db), Pal.blue, { ui.setFx(t, slot, 0, it) }, default = 0.5f, bipolar = true,
            edit = NumEdit(db, -24f, 24f, "dB", 1, 1f, 0.1f) { x -> ui.setFx(t, slot, 0, (x / 48f + 0.5f).coerceIn(0f, 1f)) }, knob = knob)
        Knob("Mix", mix, String.format(java.util.Locale.US, "%.0f %%", mix * 100f), Pal.blue, { ui.setFx(t, slot, 1, it) }, default = 1f,
            edit = NumEdit(mix * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> ui.setFx(t, slot, 1, x / 100f) }, knob = knob)
    }
}

/** Большое окно плагина: интерактивный холст, ноты, панель выбранной полосы и общие контролы. */
@Composable
internal fun EqProPanel(ui: UiState, t: TrackUi, slot: Int) {
    val m = rememberPqModel(ui, t, slot)
    // Solo не должно оставаться включённым после закрытия окна
    DisposableEffect(m) { onDispose { if (m.v[Pq.G_SOLO] != 0f && t.cfg[fxTypeIdx(slot)].toInt() == PRO_EQ_TYPE) ui.setFxExt(t, slot, Pq.G_SOLO, 0f) } }
    var hoverX by remember { mutableFloatStateOf(-1f) }
    var width by remember { mutableFloatStateOf(1f) }
    val rev = m.rev; val sel = m.sel
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Graph(m, onHover = { x, w -> hoverX = x; width = w })
        Piano(m, if (hoverX >= 0f) n2f((hoverX / width).coerceIn(0f, 1f)) else null)
        BandBar(m, sel, rev)
        val on = t.cfg[fxOnIdx(slot)] > 0.5f
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(Pq.ANALYZER, m.v[Pq.G_ANALYZER].toInt().coerceIn(0, 2), { m.global(Pq.G_ANALYZER, it.toFloat()) }, Modifier.width(136.dp))
            Chooser(Pq.SCALES, m.v[Pq.G_SCALE].toInt().coerceIn(0, 2), { m.global(Pq.G_SCALE, it.toFloat()) }, Modifier.width(108.dp))
            OutputMix(ui, t, slot, 40.dp)
            Btn("Bypass", !on, Modifier.width(64.dp).height(26.dp), Pal.orange) { ui.bypassFx(t, slot, !on) }
        }
    }
}

@Composable
private fun Graph(m: PqModel, onHover: (Float, Float) -> Unit) {
    val tm = rememberTextMeasurer()
    val a = remember { Path() }; val b = remember { Path() }; val c = remember { Path() }
    fun range() = Pq.RANGE[m.v[Pq.G_SCALE].toInt().coerceIn(0, 2)]
    fun nodePos(i: Int, w: Float, h: Float): Offset {
        val g = if (Pq.hasGain(m.type(i))) m[i, Pq.GAIN] else 0f
        return Offset(f2n(m[i, Pq.FREQ]).coerceIn(0f, 1f) * w, h * (0.5f - (g / range()).coerceIn(-1f, 1f) * 0.46f))
    }
    fun hit(p: Offset, w: Float, h: Float, radius: Float): Int {
        var best = -1; var bd = radius
        for (i in m.usedBands()) { val d = (nodePos(i, w, h) - p).getDistance(); if (d < bd || (d == bd && i == m.sel)) { bd = d; best = i } }
        return best
    }
    val box = remember { floatArrayOf(1f, 1f, 1f) }   // ширина, высота, density последнего кадра (для колеса мыши)
    Canvas(Modifier.fillMaxWidth().height(272.dp).clip(RoundedCornerShape(4.dp)).background(dispBg()).border(1.dp, Pal.line, RoundedCornerShape(4.dp)).clipToBounds()
        .mouseButtons(
            onWheel = { dy, p ->
                val i = hit(p, box[0], box[1], 22f * box[2])
                if (i < 0) false else { m.sel = i; m.set(i, Pq.Q, (m[i, Pq.Q] * (if (dy < 0f) 1.15f else 1f / 1.15f)).coerceIn(0.1f, 30f)); true }
            },
            hover = { p, s -> onHover(p.x, s.width.toFloat()); null })
        .pointerInput(m) {
            var lastTime = 0L; var lastPos = Offset.Zero
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                down.consume()
                val w = this.size.width.toFloat(); val h = this.size.height.toFloat()
                var band = hit(down.position, w, h, 22.dp.toPx())
                val double = down.uptimeMillis - lastTime < 320L && (down.position - lastPos).getDistance() < 24.dp.toPx()
                lastTime = if (double) 0L else down.uptimeMillis; lastPos = down.position
                if (double) {
                    if (band >= 0) { m.delete(band); return@awaitEachGesture }
                    val g = ((0.5f - down.position.y / h) / 0.46f * range()).coerceIn(-30f, 30f)
                    band = m.create(n2f((down.position.x / w).coerceIn(0f, 1f)).coerceIn(20f, 20000f), g)
                }
                if (band >= 0) m.sel = band
                // перетаскивание: накопление в нормированных координатах (Shift - в 7 раз точнее); два пальца - Q
                var nx = if (band >= 0) f2n(m[band, Pq.FREQ]) else 0f
                var gain = if (band >= 0) m[band, Pq.GAIN] else 0f
                var moved = false; var pinch = 0f
                while (true) {
                    val ev = awaitPointerEvent()
                    val pressed = ev.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    onHover(pressed[0].position.x, w)
                    if (band < 0) band = m.sel.takeIf { pressed.size >= 2 } ?: -1
                    if (pressed.size >= 2) {
                        val d = (pressed[0].position - pressed[1].position).getDistance()
                        if (band >= 0 && pinch > 1f && d > 1f) m.set(band, Pq.Q, (m[band, Pq.Q] * (d / pinch)).coerceIn(0.1f, 30f))
                        pinch = d; lastTime = 0L
                    } else if (band >= 0 && pinch == 0f) {
                        val ch = pressed[0]; val delta = ch.position - ch.previousPosition
                        if (!moved && (ch.position - down.position).getDistance() < 3.dp.toPx()) { ch.consume(); continue }
                        moved = true; lastTime = 0L
                        val fine = if (MouseMods.shift) 0.15f else 1f
                        if (delta.x != 0f) { nx = (nx + delta.x / w * fine).coerceIn(f2n(10f), f2n(22000f)); m.set(band, Pq.FREQ, n2f(nx)) }
                        if (delta.y != 0f && Pq.hasGain(m.type(band))) { gain = (gain - delta.y / (h * 0.46f) * range() * fine).coerceIn(-30f, 30f); m.set(band, Pq.GAIN, gain) }
                    }
                    ev.changes.forEach { it.consume() }
                }
            }
        }) {
        box[0] = size.width; box[1] = size.height; box[2] = density
        m.frame; m.rev
        val w = size.width; val h = size.height; val rg = range()
        for (f in intArrayOf(20, 30, 40, 50, 60, 70, 80, 90, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9000, 10000, 20000)) {
            val x = f2n(f.toFloat()) * w; val major = f == 100 || f == 1000 || f == 10000
            drawLine(Color.White.copy(alpha = if (major) 0.16f else 0.06f), Offset(x, 0f), Offset(x, h), 1f)
        }
        for ((f, s) in listOf(20 to "20", 50 to "50", 100 to "100", 200 to "200", 500 to "500", 1000 to "1k", 2000 to "2k", 5000 to "5k", 10000 to "10k", 20000 to "20k"))
            label(tm, s, min(f2n(f.toFloat()) * w + 2.dp.toPx(), w - 18.dp.toPx()), h - 12.dp.toPx())
        val step = if (rg == 6f) 2f else if (rg == 12f) 3f else 10f
        var db = -rg
        while (db <= rg + 0.01f) {
            val y = h * (0.5f - db / rg * 0.46f)
            drawLine(Color.White.copy(alpha = if (abs(db) < 0.01f) 0.28f else 0.07f), Offset(0f, y), Offset(w, y), 1f)
            label(tm, if (db > 0f) "+${db.roundToInt()}" else "${db.roundToInt()}", w - 22.dp.toPx(), y - 11.dp.toPx())
            db += step
        }
        analyzer(m, a, b)
        val bands = m.usedBands()
        for (i in bands) {
            dbCurve(m.tele, Pq.T_BAND + i * Pq.NPTS, rg, c)
            val sel = i == m.sel
            drawPath(c, Pq.COLS[i].copy(alpha = if (!m.on(i)) 0.18f else if (sel) 0.95f else 0.45f), style = Stroke((if (sel) 1.6f else 1f).dp.toPx()))
        }
        dbCurve(m.tele, Pq.T_RESP, rg, c)
        drawPath(c, Color(0xFFFFD34D), style = Stroke(2.2f.dp.toPx()))
        for (i in bands) {
            val o = nodePos(i, w, h); val col = if (m.on(i)) Pq.COLS[i] else Color(0xFF6B7280)
            val dr = m[i, Pq.DYNR]
            if (dr != 0f && Pq.hasGain(m.type(i))) {
                val yOf = { g: Float -> h * (0.5f - (g / rg).coerceIn(-1f, 1f) * 0.46f) }
                drawLine(col.copy(alpha = 0.45f), o, Offset(o.x, yOf(m[i, Pq.GAIN] + dr)), 4.dp.toPx())
                val r = 12.dp.toPx()
                drawArc(col, -90f, 180f * (dr / 24f), false, Offset(o.x - r, o.y - r), Size(2 * r, 2 * r), style = Stroke(2.dp.toPx()))
                drawArc(col.copy(alpha = 0.25f), 0f, 360f, false, Offset(o.x - r, o.y - r), Size(2 * r, 2 * r), style = Stroke(1.dp.toPx()))
                drawCircle(Color.White, 2.5f.dp.toPx(), Offset(o.x, yOf(m[i, Pq.GAIN] + m.dyn(i))))
            }
            if (i == m.sel) drawCircle(col.copy(alpha = 0.3f), 11.dp.toPx(), o)
            drawCircle(col, 7.dp.toPx(), o)
            drawCircle(if (i == m.sel) Color.White else Color.Black.copy(alpha = 0.5f), 7.dp.toPx(), o, style = Stroke(1.4f.dp.toPx()))
            label(tm, "${i + 1}", o.x - (if (i >= 9) 5.dp else 2.5f.dp).toPx(), o.y - 5.5f.dp.toPx(), Color.Black)
        }
        if (bands.isEmpty()) label(tm, L("Двойной клик / двойной тап — новая полоса", "Double click / double tap to add a band"), 12.dp.toPx(), 10.dp.toPx())
    }
}

/** Полоса нот под осью частот: подсвечивает ноту под курсором (иначе - ноту выбранной полосы). */
@Composable
private fun Piano(m: PqModel, cursorHz: Float?) {
    val tm = rememberTextMeasurer()
    Canvas(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF15181D)).clipToBounds()) {
        m.rev
        val hz = cursorHz ?: if (m.used(m.sel)) m[m.sel, Pq.FREQ] else null
        val hi = hz?.let { midiOf(it) }
        val w = size.width; val h = size.height
        for (n in 12..108) {   // C0 .. C8 (ниже 20 Гц - за левым краем)
            val x0 = f2n(440f * 2f.pow((n - 69.5f) / 12f)) * w; val x1 = f2n(440f * 2f.pow((n - 68.5f) / 12f)) * w
            if (x1 < 0f || x0 > w) continue
            val black = NOTE_NAMES[n % 12].length > 1
            drawRect(if (n == hi) Color(0xFFFFB020) else if (black) Color(0xFF3A3F47) else Color(0xFFC9CED6), Offset(x0, 0f), Size(max(1f, x1 - x0 - 1f), if (black) h * 0.65f else h))
            if (n % 12 == 0) label(tm, "C${n / 12 - 1}", x0 + 1f, h - 11.dp.toPx(), Color.Black)
        }
        if (hz != null) {
            val tag = "${noteText(hz)}  ${hzText(hz)}"
            val boxW = 114.dp.toPx()
            drawRect(Color(0xE611141A), Offset(w - boxW - 2.dp.toPx(), 1.dp.toPx()), Size(boxW, h - 2.dp.toPx()))
            drawText(tm, tag, Offset(w - boxW + 4.dp.toPx(), 2.dp.toPx()), TextStyle(fontSize = 10.sp, color = Color(0xFFFFAD33)), softWrap = false, maxLines = 1)
        }
    }
}

/** Панель выбранной полосы. */
@Composable
private fun BandBar(m: PqModel, sel: Int, rev: Int) {
    val used = m.usedBands()
    Column(Modifier.fillMaxWidth().background(Pal.panel2, RoundedCornerShape(4.dp)).border(1.dp, Pal.line, RoundedCornerShape(4.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (!m.used(sel)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("+ Band", false, Modifier.width(70.dp).height(26.dp)) { m.create(1000f, 0f) }
                Text(L("Полос нет", "No bands"), color = Pal.dim, fontSize = 10.sp)
            }
            return@Column
        }
        val col = Pq.COLS[sel]; val type = m.type(sel)
        fun move(d: Int) { val i = used.indexOf(sel); if (i >= 0) m.sel = used[(i + d + used.size) % used.size] }
        val solo = m.v[Pq.G_SOLO].toInt() == sel + 1
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn("<", false, Modifier.width(24.dp).height(24.dp)) { move(-1) }
            Box(Modifier.width(58.dp).height(24.dp).background(col, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) { Text("Band ${sel + 1}", fontSize = 10.sp, color = Color.Black, maxLines = 1) }
            Btn(">", false, Modifier.width(24.dp).height(24.dp)) { move(1) }
            Btn("+", false, Modifier.width(24.dp).height(24.dp)) { m.create(1000f, 0f) }
            Spacer(Modifier.width(6.dp))
            Btn("Bypass", !m.on(sel), Modifier.width(52.dp).height(24.dp), Pal.orange) { m.set(sel, Pq.ON, if (m.on(sel)) 0f else 1f) }
            Btn("Solo", solo, Modifier.width(40.dp).height(24.dp), Pal.blue) { m.global(Pq.G_SOLO, if (solo) 0f else (sel + 1).toFloat()) }
            Btn("Delete", false, Modifier.width(52.dp).height(24.dp)) { m.delete(sel) }
            Spacer(Modifier.width(6.dp))
            Chooser(Pq.TYPES, type, { m.set(sel, Pq.TYPE, it.toFloat()) }, Modifier.width(92.dp))
            if (Pq.hasSlope(type)) Chooser(Pq.SLOPES, m[sel, Pq.SLOPE].toInt().coerceIn(0, 6), { m.set(sel, Pq.SLOPE, it.toFloat()) }, Modifier.width(86.dp))
            val st = Pq.STEREO_IDS.indexOf(m[sel, Pq.STEREO].toInt()).coerceAtLeast(0)
            Chooser(Pq.STEREO_NAMES, st, { m.set(sel, Pq.STEREO, Pq.STEREO_IDS[it].toFloat()) }, Modifier.width(68.dp))
        }
        val us = java.util.Locale.US
        val f = m[sel, Pq.FREQ]; val g = m[sel, Pq.GAIN]; val q = m[sel, Pq.Q]; val dr = m[sel, Pq.DYNR]; val dt = m[sel, Pq.DYNT]
        val knob = 50.dp
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
            Knob("Freq", (ln(f.coerceAtLeast(10f) / 10f) / ln(2200f)).coerceIn(0f, 1f), hzText(f), col, { m.set(sel, Pq.FREQ, 10f * 2200f.pow(it)) },
                edit = NumEdit(f, 10f, 22000f, "Hz", 0, 100f, 1f) { x -> m.set(sel, Pq.FREQ, x) }, knob = knob)
            if (Pq.hasGain(type)) Knob("Gain", (g + 30f) / 60f, String.format(us, "%+.1f dB", g), col, { m.set(sel, Pq.GAIN, it * 60f - 30f) }, default = 0.5f, bipolar = true,
                edit = NumEdit(g, -30f, 30f, "dB", 1, 1f, 0.1f) { x -> m.set(sel, Pq.GAIN, x) }, knob = knob)
            Knob("Q", (ln(q.coerceAtLeast(0.1f) / 0.1f) / ln(300f)).coerceIn(0f, 1f), String.format(us, "%.2f", q), col, { m.set(sel, Pq.Q, 0.1f * 300f.pow(it)) },
                edit = NumEdit(q, 0.1f, 30f, "", 2, 0.1f, 0.01f) { x -> m.set(sel, Pq.Q, x) }, knob = knob)
            if (Pq.hasGain(type)) {
                Knob("Dyn Range", (dr + 24f) / 48f, String.format(us, "%+.1f dB", dr), Pal.orange, { x -> val d = x * 48f - 24f; m.set(sel, Pq.DYNR, if (abs(d) < 0.4f) 0f else d) }, default = 0.5f, bipolar = true,
                    edit = NumEdit(dr, -24f, 24f, "dB", 1, 1f, 0.1f) { x -> m.set(sel, Pq.DYNR, x) }, knob = knob)
                Knob("Dyn Thresh", (dt + 60f) / 60f, String.format(us, "%.1f dB", dt), Pal.orange, { m.set(sel, Pq.DYNT, it * 60f - 60f) }, default = 0.6f,
                    edit = NumEdit(dt, -60f, 0f, "dB", 1, 1f, 0.1f) { x -> m.set(sel, Pq.DYNT, x) }, knob = knob)
            }
        }
    }
}
