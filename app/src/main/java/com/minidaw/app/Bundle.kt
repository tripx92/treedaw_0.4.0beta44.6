package com.minidaw.app

import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Полное имя файла источника (с расширением) для поля "fileName" и поиска при переносе между ПК и Android. */
fun UiState.srcFileName(src: String): String {
    if (src.isEmpty()) return ""
    val u = runCatching { Uri.parse(src) }.getOrNull()
    if (u != null && u.scheme == "content") {
        runCatching { ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) return it.getString(0) } }
    }
    if (u?.scheme == "file" && !u.path.isNullOrEmpty()) return File(u.path!!).name
    val raw = u?.lastPathSegment ?: src
    return raw.substringAfterLast('/').substringAfterLast('\\').substringAfterLast(':')
}

private fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80).ifBlank { "sample.wav" }

private fun UiState.openAnyInputStream(src: String): InputStream? {
    if (src.isEmpty()) return null
    val fDirect = File(src)
    if (fDirect.isFile) return runCatching { fDirect.inputStream() }.getOrNull()
    val u = runCatching { Uri.parse(src) }.getOrNull() ?: return null
    if (u.scheme == "file" && !u.path.isNullOrEmpty()) {
        val fUri = File(u.path!!)
        if (fUri.isFile) return runCatching { fUri.inputStream() }.getOrNull()
    }
    return runCatching { ctx.contentResolver.openInputStream(u) }.getOrNull()
}

private fun UiState.openAnyOutputStream(out: Uri): OutputStream? {
    if (out.scheme == "file" && !out.path.isNullOrEmpty()) {
        return runCatching { File(out.path!!).outputStream() }.getOrNull()
    }
    return runCatching { ctx.contentResolver.openOutputStream(out, "wt") }.getOrNull()
}

/** Читаемость источника: если путь/Uri недоступен после переноса ПК <-> Android, ищем в filesDir/samples и в браузере. */
fun UiState.resolveSource(src: String, fileName: String): Uri? {
    val fDirect = File(src)
    if (src.isNotEmpty() && fDirect.isFile) return Uri.fromFile(fDirect)
    val u = runCatching { Uri.parse(src) }.getOrNull()
    if (u != null) {
        if (u.scheme == "file" && !u.path.isNullOrEmpty() && File(u.path!!).isFile) return u
        if (runCatching { ctx.contentResolver.openInputStream(u)?.use { true } ?: false }.getOrDefault(false)) return u
    }
    if (fileName.isEmpty()) return null
    val f = File(ProjectSamples.dir(this), safeName(fileName)); if (f.isFile) return Uri.fromFile(f)
    val fRaw = File(ProjectSamples.dir(this), File(fileName).name); if (fRaw.isFile) return Uri.fromFile(fRaw)
    (browser.entries + browser.picked).firstOrNull { !it.isDir && it.name.equals(fileName, true) }?.let { return it.uri }
    return null
}

/** Collect All and Save: упаковывает session.json + все аудиоклипы + все сэмплы Wavetable/Sampler в автономный ZIP (.treedaw). */
suspend fun UiState.saveBundle(out: Uri): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val root = JSONObject(sessionToJson()); val tr = root.optJSONArray("tracks")
        val written = HashSet<String>()
        val samplesDir = ProjectSamples.dir(this@saveBundle)
        var packed = 0
        val os = openAnyOutputStream(out) ?: error("Cannot open destination stream")
        os.buffered().use { bos ->
            ZipOutputStream(bos).use { zip ->
                var n = 0
                fun packSource(src: String, hintName: String): String? {
                    val fn = hintName.ifEmpty { srcFileName(src).ifEmpty { "sample_${n}.wav" } }
                    val entry = "samples/" + (n++) + "_" + safeName(fn)
                    val ins = openAnyInputStream(src)
                        ?: File(samplesDir, safeName(fn)).takeIf { it.isFile }?.inputStream()
                        ?: File(samplesDir, File(fn).name).takeIf { it.isFile }?.inputStream()
                    if (ins != null) {
                        ins.use { stream ->
                            zip.putNextEntry(ZipEntry(entry))
                            stream.copyTo(zip)
                            zip.closeEntry()
                        }
                        packed++
                        return entry
                    }
                    return null
                }

                if (tr != null) for (i in 0 until tr.length()) {
                    val to = tr.getJSONObject(i)
                    // 1. Все аудиоклипы и баунсы дорожки
                    val cl = to.optJSONArray("clips")
                    if (cl != null) for (j in 0 until cl.length()) {
                        val co = cl.getJSONObject(j)
                        val src = co.optString("src"); val wav = co.optString("wav")
                        if (src.isNotEmpty()) {
                            val fn = co.optString("fileName")
                            val entry = packSource(src, fn)
                            if (entry != null) co.put("bundle", entry)
                        } else if (wav.isNotEmpty() && written.add(wav)) {
                            val f = File(samplesDir, wav)
                            if (f.isFile) {
                                val entry = "samples/" + safeName(wav)
                                zip.putNextEntry(ZipEntry(entry)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                                co.put("bundle", entry)
                                packed++
                            }
                        }
                    }
                    // 2. Все сэмплы Wavetable / Sampler дорожки
                    val wtSmp = to.optJSONArray("wtSmp")
                    if (wtSmp != null) for (j in 0 until wtSmp.length()) {
                        val so = wtSmp.getJSONObject(j)
                        val src = so.optString("src")
                        if (src.isNotEmpty()) {
                            val entry = packSource(src, srcFileName(src))
                            if (entry != null) so.put("bundle", entry)
                        }
                    }
                }
                zip.putNextEntry(ZipEntry("session.json"))
                zip.write(root.toString(1).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        message = L("Collect & Save: упаковано файлов — $packed", "Collect & Save: $packed audio files packed")
        true
    }.getOrElse { message = "Collect & Save failed: ${it.message}"; false }
}

/** Открыть переносимый .treedaw (ZIP): распаковывает все сэмплы в локальную папку проекта и перепривязывает пути (ПК <-> Android). */
suspend fun UiState.openBundle(inp: Uri) {
    val json = withContext(Dispatchers.IO) {
        runCatching {
            var text: String? = null
            val dir = ProjectSamples.dir(this@openBundle)
            val ins = openAnyInputStream(inp.toString()) ?: error("Cannot open bundle stream")
            ins.buffered().use { bis ->
                ZipInputStream(bis).use { zin ->
                    var e = zin.nextEntry
                    while (e != null) {
                        val name = e.name
                        if (name == "session.json") text = zin.readBytes().toString(Charsets.UTF_8)
                        else if (name.startsWith("samples/") && !e.isDirectory) {
                            val f = File(dir, File(name).name)
                            f.outputStream().use { zin.copyTo(it) }
                        }
                        zin.closeEntry(); e = zin.nextEntry
                    }
                }
            }
            val root = JSONObject(text ?: error("session.json not found"))
            val tr = root.optJSONArray("tracks")
            if (tr != null) for (i in 0 until tr.length()) {
                val to = tr.getJSONObject(i)
                val cl = to.optJSONArray("clips")
                if (cl != null) for (j in 0 until cl.length()) {
                    val co = cl.getJSONObject(j); val b = co.optString("bundle")
                    if (b.isNotEmpty()) {
                        val f = File(dir, File(b).name)
                        if (f.isFile) { co.put("src", Uri.fromFile(f).toString()); co.put("fileName", f.name) }
                    }
                }
                val wtSmp = to.optJSONArray("wtSmp")
                if (wtSmp != null) for (j in 0 until wtSmp.length()) {
                    val so = wtSmp.getJSONObject(j); val b = so.optString("bundle")
                    if (b.isNotEmpty()) {
                        val f = File(dir, File(b).name)
                        if (f.isFile) so.put("src", Uri.fromFile(f).toString())
                    }
                }
            }
            root.toString()
        }.getOrElse { message = "Cannot open bundle: ${it.message}"; null }
    }
    if (json != null) loadSessionJson(json)
}
