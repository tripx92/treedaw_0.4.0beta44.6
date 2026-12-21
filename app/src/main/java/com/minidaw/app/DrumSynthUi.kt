@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Drum Synth (инструмент типа 10): 16 пэдов (ноты C1..D#2), у каждого свой движок и параметры. Зеркало ext-id движка: id = пэд * 8 + параметр. */
object Ds {
    const val PADS = 16; const val PN = 8; const val BASE = 36
    const val P_TYPE = 0; const val P_TUNE = 1; const val P_DECAY = 2; const val P_TONE = 3; const val P_PUNCH = 4; const val P_DRIVE = 5; const val P_LEVEL = 6; const val P_PAN = 7
    const val RESET_BASE = 200
    val TYPES = listOf("Kick", "Snare", "Clap", "Hat", "Tom", "Perc")
    val COLORS = listOf(Color(0xFFFF6B4A), Color(0xFFFFB020), Color(0xFFE066FF), Color(0xFF38D7F0), Color(0xFF52E06B), Color(0xFF7B8CFF))
    fun id(pad: Int, par: Int) = pad * PN + par
    fun key(note: Int): String { val n = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"); return n[note % 12] + (note / 12 - 1) }
}

fun UiState.dsAudition(t: TrackUi, pad: Int) { Native.c(Native.OP_NOTE_ON, t.id, Ds.BASE + pad, 110); scope.launch { delay(120); Native.c(Native.OP_NOTE_OFF, t.id, Ds.BASE + pad, 0) } }

@Composable
fun DrumSynthPanel(ui: UiState, t: TrackUi) {
    var sel by remember(t.id) { mutableIntStateOf(0) }
    LaunchedEffect(t.id, t.instType) { ui.refreshExt(t) }
    val x = t.wtX
    fun v(par: Int) = x.getOrElse(Ds.id(sel, par)) { 0f }
    val ty = v(Ds.P_TYPE).toInt().coerceIn(0, Ds.TYPES.size - 1); val col = Ds.COLORS[ty]
    DeviceCardPublic("DRUM SYNTH", Pal.orange, Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in 3 downTo 0) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in 0 until 4) {
                        val pad = row * 4 + c; val pt = x.getOrElse(Ds.id(pad, Ds.P_TYPE)) { 0f }.toInt().coerceIn(0, Ds.TYPES.size - 1); val pc = Ds.COLORS[pt]
                        Box(Modifier.size(78.dp, 54.dp).clip(RoundedCornerShape(4.dp)).background(if (pad == sel) pc.copy(alpha = 0.9f) else pc.copy(alpha = 0.28f))
                            .border(if (pad == sel) 2.dp else 1.dp, if (pad == sel) Color.White else Pal.line, RoundedCornerShape(4.dp))
                            .pointerInput(t.id, pad) { detectTapGestures(onPress = { sel = pad; ui.dsAudition(t, pad) }) }, contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(Ds.TYPES[pt], color = if (pad == sel) Color.Black else Pal.text, fontSize = 12.sp)
                                Text(Ds.key(Ds.BASE + pad), color = if (pad == sel) Color.Black.copy(alpha = 0.7f) else Pal.dim, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("PAD ${Ds.key(Ds.BASE + sel)}", color = col, fontSize = 12.sp)
                    Chooser(Ds.TYPES, ty, { ui.setExt(t, Ds.id(sel, Ds.P_TYPE), it.toFloat()) }, Modifier.width(96.dp), col.copy(alpha = 0.4f))
                    Btn("Audition", false, Modifier.width(66.dp).height(26.dp), col) { ui.dsAudition(t, sel) }
                    Btn("Reset pad", false, Modifier.width(70.dp).height(26.dp)) { Native.c(Native.OP_INST_SET, t.id, 16 + Ds.RESET_BASE + sel, 0, 0f); ui.scope.launch { delay(60); ui.refreshExt(t) } }
                }
                val names = listOf("Tune", "Decay", "Tone", "Punch", "Drive", "Level", "Pan")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (k in names.indices) {
                        val par = k + 1; val value = v(par)
                        Knob(names[k], value, if (par == Ds.P_PAN) "%.0f%%".format(java.util.Locale.US, (value - 0.5f) * 200f) else "%.2f".format(java.util.Locale.US, value), col, { nv -> ui.setExt(t, Ds.id(sel, par), nv) },
                            default = if (par == Ds.P_PAN) 0.5f else null, bipolar = par == Ds.P_PAN)
                    }
                }
                Text("Ноты 36–51 · хэты образуют choke-группу · ставьте пэды на линии Step Sequencer: вкладка клипа → New Step clip", color = Pal.dim, fontSize = 9.sp)
            }
        }
    }
}
