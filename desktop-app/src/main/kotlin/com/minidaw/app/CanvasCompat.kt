package com.minidaw.app

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Typeface

// Текст на Canvas: общий код вызывает nativeCanvas.drawText(text, x, y, android.graphics.Paint). На Desktop nativeCanvas - org.jetbrains.skia.Canvas.
private val fonts = HashMap<Long, Font>()
fun skiaFont(size: Float, bold: Boolean): Font = synchronized(fonts) {
    fonts.getOrPut((size.toRawBits().toLong() shl 1) or (if (bold) 1L else 0L)) {
        Font(if (bold) Typeface.makeFromName(null, FontStyle.BOLD) else Typeface.makeDefault(), size)
    }
}
private val skPaint = org.jetbrains.skia.Paint()

fun org.jetbrains.skia.Canvas.drawText(text: String, x: Float, y: Float, p: android.graphics.Paint) {
    val f = skiaFont(p.textSize, p.typeface?.bold == true)
    val w = f.measureTextWidth(text)
    val dx = when (p.textAlign) { android.graphics.Paint.Align.LEFT -> 0f; android.graphics.Paint.Align.CENTER -> w / 2f; android.graphics.Paint.Align.RIGHT -> w }
    skPaint.color = p.color; skPaint.isAntiAlias = p.isAntiAlias
    drawString(text, x - dx, y, f, skPaint)
}
fun org.jetbrains.skia.Canvas.clipRect(l: Float, t: Float, r: Float, b: Float) { clipRect(Rect.makeLTRB(l, t, r, b)) }
