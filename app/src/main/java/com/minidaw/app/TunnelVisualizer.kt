package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

class TunnelState {
    companion object { const val RINGS = 26; const val SEG = 48; const val SPK = 24; const val STREAKS = 72 }
    var bass = 0f; var mid = 0f; var treb = 0f; var time = 0f; var web = 0f
    private var lastNs = 0L; private var seed = 12345u
    val ringZ = FloatArray(RINGS) { it.toFloat() / RINGS }
    val ringRot = FloatArray(RINGS); val ringHue = FloatArray(RINGS); val ringBass = FloatArray(RINGS)
    val ringShape = Array(RINGS) { FloatArray(SEG) }
    val spk = FloatArray(SPK)
    val stA = FloatArray(STREAKS); val stZ = FloatArray(STREAKS); val stL = FloatArray(STREAKS); val stH = FloatArray(STREAKS)
    val prevX = FloatArray(SPK); val prevY = FloatArray(SPK)
    val path = Path()
    val thin = Stroke(width = 1f)

    private fun rnd(): Float { seed = seed * 1664525u + 1013904223u; return ((seed shr 8) and 0xFFFFFFu).toFloat() / 16777216f }
    private fun respawn(i: Int, fresh: Boolean) {
        stA[i] = rnd() * 6.2831853f; stZ[i] = if (fresh) rnd() else rnd() * 0.15f
        stL[i] = 0.05f + rnd() * 0.16f; stH[i] = rnd()
    }
    init { for (i in 0 until STREAKS) respawn(i, true) }

    fun step(spec: FloatArray, nb: Int, speedMul: Float, nowNs: Long) {
        val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1e9f).coerceIn(0.004f, 0.06f)
        lastNs = nowNs; time += dt
        fun band(a: Int, b: Int): Float {
            var s = 0f; val lo = a.coerceIn(0, nb - 1); val hi = b.coerceIn(lo + 1, nb)
            for (i in lo until hi) s += spec[i]
            return ((s / (hi - lo) + 72f) / 64f).coerceIn(0f, 1f)
        }
        val k = 1f - exp(-dt * 12f)
        bass += (band(1, 18) - bass) * k; mid += (band(18, 110) - mid) * k; treb += (band(110, 230) - treb) * k
        val k2 = 1f - exp(-dt * 18f)
        for (i in 0 until SPK) {
            val bi = (2 + i * (nb * 0.6f) / SPK).toInt().coerceIn(0, nb - 1)
            spk[i] += (((spec[bi] + 72f) / 66f).coerceIn(0f, 1f) - spk[i]) * k2
        }
        val w = sin(time * 0.21f)
        web = ((w - 0.15f) / 0.6f).coerceIn(0f, 1f)
        val vel = (0.30f + bass * 0.8f + treb * 0.2f) * speedMul
        for (r in 0 until RINGS) {
            ringZ[r] += dt * vel
            if (ringZ[r] >= 1f) {
                ringZ[r] -= 1f
                ringRot[r] = time * (0.25f + mid * 0.6f)
                ringHue[r] = treb
                ringBass[r] = bass
                val sh = ringShape[r]
                for (i in 0 until SEG) sh[i] = spk[(i / 2) % SPK]
            }
        }
        for (i in 0 until STREAKS) {
            stZ[i] += dt * vel * (1.6f + stL[i] * 6f)
            if (stZ[i] - stL[i] > 1f) respawn(i, false)
        }
    }
}

private fun hsv(h: Float, s: Float, v: Float, a: Float): Color {
    val hh = ((h % 1f) + 1f) % 1f * 6f; val i = hh.toInt(); val f = hh - i
    val p = v * (1f - s); val q = v * (1f - s * f); val t = v * (1f - s * (1f - f))
    val (r, g, b) = when (i % 6) { 0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t); 3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q) }
    return Color(r, g, b, a.coerceIn(0f, 1f))
}

private fun DrawScope.drawTunnel(st: TunnelState, mode: Int) {
    val w = size.width; val h = size.height
    if (w < 4f || h < 4f) return
    val cx = w * 0.5f; val cy = h * 0.5f; val maxR = hypot(w, h) * 0.6f
    val u = (min(w, h) / 100f).coerceAtLeast(1f)
    val flat = 0.6f
    drawRect(Color(0xFF020104))
    // палитра: плавный цикл фаз; два тона (чётные/нечётные кольца)
    val ph = st.time * 0.035f
    val base = when (mode) { 1 -> 0.46f + 0.14f * sin(ph * 6.2831853f); 2 -> 0.97f + 0.10f * sin(ph * 6.2831853f); else -> ph }
    val hueA = base; val hueB = base + 0.22f + 0.1f * st.treb
    val coreR = min(w, h) * (0.07f + st.bass * 0.06f)
    drawCircle(Brush.radialGradient(listOf(hsv(hueA, 0.7f, 0.9f, 0.55f), Color.Transparent), center = Offset(cx, cy), radius = coreR * 3.2f), radius = coreR * 3.2f, center = Offset(cx, cy))
    val order = IntArray(TunnelState.RINGS) { it }
    for (i in 1 until TunnelState.RINGS) { val key = order[i]; val kz = st.ringZ[key]; var j = i - 1; while (j >= 0 && st.ringZ[order[j]] > kz) { order[j + 1] = order[j]; j-- }; order[j + 1] = key }
    val spk = TunnelState.SPK
    var havePrev = false
    for (idx in 0 until TunnelState.RINGS) {
        val r = order[idx]; val z = st.ringZ[r]
        val rad = (0.01f + z.pow(2.3f) * 1.15f) * maxR
        if (rad < 2f) continue
        val hue = if (r % 2 == 0) hueA else hueB
        val fade = (z * 1.6f).coerceIn(0f, 1f)
        val stag = if (r % 2 == 0) 0f else 0.5f
        val sh = st.ringShape[r]
        val dotBase = (0.7f + z * z * 8.5f) * u
        val webA = st.web * fade
        if (webA > 0.02f) st.path.reset()
        for (k in 0 until spk) {
            val a = (k + stag) * 6.2831853f / spk + st.ringRot[r] + z * 0.35f
            val wob = 1f + sh[k * 2] * 0.18f * z
            val px = cx + cos(a) * rad * wob; val py = cy + sin(a) * rad * wob * flat
            val lvl = sh[k * 2]
            val dr = dotBase * (0.55f + lvl * 0.9f) * (1f + st.bass * 0.5f)
            val dc = hsv(hue + lvl * 0.08f, 0.85f - lvl * 0.25f, 0.55f + 0.45f * lvl, 1f)
            drawCircle(dc.copy(alpha = 0.16f * fade), radius = dr * 2.3f, center = Offset(px, py))
            drawCircle(dc.copy(alpha = 0.45f * fade), radius = dr * 1.35f, center = Offset(px, py))
            drawCircle(Color.White.copy(alpha = (0.2f + 0.6f * lvl) * fade), radius = dr * 0.45f, center = Offset(px, py))
            if (webA > 0.02f) {
                if (k == 0) st.path.moveTo(px, py) else st.path.lineTo(px, py)
                if (havePrev) drawLine(hsv(hue + 0.05f, 0.7f, 1f, 0.5f * webA), Offset(st.prevX[k], st.prevY[k]), Offset(px, py), 1f * u.coerceAtMost(2f))
            }
            st.prevX[k] = px; st.prevY[k] = py
        }
        if (webA > 0.02f) { st.path.close(); drawPath(st.path, hsv(hue + 0.08f, 0.75f, 1f, 0.55f * webA), style = Stroke(width = (0.8f + z * 1.6f) * u.coerceAtMost(2f))) }
        havePrev = true
    }
    // радиальные искры
    for (i in 0 until TunnelState.STREAKS) {
        val z1 = st.stZ[i]; val z0 = (z1 - st.stL[i]).coerceAtLeast(0f)
        if (z1 <= 0.02f || z1 > 1.2f) continue
        val r1 = (0.01f + z1.pow(2.3f) * 1.15f) * maxR; val r0 = (0.01f + z0.pow(2.3f) * 1.15f) * maxR
        val ca = cos(st.stA[i]); val sa = sin(st.stA[i])
        val al = (z1 * 1.3f).coerceIn(0f, 1f) * (0.35f + 0.5f * st.treb)
        drawLine(hsv(hueA + 0.08f + st.stH[i] * 0.12f, 0.25f, 1f, al), Offset(cx + ca * r0, cy + sa * r0 * flat), Offset(cx + ca * r1, cy + sa * r1 * flat), strokeWidth = (0.6f + z1 * 1.2f) * u.coerceAtMost(2f))
    }
    // ядро: яркая точка и кольцо
    drawCircle(Color.White.copy(alpha = 0.85f), radius = coreR * 0.35f, center = Offset(cx, cy))
    drawCircle(hsv(hueA + 0.1f, 0.5f, 1f, 0.5f), radius = coreR * 0.8f, center = Offset(cx, cy), style = Stroke(width = 1.2f * u.coerceAtMost(2f)))
}

@Composable
fun TunnelView(ui: UiState, modifier: Modifier) {
    val h = ui.hud; val st = remember { TunnelState() }
    val spd = when (h.tunSpeed) { 0 -> 0.55f; 2 -> 1.75f; else -> 1.0f }
    LaunchedEffect(Unit) { snapshotFlow { ui.tick }.collect { st.step(h.spec, h.NB, spd, System.nanoTime()) } }
    Box(modifier.clipToBounds().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) { ui.tick; drawTunnel(st, h.tunMode) }
        Text("TUNNEL · Rabbit Hole", color = HPal.dim, fontSize = 9.sp, modifier = Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 2.dp))
    }
}

@Composable
fun HudFullscreenOverlay(ui: UiState) {
    val h = ui.hud; if (!h.full) return
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Box(Modifier.fillMaxSize().clipToBounds().background(Color.Black).focusRequester(fr).focusable()
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { h.full = false; true } else false }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { h.full = false }) }) {
        HudFullContent(ui, Modifier.fillMaxSize().clipToBounds())
        Btn("✕", false, Modifier.align(Alignment.TopEnd).padding(8.dp).width(44.dp).height(36.dp), Pal.red) { h.full = false }
    }
}
