package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.*

private val US = java.util.Locale.US

private data class S2Module(
    val name: String,
    val dspSlot: Int,
    val subMode: Int,
    val accent: Color,
    val paramIdx: IntArray,
    val paramLabels: List<String>
)

private val S2_MODULES = listOf(
    S2Module("Hyper", 2, 0, Color(0xFF5CE1E6), intArrayOf(22, 23, 25, 26), listOf("Rate", "Detune", "Center", "Mix")),
    S2Module("Dist", 0, -1, Color(0xFFFF8A4D), intArrayOf(1, 2, 3, 4, 5), listOf("Drive", "Type", "Tone", "Output", "Mix")),
    S2Module("Chorus", 2, 0, Color(0xFF7CD8FF), intArrayOf(22, 23, 24, 25, 26), listOf("Rate", "Depth", "Feedback", "Center", "Mix")),
    S2Module("Flanger", 2, 1, Color(0xFF6BA8FF), intArrayOf(22, 23, 24, 25, 26), listOf("Rate", "Depth", "Feedback", "Center", "Mix")),
    S2Module("Phaser", 2, 2, Color(0xFFA58BFF), intArrayOf(22, 23, 24, 25, 26), listOf("Rate", "Depth", "Feedback", "Center", "Mix")),
    S2Module("Comp", 1, 0, Color(0xFFFFC14D), intArrayOf(11, 12, 13, 14, 16), listOf("Ratio", "Release", "In", "Out", "Thresh")),
    S2Module("OTT", 1, 1, Color(0xFFFFD84D), intArrayOf(11, 12, 13, 14, 15, 16, 17, 18), listOf("Depth", "Time", "In", "Out", "Upward", "Downward", "Low gain", "High gain")),
    S2Module("Delay", 3, -1, Color(0xFF9CFF7C), intArrayOf(31, 32, 33, 34, 35), listOf("Time", "Feedback", "Tone", "PingPong", "Mix")),
    S2Module("Reverb", 4, -1, Color(0xFFB38CFF), intArrayOf(41, 42, 43, 44), listOf("Size", "Damp", "Width", "Mix")),
    S2Module("EQ", 5, -1, Color(0xFFFF6BC5), intArrayOf(51, 52, 53, 54, 55, 56), listOf("Low", "Mid", "Mid Freq", "Mid Q", "High", "Low Cut"))
)

private val DIST_TYPES = listOf("Tube", "Tape", "Fold", "Crush")
private val FX_LFO_SHAPES = listOf("Sine", "Tri", "Saw", "Square", "S&H")
private val FX_LFO_DIV = listOf("1/16", "1/8", "1/4", "1/2", "1 bar", "2 bars", "4 bars", "8 bars", "16 bars")
private val FX_SRC = listOf("Off", "LFO 1", "LFO 2", "Env")
private val FX_SRC_COL = listOf(Color.Gray, MOD_COLORS[0], MOD_COLORS[1], MOD_COLORS[2])

private val DSP_NAMES = listOf("Dist", "OTT", "Mod", "Delay", "Reverb", "EQ")
private val DSP_PARAMS = intArrayOf(5, 8, 6, 5, 4, 6)
private val DSP_PNAMES = listOf(
    listOf("Drive", "Type", "Tone", "Output", "Mix"),
    listOf("Depth", "Time", "In", "Out", "Upward", "Downward", "Low gain", "High gain"),
    listOf("Mode", "Rate", "Depth", "Feedback", "Center", "Mix"),
    listOf("Time", "Feedback", "Tone", "PingPong", "Mix"),
    listOf("Size", "Damp", "Width", "Mix"),
    listOf("Low", "Mid", "Mid Freq", "Mid Q", "High", "Low Cut")
)
private val DST_CODES: List<Int> = listOf(0) + (0 until 6).flatMap { m -> (0 until DSP_PARAMS[m]).map { 1 + m * 8 + it } }
private val DST_NAMES: List<String> = listOf("Off") + (0 until 6).flatMap { m -> (0 until DSP_PARAMS[m]).map { "${DSP_NAMES[m]}: ${DSP_PNAMES[m][it]}" } }

private fun pctTxt(v: Float) = String.format(US, "%.0f%%", v * 100f)
private fun pctEdit(v: Float, set: (Float) -> Unit) = NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) }
private fun lfoHz(v: Float) = 0.05f * 400f.pow(v.coerceIn(0f, 1f))
private fun envAtkMs(v: Float) = 1f * 200f.pow(v.coerceIn(0f, 1f))
private fun envRelMs(v: Float) = 20f * 75f.pow(v.coerceIn(0f, 1f))

@Composable
private fun Serum2Visualizer(modIdx: Int, m: S2Module, e: FloatArray, set: (Int, Float) -> Unit) {
    val dispBg = if (Pal.live) Color(0xFF23262B) else Color(0xFF0A0D12)
    val col = m.accent
    Row(Modifier.fillMaxWidth().height(94.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            Modifier.weight(2.3f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(dispBg)
                .border(1.dp, col.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                .pointerInput(modIdx) {
                    detectDragGestures { ch, _ ->
                        ch.consume()
                        val nx = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val ny = (1f - ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                        set(m.paramIdx[0], nx)
                        if (m.paramIdx.size > 1 && !(modIdx == 1 && m.paramIdx[1] == 2)) set(m.paramIdx[1], ny)
                        else if (m.paramIdx.size > 2) set(m.paramIdx[2], ny)
                    }
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height; val mid = h * 0.5f
                for (gx in 1..7) drawLine(Color.White.copy(alpha = 0.07f), Offset(w * gx / 8f, 0f), Offset(w * gx / 8f, h), 1f)
                for (gy in 1..3) drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, h * gy / 4f), Offset(w, h * gy / 4f), 1f)
                drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, mid), Offset(w, mid), 1f)
                val path = Path(); val fill = Path(); val n = 72
                when (modIdx) {
                    0 -> {
                        val det = 0.15f + e[23] * 0.85f; val spr = e[25]
                        for (v in -3..3) {
                            val vx = w * 0.5f + v * (w * 0.11f * (0.3f + spr * 0.7f))
                            val vh = h * (0.28f + (1f - abs(v) / 4f) * 0.45f * det)
                            drawLine(col.copy(alpha = if (v == 0) 1f else 0.65f), Offset(vx, mid - vh * 0.5f), Offset(vx, mid + vh * 0.5f), 3.dp.toPx())
                        }
                    }
                    1 -> {
                        val drv = 1f + e[1] * 11f; val mode = (e[2].coerceIn(0f, 0.999f) * 4f).toInt()
                        for (i in 0..n) {
                            val x = -1f + 2f * i / n
                            val yv = when (mode) {
                                0 -> tanh(x * drv); 1 -> (x * drv) / sqrt(1f + (x * drv).pow(2))
                                2 -> sin(x * drv * 1.6f); else -> ((x * drv).coerceIn(-1f, 1f) * 6f).roundToInt() / 6f
                            }
                            val px = i / n.toFloat() * w; val py = mid - yv * h * 0.38f
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        drawPath(path, col, style = Stroke(2.4.dp.toPx()))
                    }
                    2, 3, 4 -> {
                        val rate = 0.5f + e[22] * 5f; val depth = 0.15f + e[23] * 0.85f; val fb = e[24]
                        for (i in 0..n) {
                            val u = i / n.toFloat()
                            val yv = if (modIdx == 3) abs(sin(u * PI.toFloat() * (2f + rate))) * depth * 1.6f - 0.8f
                            else if (modIdx == 4) sin(u * 2f * PI.toFloat() * rate) * cos(u * 5f * PI.toFloat() + fb * 3f) * depth
                            else sin(u * 2f * PI.toFloat() * rate) * depth
                            val px = u * w; val py = mid - yv.coerceIn(-1f, 1f) * h * 0.38f
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        drawPath(path, col, style = Stroke(2.4.dp.toPx()))
                    }
                    5 -> {
                        val thr = 1f - e[16] * 0.7f; val ratio = 1f + e[11] * 11f
                        for (i in 0..n) {
                            val x = i / n.toFloat()
                            val yv = if (x <= thr) x else thr + (x - thr) / ratio
                            val px = x * w; val py = h - 6f - yv * (h - 22.dp.toPx())
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        drawPath(path, col, style = Stroke(2.4.dp.toPx()))
                        val tx = thr * w; val ty = h - 6f - thr * (h - 22.dp.toPx())
                        drawCircle(col, 4.5.dp.toPx(), Offset(tx, ty)); drawCircle(Color.White, 2.dp.toPx(), Offset(tx, ty))
                    }
                    6 -> {
                        val bw = w / 3f; val up = e[15]; val dn = e[16]; val lg = e[17]; val hg = e[18]
                        val bandBias = floatArrayOf((lg - 0.5f) * 10f, 0f, (hg - 0.5f) * 10f)
                        for (b in 0 until 3) {
                            val bx = bw * b + 12.dp.toPx(); val bww = bw - 24.dp.toPx()
                            drawRect(Color.White.copy(alpha = 0.07f), Offset(bx, 18.dp.toPx()), Size(bww, h - 24.dp.toPx()))
                            drawLine(Pal.red.copy(alpha = 0.7f), Offset(bx, mid - dn * h * 0.34f), Offset(bx + bww, mid - dn * h * 0.34f), 1.5.dp.toPx())
                            drawLine(Pal.green.copy(alpha = 0.7f), Offset(bx, mid + up * h * 0.34f), Offset(bx + bww, mid + up * h * 0.34f), 1.5.dp.toPx())
                            val g = (e[128 + b] + bandBias[b] * 0.3f).coerceIn(-24f, 24f)
                            val len = (h * 0.36f * abs(g) / 24f).coerceAtLeast(3.dp.toPx())
                            drawRect(if (g < 0f) Pal.red else Pal.green, Offset(bx + 4.dp.toPx(), if (g < 0f) mid else mid - len), Size(bww - 8.dp.toPx(), len))
                        }
                    }
                    7 -> {
                        val time = 0.1f + e[31] * 0.8f; val fb = 0.15f + e[32] * 0.85f; val pp = e[34] > 0.5f
                        var amp = 0.9f; var tPos = time * 0.2f
                        for (tap in 0 until 9) {
                            if (tPos > 0.96f) break
                            val tx = tPos * w; val th = amp * (h * 0.38f)
                            drawLine(col, Offset(tx, if (pp && tap % 2 == 1) mid else mid - th), Offset(tx, if (pp && tap % 2 == 1) mid + th else mid), 4.dp.toPx())
                            amp *= (0.25f + fb * 0.68f); tPos += time * 0.12f
                        }
                    }
                    8 -> {
                        val sz = 0.2f + e[41] * 0.8f; val dmp = e[42]
                        fill.moveTo(8f, h - 6f); path.moveTo(8f, h - 6f)
                        for (i in 0..n) {
                            val u = i / n.toFloat()
                            val env = exp(-u * (1.1f + (1f - sz) * 3.8f + dmp * 1.8f)) * (0.75f + 0.25f * sin(u * 42f))
                            val px = 8f + u * (w - 16f); val py = h - 6f - env * (h - 22.dp.toPx())
                            fill.lineTo(px, py); path.lineTo(px, py)
                        }
                        fill.lineTo(w - 8f, h - 6f); fill.close()
                        drawPath(fill, col.copy(alpha = 0.22f)); drawPath(path, col, style = Stroke(2.2.dp.toPx()))
                    }
                    else -> {
                        val lowG = (e[51] - 0.5f) * 24f; val midG = (e[52] - 0.5f) * 24f; val midF = e[53]; val highG = (e[55] - 0.5f) * 24f; val lc = e[56]
                        val nodeX = midF * w; val nodeY = mid - (midG / 18f) * (h * 0.38f)
                        drawCircle(col, 4.5.dp.toPx(), Offset(nodeX, nodeY))
                        drawCircle(Color.White, 2.dp.toPx(), Offset(nodeX, nodeY))
                        fill.moveTo(0f, mid)
                        for (i in 0..n) {
                            val u = i / n.toFloat()
                            val hp = if (u < lc * 0.35f) -24f * (1f - u / max(0.01f, lc * 0.35f)) else 0f
                            val ls = lowG * (1f / (1f + exp((u - 0.22f) * 14f)))
                            val bell = midG * exp(-((u - midF) / 0.14f).pow(2))
                            val hs = highG * (1f / (1f + exp(-(u - 0.72f) * 14f)))
                            val db = (hp + ls + bell + hs).coerceIn(-18f, 18f)
                            val px = u * w; val py = mid - (db / 18f) * (h * 0.38f)
                            fill.lineTo(px, py); if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        fill.lineTo(w, mid); fill.close()
                        drawPath(fill, col.copy(alpha = 0.22f)); drawPath(path, col, style = Stroke(2.4.dp.toPx()))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("${m.name.uppercase()}  ·  ${m.paramLabels[0]} ${(e[m.paramIdx[0]] * 100).roundToInt()}%", color = col, fontSize = 9.sp, maxLines = 1)
            }
        }
        Box(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(dispBg).border(1.dp, Pal.line, RoundedCornerShape(4.dp))
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height; val mid = h * 0.5f
                drawLine(Color.White.copy(alpha = 0.14f), Offset(0f, mid), Offset(w, mid), 1f)
                for (k in 0 until 2) {
                    val q = 70 + k * 6; val sh = e[q + 1].toInt().coerceIn(0, 4); val lv = e[132 + k]
                    val lp = Path()
                    for (s in 0..40) {
                        val u = s / 40f
                        val wv = when (sh) {
                            0 -> sin(u * 2f * PI.toFloat()); 1 -> 1f - 4f * abs(u - 0.5f); 2 -> 1f - 2f * u
                            3 -> if (u < 0.5f) 1f else -1f; else -> if (u < 0.25f) 0.8f else if (u < 0.5f) -0.5f else if (u < 0.75f) 0.4f else -0.9f
                        }
                        val px = u * w; val py = mid - wv * (h * 0.34f)
                        if (s == 0) lp.moveTo(px, py) else lp.lineTo(px, py)
                    }
                    drawPath(lp, FX_SRC_COL[k + 1].copy(alpha = 0.85f), style = Stroke(1.6.dp.toPx()))
                    drawCircle(FX_SRC_COL[k + 1], 3.5.dp.toPx(), Offset(w - 8f, mid - lv.coerceIn(-1f, 1f) * (h * 0.34f)))
                }
                drawRect(FX_SRC_COL[3], Offset(0f, h - 5.dp.toPx()), Size(w * e[131].coerceIn(0f, 1f), 5.dp.toPx()))
            }
            Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 5.dp, vertical = 2.dp)) {
                Text("LFO 1/2 · ENV", color = Color.White, fontSize = 8.sp, maxLines = 1)
            }
        }
    }
}

@Composable
fun FxRack(ui: UiState, e: FloatArray, set: (Int, Float) -> Unit, modifier: Modifier = Modifier) {
    var selMod by remember { mutableIntStateOf(6) }
    var fxBind by remember { mutableIntStateOf(0) }
    var soloMod by remember { mutableIntStateOf(-1) }
    val modEnabled = remember {
        mutableStateListOf<Boolean>().apply {
            S2_MODULES.forEach { m ->
                val dspOn = e[m.dspSlot * 10] > 0.5f
                val subOk = m.subMode < 0 || (e[21].coerceIn(0f, 0.999f) * 3f).toInt() == m.subMode
                add(dspOn && subOk)
            }
        }
    }
    val soloSaved = remember { BooleanArray(S2_MODULES.size) }
    fun syncDspFromModules() {
        for (slot in 0 until 6) {
            val activeIndices = S2_MODULES.indices.filter { idx ->
                S2_MODULES[idx].dspSlot == slot && (if (soloMod >= 0) idx == soloMod else modEnabled[idx])
            }
            set(slot * 10, if (activeIndices.isNotEmpty()) 1f else 0f)
            if (slot == 2 && activeIndices.isNotEmpty()) {
                val chosen = if (selMod in activeIndices) selMod else activeIndices.last()
                val sub = S2_MODULES[chosen].subMode
                if (sub >= 0) set(21, (sub + 0.5f) / 3f)
            }
        }
    }
    fun setFxModDepth(src: Int, dstCode: Int, depth: Float) {
        var row = (0 until 8).firstOrNull { e[100 + it * 3].toInt() == src && e[100 + it * 3 + 1].toInt() == dstCode } ?: -1
        if (abs(depth) < 0.01f) {
            if (row >= 0) { set(100 + row * 3, 0f); set(100 + row * 3 + 1, 0f); set(100 + row * 3 + 2, 0f) }
            return
        }
        if (row < 0) row = (0 until 8).firstOrNull { e[100 + it * 3].toInt() == 0 } ?: 0
        set(100 + row * 3, src.toFloat()); set(100 + row * 3 + 1, dstCode.toFloat()); set(100 + row * 3 + 2, depth.coerceIn(-1f, 1f))
    }
    val curMod = S2_MODULES[selMod]
    val dspSlot = curMod.dspSlot
    val col = curMod.accent
    val dspOrder = (0 until 6).sortedBy { e[60 + it] }
    val oi = dspOrder.indexOf(dspSlot)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val stripScroll = rememberScrollState()
        val stripScope = rememberCoroutineScope()
        Row(
            Modifier.fillMaxWidth()
                .mouseButtons(onWheel = { dy, _ ->
                    stripScope.launch { stripScroll.scrollTo((stripScroll.value + dy * 55f).roundToInt().coerceIn(0, stripScroll.maxValue)) }
                    true
                })
                .horizontalScroll(stripScroll),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            S2_MODULES.forEachIndexed { idx, m ->
                val active = if (soloMod >= 0) soloMod == idx else modEnabled[idx]
                val selected = selMod == idx
                Column(
                    Modifier.width(45.dp).background(if (selected) Pal.panel2 else Pal.bg, RoundedCornerShape(3.dp))
                        .border(1.dp, if (selected) m.accent else Pal.line, RoundedCornerShape(3.dp))
                        .clickable {
                            selMod = idx
                            if (soloMod >= 0) {
                                soloMod = idx
                            }
                            syncDspFromModules()
                        }.padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.size(11.dp).clip(CircleShape)
                            .background(if (active) m.accent else Pal.dim.copy(alpha = 0.35f))
                            .border(1.dp, if (active) Color.White.copy(alpha = 0.7f) else Pal.line, CircleShape)
                            .clickable {
                                if (soloMod >= 0) { soloMod = -1; for (k in S2_MODULES.indices) modEnabled[k] = soloSaved[k] }
                                modEnabled[idx] = !modEnabled[idx]
                                if (modEnabled[idx]) selMod = idx
                                syncDspFromModules()
                            }
                    )
                    Text(m.name, fontSize = 9.sp, color = if (selected || active) Pal.text else Pal.dim, maxLines = 1)
                }
            }
        }
        Serum2Visualizer(selMod, curMod, e, set)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            val isOn = if (soloMod >= 0) soloMod == selMod else modEnabled[selMod]
            Btn(if (isOn) "ON" else "OFF", isOn, Modifier.width(42.dp).height(24.dp), col) {
                if (soloMod >= 0) {
                    soloMod = -1
                    for (k in S2_MODULES.indices) modEnabled[k] = soloSaved[k]
                }
                modEnabled[selMod] = !modEnabled[selMod]
                syncDspFromModules()
            }
            val isSolo = soloMod == selMod
            Btn("SOLO", isSolo, Modifier.width(44.dp).height(24.dp), Pal.blue) {
                if (isSolo) {
                    soloMod = -1
                    for (k in S2_MODULES.indices) modEnabled[k] = soloSaved[k]
                } else {
                    if (soloMod < 0) for (k in S2_MODULES.indices) soloSaved[k] = modEnabled[k]
                    soloMod = selMod
                }
                syncDspFromModules()
            }
            Btn("◀", false, Modifier.width(28.dp).height(24.dp)) {
                if (oi > 0) { val o = dspOrder[oi - 1]; val a = e[60 + dspSlot]; set(60 + dspSlot, e[60 + o]); set(60 + o, a) }
            }
            Btn("▶", false, Modifier.width(28.dp).height(24.dp)) {
                if (oi < 5) { val o = dspOrder[oi + 1]; val a = e[60 + dspSlot]; set(60 + dspSlot, e[60 + o]); set(60 + o, a) }
            }
            Text("DSP ${oi + 1}/6", fontSize = 9.sp, color = Pal.dim)
            Spacer(Modifier.weight(1f))
            Knob("Mix", e[124], pctTxt(e[124]), Pal.yellow, { set(124, it) }, default = 1f, edit = pctEdit(e[124]) { set(124, it) }, knob = 38.dp)
            val od = (e[125] - 0.5f) * 24f
            Knob("Out", e[125], String.format(US, "%+.1f dB", od), Pal.yellow, { set(125, it) }, default = 0.5f, bipolar = true,
                edit = NumEdit(od, -12f, 12f, "dB", 1, 1f, 0.1f) { v -> set(125, v / 24f + 0.5f) }, knob = 38.dp)
        }
        if (selMod == 1) Chooser(DIST_TYPES, (e[2].coerceIn(0f, 0.999f) * 4f).toInt(), { set(2, (it + 0.5f) / 4f) }, Modifier.fillMaxWidth())
        val mods = (0 until 8).map { s -> Triple(e[100 + s * 3].toInt(), e[101 + s * 3].toInt(), e[102 + s * 3]) }
        val shownIndices = curMod.paramIdx.indices.filter { !(selMod == 1 && curMod.paramIdx[it] == 2) }
        for (chunk in shownIndices.chunked(4)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (k in chunk) {
                    val id = curMod.paramIdx[k]; val label = curMod.paramLabels[k]; val v = e[id]; val sFn = { x: Float -> set(id, x) }
                    val localSlot = (id - dspSlot * 10 - 1).coerceIn(0, 7)
                    val code = 1 + dspSlot * 8 + localSlot
                    val arcs = mods.filter { it.first in 1..3 && it.second == code }.map { FX_SRC_COL[it.first] to it.third }
                    val bDepth = if (fxBind in 1..3) (mods.firstOrNull { it.first == fxBind && it.second == code }?.third ?: 0f) else 0f
                    val txt = if (id == 22) String.format(US, "%.2f Hz", lfoHz(v)) else pctTxt(v)
                    Knob(label, v, txt, col, sFn, edit = pctEdit(v, sFn), mods = arcs,
                        bindColor = if (fxBind in 1..3) FX_SRC_COL[fxBind] else null, bindDepth = bDepth,
                        onBind = { d -> setFxModDepth(fxBind, code, d) }, knob = 42.dp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("MODULATORS", fontSize = 9.sp, color = Pal.dim)
            for (srcIdx in 1..3) {
                Btn("${FX_SRC[srcIdx]} →", fxBind == srcIdx, Modifier.width(58.dp).height(20.dp), FX_SRC_COL[srcIdx]) {
                    fxBind = if (fxBind == srcIdx) 0 else srcIdx
                }
            }
        }
        for (k in 0 until 2) {
            val q = 70 + k * 6; val sync = e[q + 2] > 0.5f; val lv = e[132 + k]
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(FX_SRC_COL[k + 1], CircleShape))
                Chooser(FX_LFO_SHAPES, e[q + 1].toInt().coerceIn(0, 4), { set(q + 1, it.toFloat()) }, Modifier.width(74.dp))
                Btn("Sync", sync, Modifier.width(44.dp).height(24.dp), Pal.green) { set(q + 2, if (sync) 0f else 1f) }
                if (sync) Chooser(FX_LFO_DIV, e[q + 3].toInt().coerceIn(0, 8), { set(q + 3, it.toFloat()) }, Modifier.weight(1f))
                else Knob("Rate", e[q], String.format(US, "%.2f Hz", lfoHz(e[q])), FX_SRC_COL[k + 1], { set(q, it) }, default = 0.4f,
                    edit = NumEdit(lfoHz(e[q]), 0.05f, 20f, "Hz", 2, 0.5f, 0.05f) { x -> set(q, (ln(x / 0.05f) / ln(400f)).coerceIn(0f, 1f)) }, knob = 34.dp)
                Canvas(Modifier.width(34.dp).height(10.dp).background(Pal.bg)) {
                    val c = (lv.coerceIn(-1f, 1f) * 0.5f + 0.5f) * size.width
                    drawRect(FX_SRC_COL[k + 1], Offset(c - 2f, 0f), Size(4f, size.height))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(FX_SRC_COL[3], CircleShape))
            Knob("Attack", e[90], String.format(US, "%.0f ms", envAtkMs(e[90])), FX_SRC_COL[3], { set(90, it) }, default = 0.2f,
                edit = NumEdit(envAtkMs(e[90]), 1f, 200f, "ms", 0, 10f, 1f) { x -> set(90, (ln(x / 1f) / ln(200f)).coerceIn(0f, 1f)) }, knob = 34.dp)
            Knob("Release", e[91], String.format(US, "%.0f ms", envRelMs(e[91])), FX_SRC_COL[3], { set(91, it) }, default = 0.4f,
                edit = NumEdit(envRelMs(e[91]), 20f, 1500f, "ms", 0, 50f, 5f) { x -> set(91, (ln(x / 20f) / ln(75f)).coerceIn(0f, 1f)) }, knob = 34.dp)
            Knob("Gain", e[92], pctTxt(e[92]), FX_SRC_COL[3], { set(92, it) }, default = 0.5f, edit = pctEdit(e[92]) { set(92, it) }, knob = 34.dp)
            Canvas(Modifier.weight(1f).height(10.dp).background(Pal.bg)) {
                drawRect(FX_SRC_COL[3], Offset(0f, 0f), Size(size.width * e[131].coerceIn(0f, 1f), size.height))
            }
        }
        Text(L("Матрица (8 строк): источник → параметр", "Matrix (8 rows): source → parameter"), fontSize = 9.sp, color = Pal.dim)
        for (s in 0 until 8) {
            val b = 100 + s * 3; val src = e[b].toInt().coerceIn(0, 3); val dstI = DST_CODES.indexOf(e[b + 1].toInt()).coerceAtLeast(0); val amt = e[b + 2]
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(FX_SRC_COL[src], CircleShape))
                Chooser(FX_SRC, src, { set(b, it.toFloat()) }, Modifier.width(64.dp))
                Chooser(DST_NAMES, dstI, { set(b + 1, DST_CODES[it].toFloat()) }, Modifier.weight(1f))
                Box(Modifier.width(46.dp).height(24.dp).background(Pal.btn, RoundedCornerShape(3.dp)).clickable { mxEdit = s }, contentAlignment = Alignment.Center) {
                    Text(String.format(US, "%+.0f%%", amt * 100f), fontSize = 10.sp, color = if (amt == 0f) Pal.dim else Pal.text)
                }
            }
        }
        val ms = mxEdit
        if (ms != null) {
            val b = 100 + ms * 3
            NumEditDialog(L("Глубина строки ${ms + 1}", "Row ${ms + 1} depth"), NumEdit(e[b + 2] * 100f, -100f, 100f, "%", 0, 10f, 1f, listOf("0" to { 0f }, "+50" to { 50f }, "−50" to { -50f }, "±100" to { -it })) { v -> set(b + 2, v / 100f) }) { mxEdit = null }
        }
    }
}
private var mxEdit by mutableStateOf<Int?>(null)

@Composable
fun MultiFxPanel(ui: UiState, t: TrackUi, slot: Int) {
    val buf = remember(t.id, slot) { FloatArray(136) }
    ui.tick; Native.fxExt(t.id, slot, buf)
    FxRack(ui, buf.copyOf(), { i, v -> ui.setFxExt(t, slot, i, v) })
}

@Composable
fun WtFxTab(ui: UiState, t: TrackUi) {
    val big = remember(t.id) { FloatArray(Wt.N) }
    ui.tick; Native.instExt(t.id, big)
    val e = FloatArray(136) { big[Wt.FXR + it] }
    FxRack(ui, e, { i, v -> ui.setExt(t, Wt.FXR + i, v) })
}

/** MSEG: до 8 точек для LFO Wavetable (тянуть точку X/Y, тап — добавить, двойной тап — удалить). */
@Composable
fun MsegEditor(ui: UiState, t: TrackUi, k: Int) {
    val base = Wt.MSEG + k * 25
    val cur by rememberUpdatedState(t); val u by rememberUpdatedState(ui)
    fun readPts(tt: TrackUi): MutableList<FloatArray> {
        val n = tt.wtX[base].toInt().coerceIn(2, 8)
        return MutableList(n) { i -> floatArrayOf(tt.wtX[base + 1 + i * 3], tt.wtX[base + 2 + i * 3], tt.wtX[base + 3 + i * 3]) }
    }
    fun writeAll(p: List<FloatArray>) {
        u.setExt(cur, base, p.size.toFloat())
        for (i in p.indices) for (j in 0 until 3) u.setExt(cur, base + 1 + i * 3 + j, p[i][j])
    }
    fun curve(p: FloatArray, q: FloatArray, uu: Float): Float {
        val w = if (p[2] == 0f) uu else uu.pow(4f.pow(p[2]))
        return p[1] + (q[1] - p[1]) * w
    }
    var drag by remember(k) { mutableStateOf<Int?>(null) }
    Canvas(
        Modifier.fillMaxWidth().height(110.dp).background(Pal.bg, RoundedCornerShape(3.dp))
            .pointerInput(k) {
                detectDragGestures(
                    onDragStart = { o ->
                        val pts = readPts(cur)
                        val idx = pts.indices.minByOrNull { abs(pts[it][0] * size.width - o.x) + abs((1f - pts[it][1]) * size.height - o.y) }
                        if (idx != null && abs(pts[idx][0] * size.width - o.x) < 28f) drag = idx
                        else if (pts.size < 8) {
                            val nx = (o.x / size.width).coerceIn(0.01f, 0.99f)
                            val ny = (1f - o.y / size.height).coerceIn(0f, 1f)
                            pts.add(floatArrayOf(nx, ny, 0f)); pts.sortBy { it[0] }
                            writeAll(pts); drag = pts.indexOfFirst { abs(it[0] - nx) < 1e-4f }
                        }
                    },
                    onDragEnd = { drag = null },
                    onDragCancel = { drag = null }
                ) { ch, _ ->
                    ch.consume()
                    val idx = drag ?: return@detectDragGestures
                    val pts = readPts(cur); if (idx !in pts.indices) return@detectDragGestures
                    val lo = if (idx == 0) 0f else pts[idx - 1][0] + 0.01f
                    val hi = if (idx == pts.lastIndex) 1f else pts[idx + 1][0] - 0.01f
                    pts[idx][0] = if (idx == 0) 0f else if (idx == pts.lastIndex) 1f else (ch.position.x / size.width).coerceIn(lo, hi)
                    pts[idx][1] = (1f - ch.position.y / size.height).coerceIn(0f, 1f)
                    writeAll(pts)
                }
            }
    ) {
        val w = size.width; val h = size.height; val pts = readPts(cur)
        drawLine(Pal.panel2, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
        val path = Path()
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]; val b = pts[i + 1]
            for (s in 0..16) {
                val uu = s / 16f
                val x = (a[0] + (b[0] - a[0]) * uu) * w
                val y = (1f - curve(a, b, uu)) * h
                if (i == 0 && s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
        drawPath(path, Pal.green, style = Stroke(2.dp.toPx()))
        for (p in pts) drawCircle(Pal.orange, 4.dp.toPx(), Offset(p[0] * w, (1f - p[1]) * h))
    }
}
