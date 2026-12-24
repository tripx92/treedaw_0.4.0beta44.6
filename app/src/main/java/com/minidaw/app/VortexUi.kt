package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private val VX_CYAN = Color(0xFF38E8FF)
private val VX_BLUE = Color(0xFF4A9EFF)
private val VX_MODES = listOf("Classic", "FM", "Sync", "Fold")
private val VX_FLT_TYPES = listOf("Perfecto", "Infecto", "Scorpio")

private fun vxText(i: Int, v: Float): String {
    val us = java.util.Locale.US
    return when (i) {
        0, 2 -> {
            val hz = 28f * (18500f / 28f).pow(v.coerceIn(0f, 1f))
            if (hz >= 1000f) String.format(us, "%.2fk", hz / 1000f) else String.format(us, "%.0f Hz", hz)
        }
        10, 11, 13 -> {
            val ms = 1f * 3500f.pow(v.coerceIn(0f, 1f))
            if (ms >= 1000f) String.format(us, "%.2f s", ms / 1000f) else String.format(us, "%.0f ms", ms)
        }
        15 -> faderDb(v) + " dB"
        else -> String.format(us, "%.0f %%", v * 100f)
    }
}

@Composable
private fun VortexSpectrumView(ext: FloatArray, modifier: Modifier = Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(3.dp)).background(Color(0xFF0C1016)).border(1.dp, Pal.line, RoundedCornerShape(3.dp))) {
        val w = size.width; val h = size.height
        val bw = w / 64f
        val path = Path()
        for (k in 0 until 64) {
            val amp = ext[100 + k].coerceIn(0f, 1f)
            val bh = amp * (h - 4f)
            val x = k * bw
            if (bh > 0.5f) {
                drawRect(VX_BLUE.copy(alpha = 0.28f), Offset(x, h - bh), Size(max(1f, bw - 0.5f), bh))
            }
            val py = h - 2f - bh
            if (k == 0) path.moveTo(x + bw * 0.5f, py) else path.lineTo(x + bw * 0.5f, py)
        }
        drawPath(path, VX_CYAN, style = Stroke(1.4.dp.toPx()))
    }
}

@Composable
private fun VortexOscSection(ui: UiState, t: TrackUi, oscIdx: Int, ext: FloatArray, compact: Boolean) {
    val b = oscIdx * 12
    val isOn = ext[b + 0] > 0.5f
    val mode = (ext[b + 1] * 3.5f).toInt().coerceIn(0, 3)
    val uni = 1 + (ext[b + 2] * 8f).roundToInt().coerceIn(0, 8)
    val det = ext[b + 3].coerceIn(0f, 1f)
    val wide = ext[b + 4].coerceIn(0f, 1f)
    val ctrlA = ext[b + 5].coerceIn(0f, 1f)
    val ctrlB = ext[b + 6].coerceIn(0f, 1f)
    val oct = ((ext[b + 7] - 0.5f) * 4f).roundToInt().coerceIn(-2, 2)
    val semi = ((ext[b + 8] - 0.5f) * 24f).roundToInt().coerceIn(-12, 12)
    val lvl = ext[b + 11].coerceIn(0f, 1f)

    val lblA = when (mode) { 0 -> "Saw/Sq"; 1 -> "FM Amt"; 2 -> "Sync"; else -> "Fold" }
    val lblB = when (mode) { 0 -> "PWM"; 1 -> "Ratio"; 2 -> "Shape"; else -> "Sub" }

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161A22), RoundedCornerShape(3.dp))
            .border(1.dp, if (isOn) VX_BLUE.copy(alpha = 0.45f) else Pal.line, RoundedCornerShape(3.dp)).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                Modifier.size(13.dp).clip(CircleShape)
                    .background(if (isOn) VX_CYAN else Pal.btn)
                    .border(1.dp, Pal.line, CircleShape)
                    .clickable { ui.setExt(t, b + 0, if (isOn) 0f else 1f) }
            )
            Text("OSC ${oscIdx + 1}", color = if (isOn) Color.White else Pal.dim, fontSize = 10.sp)
            VX_MODES.forEachIndexed { idx, mName ->
                Btn(mName, mode == idx, Modifier.width(44.dp).height(19.dp), VX_BLUE) { ui.setExt(t, b + 1, idx / 3f) }
            }
            Spacer(Modifier.weight(1f))
            // Выбор количества голосов унисона 1..9
            Btn("-", false, Modifier.width(18.dp).height(19.dp), Pal.dim) {
                ui.setExt(t, b + 2, ((max(1, uni - 1) - 1) / 8f))
            }
            Text("${uni}v", color = VX_CYAN, fontSize = 9.sp)
            Btn("+", false, Modifier.width(18.dp).height(19.dp), Pal.dim) {
                ui.setExt(t, b + 2, ((min(9, uni + 1) - 1) / 8f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            val kSz = if (compact) 34.dp else 38.dp
            Knob("Detune", det, "${(det * 100).roundToInt()}%", VX_CYAN, { ui.setExt(t, b + 3, it) }, knob = kSz)
            Knob("Wide", wide, "${(wide * 100).roundToInt()}%", VX_CYAN, { ui.setExt(t, b + 4, it) }, knob = kSz)
            Knob(lblA, ctrlA, "${(ctrlA * 100).roundToInt()}%", VX_BLUE, { ui.setExt(t, b + 5, it) }, knob = kSz)
            Knob(lblB, ctrlB, "${(ctrlB * 100).roundToInt()}%", VX_BLUE, { ui.setExt(t, b + 6, it) }, knob = kSz)
            Knob("Oct", ext[b + 7], "${if (oct > 0) "+" else ""}$oct", Pal.orange, { ui.setExt(t, b + 7, it) }, default = 0.5f, knob = kSz)
            Knob("Semi", ext[b + 8], "${if (semi > 0) "+" else ""}$semi", Pal.orange, { ui.setExt(t, b + 8, it) }, default = 0.5f, knob = kSz)
            Knob("Level", lvl, "${(lvl * 100).roundToInt()}%", Pal.green, { ui.setExt(t, b + 11, it) }, knob = kSz)
        }
    }
}
@Composable
internal fun VortexPanel(ui: UiState, t: TrackUi, bindCol: Color?) {
    val c = t.cfg
    val ext = remember(t.id) { FloatArray(640) }
    ui.tick
    Native.instExt(t.id, ext)
    var selOsc by remember(t.id) { mutableIntStateOf(0) }
    var subTab by remember(t.id) { mutableIntStateOf(0) } // 0 = Filters & X-Comp, 1 = Amp Env & LFO
    val voices = ext[164].toInt()
    val f1Type = (ext[49] * 2.5f).toInt().coerceIn(0, 2)
    val parallel = ext[48] > 0.5f

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Верхняя полоса: переключатели OSC 1..4 + живой анализатор спектра + индикатор голосов
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (o in 0 until 4) {
                val oOn = ext[o * 12] > 0.5f
                Btn("OSC ${o + 1}", selOsc == o, Modifier.width(50.dp).height(21.dp), if (oOn) VX_CYAN else Pal.dim) { selOsc = o }
            }
            VortexSpectrumView(ext, Modifier.weight(1f).height(21.dp))
            Text("V:$voices", color = if (voices > 0) VX_CYAN else Pal.dim, fontSize = 9.sp)
        }

        // Активный осциллятор
        VortexOscSection(ui, t, selOsc, ext, compact = true)

        // Переключатель нижней секции: Фильтры + X-Comp / Огибающая + LFO
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn("Filter & X-Comp", subTab == 0, Modifier.width(92.dp).height(19.dp), VX_BLUE) { subTab = 0 }
            Btn("Env & LFO", subTab == 1, Modifier.width(74.dp).height(19.dp), Pal.orange) { subTab = 1 }
            Spacer(Modifier.weight(1f))
            Btn(if (parallel) "Parallel" else "Serial", parallel, Modifier.width(54.dp).height(19.dp), VX_CYAN) {
                ui.setExt(t, 48, if (parallel) 0f else 1f)
            }
            Btn(VX_FLT_TYPES[f1Type], true, Modifier.width(62.dp).height(19.dp), Pal.orange) {
                ui.setExt(t, 49, ((f1Type + 1) % 3) / 2f)
            }
        }

        if (subTab == 0) {
            Row(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (i in listOf(0, 1, 2, 3, 4, 8, 9, 15)) {
                    val v = c[25 + i]
                    val lbl = listOf("Cut 1", "Res 1", "Cut 2", "Res 2", "Env>C", "", "", "", "X-Comp", "Warm", "", "", "", "", "", "Vol")[i]
                    Knob(lbl, v, vxText(i, v), if (i == 8) VX_CYAN else Pal.orange, { ui.setInst(t, i, it) },
                        default = if (i == 0 || i == 2) 0.82f else if (i == 15) 0.82f else 0f,
                        mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol,
                        bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 34.dp)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (i in listOf(10, 11, 12, 13, 5, 6, 7, 14)) {
                    val v = c[25 + i]
                    val lbl = listOf("", "", "", "", "", "Det 1", "Det 2", "FM Amt", "", "", "Attack", "Decay", "Sustain", "Release", "LFO", "")[i]
                    Knob(lbl, v, vxText(i, v), Pal.orange, { ui.setInst(t, i, it) },
                        default = if (i == 12) 0.72f else 0f,
                        mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol,
                        bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 34.dp)
                }
            }
        }
    }
}

@Composable
internal fun VortexFull(ui: UiState, t: TrackUi, onClose: () -> Unit) {
    val c = t.cfg
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    val ext = remember(t.id) { FloatArray(640) }
    ui.tick
    Native.instExt(t.id, ext)
    val f1Type = (ext[49] * 2.5f).toInt().coerceIn(0, 2)
    val f2Type = (ext[53] * 2.5f).toInt().coerceIn(0, 2)
    val parallel = ext[48] > 0.5f

    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = wideDialogProperties(dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.92f).background(Pal.panel, RoundedCornerShape(6.dp))
                .border(1.dp, VX_CYAN, RoundedCornerShape(6.dp)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("VORTEX 4 · ${t.name}", color = VX_CYAN, fontSize = 14.sp)
                VortexSpectrumView(ext, Modifier.weight(1f).height(28.dp))
                Btn(L("Закрыть", "Close"), false, Modifier.width(76.dp).height(26.dp), Pal.orange, onClick = onClose)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Сетка 2x2 всех 4 осцилляторов одновременно
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) { VortexOscSection(ui, t, 0, ext, compact = false) }
                    Box(Modifier.weight(1f)) { VortexOscSection(ui, t, 1, ext, compact = false) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) { VortexOscSection(ui, t, 2, ext, compact = false) }
                    Box(Modifier.weight(1f)) { VortexOscSection(ui, t, 3, ext, compact = false) }
                }
                // Сдвоенный фильтр + X-Comp + Огибающая
                Row(Modifier.fillMaxWidth().background(Color(0xFF161A22), RoundedCornerShape(4.dp)).border(1.dp, Pal.line, RoundedCornerShape(4.dp)).padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Btn(if (parallel) "Parallel" else "Serial", parallel, Modifier.width(68.dp).height(20.dp), VX_CYAN) { ui.setExt(t, 48, if (parallel) 0f else 1f) }
                        Btn("F1: ${VX_FLT_TYPES[f1Type]}", true, Modifier.width(82.dp).height(20.dp), Pal.orange) { ui.setExt(t, 49, ((f1Type + 1) % 3) / 2f) }
                        Btn("F2: ${VX_FLT_TYPES[f2Type]}", true, Modifier.width(82.dp).height(20.dp), VX_BLUE) { ui.setExt(t, 53, ((f2Type + 1) % 3) / 2f) }
                    }
                    for (i in listOf(0, 1, 2, 3, 4, 8, 9, 10, 11, 12, 13, 15)) {
                        val v = c[25 + i]
                        val lbl = Names.instParams[11][i]
                        Knob(lbl, v, vxText(i, v), if (i == 8) VX_CYAN else Pal.orange, { ui.setInst(t, i, it) },
                            mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol,
                            bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 38.dp)
                    }
                }
            }
        }
    }
}

