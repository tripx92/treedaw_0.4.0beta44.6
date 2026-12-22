package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

internal fun instParamText(type: Int, i: Int, v: Float): String {
    val us = java.util.Locale.US
    val names = Names.instParams.getOrNull(type) ?: return String.format(us, "%.0f %%", v * 100f)
    val nm = names.getOrNull(i) ?: ""
    return when {
        nm == "Volume" -> faderDb(v) + " dB"
        nm == "Cutoff" || nm == "LPF" -> {
            val hz = 25f * 720f.pow(v.coerceIn(0f, 1f))
            if (hz >= 1000f) String.format(us, "%.2fk", hz / 1000f) else String.format(us, "%.0f Hz", hz)
        }
        nm in listOf("Attack", "Decay", "Release", "Kick Decay", "Snare Decay", "Hat Decay", "Punch Time", "Duck Rel") -> {
            val ms = 1f * 4000f.pow(v.coerceIn(0f, 1f))
            if (ms >= 1000f) String.format(us, "%.2f s", ms / 1000f) else String.format(us, "%.0f ms", ms)
        }
        nm == "Algorithm" -> "Alg ${1 + (v * 7.99f).toInt()}"
        nm in listOf("Ratio 1", "Ratio 2", "Ratio 3", "Ratio 4") -> String.format(us, "%.2fx", 0.5f + v * 7.5f)
        nm in listOf("Osc1 Shape", "Osc2 Shape") -> listOf("Saw", "Pulse", "Tri", "Sine")[min(3, (v * 4f).toInt())]
        nm.contains("Detune") -> String.format(us, "%.0f ct", v * 100f)
        else -> String.format(us, "%.0f %%", v * 100f)
    }
}

@Composable
internal fun RichInstPanel(ui: UiState, t: TrackUi, bindCol: Color?) {
    val type = t.instType; val c = t.cfg
    val names = Names.instParams.getOrNull(type) ?: emptyList()
    val dispBg = if (Pal.live) Color(0xFF2B2E33) else Color(0xFF0A0D12)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(3.dp)).background(dispBg).border(1.dp, Pal.line, RoundedCornerShape(3.dp))
                .pointerInput(t.id, type) {
                    detectDragGestures { ch, _ ->
                        ch.consume()
                        val nx = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val ny = (1f - ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                        when (type) {
                            0, 1, 2 -> { ui.setInst(t, 7, nx); ui.setInst(t, 8, ny) }
                            3 -> { ui.setInst(t, 0, nx); ui.setInst(t, 8, ny) }
                            6 -> { ui.setInst(t, 0, nx); ui.setInst(t, 1, ny) }
                            else -> if (names.size >= 2) { ui.setInst(t, 0, nx); ui.setInst(t, 1, ny) }
                        }
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                when (type) {
                    0, 1 -> {
                        val half = w * 0.52f
                        drawLine(Color.White.copy(alpha = 0.14f), Offset(half, 0f), Offset(half, h), 1f)
                        val sh1 = min(3, (c[25] * 4f).toInt()); val sh2 = min(3, (c[26] * 4f).toInt()); val mix = c[27]
                        fun waveY(sh: Int, u: Float): Float = when (sh) {
                            0 -> 1f - 2f * u; 1 -> if (u < 0.5f) 0.85f else -0.85f; 2 -> 1f - 4f * abs(u - 0.5f); else -> sin(u * 2f * PI.toFloat())
                        }
                        val p1 = Path(); val p2 = Path()
                        for (k in 0..48) {
                            val u = (k / 48f * 2f) % 1f; val x = 6f + (k / 48f) * (half - 12f)
                            val y1 = h * 0.5f - waveY(sh1, u) * h * 0.34f
                            val y2 = h * 0.5f - (waveY(sh1, u) * (1f - mix * 0.5f) + waveY(sh2, (u + 0.15f) % 1f) * mix * 0.5f) * h * 0.34f
                            if (k == 0) { p1.moveTo(x, y1); p2.moveTo(x, y2) } else { p1.lineTo(x, y1); p2.lineTo(x, y2) }
                        }
                        drawPath(p1, Pal.orange.copy(alpha = 0.45f), style = Stroke(1.2.dp.toPx()))
                        drawPath(p2, Pal.orange, style = Stroke(2.dp.toPx()))
                        val cut = c[25 + 7].coerceIn(0f, 1f); val reso = c[25 + 8].coerceIn(0f, 1f)
                        val cutHz = 25f * 720f.pow(cut); val q = 0.6f + reso * reso * 14f
                        val fp = Path()
                        for (i in 0..40) {
                            val x01 = i / 40f; val f = 25f * 720f.pow(x01); val x = f / cutHz
                            val mag = 1f / sqrt((1f - x * x).pow(2) + (x / q).pow(2)).coerceAtLeast(1e-4f)
                            val db = (20f * log10(mag.coerceAtLeast(1e-4f))).coerceIn(-24f, 18f)
                            val px = half + 6f + x01 * (w - half - 12f); val py = h * (1f - (db + 24f) / 42f)
                            if (i == 0) fp.moveTo(px, py) else fp.lineTo(px, py)
                        }
                        drawPath(fp, Pal.yellow, style = Stroke(1.8.dp.toPx()))
                    }
                    2 -> {
                        val morph = c[25 + 2].coerceIn(0f, 1f); val twist = c[25 + 14].coerceIn(0f, 1f)
                        val path = Path()
                        for (k in 0..72) {
                            val u = k / 72f; val ph = u * 2f * PI.toFloat() * (1f + twist * 3f)
                            val wa = sin(ph) + 0.4f * sin(ph * 2f); val wb = (if (u < 0.5f) 0.8f else -0.8f) * cos(ph * 0.5f)
                            val y = h * 0.5f - ((1f - morph) * wa + morph * wb) * h * 0.34f
                            val x = 8f + u * (w - 16f)
                            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path, Pal.orange, style = Stroke(2.dp.toPx()))
                        drawLine(Pal.blue, Offset(8f + morph * (w - 16f), 0f), Offset(8f + morph * (w - 16f), h), 1.5.dp.toPx())
                    }
                    3 -> {
                        val alg = 1 + (c[25] * 7.99f).toInt()
                        val boxW = w / 5.5f; val boxH = h * 0.46f; val y0 = h * 0.36f
                        for (op in 0 until 4) {
                            val x0 = w * 0.06f + op * (w * 0.23f)
                            val col = if (op == 0 || (alg > 4 && op == 2)) Pal.orange else Pal.blue
                            drawRect(col.copy(alpha = 0.28f), Offset(x0, y0), Size(boxW, boxH))
                            drawRect(col, Offset(x0, y0), Size(boxW, boxH), style = Stroke(1.4.dp.toPx()))
                            if (op < 3) drawLine(Pal.yellow, Offset(x0 + boxW, y0 + boxH / 2f), Offset(x0 + w * 0.23f, y0 + boxH / 2f), 1.5.dp.toPx())
                        }
                    }
                    else -> {
                        val p0 = c[25].coerceIn(0f, 1f); val p1 = c[26].coerceIn(0f, 1f)
                        for (b in 0 until 24) {
                            val u = b / 24f
                            val amp = ((1f - u * (0.3f + (1f - p1) * 0.65f)) * (0.4f + 0.6f * abs(sin((b + 1) * (1f + p0 * 3f))))).coerceIn(0.06f, 0.92f)
                            val bx = 8f + u * (w - 16f)
                            drawLine(Pal.orange, Offset(bx, h - 6f), Offset(bx, h - 6f - amp * (h - 16f)), 3.dp.toPx())
                        }
                    }
                }
            }
            val title = when (type) {
                0, 1 -> "OSC · ${instParamText(type, 0, c[25])} + ${instParamText(type, 1, c[26])}   |   Cutoff · ${instParamText(type, 7, c[25 + 7])}"
                2 -> "MORPH · ${(c[27] * 100).roundToInt()}%   |   Twist ${(c[39] * 100).roundToInt()}%"
                3 -> "FM FOUR · ${instParamText(3, 0, c[25])}   |   Feedback ${(c[33] * 100).roundToInt()}%"
                6 -> "PLUCK · Bright ${(c[25] * 100).roundToInt()}%   |   Decay ${(c[26] * 100).roundToInt()}%"
                else -> "${Names.inst.getOrElse(type) { "Synth" }} · Active Engine"
            }
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text(title, color = Pal.orange, fontSize = 9.sp, maxLines = 1)
            }
        }
        val half = (names.size + 1) / 2
        val sec1 = if (type in 0..3) "Oscillators & Filter" else "Sound & Tone"
        val sec2 = if (type in 0..3) "Envelope & Output" else "Dynamics & Output"
        Column(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(sec1, fontSize = 9.sp, color = Pal.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (i in 0 until half) {
                    val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                    Knob(names[i], v, instParamText(type, i, v), Pal.orange, set,
                        mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 42.dp)
                }
            }
        }
        if (half < names.size) {
            Column(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(sec2, fontSize = 9.sp, color = Pal.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (i in half until names.size) {
                        val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                        Knob(names[i], v, instParamText(type, i, v), Pal.orange, set, default = if (names[i] == "Volume") 0.85f else null,
                            mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 42.dp)
                    }
                }
            }
        }
    }
}
