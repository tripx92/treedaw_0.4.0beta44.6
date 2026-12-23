package com.minidaw.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.pow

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
    type in intArrayOf(0, 1, 2, 8, 9, 11, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27)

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

@Composable
private fun S4brRingKnob(
    value: Float,
    displayText: String,
    grValue: Float = 0f,
    sizeDp: Int = 34,
    onChange: (Float) -> Unit
) {
    val v by rememberUpdatedState(value)
    val chg by rememberUpdatedState(onChange)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier.size(sizeDp.dp)
                .pointerInput(Unit) {
                    var cur = 0f
                    detectVerticalDragGestures(onDragStart = { cur = v }) { ch, dy ->
                        ch.consume()
                        cur = (cur - dy / 130.dp.toPx()).coerceIn(0f, 1f)
                        chg(cur)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { chg(0.25f) })
                }
        ) {
            val s = size.minDimension
            val c = Offset(s / 2f, s / 2f)
            val r = s / 2f - 2.5f.dp.toPx()
            val sw = 1.6.dp.toPx()
            drawCircle(Color(0xFF454952), r, c, style = Stroke(sw))
            if (value > 0.005f) {
                drawArc(
                    Color(0xFFE6E8EC),
                    135f,
                    270f * value.coerceIn(0f, 1f),
                    false,
                    Offset(c.x - r, c.y - r),
                    Size(r * 2f, r * 2f),
                    style = Stroke(sw * 1.25f, cap = StrokeCap.Round)
                )
            }
            if (grValue > 0.01f) {
                val ri = r - 3.5f.dp.toPx()
                drawArc(
                    Color(0xFF69D2E7),
                    -90f,
                    360f * grValue.coerceIn(0f, 1f),
                    false,
                    Offset(c.x - ri, c.y - ri),
                    Size(ri * 2f, ri * 2f),
                    style = Stroke(1.5.dp.toPx())
                )
            }
            val ang = Math.toRadians((135f + 270f * value.coerceIn(0f, 1f)).toDouble())
            val dotPos = Offset(c.x + (cos(ang) * (r - 4.5f.dp.toPx())).toFloat(), c.y + (sin(ang) * (r - 4.5f.dp.toPx())).toFloat())
            drawCircle(Color(0xFFF2F4F8), 1.8.dp.toPx(), dotPos)
        }
        Text(
            displayText,
            color = Color(0xFFF0F2F5),
            fontSize = if (sizeDp >= 34) 12.sp else 10.sp,
            maxLines = 1,
            modifier = Modifier.widthIn(min = if (sizeDp >= 34) 38.dp else 32.dp)
        )
    }
}

@Composable
internal fun S4brPanel(ui: UiState, t: TrackUi, slot: Int, p: FloatArray, bindCol: Color?, expanded: Boolean = false) {
    val ext = remember(t.id, slot) { FloatArray(40) }
    ui.tick
    Native.fxExt(t.id, slot, ext)

    fun setExtVal(id: Int, v: Float) {
        val vv = v.coerceIn(0f, 1f)
        Native.c(Native.OP_FX_EXT, t.id, slot, id, vv)
        if (id < 8) ui.setFxExt(t, slot, id, vv)
    }

    val panelBg = Color(0xFF16171B)
    val rowBg = Color(0xFF1B1D22)
    val divCol = Color(0xFF2B2E36)
    val bandTitles = listOf("high", "mid", "low-mid", "low")
    val bandIdxMap = intArrayOf(3, 2, 1, 0)
    val xoverIds = intArrayOf(22, 21, 20)
    val xoverRanges = listOf(1400f to 9000f, 250f to 1600f, 40f to 320f)
    val xoverDefaults = floatArrayOf(0.493f, 0.514f, 0.548f)

    val knobSz = if (expanded) 38 else 26
    val rowPadV = if (expanded) 8.dp else 3.dp

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(panelBg)
            .border(1.dp, Color(0xFF323640), RoundedCornerShape(4.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF121316)).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("amount (dB)", color = Color(0xFF7D828E), fontSize = 8.sp, modifier = Modifier.weight(1.15f))
            Text("band", color = Color(0xFF7D828E), fontSize = 8.sp, modifier = Modifier.weight(0.95f))
            Text("adaptive", color = Color(0xFF7D828E), fontSize = 8.sp, modifier = Modifier.weight(0.95f))
            Text("s-clip (dB)", color = Color(0xFF7D828E), fontSize = 8.sp, modifier = Modifier.weight(1.05f))
            Text("m / s", color = Color(0xFF7D828E), fontSize = 8.sp, modifier = Modifier.width(42.dp))
        }

        for (row in 0 until 4) {
            val b = bandIdxMap[row]
            val amt = ext[b * 5 + 0].coerceIn(0f, 1f)
            val adapt = ext[b * 5 + 1].coerceIn(0f, 1f)
            val sclip = ext[b * 5 + 2].coerceIn(0f, 1f)
            val muted = ext[b * 5 + 3] > 0.5f
            val solo = ext[b * 5 + 4] > 0.5f
            val gr = ext[32 + b].coerceIn(0f, 1f)

            Row(
                Modifier.fillMaxWidth().background(if (solo) Color(0xFF212630) else rowBg)
                    .padding(horizontal = 8.dp, vertical = rowPadV),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1.15f)) {
                    S4brRingKnob(
                        value = amt,
                        displayText = String.format(java.util.Locale.US, "+%.1f", amt * 18f),
                        grValue = gr,
                        sizeDp = knobSz
                    ) { setExtVal(b * 5 + 0, it) }
                }
                Text(
                    bandTitles[row],
                    color = if (muted) Color(0xFF5D626E) else Color(0xFFE6E8EC),
                    fontSize = if (expanded) 13.sp else 11.sp,
                    modifier = Modifier.weight(0.95f)
                )
                Box(Modifier.weight(0.95f)) {
                    S4brRingKnob(
                        value = adapt,
                        displayText = "${(adapt * 100f).roundToInt()}%",
                        sizeDp = knobSz - 4
                    ) { setExtVal(b * 5 + 1, it) }
                }
                Box(Modifier.weight(1.05f)) {
                    S4brRingKnob(
                        value = sclip,
                        displayText = String.format(java.util.Locale.US, "+%.1f", sclip * 12f),
                        sizeDp = knobSz - 4
                    ) { setExtVal(b * 5 + 2, it) }
                }
                Row(Modifier.width(42.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(
                        Modifier.size(18.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (muted) Color(0xFFD9534F) else Color(0xFF262930))
                            .border(0.5.dp, divCol, RoundedCornerShape(2.dp))
                            .clickable { setExtVal(b * 5 + 3, if (muted) 0f else 1f) },
                        contentAlignment = Alignment.Center
                    ) { Text("M", color = Color.White, fontSize = 8.sp) }
                    Box(
                        Modifier.size(18.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (solo) Color(0xFFE6A100) else Color(0xFF262930))
                            .border(0.5.dp, divCol, RoundedCornerShape(2.dp))
                            .clickable { setExtVal(b * 5 + 4, if (solo) 0f else 1f) },
                        contentAlignment = Alignment.Center
                    ) { Text("S", color = if (solo) Color.Black else Color.White, fontSize = 8.sp) }
                }
            }

            if (row < 3) {
                val xId = xoverIds[row]
                val (fLo, fHi) = xoverRanges[row]
                val xv = ext[xId].let { if (it <= 0f) xoverDefaults[row] else it.coerceIn(0f, 1f) }
                val hz = (fLo * (fHi / fLo).pow(xv.toFloat())).roundToInt()
                Row(
                    Modifier.fillMaxWidth().background(panelBg).padding(horizontal = 8.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).height(1.dp).background(divCol))
                    Text(
                        "$hz Hz",
                        color = Color(0xFF9AA0AC),
                        fontSize = 8.sp,
                        modifier = Modifier.padding(horizontal = 8.dp)
                            .pointerInput(xId) {
                                var cur = xv
                                detectVerticalDragGestures(onDragStart = { cur = xv }) { ch, dy ->
                                    ch.consume()
                                    cur = (cur - dy / 110.dp.toPx()).coerceIn(0f, 1f)
                                    setExtVal(xId, cur)
                                }
                            }
                    )
                    Box(Modifier.weight(1f).height(1.dp).background(divCol))
                }
            }
        }

        val deltaOn = ext[24] > 0.5f
        val isBypassed = t.cfg[fxOnIdx(slot)] < 0.5f
        val wetVal = ext[25].coerceIn(0f, 1f)
        val slopeIdx = (ext[23] * 2.5f).toInt().coerceIn(0, 2)
        val outVal = ext[26].coerceIn(0f, 1f)

        Row(
            Modifier.fillMaxWidth().background(Color(0xFF101114))
                .border(0.5.dp, divCol)
                .padding(horizontal = 8.dp, vertical = if (expanded) 7.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text("S4BR", color = Color.White, fontSize = if (expanded) 13.sp else 11.sp)
            Box(
                Modifier.clip(RoundedCornerShape(2.dp))
                    .background(if (deltaOn) Color(0xFF38E8FF) else Color(0xFF23262E))
                    .border(0.5.dp, divCol, RoundedCornerShape(2.dp))
                    .clickable { setExtVal(24, if (deltaOn) 0f else 1f) }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) { Text("delta", color = if (deltaOn) Color.Black else Color(0xFFD0D4DC), fontSize = 9.sp) }

            Box(
                Modifier.clip(RoundedCornerShape(2.dp))
                    .background(if (isBypassed) Pal.orange else Color(0xFF23262E))
                    .border(0.5.dp, divCol, RoundedCornerShape(2.dp))
                    .clickable { ui.bypassFx(t, slot, isBypassed) }
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) { Text("bypass", color = if (isBypassed) Color.Black else Color(0xFFD0D4DC), fontSize = 9.sp) }

            Spacer(Modifier.weight(1f))
            Text("dry", color = Color(0xFF8C929E), fontSize = 8.sp)
            S4brRingKnob(value = wetVal, displayText = "wet", sizeDp = if (expanded) 26 else 22) { setExtVal(25, it) }

            Row(Modifier.border(0.5.dp, divCol, RoundedCornerShape(2.dp))) {
                listOf("24", "12", "6").forEachIndexed { idx, lbl ->
                    val act = slopeIdx == idx
                    Box(
                        Modifier.background(if (act) Color(0xFF343944) else Color(0xFF1A1C22))
                            .clickable { setExtVal(23, idx / 2f) }
                            .padding(horizontal = 5.dp, vertical = 3.dp)
                    ) { Text(lbl, color = if (act) Color.White else Color(0xFF7D828E), fontSize = 8.sp) }
                }
            }

            S4brRingKnob(
                value = outVal,
                displayText = String.format(java.util.Locale.US, "%+.1f", (outVal - 0.5f) * 24f),
                sizeDp = if (expanded) 26 else 22
            ) { setExtVal(26, it) }
        }
    }
}
