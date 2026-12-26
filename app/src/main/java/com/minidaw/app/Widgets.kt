package com.minidaw.app

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

@Composable
fun Btn(text: String, on: Boolean, modifier: Modifier = Modifier, onColor: Color = Pal.orange, offColor: Color = Pal.btn, onClick: () -> Unit) {
    val hov = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hov.collectIsHoveredAsState()
    LaunchedEffect(hovered, text) { if (hovered) Help.hover(text) else Help.clearHover(text) }
    val base = if (on) onColor else offColor
    val shape = RoundedCornerShape(3.dp)
    Box(modifier.pointerHoverIcon(Cursors.hand).clip(shape).background(if (hovered) androidx.compose.ui.graphics.lerp(base, Color.White, 0.16f) else base).border(1.dp, if (on) Color.Black.copy(alpha = 0.55f) else Pal.line, shape).hoverable(hov).clickable { if (Help.on && text != "?") Help.show(Help.describe(text)) else onClick() }, contentAlignment = Alignment.Center) {
        Text(text, fontSize = 10.sp, color = if (on) Color.Black else Pal.text, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

@Composable
fun Chooser(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, color: Color = Pal.btn) {
    var open by remember { mutableStateOf(false) }
    val hov = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hovered by hov.collectIsHoveredAsState()
    val curText = options.getOrElse(selected) { "-" }
    LaunchedEffect(hovered, curText) {
        if (hovered) Help.hover(curText, L("Выбор режима или пресета: «$curText». Нажмите, чтобы открыть список.", "Selector: '$curText'. Click to open dropdown list."))
        else Help.clearHover(curText)
    }
    Box(modifier) {
        Box(Modifier.fillMaxWidth().height(22.dp).pointerHoverIcon(Cursors.hand).clip(RoundedCornerShape(3.dp)).background(if (hovered) androidx.compose.ui.graphics.lerp(color, Color.White, 0.14f) else color).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).hoverable(hov).clickable { open = true }.padding(horizontal = 5.dp), contentAlignment = Alignment.CenterStart) {
            Text(curText, fontSize = 10.sp, color = Pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp))
            Text("\u25BE", fontSize = 9.sp, color = Pal.dim, modifier = Modifier.align(Alignment.CenterEnd))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, s -> DropdownMenuItem(text = { Text(s, fontSize = 12.sp) }, onClick = { open = false; onSelect(i) }) }
        }
    }
}

@Composable
fun HSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, color: Color = Pal.orange, bipolar: Boolean = false, default: Float? = null) {
    val cur by rememberUpdatedState(onChange); val cv by rememberUpdatedState(value)
    Canvas(
        modifier.mouseButtons(
            onSecondary = { default?.let { d -> cur(d) } },
            onWheel = { dy, _ -> cur((cv - dy * (if (MouseMods.shift) 0.002f else 0.01f)).coerceIn(0f, 1f)); true },
            hover = { _, _ -> Cursors.hand })
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { default?.let { d -> cur(d) } }, onLongPress = { default?.let { d -> cur(d) } }, onTap = { cur((it.x / size.width).coerceIn(0f, 1f)) }) }
            .pointerInput(Unit) {
                var base = 0f
                detectDragGestures(onDragStart = { base = if (MouseMods.shift) cv else (it.x / size.width).coerceIn(0f, 1f); if (!MouseMods.shift) cur(base) }) { ch, d ->
                    ch.consume()
                    if (MouseMods.shift) { base = (base + d.x / size.width / 7f).coerceIn(0f, 1f); cur(base) }   // Shift: точная настройка (÷7)
                    else cur((ch.position.x / size.width).coerceIn(0f, 1f))
                }
            }
    ) {
        val v = value.coerceIn(0f, 1f)
        drawRect(Pal.panel2, size = size)
        if (bipolar) { val c = size.width / 2; val x = v * size.width; drawRect(color, Offset(minOf(c, x), 0f), Size(kotlin.math.abs(x - c), size.height)) }
        else drawRect(color, size = Size(size.width * v, size.height))
        drawRect(Color.White.copy(alpha = 0.85f), Offset((size.width * v - 1f).coerceAtLeast(0f), 0f), Size(2f, size.height))
    }
}

/** Ручной ввод значения параметра: диапазон и шаги в реальных единицах, дополнительные кнопки (÷2, ×2 ...). */
class NumEdit(val value: Float, val lo: Float, val hi: Float, val unit: String = "", val decimals: Int = 1, val step: Float = 1f,
              val fine: Float = step / 10f, val extra: List<Pair<String, (Float) -> Float>> = emptyList(), val onValue: (Float) -> Unit)

private fun fmtNum(v: Float, d: Int): String = String.format(java.util.Locale.US, "%.${d}f", v)
private fun fmtStep(v: Float): String = if (v >= 1f && v == v.toInt().toFloat()) v.toInt().toString() else String.format(java.util.Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

/** Компактное плоское модальное окно в едином стиле Ableton Live 11 (замена стандартному Material AlertDialog). */
@Composable
fun LiveDialog(
    title: String,
    onDismiss: () -> Unit,
    accent: Color = Pal.orange,
    width: androidx.compose.ui.unit.Dp = 360.dp,
    wide: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = if (wide) wideDialogProperties() else androidx.compose.ui.window.DialogProperties()) {
        Column(
            Modifier.widthIn(max = width).fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(Pal.panel)
                .border(1.dp, Pal.line, RoundedCornerShape(4.dp))
        ) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(accent))
            Row(
                Modifier.fillMaxWidth().background(Pal.panel2).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(title, fontSize = 12.sp, color = Pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Btn("✕", false, Modifier.size(20.dp)) { onDismiss() }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
            Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
            Row(
                Modifier.fillMaxWidth().background(Pal.panel2).padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = actions
            )
        }
    }
}

@Composable
fun NumEditDialog(title: String, e: NumEdit, onClose: () -> Unit) {
    var txt by remember { mutableStateOf(fmtNum(e.value, e.decimals)) }
    var cur by remember { mutableFloatStateOf(e.value) }
    fun apply(v: Float) { val c = v.coerceIn(e.lo, e.hi); cur = c; txt = fmtNum(c, e.decimals); e.onValue(c) }
    LiveDialog(title, onClose, width = 310.dp, actions = {
        Btn(L("Закрыть", "Close"), false, Modifier.width(68.dp).height(26.dp)) { onClose() }
        Btn("OK", true, Modifier.width(58.dp).height(26.dp), Pal.orange) { txt.replace(',', '.').trim().toFloatOrNull()?.let { apply(it) }; onClose() }
    }) {
        Text("${fmtNum(e.lo, e.decimals)} … ${fmtNum(e.hi, e.decimals)} ${e.unit}", fontSize = 10.sp, color = Pal.dim)
        Box(Modifier.fillMaxWidth().height(32.dp).background(Pal.bg, RoundedCornerShape(3.dp)).border(1.dp, Pal.orange, RoundedCornerShape(3.dp)).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            androidx.compose.foundation.text.BasicTextField(txt, { txt = it }, singleLine = true, textStyle = TextStyle(color = Pal.text, fontSize = 15.sp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Pal.orange), modifier = Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((label, d) in listOf("−" + fmtStep(e.step) to -e.step, "−" + fmtStep(e.fine) to -e.fine, "+" + fmtStep(e.fine) to e.fine, "+" + fmtStep(e.step) to e.step))
                Btn(label, false, Modifier.weight(1f).height(28.dp)) { apply(cur + d) }
        }
        if (e.extra.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((label, f) in e.extra) Btn(label, false, Modifier.weight(1f).height(28.dp), Pal.blue) { apply(f(cur)) }
        }
    }
}

@Composable
fun ParamRow(name: String, value: Float, text: String, onChange: (Float) -> Unit, color: Color = Pal.orange, default: Float? = null, bipolar: Boolean = false, edit: NumEdit? = null) {
    // единая круглая трёхцветная ручка: значение в плашке снизу (тап = ручной ввод), под ним название
    Knob(name, value, text, color, onChange, Modifier.knobCell(), default = default, bipolar = bipolar, edit = edit, knob = 42.dp)
}

/** Метка: этот элемент - ячейка с ручкой, [FlowColumn] укладывает подряд идущие ячейки в строки (перенос по ширине). */
object KnobTag
fun Modifier.knobCell(): Modifier = this.then(object : androidx.compose.ui.layout.ParentDataModifier {
    override fun androidx.compose.ui.unit.Density.modifyParentData(parentData: Any?): Any? = KnobTag
})

/** Колонка: обычные элементы идут друг под другом, ячейки с ручками ([knobCell]) укладываются в строки сеткой. */
@Composable
fun FlowColumn(modifier: Modifier = Modifier, gap: androidx.compose.ui.unit.Dp = 3.dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val g = gap.roundToPx(); val maxW = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)
        val pl = measurables.map { it.measure(loose) to (it.parentData === KnobTag) }
        val lines = ArrayList<ArrayList<androidx.compose.ui.layout.Placeable>>(); var curKnob = false; var curW = 0
        for ((p, knob) in pl) {
            if (knob && curKnob && lines.isNotEmpty() && curW + g + p.width <= maxW) { lines.last().add(p); curW += g + p.width }
            else { lines.add(arrayListOf(p)); curKnob = knob; curW = p.width }
        }
        val h = lines.sumOf { ln -> ln.maxOf { it.height } } + g * maxOf(0, lines.size - 1)
        val w = if (constraints.hasBoundedWidth) maxW else lines.maxOfOrNull { ln -> ln.sumOf { it.width } + g * (ln.size - 1) } ?: 0
        layout(w, h) { var y = 0; for (ln in lines) { var x = 0; val lh = ln.maxOf { it.height }; for (p in ln) { p.placeRelative(x, y); x += p.width + g }; y += lh + g } }
    }
}

fun meterPos(lin: Float): Float = ((20f * log10(max(lin, 1e-5f)) + 60f) / 66f).coerceIn(0f, 1f)

@Composable
fun VFader(value: Float, onChange: (Float) -> Unit, ui: UiState, meterIdx: Int, modifier: Modifier = Modifier, color: Color = Pal.text) {
    val cur by rememberUpdatedState(onChange); val cv by rememberUpdatedState(value)
    Canvas(
        modifier.mouseButtons(
            onSecondary = { cur(0.85f) },   // ПКМ: 0 dB
            onWheel = { dy, _ -> cur((cv - dy * (if (MouseMods.shift) 0.002f else 0.01f)).coerceIn(0f, 1f)); true },
            hover = { _, _ -> Cursors.hand })
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { cur(0.85f) }, onLongPress = { cur(0.85f) }, onTap = { cur((1f - it.y / size.height).coerceIn(0f, 1f)) }) }
            .pointerInput(Unit) {
                var base = 0f
                detectDragGestures(onDragStart = { base = if (MouseMods.shift) cv else (1f - it.y / size.height).coerceIn(0f, 1f); if (!MouseMods.shift) cur(base) }) { ch, d ->
                    ch.consume()
                    if (MouseMods.shift) { base = (base - d.y / size.height / 7f).coerceIn(0f, 1f); cur(base) }   // Shift: точная настройка (÷7)
                    else cur((1f - ch.position.y / size.height).coerceIn(0f, 1f))
                }
            }
    ) {
        ui.tick  // перерисовка при каждом опросе (без рекомпозиции)
        val w = size.width; val h = size.height; val mw = w * 0.22f
        if (w <= 2f || h <= 2f) return@Canvas   // нулевая высота (альбом + TEL/PAD): ничего не рисуем и не падаем
        drawRect(Pal.panel2, size = size)
        for (ch in 0..1) {
            val p = meterPos(ui.meters[meterIdx + ch]); val x = w * 0.08f + ch * (mw + 2f)
            drawRect(Color(0xFF111111), Offset(x, 0f), Size(mw, h))
            val top = h * (1f - p)
            drawRect(if (p > 0.92f) Pal.red else if (p > 0.75f) Pal.yellow else Pal.green, Offset(x, top), Size(mw, h - top))
        }
        val fx = w * 0.08f + 2 * (mw + 2f) + 3f
        drawRect(Color(0xFF111111), Offset(fx + (w - fx) / 2 - 1f, 2f), Size(2f, h - 4f))
        val y = h * (1f - value.coerceIn(0f, 1f))
        drawRect(color, Offset(fx, (y - 5f).coerceIn(0f, max(0f, h - 10f))), Size(max(1f, w - fx - 2f), min(10f, h)))
        drawRect(Color.Black, Offset(fx, (y - 0.5f).coerceIn(0f, h)), Size(w - fx - 2f, 1f))
        val zero = h * (1f - 0.85f); drawRect(Pal.dim, Offset(w - 4f, zero), Size(4f, 1f))
    }
}

fun faderDb(v: Float): String {
    val db = if (v <= 0.002f) -90f else if (v >= 0.85f) (v - 0.85f) / 0.15f * 6f else 60f * (v / 0.85f - 1f)
    return if (db <= -60f) "-inf" else String.format(java.util.Locale.US, "%.2f", db)
}


// ------------------------------------------------------------------ единые помощники для регуляторов каналов (громкость в дБ, панорама, посылы)
/** Обратная функция к [faderDb]: положение фейдера 0..1 по децибелам (0.85 = 0 dB, 1.0 = +6 dB, -60 dB и ниже = -inf). */
fun dbToFader(db: Float): Float = if (db <= -60f) 0f else if (db >= 0f) (0.85f + db / 6f * 0.15f).coerceAtMost(1f) else 0.85f * (1f + db / 60f)
fun faderDbValue(v: Float): Float = if (v <= 0.002f) -60f else if (v >= 0.85f) (v - 0.85f) / 0.15f * 6f else 60f * (v / 0.85f - 1f)
fun volEdit(v: Float, set: (Float) -> Unit) = NumEdit(faderDbValue(v), -60f, 6f, "dB", 1, 1f, 0.1f,
    listOf("0 dB" to { 0f }, "−6 dB" to { -6f }, "−12 dB" to { -12f }, "−inf" to { -60f })) { db -> set(dbToFader(db)) }
fun panText(p: Float): String { val r = Math.round(p * 100f); return if (r == 0) "C" else if (r < 0) "L${-r}%" else "R$r%" }
fun panEdit(p: Float, set: (Float) -> Unit) = NumEdit(p * 100f, -100f, 100f, "%", 0, 10f, 1f, listOf("Center" to { 0f })) { v -> set(v / 100f) }
fun pctText(v: Float) = String.format(java.util.Locale.US, "%.0f %%", v * 100f)
fun pctEditOf(v: Float, set: (Float) -> Unit) = NumEdit(v * 100f, 0f, 100f, "%", 0, 10f, 1f,
    listOf("0%" to { 0f }, "25%" to { 25f }, "50%" to { 50f }, "100%" to { 100f })) { x -> set(x / 100f) }

/** Плашка со значением: одиночный тап открывает ручной ввод. */
@Composable
fun ValuePlate(text: String, title: String, edit: NumEdit?, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = 10.sp) {
    var open by remember { mutableStateOf(false) }
    if (open && edit != null) NumEditDialog(title, edit) { open = false }
    Box(modifier.background(Pal.bg, RoundedCornerShape(3.dp)).border(1.dp, Pal.line, RoundedCornerShape(3.dp)).clickable(enabled = edit != null) { open = true }.padding(horizontal = 4.dp, vertical = 0.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = fontSize, color = Pal.text, maxLines = 1)
    }
}
@Composable
fun VolPlate(v: Float, title: String, onChange: (Float) -> Unit, modifier: Modifier = Modifier, unit: Boolean = true, fontSize: androidx.compose.ui.unit.TextUnit = 10.sp) =
    ValuePlate(faderDb(v).let { if (it == "-inf") "-inf" else it } + if (unit) " dB" else "", title, volEdit(v, onChange), modifier, fontSize)
@Composable
fun PanPlate(p: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) = ValuePlate(panText(p), "Pan", panEdit(p, onChange), modifier)

@Composable
fun PanKnob(p: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, knob: androidx.compose.ui.unit.Dp = 28.dp) =
    Knob("Pan", (p + 1f) / 2f, panText(p), Pal.orange, { onChange(it * 2f - 1f) }, modifier, default = 0.5f, bipolar = true, edit = panEdit(p, onChange), knob = knob)
@Composable
fun SendKnobU(label: String, v: Float, color: androidx.compose.ui.graphics.Color = Pal.blue, modifier: Modifier = Modifier, knob: androidx.compose.ui.unit.Dp = 28.dp, onChange: (Float) -> Unit) =
    Knob(label, v, pctText(v), color, onChange, modifier, default = 0f, edit = pctEditOf(v, onChange), knob = knob)
@Composable
fun PctKnob(label: String, v: Float, color: androidx.compose.ui.graphics.Color, default: Float? = null, bipolar: Boolean = false, knob: androidx.compose.ui.unit.Dp = 28.dp, onChange: (Float) -> Unit) =
    Knob(label, v, pctText(v), color, onChange, default = default, bipolar = bipolar, edit = pctEditOf(v, onChange), knob = knob)

/** Track Delay: компактный контрол «Dly ±мс». Перетаскивание по горизонтали меняет значение (0.1 мс), двойной тап сбрасывает в 0. */
@Composable
fun DlyBox(ui: UiState, t: TrackUi, modifier: Modifier = Modifier) {
    val d = t.delayMs
    Box(modifier.clip(RoundedCornerShape(2.dp)).background(if (d != 0f) Pal.orange.copy(alpha = 0.85f) else Pal.btn)
        .pointerInput(t.id) { detectTapGestures(onDoubleTap = { ui.setTrack(t, Native.T_DELAY, 0f) }) }
        .pointerInput(t.id) {
            var acc = 0f
            detectHorizontalDragGestures(onDragStart = { acc = t.delayMs }) { ch, dx ->
                ch.consume(); acc = (acc + dx / density * 0.25f).coerceIn(-100f, 100f)
                ui.setTrack(t, Native.T_DELAY, Math.round(acc * 10f) / 10f)
            }
        }, contentAlignment = Alignment.Center) {
        Text("Dly " + String.format(java.util.Locale.US, "%+.1f", d) + (if (d == 0f) "" else " ms"), fontSize = 9.sp, color = if (d != 0f) Color.Black else Pal.text, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

/** Переключатель PRE / POST для посыла i (0 = A, 1 = B). */
@Composable
fun PrePostBtn(ui: UiState, t: TrackUi, i: Int, modifier: Modifier = Modifier) {
    val pre = t.sendPre(i)
    Btn(if (pre) "PRE" else "POST", pre, modifier, Pal.yellow) { ui.setTrack(t, Native.T_PREA + i, if (pre) 0f else 1f) }
}
