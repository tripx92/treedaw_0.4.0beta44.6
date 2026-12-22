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

internal fun hasCustomFxPanel(type: Int): Boolean =
    type in intArrayOf(0, 1, 2, 8, 9, 11, 17, 18, 19, 20, 21, 22, 23, 24, 25)

@Composable
internal fun FxRichDisplay(ui: UiState, t: TrackUi, slot: Int, type: Int, p: FloatArray) {
    if (hasCustomFxPanel(type)) return
    val dispBg = if (Pal.live) Color(0xFF2B2E33) else Color(0xFF0A0D12)
    Box(
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(3.dp)).background(dispBg).border(1.dp, Pal.line, RoundedCornerShape(3.dp))
            .pointerInput(t.id, slot, type) {
                detectDragGestures { ch, _ ->
                    ch.consume()
                    val nx = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val ny = (1f - ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                    ui.setFx(t, slot, 0, nx)
                    if ((Names.fxParams.getOrNull(type)?.size ?: 0) >= 2) ui.setFx(t, slot, 1, ny)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
            drawLine(Color.White.copy(alpha = 0.12f), Offset(w / 2f, 0f), Offset(w / 2f, h), 1f)
            val path = Path(); val n = 64
            when (type) {
                3 -> { // Saturator: кривая насыщения Drive / Type
                    val drv = 1f + p[0] * 11f; val mode = min(3, (p[1] * 4f).toInt())
                    for (i in 0..n) {
                        val x = -1f + 2f * i / n
                        val yv = when (mode) {
                            0 -> tanh(x * drv)
                            1 -> (x * drv).coerceIn(-1f, 1f)
                            2 -> sin((x * drv).coerceIn(-PI.toFloat() / 2f, PI.toFloat() / 2f))
                            else -> sin(x * drv * 1.5f)
                        }
                        val px = i / n.toFloat() * w; val py = h * 0.5f - yv * h * 0.42f
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
                }
                4 -> { // Bitcrush: ступенчатая квантизация
                    val steps = max(2f, 2f.pow(1f + (1f - p[0]) * 5f))
                    for (i in 0..n) {
                        val u = i / n.toFloat(); val s = sin(u * 2f * PI.toFloat())
                        val q = (s * steps).roundToInt() / steps
                        val px = u * w; val py = h * 0.5f - q * h * 0.42f
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.orange, style = Stroke(1.8.dp.toPx()))
                }
                5, 6, 7, 10 -> { // Chorus / Phaser / Flanger / Tremolo: LFO и фазовая гребёнка
                    val rate = 0.5f + p[0] * 5f; val depth = p[1]
                    for (i in 0..n) {
                        val u = i / n.toFloat()
                        val lfo = sin(u * 2f * PI.toFloat() * rate) * depth
                        val px = u * w; val py = h * 0.5f - lfo * h * 0.4f
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.blue, style = Stroke(2.dp.toPx()))
                }
                12 -> { // Pump: кривая сайдчейн-дакинга
                    val amt = p[0]; val rel = 0.15f + p[1] * 0.85f
                    for (i in 0..n) {
                        val u = i / n.toFloat()
                        val env = (1f - amt * exp(-u * (4f / rel))).coerceIn(0f, 1f)
                        val px = u * w; val py = h * (1f - env * 0.82f) - 4f
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
                }
                13 -> { // Utility: лепесток стерео-ширины M/S
                    val width = p[0] * 2f; val cx = w * 0.5f; val cy = h * 0.52f
                    val rx = (w * 0.34f * width).coerceIn(4f, w * 0.46f); val ry = h * 0.38f
                    drawOval(Pal.green.copy(alpha = 0.28f), Offset(cx - rx, cy - ry), Size(rx * 2f, ry * 2f))
                    drawOval(Pal.green, Offset(cx - rx, cy - ry), Size(rx * 2f, ry * 2f), style = Stroke(1.8.dp.toPx()))
                }
                14 -> { // Stutter: ритмические слайсы
                    val divs = 2 + (p[0] * 14f).toInt()
                    val sw = (w - 12f) / divs
                    for (d in 0 until divs) {
                        val on = d % 2 == 0 || p[1] > 0.5f
                        drawRect(if (on) Pal.orange.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.1f), Offset(6f + d * sw + 1f, h * 0.35f), Size(max(2f, sw - 2f), h * 0.5f))
                    }
                }
                16 -> { // Limiter: кривая порога и потолка
                    val ceil = (1f - p[1] * 0.5f).coerceIn(0.2f, 1f)
                    for (i in 0..n) {
                        val x = i / n.toFloat(); val yv = min(x * (1f + p[0] * 2f), ceil)
                        val px = x * w; val py = h - 4f - yv * (h - 12f)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.red, style = Stroke(2.dp.toPx()))
                }
                else -> { // Ring Mod и др.
                    val freq = 2f + p[0] * 18f
                    for (i in 0..n) {
                        val u = i / n.toFloat(); val yv = sin(u * 2f * PI.toFloat() * freq) * sin(u * PI.toFloat())
                        val px = u * w; val py = h * 0.5f - yv * h * 0.4f
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, Pal.yellow, style = Stroke(1.8.dp.toPx()))
                }
            }
        }
        val nm = Names.fx.getOrElse(type) { "Effect" }
        val p0Name = Names.fxParams.getOrNull(type)?.getOrNull(0) ?: ""
        val p0Val = fxText(type, 0, p[0])
        Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text("$nm · $p0Name $p0Val", color = Pal.yellow, fontSize = 9.sp, maxLines = 1)
        }
    }
}
