@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

// Карточка эффекта 22 «Vocal Strip». Ядро - VocalStrip.h; индексы ext совпадают с enum vs::Ext.
// Пресеты (T-Pain Trap, Clear Rap, Intimate Pop) - наборы значений ext; Input Trim пресетом не меняется.

private object VX {
    const val TRIM = 0; const val HPF_HZ = 2; const val HPF_ON = 3
    const val PITCH_ON = 4; const val ROOT = 5; const val SCALE = 6; const val PMODE = 7; const val RETUNE = 8; const val PAMT = 9
    const val COMP_ON = 10; const val VOICE = 11; const val CHAR = 12; const val DAMT = 13; const val ATT = 14; const val REL = 15; const val MAKEUP = 16
    const val DEESS = 17; const val DEESS_HZ = 18; const val TONE_ON = 19; const val PROFILE = 20; const val BODY = 21; const val FOCUS = 22; const val AIR = 23; const val RAP = 24
    const val SMOOTH = 25; const val SMOOTH_AMT = 26; const val EXC = 27; const val EXC_HZ = 28; const val TUBE = 29; const val MOD = 30; const val MOD_AMT = 31
    const val DLY_SYNC = 32; const val DLY_MS = 33; const val DLY_DIV = 34; const val DLY_FB = 35; const val DLY_WIDTH = 36; const val DLY_PP = 37; const val DLY_LEVEL = 38; const val DLY_REV = 39
    const val REV_TYPE = 40; const val REV_SEND = 41; const val REV_DECAY = 42; const val REV_DAMP = 43; const val PRESET = 44
    const val M_IN_DB = 126; const val M_ZONE = 127; const val M_GR = 128; const val M_CALIB = 129; const val M_PITCH = 130; const val M_NOTE = 131; const val M_DESS = 132; const val M_LAT = 133
}

private val US = java.util.Locale.US
private val VS_PRESETS = listOf("— Preset —", "T-Pain Trap", "Clear Rap", "Intimate Pop")
private val VS_SCALES = listOf("Chromatic", "Major", "Minor", "Pent Maj", "Pent Min", "Blues")
private val VS_ROOTS = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val VS_DIVS = listOf("1/4", "1/8", "1/8D", "1/16", "1/32")
private val VS_TABS = listOf("Pitch", "Dyn", "Tone", "Polish", "Space")

/** Значения по умолчанию всех ext (то же, что FxVocalStrip::applyDefaults в C++), кроме Trim и служебных. */
private fun vsBase(): MutableMap<Int, Float> = mutableMapOf(
    VX.HPF_HZ to 80f, VX.HPF_ON to 1f, VX.PITCH_ON to 0f, VX.ROOT to 0f, VX.SCALE to 1f, VX.PMODE to 0f, VX.RETUNE to 0.5f, VX.PAMT to 1f,
    VX.COMP_ON to 1f, VX.VOICE to 0f, VX.CHAR to 0f, VX.DAMT to 0.4f, VX.ATT to 10f, VX.REL to 120f, VX.MAKEUP to 3f, VX.DEESS to 0.3f, VX.DEESS_HZ to 7000f,
    VX.TONE_ON to 1f, VX.PROFILE to 0f, VX.BODY to 0f, VX.FOCUS to 0.2f, VX.AIR to 0.2f, VX.RAP to 0f, VX.SMOOTH to 0f, VX.SMOOTH_AMT to 0.5f, VX.EXC to 0.1f, VX.EXC_HZ to 4000f,
    VX.TUBE to 0f, VX.MOD to 0f, VX.MOD_AMT to 0.3f, VX.DLY_SYNC to 1f, VX.DLY_MS to 250f, VX.DLY_DIV to 1f, VX.DLY_FB to 0.3f, VX.DLY_WIDTH to 0.6f, VX.DLY_PP to 0f,
    VX.DLY_LEVEL to 0f, VX.DLY_REV to 0f, VX.REV_TYPE to 0f, VX.REV_SEND to 0.12f, VX.REV_DECAY to 0.55f, VX.REV_DAMP to 0.5f)

internal fun vocalPreset(i: Int): Map<Int, Float> {
    val m = vsBase()
    fun put(vararg kv: Pair<Int, Float>) { for ((k, v) in kv) m[k] = v }
    when (i) {
        1 -> put(VX.HPF_HZ to 90f, VX.PITCH_ON to 1f, VX.ROOT to 0f, VX.SCALE to 2f, VX.PMODE to 1f, VX.RETUNE to 1f, VX.PAMT to 1f,
            VX.VOICE to 0f, VX.CHAR to 1f, VX.DAMT to 0.7f, VX.ATT to 3f, VX.REL to 90f, VX.MAKEUP to 4f, VX.DEESS to 0.5f, VX.DEESS_HZ to 7500f,
            VX.PROFILE to 0f, VX.BODY to 0.2f, VX.FOCUS to 0.4f, VX.AIR to 0.5f, VX.RAP to 1f, VX.SMOOTH to 2f, VX.SMOOTH_AMT to 0.4f, VX.EXC to 0.25f, VX.EXC_HZ to 4500f,
            VX.TUBE to 0.35f, VX.MOD to 1f, VX.MOD_AMT to 0.3f, VX.DLY_SYNC to 1f, VX.DLY_DIV to 2f, VX.DLY_FB to 0.4f, VX.DLY_WIDTH to 0.8f, VX.DLY_PP to 1f, VX.DLY_LEVEL to 0.35f, VX.DLY_REV to 0.4f,
            VX.REV_TYPE to 0f, VX.REV_SEND to 0.25f, VX.REV_DECAY to 0.6f, VX.REV_DAMP to 0.5f)
        2 -> put(VX.HPF_HZ to 100f, VX.PITCH_ON to 0f, VX.VOICE to 0f, VX.CHAR to 0f, VX.DAMT to 0.6f, VX.ATT to 5f, VX.REL to 80f, VX.MAKEUP to 4f, VX.DEESS to 0.5f, VX.DEESS_HZ to 6500f,
            VX.PROFILE to 0f, VX.BODY to -0.1f, VX.FOCUS to 0.5f, VX.AIR to 0.3f, VX.RAP to 1f, VX.SMOOTH to 1f, VX.SMOOTH_AMT to 0.3f, VX.EXC to 0.2f, VX.EXC_HZ to 4000f,
            VX.TUBE to 0.1f, VX.MOD to 1f, VX.MOD_AMT to 0.15f, VX.DLY_SYNC to 1f, VX.DLY_DIV to 1f, VX.DLY_FB to 0.25f, VX.DLY_WIDTH to 0.5f, VX.DLY_PP to 0f, VX.DLY_LEVEL to 0.12f, VX.DLY_REV to 0.2f,
            VX.REV_TYPE to 0f, VX.REV_SEND to 0.10f, VX.REV_DECAY to 0.4f, VX.REV_DAMP to 0.5f)
        3 -> put(VX.HPF_HZ to 80f, VX.PITCH_ON to 1f, VX.SCALE to 1f, VX.PMODE to 0f, VX.RETUNE to 0.35f, VX.PAMT to 0.6f,
            VX.VOICE to 1f, VX.CHAR to 0f, VX.DAMT to 0.35f, VX.ATT to 15f, VX.REL to 160f, VX.MAKEUP to 2f, VX.DEESS to 0.35f, VX.DEESS_HZ to 8000f,
            VX.PROFILE to 1f, VX.BODY to 0.3f, VX.FOCUS to 0.1f, VX.AIR to 0.4f, VX.SMOOTH to 2f, VX.SMOOTH_AMT to 0.2f, VX.EXC to 0.15f, VX.EXC_HZ to 5000f,
            VX.TUBE to 0.15f, VX.MOD to 2f, VX.MOD_AMT to 0.2f, VX.DLY_SYNC to 1f, VX.DLY_DIV to 0f, VX.DLY_FB to 0.25f, VX.DLY_WIDTH to 0.7f, VX.DLY_LEVEL to 0.15f, VX.DLY_REV to 0.3f,
            VX.REV_TYPE to 0f, VX.REV_SEND to 0.22f, VX.REV_DECAY to 0.7f, VX.REV_DAMP to 0.6f)
    }
    return m
}

@Composable
private fun rememberVsExt(ui: UiState, t: TrackUi, slot: Int): FloatArray {
    val buf = remember(t.id, slot) { FloatArray(136) }
    ui.tick; Native.fxExt(t.id, slot, buf)   // индикаторы 126..135 обновляются на каждом тике UI
    return buf
}

@Composable
fun VocalStripPanel(ui: UiState, t: TrackUi, slot: Int) {
    val x = rememberVsExt(ui, t, slot)
    var tab by remember(t.id, slot) { mutableIntStateOf(0) }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    // ---- заголовок: пресеты, Auto-Set, Trim, индикаторы
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chooser(VS_PRESETS, x[VX.PRESET].toInt().coerceIn(0, 3), { p -> set(VX.PRESET, p.toFloat()); if (p > 0) vocalPreset(p).forEach { (k, v) -> set(k, v) } }, Modifier.width(120.dp))
        val calib = x[VX.M_CALIB] > 0.5f
        Btn(if (calib) L("Слушаю…", "Listening…") else "Auto-Set", calib, Modifier.width(78.dp).height(26.dp), Pal.orange) { Native.vocalAutoSet(t.id, slot) }
        VKnob(L("Вход", "Trim"), x[VX.TRIM], -24f, 24f, " dB", 1, Pal.yellow, 0f, 1f) { set(VX.TRIM, it) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            VsMeter("IN", ((x[VX.M_IN_DB] + 60f) / 60f).coerceIn(0f, 1f), zone = x[VX.M_ZONE].toInt(), text = if (x[VX.M_IN_DB] > -100f) String.format(US, "%.0f dB", x[VX.M_IN_DB]) else "-∞")
            VsMeter("GR", (x[VX.M_GR] / 20f).coerceIn(0f, 1f), zone = -1, text = String.format(US, "%.1f dB", x[VX.M_GR]))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        VS_TABS.forEachIndexed { i, n -> Btn(n, i == tab, Modifier.height(26.dp).widthIn(min = 56.dp), Pal.orange) { tab = i } }
    }
    when (tab) {
        0 -> { // ---- Pitch + Input HPF
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("HPF", x[VX.HPF_ON] > 0.5f, Modifier.width(44.dp).height(26.dp), Pal.green) { set(VX.HPF_ON, if (x[VX.HPF_ON] > 0.5f) 0f else 1f) }
                VKnob("HPF", x[VX.HPF_HZ], 20f, 250f, " Hz", 0, Pal.yellow, 80f, 1f, log = true) { set(VX.HPF_HZ, it) }
                Btn("Pitch", x[VX.PITCH_ON] > 0.5f, Modifier.width(54.dp).height(26.dp), Pal.green) { set(VX.PITCH_ON, if (x[VX.PITCH_ON] > 0.5f) 0f else 1f) }
                Text(if (x[VX.M_PITCH] > 0f) String.format(US, "%.0f Hz → %s", x[VX.M_PITCH], midiName(x[VX.M_NOTE].toInt())) else "—", color = Pal.dim, fontSize = 10.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Chooser(VS_ROOTS, x[VX.ROOT].toInt().coerceIn(0, 11), { set(VX.ROOT, it.toFloat()) }, Modifier.width(54.dp))
                Chooser(VS_SCALES, x[VX.SCALE].toInt().coerceIn(0, 5), { set(VX.SCALE, it.toFloat()) }, Modifier.width(92.dp))
                Chooser(listOf("Transparent", "Artificial"), x[VX.PMODE].toInt().coerceIn(0, 1), { set(VX.PMODE, it.toFloat()) }, Modifier.width(104.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VKnob("Retune", x[VX.RETUNE] * 100f, 0f, 100f, "%", 0, Pal.yellow, 50f, 1f) { set(VX.RETUNE, it / 100f) }
                VKnob("Amount", x[VX.PAMT] * 100f, 0f, 100f, "%", 0, Pal.yellow, 100f, 1f) { set(VX.PAMT, it / 100f) }
            }
            if (x[VX.PITCH_ON] > 0.5f) Text(String.format(US, "Latency %.0f ms", x[VX.M_LAT] / 48f), color = Pal.dim, fontSize = 9.sp)
        }
        1 -> { // ---- Dynamics
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("Comp", x[VX.COMP_ON] > 0.5f, Modifier.width(50.dp).height(26.dp), Pal.green) { set(VX.COMP_ON, if (x[VX.COMP_ON] > 0.5f) 0f else 1f) }
                Chooser(listOf("Male", "Female"), x[VX.VOICE].toInt().coerceIn(0, 1), { set(VX.VOICE, it.toFloat()) }, Modifier.width(76.dp))
                Chooser(listOf("Natural", "Trap"), x[VX.CHAR].toInt().coerceIn(0, 1), { set(VX.CHAR, it.toFloat()) }, Modifier.width(76.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VKnob("Amount", x[VX.DAMT] * 100f, 0f, 100f, "%", 0, Pal.yellow, 40f, 1f) { set(VX.DAMT, it / 100f) }
                VKnob("Attack", x[VX.ATT], 0.1f, 80f, " ms", 1, Pal.yellow, 10f, 0.1f, log = true) { set(VX.ATT, it) }
                VKnob("Release", x[VX.REL], 20f, 800f, " ms", 0, Pal.yellow, 120f, 1f, log = true) { set(VX.REL, it) }
                VKnob("Make-up", x[VX.MAKEUP], 0f, 18f, " dB", 1, Pal.yellow, 3f, 0.1f) { set(VX.MAKEUP, it) }
                VKnob("De-Ess", x[VX.DEESS] * 100f, 0f, 100f, "%", 0, Pal.green, 30f, 1f) { set(VX.DEESS, it / 100f) }
                VKnob("De-Ess Hz", x[VX.DEESS_HZ], 4500f, 10000f, " Hz", 0, Pal.green, 7000f, 10f) { set(VX.DEESS_HZ, it) }
            }
            if (x[VX.M_DESS] > 0.1f) Text(String.format(US, "De-Esser −%.1f dB", x[VX.M_DESS]), color = Pal.dim, fontSize = 9.sp)
        }
        2 -> { // ---- Tone
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("Tone", x[VX.TONE_ON] > 0.5f, Modifier.width(50.dp).height(26.dp), Pal.green) { set(VX.TONE_ON, if (x[VX.TONE_ON] > 0.5f) 0f else 1f) }
                Chooser(listOf("Modern", "Vintage"), x[VX.PROFILE].toInt().coerceIn(0, 1), { set(VX.PROFILE, it.toFloat()) }, Modifier.width(84.dp))
                Btn("Dynamic Rap", x[VX.RAP] > 0.5f, Modifier.width(92.dp).height(26.dp), Pal.orange) { set(VX.RAP, if (x[VX.RAP] > 0.5f) 0f else 1f) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VKnob("Body", x[VX.BODY] * 100f, -100f, 100f, "%", 0, Pal.yellow, 0f, 1f) { set(VX.BODY, it / 100f) }
                VKnob("Focus", x[VX.FOCUS] * 100f, -100f, 100f, "%", 0, Pal.yellow, 20f, 1f) { set(VX.FOCUS, it / 100f) }
                VKnob("Air", x[VX.AIR] * 100f, -100f, 100f, "%", 0, Pal.yellow, 20f, 1f) { set(VX.AIR, it / 100f) }
            }
        }
        3 -> { // ---- Polish + Creative
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Smooth", color = Pal.text, fontSize = 10.sp)
                Chooser(listOf("Off", "De-Boom", "De-Harsh"), x[VX.SMOOTH].toInt().coerceIn(0, 2), { set(VX.SMOOTH, it.toFloat()) }, Modifier.width(92.dp))
                Text("Mod", color = Pal.text, fontSize = 10.sp)
                Chooser(listOf("Off", "Doubler", "Unison"), x[VX.MOD].toInt().coerceIn(0, 2), { set(VX.MOD, it.toFloat()) }, Modifier.width(88.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VKnob("Smooth", x[VX.SMOOTH_AMT] * 100f, 0f, 100f, "%", 0, Pal.yellow, 50f, 1f) { set(VX.SMOOTH_AMT, it / 100f) }
                VKnob("Exciter", x[VX.EXC] * 100f, 0f, 100f, "%", 0, Pal.yellow, 10f, 1f) { set(VX.EXC, it / 100f) }
                VKnob("Exc Hz", x[VX.EXC_HZ], 1200f, 8000f, " Hz", 0, Pal.yellow, 4000f, 10f, log = true) { set(VX.EXC_HZ, it) }
                VKnob("Tube", x[VX.TUBE] * 100f, 0f, 100f, "%", 0, Pal.yellow, 0f, 1f) { set(VX.TUBE, it / 100f) }
                VKnob("Mod Amt", x[VX.MOD_AMT] * 100f, 0f, 100f, "%", 0, Pal.yellow, 30f, 1f) { set(VX.MOD_AMT, it / 100f) }
            }
        }
        else -> { // ---- Space
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Chooser(listOf("Free", "Sync"), x[VX.DLY_SYNC].toInt().coerceIn(0, 1), { set(VX.DLY_SYNC, it.toFloat()) }, Modifier.width(64.dp))
                if (x[VX.DLY_SYNC] > 0.5f) Chooser(VS_DIVS, x[VX.DLY_DIV].toInt().coerceIn(0, 4), { set(VX.DLY_DIV, it.toFloat()) }, Modifier.width(66.dp))
                else VKnob("Time", x[VX.DLY_MS], 1f, 1000f, " ms", 0, Pal.yellow, 250f, 1f, log = true) { set(VX.DLY_MS, it) }
                Btn("Ping-Pong", x[VX.DLY_PP] > 0.5f, Modifier.width(78.dp).height(26.dp), Pal.green) { set(VX.DLY_PP, if (x[VX.DLY_PP] > 0.5f) 0f else 1f) }
                Chooser(listOf("Plate", "Spring"), x[VX.REV_TYPE].toInt().coerceIn(0, 1), { set(VX.REV_TYPE, it.toFloat()) }, Modifier.width(74.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VKnob("Delay", x[VX.DLY_LEVEL] * 100f, 0f, 100f, "%", 0, Pal.green, 0f, 1f) { set(VX.DLY_LEVEL, it / 100f) }
                VKnob("Feedback", x[VX.DLY_FB] * 100f, 0f, 92f, "%", 0, Pal.yellow, 30f, 1f) { set(VX.DLY_FB, it / 100f) }
                VKnob("Width", x[VX.DLY_WIDTH] * 100f, 0f, 100f, "%", 0, Pal.yellow, 60f, 1f) { set(VX.DLY_WIDTH, it / 100f) }
                VKnob("Dly→Rev", x[VX.DLY_REV] * 100f, 0f, 100f, "%", 0, Pal.yellow, 0f, 1f) { set(VX.DLY_REV, it / 100f) }
                VKnob("Reverb", x[VX.REV_SEND] * 100f, 0f, 100f, "%", 0, Pal.green, 12f, 1f) { set(VX.REV_SEND, it / 100f) }
                VKnob("Decay", x[VX.REV_DECAY] * 100f, 0f, 100f, "%", 0, Pal.yellow, 55f, 1f) { set(VX.REV_DECAY, it / 100f) }
                VKnob("Damping", x[VX.REV_DAMP] * 100f, 0f, 100f, "%", 0, Pal.yellow, 50f, 1f) { set(VX.REV_DAMP, it / 100f) }
            }
        }
    }
}

private fun midiName(n: Int): String = if (n <= 0) "—" else VS_ROOTS[((n % 12) + 12) % 12] + (n / 12 - 1)

/** Ручка с диапазоном lo..hi (линейная/логарифмическая) и ручным вводом по тапу на плашку значения. */
@Composable
private fun VKnob(label: String, v: Float, lo: Float, hi: Float, unit: String, dec: Int, color: Color, def: Float, step: Float, log: Boolean = false, onSet: (Float) -> Unit) {
    fun toN(x: Float) = if (log) (ln(x.coerceIn(lo, hi) / lo) / ln(hi / lo)) else ((x - lo) / (hi - lo))
    fun fromN(n: Float) = if (log) lo * (hi / lo).pow(n.coerceIn(0f, 1f)) else lo + n.coerceIn(0f, 1f) * (hi - lo)
    Knob(label, toN(v).coerceIn(0f, 1f), String.format(US, "%.${dec}f", v) + unit, color, { onSet(fromN(it)) }, default = toN(def),
        edit = NumEdit(v, lo, hi, unit, dec, step, step / 10f, listOf("Default" to { _: Float -> def })) { onSet(it) }, knob = 40.dp)
}

/** Горизонтальный индикатор. zone >= 0 - «светофор» входа: серый Silent, жёлтый Too Quiet, зелёный Good, красный Too Hot; -1 - обычная шкала (GR). */
@Composable
private fun VsMeter(label: String, v: Float, zone: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Pal.dim, fontSize = 9.sp, modifier = Modifier.width(16.dp))
        Canvas(Modifier.weight(1f).height(10.dp).background(Pal.bg, RoundedCornerShape(2.dp)).border(1.dp, Pal.line, RoundedCornerShape(2.dp))) {
            val w = size.width; val h = size.height
            if (zone >= 0) {   // зелёная зона входа: -22..-10 dBFS (в долях шкалы -60..0)
                val a = (-22f + 60f) / 60f; val b = (-10f + 60f) / 60f
                drawRect(Color(0xFF1CD651).copy(alpha = 0.18f), Offset(w * a, 0f), Size(w * (b - a), h))
            }
            val col = when (zone) { 1 -> Color(0xFFFFB200); 2 -> Color(0xFF1CD651); 3 -> Color(0xFFE5392D); 0 -> Color(0xFF777777); else -> Color(0xFFFF764D) }
            drawRect(col, Offset(0f, 0f), Size(w * v.coerceIn(0f, 1f), h))
        }
        Text(text, color = Pal.text, fontSize = 9.sp, modifier = Modifier.width(44.dp))
    }
}
