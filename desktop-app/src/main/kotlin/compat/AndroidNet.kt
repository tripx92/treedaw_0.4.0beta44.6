// Слой совместимости: минимальные реализации android.* для запуска общего Compose-кода на JVM Desktop.
// Всё "content://" сводится к обычным файлам (file:/// и пути). Реализовано ровно то, что вызывает общий код TreeDAW.
package android.net

import java.io.File
import java.net.URLDecoder

class Uri private constructor(private val s: String) {
    override fun toString() = s
    override fun equals(other: Any?) = other is Uri && other.s == s
    override fun hashCode() = s.hashCode()
    val scheme: String? get() = s.substringBefore(':', "").ifEmpty { null }
    /** Абсолютный путь файла для file:/// и treechildren:; иначе всё после схемы. */
    val path: String? get() = when {
        s.startsWith("file://") -> s.removePrefix("file://")
        s.startsWith("treechildren:") -> s.removePrefix("treechildren:")
        else -> s.substringAfter(':', s)
    }
    val lastPathSegment: String? get() = path?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
    fun toFile(): File? = path?.let { File(it) }
    companion object {
        @JvmStatic fun parse(s: String): Uri = Uri(s)
        @JvmStatic fun fromFile(f: File): Uri = Uri("file://" + f.absolutePath)
        @JvmStatic fun decode(s: String?): String = if (s == null) "" else runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
        internal fun raw(s: String) = Uri(s)
    }
}
