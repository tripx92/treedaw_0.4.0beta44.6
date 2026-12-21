package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// Панель «MIDI Tools» пианоролла: генераторы (Rhythm / Seed / Euclid) и трансформации (Arp / Strum / Humanize / Connect / Ornament / Split),
// плюс глобальный Swing/Groove. Ядро — MidiTools.h (Native.midiTool); каждое применение — одна запись в истории Undo (commit() пианоролла).
object MT {
    const val RHYTHM = 1; const val SEED = 2; const val EUCLID = 3; const val ARP = 10; const val STRUM = 11
    const val HUMAN = 12; const val CONNECT = 13; const val ORN = 14; const val SPLIT = 15; const val GROOVE = 16
    val steps = floatArrayOf(1f, 0.5f, 0.25f, 0.125f, 0.0625f)
    val stepNames = listOf("1/4", "1/8", "1/16", "1/32", "1/64")
    val grooves = listOf("Straight", "Swing 8th", "Swing 16th", "Shuffle", "Laid Back", "Push", "Tight Hats", "Drunk")
}

@Composable
private fun PK(label: String, v: Float, lo: Float, hi: Float, unit: String, dec: Int, color: Color, def: Float, onSet: (Float) -> Unit) {
    val span = hi - lo
    Knob(label, ((v - lo) / span).coerceIn(0f, 1f), String.format(java.util.Locale.US, "%.${dec}f$unit", v), color,
        { onSet(if (dec == 0) (lo + it * span).roundToInt().toFloat() else lo + it * span) }, default = (def - lo) / span, knob = 34.dp)
}

/** run(op, prm, generator, add): применить инструмент. Для генераторов add=true дописывает к существующим нотам, иначе заменяет. */
@Composable
fun MidiToolsPanel(ui: UiState, hasSel: Boolean, run: (Int, FloatArray, Boolean, Boolean) -> Unit) {
    val names = listOf(L("Ритм", "Rhythm"), L("Мелодия", "Seed"), "Euclid", "Arp", "Strum", "Humanize", "Connect", L("Орнамент", "Ornament"), L("Нарезка", "Split"))
    val ops = intArrayOf(MT.RHYTHM, MT.SEED, MT.EUCLID, MT.ARP, MT.STRUM, MT.HUMAN, MT.CONNECT, MT.ORN, MT.SPLIT)
    var tool by remember { mutableIntStateOf(0) }
    var add by remember { mutableStateOf(false) }
    val v = remember { mutableStateMapOf<String, Float>() }
    fun g(k: String, d: Float) = v[k] ?: d
    val gen = tool <= 2
    fun prm(): FloatArray = when (tool) {
        0 -> floatArrayOf(MT.steps[g("st", 2f).toInt()], g("dens", 0.6f), g("seed", 1f), g("pitch", 36f), g("vel", 100f))
        1 -> floatArrayOf(MT.steps[g("st", 1f).toInt()], g("dens", 0.8f), g("seed", 1f), g("pitch", 60f), g("vel", 100f), g("leap", 3f))
        2 -> floatArrayOf(g("steps", 16f), g("pulses", 5f), g("rot", 0f), MT.steps[g("st", 2f).toInt()], g("pitch", 36f), g("vel", 100f))
        3 -> floatArrayOf(g("mode", 0f), MT.steps[g("st", 2f).toInt()], g("gate", 0.8f), g("seed", 1f), g("oct", 1f))
        4 -> floatArrayOf(g("off", 0.06f), g("dir", 0f))
        5 -> floatArrayOf(g("time", 0.03f), g("hvel", 0.2f), g("hlen", 0.15f), g("pp", 0f), g("seed", 1f))
        6 -> floatArrayOf(g("gap", 0f))
        7 -> floatArrayOf(g("orn", 0f))
        else -> floatArrayOf(g("n", 2f))
    }
    val sw = ui.project[53].coerceIn(50f, 75f); val gi = ui.project[54].toInt().coerceIn(0, 7); val ga = ui.project[55].coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().background(Pal.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("MIDI Tools", fontSize = 10.sp, color = Pal.orange)
        Chooser(names, tool, { tool = it }, Modifier.width(96.dp))
        when (tool) {
            0, 1 -> {
                Chooser(MT.stepNames, g("st", if (tool == 0) 2f else 1f).toInt(), { v["st"] = it.toFloat() }, Modifier.width(54.dp))
                PK(L("Плотн.", "Density"), g("dens", if (tool == 0) 0.6f else 0.8f), 0f, 1f, "", 2, Pal.orange, 0.6f) { v["dens"] = it }
                PK("Seed", g("seed", 1f), 1f, 99f, "", 0, Pal.blue, 1f) { v["seed"] = it }
                PK(if (tool == 0) "Pitch" else L("Центр", "Center"), g("pitch", if (tool == 0) 36f else 60f), 24f, 96f, "", 0, Pal.green, if (tool == 0) 36f else 60f) { v["pitch"] = it }
                PK("Vel", g("vel", 100f), 20f, 127f, "", 0, Pal.yellow, 100f) { v["vel"] = it }
                if (tool == 1) PK(L("Скачок", "Leap"), g("leap", 3f), 1f, 7f, "", 0, Pal.green, 3f) { v["leap"] = it }
            }
            2 -> {
                PK("Steps", g("steps", 16f), 2f, 32f, "", 0, Pal.orange, 16f) { v["steps"] = it }
                PK("Pulses", g("pulses", 5f), 0f, 32f, "", 0, Pal.orange, 5f) { v["pulses"] = it }
                PK("Rotate", g("rot", 0f), 0f, 31f, "", 0, Pal.blue, 0f) { v["rot"] = it }
                Chooser(MT.stepNames, g("st", 2f).toInt(), { v["st"] = it.toFloat() }, Modifier.width(54.dp))
                PK("Pitch", g("pitch", 36f), 24f, 96f, "", 0, Pal.green, 36f) { v["pitch"] = it }
                PK("Vel", g("vel", 100f), 20f, 127f, "", 0, Pal.yellow, 100f) { v["vel"] = it }
            }
            3 -> {
                Chooser(listOf("Up", "Down", "Up-Down", "Random"), g("mode", 0f).toInt(), { v["mode"] = it.toFloat() }, Modifier.width(86.dp))
                Chooser(MT.stepNames, g("st", 2f).toInt(), { v["st"] = it.toFloat() }, Modifier.width(54.dp))
                PK("Gate", g("gate", 0.8f), 0.1f, 1f, "", 2, Pal.orange, 0.8f) { v["gate"] = it }
                PK(L("Октавы", "Octaves"), g("oct", 1f), 1f, 3f, "", 0, Pal.green, 1f) { v["oct"] = it }
                PK("Seed", g("seed", 1f), 1f, 99f, "", 0, Pal.blue, 1f) { v["seed"] = it }
            }
            4 -> {
                PK(L("Сдвиг", "Offset"), g("off", 0.06f), 0f, 0.5f, " b", 3, Pal.orange, 0.06f) { v["off"] = it }
                Chooser(listOf("Up", "Down"), g("dir", 0f).toInt(), { v["dir"] = it.toFloat() }, Modifier.width(64.dp))
            }
            5 -> {
                PK(L("Время", "Time"), g("time", 0.03f), 0f, 0.25f, " b", 3, Pal.orange, 0.03f) { v["time"] = it }
                PK("Vel", g("hvel", 0.2f), 0f, 1f, "", 2, Pal.yellow, 0.2f) { v["hvel"] = it }
                PK(L("Длина", "Length"), g("hlen", 0.15f), 0f, 0.9f, "", 2, Pal.green, 0.15f) { v["hlen"] = it }
                PK(L("Высота", "Pitch"), g("pp", 0f), 0f, 1f, "", 2, Pal.blue, 0f) { v["pp"] = it }
                PK("Seed", g("seed", 1f), 1f, 99f, "", 0, Pal.blue, 1f) { v["seed"] = it }
            }
            6 -> PK("Gap", g("gap", 0f), 0f, 0.25f, " b", 3, Pal.orange, 0f) { v["gap"] = it }
            7 -> Chooser(listOf(L("Форшлаг", "Flam"), "Mordent", L("Группетто", "Turn")), g("orn", 0f).toInt(), { v["orn"] = it.toFloat() }, Modifier.width(96.dp))
            else -> PK(L("Частей", "Pieces"), g("n", 2f), 2f, 16f, "", 0, Pal.orange, 2f) { v["n"] = it }
        }
        if (gen) Btn(if (add) "ADD" else "REPLACE", add, Modifier.width(66.dp).height(28.dp), Pal.green) { add = !add }
        Btn("RUN", false, Modifier.width(44.dp).height(28.dp), Pal.orange) { run(ops[tool], prm(), gen, add) }
        if (tool == 0 || tool == 1 || tool == 3 || tool == 5) Btn("ROLL", false, Modifier.width(46.dp).height(28.dp), Pal.blue) { v["seed"] = (1 + (Math.random() * 98).toInt()).toFloat(); run(ops[tool], prm(), gen, add) }
        if (!gen) Text(if (hasSel) L("к выделенным", "to selection") else L("ко всем нотам", "to all notes"), fontSize = 9.sp, color = Pal.dim)
        Spacer(Modifier.width(10.dp))
        Text("Swing / Groove", fontSize = 10.sp, color = Pal.orange)
        PK("Swing", sw, 50f, 75f, "%", 0, Pal.orange, 50f) { ui.setMaster(9, it) }
        Chooser(MT.grooves, gi, { ui.setMaster(10, it.toFloat()) }, Modifier.width(100.dp))
        PK(L("Сила", "Amount"), ga, 0f, 1f, "", 2, Pal.blue, 0f) { ui.setMaster(11, it) }
        Btn("COMMIT", false, Modifier.width(60.dp).height(28.dp), Pal.green) {
            run(MT.GROOVE, floatArrayOf(sw, gi.toFloat(), ga), false, false); ui.setMaster(9, 50f); ui.setMaster(11, 0f)
        }
    }
}
