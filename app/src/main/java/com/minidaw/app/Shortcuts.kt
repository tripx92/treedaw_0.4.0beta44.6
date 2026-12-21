package com.minidaw.app

import androidx.compose.ui.input.key.*

/** Горячие клавиши в духе Live. Вызывается из окна Desktop ПОСЛЕ текстовых полей (если поле забрало клавишу, сюда она не приходит). */
fun UiState.handleShortcut(e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val ctrl = e.isCtrlPressed || e.isMetaPressed; val shift = e.isShiftPressed; val alt = e.isAltPressed
    val inArr = tab == 1
    val t = selectedTrack
    val s = selScene
    if (ctrl) return when (e.key) {
        Key.D -> {                                              // Duplicate
            if (inArr) { if (arr.selPlace != null) { arrRepeatSel(2); true } else false }
            else if (t != null && !t.isGroup && s in 0 until sceneCount && !t.clips[s].empty) { duplicateClip(t, s); true } else false
        }
        Key.E -> {                                              // Split в позиции маркера воспроизведения
            val p = arr.selPlace
            if (inArr && p != null) { arrSplit(p, snap[0]); true } else false
        }
        Key.L -> if (inArr) { arrLoopFromSel(); true } else false      // Loop Selection
        Key.F -> if (shift) { arr.follow = !arr.follow; true } else false
        Key.C -> if (inArr) { arrCopySel(); true } else false
        Key.V -> if (inArr) { arrPaste(); true } else false
        Key.T -> { addTrack(if (shift) 1 else 0)?.let { selTrack = it.id }; true }   // Ctrl+T audio, Ctrl+Shift+T MIDI
        Key.G -> if (t != null) { groupNew(t); true } else false
        Key.S -> { runCatching { autosave() }; message = L("Сохранено", "Saved"); true }
        Key.B -> if (alt) { showBrowser = !showBrowser; true } else false
        Key.Equals, Key.Plus, Key.NumPadAdd -> { if (inArr) { arr.zoom = (arr.zoom * 1.3f).coerceAtMost(120f); true } else false }
        Key.Minus, Key.NumPadSubtract -> { if (inArr) { arr.zoom = (arr.zoom / 1.3f).coerceAtLeast(4f); true } else false }
        else -> false
    }
    return when (e.key) {
        Key.Tab -> { if (shift) LiveUi.devOpen = !LiveUi.devOpen else tab = if (tab == 0) 1 else 0; true }   // Tab: Session<->Arrangement, Shift+Tab: Detail
        Key.Delete, Key.Backspace -> {
            val p = arr.selPlace
            if (inArr && p != null) { arr.selPlace = null; arr.places.remove(p); arrPush(); true }
            else if (!inArr && t != null && !t.isGroup && s in 0 until sceneCount && !t.clips[s].empty) { deleteClip(t, s); true } else false
        }
        Key.Enter, Key.NumPadEnter -> if (!inArr && t != null && s in 0 until sceneCount) { press(t, s); true } else false   // Enter: запуск выбранного слота
        Key.DirectionDown -> if (!inArr) { selScene = (s + 1).coerceIn(0, sceneCount - 1); true } else false
        Key.DirectionUp -> if (!inArr) { selScene = (s - 1).coerceIn(0, sceneCount - 1); true } else false
        Key.DirectionRight, Key.DirectionLeft -> if (!inArr) {
            val v = visible(); if (v.isEmpty()) false else {
                val i = v.indexOfFirst { it.id == selTrack }
                val n = (if (i < 0) 0 else i + (if (e.key == Key.DirectionRight) 1 else -1)).coerceIn(0, v.size - 1)
                selTrack = v[n].id; if (selScene < 0) selScene = 0; true
            }
        } else false
        Key.Home -> { arrSeek(0f); true }   // Home: на 1.1.1
        Key.B -> if (inArr) { arr.tool = if (arr.tool == 3) 0 else 3; true } else false   // B: Draw (Pencil)
        else -> false
    }
}

/** Drag & drop из проводника ОС (Desktop): папка открывается в Browser, аудио/MIDI грузится как Smart Load, видео - в видео-дорожку. */
fun UiState.dropFiles(files: List<java.io.File>) {
    var n = 0
    for (f in files) {
        if (f.isDirectory) { showBrowser = true; browser.src = 2; browser.flat = false; browserOpen(android.net.Uri.fromFile(f)); n++; continue }
        if (!f.isFile || f.extension.lowercase() !in AUDIO_EXT) continue
        val e = Entry(f.name, f.absolutePath, false, android.net.Uri.fromFile(f))
        if (isVideoFileName(f.name)) loadVideoFromBrowser(f.name, e.uri) else smartLoad(e)
        n++
    }
    message = if (n > 0) L("Загружено из проводника: $n", "Dropped from the file manager: $n") else L("Поддерживаются аудио, MIDI, видео и папки", "Audio, MIDI, video files and folders are supported")
}
