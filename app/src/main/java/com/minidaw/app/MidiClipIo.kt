package com.minidaw.app

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Загрузка / сохранение отдельного MIDI-клипа в Standard MIDI File (.mid). Парсер и сборщик - C++ (MidiFile.h). */
fun UiState.requestMidiLoad(t: TrackUi, s: Int) { pendingMidi = t.id to s; dialog = "midiLoad" }
fun UiState.requestMidiSave(t: TrackUi, s: Int) { pendingMidi = t.id to s; dialog = "midiSave" }

/** Читает .mid и кладёт ноты в слот MIDI-дорожки (новый клип, длина - до целого такта). */
fun UiState.loadMidiClip(t: TrackUi, s: Int, uri: Uri) {
    scope.launch {
        val bytes = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
        if (bytes == null) { message = L("Не удалось прочитать .mid", "Cannot read .mid"); return@launch }
        val out = FloatArray(3 + 4 * 512)
        val n = Native.midiParse(bytes, out)
        if (n < 0) { message = L("Файл не является корректным .mid", "Not a valid .mid file"); return@launch }
        val len = out[1].coerceIn(4f, 4096f)
        val notes = FloatArray(n * 4) { out[3 + it] }
        hist.purge("c:${t.id}:$s:")
        Native.setClipNotes(t.id, s, notes, n, len)
        t.clips[s].name = (uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "MIDI").take(24)
        delay(120); noteRev++; refreshClips()
        message = L("Загружено нот: $n (${(len / 4).toInt()} тактов)", "Loaded $n notes (${(len / 4).toInt()} bars)")
    }
}

/** Записывает ноты клипа в .mid (Type 1, одна дорожка). */
fun UiState.saveMidiClip(t: TrackUi, s: Int, uri: Uri) {
    val buf = FloatArray(512 * 4); val n = Native.getNotes(t.id, s, buf)
    val notes = FloatArray(n * 5); for (i in 0 until n) { notes[i * 5] = 0f; for (k in 0..3) notes[i * 5 + 1 + k] = buf[i * 4 + k] }
    val name = t.clips[s].name.ifBlank { "MIDI" }
    val bytes = Native.midiBuild(bpm.toDouble(), 4, 4, name, arrayOf(name), intArrayOf(0), notes, n)
    runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }; message = L("Сохранено .mid: $n нот", "Saved .mid: $n notes") }
        .onFailure { message = "Save failed: ${it.message}" }
}
