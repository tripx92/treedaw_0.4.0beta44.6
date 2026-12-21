package android.database

import java.io.Closeable

/** Курсор по готовому списку строк (значения Any?). */
class Cursor(private val rows: List<Array<Any?>>) : Closeable {
    private var pos = -1
    val count: Int get() = rows.size
    fun moveToFirst(): Boolean { pos = 0; return rows.isNotEmpty() }
    fun moveToNext(): Boolean { pos++; return pos < rows.size }
    fun isNull(i: Int): Boolean = rows[pos][i] == null
    fun getString(i: Int): String = rows[pos][i]?.toString() ?: ""
    fun getLong(i: Int): Long = (rows[pos][i] as? Number)?.toLong() ?: rows[pos][i]?.toString()?.toLongOrNull() ?: 0L
    fun getInt(i: Int): Int = getLong(i).toInt()
    override fun close() {}
}
