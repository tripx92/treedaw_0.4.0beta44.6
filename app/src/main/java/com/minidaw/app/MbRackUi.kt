package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import kotlin.math.*

private val MB_COLS = listOf(Color(0xFFFF8C32), Color(0xFF38B6FF), Color(0xFF39D96C))

@Composable
fun MbRackPanel(ui: UiState, t: TrackUi, slot: Int) {
    var mode by remember(t.id, slot) { mutableIntStateOf(0) } // 0: 3-Band, 1: Mid/Side
    var selB by remember(t.id, slot) { mutableIntStateOf(0) }
    var xLow by remember(t.id, slot) { mutableFloatStateOf(160f) }
    var xHigh by remember(t.id, slot) { mutableFloatStateOf(2800f) }
    var outDb by remember(t.id, slot) { mutableFloatStateOf(0f) }

    val onA = remember(t.id, slot) { BooleanArray(3) { true } }
    val soloA = remember(t.id, slot) { BooleanArray(3) { false } }
    val compA = remember(t.id, slot) { FloatArray(3) { 0f } }
    val drvA = remember(t.id, slot) { FloatArray(3) { 0f } }
    val widA = remember(t.id, slot) { FloatArray(3) { 1f } }
    val gainA = remember(t.id, slot) { FloatArray(3) { 0f } }
    var rev by remember { mutableIntStateOf(0) }

    fun pushBand(b: Int) {
        val base = 10 + b * 8
        ui.setFxExt(t, slot, base, if (onA[b]) 1f else 0f)
        ui.setFxExt(t, slot, base + 1, if (soloA[b]) 1f else 0f)
        ui.setFxExt(t, slot, base + 2, compA[b])
        ui.setFxExt(t, slot, base + 3, drvA[b])
        ui.setFxExt(t, slot, base + 4, widA[b])
        ui.setFxExt(t, slot, base + 5, gainA[b])
        rev++
    }

    val nb = if (mode == 1) 2 else 3
    if (selB >= nb) selB = 0
    val names = if (mode == 1) listOf("Mid", "Side") else listOf("Low", "Mid", "High")

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rev
        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(listOf("3-Band Split", "Mid / Side"), mode, { mode = it; ui.setFxExt(t, slot, 0, it.toFloat()); rev++ }, Modifier.width(96.dp).fillMaxHeight(), Pal.btn)
            if (mode == 0) {
                Text("X-Over: ${xLow.roundToInt()}Hz / ${if (xHigh >= 1000f) String.format("%.1fk", xHigh / 1000f) else "${xHigh.roundToInt()}Hz"}", color = Pal.dim, fontSize = 9.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(String.format("Out %+.1fdB", outDb), color = Pal.text, fontSize = 9.sp)
        }

        // Карточки полос (Low / Mid / High или Mid / Side)
        Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (b in 0 until nb) {
                val isSel = b == selB
                val col = MB_COLS[b]
                Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                    .background(if (isSel) col.copy(alpha = 0.25f) else Pal.panel)
                    .border(if (isSel) 1.5.dp else 1.dp, if (isSel) col else Pal.line, RoundedCornerShape(4.dp))
                    .clickable { selB = b; rev++ }
                    .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(names[b], color = Pal.text, fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.weight(1f))
                    Btn("M", !onA[b], Modifier.width(20.dp).height(20.dp), Pal.yellow) { onA[b] = !onA[b]; pushBand(b) }
                    Btn("S", soloA[b], Modifier.width(20.dp).height(20.dp), Pal.blue) { soloA[b] = !soloA[b]; pushBand(b) }
                }
            }
        }

        // Регуляторы выбранной полосы + частоты кроссовера
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Knob("Punch", compA[selB], "${(compA[selB] * 100).roundToInt()}%", onChange = { v -> compA[selB] = v; pushBand(selB) }, color = MB_COLS[selB], modifier = Modifier.weight(1f))
            Knob("Drive", drvA[selB], "${(drvA[selB] * 100).roundToInt()}%", onChange = { v -> drvA[selB] = v; pushBand(selB) }, color = MB_COLS[selB], modifier = Modifier.weight(1f))
            if (mode == 0) {
                Knob("Width", (widA[selB] / 2f).coerceIn(0f, 1f), "${(widA[selB] * 100).roundToInt()}%", onChange = { v -> widA[selB] = v * 2f; pushBand(selB) }, color = MB_COLS[selB], modifier = Modifier.weight(1f))
            }
            Knob("Gain", ((gainA[selB] + 18f) / 36f).coerceIn(0f, 1f), String.format("%+.1f", gainA[selB]), onChange = { v -> gainA[selB] = v * 36f - 18f; pushBand(selB) }, color = MB_COLS[selB], modifier = Modifier.weight(1f))
            if (mode == 0) {
                Knob("Low X", ((xLow - 40f) / 960f).coerceIn(0f, 1f), "${xLow.roundToInt()}Hz", onChange = { v -> xLow = 40f + v * 960f; ui.setFxExt(t, slot, 1, xLow); rev++ }, color = Pal.orange, modifier = Modifier.weight(1f))
                Knob("High X", ((xHigh - 1000f) / 15000f).coerceIn(0f, 1f), String.format("%.1fk", xHigh / 1000f), onChange = { v -> xHigh = 1000f + v * 15000f; ui.setFxExt(t, slot, 2, xHigh); rev++ }, color = Pal.orange, modifier = Modifier.weight(1f))
            }
            Knob("Out", ((outDb + 12f) / 24f).coerceIn(0f, 1f), String.format("%+.1f", outDb), onChange = { v -> outDb = v * 24f - 12f; ui.setFxExt(t, slot, 3, outDb); rev++ }, color = Pal.blue, modifier = Modifier.weight(1f))
        }
    }
}
