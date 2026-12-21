package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import kotlin.math.*

private val EQ_TYPES = listOf("HP48", "HP12", "LShelf", "Bell", "Notch", "HShelf", "LP12", "LP48")
private val EQ_COLS = listOf(Color(0xFFFF6B4A), Color(0xFFFFB020), Color(0xFFFFE033), Color(0xFF52E06B), Color(0xFF28D7B4), Color(0xFF38B6FF), Color(0xFF7B7BFF), Color(0xFFD966FF))
private val DEF_F = floatArrayOf(40f, 100f, 250f, 600f, 1500f, 3500f, 8000f, 14000f)
private val DEF_T = intArrayOf(1, 2, 3, 3, 3, 3, 5, 6)
private fun f2x(f: Float, w: Float) = (ln(f.coerceIn(20f, 20000f) / 20f) / ln(1000f)) * w
private fun x2f(x: Float, w: Float) = (20f * 1000.0.pow((x / w).coerceIn(0f, 1f).toDouble()).toFloat()).coerceIn(20f, 20000f)
private fun g2y(g: Float, h: Float) = h * (0.5f - (g.coerceIn(-15f, 15f) / 34f))
private fun y2g(y: Float, h: Float) = ((0.5f - (y / h)) * 34f).coerceIn(-15f, 15f)

private fun bandMagDb(ft: Int, f0: Float, gdb: Float, q: Float, sc: Float, aq: Boolean, f: Float): Float {
    val g = gdb * sc; val eq = if (aq && ft == 3) q * (1f + abs(g) * 0.08f) else q
    val w0 = 2.0 * PI * f0 / 48000.0; val w = 2.0 * PI * f / 48000.0; val cw = cos(w0); val sw = sin(w0)
    val A = 10.0.pow(g / 40.0); val al = sw / (2.0 * max(0.05, eq.toDouble()))
    var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a0 = 1.0; var a1 = 0.0; var a2 = 0.0
    when (ft) {
        0, 1 -> { b0 = (1 + cw) * 0.5; b1 = -(1 + cw); b2 = b0; a0 = 1 + al; a1 = -2 * cw; a2 = 1 - al }
        2 -> { val sq = 2 * sqrt(A) * al; b0 = A*((A+1)-(A-1)*cw+sq); b1 = 2*A*((A-1)-(A+1)*cw); b2 = A*((A+1)-(A-1)*cw-sq); a0 = (A+1)+(A-1)*cw+sq; a1 = -2*((A-1)+(A+1)*cw); a2 = (A+1)+(A-1)*cw-sq }
        4 -> { b0 = 1.0; b1 = -2 * cw; b2 = 1.0; a0 = 1 + al; a1 = -2 * cw; a2 = 1 - al }
        5 -> { val sq = 2 * sqrt(A) * al; b0 = A*((A+1)+(A-1)*cw+sq); b1 = -2*A*((A-1)+(A+1)*cw); b2 = A*((A+1)+(A-1)*cw-sq); a0 = (A+1)-(A-1)*cw+sq; a1 = 2*((A-1)-(A+1)*cw); a2 = (A+1)-(A-1)*cw-sq }
        6, 7 -> { b0 = (1 - cw) * 0.5; b1 = 1 - cw; b2 = b0; a0 = 1 + al; a1 = -2 * cw; a2 = 1 - al }
        else -> { b0 = 1 + al * A; b1 = -2 * cw; b2 = 1 - al * A; a0 = 1 + al / A; a1 = -2 * cw; a2 = 1 - al / A }
    }
    val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
    val nr = (b0 + b1 * c1 + b2 * c2) / a0; val ni = (-b1 * s1 - b2 * s2) / a0
    val dr = 1.0 + (a1 * c1 + a2 * c2) / a0; val di = (-a1 * s1 - a2 * s2) / a0
    val db = (10.0 * log10(max(1e-12, (nr * nr + ni * ni) / max(1e-18, dr * dr + di * di)))).toFloat()
    return if (ft == 0 || ft == 7) db * 2f else db
}

@Composable
fun Eq8Panel(ui: UiState, t: TrackUi, slot: Int) {
    var selB by remember(t.id, slot) { mutableIntStateOf(0) }
    var mode by remember(t.id, slot) { mutableIntStateOf(0) }
    var side by remember(t.id, slot) { mutableIntStateOf(0) }
    var aq by remember(t.id, slot) { mutableStateOf(false) }
    var sc by remember(t.id, slot) { mutableFloatStateOf(1f) }
    var og by remember(t.id, slot) { mutableFloatStateOf(0f) }
    val onA = remember(t.id, slot) { Array(2) { BooleanArray(8) { it in 1..6 } } }
    val tpA = remember(t.id, slot) { Array(2) { DEF_T.copyOf() } }
    val frA = remember(t.id, slot) { Array(2) { DEF_F.copyOf() } }
    val gnA = remember(t.id, slot) { Array(2) { FloatArray(8) { 0f } } }
    val qA = remember(t.id, slot) { Array(2) { FloatArray(8) { 0.71f } } }
    var rev by remember { mutableIntStateOf(0) }

    fun push(s: Int, b: Int) {
        val base = (if (s == 1) 60 else 10) + b * 6
        ui.setFxExt(t, slot, base, if (onA[s][b]) 1f else 0f); ui.setFxExt(t, slot, base + 1, tpA[s][b].toFloat()); ui.setFxExt(t, slot, base + 2, frA[s][b]); ui.setFxExt(t, slot, base + 3, gnA[s][b]); ui.setFxExt(t, slot, base + 4, qA[s][b]); rev++
    }
    val si = if (mode == 1) side else 0
    val cp = remember { Path() }; val fp = remember { Path() }; val sp = remember { Path() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(listOf("Stereo", "M/S"), mode, { mode = it; if (it == 0) side = 0; ui.setFxExt(t, slot, 0, it.toFloat()); rev++ }, Modifier.width(68.dp).fillMaxHeight(), Pal.btn)
            if (mode == 1) Chooser(listOf("Mid", "Side"), side, { side = it; rev++ }, Modifier.width(64.dp).fillMaxHeight(), Pal.blue)
            Btn("Adapt Q", aq, Modifier.width(56.dp).fillMaxHeight(), Pal.orange) { aq = !aq; ui.setFxExt(t, slot, 1, if (aq) 1f else 0f); rev++ }
            Text("Scale ${(sc * 100).roundToInt()}%", color = Pal.dim, fontSize = 9.sp)
            Btn("100%", false, Modifier.width(36.dp).fillMaxHeight()) { sc = 1f; ui.setFxExt(t, slot, 2, 1f); rev++ }
            Spacer(Modifier.weight(1f)); Text(String.format("Out %+.1fdB", og), color = Pal.text, fontSize = 9.sp)
        }
        Box(Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF0A0D12)).border(1.dp, Pal.line, RoundedCornerShape(4.dp))
            .mouseButtons(onSecondary = { pos ->
                var best = -1; var bd = 26f
                for (b in 0..7) { val d = hypot(f2x(frA[si][b], 410f) - pos.x, g2y(gnA[si][b], 118f) - pos.y); if (d < bd) { bd = d; best = b } }
                if (best >= 0) { selB = best; onA[si][best] = !onA[si][best]; push(si, best) }
            }, onWheel = { dy, _ -> qA[si][selB] = (qA[si][selB] * (if (dy < 0f) 1.18f else 1f / 1.18f)).coerceIn(0.1f, 18f); push(si, selB); true })
            .pointerInput(si) { detectTapGestures(onDoubleTap = { pos ->
                var best = selB; var bd = 36f
                for (b in 0..7) { val d = hypot(f2x(frA[si][b], size.width.toFloat()) - pos.x, g2y(gnA[si][b], size.height.toFloat()) - pos.y); if (d < bd) { bd = d; best = b } }
                selB = best; gnA[si][best] = 0f; push(si, best)
            }) }
            .pointerInput(si) {
                var db = -1
                detectDragGestures(onDragStart = { pos ->
                    var best = -1; var bd = 34f
                    for (b in 0..7) { val d = hypot(f2x(frA[si][b], size.width.toFloat()) - pos.x, g2y(gnA[si][b], size.height.toFloat()) - pos.y); if (d < bd) { bd = d; best = b } }
                    if (best >= 0) { db = best; selB = best; onA[si][best] = true; push(si, best) }
                }, onDragEnd = { db = -1 }) { ch, _ ->
                    if (db < 0) return@detectDragGestures; ch.consume()
                    frA[si][db] = x2f(ch.position.x, size.width.toFloat())
                    if (tpA[si][db] in intArrayOf(2, 3, 5)) gnA[si][db] = y2g(ch.position.y, size.height.toFloat())
                    else qA[si][db] = ((1f - (ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)) * 12f + 0.3f).coerceIn(0.1f, 18f)
                    push(si, db)
                }
            }) {
            Canvas(Modifier.fillMaxSize()) {
                rev; ui.tick; val w = size.width; val h = size.height
                for (db in intArrayOf(-12, -6, 0, 6, 12)) { val y = g2y(db.toFloat(), h); drawLine(if (db == 0) Pal.line else Pal.line.copy(alpha = 0.35f), Offset(0f, y), Offset(w, y), 1f) }
                for (f in floatArrayOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f)) { val x = f2x(f, w); drawLine(Pal.line.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, h), 1f) }
                val spec = ui.hud.spec; val nb = ui.hud.NB; sp.reset(); sp.moveTo(0f, h)
                for (i in 0 until nb) sp.lineTo((i + 0.5f) / nb * w, h * (1f - ((spec[i] + 85f) / 85f).coerceIn(0f, 1f)))
                sp.lineTo(w, h); sp.close(); drawPath(sp, Color(0xFF38B6FF).copy(alpha = 0.14f))
                if (mode == 1) { val oth = 1 - si; sp.reset(); for (px in 0..96) { val x = px / 96f * w; val f = x2f(x, w); var sm = 0f; for (b in 0..7) if (onA[oth][b]) sm += bandMagDb(tpA[oth][b], frA[oth][b], gnA[oth][b], qA[oth][b], sc, aq, f); val y = g2y(sm, h); if (px == 0) sp.moveTo(x, y) else sp.lineTo(x, y) }; drawPath(sp, Color(0xFFB07CFF).copy(alpha = 0.45f), style = Stroke(1.3f)) }
                cp.reset(); fp.reset(); fp.moveTo(0f, g2y(0f, h))
                for (px in 0..120) { val x = px / 120f * w; val f = x2f(x, w); var sm = 0f; for (b in 0..7) if (onA[si][b]) sm += bandMagDb(tpA[si][b], frA[si][b], gnA[si][b], qA[si][b], sc, aq, f); val y = g2y(sm, h); if (px == 0) cp.moveTo(x, y) else cp.lineTo(x, y); fp.lineTo(x, y) }
                fp.lineTo(w, g2y(0f, h)); fp.close(); val mc = if (mode == 1 && si == 1) Color(0xFFB07CFF) else Pal.orange
                drawPath(fp, mc.copy(alpha = 0.22f)); drawPath(cp, mc, style = Stroke(2f))
                for (b in 0..7) { val cx = f2x(frA[si][b], w); val cy = g2y(gnA[si][b], h); val col = EQ_COLS[b]; val isS = b == selB; if (isS) drawCircle(col.copy(alpha = 0.28f), 13f, Offset(cx, cy)); drawCircle(if (onA[si][b]) col else Color(0xFF2A2E37), if (isS) 7.5f else 6f, Offset(cx, cy)); drawCircle(if (isS) Color.White else col, if (isS) 7.5f else 6f, Offset(cx, cy), style = Stroke(1.4f)) }
            }
        }
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (b in 0..7) Btn("${b + 1}", onA[si][b], Modifier.weight(1f).fillMaxHeight(), if (b == selB) EQ_COLS[b] else Pal.btn) { if (selB == b) onA[si][b] = !onA[si][b] else selB = b; push(si, b) }
        }
        Row(Modifier.fillMaxWidth().height(42.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Btn(if (onA[si][selB]) "ON" else "OFF", onA[si][selB], Modifier.width(34.dp).height(26.dp), EQ_COLS[selB]) { onA[si][selB] = !onA[si][selB]; push(si, selB) }
            Chooser(EQ_TYPES, tpA[si][selB], { tpA[si][selB] = it; push(si, selB) }, Modifier.width(64.dp).height(26.dp), Pal.btn)
            val fStr = frA[si][selB].let { if (it >= 1000f) String.format("%.2fk", it / 1000f) else "${it.roundToInt()}Hz" }
            Knob("Freq", (ln(frA[si][selB] / 20f) / ln(1000f)).coerceIn(0f, 1f), fStr, onChange = { v -> frA[si][selB] = 20f * 1000.0.pow(v.toDouble()).toFloat(); push(si, selB) }, color = EQ_COLS[selB], modifier = Modifier.weight(1f))
            Knob("Gain", ((gnA[si][selB] + 15f) / 30f).coerceIn(0f, 1f), String.format("%+.1f", gnA[si][selB]), onChange = { v -> gnA[si][selB] = v * 30f - 15f; push(si, selB) }, color = EQ_COLS[selB], modifier = Modifier.weight(1f))
            Knob("Q", (ln(qA[si][selB] / 0.1f) / ln(180f)).coerceIn(0f, 1f), String.format("%.2f", qA[si][selB]), onChange = { v -> qA[si][selB] = 0.1f * 180.0.pow(v.toDouble()).toFloat(); push(si, selB) }, color = EQ_COLS[selB], modifier = Modifier.weight(1f))
            Knob("Scale", (sc / 2f).coerceIn(0f, 1f), "${(sc * 100).roundToInt()}%", onChange = { v -> sc = v * 2f; ui.setFxExt(t, slot, 2, sc); rev++ }, color = Pal.orange, modifier = Modifier.weight(1f))
            Knob("Out", ((og + 12f) / 24f).coerceIn(0f, 1f), String.format("%+.1f", og), onChange = { v -> og = v * 24f - 12f; ui.setFxExt(t, slot, 3, og); rev++ }, color = Pal.blue, modifier = Modifier.weight(1f))
        }
    }
}
