package com.minidaw.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/** Переключатель List / Graph в верхней панели TRE. */
object TreeGraphUi { var on by mutableStateOf(true) }

private const val CW = 168f; private const val CH = 74f; private const val FH = 46f; private const val GX = 56f; private const val GY = 14f
private const val BTN_H = 22f

private class GNode(val n: SecUi, var x: Float, var y: Float) { val h get() = if (n.flags and SF_FILL != 0) FH else CH }

/** Автоматическая раскладка: колонки по глубине, листья идут сверху вниз, родитель по центру детей. */
private fun layout(tr: TreeState): Map<Int, GNode> {
    val out = LinkedHashMap<Int, GNode>(); var row = 0f
    fun place(n: SecUi, d: Int, seen: HashSet<Int>): Float {
        if (!seen.add(n.id)) return row
        val kids = tr.nodes.filter { it.parent == n.id }.sortedWith(compareBy({ it.flags and SF_FILL != 0 }, { it.id }))
        val g = GNode(n, d * (CW + GX), 0f)
        if (kids.isEmpty()) { g.y = row; row += (if (n.flags and SF_FILL != 0) FH else CH) + GY }
        else { val ys = kids.map { place(it, d + 1, seen) }; g.y = (ys.first() + ys.last()) / 2f }
        out[n.id] = g; return g.y
    }
    val seen = HashSet<Int>()
    tr.nodes.filter { tr.byId(it.parent) == null }.sortedBy { it.id }.forEach { place(it, 0, seen) }
    tr.nodes.forEach { if (it.id !in seen) place(it, 0, seen) }
    return out
}

@Composable
fun TreeGraph(ui: UiState, modifier: Modifier) {
    val tr = ui.tree; ui.tick
    var zm by remember { mutableFloatStateOf(1f) }; var ox by remember { mutableFloatStateOf(12f) }; var oy by remember { mutableFloatStateOf(12f) }
    val nodes = layout(tr)
    val paint = remember { android.graphics.Paint().apply { isAntiAlias = true } }
    fun fit(s: String, w: Float, p: android.graphics.Paint): String { if (p.measureText(s) <= w) return s; var e = s.length; while (e > 1 && p.measureText(s.substring(0, e) + "…") > w) e--; return s.substring(0, e) + "…" }
    if (nodes.isEmpty()) { Box(modifier.background(Pal.bg)) { androidx.compose.material3.Text(L("Дерево пусто: + Root или Capture → Node", "Empty tree: + Root or Capture → Node"), color = Pal.dim, fontSize = 12.sp, modifier = Modifier.padding(10.dp)) }; return }
    Canvas(modifier.background(Pal.bg).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val ns = layout(tr)
            fun hit(p: Offset): Pair<GNode, Int>? {   // карточка и кнопка (0 ▶, 1 Q, 2 ⇄, 3 FILL, -1 тело)
                val wx = (p.x - ox) / zm; val wy = (p.y - oy) / zm
                for (g in ns.values) if (wx >= g.x && wx <= g.x + CW && wy >= g.y && wy <= g.y + g.h) {
                    val ly = wy - g.y
                    return if (ly >= g.h - BTN_H) g to min(3, ((wx - g.x) / (CW / 4f)).toInt()) else g to -1
                }
                return null
            }
            val h0 = hit(down.position)
            var pressedFill = false
            if (h0 != null && h0.second == 3) { pressedFill = true; tr.sel = h0.first.n.id; Native.sectionCmd(4, h0.first.n.id, 1) }
            var moved = false
            while (true) {
                val ev = awaitPointerEvent()
                val pr = ev.changes.count { it.pressed }
                if (pr == 0) {
                    if (pressedFill) Native.sectionCmd(4, h0!!.first.n.id, 0)
                    else if (!moved && h0 != null) {
                        val id = h0.first.n.id; tr.sel = id
                        when (h0.second) { 0 -> Native.sectionCmd(1, id, 0); 1 -> Native.sectionCmd(2, id, 0); 2 -> Native.sectionCmd(3, id, 0) }
                    }
                    break
                }
                if (pr >= 2) {
                    moved = true
                    val z = ev.calculateZoom(); val c = ev.calculateCentroid(useCurrent = true); val pc = ev.calculateCentroid(useCurrent = false)
                    if (c.isSpecified && pc.isSpecified) {
                        val ns2 = (zm * z).coerceIn(0.3f, 3f); val k = ns2 / zm
                        ox = c.x - (pc.x - ox) * k + 0f; oy = c.y - (pc.y - oy) * k; zm = ns2
                    }
                    ev.changes.forEach { it.consume() }
                } else if (!pressedFill) {
                    val ch = ev.changes.first(); val d = ch.positionChange()
                    if (!moved && (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    if (moved) { ox += d.x; oy += d.y; ch.consume() }
                }
            }
        }
    }) {
        withTransform({ translate(ox, oy); scale(zm, zm, Offset.Zero) }) {
            // соединения
            for (g in nodes.values) {
                val p = tr.byId(g.n.parent)?.let { nodes[it.id] } ?: continue
                val a = Offset(p.x + CW, p.y + p.h / 2f); val b = Offset(g.x, g.y + g.h / 2f)
                val active = tr.cur == g.n.id || tr.ov == g.n.id; val next = tr.pend == g.n.id
                val col = if (active) Pal.orange else if (next) Pal.green else if (g.n.flags and SF_FILL != 0) Pal.yellow.copy(alpha = 0.6f) else Color(0xFF4A505E)
                val path = Path().apply { moveTo(a.x, a.y); cubicTo(a.x + GX * 0.6f, a.y, b.x - GX * 0.6f, b.y, b.x, b.y) }
                drawPath(path, col, style = Stroke(if (active || next) 3f else 1.6f, pathEffect = if (g.n.variantOf >= 0) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null))
                if (p.n.nextChance > 0f && g.n.flags and SF_FILL == 0) {
                    paint.textSize = 11f; paint.color = android.graphics.Color.argb(230, 230, 230, 230)
                    drawContext.canvas.nativeCanvas.drawText("${Math.round(p.n.nextChance * 100f)}%", (a.x + b.x) / 2f - 10f, (a.y + b.y) / 2f - 3f, paint)
                }
            }
            // карточки
            for (g in nodes.values) {
                val n = g.n; val isCur = tr.cur == n.id; val isOv = tr.ov == n.id; val isPend = tr.pend == n.id; val fill = n.flags and SF_FILL != 0
                val border = if (isOv) Pal.yellow else if (isCur) Pal.orange else if (isPend) Pal.green else if (tr.sel == n.id) Pal.text else Pal.line
                drawRoundRect(if (fill) Color(0xFF2A2514) else Pal.panel2, Offset(g.x, g.y), Size(CW, g.h), CornerRadius(6f))
                drawRoundRect(border, Offset(g.x, g.y), Size(CW, g.h), CornerRadius(6f), style = Stroke(if (isCur || isOv || isPend || tr.sel == n.id) 3f else 1f))
                paint.color = android.graphics.Color.argb(255, 235, 240, 245); paint.textSize = 14f
                drawContext.canvas.nativeCanvas.drawText(fit((if (ui.sectionHasCode(n)) "⌁ " else "") + n.name, CW - 14f, paint), g.x + 8f, g.y + 17f, paint)
                paint.color = android.graphics.Color.argb(200, 130, 160, 175); paint.textSize = 10f
                val tag = (if (fill) "FILL " else "") + (if (n.variantOf >= 0) "var · " else "") + String.format(java.util.Locale.US, "%.1f", n.len / 4f) + " bars" + (if (n.repeats > 0) " ×${n.repeats}" else "")
                drawContext.canvas.nativeCanvas.drawText(fit(tag, CW - 14f, paint), g.x + 8f, g.y + 30f, paint)
                if (!fill) {   // прогресс секции
                    val pr = if (isCur || isOv) (tr.phase / max(1f, n.len)).coerceIn(0f, 1f) else 0f
                    drawRect(Color(0xFF0E1014), Offset(g.x + 8f, g.y + 36f), Size(CW - 16f, 6f))
                    if (pr > 0f) drawRect(if (isOv) Pal.yellow else Pal.orange, Offset(g.x + 8f, g.y + 36f), Size((CW - 16f) * pr, 6f))
                }
                // кнопки ▶ Q ⇄ FILL
                val labels = listOf("▶", "Q", "⇄", "FILL"); val cols = listOf(Pal.green, Pal.blue, Pal.blue, if (isOv) Pal.yellow else Pal.btn)
                for (i in 0..3) {
                    val bx = g.x + i * CW / 4f + 2f; val by = g.y + g.h - BTN_H + 1f
                    drawRoundRect(cols[i].copy(alpha = 0.35f), Offset(bx, by), Size(CW / 4f - 4f, BTN_H - 4f), CornerRadius(3f))
                    paint.color = android.graphics.Color.WHITE; paint.textSize = 12f
                    val tw = paint.measureText(labels[i]); drawContext.canvas.nativeCanvas.drawText(labels[i], bx + (CW / 4f - 4f - tw) / 2f, by + 13f, paint)
                }
                if (isCur) drawCircle(Pal.orange, 4f, Offset(g.x + CW - 8f, g.y + 8f)) else if (isPend) drawCircle(Pal.green, 4f, Offset(g.x + CW - 8f, g.y + 8f)) else if (isOv) drawCircle(Pal.yellow, 4f, Offset(g.x + CW - 8f, g.y + 8f))
            }
        }
    }
}
