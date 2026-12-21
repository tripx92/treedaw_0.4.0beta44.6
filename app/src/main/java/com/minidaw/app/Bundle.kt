package com.minidaw.app

import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Полное имя файла источника (с расширением) для поля "fileName" и поиска при недоступном content://. */
fun UiState.srcFileName(src: String): String {
    if (src.isEmpty()) return ""
    val u = runCatching { Uri.parse(src) }.getOrNull() ?: return ""
    runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) return it.getString(0) } }
    return u.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: ""
}

private fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80).ifBlank { "sample" }

/** Читаемость источника: если content:// недоступен, ищем fileName в filesDir/samples и в текущей папке BRW. Возвращает Uri для загрузки или null. */
fun UiState.resolveSource(src: String, fileName: String): Uri? {
    val u = runCatching { Uri.parse(src) }.getOrNull()
    if (u != null && runCatching { ctx.contentResolver.openInputStream(u)?.use { true } ?: false }.getOrDefault(false)) return u
    if (fileName.isEmpty()) return null
    val f = File(ProjectSamples.dir(this), safeName(fileName)); if (f.isFile) return Uri.fromFile(f)
    (browser.entries + browser.picked).firstOrNull { !it.isDir && it.name.equals(fileName, true) }?.let { return it.uri }
    return null
}

/** Сохранить проект как ZIP (.treedaw): session.json + все сэмплы в samples/. Выполняется в фоне. */
suspend fun UiState.saveBundle(out: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val root = JSONObject(sessionToJson()); val tr = root.optJSONArray("tracks")
        val written = HashSet<String>()
        ctx.contentResolver.openOutputStream(out, "wt")!!.buffered().use { os ->
            ZipOutputStream(os).use { zip ->
                var n = 0
                if (tr != null) for (i in 0 until tr.length()) {
                    val cl = tr.getJSONObject(i).optJSONArray("clips") ?: continue
                    for (j in 0 until cl.length()) {
                        val co = cl.getJSONObject(j)
                        val src = co.optString("src"); val wav = co.optString("wav")
                        if (src.isNotEmpty()) {
                            val fn = co.optString("fileName").ifEmpty { "sample.wav" }; val entry = "samples/" + (n++) + "_" + safeName(fn)
                            val ok = runCatching { ctx.contentResolver.openInputStream(Uri.parse(src))?.use { ins -> zip.putNextEntry(ZipEntry(entry)); ins.copyTo(zip); zip.closeEntry(); true } ?: false }.getOrDefault(false)
                            if (ok) co.put("bundle", entry) else message = L("Не удалось прочитать ", "Cannot read ") + fn
                        } else if (wav.isNotEmpty() && written.add(wav)) {
                            val f = File(ProjectSamples.dir(this@saveBundle), wav)
                            if (f.isFile) { zip.putNextEntry(ZipEntry("samples/" + safeName(wav))); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
                        }
                    }
                }
                zip.putNextEntry(ZipEntry("session.json")); zip.write(root.toString(1).toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
        }
        true
    }.getOrElse { message = "Bundle save failed: ${it.message}"; false }
}

/** Открыть .treedaw: сэмплы распаковываются в filesDir/samples/, ссылки src переписываются на распакованные файлы. */
suspend fun UiState.openBundle(inp: Uri) {
    val json = withContext(Dispatchers.IO) {
        runCatching {
            var text: String? = null; val dir = ProjectSamples.dir(this@openBundle)
            ctx.contentResolver.openInputStream(inp)!!.buffered().use { ins ->
                ZipInputStream(ins).use { zin ->
                    var e = zin.nextEntry
                    while (e != null) {
                        val name = e.name
                        if (name == "session.json") text = zin.readBytes().toString(Charsets.UTF_8)
                        else if (name.startsWith("samples/") && !e.isDirectory) {
                            val f = File(dir, File(name).name)   // только имя файла: защита от ../
                            f.outputStream().use { zin.copyTo(it) }
                        }
                        zin.closeEntry(); e = zin.nextEntry
                    }
                }
            }
            val root = JSONObject(text ?: error("session.json not found")); val tr = root.optJSONArray("tracks")
            if (tr != null) for (i in 0 until tr.length()) {
                val cl = tr.getJSONObject(i).optJSONArray("clips") ?: continue
                for (j in 0 until cl.length()) {
                    val co = cl.getJSONObject(j); val b = co.optString("bundle")
                    if (b.isNotEmpty()) { val f = File(dir, File(b).name); if (f.isFile) co.put("src", Uri.fromFile(f).toString()) }
                }
            }
            root.toString()
        }.getOrElse { message = "Cannot open bundle: ${it.message}"; null }
    }
    if (json != null) loadSessionJson(json)
}
