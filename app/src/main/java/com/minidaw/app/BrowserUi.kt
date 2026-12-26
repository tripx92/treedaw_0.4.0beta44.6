package com.minidaw.app
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.roundToInt
import java.io.File

val AUDIO_EXT = setOf("wav", "flac", "m4a", "aac", "opus", "ogg", "mp3", "mid", "midi", "mp4", "mov", "mkv", "webm")

class Entry(val name: String, val docId: String, val isDir: Boolean, val uri: Uri)

class BrowserState {
    var tree by mutableStateOf<Uri?>(null)
    val stack = mutableStateListOf<Pair<String, String>>()      // (docId, name)
    val entries = mutableStateListOf<Entry>()
    val picked = mutableStateListOf<Entry>()                    // файлы, выбранные через системный проводник (OpenMultipleDocuments)
    var flat by mutableStateOf(true)                            // true: плоский список выбранных файлов, false: обзор папки
    var query by mutableStateOf("")                             // фильтр "Search (Ctrl+F)"
    var previewing by mutableStateOf<String?>(null)
    var src by mutableIntStateOf(0)                             // 0 Picked, 1 Project (filesDir/samples), 2 Places (закреплённые папки)
    var autoPrev by mutableStateOf(true)                        // 🎧 Auto: тап по файлу сразу играет его
    val project = mutableStateListOf<Entry>()
    val places = mutableStateListOf<Pair<String, Uri>>()        // закреплённые папки; хранятся в SharedPreferences("treedaw_places")
    var simRef by mutableStateOf<String?>(null)                 // ≈: docId эталонного файла
    val simScore = mutableStateMapOf<String, Float>()           // ≈: docId -> сходство, %
    var simBusy by mutableStateOf(false)
    var job: Job? = null
    var track: AudioTrack? = null
}

fun listDir(ctx: Context, tree: Uri, docId: String): List<Entry> {
    val out = ArrayList<Entry>()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
    runCatching {
        ctx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = c.getString(1) ?: continue; val dir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                if (dir || name.substringAfterLast('.', "").lowercase() in AUDIO_EXT) out.add(Entry(name, id, dir, DocumentsContract.buildDocumentUriUsingTree(tree, id)))
            }
        }
    }
    return out.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
}

fun UiState.browserAddFiles(uris: List<Uri>) {
    val b = browser
    for (u in uris) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        var name = u.lastPathSegment?.substringAfterLast('/') ?: "file"
        runCatching { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let { name = it } } }
        if (b.picked.none { it.uri == u }) b.picked.add(Entry(name, u.toString(), false, u))
    }
    b.flat = true; showBrowser = true
}
fun UiState.placesLoad() {
    val b = browser; if (b.places.isNotEmpty()) return
    val p = ctx.getSharedPreferences("treedaw_places", Context.MODE_PRIVATE)
    val n = p.getInt("n", 0)
    for (i in 0 until n) { val u = p.getString("u$i", null) ?: continue; b.places.add((p.getString("n$i", null) ?: "Folder") to Uri.parse(u)) }
}
private fun UiState.placesSave() {
    val e = ctx.getSharedPreferences("treedaw_places", Context.MODE_PRIVATE).edit().clear(); val b = browser
    e.putInt("n", b.places.size); b.places.forEachIndexed { i, (n, u) -> e.putString("n$i", n); e.putString("u$i", u.toString()) }; e.apply()
}
fun UiState.placePin(name: String, uri: Uri) { val b = browser; if (b.places.none { it.second == uri }) { b.places.add(name to uri); placesSave() } }
fun UiState.placeRemove(i: Int) { val b = browser; if (i in b.places.indices) { b.places.removeAt(i); placesSave() } }
fun UiState.browserProjectRefresh() {
    val b = browser
    scope.launch {
        val l = withContext(Dispatchers.IO) {
            ProjectSamples.dir(this@browserProjectRefresh).listFiles()?.filter { it.isFile && it.extension.lowercase() in AUDIO_EXT }?.sortedBy { it.name.lowercase() }?.map { Entry(it.name, it.absolutePath, false, Uri.fromFile(it)) } ?: emptyList()
        }
        b.project.clear(); b.project.addAll(l)
    }
}
/** Smart Load: файл попадает туда, куда его ждёт выбранная дорожка. */
fun UiState.smartLoad(e: Entry) {
    if (e.isDir) return
    val ext = e.name.substringAfterLast('.', "").lowercase(); val isMid = ext == "mid" || ext == "midi"
    val scene = if (selScene >= 0) selScene else 0
    var t = selectedTrack
    if (isMid) {
        if (t == null || !t.isInst) { t = addTrack(1) ?: return; selTrack = t.id }
        selScene = scene; loadMidiClip(t, scene, e.uri); message = L("MIDI → ${t.name} / сцена ${scene + 1}", "MIDI → ${t.name} / scene ${scene + 1}"); return
    }
    if (t != null && t.isInst) {
        when (t.instType) {
            5 -> { loadInstSample(t.id, e.uri); message = L("Сэмпл → Sampler (${t.name})", "Sample → Sampler (${t.name})") }
            12 -> { loadInstSample(t.id, e.uri); message = L("Сэмпл → Slicer (${t.name})", "Sample → Slicer (${t.name})") }
            8 -> { loadSubLayer(t.id, e.uri); message = L("Сэмпл → слой атаки Pure Sub (${t.name})", "Sample → Pure Sub attack layer (${t.name})") }
            7 -> { loadWtSample(t.id, 0, e.uri); message = L("Сэмпл → таблица Wavetable (${t.name})", "Sample → Wavetable table (${t.name})") }
            else -> message = L("У этого инструмента нет слота для сэмпла. Выберите аудио-дорожку, Sampler, Pure Sub или Wavetable.", "This instrument has no sample slot. Select an audio track, Sampler, Pure Sub or Wavetable.")
        }
        return
    }
    if (t == null || t.isGroup || t.type != 0 || !t.clips[scene].empty) { t = addTrack(0) ?: return; selTrack = t.id }
    selScene = scene; loadAudio(t.id, scene, e.uri)
}
fun UiState.browserOpen(uri: Uri) {
    val b = browser; b.tree = uri; b.flat = false
    val root = DocumentsContract.getTreeDocumentId(uri)
    b.stack.clear(); b.stack.add(root to (if (uri.scheme == "file") root else "/")); browserRefresh()
}
fun UiState.browserRefresh() {
    val b = browser; val tree = b.tree ?: return; val cur = b.stack.lastOrNull() ?: return
    scope.launch { val l = withContext(Dispatchers.IO) { listDir(ctx, tree, cur.first) }; b.entries.clear(); b.entries.addAll(l) }
}
fun UiState.browserStopPreview() { val b = browser; b.job?.cancel(); b.job = null; runCatching { b.track?.stop(); b.track?.release() }; b.track = null; b.previewing = null }
fun UiState.browserPreview(e: Entry) {
    val b = browser; if (b.previewing == e.docId) { browserStopPreview(); return }
    browserStopPreview(); b.previewing = e.docId
    b.job = scope.launch(Dispatchers.IO) {
        val d = AudioDecoder.decode(ctx, e.uri, 40)
        if (d == null) { withContext(Dispatchers.Main) { message = "Cannot decode ${e.name}"; b.previewing = null }; return@launch }
        val stereo = if (d.channels == 1) FloatArray(d.frames * 2).also { for (i in 0 until d.frames) { it[i * 2] = d.data[i]; it[i * 2 + 1] = d.data[i] } } else d.data
        val minBuf = AudioTrack.getMinBufferSize(d.rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val at = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(d.rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(minBuf, 16384)).setTransferMode(AudioTrack.MODE_STREAM).build()
        b.track = at; runCatching { at.setVolume(project[12].coerceIn(0f, 1f).let { if (it <= 0.001f) 0.8f else it }) }; at.play()
        var p = 0
        while (isActive && p < stereo.size) { val n = minOf(4096, stereo.size - p); at.write(stereo, p, n, AudioTrack.WRITE_BLOCKING); p += n }
        withContext(Dispatchers.Main) { if (b.previewing == e.docId) browserStopPreview() }
    }
}

private data class TreeRow(val entry: Entry, val depth: Int)

private object LiveBrowserState {
    val colNames = listOf("Red", "Orange", "Yellow", "Green", "Blue", "Purple", "Gray")
    val colColors = listOf(Color(0xFFFF4D4D), Color(0xFFFF9E2C), Color(0xFFFFD83B), Color(0xFF39D96C), Color(0xFF47A8FF), Color(0xFFB36BFF), Color(0xFF9AA3AD))
    val categories = listOf("All", "Audio", "Drums", "MIDI", "Video", "Instruments", "Audio FX")
    var selCollection by mutableIntStateOf(-1)
    var selCategory by mutableIntStateOf(0)
    val tags = mutableStateMapOf<String, Int>()
    val expanded = mutableStateMapOf<String, List<Entry>>()
    val loading = mutableStateMapOf<String, Boolean>()
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun BrowserPanel(ui: UiState, modifier: Modifier = Modifier) {
    val b = ui.browser
    LaunchedEffect(Unit) {
        ui.placesLoad()
        if (IS_DESKTOP_JVM && b.tree == null && b.picked.isEmpty()) desktopStartDir()?.let { b.src = 2; ui.browserOpen(Uri.fromFile(it)) }
    }
    Column(modifier.background(Pal.panel).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // Одна компактная строка поиска сверху (как в Ableton Live 11)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.weight(1f).height(24.dp)
                    .background(Pal.field, RoundedCornerShape(12.dp))
                    .border(1.dp, if (b.query.isNotEmpty()) Pal.orange else Pal.line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("⌕", color = if (b.query.isNotEmpty()) Pal.orange else Pal.dim, fontSize = 12.sp)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (b.query.isEmpty()) Text("Search (Ctrl + F)", color = Pal.dim, fontSize = 10.sp, maxLines = 1)
                    androidx.compose.foundation.text.BasicTextField(b.query, { b.query = it }, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Pal.text, fontSize = 11.sp), cursorBrush = androidx.compose.ui.graphics.SolidColor(Pal.orange), modifier = Modifier.fillMaxWidth())
                }
                if (b.query.isNotEmpty()) {
                    Box(Modifier.size(16.dp).clip(RoundedCornerShape(8.dp)).background(Pal.btn).clickable { b.query = "" }, contentAlignment = Alignment.Center) {
                        Text("✕", color = Pal.text, fontSize = 9.sp)
                    }
                }
            }
            Btn("🎧", b.autoPrev, Modifier.width(26.dp).height(24.dp), Pal.green) { b.autoPrev = !b.autoPrev }
            Btn("✕", false, Modifier.width(24.dp).height(24.dp)) { ui.browserStopPreview(); ui.showBrowser = false }
        }
        // Навигационная строка текущей папки / действий
        if (b.src == 1) {
            Text(L("Project: ${b.project.size} файлов", "Project: ${b.project.size} files"), color = Pal.dim, fontSize = 10.sp)
        } else if (b.flat) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (b.picked.isEmpty()) L("Picked: пусто", "Picked: empty") else "${b.picked.size} files", color = Pal.dim, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Btn("+ Files…", false, Modifier.width(56.dp).height(20.dp), Pal.blue) { ui.dialog = "files" }
                if (b.picked.isNotEmpty()) Btn("Clear", false, Modifier.width(40.dp).height(20.dp)) { ui.browserStopPreview(); b.picked.clear() }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn("..", false, Modifier.width(24.dp).height(20.dp)) {
                    if (b.stack.size > 1) { b.stack.removeAt(b.stack.size - 1); ui.browserRefresh() }
                    else if (b.tree?.scheme == "file") { b.tree?.path?.let { File(it).parentFile }?.let { ui.browserOpen(Uri.fromFile(it)) } }
                }
                Text(if (b.tree?.scheme == "file") (b.stack.lastOrNull()?.first ?: "") else b.stack.joinToString("/") { it.second }.replace("//", "/"), color = Pal.dim, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (b.simBusy) Text("≈ …", color = Pal.orange, fontSize = 9.sp)
                if (b.simRef != null) Btn("≈ ✕", false, Modifier.width(32.dp).height(20.dp), Pal.red) { ui.browserSimilarReset() }
                Btn("📌", false, Modifier.width(22.dp).height(20.dp), Pal.green) {
                    val t = b.tree; if (t == null) ui.dialog = "tree" else ui.placePin((b.stack.firstOrNull()?.second?.takeIf { it != "/" } ?: Uri.decode(t.lastPathSegment ?: "Folder").substringAfterLast('/').substringAfterLast(':').ifBlank { "Folder" }), t)
                }
            }
        }
        val target = ui.selectedTrack
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.width(86.dp).fillMaxHeight().background(Pal.panel).padding(4.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("COLLECTIONS", color = Pal.dim, fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                LiveBrowserState.colNames.forEachIndexed { idx, cname ->
                    val active = LiveBrowserState.selCollection == idx
                    Row(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(3.dp)).background(if (active) Pal.btn else Color.Transparent)
                        .clickable { LiveBrowserState.selCollection = if (active) -1 else idx }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(LiveBrowserState.colColors[idx]))
                        Text(cname, color = Pal.text, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
                Text("CATEGORIES", color = Pal.dim, fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                LiveBrowserState.categories.forEachIndexed { idx, catName ->
                    val active = LiveBrowserState.selCategory == idx && LiveBrowserState.selCollection < 0
                    Row(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(3.dp)).background(if (active) Pal.orange else Color.Transparent)
                        .clickable { LiveBrowserState.selCategory = idx; LiveBrowserState.selCollection = -1 }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(catName, color = Pal.text, fontSize = 10.sp, fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.Bold else null, maxLines = 1)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
                Text("PLACES", color = Pal.dim, fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                @Composable fun PlaceRow(label: String, active: Boolean, onClick: () -> Unit) {
                    Row(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(3.dp)).background(if (active) Pal.btn else Color.Transparent)
                        .clickable(onClick = onClick).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Pal.text, fontSize = 10.sp, fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                PlaceRow("Picked", b.src == 0) { b.src = 0; b.flat = true }
                PlaceRow("Project", b.src == 1) { b.src = 1; ui.browserProjectRefresh() }
                if (IS_DESKTOP_JVM) {
                    val quick = remember { desktopQuickDirs() }; val drives = remember { desktopDrives() }
                    for (pl in quick) PlaceRow("📁 ${pl.label}", b.src == 2 && b.tree == Uri.fromFile(pl.dir)) { b.src = 2; b.flat = false; ui.browserOpen(Uri.fromFile(pl.dir)) }
                    for (pl in drives) PlaceRow("💽 ${pl.label}", b.src == 2 && b.tree == Uri.fromFile(pl.dir)) { b.src = 2; b.flat = false; ui.browserOpen(Uri.fromFile(pl.dir)) }
                }
                b.places.forEachIndexed { i, (n, u) ->
                    Row(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(3.dp)).background(if (b.src == 2 && b.tree == u) Pal.btn else Color.Transparent)
                        .clickable { b.src = 2; b.flat = false; ui.browserOpen(u) }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("📁 $n", color = Pal.text, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("×", color = Pal.dim, fontSize = 10.sp, modifier = Modifier.clickable { ui.placeRemove(i) }.padding(start = 2.dp))
                    }
                }
                PlaceRow("+ Add Folder…", false) { ui.dialog = "tree" }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text(smartHint(target, ui.selScene), color = Pal.dim, fontSize = 10.sp, maxLines = 2)
                if (LiveBrowserState.selCategory == 5 && LiveBrowserState.selCollection < 0) {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        items(Names.inst.mapIndexed { i, n -> i to n }.filter { b.query.isBlank() || it.second.contains(b.query, ignoreCase = true) }) { (idx, name) ->
                            Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("🎹", fontSize = 11.sp)
                                Text(name, color = Pal.text, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                Btn("Load", false, Modifier.width(44.dp).height(22.dp), Pal.orange) {
                                    val tr = target?.takeIf { it.isInst } ?: run { ui.addTrack(1); ui.tracks.lastOrNull { it.cfg[0] > 0.5f } }
                                    if (tr != null) { ui.selTrack = tr.id; ui.setInstType(tr, idx) }
                                }
                            }
                        }
                    }
                } else if (LiveBrowserState.selCategory == 6 && LiveBrowserState.selCollection < 0) {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        items(Names.fx.mapIndexed { i, n -> i to n }.filter { b.query.isBlank() || it.second.contains(b.query, ignoreCase = true) }) { (idx, name) ->
                            Row(Modifier.fillMaxWidth().height(28.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("🎛", fontSize = 11.sp)
                                Text(name, color = Pal.text, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                Btn("+ FX", false, Modifier.width(44.dp).height(22.dp), Pal.blue) {
                                    val tr = target ?: ui.tracks.firstOrNull { it.cfg[0] > 0.5f }
                                    if (tr != null) { val freeSlot = (0 until 32).firstOrNull { tr.cfg[fxTypeIdx(it)].toInt() < 0 } ?: 0; ui.setFxType(tr, freeSlot, idx); LiveUi.openDetail(1) }
                                }
                            }
                        }
                    }
                } else {
                    val rawList = if (b.src == 1) b.project else if (b.flat) b.picked else b.entries
                    fun matchEntry(e: Entry): Boolean {
                        val qOk = b.query.isBlank() || e.name.contains(b.query, ignoreCase = true)
                        val cOk = LiveBrowserState.selCollection < 0 || LiveBrowserState.tags[e.docId] == LiveBrowserState.selCollection
                        val ext = e.name.substringAfterLast('.', "").lowercase(); val low = e.name.lowercase()
                        val catOk = e.isDir || when (LiveBrowserState.selCategory) {
                            1 -> ext in listOf("wav", "flac", "mp3", "ogg", "m4a", "aac", "opus")
                            2 -> ext in listOf("wav", "flac", "mp3", "ogg") && listOf("kick", "snare", "hat", "clap", "tom", "perc", "drum", "808", "909", "rim", "cym").any { it in low }
                            3 -> ext in listOf("mid", "midi")
                            4 -> isVideoFileName(e.name)
                            else -> true
                        }
                        return qOk && cOk && catOk
                    }
                    val baseSorted = rawList.filter(::matchEntry)
                        .let { l -> if (b.simRef != null && !b.flat && b.src != 1) l.sortedWith(compareBy({ !it.isDir }, { -(b.simScore[it.docId] ?: -1f) })) else l }
                    val treeRows = ArrayList<TreeRow>()
                    fun appendTree(itemsList: List<Entry>, depth: Int) {
                        for (it in itemsList) {
                            if (!matchEntry(it)) continue
                            treeRows.add(TreeRow(it, depth))
                            if (it.isDir && depth < 5) {
                                LiveBrowserState.expanded[it.docId]?.let { kids -> appendTree(kids, depth + 1) }
                            }
                        }
                    }
                    appendTree(baseSorted, 0)
                    fun toggleDir(dir: Entry) {
                        if (LiveBrowserState.expanded.containsKey(dir.docId)) {
                            LiveBrowserState.expanded.remove(dir.docId)
                        } else {
                            val tr = b.tree ?: return
                            if (LiveBrowserState.loading[dir.docId] == true) return
                            LiveBrowserState.loading[dir.docId] = true
                            ui.scope.launch {
                                val kids = withContext(Dispatchers.IO) { listDir(ui.ctx, tr, dir.docId) }
                                LiveBrowserState.expanded[dir.docId] = kids
                                LiveBrowserState.loading.remove(dir.docId)
                            }
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        items(treeRows, key = { "${it.depth}:${it.entry.docId}" }) { row ->
                            val e = row.entry
                            val isExp = e.isDir && LiveBrowserState.expanded.containsKey(e.docId)
                            val tagIdx = LiveBrowserState.tags[e.docId] ?: -1
                            Row(
                                Modifier.fillMaxWidth().height(28.dp).padding(start = (row.depth * 14).dp)
                                    .pointerInput(e.docId, b.autoPrev) {
                                        detectTapGestures(
                                            onTap = {
                                                if (e.isDir) toggleDir(e)
                                                else if (b.autoPrev && e.name.substringAfterLast('.', "").lowercase().let { it != "mid" && it != "midi" }) ui.browserPreview(e)
                                            },
                                            onDoubleTap = {
                                                if (e.isDir) { b.stack.add(e.docId to e.name); ui.browserRefresh() }
                                                else if (isVideoFileName(e.name)) ui.loadVideoFromBrowser(e.name, e.uri)
                                                else ui.smartLoad(e)
                                            }
                                        )
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!e.isDir) {
                                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(if (tagIdx in 0..6) LiveBrowserState.colColors[tagIdx] else Pal.line.copy(alpha = 0.4f))
                                        .clickable {
                                            val next = if (LiveBrowserState.selCollection >= 0) (if (tagIdx == LiveBrowserState.selCollection) -1 else LiveBrowserState.selCollection) else (if (tagIdx >= 6) -1 else tagIdx + 1)
                                            if (next < 0) LiveBrowserState.tags.remove(e.docId) else LiveBrowserState.tags[e.docId] = next
                                        })
                                }
                                if (e.isDir) Text((if (isExp) "▾ 📂" else "▸ 📁"), color = if (isExp) Pal.orange else Pal.text, fontSize = 11.sp, modifier = Modifier.width(34.dp))
                                else Btn(if (b.previewing == e.docId) "■" else "▶", b.previewing == e.docId, Modifier.width(24.dp).height(22.dp), Pal.green) { if (e.name.substringAfterLast('.', "").lowercase().let { it != "mid" && it != "midi" }) ui.browserPreview(e) }
                                Text(e.name, color = Pal.text, fontWeight = if (e.isDir) androidx.compose.ui.text.font.FontWeight.Bold else null, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                val isMid = e.name.substringAfterLast('.', "").lowercase().let { it == "mid" || it == "midi" }
                                val isVid = isVideoFileName(e.name)
                                if (!e.isDir && b.simRef != null && !b.flat && b.src != 1) b.simScore[e.docId]?.let { sc -> Text("${sc.roundToInt()}%", color = if (e.docId == b.simRef) Pal.orange else Pal.green, fontSize = 10.sp, modifier = Modifier.width(34.dp)) }
                                if (!e.isDir && !isMid && !isVid && !b.flat && b.src != 1) Btn("≈", b.simRef == e.docId, Modifier.width(24.dp).height(22.dp), Pal.orange) { ui.browserSimilar(e) }
                                if (!e.isDir) Btn(if (isVid) "🎬" else "Load", false, Modifier.width(38.dp).height(22.dp), if (isVid) Pal.orange else Pal.blue) { if (isVid) ui.loadVideoFromBrowser(e.name, e.uri) else ui.smartLoad(e) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun smartHint(t: TrackUi?, scene: Int): String = when {
    t == null || t.isGroup -> L("Load: создаст новую аудио-дорожку", "Load: creates a new audio track")
    t.isInst && t.instType == 5 -> L("Load → Sampler «${t.name}»", "Load → Sampler “${t.name}”")
    t.isInst && t.instType == 12 -> L("Load → Slicer «${t.name}»", "Load → Slicer “${t.name}”")
    t.isInst && t.instType == 8 -> L("Load → слой атаки Pure Sub «${t.name}»", "Load → Pure Sub attack layer “${t.name}”")
    t.isInst && t.instType == 7 -> L("Load → таблица Wavetable «${t.name}»", "Load → Wavetable table “${t.name}”")
    t.isInst -> L("Load: .mid → клип «${t.name}» / сцена ${scene + 1}", "Load: .mid → clip on “${t.name}” / scene ${scene + 1}")
    else -> L("Load → «${t.name}» / сцена ${scene + 1} (если слот занят - новая дорожка). Двойной тап по файлу = Load", "Load → “${t.name}” / scene ${scene + 1} (new track if the slot is used). Double tap = Load")
}
