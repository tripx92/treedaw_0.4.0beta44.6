package android.content

import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

class ContentValues {
    val map = HashMap<String, Any?>()
    fun put(k: String, v: Any?) { map[k] = v }
    fun putNull(k: String) { map[k] = null }
}

object Intent { const val FLAG_GRANT_READ_URI_PERMISSION = 1; const val FLAG_GRANT_WRITE_URI_PERMISSION = 2 }

/** SharedPreferences в ~/.treedaw/prefs/<name>.properties. */
class SharedPreferences(private val file: File) {
    private val p = Properties().also { if (file.isFile) runCatching { file.inputStream().use { s -> it.load(s) } } }
    fun contains(k: String) = p.containsKey(k)
    fun getString(k: String, d: String?): String? = p.getProperty(k, d)
    fun getInt(k: String, d: Int): Int = p.getProperty(k)?.toIntOrNull() ?: d
    fun getLong(k: String, d: Long): Long = p.getProperty(k)?.toLongOrNull() ?: d
    fun getFloat(k: String, d: Float): Float = p.getProperty(k)?.toFloatOrNull() ?: d
    fun getBoolean(k: String, d: Boolean): Boolean = p.getProperty(k)?.toBooleanStrictOrNull() ?: d
    fun edit() = Editor()
    inner class Editor {
        fun putString(k: String, v: String?) = apply { if (v == null) p.remove(k) else p.setProperty(k, v) }
        fun putInt(k: String, v: Int) = apply { p.setProperty(k, v.toString()) }
        fun putLong(k: String, v: Long) = apply { p.setProperty(k, v.toString()) }
        fun putFloat(k: String, v: Float) = apply { p.setProperty(k, v.toString()) }
        fun putBoolean(k: String, v: Boolean) = apply { p.setProperty(k, v.toString()) }
        fun remove(k: String) = apply { p.remove(k) }
        fun clear() = apply { p.clear() }
        fun apply() { synchronized(this@SharedPreferences) { runCatching { file.parentFile.mkdirs(); file.outputStream().use { s -> p.store(s, null) } } } }
        fun commit(): Boolean { apply(); return true }
    }
}

data class UriPermission(val uri: Uri, val isReadPermission: Boolean = true, val isWritePermission: Boolean = true)

class ContentResolver {
    val persistedUriPermissions: List<UriPermission> get() = emptyList()
    private fun fileOf(uri: Uri): File = File(uri.path ?: "")
    fun openInputStream(uri: Uri): InputStream? = FileInputStream(fileOf(uri))
    fun openOutputStream(uri: Uri, mode: String = "w"): OutputStream? { fileOf(uri).parentFile?.mkdirs(); return FileOutputStream(fileOf(uri), mode.startsWith("wa")) }
    fun openFileDescriptor(uri: Uri, mode: String): ParcelFileDescriptor? { fileOf(uri).parentFile?.mkdirs(); return ParcelFileDescriptor(fileOf(uri)) }
    fun takePersistableUriPermission(uri: Uri, flags: Int) {}
    fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? {
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME)
        fun row(f: File): Array<Any?> = Array(cols.size) { i -> when (cols[i]) {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID -> f.absolutePath
            OpenableColumns.DISPLAY_NAME -> f.name
            DocumentsContract.Document.COLUMN_MIME_TYPE -> if (f.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
            OpenableColumns.SIZE -> if (f.isFile) f.length() else null
            DocumentsContract.Document.COLUMN_LAST_MODIFIED -> f.lastModified()
            else -> null } }
        val f = fileOf(uri)
        return if (uri.scheme == "treechildren") Cursor((f.listFiles() ?: emptyArray()).map { row(it) })
        else if (f.exists()) Cursor(listOf(row(f))) else null
    }
    /** MediaStore.insert: файл в ~/Music/<RELATIVE_PATH без "Music/">; возвращает file-Uri. */
    fun insert(url: Uri, cv: ContentValues): Uri? {
        val name = cv.map[MediaStore.Audio.Media.DISPLAY_NAME]?.toString() ?: return null
        val rel = cv.map[MediaStore.Audio.Media.RELATIVE_PATH]?.toString() ?: "Music/MiniDAW"
        val base = File(System.getProperty("user.home"), "Music/" + rel.removePrefix("Music/"))
        base.mkdirs(); return Uri.fromFile(File(base, name))
    }
    fun update(uri: Uri, cv: ContentValues, where: String?, args: Array<String>?): Int = 1
    fun delete(uri: Uri, where: String?, args: Array<String>?): Int = if (fileOf(uri).delete()) 1 else 0
}

class Context(val rootDir: File = File(System.getProperty("user.home"), ".treedaw")) {
    val filesDir: File = File(rootDir, "files").apply { mkdirs() }
    val cacheDir: File = File(rootDir, "cache").apply { mkdirs() }
    val contentResolver = ContentResolver()
    private val prefs = HashMap<String, SharedPreferences>()
    @Synchronized fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs.getOrPut(name) { SharedPreferences(File(rootDir, "prefs/$name.properties")) }
    fun getExternalFilesDir(type: String?): File? = File(System.getProperty("user.home"), "Music/MiniDAW").apply { mkdirs() }
    companion object { const val MODE_PRIVATE = 0 }
}
