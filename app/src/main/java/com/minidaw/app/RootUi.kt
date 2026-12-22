package com.minidaw.app
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Общий корень интерфейса (Android и Desktop). */
@Composable
fun TreeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Pal.orange, background = Pal.bg, surface = Pal.panel, onSurface = Pal.text, onBackground = Pal.text), content = content)
}

@Composable
fun Root(ui: UiState) {
    val ctx = ui.ctx
    // ---- системные диалоги выбора файлов
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        val p = ui.pendingLoad; if (u != null && p != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; ui.loadAudio(p.first, p.second, u) }
        ui.pendingLoad = null
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l: List<Uri> -> if (l.isNotEmpty()) ui.browserAddFiles(l) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u: Uri? ->
        if (u != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; ui.browserOpen(u); ui.showBrowser = true }
    }
    val openSession = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) ui.scope.launch { val txt = runCatching { ctx.contentResolver.openInputStream(u)?.bufferedReader()?.use { it.readText() } }.getOrNull(); if (txt != null) ui.loadSessionJson(txt) else ui.message = "Cannot read file" }
    }
    val saveSession = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u: Uri? ->
        if (u != null) runCatching { val js = ui.sessionToJson(); ctx.contentResolver.openOutputStream(u, "wt")?.bufferedWriter()?.use { it.write(js) }; ui.message = L("Сессия сохранена: BPM ${"%.1f".format(ui.bpm)}", "Session saved: BPM ${"%.1f".format(ui.bpm)}") }.onFailure { ui.message = "Save failed: ${it.message}" }
    }
    val bundleOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) ui.scope.launch { ui.openBundle(u) } }
    val bundleSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? ->
        if (u != null) ui.scope.launch { ui.message = L("Сохраняю проект…", "Saving bundle…"); if (ui.saveBundle(u)) ui.message = L("Проект сохранён (.treedaw)", "Project bundle saved") }
    }
    val midiLoad = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        val p = ui.pendingMidi; if (u != null && p != null) ui.tracks.firstOrNull { it.id == p.first }?.let { ui.loadMidiClip(it, p.second, u) }; ui.pendingMidi = null
    }
    val midiSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/midi")) { u: Uri? ->
        val p = ui.pendingMidi; if (u != null && p != null) ui.tracks.firstOrNull { it.id == p.first }?.let { ui.saveMidiClip(it, p.second, u) }; ui.pendingMidi = null
    }
    LaunchedEffect(ui.dialog) {
        when (ui.dialog) {
            "midiLoad" -> { ui.dialog = null; runCatching { midiLoad.launch(arrayOf("*/*")) }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "midiSave" -> { ui.dialog = null; runCatching { midiSave.launch((ui.pendingMidi?.let { p -> ui.tracks.firstOrNull { it.id == p.first }?.clips?.getOrNull(p.second)?.name } ?: "clip").ifBlank { "clip" } + ".mid") }.onFailure { ui.message = "File picker error: ${it.message}" } }
            // ui.dialog сбрасывается ДО launch; "*/*" — часть проводников Android 11+ скрывает WAV/FLAC/MIDI при нескольких MIME; фильтр по расширению есть в браузере
            "pick" -> { ui.dialog = null; runCatching { pickAudio.launch(arrayOf("*/*")) }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "files" -> { ui.dialog = null; runCatching { pickFiles.launch(arrayOf("*/*")) }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "tree" -> { ui.dialog = null; runCatching { pickTree.launch(null) }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "sessionOpen" -> { ui.dialog = null; openSession.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            "bundleOpen" -> { ui.dialog = null; runCatching { bundleOpen.launch(arrayOf("*/*")) }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "bundleSave" -> { ui.dialog = null; runCatching { bundleSave.launch("project.treedaw") }.onFailure { ui.message = "File picker error: ${it.message}" } }
            "sessionSave" -> { ui.dialog = null; saveSession.launch("treedaw_session.json") }
        }
    }
    // Опрос движка ~30 Гц (а не на каждом кадре 60-120 Гц): меньше перекомпоновок и нагрузки на CPU. Анализаторы - ~15 Гц и только при открытой панели TEL.
    LaunchedEffect(Unit) {
    var skip = false
    while (true) {
        val open = ui.hudOpen || ui.hud.full
        if (open) androidx.compose.runtime.withFrameNanos { } else kotlinx.coroutines.delay(33)
        skip = !skip
        if (!open || skip) { ui.poll(); ui.arrPollEvents(); ui.treePoll() }
        if (open) { ui.hud.selId = ui.selTrack; ui.hud.update() }
    }
}
    LaunchedEffect(ui.hudOpen, ui.hud.full) { Native.analyzerEnable(ui.hudOpen || ui.hud.full) }
    val narrowRoot = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 640
    LaunchedEffect(ui.showDetail) { if (ui.showDetail) {
        if (ui.detailTab != 1 && ui.tab == 0 && LiveUi.devOpen && !narrowRoot) LiveUi.detailMode = 0   // панель Detail View открыта: клип просто показывается внизу
        else ui.tab = if (ui.detailTab == 1) 3 else 2
        ui.showDetail = false } }
    LaunchedEffect(ui.tab) { if (ui.tab != 2 && ui.tab != 4) LiveUi.backTab = -1 }
    LaunchedEffect(ui.editor) { ui.editor?.let { ui.selTrack = it.first; ui.selScene = it.second; ui.tab = 4; ui.editor = null } }

    Column(Modifier.fillMaxSize().background(Pal.bg)) {
        if (ui.tab != 2) TopBar(ui)   // в редакторе клипа (CLP) глобальная панель скрыта: +34 dp под волну; транспорт есть в шапке CLP
        Row(Modifier.weight(1f).fillMaxWidth()) {
            val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 640   // портретная ориентация
            if (ui.showBrowser && !narrow) {
                var brW by remember { mutableFloatStateOf(360f) }
                val dens = androidx.compose.ui.platform.LocalDensity.current
                BrowserPanel(ui, Modifier.width(brW.dp).fillMaxHeight())
                Box(Modifier.width(5.dp).fillMaxHeight().background(Pal.frame)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { ch: PointerInputChange, dx: Float ->
                            ch.consume()
                            brW = (brW + dx / dens.density).coerceIn(240f, 680f)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { brW = 360f })
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.width(1.dp).height(36.dp).background(Pal.dim))
                }
            }
            if (!narrow) BitwigInspector(ui)
            Column(Modifier.weight(1f).fillMaxHeight()) {
              if (narrow && ui.showBrowser) BrowserPanel(ui, Modifier.weight(1f).fillMaxWidth()) else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (ui.tab) {
                        0 -> SessionView(ui, Modifier.fillMaxSize())
                        1 -> ArrangeView(ui)
                        2 -> ClipWarpView(ui)
                        3 -> MixerView(ui)
                        5 -> TreeView(ui)
                        else -> SynthCodeView(ui)
                    }
                    if (LiveUi.backTab >= 0 && (ui.tab == 2 || ui.tab == 4)) Btn("⤡ " + L("вниз", "dock"), false, Modifier.align(Alignment.TopEnd).padding(4.dp).width(78.dp).height(26.dp), Pal.blue) { ui.tab = LiveUi.backTab; LiveUi.backTab = -1; LiveUi.devOpen = true }
                    if (ui.busy) Column(Modifier.align(Alignment.Center).background(Pal.panel).border(1.dp, Pal.orange).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Working…", color = Pal.orange, fontSize = 12.sp)
                        LinearProgressIndicator(progress = { ui.progress.coerceIn(0f, 1f) }, color = Pal.orange, modifier = Modifier.width(180.dp))
                        Btn("Cancel", false, Modifier.width(70.dp).height(24.dp)) { Native.cancelRender() }
                    }
                }
                if (LiveUi.devOpen && !narrow && (ui.tab == 0 || ui.tab == 1 || (ui.tab == 3 && LiveUi.detailMode != 2))) DetailStrip(ui)
                else if (!LiveUi.focus && !narrow && (ui.tab == 0 || ui.tab == 1)) DetailBar(ui)
              }
            }
            ViewRail(ui)                                                                      // навигация: правая рейка
        }
        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 640) PortraitDock(ui)
        ChordPadsBar(ui)
        HudPanel(ui)
    }
    Dialogs(ui)
    FreezeDialog(ui)
    BounceInPlaceDialog(ui)
    MasterFxWindow(ui)
    HelpOverlay(ui)
    HudFullscreenOverlay(ui)   // полноэкранный TEL: обычный overlay, не Dialog (на Desktop DialogProperties(usePlatformDefaultWidth) не нужен)
    VideoWindowOverlay(ui)   // beta44: плавающее окно видео-дорожки Arrangement
}
