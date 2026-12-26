package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.*

/** Цвета источников модуляции: 0..3 = LFO/Env модуляторы M1..M4, 4..11 = 8 Macro-ручек стойки Macro 1..8. */
val MOD_COLORS = listOf(
    Color(0xFFFFB000), Color(0xFFFF4FD8), Color(0xFF7CFF4F), Color(0xFFB38CFF),
    Color(0xFF2EE67D), Color(0xFF00D4B8), Color(0xFF39C5FF), Color(0xFF7A9EFF),
    Color(0xFFC87CFF), Color(0xFFFF6BA8), Color(0xFFFF9E44), Color(0xFFE6D84A)
)
/** Источники матрицы Wavetable 1..6 (LFO1-4, Env2, Env3) - те же цвета для LFO, отдельные для огибающих. */
val WT_SRC_COLORS = listOf(Color.Gray, MOD_COLORS[0], MOD_COLORS[1], MOD_COLORS[2], MOD_COLORS[3], Color(0xFF4FC3FF), Color(0xFFFF6B6B))
private val WT_SRC_NAMES = listOf("", "LFO 1", "LFO 2", "LFO 3", "LFO 4", "ENV 2", "ENV 3")

// ------------------------------------------------------------------ маршруты модуляции (4 модулятора + 8 Macro-ручек -> 24 маршрута)
fun UiState.routeOf(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int): Int {
    val c = t.cfg
    for (r in 0 until 24) {
        val q = routeBase(r)
        if (c[q + 1].toInt() == tgt && c[q].toInt() == src && (tgt < 6 || (c[q + 3].toInt() == param && (tgt != 6 || c[q + 2].toInt() == slot)))) return r
    }
    return -1
}
fun UiState.routeDepth(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int): Float { val r = routeOf(t, src, tgt, slot, param); return if (r < 0) 0f else t.cfg[routeBase(r) + 4] }
fun UiState.modsOn(t: TrackUi, tgt: Int, slot: Int, param: Int, scale: Float = 1f): List<Pair<Color, Float>> {
    val c = t.cfg; val out = ArrayList<Pair<Color, Float>>()
    for (r in 0 until 24) {
        val q = routeBase(r)
        if (c[q + 1].toInt() == tgt && (tgt < 6 || (c[q + 3].toInt() == param && (tgt != 6 || c[q + 2].toInt() == slot)))) {
            val sIdx = c[q].toInt().coerceIn(0, MOD_COLORS.lastIndex)
            out.add(MOD_COLORS[sIdx] to c[q + 4] * scale)
        }
    }
    return out
}
fun UiState.bindRoute(t: TrackUi, src: Int, tgt: Int, slot: Int, param: Int, depth: Float) {
    var r = routeOf(t, src, tgt, slot, param)
    if (abs(depth) < 0.01f) { if (r >= 0) clearRoute(t, r); return }
    if (r < 0) r = (0 until 24).firstOrNull { t.cfg[routeBase(it) + 1].toInt() == 0 } ?: run { message = L("Все 24 маршрута заняты", "All 24 routes are used"); return }
    setRoute(t, r, src, tgt, if (tgt == 6) slot else 0, param, depth.coerceIn(-1f, 1f))
}

// ------------------------------------------------------------------ ручка
/** Поворотная ручка: тяните вверх/вниз, двойной тап - значение по умолчанию, долгое нажатие или тап по числу - ввод цифрами.
 *  mods - дуги модуляции (цвет, глубина) вокруг ручки; bindColor != null включает режим привязки: касание и протяжка вверх/вниз задают глубину, тап - ±50 % или убрать. */
@Composable
fun Knob(label: String, value: Float, text: String, color: Color, onChange: (Float) -> Unit, modifier: Modifier = Modifier,
         default: Float? = null, bipolar: Boolean = false, edit: NumEdit? = null, mods: List<Pair<Color, Float>> = emptyList(),
         bindColor: Color? = null, bindDepth: Float = 0f, onBind: ((Float) -> Unit)? = null, knob: Dp = 50.dp) {
    var open by remember { mutableStateOf(false) }
    val ed = edit ?: NumEdit(value * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> onChange(x / 100f) }   // у каждой ручки есть ручной ввод (запасной - в процентах шкалы)
    if (open) NumEditDialog(label, ed) { open = false }
    val v by rememberUpdatedState(value); val chg by rememberUpdatedState(onChange); val bnd by rememberUpdatedState(onBind); val bd by rememberUpdatedState(bindDepth)
    val binding = bindColor != null
    val hov = remember { MutableInteractionSource() }
    val hovered by hov.collectIsHoveredAsState()
    LaunchedEffect(hovered, label, text) {
        if (hovered) Help.hover("$label ($text)", L("Параметр «$label»: текущее значение $text. Тяните вверх/вниз или крутите колесо (Shift — точно, двойной клик — сброс, ПКМ — ввод числа).", "Parameter '$label': current value $text. Drag up/down or scroll wheel (Shift for fine, double-click to reset, right-click to type)."))
        else Help.clearHover("$label ($text)")
    }
    Column(modifier.width(knob + 10.dp).hoverable(hov), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(knob)
            .mouseButtons(ctrlClick = true,
                onSecondary = { if (!binding) open = true },   // ПКМ или Ctrl+клик: ввод точного числа
                onWheel = { dy, _ -> if (binding) false else { chg((v - dy * (if (MouseMods.shift) 0.002f else 0.02f)).coerceIn(0f, 1f)); true } },   // колесо 2 % за щелчок, с Shift 0.2 %
                hover = { _, _ -> Cursors.hand })
            .pointerInput(binding) {
                detectTapGestures(
                    onDoubleTap = { if (!binding && default != null) chg(default) },
                    onLongPress = { if (!binding) open = true },
                    onTap = { if (binding) bnd?.invoke(if (abs(bd) < 0.01f) 0.5f else 0f) })
            }
            .pointerInput(binding) {
                var cur = 0f
                detectVerticalDragGestures(onDragStart = { cur = if (binding) bd else v }) { ch, dy ->
                    ch.consume()
                    // Fine Drag: медленное движение пальца (< 0.1 dp/мс) идёт с коэффициентом 0.25 для точной доводки
                    val dt = max(1L, ch.uptimeMillis - ch.previousUptimeMillis); val slow = abs(dy) / dt < 0.1f * density
                    cur = (cur - dy * (if (MouseMods.shift) 0.14f else if (slow) 0.25f else 1f) / 150.dp.toPx()).coerceIn(if (binding) -1f else 0f, 1f)   // Shift: точная настройка (÷7)
                    if (binding) bnd?.invoke(cur) else chg(cur)
                }
            }) {
            val s = size.minDimension; val sw = 3.5f.dp.toPx(); val r = s / 2f - 6.dp.toPx(); val c = Offset(s / 2f, s / 2f)
            val tl = Offset(c.x - r, c.y - r); val sz = Size(2f * r, 2f * r); val vv = value.coerceIn(0f, 1f)
            // корпус ручки: тёмный графит в Live 11 / глубокий тёмный в HUD
            drawCircle(Color(0x33000000), r - sw * 0.2f, Offset(c.x, c.y + 1.dp.toPx()))
            drawCircle(if (Pal.live) Color(0xFF3C3C3C) else Color(0xFF16181D), r - sw * 0.9f, c)
            drawCircle(if (Pal.live) Color(0xFF5A5A5A) else Color(0xFF2B2F38), r - sw * 0.9f, c, style = Stroke(1.dp.toPx()))
            // серая подложка 270° и яркая шкала значения
            drawArc(Color(0xFF5C6370), 135f, 270f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            if (bipolar) drawArc(color, 270f, 270f * (vv - 0.5f), false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            else if (vv > 0.004f) drawArc(color, 135f, 270f * vv, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            for ((mc, d) in mods) {
                val lo = (vv - abs(d)).coerceIn(0f, 1f); val hi = (vv + abs(d)).coerceIn(0f, 1f); val rr = r + 4.dp.toPx()
                drawArc(mc, 135f + 270f * lo, max(2f, 270f * (hi - lo)), false, Offset(c.x - rr, c.y - rr), Size(2f * rr, 2f * rr), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            if (bindColor != null) drawCircle(bindColor.copy(alpha = 0.9f), r + 6.dp.toPx(), c, style = Stroke(1.5f.dp.toPx()))
            val a = Math.toRadians((135f + 270f * vv).toDouble())
            drawLine(color, Offset(c.x + (cos(a) * r * 0.30f).toFloat(), c.y + (sin(a) * r * 0.30f).toFloat()), Offset(c.x + (cos(a) * r * 0.78f).toFloat(), c.y + (sin(a) * r * 0.78f).toFloat()), 2.dp.toPx(), cap = StrokeCap.Round)
        }
        Box(Modifier.padding(top = 1.dp).background(if (Pal.live) Pal.field else Color(0xFF0E1014), RoundedCornerShape(2.dp)).border(1.dp, if (Pal.live) Pal.line else Color(0xFF2B2F38), RoundedCornerShape(2.dp)).clickable { open = true }.padding(horizontal = 4.dp, vertical = 1.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 9.sp, color = if (Pal.live) Pal.text else Color(0xFFE6E6E6), maxLines = 1)
        }
        Text(label, fontSize = 9.sp, color = if (Pal.live) Color(0xFF1C1C1C) else Pal.text.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun KnobRows(n: Int, cols: Int, knob: @Composable (Int) -> Unit) {
    for (r in 0 until (n + cols - 1) / cols) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { for (k in 0 until cols) { val i = r * cols + k; if (i < n) knob(i) } }
}

@Composable
fun DeviceCardPublic(title: String, accent: Color, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = DeviceCard(title, accent, modifier, content = content)

@Composable
private fun MidiChainConnector(active: Boolean) {
    Column(
        Modifier.width(12.dp).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val dotCol = if (active) Color(0xFF4FC3FF) else Pal.dim.copy(alpha = 0.45f)
        Box(Modifier.size(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dotCol))
        Spacer(Modifier.height(5.dp))
        Box(Modifier.size(5.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dotCol))
        Spacer(Modifier.height(4.dp))
        Text("›", color = Pal.dim, fontSize = 12.sp)
    }
}

@Composable
private fun AudioChainConnector(level: Float) {
    val lv = level.coerceIn(0f, 1f)
    Column(
        Modifier.width(12.dp).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            for (ch in 0..1) {
                Box(
                    Modifier.width(2.5.dp).height(34.dp).clip(RoundedCornerShape(1.dp))
                        .background(Color(0xFF14171C)).border(0.5.dp, Pal.line, RoundedCornerShape(1.dp)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    if (lv > 0.01f) {
                        val barCol = if (lv > 0.88f) Pal.red else if (lv > 0.65f) Pal.yellow else Pal.green
                        Box(Modifier.fillMaxWidth().fillMaxHeight(lv).background(barCol))
                    }
                }
            }
        }
        Text("›", color = Pal.dim, fontSize = 11.sp)
    }
}

@Composable
private fun DeviceCard(
    title: String,
    accent: Color,
    modifier: Modifier = Modifier,
    power: Boolean? = null,
    onPower: () -> Unit = {},
    collapsible: Boolean = true,
    collapsed: Boolean = false,
    onToggleCollapse: (() -> Unit)? = null,
    header: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    var localCollapsed by remember(title) { mutableStateOf(false) }
    val isCol = if (onToggleCollapse != null) collapsed else localCollapsed
    val toggleCol = onToggleCollapse ?: { localCollapsed = !localCollapsed }

    if (collapsible && isCol) {
        Column(
            Modifier.width(34.dp).fillMaxHeight().background(Pal.panel, RoundedCornerShape(3.dp))
                .border(1.dp, if (power == false) Pal.line else accent.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
                .padding(vertical = 5.dp, horizontal = 3.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (power != null) {
                Box(
                    Modifier.size(13.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (power) Pal.orange else Pal.btn)
                        .border(1.dp, Pal.line, androidx.compose.foundation.shape.CircleShape)
                        .pointerHoverIcon(Cursors.hand).clickable(onClick = onPower)
                )
            } else {
                Box(Modifier.width(14.dp).height(3.dp).background(accent))
            }
            Box(
                Modifier.size(18.dp).clip(RoundedCornerShape(2.dp)).background(Pal.panel2)
                    .clickable(onClick = toggleCol),
                contentAlignment = Alignment.Center
            ) { Text("▶", color = Pal.text, fontSize = 8.sp) }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    title.ifEmpty { "FX" },
                    color = if (power == false) Pal.dim else Pal.text,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.graphicsLayer { rotationZ = -90f }.width(110.dp)
                )
            }
        }
        return
    }

    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(4.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Верхняя полоса акцента устройства в стиле Ableton Live 11
        Box(Modifier.fillMaxWidth().height(2.5.dp).clip(RoundedCornerShape(1.dp)).background(if (power == false) Pal.dim else accent))
        // заголовок в стиле Ableton: кружок-активатор слева, сворачивание ▼, название, затем элементы шапки
        Row(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(3.dp)).background(Pal.panel2).border(0.5.dp, Pal.line, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (power != null) Box(Modifier.size(13.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (power) Pal.orange else Pal.btn).border(1.dp, Pal.line, androidx.compose.foundation.shape.CircleShape).pointerHoverIcon(Cursors.hand).clickable(onClick = onPower))
            else Box(Modifier.width(3.dp).height(14.dp).background(accent))
            if (collapsible) {
                Box(
                    Modifier.size(16.dp).clip(RoundedCornerShape(2.dp)).clickable(onClick = toggleCol),
                    contentAlignment = Alignment.Center
                ) { Text("▼", color = Pal.dim, fontSize = 8.sp) }
            }
            if (title.isNotEmpty()) Text(title, color = if (power == false) Pal.dim else Pal.text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            header()
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            content()
        }
    }
}

// ------------------------------------------------------------------ форматирование параметров эффектов
private class PMap(val lo: Float, val hi: Float, val unit: String, val dec: Int, val exp: Boolean = false)
private fun pmap(type: Int, i: Int): PMap? = when (type) {
    0 -> if (i == 0) PMap(25f, 18000f, "Hz", 0, true) else null
    1 -> when (i) { 0 -> PMap(-60f, 0f, "dB", 1); 2 -> PMap(0.1f, 100f, "ms", 1, true); 3 -> PMap(10f, 1000f, "ms", 0, true); 4 -> PMap(0f, 24f, "dB", 1); else -> null }
    2 -> when (i) { 0, 1, 4 -> PMap(-15f, 15f, "dB", 1); 2 -> PMap(200f, 8000f, "Hz", 0, true); 5 -> PMap(20f, 500f, "Hz", 0, true); else -> null }
    17 -> when (i) { 2, 3, 6, 7 -> PMap(-12f, 12f, "dB", 1); else -> null }
    19 -> when (i) { 1 -> PMap(20f, 20000f, "Hz", 0, true); 2 -> PMap(0.1f, 10f, "", 2, true); 3 -> PMap(-100f, 100f, "%", 0); else -> null }
    20 -> if (i == 2) PMap(0f, 200f, "%", 0) else null
    22 -> if (i == 0) PMap(-12f, 12f, "dB", 1) else null
    21 -> if (i == 6) PMap(0f, 24f, "st", 0) else null
    else -> null
}
private fun pmapVal(m: PMap, v: Float) = if (m.exp) m.lo * (m.hi / m.lo).pow(v.coerceIn(0f, 1f)) else m.lo + (m.hi - m.lo) * v
private fun pmapInv(m: PMap, x: Float) = (if (m.exp) ln(x.coerceIn(m.lo, m.hi) / m.lo) / ln(m.hi / m.lo) else (x - m.lo) / (m.hi - m.lo)).coerceIn(0f, 1f)
private val FILTER_MODES = listOf("LP", "HP", "BP", "Notch")
private val DELAY_DIVS = listOf("1/16", "1/8", "1/8.", "1/4", "1/4.", "1/2", "1 bar")

internal fun fxText(type: Int, i: Int, v: Float): String {
    val us = java.util.Locale.US
    if (type == 0 && i == 2) return FILTER_MODES[min(3, (v * 4f).toInt())]
    if (type == 1 && i == 1) return String.format(us, "%.1f:1", 1f + v * v * 19f)
    if (type == PRO_EQ_TYPE && i == 0) return String.format(us, "%+.1f dB", (v - 0.5f) * 48f)
    if (type == 8 && i == 0) return DELAY_DIVS[min(6, (v * 7f).toInt())]
    stageFxText(type, i, v)?.let { return it }
    val m = pmap(type, i)
    if (m != null) { val x = pmapVal(m, v); return if (m.unit == "Hz" && x >= 1000f) String.format(us, "%.2fk", x / 1000f) else String.format(us, "%.${m.dec}f", x) + (if (m.unit == "Hz") "" else " ${m.unit}") }
    return String.format(us, "%.0f %%", v * 100f)
}
internal fun fxEdit(type: Int, i: Int, v: Float, set: (Float) -> Unit): NumEdit {
    if (type == 1 && i == 1) { val r = 1f + v * v * 19f; return NumEdit(r, 1f, 20f, ":1", 1, 1f, 0.1f) { x -> set(sqrt(((x - 1f) / 19f).coerceIn(0f, 1f))) } }
    if (type == 19 && i == 0) return NumEdit((1 + (v * 31f + 0.5f).toInt()).toFloat(), 1f, 32f, "", 0, 1f, 1f) { x -> set(((x - 1f) / 31f).coerceIn(0f, 1f)) }
    if (type == PRO_EQ_TYPE && i == 0) return NumEdit((v - 0.5f) * 48f, -24f, 24f, "dB", 1, 1f, 0.1f) { x -> set((x / 48f + 0.5f).coerceIn(0f, 1f)) }
    val m = pmap(type, i)
    if (m != null) return NumEdit(pmapVal(m, v), m.lo, m.hi, m.unit, m.dec, (m.hi - m.lo) / 20f, (m.hi - m.lo) / 200f) { x -> set(pmapInv(m, x)) }
    return NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> set(x / 100f) }
}

// ------------------------------------------------------------------ интерактивные графики
private fun dbY(db: Float, lo: Float, hi: Float, h: Float) = h * (1f - (db - lo) / (hi - lo))

/** Частотная кривая Filter: тяните точку - X это Cutoff, Y это Resonance. */
@Composable
private fun FilterGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    Canvas(Modifier.fillMaxWidth().height(90.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        fun set(o: Offset) { cur.setFx(tt, slot, 0, (o.x / size.width).coerceIn(0f, 1f)); cur.setFx(tt, slot, 1, (1f - o.y / size.height).coerceIn(0f, 1f)) }
        detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        val w = size.width; val h = size.height
        val cut = 25f * 720f.pow(p[0].coerceIn(0f, 1f)); val q = 0.6f + p[1] * p[1] * 14f; val mode = min(3, (p[2] * 4f).toInt())
        drawLine(Pal.panel2, Offset(0f, dbY(0f, -30f, 24f, h)), Offset(w, dbY(0f, -30f, 24f, h)), 1f)
        val path = Path(); val n = 120
        for (i in 0..n) {
            val x01 = i / n.toFloat(); val f = 25f * 720f.pow(x01); val x = f / cut; val re = 1f - x * x; val im = x / q; val den = sqrt(re * re + im * im).coerceAtLeast(1e-4f)
            val mag = when (mode) { 0 -> 1f / den; 1 -> x * x / den; 2 -> (x / q) / den; else -> abs(re) / den }
            val db = (20f * log10(mag.coerceAtLeast(1e-4f))).coerceIn(-30f, 24f); val y = dbY(db, -30f, 24f, h)
            if (i == 0) path.moveTo(0f, y) else path.lineTo(w * x01, y)
        }
        drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
        drawCircle(Pal.text, 6.dp.toPx(), Offset(w * p[0].coerceIn(0f, 1f), h * (1f - p[1].coerceIn(0f, 1f))), style = Stroke(2.dp.toPx()))
    }
}

/** Кривая EQ (приближённая): три точки - Low shelf, Mid peak (X это частота), High shelf; Y это усиление +-15 dB. */
@Composable
private fun EqGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t); val pp by rememberUpdatedState(p)
    fun fx01(f: Float) = (ln(f / 20f) / ln(1000f)).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxWidth().height(90.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        var which = 0
        fun set(o: Offset) {
            val g = (1f - o.y / size.height).coerceIn(0f, 1f)
            when (which) { 0 -> cur.setFx(tt, slot, 0, g); 2 -> cur.setFx(tt, slot, 4, g)
                else -> { cur.setFx(tt, slot, 1, g); val f = 20f * 1000f.pow((o.x / size.width).coerceIn(0f, 1f)); cur.setFx(tt, slot, 2, (ln(f.coerceIn(200f, 8000f) / 200f) / ln(40f)).coerceIn(0f, 1f)) } }
        }
        detectDragGestures(onDragStart = { o ->
            val xs = floatArrayOf(fx01(120f) * size.width, fx01(200f * 40f.pow(pp[2])) * size.width, fx01(6000f) * size.width)
            which = xs.indices.minByOrNull { abs(xs[it] - o.x) } ?: 1; set(o)
        }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        val w = size.width; val h = size.height
        val gl = (p[0] - 0.5f) * 30f; val gm = (p[1] - 0.5f) * 30f; val gh = (p[4] - 0.5f) * 30f; val fm = 200f * 40f.pow(p[2]); val qm = 0.3f + p[3] * 4f
        drawLine(Pal.panel2, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
        val path = Path(); val n = 120
        for (i in 0..n) {
            val x01 = i / n.toFloat(); val f = 20f * 1000f.pow(x01)
            val lo = gl / (1f + (f / 120f) * (f / 120f)); val hi = gh * ((f / 6000f) * (f / 6000f)) / (1f + (f / 6000f) * (f / 6000f))
            val sg = 0.7f / qm; val z = ln(f / fm) / ln(2f); val mid = gm * exp(-0.5f * (z / sg) * (z / sg))
            val y = dbY((lo + mid + hi).coerceIn(-15f, 15f), -15f, 15f, h); if (i == 0) path.moveTo(0f, y) else path.lineTo(w * x01, y)
        }
        drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
        val pts = listOf(Offset(w * fx01(120f), dbY(gl.coerceIn(-15f, 15f), -15f, 15f, h)), Offset(w * fx01(fm), dbY(gm.coerceIn(-15f, 15f), -15f, 15f, h)), Offset(w * fx01(6000f), dbY(gh.coerceIn(-15f, 15f), -15f, 15f, h)))
        for (o in pts) drawCircle(Pal.text, 6.dp.toPx(), o, style = Stroke(2.dp.toPx()))
    }
}

/** Компрессор: слева передаточная кривая (тяните: X = Threshold, Y = Ratio), справа бегущая кривая Gain Reduction во времени и столбик GR. */
@Composable
private fun CompGraph(ui: UiState, t: TrackUi, slot: Int, p: FloatArray, isComp: Boolean) {
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    val hist = remember(t.id, slot) { FloatArray(200) }; val hp = remember(t.id, slot) { IntArray(1) }   // не State: запись в draw-фазе не должна инвалидировать кадр
    Canvas(Modifier.fillMaxWidth().height(96.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
        val tw = (size.width - 16.dp.toPx()) * 0.4f
        fun set(o: Offset) { if (!isComp || o.x > tw) return; cur.setFx(tt, slot, 0, (o.x / tw).coerceIn(0f, 1f)); cur.setFx(tt, slot, 1, (1f - o.y / size.height).coerceIn(0f, 1f)) }
        detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
    }) {
        ui.tick
        val full = size.width - 16.dp.toPx(); val tw = full * 0.4f; val h = size.height
        val grNow = ui.fxm[slot]
        hp[0] = (hp[0] + 1) % hist.size; hist[hp[0]] = grNow; val head = hp[0]
        if (isComp) {
            val th = -60f + p[0] * 60f; val ratio = 1f + p[1] * p[1] * 19f
            drawLine(Pal.panel2, Offset(0f, h), Offset(tw, 0f), 1f)
            val path = Path(); val n = 40
            for (i in 0..n) {
                val din = -60f + 60f * i / n; val over = din - th
                val gr = if (over > 3f) over * (1f - 1f / ratio) else if (over > -3f) { val k = over + 3f; k * k / 12f * (1f - 1f / ratio) } else 0f
                val y = h * (1f - (din - gr + 60f) / 60f).coerceIn(0f, 1f); val x = tw * i / n
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, Pal.yellow, style = Stroke(2.dp.toPx()))
            drawLine(Pal.red.copy(alpha = 0.6f), Offset(tw * (th + 60f) / 60f, 0f), Offset(tw * (th + 60f) / 60f, h), 1f)
        }
        // бегущая кривая GR: самое свежее справа, шкала 0..24 дБ вниз
        val x0 = tw + 8.dp.toPx(); val gw = full - tw - 8.dp.toPx(); val n = hist.size
        drawLine(Pal.panel2, Offset(x0, 0f), Offset(x0 + gw, 0f), 1f)
        for (k in 1..3) drawLine(Pal.panel2.copy(alpha = 0.5f), Offset(x0, h * k / 4f), Offset(x0 + gw, h * k / 4f), 1f)
        val fill = Path(); fill.moveTo(x0, 0f); val line = Path()
        for (i in 0 until n) {
            val v = hist[(head + 1 + i) % n]; val y = h * (v / 24f).coerceIn(0f, 1f); val x = x0 + gw * i / (n - 1f)
            fill.lineTo(x, y); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        fill.lineTo(x0 + gw, 0f); fill.close()
        drawPath(fill, Pal.red.copy(alpha = 0.25f)); drawPath(line, Pal.red, style = Stroke(1.6.dp.toPx()))
        val gr = (grNow / 24f).coerceIn(0f, 1f)
        drawRect(Pal.panel2, Offset(full + 4.dp.toPx(), 0f), Size(10.dp.toPx(), h)); drawRect(Pal.red, Offset(full + 4.dp.toPx(), 0f), Size(10.dp.toPx(), h * gr))
    }
}

/** OTT: индикаторы усиления трёх полос (вниз - сжатие, вверх - подъём) и ext-ручки: Mid gain, кроссоверы, Dry. */
@Composable
private fun OttPanel(ui: UiState, t: TrackUi, slot: Int) {
    val buf = remember(t.id, slot) { FloatArray(136) }
    Canvas(Modifier.fillMaxWidth().height(64.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        ui.tick; Native.fxExt(t.id, slot, buf)
        val w = size.width; val h = size.height; val bw = w / 3f; val mid = h / 2f
        drawLine(Pal.panel2, Offset(0f, mid), Offset(w, mid), 1f)
        for (b in 0 until 3) {
            val g = buf[100 + b].coerceIn(-24f, 24f); val x = bw * b + 8.dp.toPx(); val ww = bw - 16.dp.toPx(); val len = h / 2f * abs(g) / 24f
            drawRect(if (g < 0f) Pal.red else Pal.green, Offset(x, if (g < 0f) mid else mid - len), androidx.compose.ui.geometry.Size(ww, len))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { for (n in listOf("LOW", "MID", "HIGH")) Text(n, color = Pal.dim, fontSize = 9.sp) }
    val x = FloatArray(8) { t.cfg[176 + slot * 8 + it] }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Knob("Mid gain", x[0] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%+.1f dB", x[0] * 12f), Pal.yellow, { set(0, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(x[0] * 12f, -12f, 12f, "dB", 1, 1f, 0.1f) { v -> set(0, v / 12f) })
        Knob("X-over L", x[1] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%.0f Hz", 88f * 3f.pow(x[1])), Pal.yellow, { set(1, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(88f * 3f.pow(x[1]), 30f, 260f, "Hz", 0, 10f, 1f) { v -> set(1, (ln(v / 88f) / ln(3f)).coerceIn(-1f, 1f)) })
        Knob("X-over H", x[2] * 0.5f + 0.5f, String.format(java.util.Locale.US, "%.0f Hz", 2500f * 3f.pow(x[2])), Pal.yellow, { set(2, it * 2f - 1f) }, default = 0.5f, bipolar = true, edit = NumEdit(2500f * 3f.pow(x[2]), 830f, 7500f, "Hz", 0, 100f, 10f) { v -> set(2, (ln(v / 2500f) / ln(3f)).coerceIn(-1f, 1f)) })
        Knob("Dry", x[3], String.format(java.util.Locale.US, "%.0f%%", x[3] * 100f), Pal.yellow, { set(3, it) }, default = 0f, edit = NumEdit(x[3] * 100f, 0f, 100f, "%", 0, 5f, 1f) { v -> set(3, v / 100f) })
    }
}

/** Внешний сайдчейн компрессора (ext-параметры FX): источник, Pre/Post, фильтр детектора, Listen, режим детектора. */
@Composable
private fun SidechainPanel(ui: UiState, t: TrackUi, slot: Int) {
    val x = FloatArray(8) { t.cfg[176 + slot * 8 + it] }
    val others = ui.tracks.filter { it.id != t.id }
    val srcIdx = if (x[0] < 1f) 0 else others.indexOfFirst { it.id == x[0].toInt() - 1 } + 1
    val names = listOf(L("Выкл (внутренний)", "Off (internal)")) + others.map { it.name }
    val set = { i: Int, v: Float -> ui.setFxExt(t, slot, i, v) }
    val fHz = 20f * 500f.pow(x[3].coerceIn(0f, 1f)); val q = 0.5f + x[4].coerceIn(0f, 1f) * 7.5f
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("SC", color = Pal.dim, fontSize = 10.sp)
            Chooser(names, srcIdx, { i -> set(0, if (i == 0) 0f else (others[i - 1].id + 1).toFloat()) }, Modifier.weight(1f))
            if (srcIdx > 0) Btn(if (x[1] > 0.5f) "Post" else "Pre", x[1] > 0.5f, Modifier.width(44.dp).height(26.dp), Pal.green) { set(1, if (x[1] > 0.5f) 0f else 1f) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Chooser(listOf("SC Off", "LP", "BP", "HP"), x[2].toInt().coerceIn(0, 3), { set(2, it.toFloat()) }, Modifier.width(74.dp))
            Chooser(listOf("Peak", "RMS", "Lookahead"), x[6].toInt().coerceIn(0, 2), { set(6, it.toFloat()) }, Modifier.weight(1f))
            Btn("Listen 🎧", x[5] > 0.5f, Modifier.width(80.dp).height(26.dp), Pal.orange) { set(5, if (x[5] > 0.5f) 0f else 1f) }
        }
        if (x[2] >= 1f) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Knob("SC Freq", x[3], hzTextRack(fHz), Pal.yellow, { set(3, it) }, default = 0.5f, edit = NumEdit(fHz, 20f, 10000f, "Hz", 0, 100f, 10f) { h -> set(3, (ln(h / 20f) / ln(500f)).coerceIn(0f, 1f)) })
            Knob("SC Q", x[4], String.format(java.util.Locale.US, "%.1f", q), Pal.yellow, { set(4, it) }, default = 0.1f, edit = NumEdit(q, 0.5f, 8f, "", 1, 0.5f, 0.1f) { v -> set(4, ((v - 0.5f) / 7.5f).coerceIn(0f, 1f)) })
        }
    }
}
private fun hzTextRack(h: Float) = if (h >= 1000f) String.format(java.util.Locale.US, "%.2f kHz", h / 1000f) else String.format(java.util.Locale.US, "%.0f Hz", h)

/** Повторы Delay: амплитуды эхо с учётом Feedback и ping-pong. */
@Composable
private fun DelayGraph(p: FloatArray) {
    Canvas(Modifier.fillMaxWidth().height(60.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        val w = size.width; val h = size.height; val fb = p[1] * 0.92f; val pp = p[3] > 0.5f
        for (i in 0 until 8) { val a = fb.pow(i.toFloat()); val x = w * (0.04f + 0.115f * i); val bh = (h - 8f) * 0.5f * a + 2f; val up = !pp || i % 2 == 0
            drawRect(if (up) Pal.yellow else Pal.green, Offset(x, if (up) h / 2f - bh else h / 2f), Size(8.dp.toPx(), bh)) }
        drawLine(Pal.panel2, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
    }
}

/** Хвост Reverb: длина от Size, срез верха от Damp. */
@Composable
private fun ReverbGraph(p: FloatArray) {
    Canvas(Modifier.fillMaxWidth().height(60.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
        val w = size.width; val h = size.height; val len = 0.25f + p[0] * 0.75f; val damp = p[1]
        val n = 48
        for (i in 0 until n) { val x01 = i / n.toFloat(); if (x01 > len) break
            val env = exp(-3.2f * x01 / len); val jitter = 0.55f + 0.45f * abs(sin(i * 12.9898f)); val bh = (h - 6f) * env * jitter * (1f - damp * 0.5f * x01)
            drawRect(Pal.green.copy(alpha = 0.85f), Offset(w * x01, h - bh), Size(max(1.5f, w / n - 1f), bh)) }
    }
}

// ------------------------------------------------------------------ карточки устройств

@Composable
private fun FxExpandedDialog(ui: UiState, t: TrackUi, slot: Int, onClose: () -> Unit) {
    val c = t.cfg; val type = c[fxTypeIdx(slot)].toInt()
    if (type < 0) { onClose(); return }
    val p = FloatArray(8) { c[fxParamIdx(slot, it)] }
    val title = Names.fx.getOrElse(type) { "Effect" }
    LiveDialog("$title — ${t.name}", onClose, accent = Pal.yellow, width = if (type == PRO_EQ_TYPE) 780.dp else 620.dp, wide = type == PRO_EQ_TYPE, actions = {
        Btn(L("Закрыть", "Close"), true, Modifier.width(76.dp).height(26.dp), Pal.orange) { onClose() }
    }) {
        when (type) {
            0 -> FilterGraph(ui, t, slot, p)
            2 -> EqGraph(ui, t, slot, p)
            1 -> CompGraph(ui, t, slot, p, true)
            11 -> CompGraph(ui, t, slot, p, false)
            8 -> DelayGraph(p)
            9 -> ReverbGraph(p)
            17 -> OttPanel(ui, t, slot)
            18 -> MultiFxPanel(ui, t, slot)
            19 -> DisperserPanel(ui, t, slot, p)
            20 -> MorphRackPanel(ui, t, slot, p)
            21 -> BeatRepeatPanel(ui, t, slot, p)
            22 -> VocalStripPanel(ui, t, slot)
            23 -> Eq8Panel(ui, t, slot)
            24 -> LoopletPanel(ui, t, slot)
            25 -> MbRackPanel(ui, t, slot)
            26 -> S4brPanel(ui, t, slot, p, null, expanded = true)
            PRO_EQ_TYPE -> EqProPanel(ui, t, slot)
            else -> FxRichDisplay(ui, t, slot, type, p)
        }
        val names = if (type == PRO_EQ_TYPE) emptyList() else Names.fxParams.getOrNull(type) ?: emptyList()
        if (names.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in names.indices) {
                    val v = p[i]; val set = { x: Float -> ui.setFx(t, slot, i, x) }
                    Knob(names[i], v, fxText(type, i, v), Pal.yellow, set, edit = fxEdit(type, i, v, set), knob = 46.dp)
                }
            }
        }
    }
}

@Composable
private fun FxCard(ui: UiState, t: TrackUi, slot: Int) {
    val c = t.cfg; val type = c[fxTypeIdx(slot)].toInt(); val on = c[fxOnIdx(slot)] > 0.5f
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    val p = FloatArray(8) { c[fxParamIdx(slot, it)] }
    var expanded by remember(t.id, slot) { mutableStateOf(false) }
    if (expanded && type >= 0) FxExpandedDialog(ui, t, slot) { expanded = false }
    DeviceCard(if (type < 0) "FX ${slot + 1}" else "", if (type >= 0 && on) Pal.yellow else Pal.dim, Modifier.width(if (type == 24) 480.dp else if (type == 22 || type == 23 || type == 25 || type == PRO_EQ_TYPE) 430.dp else if (type == 21) 384.dp else if (type == 26) 388.dp else if (type == 18) 372.dp else if (type >= 19) 352.dp else 284.dp), power = if (type >= 0) on else null, onPower = { ui.bypassFx(t, slot, !on) }, header = {
        Chooser(listOf("— empty —") + Names.fx, type + 1, { ui.setFxType(t, slot, it - 1) }, Modifier.width(104.dp))
        if (type >= 0) Btn("⤢", false, Modifier.size(22.dp), Pal.blue) { expanded = true }
    }) {
        if (type < 0) { Text(L("Пустой слот: выберите эффект", "Empty slot: pick an effect"), color = Pal.dim, fontSize = 10.sp); return@DeviceCard }
        when (type) { 0 -> FilterGraph(ui, t, slot, p); 2 -> EqGraph(ui, t, slot, p); 1 -> CompGraph(ui, t, slot, p, true); 11 -> CompGraph(ui, t, slot, p, false); 8 -> DelayGraph(p); 9 -> ReverbGraph(p) }
        if (type == 1) SidechainPanel(ui, t, slot)
        if (type == 17) OttPanel(ui, t, slot)
        if (type == 18) MultiFxPanel(ui, t, slot)
        if (type == 19) DisperserPanel(ui, t, slot, p)
        if (type == 20) MorphRackPanel(ui, t, slot, p)
        if (type == 21) BeatRepeatPanel(ui, t, slot, p)
        if (type == 22) VocalStripPanel(ui, t, slot)
        if (type == 23) Eq8Panel(ui, t, slot)
        if (type == 24) LoopletPanel(ui, t, slot)
        if (type == 25) MbRackPanel(ui, t, slot)
        if (type == 26) { S4brPanel(ui, t, slot, p, bindCol, expanded = false); return@DeviceCard }
        if (type == PRO_EQ_TYPE) ProEqMini(ui, t, slot)
        FxRichDisplay(ui, t, slot, type, p)
        val names = if (type == PRO_EQ_TYPE) emptyList() else Names.fxParams.getOrNull(type) ?: emptyList()
        if (names.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (hasCustomFxPanel(type)) "Controls" else "Process & Output", fontSize = 9.sp, color = Pal.dim)
                KnobRows(names.size, 4) { i ->
                    val v = p[i]; val set = { x: Float -> ui.setFx(t, slot, i, x) }
                    Knob(names[i], v, fxText(type, i, v), Pal.yellow, set, default = if (type == 2 && i in intArrayOf(0, 1, 4)) 0.5f else null, edit = fxEdit(type, i, v, set),
                        mods = ui.modsOn(t, 6, slot, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 6, slot, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 6, slot, i, d) }, knob = 38.dp)
                }
            }
        }
    }
}


private fun samplerText(i: Int, v: Float): String {
    val us = java.util.Locale.US
    return when (i) {
        0, 1, 12, 13 -> String.format(us, "%.0f %%", v * 100f)
        2 -> String.format(us, "%+.1f st", (v - 0.5f) * 48f)
        3 -> { val hz = 25f * 720f.pow(v.coerceIn(0f, 1f)); if (hz >= 1000f) String.format(us, "%.2fk", hz / 1000f) else String.format(us, "%.0f Hz", hz) }
        4, 5, 8 -> String.format(us, "%.0f %%", v * 100f)
        6, 7, 9 -> { val ms = 1f * 4000f.pow(v.coerceIn(0f, 1f)); if (ms >= 1000f) String.format(us, "%.2f s", ms / 1000f) else String.format(us, "%.0f ms", ms) }
        10 -> faderDb(v) + " dB"
        else -> String.format(us, "%.0f %%", v * 100f)
    }
}

@Composable
private fun GenomePanel(ui: UiState, t: TrackUi, bindCol: Color?) {
    val c = t.cfg
    val ext = remember(t.id) { FloatArray(640) }
    ui.tick
    Native.instExt(t.id, ext)

    val branchSel = ext[24].roundToInt().let { if (it in 0..11) it else -1 }
    val seedId = ext[25].toInt().coerceAtLeast(1)
    val bgCol = if (Pal.live) Color(0xFF171B1E) else Color(0xFF0A0D10)
    val accentMint = Color(0xFF52E3A6)
    val accentAmber = Color(0xFFFFB84D)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn("New Seed", false, Modifier.width(68.dp).height(22.dp), accentMint) {
                val rnd = ((System.nanoTime() xor (seedId * 2654435761L)) and 0xFFFFL).toFloat() + 1f
                ui.setExt(t, 30, rnd)
            }
            Btn("Mutate", false, Modifier.width(56.dp).height(22.dp), accentAmber) {
                ui.setExt(t, 31, 0.22f)
            }
            Btn("Plant", branchSel >= 0, Modifier.width(52.dp).height(22.dp), Pal.orange) {
                if (branchSel >= 0) ui.setExt(t, 32, branchSel.toFloat())
            }
            Spacer(Modifier.weight(1f))
            val tag = if (branchSel >= 0) "Branch #${branchSel + 1}" else "Seed #$seedId"
            Text(tag, fontSize = 9.sp, color = if (branchSel >= 0) accentAmber else accentMint, maxLines = 1)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            // Интерактивный органический сад: центральное Семя + 12 радиальных ветвей-мутантов
            Box(
                Modifier.width(154.dp).height(118.dp).clip(RoundedCornerShape(4.dp))
                    .background(bgCol).border(1.dp, Pal.line, RoundedCornerShape(4.dp))
                    .pointerInput(t.id) {
                        detectTapGestures { pos ->
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.5f
                            val dx = pos.x - cx
                            val dy = pos.y - cy
                            val dist = sqrt(dx * dx + dy * dy)
                            val maxR = min(cx, cy) - 10.dp.toPx()
                            var picked = -1
                            if (dist > 14.dp.toPx()) {
                                var bestD = 18.dp.toPx()
                                for (k in 0 until 12) {
                                    var diff = 0f
                                    for (g in 0 until 8) {
                                        diff += abs(ext[100 + k * 24 + g] - ext[g])
                                    }
                                    val lenNorm = (0.42f + (diff / 8f) * 1.45f).coerceIn(0.38f, 0.96f)
                                    val ang = (k * (2.0 * PI / 12.0) - PI / 2.0) + (ext[100 + k * 24 + 4] - 0.5f) * 0.24
                                    val bx = cx + (cos(ang) * maxR * lenNorm).toFloat()
                                    val by = cy + (sin(ang) * maxR * lenNorm).toFloat()
                                    val d = sqrt((pos.x - bx) * (pos.x - bx) + (pos.y - by) * (pos.y - by))
                                    if (d < bestD) { bestD = d; picked = k }
                                }
                            }
                            ui.setExt(t, 24, picked.toFloat())
                            // Короткий превью-импульс при выборе семени или ветви
                            Native.cmd(Native.OP_NOTE_ON, t.id, 60, 0, 0.78f, 0f)
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val maxR = min(cx, cy) - 10.dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.05f), maxR * 0.52f, Offset(cx, cy), style = Stroke(1f))
                    drawCircle(Color.White.copy(alpha = 0.05f), maxR * 0.92f, Offset(cx, cy), style = Stroke(1f))

                    for (k in 0 until 12) {
                        var diff = 0f
                        for (g in 0 until 8) {
                            diff += abs(ext[100 + k * 24 + g] - ext[g])
                        }
                        val lenNorm = (0.42f + (diff / 8f) * 1.45f).coerceIn(0.38f, 0.96f)
                        val ang = (k * (2.0 * PI / 12.0) - PI / 2.0) + (ext[100 + k * 24 + 4] - 0.5f) * 0.24
                        val bx = cx + (cos(ang) * maxR * lenNorm).toFloat()
                        val by = cy + (sin(ang) * maxR * lenNorm).toFloat()

                        val isSel = branchSel == k
                        val fmGene = ext[100 + k * 24 + 1]
                        val nodeCol = when {
                            isSel -> accentAmber
                            fmGene > 0.55f -> Color(0xFF4ADEDE)
                            else -> accentMint
                        }

                        // Органический изогнутый стебель ветви
                        val perp = ang + PI * 0.5
                        val bend = (ext[100 + k * 24 + 2] - 0.5f) * 14.dp.toPx()
                        val mx = (cx + bx) * 0.5f + (cos(perp) * bend).toFloat()
                        val my = (cy + by) * 0.5f + (sin(perp) * bend).toFloat()
                        val stem = Path().apply {
                            moveTo(cx, cy)
                            quadraticBezierTo(mx, my, bx, by)
                        }
                        drawPath(stem, nodeCol.copy(alpha = if (isSel) 0.95f else 0.42f), style = Stroke(if (isSel) 2.2.dp.toPx() else 1.3.dp.toPx()))
                        drawCircle(nodeCol, if (isSel) 5.dp.toPx() else 3.4.dp.toPx(), Offset(bx, by))
                        if (isSel) {
                            drawCircle(Color.White, 2.dp.toPx(), Offset(bx, by))
                        }
                    }

                    // Центральное Семя (Seed Core)
                    val seedActive = branchSel < 0
                    drawCircle(if (seedActive) accentMint else Color(0xFF2B353B), 8.5.dp.toPx(), Offset(cx, cy))
                    drawCircle(if (seedActive) Color.White else accentMint.copy(alpha = 0.75f), 4.dp.toPx(), Offset(cx, cy))
                }
            }

            // 5 макро-регуляторов Genome справа от радара
            val names = Names.instParams.getOrNull(9) ?: listOf("Atonality", "Release", "Tone", "Tuning", "Volume")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (i in 0 until min(3, names.size)) {
                        val v = c[25 + i]
                        val txt = when (i) {
                            1 -> "${(20f * 200f.pow(v)).roundToInt()} ms"
                            else -> "${(v * 100f).roundToInt()}%"
                        }
                        Knob(names[i], v, txt, if (i == 0) accentMint else accentAmber, { ui.setInst(t, i, it) },
                            mods = ui.modsOn(t, 5, 0, i), bindColor = bindCol,
                            bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 5, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 5, 0, i, d) }, knob = 40.dp)
                    }
                }
                Row(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (i in 3 until min(5, names.size)) {
                        val v = c[25 + i]
                        val txt = when (i) {
                            3 -> String.format(java.util.Locale.US, "%+.0f ct", (v - 0.5f) * 200f)
                            else -> String.format(java.util.Locale.US, "%.1f dB", (v - 0.8f) * 30f)
                        }
                        Knob(names[i], v, txt, Pal.orange, { ui.setInst(t, i, it) },
                            mods = ui.modsOn(t, 5, 0, i), bindColor = bindCol,
                            bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 5, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 5, 0, i, d) }, knob = 40.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SamplerWaveView(
    ui: UiState,
    t: TrackUi,
    ext: FloatArray,
    mode: Int,
    startV: Float,
    loopOn: Boolean,
    endV: Float,
    waveHeightDp: Int
) {
    val hasWave = ext[0] > 0.5f
    val playPos = ext[1]
    val sliceCount = ext[2].toInt().coerceIn(0, 64)
    val playingSlice = ext[196].toInt()
    var activeSlice by remember(t.id) { mutableIntStateOf(-1) }
    var zoom by remember(t.id) { mutableFloatStateOf(1f) }
    var viewStart by remember(t.id) { mutableFloatStateOf(0f) }

    val viewSpan = (1f / zoom).coerceIn(0.05f, 1f)
    val maxScroll = (1f - viewSpan).coerceAtLeast(0f)
    if (viewStart > maxScroll) viewStart = maxScroll

    fun normToScreen(nx: Float, w: Float): Float = ((nx - viewStart) / viewSpan) * w
    fun screenToNorm(sx: Float, w: Float): Float = (viewStart + (sx / w.coerceAtLeast(1f)) * viewSpan).coerceIn(0f, 1f)

    val smpName = when {
        t.sampleSrc.isNotEmpty() -> android.net.Uri.decode(t.sampleSrc).substringAfterLast('/').substringAfterLast(':')
        t.samplerFrom != null -> L("Сэмпл из клипа (Slice/Audio)", "Clip Sample (Slice/Audio)")
        hasWave -> L("Загруженный сэмпл", "Loaded Sample")
        else -> L("Нет сэмпла — нажмите Браузер", "No sample — click Browser")
    }

    Box(
        Modifier.fillMaxWidth().height(waveHeightDp.dp).clip(RoundedCornerShape(3.dp))
            .background(if (Pal.live) Color(0xFF1F2228) else Color(0xFF0A0D12))
            .border(1.dp, Pal.line, RoundedCornerShape(3.dp))
            .pointerInput(t.id, mode, sliceCount, zoom, viewStart) {
                detectTapGestures { o ->
                    if (mode == 2 && sliceCount > 0) {
                        val nx = screenToNorm(o.x, size.width.toFloat())
                        var hit = 0
                        for (si in 0 until sliceCount) {
                            if (nx >= ext[4 + si]) hit = si
                        }
                        Native.cmd(Native.OP_NOTE_ON, t.id, 36 + hit, 0, 0.9f, 0f)
                    }
                }
            }
            .pointerInput(t.id, mode, sliceCount, zoom, viewStart) {
                var dragTarget = 0
                var lastX = 0f
                detectDragGestures(
                    onDragStart = { o ->
                        lastX = o.x
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val topStrip = 18.dp.toPx()
                        if (o.y <= topStrip && zoom > 1.01f) {
                            dragTarget = 2
                            activeSlice = -1
                            return@detectDragGestures
                        }
                        var pickedSlice = -1
                        if (mode == 2 && sliceCount > 0) {
                            var bestDist = 16.dp.toPx()
                            for (si in 0 until sliceCount) {
                                val sp = ext[4 + si]
                                if (sp in 0f..1f) {
                                    val sx = normToScreen(sp, w)
                                    val d = abs(o.x - sx)
                                    if (d < bestDist) { bestDist = d; pickedSlice = si }
                                }
                            }
                        }
                        if (pickedSlice >= 0) {
                            dragTarget = 10 + pickedSlice
                            activeSlice = pickedSlice
                        } else {
                            activeSlice = -1
                            val dStart = abs(o.x - normToScreen(startV, w))
                            val dEnd = abs(o.x - normToScreen(endV, w))
                            dragTarget = if (dStart <= dEnd) 0 else 1
                        }
                    },
                    onDragEnd = { activeSlice = -1 },
                    onDragCancel = { activeSlice = -1 }
                ) { ch, _ ->
                    ch.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    if (dragTarget == 2) {
                        val dx = ch.position.x - lastX
                        lastX = ch.position.x
                        viewStart = (viewStart - (dx / w) * viewSpan).coerceIn(0f, maxScroll)
                        return@detectDragGestures
                    }
                    val x = screenToNorm(ch.position.x, w)
                    when {
                        dragTarget >= 10 -> {
                            val si = dragTarget - 10
                            val lo = if (si > 0) ext[4 + si - 1] + 0.004f else 0f
                            val hi = if (si + 1 < sliceCount) ext[4 + si + 1] - 0.004f else 0.996f
                            ui.setExt(t, 4 + si, x.coerceIn(lo, max(lo, hi)))
                        }
                        dragTarget == 0 -> ui.setInst(t, 0, min(x, endV - 0.01f))
                        else -> ui.setInst(t, 12, max(x, startV + 0.01f))
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val topH = 18.dp.toPx()
            val waveTop = topH + 2f
            val waveH = max(8f, h - waveTop - 2f)
            val midY = waveTop + waveH * 0.5f
            val x0 = normToScreen(startV, w)
            val x1 = normToScreen(endV, w)

            drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, midY), Offset(w, midY), 1f)

            if (hasWave) {
                for (k in 0 until 128) {
                    val normK = (k + 0.5f) / 128f
                    if (normK < viewStart - 0.02f || normK > viewStart + viewSpan + 0.02f) continue
                    val bx = normToScreen(normK, w)
                    val inRegion = normK in startV..endV
                    val amp = ext[68 + k].coerceIn(0.02f, 1f)
                    val halfBar = amp * (waveH * 0.46f)
                    val barCol = if (inRegion) Pal.orange else Pal.orange.copy(alpha = 0.24f)
                    val barW = max(1.6f, (w / (128f * viewSpan)) * 0.72f)
                    drawLine(barCol, Offset(bx, midY - halfBar), Offset(bx, midY + halfBar), barW)
                }
            } else {
                for (k in 0 until 64) {
                    val bx = w * (k + 0.5f) / 64f
                    val amp = (0.14f + 0.22f * abs(sin(k * 0.35f))).coerceIn(0.05f, 0.4f)
                    drawLine(Pal.dim.copy(alpha = 0.28f), Offset(bx, midY - amp * waveH * 0.4f), Offset(bx, midY + amp * waveH * 0.4f), 1.5f)
                }
            }

            if (x0 > 0f) drawRect(Color.Black.copy(alpha = 0.48f), Offset(0f, topH), Size(min(w, x0), h - topH))
            if (x1 < w) drawRect(Color.Black.copy(alpha = 0.48f), Offset(max(0f, x1), topH), Size(max(0f, w - max(0f, x1)), h - topH))
            if (mode == 0 && loopOn && x1 > x0) {
                drawRect(Pal.blue.copy(alpha = 0.12f), Offset(max(0f, x0), topH), Size(min(w, x1) - max(0f, x0), h - topH))
            }

            if (mode == 2 && sliceCount > 0) {
                if (playingSlice in 0 until sliceCount) {
                    val sx0 = normToScreen(ext[4 + playingSlice].coerceIn(0f, 1f), w)
                    val sx1 = normToScreen((if (playingSlice + 1 < sliceCount) ext[4 + playingSlice + 1] else 1f).coerceIn(0f, 1f), w)
                    if (sx1 > sx0) {
                        drawRect(Color(0xFF38E8FF).copy(alpha = 0.22f), Offset(max(0f, sx0), topH), Size(min(w, sx1) - max(0f, sx0), h - topH))
                    }
                }
                for (si in 0 until sliceCount) {
                    val sp = ext[4 + si]
                    if (sp in 0f..1f) {
                        val sx = normToScreen(sp, w)
                        if (sx in -8f..(w + 8f)) {
                            val isSel = si == activeSlice || si == playingSlice
                            val sCol = if (si == activeSlice) Pal.orange else Color(0xFF38E8FF).copy(alpha = if (isSel) 1f else 0.85f)
                            drawLine(sCol, Offset(sx, topH), Offset(sx, h), if (isSel) 2.2f else 1.3f)
                            drawRect(sCol, Offset(sx - 3.dp.toPx(), topH), Size(6.dp.toPx(), 6.dp.toPx()))
                        }
                    }
                }
            }

            val fw = 12.dp.toPx(); val fh = 11.dp.toPx()
            if (x0 in -12f..(w + 12f)) {
                drawLine(Pal.green, Offset(x0, topH), Offset(x0, h), 2f)
                drawRect(Pal.green, Offset(x0, topH), Size(fw, fh))
            }
            if (x1 in -12f..(w + 12f)) {
                drawLine(Pal.red, Offset(x1, topH), Offset(x1, h), 2f)
                drawRect(Pal.red, Offset(x1 - fw, topH), Size(fw, fh))
            }

            if (playPos in 0f..1f) {
                val px = normToScreen(playPos, w)
                if (px in 0f..w) drawLine(Color.White, Offset(px, topH), Offset(px, h), 1.8f)
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.68f)).padding(horizontal = 5.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(smpName, color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val infoTag = if (mode == 2 && sliceCount > 0) "S:$sliceCount  " else if (mode == 0 && loopOn) "LOOP  " else ""
            Text("${infoTag}${(startV * 100).roundToInt()}–${(endV * 100).roundToInt()}%", color = Color(0xFFCCCCCC), fontSize = 8.sp)
            Btn("-", false, Modifier.width(20.dp).height(16.dp), Pal.dim) { zoom = max(1f, zoom * 0.5f) }
            Btn(if (zoom > 1.01f) "${zoom.roundToInt()}x" else "1x", zoom > 1.01f, Modifier.width(26.dp).height(16.dp), Pal.blue) { zoom = 1f; viewStart = 0f }
            Btn("+", false, Modifier.width(20.dp).height(16.dp), Pal.dim) { zoom = min(16f, zoom * 2f) }
        }
    }
}

@Composable
private fun SamplerAdsrPreview(a: Float, d: Float, s: Float, r: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(3.dp)).background(Color(0xFF12151A)).border(1.dp, Pal.line, RoundedCornerShape(3.dp))) {
        val w = size.width; val h = size.height
        val pad = 4.dp.toPx()
        val uw = max(8f, w - pad * 2f); val uh = max(8f, h - pad * 2f)
        val xA = pad + uw * (0.04f + a * 0.28f)
        val xD = xA + uw * (0.06f + d * 0.28f)
        val xS = xD + uw * 0.16f
        val xR = min(w - pad, xS + uw * (0.06f + r * 0.26f))
        val yBot = h - pad
        val yTop = pad
        val ySus = yBot - uh * s.coerceIn(0f, 1f)

        val path = Path().apply {
            moveTo(pad, yBot)
            lineTo(xA, yTop)
            lineTo(xD, ySus)
            lineTo(xS, ySus)
            lineTo(xR, yBot)
        }
        drawPath(path, Pal.orange, style = Stroke(1.8.dp.toPx()))
        drawCircle(Pal.orange, 2.5.dp.toPx(), Offset(xA, yTop))
        drawCircle(Pal.orange, 2.5.dp.toPx(), Offset(xD, ySus))
        drawCircle(Pal.orange, 2.5.dp.toPx(), Offset(xR, yBot))
    }
}

@Composable
private fun SamplerPanel(ui: UiState, t: TrackUi, bindCol: Color?, expanded: Boolean = false) {
    val c = t.cfg
    val mode = min(2, (c[25 + 11] * 3f).toInt())
    val startV = c[25 + 0].coerceIn(0f, 1f)
    val loopOn = c[25 + 1] > 0.5f
    val endV = c[25 + 12].coerceIn(0.01f, 1f)
    val revOn = c[25 + 14] > 0.5f
    val ext = remember(t.id) { FloatArray(640) }
    ui.tick
    Native.instExt(t.id, ext)
    val sliceCount = ext[2].toInt().coerceIn(0, 64)
    val playingSlice = ext[196].toInt()
    val transSens = ext[197].let { if (it in 0.001f..1f) it else 0.55f }
    val rootMidi = ext[3].toInt().let { if (it in 24..84) it else 60 }
    val rootList = remember { (24..84).map { "${arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")[it % 12]}${it / 12 - 1}" } }
    var tab by remember(t.id) { mutableIntStateOf(0) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("Classic", "1-Shot", "Slice").forEachIndexed { idx, label ->
                Btn(label, mode == idx, Modifier.width(52.dp).height(21.dp), Pal.orange) { ui.setInst(t, 11, (idx + 0.1f) / 3f) }
            }
            Spacer(Modifier.weight(1f))
            Text("Root", fontSize = 9.sp, color = Pal.dim)
            Chooser(rootList, (rootMidi - 24).coerceIn(0, 60), { idx -> ui.setExt(t, 3, (24 + idx).toFloat()) }, Modifier.width(50.dp))
            Btn(L("Браузер", "Browser"), ui.showBrowser, Modifier.width(60.dp).height(21.dp), Pal.blue) { ui.showBrowser = true }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("REV", revOn, Modifier.width(38.dp).height(20.dp), Pal.red) { ui.setInst(t, 14, if (revOn) 0f else 1f) }
            Btn("LOOP", loopOn, Modifier.width(42.dp).height(20.dp), Pal.blue) { ui.setInst(t, 1, if (loopOn) 0f else 1f) }
            Box(Modifier.width(1.dp).height(14.dp).background(Pal.line))
            listOf(4 to "÷4", 8 to "÷8", 16 to "÷16", -1 to "Trans").forEach { (divVal, lbl) ->
                val isCur = (divVal > 0 && mode == 2 && sliceCount == divVal)
                Btn(lbl, isCur, Modifier.width(if (divVal < 0) 42.dp else 30.dp).height(20.dp), Color(0xFF38E8FF)) {
                    ui.setExt(t, 70, divVal.toFloat())
                }
            }
            Text("Sens", fontSize = 8.sp, color = Pal.dim)
            Box(
                Modifier.width(42.dp).height(16.dp).clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF15181E)).border(1.dp, Pal.line, RoundedCornerShape(2.dp))
                    .pointerInput(t.id) {
                        detectDragGestures { ch, _ ->
                            ch.consume()
                            val v = (ch.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            ui.setExt(t, 71, v)
                        }
                    }
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(transSens).background(Color(0xFF38E8FF).copy(alpha = 0.55f)))
                Text("${(transSens * 100).roundToInt()}%", fontSize = 8.sp, color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.weight(1f))
            if (mode == 2 && playingSlice in 0 until sliceCount) {
                Text("S${playingSlice + 1}", fontSize = 9.sp, color = Color(0xFF38E8FF))
            }
        }

        SamplerWaveView(ui, t, ext, mode, startV, loopOn, endV, if (expanded) 148 else 68)
        if (expanded) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Sample & Pitch", fontSize = 10.sp, color = Pal.dim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (i in listOf(0, 12, 2, 13, 10)) {
                            val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                            val lbl = if (i == 12) "End" else if (i == 13) "Gate" else Names.instParams[5][i]
                            Knob(lbl, v, samplerText(i, v), Pal.orange, set, default = if (i == 2) 0.5f else if (i == 12) 1f else if (i == 10) 0.85f else 0f,
                                mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                                onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 42.dp)
                        }
                    }
                }
                Column(Modifier.weight(1.2f).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Filter & Envelope", fontSize = 10.sp, color = Pal.dim)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        for (i in listOf(3, 4, 5, 6, 7, 8, 9)) {
                            val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                            Knob(Names.instParams[5][i], v, samplerText(i, v), Pal.orange, set, default = if (i == 3 || i == 8) 1f else 0f,
                                mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                                onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 40.dp)
                        }
                        SamplerAdsrPreview(c[25 + 6], c[25 + 7], c[25 + 8], c[25 + 9], Modifier.width(74.dp).height(46.dp))
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Btn("Sample", tab == 0, Modifier.width(62.dp).height(19.dp), Pal.orange) { tab = 0 }
                Btn("Filter & Env", tab == 1, Modifier.width(76.dp).height(19.dp), Pal.orange) { tab = 1 }
                Spacer(Modifier.weight(1f))
                SamplerAdsrPreview(c[25 + 6], c[25 + 7], c[25 + 8], c[25 + 9], Modifier.width(68.dp).height(19.dp))
            }
            if (tab == 0) {
                Row(
                    Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    for (i in listOf(0, 12, 2, 13, 6, 9, 10)) {
                        val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                        val lbl = if (i == 12) "End" else if (i == 13) "Gate" else Names.instParams[5][i]
                        Knob(lbl, v, samplerText(i, v), Pal.orange, set, default = if (i == 2) 0.5f else if (i == 12) 1f else if (i == 10) 0.85f else 0f,
                            mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 38.dp)
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    for (i in listOf(3, 4, 5, 6, 7, 8, 9)) {
                        val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                        Knob(Names.instParams[5][i], v, samplerText(i, v), Pal.orange, set, default = if (i == 3 || i == 8) 1f else 0f,
                            mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                            onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 38.dp)
                    }
                }
            }
        }
    }
}

private fun wtMiniText(i: Int, v: Float): String {
    val us = java.util.Locale.US
    return when (i) {
        3, 6 -> String.format(us, "%.0f ct", v * 100f)
        7 -> { val hz = 25f * 720f.pow(v.coerceIn(0f, 1f)); if (hz >= 1000f) String.format(us, "%.2fk", hz / 1000f) else String.format(us, "%.0f Hz", hz) }
        10, 11, 13 -> { val ms = 1f * 4000f.pow(v.coerceIn(0f, 1f)); if (ms >= 1000f) String.format(us, "%.2f s", ms / 1000f) else String.format(us, "%.0f ms", ms) }
        15 -> faderDb(v) + " dB"
        else -> String.format(us, "%.0f %%", v * 100f)
    }
}

@Composable
private fun WavetableMiniPanel(ui: UiState, t: TrackUi, bindCol: Color?) {
    val c = t.cfg
    val posA = c[25 + 0].coerceIn(0f, 1f); val posB = c[25 + 1].coerceIn(0f, 1f)
    val mixB = c[25 + 2].coerceIn(0f, 1f); val warpA = c[25 + 14].coerceIn(0f, 1f)
    val cut = c[25 + 7].coerceIn(0f, 1f); val reso = c[25 + 8].coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            // Дисплей OSC 1 & OSC 2 (3D-волновые таблицы)
            Box(
                Modifier.weight(1.65f).fillMaxHeight().clip(RoundedCornerShape(3.dp))
                    .background(if (Pal.live) Color(0xFF2B2E33) else Color(0xFF0A0D12))
                    .border(1.dp, Pal.line, RoundedCornerShape(3.dp))
                    .pointerInput(t.id) {
                        detectDragGestures { ch, _ ->
                            ch.consume()
                            val nx = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val ny = (1f - ch.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                            if (nx < 0.5f) ui.setInst(t, 0, ny) else ui.setInst(t, 1, ny)
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height; val half = w * 0.5f
                    drawLine(Color.White.copy(alpha = 0.14f), Offset(half, 0f), Offset(half, h), 1f)
                    fun drawTable(x0: Float, tw: Float, pos: Float, warp: Float, col: Color, alphaMul: Float) {
                        val layers = 7
                        for (l in layers - 1 downTo 0) {
                            val tNorm = l / (layers - 1f)
                            val active = abs(tNorm - pos) < 0.18f
                            val yBase = h * (0.28f + tNorm * 0.48f)
                            val path = Path()
                            val steps = 36
                            for (s in 0..steps) {
                                val u = s / steps.toFloat()
                                val uw = (u + warp * 0.25f * sin(u * PI.toFloat() * 2f)).coerceIn(0f, 1f)
                                val ph = uw * PI.toFloat() * (2f + tNorm * 6f)
                                val y = yBase - (sin(ph) * (1f - tNorm * 0.35f) + 0.35f * sin(ph * 2f + pos * 4f)) * h * 0.16f
                                val x = x0 + 6f + u * (tw - 12f)
                                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, col.copy(alpha = (if (active) 0.95f else 0.24f) * alphaMul), style = Stroke(if (active) 2.dp.toPx() else 1.dp.toPx()))
                        }
                    }
                    drawTable(0f, half, posA, warpA, Pal.orange, 1f)
                    drawTable(half, half, posB, 0f, Pal.blue, 0.45f + mixB * 0.55f)
                }
                Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("OSC 1 · ${(posA * 100).roundToInt()}%", color = Pal.orange, fontSize = 9.sp, modifier = Modifier.weight(1f))
                    Text("OSC 2 · ${(posB * 100).roundToInt()}%", color = Pal.blue, fontSize = 9.sp)
                }
            }
            // Мини-дисплей фильтра (Cutoff / Reso)
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp))
                    .background(if (Pal.live) Color(0xFF2B2E33) else Color(0xFF0A0D12))
                    .border(1.dp, Pal.line, RoundedCornerShape(3.dp))
                    .pointerInput(t.id) {
                        detectDragGestures { ch, _ ->
                            ch.consume()
                            ui.setInst(t, 7, (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                            ui.setInst(t, 8, (1f - ch.position.y / size.height.toFloat()).coerceIn(0f, 1f))
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height
                    val cutHz = 25f * 720f.pow(cut); val q = 0.6f + reso * reso * 14f
                    val path = Path(); val n = 60
                    for (i in 0..n) {
                        val x01 = i / n.toFloat(); val f = 25f * 720f.pow(x01); val x = f / cutHz
                        val re = 1f - x * x; val im = x / q; val mag = 1f / sqrt(re * re + im * im).coerceAtLeast(1e-4f)
                        val db = (20f * log10(mag.coerceAtLeast(1e-4f))).coerceIn(-24f, 18f)
                        val y = h * (1f - (db + 24f) / 42f)
                        if (i == 0) path.moveTo(0f, y) else path.lineTo(w * x01, y)
                    }
                    drawPath(path, Pal.yellow, style = Stroke(1.8.dp.toPx()))
                    drawCircle(Color.White, 4.dp.toPx(), Offset(w * cut, h * (1f - reso)), style = Stroke(1.5.dp.toPx()))
                }
                Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 2.dp)) {
                    Text("Filter · ${wtMiniText(7, cut)}", color = Pal.yellow, fontSize = 9.sp)
                }
            }
        }
        Column(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Oscillators & Filter", fontSize = 9.sp, color = Pal.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (i in listOf(0, 1, 2, 3, 4, 5, 7, 8)) {
                    val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                    Knob(Names.instParams[7][i], v, wtMiniText(i, v), Pal.orange, set, default = if (i == 7) 1f else 0f,
                        mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 42.dp)
                }
            }
        }
        Column(Modifier.fillMaxWidth().border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Mod & Envelope", fontSize = 9.sp, color = Pal.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (i in listOf(14, 6, 9, 10, 11, 12, 13, 15)) {
                    val v = c[25 + i]; val set = { x: Float -> ui.setInst(t, i, x) }
                    Knob(Names.instParams[7][i], v, wtMiniText(i, v), Pal.orange, set, default = if (i == 15) 0.85f else if (i == 12) 1f else 0f,
                        mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                        onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = 42.dp)
                }
            }
        }
    }
}

@Composable
private fun InstCard(ui: UiState, t: TrackUi) {
    val c = t.cfg; val names = Names.instParams.getOrNull(t.instType) ?: emptyList()
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    var full by remember { mutableStateOf(false) }
    if (full) {
        if (t.instType == 5) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { full = false }, properties = wideDialogProperties(dismissOnClickOutside = false)) {
                Column(
                    Modifier.fillMaxWidth(0.94f).background(Pal.panel, RoundedCornerShape(6.dp))
                        .border(1.dp, Pal.orange, RoundedCornerShape(6.dp)).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Sampler · ${t.name}", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Btn(L("Закрыть", "Close"), false, Modifier.width(76.dp).height(26.dp), Pal.orange) { full = false }
                    }
                    SamplerPanel(ui, t, bindCol, expanded = true)
                }
            }
        } else if (t.instType == 11) {
            VortexFull(ui, t) { full = false }
        } else if (t.instType == 12) {
            SlicerFull(ui, t) { full = false }
        } else {
            WavetableFull(ui, t) { full = false }
        }
    }
    LaunchedEffect(t.id, t.instType) { if (t.instType == 8 || t.instType == 9 || t.instType == 11) ui.refreshExt(t) }
    val cols = max(4, (names.size + 1) / 2)
    val cardW = when (t.instType) {
        5 -> 468.dp
        7 -> 492.dp
        9 -> 446.dp
        11 -> 512.dp
        12 -> 500.dp
        else -> max(292, cols * 56 + 26).dp
    }
    DeviceCard(Names.inst.getOrElse(t.instType) { "Instrument" }, Pal.orange, Modifier.width(cardW), header = {
        Chooser(Names.inst, t.instType, { ui.setInstType(t, it) }, Modifier.width(116.dp))
        if (t.instType == 5 || t.instType == 7 || t.instType == 11 || t.instType == 12) Btn("Expand ⤢", false, Modifier.width(78.dp).height(26.dp), Pal.green) { full = true }
    }) {
        when (t.instType) {
            5 -> SamplerPanel(ui, t, bindCol)
            7 -> WavetableMiniPanel(ui, t, bindCol)
            9 -> GenomePanel(ui, t, bindCol)
            11 -> VortexPanel(ui, t, bindCol)
            12 -> SlicerPanel(ui, t, bindCol)
            else -> RichInstPanel(ui, t, bindCol)
        }
    }
}

/** Громкость, панорама и посылы дорожки - тоже можно модулировать (тремоло, автопан, пампинг посыла). */
@Composable
private fun TrackCard(ui: UiState, t: TrackUi) {
    val c = t.cfg; val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    DeviceCard("TRACK", Pal.green, Modifier.width(316.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f).border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Output", fontSize = 9.sp, color = Pal.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Knob("Volume", c[3], faderDb(c[3]) + " dB", Pal.green, { ui.setTrack(t, Native.T_VOL, it) }, default = 0.85f, edit = volEdit(c[3]) { ui.setTrack(t, Native.T_VOL, it) },
                        mods = ui.modsOn(t, 1, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 1, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 1, 0, 0, d) }, knob = 38.dp)
                    Knob("Pan", (c[4] + 1f) / 2f, panText(c[4]), Pal.green, { ui.setTrack(t, Native.T_PAN, it * 2f - 1f) }, default = 0.5f, bipolar = true,
                        mods = ui.modsOn(t, 2, 0, 0, 0.5f), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 2, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 2, 0, 0, d) }, knob = 38.dp)
                }
            }
            Column(Modifier.weight(1f).border(1.dp, Pal.line, RoundedCornerShape(2.dp)).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Sends", fontSize = 9.sp, color = Pal.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Knob("Send A", c[5], "${(c[5] * 100f).roundToInt()} %", Pal.green, { ui.setTrack(t, Native.T_SENDA, it) }, default = 0f,
                        mods = ui.modsOn(t, 3, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 3, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 3, 0, 0, d) }, knob = 38.dp)
                    Knob("Send B", c[6], "${(c[6] * 100f).roundToInt()} %", Pal.green, { ui.setTrack(t, Native.T_SENDB, it) }, default = 0f,
                        mods = ui.modsOn(t, 4, 0, 0), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 4, 0, 0) else 0f, onBind = { d -> ui.bindRoute(t, ui.modBind, 4, 0, 0, d) }, knob = 38.dp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            PrePostBtn(ui, t, 0, Modifier.weight(1f).fillMaxHeight()); PrePostBtn(ui, t, 1, Modifier.weight(1f).fillMaxHeight())
            if (!t.isGroup) DlyBox(ui, t, Modifier.weight(1.6f).fillMaxHeight())
        }
    }
}

// ------------------------------------------------------------------ модуляторы
private object MacroCurves {
    val names = listOf("Lin", "Exp", "Log", "S-Crv", "Step4")
    val curves = mutableStateMapOf<String, Int>() // "tid:slot" -> 0..4
    fun map(curve: Int, x: Float): Float {
        val v = x.coerceIn(0f, 1f)
        return when (curve) {
            1 -> v * v
            2 -> kotlin.math.sqrt(v)
            3 -> v * v * (3f - 2f * v)
            4 -> kotlin.math.floor(v * 3.99f) / 3f
            else -> v
        }
    }
}

@Composable
private fun ModCard(ui: UiState, t: TrackUi, slot: Int) {
    val c = t.cfg; val b = 80 + slot * 13; val type = c[b].toInt(); val col = MOD_COLORS[slot]; val binding = ui.modBind == slot
    val cur by rememberUpdatedState(ui); val tt by rememberUpdatedState(t)
    Column(Modifier.width(184.dp).background(Pal.panel, RoundedCornerShape(3.dp)).border(1.dp, if (binding) col else Pal.line, RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (type == 4) androidx.compose.foundation.text.BasicTextField(t.macroNames[slot], { t.macroNames[slot] = it.take(12) }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = col, fontSize = 10.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(col), modifier = Modifier.width(56.dp))
            else Text("M${slot + 1}", color = col, fontSize = 10.sp, modifier = Modifier.width(20.dp))
            Chooser(if (type == 0) listOf("+ Mod") + Names.modType.drop(1) else Names.modType, type, { ui.setMod(t, slot, 0, it.toFloat()) }, Modifier.weight(1f), if (type == 0) Pal.panel else Pal.panel2)
            Btn("→", binding, Modifier.width(34.dp).height(26.dp), col) { if (type == 0) ui.setMod(t, slot, 0, 1f); ui.modBind = if (binding) -1 else slot }
        }
        if (type == 1 || type == 3 || type == 4) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (type == 1) {
                Canvas(Modifier.weight(1f).height(48.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
                    ui.tick
                    val w = size.width; val h = size.height; val shape = c[b + 2].toInt(); val path = Path(); val n = 80
                    for (i in 0..n) { val ph = (i / n.toFloat() * 2f) % 1f
                        val y = when (shape) { 0 -> sin(2f * PI.toFloat() * ph); 1 -> 1f - 4f * abs(ph - 0.5f); 2 -> 2f * ph - 1f; 3 -> if (ph < 0.5f) 1f else -1f; 4 -> if ((i / 10) % 2 == 0) 0.6f else -0.3f; else -> sin(2f * PI.toFloat() * ph) * 0.6f }
                        val yy = h / 2f - y * (h / 2f - 3f); if (i == 0) path.moveTo(0f, yy) else path.lineTo(w * i / n, yy) }
                    drawPath(path, col, style = Stroke(1.5f.dp.toPx()))
                    val ly = h / 2f - ui.fxm[4 + slot].coerceIn(-1f, 1f) * (h / 2f - 3f); drawLine(Color.White, Offset(0f, ly), Offset(w, ly), 1f)
                }
            }
            if (type == 1) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val sync = c[b + 3] > 0.5f; val rate = c[b + 1]
                Knob(if (sync) "Div" else "Rate", rate, if (sync) Names.div[min(7, (rate * 8f).toInt())] else String.format(java.util.Locale.US, "%.2f Hz", 0.05f * 400f.pow(rate)), col, { ui.setMod(t, slot, 1, it) }, knob = 40.dp)
            }
            if (type == 3) Knob("Gain", c[b + 1], String.format(java.util.Locale.US, "%.2f", c[b + 1]), col, { ui.setMod(t, slot, 1, it) }, knob = 40.dp)
            if (type == 4) {
                val cKey = "${t.id}:$slot"
                val cv = MacroCurves.curves[cKey] ?: 0
                var rawPos by remember(t.id, slot) { mutableFloatStateOf(c[b + 4]) }
                Knob(t.macroNames[slot], rawPos, String.format(java.util.Locale.US, "%.2f", c[b + 4]), col, { x ->
                    rawPos = x
                    ui.setMod(t, slot, 4, MacroCurves.map(cv, x))
                }, knob = 44.dp, default = 0f)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Chooser(MacroCurves.names, cv, { nc ->
                        MacroCurves.curves[cKey] = nc
                        ui.setMod(t, slot, 4, MacroCurves.map(nc, rawPos))
                    }, Modifier.fillMaxWidth().height(20.dp))
                    Canvas(Modifier.fillMaxWidth().height(26.dp).background(Pal.bg, RoundedCornerShape(2.dp))) {
                        val w = size.width; val h = size.height; val path = Path()
                        for (i in 0..24) {
                            val px = i / 24f; val py = MacroCurves.map(cv, px)
                            val xx = px * w; val yy = h - 2f - py * (h - 4f)
                            if (i == 0) path.moveTo(xx, yy) else path.lineTo(xx, yy)
                        }
                        drawPath(path, col, style = Stroke(1.5f.dp.toPx()))
                        val cx = rawPos.coerceIn(0f, 1f) * w
                        val cy = h - 2f - MacroCurves.map(cv, rawPos) * (h - 4f)
                        drawCircle(Color.White, 3f.dp.toPx(), Offset(cx, cy))
                    }
                }
            }
        }
        if (type == 1) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Chooser(Names.lfoShape, c[b + 2].toInt(), { ui.setMod(t, slot, 2, it.toFloat()) }, Modifier.weight(1f))
            Btn("Sync", c[b + 3] > 0.5f, Modifier.width(48.dp).height(26.dp), Pal.green) { ui.setMod(t, slot, 3, if (c[b + 3] > 0.5f) 0f else 1f) }
        }
        if (type == 2) Canvas(Modifier.fillMaxWidth().height(48.dp).background(Pal.bg, RoundedCornerShape(2.dp)).pointerInput(slot) {
            fun set(o: Offset) { val k = (o.x / size.width * 8f).toInt().coerceIn(0, 7); cur.setMod(tt, slot, 10 + k, (1f - o.y / size.height).coerceIn(0f, 1f)) }
            detectDragGestures(onDragStart = { set(it) }) { ch, _ -> ch.consume(); set(ch.position) }
        }) {
            val w = size.width; val h = size.height; val bw = w / 8f
            for (k in 0 until 8) { val v = c[b + 5 + k].coerceIn(0.02f, 1f); drawRect(col, Offset(k * bw + 1.5f, h * (1f - v)), Size(bw - 3f, h * v)) }
        }
        if (type != 0) Canvas(Modifier.fillMaxWidth().height(6.dp).background(Pal.bg)) {
            ui.tick
            val w = size.width; val o = ui.fxm[4 + slot].coerceIn(-1f, 1f); val mid = w / 2f
            drawRect(col, Offset(min(mid, mid + o * mid), 0f), Size(abs(o) * mid, size.height))
        }
        if (type == 5 || type == 6) Text(if (type == 5) L("Сила нажатия ноты", "Note velocity") else L("Позиция в клипе 0..1", "Position in clip 0..1"), color = Pal.dim, fontSize = 9.sp)
    }
}

@Composable
private fun ModStrip(ui: UiState, t: TrackUi) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("MODULATORS", color = Pal.green, fontSize = 10.sp)
            if (ui.modBind >= 0) {
                val bName = if (ui.modBind < 4) "M${ui.modBind + 1}" else t.macroNames.getOrElse(ui.modBind - 4) { "Macro ${ui.modBind - 3}" }
                Text(L("Привязка $bName: тяните любую ручку вверх/вниз - глубина; тап по ручке: ±50 % или убрать.", "Bind $bName: drag any knob up/down for depth; tap a knob: ±50% or remove."), color = MOD_COLORS[ui.modBind.coerceIn(0, MOD_COLORS.lastIndex)], fontSize = 9.sp)
            }
            else Text(L("нажмите → у модулятора, затем тяните ручку", "press → on a modulator, then drag a knob"), color = Pal.dim, fontSize = 9.sp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (slot in 0 until 4) ModCard(ui, t, slot) }
        MacroVariations(ui, t)
    }
}

@Composable
private fun DropDeviceZone(title: String, hint: String, accent: Color, options: List<String>, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val hov = remember { MutableInteractionSource() }
    val hovered by hov.collectIsHoveredAsState()
    LaunchedEffect(hovered, title) { if (hovered) Help.hover(title, hint) else Help.clearHover(title) }
    Column(
        modifier.width(196.dp).fillMaxHeight().heightIn(min = 160.dp)
            .background(Pal.panel2.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
            .border(1.dp, if (hovered) accent else Pal.line, RoundedCornerShape(3.dp))
            .hoverable(hov).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
    ) {
        Text(title, color = Pal.dim, fontSize = 11.sp, maxLines = 1)
        Chooser(options, 0, { if (it > 0) onPick(it - 1) }, Modifier.width(146.dp), Pal.btn)
    }
}

/** Ableton-style 8 Macro-ручек стойки (Macro 1..8) с привязкой к любым параметрам и кнопкой Rand. */
@Composable
private fun RackMacrosCard(ui: UiState, t: TrackUi) {
    val c = t.cfg
    var renameIdx by remember { mutableIntStateOf(-1) }
    var renameTxt by remember { mutableStateOf("") }
    if (renameIdx in 0..7) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renameIdx = -1 },
            title = { Text(L("Имя макроса ${renameIdx + 1}", "Macro ${renameIdx + 1} Name"), fontSize = 14.sp) },
            text = { androidx.compose.material3.OutlinedTextField(value = renameTxt, onValueChange = { if (it.length <= 16) renameTxt = it }, singleLine = true) },
            confirmButton = { Btn("OK", true, Modifier.width(64.dp).height(28.dp), Pal.green) { t.macroNames[renameIdx] = renameTxt.trim().ifEmpty { "Macro ${renameIdx + 1}" }; renameIdx = -1 } },
            dismissButton = { Btn(L("Отмена", "Cancel"), false, Modifier.width(72.dp).height(28.dp)) { renameIdx = -1 } }
        )
    }
    DeviceCard("RACK MACROS", Pal.green, Modifier.width(268.dp), header = {
        val anyBind = ui.modBind in 4..11
        Btn(if (anyBind) "Map ✓" else "Map", anyBind, Modifier.width(52.dp).height(24.dp), Pal.green) {
            ui.modBind = if (anyBind) -1 else 4
        }
        Btn("Rand", false, Modifier.width(44.dp).height(24.dp), Pal.orange) {
            val mapped = (0 until 8).filter { m -> (0 until 24).any { r -> val q = ui.routeBase(r); c[q + 1].toInt() > 0 && c[q].toInt() == 4 + m } }
            val targets = if (mapped.isNotEmpty()) mapped else (0 until 8).toList()
            for (m in targets) ui.setMacro(t, m, kotlin.random.Random.nextFloat())
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (colIdx in 0 until 4) {
                        val m = row * 4 + colIdx
                        val srcId = 4 + m
                        val col = MOD_COLORS[srcId]
                        val v = c[720 + m].coerceIn(0f, 1f)
                        val mappedCount = (0 until 24).count { r -> val q = ui.routeBase(r); c[q + 1].toInt() > 0 && c[q].toInt() == srcId }
                        val isMapTarget = ui.modBind == srcId
                        Column(
                            Modifier.width(58.dp).background(if (isMapTarget) col.copy(alpha = 0.18f) else Pal.bg, RoundedCornerShape(3.dp))
                                .border(if (isMapTarget) 1.dp else 0.5.dp, if (isMapTarget) col else Pal.line, RoundedCornerShape(3.dp)).padding(2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Knob(
                                label = t.macroNames.getOrElse(m) { "M${m + 1}" },
                                value = v,
                                text = "${(v * 100f).roundToInt()}%",
                                color = if (mappedCount > 0) col else Pal.dim,
                                onChange = { ui.setMacro(t, m, it) },
                                default = 0f,
                                knob = 34.dp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Btn(if (isMapTarget) "●" else "→", isMapTarget, Modifier.width(24.dp).height(18.dp), col) {
                                    ui.modBind = if (isMapTarget) -1 else srcId
                                }
                                Btn("✎", false, Modifier.width(22.dp).height(18.dp)) {
                                    renameIdx = m; renameTxt = t.macroNames.getOrElse(m) { "Macro ${m + 1}" }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Горизонтальная стойка: [Инструмент] -> [FX 1..4] -> [Track], сверху модуляторы. */
@Composable
fun DeviceRack(ui: UiState, t: TrackUi) {
    val c = t.cfg
    val activeFx = (0 until 32).filter { c[fxTypeIdx(it)].toInt() >= 0 }
    val firstFreeFx = (0 until 32).firstOrNull { c[fxTypeIdx(it)].toInt() < 0 }
    val rackScroll = rememberScrollState()
    val rackScope = rememberCoroutineScope()
    val fxMeters = remember(t.id) { FloatArray(32) }
    ui.tick
    Native.fxMeters(t.id, fxMeters)
    val trkLv = (fxMeters.maxOrNull() ?: 0f).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ModStrip(ui, t)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (t.isInst) "MIDI & AUDIO RACK" else "AUDIO EFFECT RACK", color = Pal.orange, fontSize = 10.sp)
            Text("${activeFx.size} FX", color = Pal.dim, fontSize = 9.sp)
            if (rackScroll.maxValue > 0) {
                BoxWithConstraints(
                    Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp))
                        .background(Pal.panel2).border(0.5.dp, Pal.line, RoundedCornerShape(5.dp))
                        .pointerInput(rackScroll.maxValue) {
                            detectHorizontalDragGestures { ch, _ ->
                                ch.consume()
                                val frac = (ch.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                rackScope.launch { rackScroll.scrollTo((frac * rackScroll.maxValue).roundToInt()) }
                            }
                        }
                        .pointerInput(rackScroll.maxValue) {
                            detectTapGestures { o ->
                                val frac = (o.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                rackScope.launch { rackScroll.scrollTo((frac * rackScroll.maxValue).roundToInt()) }
                            }
                        }
                ) {
                    val thumbW = (maxWidth * 0.32f).coerceAtLeast(36.dp)
                    val travel = (maxWidth - thumbW).coerceAtLeast(0.dp)
                    val frac = (rackScroll.value.toFloat() / rackScroll.maxValue.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    Box(Modifier.offset(x = travel * frac).width(thumbW).fillMaxHeight().background(Pal.orange, RoundedCornerShape(5.dp)))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(206.dp)
                .mouseButtons(onWheel = { dy, _ ->
                    if (MouseMods.shift || rackScroll.maxValue > 0) {
                        rackScope.launch { rackScroll.scrollTo((rackScroll.value + dy * 70f).roundToInt().coerceIn(0, rackScroll.maxValue)) }
                        true
                    } else false
                })
                .horizontalScroll(rackScroll),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RackMacrosCard(ui, t)
            AudioChainConnector(level = trkLv)
            if (t.isInst) {
                if (t.instType < 0) {
                    DropDeviceZone("Drop Instrument Here", L("Выберите синтезатор или сэмплер для этой MIDI-дорожки.", "Pick a synthesizer or sampler for this MIDI track."), Pal.orange, listOf(L("+ Выбрать инструмент…", "+ Select Instrument…")) + Names.inst, { ui.setInstType(t, it) })
                } else {
                    if (t.instType != 4) {
                        val h = ui.hs(t)
                        HarmonyEngineCard(ui, t)
                        MidiChainConnector(active = h.on && h.chord.isNotEmpty())
                    }
                    InstCard(ui, t)
                    if (t.instType == 8) { Text("+", color = Pal.dim, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically)); PureSubExtCard(ui, t, null) }
                }
                AudioChainConnector(level = trkLv)
            }
            for (slot in activeFx) {
                FxCard(ui, t, slot)
                AudioChainConnector(level = fxMeters.getOrElse(slot) { trkLv })
            }
            if (firstFreeFx != null) {
                DropDeviceZone("Drop Audio Effects Here", L("Добавить аудиоэффект в цепочку обработки (слот ${firstFreeFx + 1} из 32).", "Add an audio effect to the track chain (slot ${firstFreeFx + 1} of 32)."), Pal.yellow, listOf(L("+ Добавить эффект…", "+ Add Audio Effect…")) + Names.fx, { ui.setFxType(t, firstFreeFx, it) })
                AudioChainConnector(level = trkLv)
            }
            TrackCard(ui, t)
        }
    }
}

// ------------------------------------------------------------------ Wavetable: полноэкранный режим и привязка внутренних модуляторов
@Composable
fun WavetableFull(ui: UiState, t: TrackUi, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = wideDialogProperties(dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Pal.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("WAVETABLE", color = Pal.orange, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Btn(L("Закрыть", "Close"), false, Modifier.width(90.dp).height(30.dp)) { ui.wtBind = 0; onClose() }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { WavetablePanel(ui, t, full = true) }
        }
    }
}
private fun wtSlotOf(t: TrackUi, src: Int, dst: Int): Int { for (s in 0 until Wt.MTX_SLOTS) { val b = Wt.mtx(s); if (t.wtX[b].roundToInt() == src && t.wtX[b + 1].roundToInt() == dst) return s }; return -1 }
fun wtBindSet(ui: UiState, t: TrackUi, src: Int, dst: Int, depth: Float) {
    var s = wtSlotOf(t, src, dst)
    if (abs(depth) < 0.01f) { if (s >= 0) { val b = Wt.mtx(s); ui.setExt(t, b, 0f); ui.setExt(t, b + 1, 0f); ui.setExt(t, b + 2, 0f) }; return }
    if (s < 0) s = (0 until Wt.MTX_SLOTS).firstOrNull { t.wtX[Wt.mtx(it)].roundToInt() == 0 } ?: run { ui.message = L("Все 24 слота матрицы заняты", "All 24 matrix slots are used"); return }
    val b = Wt.mtx(s); ui.setExt(t, b, src.toFloat()); ui.setExt(t, b + 1, dst.toFloat()); ui.setExt(t, b + 2, depth.coerceIn(-1f, 1f))
}
private fun wtModsOn(t: TrackUi, dst: Int): List<Pair<Color, Float>> {
    val out = ArrayList<Pair<Color, Float>>()
    for (s in 0 until Wt.MTX_SLOTS) { val b = Wt.mtx(s); val src = t.wtX[b].roundToInt(); if (src in 1..6 && t.wtX[b + 1].roundToInt() == dst) out.add(WT_SRC_COLORS[src] to t.wtX[b + 2]) }
    return out
}

/** Страница ручек Wavetable с привязкой LFO 1-4 / ENV 2-3 к ручке: выберите источник, затем тяните ручку вверх/вниз - глубина и дуга. */
@Composable
fun WtKnobPage(ui: UiState, t: TrackUi) {
    val items = listOf(Triple("Pos A", 0, 1), Triple("Pos B", 1, 2), Triple("Warp A", 14, 13), Triple("Sub", 4, 8), Triple("Detune", 6, 15), Triple("Cutoff", 7, 9), Triple("Reso", 8, 10), Triple("Volume", 15, 16))
    val bind = ui.wtBind; val bindCol = if (bind in 1..6) WT_SRC_COLORS[bind] else null
    Column(Modifier.fillMaxWidth().background(Pal.panel, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(L("МОДУЛЯЦИЯ ОДНИМ ЖЕСТОМ", "ONE-GESTURE MODULATION"), color = Pal.green, fontSize = 10.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (src in 1..6) Btn(WT_SRC_NAMES[src] + " →", bind == src, Modifier.width(66.dp).height(28.dp), WT_SRC_COLORS[src]) { ui.wtBind = if (bind == src) 0 else src }
        }
        Text(if (bind in 1..6) L("${WT_SRC_NAMES[bind]}: тяните ручку вверх/вниз - глубина, тап - ±50 % или убрать", "${WT_SRC_NAMES[bind]}: drag a knob up/down for depth, tap = ±50% or remove") else L("Выберите источник, затем тяните ручку. Остальное - во вкладке MATRIX.", "Pick a source, then drag a knob. More in the MATRIX tab."), color = bindCol ?: Pal.dim, fontSize = 9.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((name, pi, dst) in items) {
                val v = t.cfg[25 + pi]; val slot = if (bind in 1..6) wtSlotOf(t, bind, dst) else -1; val depth = if (slot >= 0) t.wtX[Wt.mtx(slot) + 2] else 0f
                Knob(name, v, String.format(java.util.Locale.US, "%.0f%%", v * 100f), Pal.orange, { ui.setInst(t, pi, it) }, edit = NumEdit(v * 100f, 0f, 100f, "%", 0, 5f, 1f) { x -> ui.setInst(t, pi, x / 100f) },
                    mods = wtModsOn(t, dst), bindColor = bindCol, bindDepth = depth, onBind = { d -> wtBindSet(ui, t, bind, dst, d) })
            }
        }
    }
}

/** Macro Variations: 8 снимков значений макро-ручек дорожки. Тап по заполненной ячейке - вызвать, Store + тап - записать, Clear + тап - очистить. */
@Composable
private fun MacroVariations(ui: UiState, t: TrackUi) {
    val c = t.cfg
    val hasMacro = (0 until 4).any { c[80 + it * 13].toInt() == 4 }
    if (!hasMacro) return
    var mode by remember { mutableIntStateOf(0) }   // 0 вызов, 1 запись, 2 очистка
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("VARIATIONS", color = Pal.green, fontSize = 10.sp)
        for (i in 0 until 8) {
            val filled = t.macroSnaps[i] != null
            Btn("${i + 1}", filled, Modifier.width(26.dp).height(24.dp), if (mode == 2) Pal.red else Pal.green) {
                when (mode) {
                    1 -> { t.macroSnaps[i] = FloatArray(4) { k -> t.cfg[80 + k * 13 + 4] }; mode = 0 }
                    2 -> { t.macroSnaps[i] = null; mode = 0 }
                    else -> t.macroSnaps[i]?.let { sn -> for (k in 0 until 4) if (t.cfg[80 + k * 13].toInt() == 4) ui.setMod(t, k, 4, sn[k]) }
                }
            }
        }
        Btn("Store", mode == 1, Modifier.width(40.dp).height(24.dp), Pal.orange) { mode = if (mode == 1) 0 else 1 }
        Btn("Clear", mode == 2, Modifier.width(40.dp).height(24.dp), Pal.red) { mode = if (mode == 2) 0 else 2 }
    }
}
