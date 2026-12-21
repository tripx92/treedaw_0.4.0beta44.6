package android.os

import java.io.Closeable
import java.io.File

object Build { object VERSION { const val SDK_INT = 34 }; const val MODEL = "Desktop" }
object Environment { const val DIRECTORY_MUSIC = "Music" }
object SystemClock { @JvmStatic fun uptimeMillis(): Long = System.nanoTime() / 1_000_000L }

/** Дескриптор файла для Native.exportToFd (JNI openFd открывает файл и отдаёт POSIX fd). */
class ParcelFileDescriptor(private val file: File) : Closeable {
    fun detachFd(): Int = com.minidaw.app.Native.openFd(file.absolutePath)
    override fun close() {}
}
