package android.graphics

object Color {
    const val WHITE = -1; const val YELLOW = 0xFFFFFF00.toInt()
    @JvmStatic fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b
}

class Typeface private constructor(val bold: Boolean) {
    companion object { @JvmField val DEFAULT = Typeface(false); @JvmField val DEFAULT_BOLD = Typeface(true) }
}

/** Только поля, которые читает общий код (текст на Canvas); отрисовка - com.minidaw.app.drawText (Skia). */
class Paint {
    enum class Align { LEFT, CENTER, RIGHT }
    var isAntiAlias = true
    var textSize = 12f
    var color = -1
    var alpha: Int
        get() = (color ushr 24) and 0xff
        set(v) { color = (color and 0x00ffffff) or ((v and 0xff) shl 24) }
    var textAlign = Align.LEFT
    var typeface: Typeface? = null
    fun measureText(s: String): Float = com.minidaw.app.skiaFont(textSize, typeface?.bold == true).measureTextWidth(s)
}
