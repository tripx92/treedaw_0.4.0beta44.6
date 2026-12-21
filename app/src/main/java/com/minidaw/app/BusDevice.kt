package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private val DLY_NAMES = listOf("1/16", "1/8", "1/8D", "1/4", "1/4D", "1/2", "1 Bar")
private val DLY_BEATS = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 4f)

/** Открыть шину (0 Return A, 1 Return B, 2 Master) в Detail View → DEVICE. focus для Master: 1 Clipper, 2 Limiter. */
fun UiState.openBus(bus: Int, focus: Int = 0) {
    busSel = bus; busFocus = focus
    if (tab == 0 || tab == 1 || tab == 3) LiveUi.openDetail(1) else if (tab != 4) { LiveUi.backTab = tab; tab = 4 }
}

/** Содержимое DEVICE: карточка выбранной шины или стойка устройств выбранной дорожки. */
@Composable
fun DeviceOrBus(ui: UiState, t: TrackUi?) {
    if (ui.busSel >= 0) BusDeviceView(ui)
    else if (t == null) Text(L("Выберите дорожку", "Select a track"), color = Pal.dim, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
    else DeviceRack(ui, t)
}

@Composable
fun BusDeviceView(ui: UiState) {
    val b = ui.busSel
    // конечная ширина обязательна: панель лежит внутри горизонтально скроллируемой ленты, и вложенные horizontalScroll (Chips, Clipper, Limiter) иначе получают бесконечный maxWidth
    Column(Modifier.width(540.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L("ШИНА", "BUS"), color = Pal.dim, fontSize = 10.sp)
            Btn("A Reverb", b == 0, Modifier.width(84.dp).height(26.dp), Pal.retA) { ui.busSel = 0 }
            Btn("B Delay", b == 1, Modifier.width(84.dp).height(26.dp), Pal.retB) { ui.busSel = 1 }
            Btn("Master", b == 2, Modifier.width(84.dp).height(26.dp), Pal.master) { ui.busSel = 2; ui.busFocus = 0 }
            Spacer(Modifier.weight(1f))
            Btn("✕", false, Modifier.width(34.dp).height(26.dp), Pal.red) { ui.busSel = -1 }
        }
        when (b) { 0 -> ReverbCard(ui); 1 -> DelayCard(ui); else -> MasterRack(ui) }
    }
}

@Composable
private fun CardFrame(title: String, color: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(4.dp)).background(Pal.panel2).border(0.5.dp, color, RoundedCornerShape(4.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = {
        Text(title, color = color, fontSize = 12.sp); content()
    })
}

private fun pct(v: Float) = "${Math.round(v * 100f)}%"

@Composable
private fun ReverbCard(ui: UiState) {
    val pc = ui.project
    val sz = pc[4]; val damp = pc[5]; val width = pc[6]
    CardFrame("RETURN A · REVERB", Pal.retA) {
        // график хвоста: огибающая спада; крутизна - размер, высокие гаснут быстрее при Damp; касание задаёт Size (X) и Damp (Y)
        Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF0E1014))
            .pointerInput(Unit) {
                detectDragGestures({ o -> ui.setRet(0, 1, (o.x / this.size.width).coerceIn(0f, 1f)); ui.setRet(0, 2, (1f - o.y / this.size.height).coerceIn(0f, 1f)) },
                    onDrag = { ch, _ -> ch.consume(); ui.setRet(0, 1, (ch.position.x / this.size.width).coerceIn(0f, 1f)); ui.setRet(0, 2, (1f - ch.position.y / this.size.height).coerceIn(0f, 1f)) })
            }) {
            val w = this.size.width; val h = this.size.height
            val room = 0.6f + sz * 0.38f
            val rt = 0.25f + 5.5f * room * room * room     // условное время спада, с
            val dp = Path(); val dh = Path()
            for (i in 0..120) {
                val x = i / 120f; val tt = x * 6f
                val lo = 10f.pow(-3f * tt / rt)                          // низкие: спад -60 дБ за rt
                val hi = 10f.pow(-3f * tt / (rt * (1f - 0.75f * damp)))  // высокие: быстрее при Damp
                if (i == 0) { dp.moveTo(0f, h * (1f - lo * 0.9f)); dh.moveTo(0f, h * (1f - hi * 0.9f)) }
                else { dp.lineTo(x * w, h * (1f - lo * 0.9f)); dh.lineTo(x * w, h * (1f - hi * 0.9f)) }
            }
            drawPath(dp, Pal.retA, style = Stroke(2f)); drawPath(dh, Pal.orange, style = Stroke(1.5f))
            drawLine(Color(0xFF2B2F38), Offset(0f, h * 0.1f), Offset(w, h * 0.1f), 1f)
            val n = 7 * 3
            for (i in 0 until n) { val x = (i + 1f) / (n + 1) * w * 0.3f; val a = (0.7f - i * 0.03f).coerceAtLeast(0.05f) * (0.4f + 0.6f * width); drawLine(Color(0x55FFFFFF), Offset(x, h), Offset(x, h * (1f - a)), 1f) }
        }
        Text("RT60 ≈ " + String.format(java.util.Locale.US, "%.1f", 0.25f + 5.5f * (0.6f + sz * 0.38f).pow(3)) + " s   ·   " + L("тяните по графику: X Size, Y Damp", "drag graph: X Size, Y Damp"), color = Pal.dim, fontSize = 9.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Knob("Size", sz, pct(sz), Pal.blue, { ui.setRet(0, 1, it) }, default = 0.5f)
            Knob("Damp", damp, pct(damp), Pal.orange, { ui.setRet(0, 2, it) }, default = 0.5f)
            Knob("Width", width, pct(width), Pal.green, { ui.setRet(0, 3, it) }, default = 1f)
            Knob("Volume", pc[2], pct(pc[2]), Pal.retA, { ui.setRet(0, 0, it) }, default = 0.85f)
        }
    }
}

@Composable
private fun DelayCard(ui: UiState) {
    val pc = ui.project
    val ti = (pc[7] * 6.99f).toInt().coerceIn(0, 6); val fb = pc[8]; val tone = pc[9]
    CardFrame("RETURN B · PING-PONG DELAY", Pal.retB) {
        Canvas(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF0E1014))) {
            val w = this.size.width; val h = this.size.height
            val total = 8f                                    // показано 8 долей
            val g = fb * 0.92f
            var a = 1f; var k = 0
            drawLine(Pal.orange, Offset(0f, h), Offset(0f, h * 0.08f), 3f)
            while (k < 24) {
                k++; a *= g * (0.55f + 0.45f * tone)
                val x = k * DLY_BEATS[ti] / total * w
                if (x > w || a < 0.02f) break
                val xx = if (k % 2 == 1) Pal.blue else Pal.green    // ping-pong: L / R поочерёдно
                drawLine(xx, Offset(x, h), Offset(x, h * (1f - a * 0.92f)), 3f)
            }
        }
        Text(L("повторы: синий - левый, зелёный - правый", "repeats: blue = left, green = right"), color = Pal.dim, fontSize = 9.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Knob("Time", (ti + 0.5f) / 7f, DLY_NAMES[ti], Pal.blue, { ui.setRet(1, 1, ((it * 7f).toInt().coerceIn(0, 6) + 0.5f) / 7f) }, default = 0.5f / 7f * 3f + 0.5f / 7f,
                edit = NumEdit(ti.toFloat(), 0f, 6f, DLY_NAMES[ti], 0, 1f) { v -> ui.setRet(1, 1, (v.roundToInt().coerceIn(0, 6) + 0.5f) / 7f) })
            Knob("Feedback", fb, pct(fb), Pal.orange, { ui.setRet(1, 2, it) }, default = 0.4f)
            Knob("Tone", tone, pct(tone), Pal.green, { ui.setRet(1, 3, it) }, default = 0.5f)
            Knob("Volume", pc[3], pct(pc[3]), Pal.retB, { ui.setRet(1, 0, it) }, default = 0.85f)
        }
    }
}

@Composable
private fun MasterRack(ui: UiState) {
    MfxPoller(ui, 7)
    val pc = ui.project
    val focus = ui.busFocus
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Btn(L("Вся цепь", "Chain"), focus == 0, Modifier.width(80.dp).height(26.dp), Pal.blue) { ui.busFocus = 0 }
        Btn("Clipper", focus == 1, Modifier.width(80.dp).height(26.dp), Pal.orange) { ui.busFocus = 1 }
        Btn("Limiter", focus == 2, Modifier.width(80.dp).height(26.dp), Pal.green) { ui.busFocus = 2 }
    }
    @Composable fun clipCard(m: Modifier) = Column(m.clip(RoundedCornerShape(4.dp)).background(Pal.panel2).border(0.5.dp, Pal.orange, RoundedCornerShape(4.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val on = pc[19] > 0.5f
        Row(verticalAlignment = Alignment.CenterVertically) { Text("MASTER CLIPPER", color = Pal.orange, fontSize = 12.sp, modifier = Modifier.weight(1f)); Btn(if (on) "ON" else "BYPASS", on, Modifier.width(66.dp).height(26.dp), Pal.orange) { ui.setMaster(7, if (on) 0f else 1f) } }
        Column(Modifier.fillMaxWidth().height(250.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { ClipperPanel(ui) }
    }
    @Composable fun limCard(m: Modifier) = Column(m.clip(RoundedCornerShape(4.dp)).background(Pal.panel2).border(0.5.dp, Pal.green, RoundedCornerShape(4.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val on = pc[14] > 0.5f
        Row(verticalAlignment = Alignment.CenterVertically) { Text("MASTER LIMITER", color = Pal.green, fontSize = 12.sp, modifier = Modifier.weight(1f)); Btn(if (on) "ON" else "BYPASS", on, Modifier.width(66.dp).height(26.dp), Pal.green) { ui.setMaster(3, if (on) 0f else 1f) } }
        Column(Modifier.fillMaxWidth().height(250.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { LimiterPanel(ui) }
    }
    @Composable fun outCard(m: Modifier) = Column(m.clip(RoundedCornerShape(4.dp)).background(Pal.panel2).border(0.5.dp, Pal.master, RoundedCornerShape(4.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("MASTER OUT", color = Pal.master, fontSize = 12.sp)
        Knob("Volume", pc[10], pct(pc[10]), Pal.master, { ui.setMaster(0, it) }, default = 0.85f)
        PctKnob("Cue", pc[12], Pal.blue, 0.5f) { ui.setMaster(4, it) }
        Text("A·B " + when { pc[11] < 0.495f -> "A ${Math.round((0.5f - pc[11]) * 200f)}%"; pc[11] > 0.505f -> "B ${Math.round((pc[11] - 0.5f) * 200f)}%"; else -> "C" }, color = Pal.dim, fontSize = 9.sp)
    }
    when (focus) {
        1 -> clipCard(Modifier.fillMaxWidth())
        2 -> limCard(Modifier.fillMaxWidth())
        else -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
            clipCard(Modifier.width(430.dp)); Text("→", color = Pal.dim, fontSize = 18.sp, modifier = Modifier.align(Alignment.CenterVertically))
            limCard(Modifier.width(430.dp)); Text("→", color = Pal.dim, fontSize = 18.sp, modifier = Modifier.align(Alignment.CenterVertically))
            outCard(Modifier.width(120.dp))
        }
    }
}
