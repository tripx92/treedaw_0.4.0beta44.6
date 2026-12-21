package com.minidaw.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.WeakHashMap

/** Desktop: PNG-байты -> ImageBitmap (ставится из Main.kt). На Android null: кадры берёт MediaMetadataRetriever. */
var videoFrameDecoder: ((ByteArray) -> ImageBitmap?)? = null

val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm")

fun isVideoFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS

data class VideoClipItem(
    val id: Long = System.nanoTime(),
    val name: String,
    val sourcePath: String,
    val startBeat: Float,
    val lenBeats: Float,
    val offsetSec: Float = 0f,
    val muted: Boolean = false
)

class VideoTrackController {
    val clips = mutableStateListOf<VideoClipItem>()
    var muted by mutableStateOf(false)
    var windowOpen by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var winX by mutableFloatStateOf(880f)
    var winY by mutableFloatStateOf(90f)
    var selectedClipId by mutableStateOf<Long?>(null)

    fun addClip(name: String, sourcePath: String, startBeat: Float = 0f, lenBeats: Float = 16f) {
        val clip = VideoClipItem(name = name, sourcePath = sourcePath, startBeat = startBeat.coerceAtLeast(0f), lenBeats = lenBeats.coerceAtLeast(0.25f))
        clips.add(clip); selectedClipId = clip.id; windowOpen = true
    }

    fun splitAtBeat(beat: Float) {
        val idx = clips.indexOfFirst { beat > it.startBeat + 0.05f && beat < it.startBeat + it.lenBeats - 0.05f }
        if (idx < 0) return
        val c = clips[idx]; val leftBeats = beat - c.startBeat; val rightBeats = c.lenBeats - leftBeats
        clips[idx] = c.copy(lenBeats = leftBeats)
        clips.add(idx + 1, c.copy(id = System.nanoTime(), startBeat = beat, lenBeats = rightBeats, offsetSec = c.offsetSec + leftBeats))
    }

    fun removeClip(id: Long) { clips.removeAll { it.id == id }; if (selectedClipId == id) selectedClipId = clips.firstOrNull()?.id }
    fun activeClipAt(beat: Float): VideoClipItem? = if (muted) null else clips.lastOrNull { !it.muted && beat >= it.startBeat && beat < it.startBeat + it.lenBeats }
}

private val videoControllers = WeakHashMap<UiState, VideoTrackController>()
val UiState.videoTrack: VideoTrackController get() = synchronized(videoControllers) { videoControllers.getOrPut(this) { VideoTrackController() } }

fun UiState.loadVideoFromBrowser(entryName: String, docIdOrUri: Any?) {
    val resolvedPath = resolveVideoPath(ctx, docIdOrUri, entryName)
    videoTrack.addClip(name = entryName, sourcePath = resolvedPath, startBeat = snap[0].coerceAtLeast(0f), lenBeats = 16f)
    message = L("Видео добавлено на дорожку: $entryName", "Video added to track: $entryName")
}

private fun resolveVideoPath(ctx: Context, docIdOrUri: Any?, fallbackName: String): String {
    val raw = docIdOrUri?.toString().orEmpty()
    if (raw.startsWith("/") && File(raw).exists()) return raw
    if (raw.startsWith("file://")) File(raw.removePrefix("file://")).let { if (it.exists()) return it.absolutePath }
    return runCatching {
        val uri = if (docIdOrUri is Uri) docIdOrUri else Uri.parse(raw)
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "treedaw_video").apply { mkdirs() }
        val out = File(tmpDir, fallbackName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        if (!out.exists() || out.length() == 0L) ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        if (out.exists() && out.length() > 0L) out.absolutePath else raw
    }.getOrDefault(raw)
}

suspend fun extractVideoFrameBitmap(sourcePath: String, timeSec: Double): ImageBitmap? = withContext(Dispatchers.IO) {
    if (sourcePath.isBlank() || !File(sourcePath).exists()) return@withContext null
    // 1) Android: MediaMetadataRetriever через рефлексию (без конфликтов с Desktop compat)
    runCatching {
        val mmrCls = Class.forName("android.media.MediaMetadataRetriever")
        val mmr = mmrCls.getDeclaredConstructor().newInstance()
        try {
            mmrCls.getMethod("setDataSource", String::class.java).invoke(mmr, sourcePath)
            val us = (timeSec.coerceAtLeast(0.0) * 1_000_000.0).toLong()
            val bmp = mmrCls.getMethod("getFrameAtTime", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(mmr, us, 2) ?: return@runCatching null
            val asImg = Class.forName("androidx.compose.ui.graphics.AndroidImageBitmap_androidKt")
                .getMethod("asImageBitmap", Class.forName("android.graphics.Bitmap"))
            return@withContext asImg.invoke(null, bmp) as? ImageBitmap
        } finally {
            runCatching { mmrCls.getMethod("release").invoke(mmr) }
        }
    }
    // 2) Desktop: ffmpeg -> PNG -> videoFrameDecoder (устанавливается в desktop Main.kt через Skia)
    val dec = videoFrameDecoder ?: return@withContext null
    runCatching {
        val pb = ProcessBuilder("ffmpeg", "-v", "error", "-ss", String.format(java.util.Locale.US, "%.3f", timeSec.coerceAtLeast(0.0)), "-i", sourcePath, "-frames:v", "1", "-vf", "scale=640:-2", "-f", "image2pipe", "-vcodec", "png", "pipe:1")
        val proc = pb.start(); val bytes = proc.inputStream.readBytes(); proc.waitFor()
        if (bytes.isEmpty()) null else dec(bytes)
    }.getOrNull()
}

suspend fun exportArrangementVideoMp4(ui: UiState, baseName: String, selStartBeat: Float, beats: Double, tailSec: Double): String? = withContext(Dispatchers.IO) {
    val bpm = ui.bpm.coerceAtLeast(1f).toDouble()
    val totalDurSec = (beats * 60.0 / bpm) + tailSec.coerceAtLeast(0.0)
    if (totalDurSec <= 0.05) return@withContext null
    val safeName = baseName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "TreeDAW_video" }
    val outDir = File(System.getProperty("user.home"), "Music/MiniDAW").apply { mkdirs() }
    val wavFile = File(outDir, "$safeName.wav"); val mp4File = File(outDir, "$safeName.mp4")
    val clip = ui.videoTrack.clips.filter { !it.muted && it.startBeat + it.lenBeats > selStartBeat && it.startBeat < selStartBeat + beats.toFloat() }.sortedBy { it.startBeat }.firstOrNull { File(it.sourcePath).exists() } ?: return@withContext null
    val offsetSec = ((selStartBeat - clip.startBeat).coerceAtLeast(0f) * 60.0 / bpm) + clip.offsetSec
    val cmd = mutableListOf("ffmpeg", "-y", "-v", "error", "-ss", String.format(java.util.Locale.US, "%.3f", offsetSec), "-t", String.format(java.util.Locale.US, "%.3f", totalDurSec), "-i", clip.sourcePath)
    if (wavFile.exists()) cmd += listOf("-i", wavFile.absolutePath, "-map", "0:v:0", "-map", "1:a:0") else cmd += listOf("-map", "0:v:0")
    cmd += listOf("-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "320k", "-shortest", mp4File.absolutePath)
    val ok = runCatching { val p = ProcessBuilder(cmd).redirectErrorStream(true).start(); p.inputStream.readBytes(); p.waitFor() == 0 && mp4File.exists() && mp4File.length() > 0L }.getOrDefault(false)
    if (ok) mp4File.absolutePath else null
}
