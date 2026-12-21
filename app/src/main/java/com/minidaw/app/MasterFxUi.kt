@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlin.math.*

/** Кнопка: тап и долгое нажатие (на кнопках CLIPPER / LIMITER мастера: тап - bypass, удержание - окно плагина). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LongBtn(text: String, on: Boolean, modifier: Modifier, color: Color, onLong: () -> Unit, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(2.dp)).background(if (on) color else Pal.btn).mouseButtons(onSecondary = { onLong() }, hover = { _, _ -> Cursors.hand }).combinedClickable(onClick = onClick, onLongClick = onLong), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 10.sp, color = if (on) Color.Black else Pal.text, maxLines = 1)
    }
}

// Передаточная функция клиппера (должна совпадать с mclip::shape в MasterClipper.h)
fun clipShape(u: Float, mode: Int, k: Float): Float {
    val au = abs(u); val s = if (u < 0f) -1f else 1f
    if (mode == 0 || k < 0.01f) return if (au > 1f) s else u
    if (mode == 3) { val kp = max(0.35f, k); val kn = 0.25f * kp + 0.05f; val kk = if (u >= 0f) kp else kn; val a = 1f - kk; return if (au <= a) u else s * (a + kk * tanh((au - a) / kk)) }
    if (mode == 1) { val a = 1f - k; return if (au <= a) u else s * (a + k * tanh((au - a) / k)) }
    val a = 1f - k; val b = 1f + k; if (au <= a) return u; if (au >= b) return s
    val w = b - a; val t = (au - a) / w; val t2 = t * t; val t3 = t2 * t; val t4 = t3 * t; val t5 = t4 * t
    val h00 = 1f - 10f * t3 + 15f * t4 - 6f * t5; val h10 = t - 6f * t3 + 8f * t4 - 3f * t5; val h01 = 10f * t3 - 15f * t4 + 6f * t5
    return s * (a * h00 + w * h10 + h01)
}

/** Ручка с диапазоном lo..hi (линейная или логарифмическая), плашкой значения и ручным вводом по тапу на плашку. */
@Composable
private fun FxKnob(label: String, v: Float, lo: Float, hi: Float, unit: String, dec: Int, color: Color, log: Boolean = false, def: Float, step: Float = 1f, onSet: (Float) -> Unit) {
    fun toN(x: Float) = if (log) (ln(x.coerceIn(lo, hi) / lo) / ln(hi / lo)) else ((x - lo) / (hi - lo))
    fun fromN(n: Float) = if (log) lo * (hi / lo).pow(n.coerceIn(0f, 1f)) else lo + n.coerceIn(0f, 1f) * (hi - lo)
    Knob(label, toN(v).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.${dec}f", v) + unit, color, { onSet(fromN(it)) }, default = toN(def),
        edit = NumEdit(v, lo, hi, unit, dec, step, step / 10f, listOf("Default" to { _: Float -> def })) { onSet(it) }, knob = 46.dp)
}

@Composable
private fun Chips(labels: List<String>, sel: Int, color: Color = Pal.orange, onSel: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        labels.forEachIndexed { i, n -> Btn(n, i == sel, Modifier.height(26.dp).widthIn(min = 38.dp), color) { onSel(i) } }
    }
}

/** Опрос метров ~30 Гц: история для бегущих графиков (окно плагина и карточки Master в Detail View). */
@Composable
fun MfxPoller(ui: UiState, key: Int) {
    LaunchedEffect(key) {
        ui.refreshMfx(); Native.analyzerEnable(true)
        val m = FloatArray(16)
        while (true) {
            Native.masterFxMeters(m)
            val p = ui.mfxPos; val tr = ui.mfxTr
            tr[0][p] = m[0]; tr[1][p] = m[1]; tr[2][p] = m[4]; tr[3][p] = max(m[5], m[6]); tr[4][p] = m[3]
            ui.mfxClipDb = if (m[2] < 0f) m[2] else ui.mfxClipDb * 0.9f
            ui.mfxPos = (p + 1) % 240; ui.mfxRev++
            delay(33)
        }
    }
}

@Composable
fun MasterFxWindow(ui: UiState) {
    val which = ui.mfxWin; if (which == 0) return
    MfxPoller(ui, which)
    Dialog(onDismissRequest = { ui.mfxWin = 0 }, properties = wideDialogProperties()) {
        Column(Modifier.fillMaxWidth(0.97f).fillMaxHeight(0.94f).clip(RoundedCornerShape(6.dp)).background(Pal.panel).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val on = if (which == 1) ui.project[19] > 0.5f else ui.project[14] > 0.5f
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (which == 1) "MASTER CLIPPER" else "MASTER LIMITER", color = if (which == 1) Pal.orange else Pal.green, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Btn("◀▶", false, Modifier.width(40.dp).height(28.dp), Pal.blue) { ui.mfxWin = if (which == 1) 2 else 1; ui.refreshMfx() }
                Btn(if (on) "ON" else "BYPASS", on, Modifier.width(66.dp).height(28.dp), if (which == 1) Pal.orange else Pal.green) { ui.setMaster(if (which == 1) 7 else 3, if (on) 0f else 1f) }
                Btn("✕", false, Modifier.width(34.dp).height(28.dp), Pal.red) { ui.mfxWin = 0 }
            }
            if (which == 1) ClipperPanel(ui) else LimiterPanel(ui)
        }
    }
}

@Composable
fun ColumnScope.ClipperPanel(ui: UiState) {
    val f = ui.mfx
    val mode = f[6].toInt(); val k = f[3]; val ceil = f[1]
    val pPre = remember { Path() }; val pPost = remember { Path() }   // кэш Path: волна рисуется двумя заливками вместо 480 прямоугольников за кадр
    val txtPaint = remember { android.graphics.Paint().apply { color = 0xFFFFFFFF.toInt(); textSize = 28f; isAntiAlias = true } }
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // передаточная кривая
        Canvas(Modifier.weight(0.8f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0xFF0E1014))) {
            val w = size.width; val h = size.height; val c = Offset(w / 2f, h / 2f); val sc = min(w, h) * 0.45f
            drawLine(Color(0xFF2B2F38), Offset(0f, c.y), Offset(w, c.y), 1f); drawLine(Color(0xFF2B2F38), Offset(c.x, 0f), Offset(c.x, h), 1f)
            drawLine(Color(0xFF3A3F4A), Offset(c.x - sc, c.y + sc), Offset(c.x + sc, c.y - sc), 1f)
            val range = 2.0f   // вход -2..+2 от Ceiling
            val path = Path(); var first = true
            for (i in 0..160) { val u = -range + 2f * range * i / 160f; val y = clipShape(u, mode, k)
                val px = c.x + u / range * sc; val py = c.y - y * sc / 1f * 1f
                if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py) }
            drawPath(path, Pal.orange, style = Stroke(2.5f))
            drawLine(Pal.red.copy(alpha = 0.6f), Offset(c.x - sc, c.y - sc), Offset(c.x + sc, c.y - sc), 1f)
        }
        // бегущая волна: до клиппера (серо-синий), после (оранжевый), линия Ceiling
        Canvas(Modifier.weight(1.6f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0xFF0E1014))) {
            ui.mfxRev
            val w = size.width; val h = size.height; val mid = h / 2f; val n = 240; val bw = w / n
            val gIn = 10f.pow(f[0] / 20f)
            fun yOf(a: Float) = (a * 0.5f).coerceIn(0f, 0.5f) * h * 0.9f   // шкала: 1.0 = 90% полувысоты (0 dBFS на 0.45h)
            pPre.reset(); pPost.reset()
            for (i in 0 until n) {
                val idx = (ui.mfxPos + i) % n; val x = i * bw
                val a = yOf(ui.mfxTr[0][idx]); val b = yOf(ui.mfxTr[1][idx])
                if (i == 0) { pPre.moveTo(x, mid - a); pPost.moveTo(x, mid - b) } else { pPre.lineTo(x, mid - a); pPost.lineTo(x, mid - b) }
            }
            for (i in n - 1 downTo 0) {
                val idx = (ui.mfxPos + i) % n; val x = i * bw + bw
                pPre.lineTo(x, mid + yOf(ui.mfxTr[0][idx])); pPost.lineTo(x, mid + yOf(ui.mfxTr[1][idx]))
            }
            pPre.close(); pPost.close()
            drawPath(pPre, Color(0xFF5B7A99)); drawPath(pPost, Pal.orange)
            val cl = 10f.pow(ceil / 20f); val cy = yOf(cl)
            drawLine(Pal.red, Offset(0f, mid - cy), Offset(w, mid - cy), 1.5f); drawLine(Pal.red, Offset(0f, mid + cy), Offset(w, mid + cy), 1.5f)
            drawContext.canvas.nativeCanvas.drawText("Clipped: ${String.format(java.util.Locale.US, "%.1f", ui.mfxClipDb)} dB", 8f, 18f, txtPaint)
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FxKnob("Input", f[0], -12f, 24f, " dB", 1, Pal.blue, def = 0f, step = 0.5f) { ui.setMfx(0, 0, it) }
        FxKnob("Ceiling", f[1], -12f, 0f, " dB", 1, Pal.red, def = -0.3f, step = 0.1f) { ui.setMfx(0, 1, it) }
        FxKnob("Output", f[2], -12f, 12f, " dB", 1, Pal.green, def = 0f, step = 0.5f) { ui.setMfx(0, 2, it) }
        FxKnob("Softness", f[3] * 100f, 0f, 100f, " %", 0, Pal.orange, def = 50f, step = 1f) { ui.setMfx(0, 3, it / 100f) }
        FxKnob("Mix", f[4] * 100f, 0f, 100f, " %", 0, Pal.yellow, def = 100f, step = 1f) { ui.setMfx(0, 4, it / 100f) }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Chips(listOf("Hard", "Soft Classic", "Soft Pro", "Tube/Tape"), mode) { ui.setMfx(0, 6, it.toFloat()) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("OS", color = Pal.dim, fontSize = 10.sp)
                Chips(listOf("1x", "2x", "4x"), when (f[7].toInt()) { 4 -> 2; 2 -> 1; else -> 0 }, Pal.blue) { ui.setMfx(0, 7, floatArrayOf(1f, 2f, 4f)[it]) }
                Btn("Link", f[5] > 0.5f, Modifier.width(44.dp).height(26.dp), Pal.green) { ui.setMfx(0, 5, if (f[5] > 0.5f) 0f else 1f) }
            }
            Text(L("HQ Render: при экспорте всегда 4x", "HQ Render: always 4x on export"), color = Pal.dim, fontSize = 9.sp)
        }
    }
}

@Composable
fun ColumnScope.LimiterPanel(ui: UiState) {
    val f = ui.mfx; val st = f[23].toInt()
    var stats by remember { mutableStateOf(FloatArray(32)) }
    LaunchedEffect(Unit) { val s = FloatArray(32); while (true) { Native.metersStats(s); stats = s.copyOf(); delay(200) } }   // буфер переиспользуется, копия только для состояния
    val pIn = remember { Path() }; val pOut = remember { Path() }; val pGr = remember { Path() }
    fun db(x: Float) = if (x > 1e-6f) 20f * log10(x) else -99f
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.weight(1.8f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0xFF0E1014))) {
            ui.mfxRev
            val w = size.width; val h = size.height; val n = 240; val bw = w / n; val mid = h / 2f
            fun yOf(a: Float) = a.coerceIn(0f, 1.2f) * h * 0.45f
            pIn.reset(); pOut.reset()
            for (i in 0 until n) {
                val idx = (ui.mfxPos + i) % n; val x = i * bw
                val a = yOf(ui.mfxTr[2][idx]); val b = yOf(ui.mfxTr[3][idx])
                if (i == 0) { pIn.moveTo(x, mid - a); pOut.moveTo(x, mid - b) } else { pIn.lineTo(x, mid - a); pOut.lineTo(x, mid - b) }
            }
            for (i in n - 1 downTo 0) {
                val idx = (ui.mfxPos + i) % n; val x = i * bw + bw
                pIn.lineTo(x, mid + yOf(ui.mfxTr[2][idx])); pOut.lineTo(x, mid + yOf(ui.mfxTr[3][idx]))
            }
            pIn.close(); pOut.close()
            drawPath(pIn, Color(0xFF5B7A99)); drawPath(pOut, Pal.green.copy(alpha = 0.9f))
            val path = pGr; path.reset(); var first = true
            for (i in 0 until n) { val gr = ui.mfxTr[4][(ui.mfxPos + i) % n].coerceIn(-24f, 0f); val y = -gr / 24f * h * 0.5f; val x = i * bw; if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y) }
            drawPath(path, Pal.red, style = Stroke(2.5f))
            val cy = yOf(10f.pow(f[17] / 20f)); drawLine(Color(0x88FFFFFF), Offset(0f, mid - cy), Offset(w, mid - cy), 1f); drawLine(Color(0x88FFFFFF), Offset(0f, mid + cy), Offset(w, mid + cy), 1f)
        }
        Column(Modifier.weight(0.8f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val gr = ui.mfxTr[4][(ui.mfxPos + 239) % 240]
            Box(Modifier.fillMaxWidth().height(12.dp).background(Color(0xFF0E1014))) { Box(Modifier.fillMaxHeight().fillMaxWidth((-gr / 24f).coerceIn(0f, 1f)).background(Pal.red)) }
            Text("GR ${String.format(java.util.Locale.US, "%.1f", gr)} dB", color = Pal.red, fontSize = 11.sp)
            val last = (ui.mfxPos + 239) % 240; val o = ui.mfxTr[3][last]
            Text("Out ${String.format(java.util.Locale.US, "%.1f", db(o))} dBTP", color = Pal.text, fontSize = 11.sp)
            Text("M ${String.format(java.util.Locale.US, "%.1f", stats[0])}  S ${String.format(java.util.Locale.US, "%.1f", stats[1])} LUFS", color = Pal.dim, fontSize = 10.sp)
            Text("I ${String.format(java.util.Locale.US, "%.1f", stats[2])} LUFS   LRA ${String.format(java.util.Locale.US, "%.1f", stats[11])}", color = Pal.dim, fontSize = 10.sp)
            Text("TP ${String.format(java.util.Locale.US, "%.1f", stats[3])} dBTP", color = Pal.dim, fontSize = 10.sp)
            Btn("RESET", false, Modifier.fillMaxWidth().height(24.dp), Pal.red) { Native.analyzerReset() }
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FxKnob("Gain", f[16], 0f, 30f, " dB", 1, Pal.blue, def = 0f, step = 0.5f) { ui.setMfx(1, 0, it) }
        FxKnob("Ceiling", f[17], -12f, 0f, " dB", 1, Pal.red, def = -0.3f, step = 0.1f) { ui.setMfx(1, 1, it) }
        FxKnob("Lookahead", f[18], 0.1f, 10f, " ms", 1, Pal.green, log = true, def = 2f, step = 0.1f) { ui.setMfx(1, 2, it) }
        FxKnob("Attack", f[19], 1f, 500f, " ms", 0, Pal.orange, log = true, def = 2f, step = 1f) { ui.setMfx(1, 3, it) }
        FxKnob("Release", f[20], 10f, 1000f, " ms", 0, Pal.yellow, log = true, def = 120f, step = 5f) { ui.setMfx(1, 4, it) }
        FxKnob("Link Tr", f[21] * 100f, 0f, 100f, " %", 0, Pal.blue, def = 100f) { ui.setMfx(1, 5, it / 100f) }
        FxKnob("Link Rel", f[22] * 100f, 0f, 100f, " %", 0, Pal.blue, def = 100f) { ui.setMfx(1, 6, it / 100f) }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Chips(listOf("Transparent", "Punchy", "Dynamic", "Allround", "Aggressive", "Modern", "Bus", "Safe"), st, Pal.green) { ui.setMfx(1, 7, it.toFloat()) }
        Btn("True Peak", f[24] > 0.5f, Modifier.width(66.dp).height(26.dp), Pal.green) { ui.setMfx(1, 8, if (f[24] > 0.5f) 0f else 1f) }
        Btn("1:1", f[25] > 0.5f, Modifier.width(36.dp).height(26.dp), Pal.yellow) { ui.setMfx(1, 9, if (f[25] > 0.5f) 0f else 1f) }
        Btn("DC", f[26] > 0.5f, Modifier.width(36.dp).height(26.dp), Pal.blue) { ui.setMfx(1, 10, if (f[26] > 0.5f) 0f else 1f) }
    }
    Text(L("Attack ограничен Lookahead (гарантия brickwall). 1:1 - прослушивание без входного усиления.", "Attack is capped by Lookahead (brickwall guarantee). 1:1 auditions without the input gain."), color = Pal.dim, fontSize = 9.sp)
}
