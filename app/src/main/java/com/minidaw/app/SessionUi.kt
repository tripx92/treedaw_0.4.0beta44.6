package com.minidaw.app
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.PointerInputChange
import kotlin.math.roundToInt

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.floor
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.min

const val WAVE_BINS = 40
val COL_W = 82.dp
val ROW_H = 27.dp
val STAT_H = 24.dp   // панель статуса дорожки (pie-индикатор + счётчик тактов) над кнопкой ■

// ------------------------------------------------------------------ Control bar (компактная, как в Live)
@Composable
fun TopBar(ui: UiState) {
    Row(
        Modifier.fillMaxWidth().height(34.dp).background(Pal.frame).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        var menu by remember { mutableStateOf(false) }
        Box {
            Btn("\u2630", menu, Modifier.width(28.dp).height(26.dp)) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val item: @Composable (String, () -> Unit) -> Unit = { label, f -> DropdownMenuItem(text = { Text(label, fontSize = 12.sp) }, onClick = { menu = false; f() }) }
                item(L("Новый пустой проект", "New blank project")) { ui.newBlankProject() }
                item(L("Загрузить демо «Rest of»", "Load Demo Project (\"Rest of\")")) { ui.loadDemoProject() }
                item("Open session…") { ui.dialog = "sessionOpen" }
                item("Save session…") { ui.dialog = "sessionSave" }
                item(L("Сохранить проект (.treedaw)…", "Save Project Bundle (.treedaw)…")) { ui.dialog = "bundleSave" }
                item(L("Открыть проект (.treedaw)…", "Open Project Bundle (.treedaw)…")) { ui.dialog = "bundleOpen" }
                item("Export audio…") { ui.dialog = "export" }
                item("MIDI input / Learn…") { ui.dialog = "midi" }
                item("Export MIDI (.mid)…") { ui.dialog = "midiExport" }
                item("Quick Stems Bundle…") { ui.dialog = "stemsBundle" }
                item("Harmony…") { ui.dialog = "harmony" }
                item("Learn TreeDAW…") { ui.dialog = "course" }
                item("Choose browser folder…") { ui.dialog = "tree" }
                ui.historyList().take(5).forEach { (label, f) -> item("Restore $label") { ui.restoreVersion(f) } }
                item(if (Lang.ru) "Lang: RU → EN" else "Lang: EN → RU") { Lang.set(ui.ctx, !Lang.ru) }
                item(if (Pal.live) "Theme: Sci-Fi HUD" else "Theme: Live (grey)") { Pal.live = !Pal.live }
            }
        }
        Btn("?", Help.infoOpen || Help.on, Modifier.width(26.dp).height(26.dp), Pal.green) {
            val next = !(Help.infoOpen || Help.on)
            Help.on = next
            Help.infoOpen = next
            Help.card = null
        }
        Btn("Tap", false, Modifier.width(38.dp).height(26.dp)) { ui.tap() }
        BpmControl(ui)
        Box(Modifier.width(34.dp).height(26.dp).background(Pal.field, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) { Text("4 / 4", color = Pal.text, fontSize = 10.sp) }
        Btn("\u2669", ui.metro, Modifier.width(26.dp).height(26.dp), Pal.orange) { ui.toggleMetro() }
        Btn("\u22A1", false, Modifier.width(26.dp).height(26.dp), Pal.green) { ui.captureMidi() }
        Chooser(Names.quant, ui.project[1].toInt(), { ui.setQuant(it) }, Modifier.width(64.dp))
        Spacer(Modifier.width(10.dp))
        Btn("\u2192|", ui.arr.follow, Modifier.width(28.dp).height(26.dp), Pal.orange) { ui.arr.follow = !ui.arr.follow }   // Follow
        Btn(if (ui.playing) "\u275A\u275A" else "\u25B6", ui.playing, Modifier.width(34.dp).height(26.dp), Pal.green) { ui.togglePlay() }
        Btn("\u25A0", false, Modifier.width(30.dp).height(26.dp)) { ui.stop() }
        Btn("\u25CF", ui.arr.recording, Modifier.width(30.dp).height(26.dp), Pal.red) { ui.arrSetRecord(!ui.arr.recording) }
        Box(Modifier.width(64.dp).height(26.dp).background(Pal.field, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) { Text(ui.posText, color = Pal.text, fontSize = 13.sp) }
        Btn("\u270E", ui.arr.tool == 3, Modifier.width(26.dp).height(26.dp), Pal.orange) { ui.arr.tool = if (ui.arr.tool == 3) 0 else 3 }   // Draw Mode
        Spacer(Modifier.width(10.dp))
        BbsField(ui.arr.loopS, false, Modifier.width(68.dp).height(26.dp)) { v -> ui.arr.loopS = v; if (ui.arr.loopE < v + 0.25f) ui.arr.loopE = v + 0.25f; ui.arrLoopPush() }
        Btn("\u27F2", ui.arr.loopOn, Modifier.width(28.dp).height(26.dp), Pal.orange) { ui.arr.loopOn = !ui.arr.loopOn; ui.arrLoopPush() }   // Loop Switch
        Btn("\u25C9", ui.arr.punchOn, Modifier.width(28.dp).height(26.dp), Pal.red) { ui.arr.punchOn = !ui.arr.punchOn; ui.arrPunchPush() }   // Punch In/Out
        BbsField(ui.arr.loopE - ui.arr.loopS, true, Modifier.width(68.dp).height(26.dp)) { v -> ui.arr.loopE = ui.arr.loopS + max(0.25f, v); ui.arrLoopPush() }
        Spacer(Modifier.width(6.dp))
        Btn("ALT", ui.altMode, Modifier.width(32.dp).height(26.dp), Pal.yellow) { ui.altMode = !ui.altMode }
        Btn("Capture", false, Modifier.width(52.dp).height(26.dp)) { ui.captureScene() }
        Spacer(Modifier.width(12.dp))
        Btn(if (Pal.live) "Live" else "Dark", Pal.live, Modifier.width(36.dp).height(26.dp), Pal.orange) { Pal.live = !Pal.live }
        Row(Modifier.clickable { ui.dialog = "perf" }.padding(horizontal = 4.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("CPU ${(ui.cpu * 100).toInt()}%", color = if (ui.cpu > 0.7f) Pal.red else Pal.text, fontSize = 10.sp)
            if (ui.xruns > 0) Text("xrun ${ui.xruns}", color = Pal.red, fontSize = 10.sp)
        }
        if (!ui.audioOk) Text("audio engine not started", color = Pal.red, fontSize = 10.sp)
    }
}

// ------------------------------------------------------------------ Session
@Composable
fun SessionView(ui: UiState, modifier: Modifier = Modifier) {
    val vs = rememberScrollState(); val hs = rememberScrollState()
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 640
    if (narrow) { PortraitSession(ui, modifier, vs); return }
    BoxWithConstraints(modifier.background(Pal.bg)) {
        val vis = ui.visible()
        val ml = computeMix(ui, maxHeight)
        // колонки дорожек растягиваются, когда дорожек мало: длинные имена клипов и крупнее слоты
        val free = maxWidth - COL_W - 46.dp - COL_W * 2
        val colW = if (vis.isEmpty()) COL_W else (free / vis.size).coerceIn(COL_W, if (maxWidth > 900.dp) 200.dp else 132.dp)
        CompositionLocalProvider(LocalMix provides (if (ui.showMixer) ml else MixLayout(0.dp, false, false, false))) {
            Row(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs)) {
                    vis.forEachIndexed { i, t -> key(t.id) { TrackColumn(ui, t, i + 1, vs, colW) } }
                    AddTrackColumn(ui)
                    Box(Modifier.widthIn(min = 160.dp).fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text("Drop Files and Devices Here", color = Pal.dim.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                    ReturnColumn(ui, 0, vs); ReturnColumn(ui, 1, vs)
                }
                MasterColumn(ui, vs)
            }
        }
    }
}

/** Портретный режим (< 640 dp): по 4 дорожки на экран, банки дорожек, компактная колонка запуска сцен. */
@Composable
private fun PortraitSession(ui: UiState, modifier: Modifier, vs: ScrollState) {
    val vis = ui.visible(); val banks = max(1, (vis.size + 3) / 4)
    if (ui.bank >= banks) ui.bank = banks - 1
    val shown = vis.drop(ui.bank * 4).take(4)
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val masterW = 44.dp; val railW = 32.dp
    val colW = maxOf((cfg.screenWidthDp.dp - masterW - railW) / 4, 52.dp)
    Column(modifier.background(Pal.bg)) {
        Row(Modifier.fillMaxWidth().height(28.dp).background(Pal.panel).padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("◀", false, Modifier.width(36.dp).height(24.dp)) { ui.bank = (ui.bank - 1).coerceAtLeast(0) }
            Text("Tracks " + (ui.bank * 4 + 1) + "–" + min(vis.size, ui.bank * 4 + 4) + " of " + vis.size, color = Pal.text, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Btn("+Audio", false, Modifier.width(48.dp).height(24.dp)) { ui.addTrack(0) }
            Btn("+MIDI", false, Modifier.width(46.dp).height(24.dp)) { ui.addTrack(1) }
            Btn("▶", false, Modifier.width(36.dp).height(24.dp)) { ui.bank = (ui.bank + 1).coerceAtMost(banks - 1) }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            for (t in shown) key(t.id) { TrackColumn(ui, t, vis.indexOf(t) + 1, vs, colW) }
            Spacer(Modifier.weight(1f))
            MasterColumn(ui, vs, masterW)
        }
    }
}

@Composable
fun AddTrackColumn(ui: UiState) {
    Column(Modifier.width(46.dp).fillMaxHeight().padding(2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Btn("+Audio", false, Modifier.fillMaxWidth().height(24.dp)) { ui.addTrack(0) }
        Btn("+MIDI", false, Modifier.fillMaxWidth().height(24.dp)) { ui.addTrack(1) }
        Btn("+Group", false, Modifier.fillMaxWidth().height(24.dp)) { ui.addTrack(2) }
        Text("${ui.tracks.size}/128", fontSize = 9.sp, color = Pal.dim)
    }
}

@Composable
fun TrackHeader(ui: UiState, t: TrackUi) {
    var menu by remember { mutableStateOf(false) }
    val sel = ui.selTrack == t.id
    val depth = if (t.parent >= 0) 1 else 0
    Box(
        Modifier.fillMaxWidth().height(28.dp).padding(bottom = 1.dp).background(t.colorC)
            .then(if (sel) Modifier.border(1.dp, Color.White) else Modifier)
            .mouseButtons(onSecondary = { ui.selTrack = t.id; menu = true }, hover = { _, _ -> Cursors.hand })
            .pointerInput(t.id) { detectTapGestures(onTap = { ui.selTrack = t.id }, onDoubleTap = { ui.selTrack = t.id; LiveUi.openDetail(1) }, onLongPress = { ui.selTrack = t.id; menu = true }) }
            .padding(horizontal = 3.dp), contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (t.isGroup) Text(if (t.folded) "▸" else "▾", color = Color.Black, fontSize = 13.sp, modifier = Modifier.clickable { t.folded = !t.folded }.padding(end = 3.dp))
            Text((if (depth > 0) "↳" else "") + (if (t.frozen) "❄ " else "") + t.name, color = Color.Black, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            val item: @Composable (String, () -> Unit) -> Unit = { label, f -> DropdownMenuItem(text = { Text(label, fontSize = 12.sp) }, onClick = { menu = false; f() }) }
            item("Rename") { ui.dialog = "rename" }
            item("Next colour") { t.color = t.color + 1 }
            item("Show details") { ui.showDetail = true; ui.detailTab = 1 }
            if (!t.isGroup) item("Group into new group") { ui.groupNew(t) }
            ui.tracks.filter { it.isGroup && it.id != t.id && it.id != t.parent }.forEach { g -> item("Move to ${g.name}") { ui.groupInto(t, g) } }
            if (t.parent >= 0) item("Ungroup") { ui.groupInto(t, null) }
            if (ui.selScene >= 0) item("Bounce scene ${ui.selScene + 1} → new track") { ui.bounceToNewTrack(t, ui.selScene) }
            if (t.frozen || t.frozenBy >= 0) item("Unfreeze / Flatten…") { ui.freezeDlg = intArrayOf(t.id, -1) }
            else item("Freeze / Flatten…") { ui.freezeDlg = intArrayOf(t.id, -1) }
            item("Delete track") { ui.deleteTrack(t) }
        }
    }
}

/** Статус дорожки как в Live: pie-сектор прогресса (по часовой от 12 часов) и счётчик «такт / всего ×проход». В очереди мигает, незацикленный клип за 2 такта до конца краснеет. */
@Composable
fun TrackStatus(ui: UiState, t: TrackUi) {
    ui.tick
    val base = Native.SNAP_HDR + t.id * Native.SNAP_TRK
    val playing = t.playing; val queued = t.queued
    val blink = (ui.tick / 6) % 2 == 0
    var text = ""; var frac = 0f; var warn = 0; var loops = 0
    if (playing >= 0) {
        val c = t.clips[playing]; val len = maxOf(0.25f, c.lenBeats); frac = ui.snap[base + 4].coerceIn(0f, 1f); loops = ui.snap[base + 8].toInt()
        val beat = frac * len; val looping = c.info[17] > 0.5f
        text = if (len >= 4f) "${minOf((beat / 4f).toInt() + 1, kotlin.math.ceil(len / 4f).toInt())} / ${kotlin.math.ceil(len / 4f).toInt()}" else "${minOf(beat.toInt() + 1, kotlin.math.ceil(len).toInt())} / ${kotlin.math.ceil(len).toInt()}"
        if (looping && loops > 0) text += " ×${loops + 1}"
        if (!looping) { val left = len - beat; warn = if (left <= 4f) 2 else if (left <= 8f) 1 else 0 }
    } else if (queued >= 0) text = "…"
    val col = when { warn == 2 -> Pal.red; warn == 1 -> Pal.orange; else -> Pal.green }
    Row(Modifier.fillMaxWidth().height(STAT_H).padding(top = 1.dp).background(Pal.panel), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.padding(start = 3.dp).size(16.dp)) {
            val r = size.minDimension / 2f
            if (playing >= 0) {
                drawCircle(Pal.panel2, r); drawArc(if (warn == 2 && blink) Pal.red.copy(alpha = 0.55f) else col, -90f, 360f * frac, true)
                drawCircle(Color.Black.copy(alpha = 0.35f), r, style = Stroke(1f))
                if (queued >= 0 && blink) drawCircle(Color.White, r * 0.28f, Offset(size.width - r * 0.28f, r * 0.28f))
            } else if (queued >= 0) { if (blink) drawCircle(Pal.green, r) else drawCircle(Pal.green, r, style = Stroke(2f)) }
            else drawCircle(Pal.dim.copy(alpha = 0.35f), r, style = Stroke(1.5f))
        }
        Text(text, fontSize = 10.sp, color = if (playing >= 0) (if (warn == 2) Pal.red else if (warn == 1) Pal.orange else Pal.text) else Pal.dim, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
    }
}

private object SesDrag {
    var srcTrack by mutableIntStateOf(-1)
    var srcScene by mutableIntStateOf(-1)
    var dstTrack by mutableIntStateOf(-1)
    var dstScene by mutableIntStateOf(-1)
    var copyMode by mutableStateOf(false)
    fun reset() { srcTrack = -1; srcScene = -1; dstTrack = -1; dstScene = -1; copyMode = false }
}

@Composable
fun TrackColumn(ui: UiState, t: TrackUi, number: Int, vs: ScrollState, colW: Dp = COL_W) {
    Column(Modifier.width(colW).fillMaxHeight().padding(end = 1.dp)) {
        TrackHeader(ui, t)
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(vs)) {
            Column { for (s in 0 until ui.sceneCount) ClipSlot(ui, t, s); Spacer(Modifier.height(ROW_H)) }
        }
        Box(Modifier.fillMaxWidth().background(Pal.panel2).padding(horizontal = 3.dp, vertical = 1.dp)) { TrackStatus(ui, t) }
        Btn("■", false, Modifier.fillMaxWidth().height(22.dp).padding(top = 1.dp), offColor = Pal.panel2) { ui.stopTrack(t) }
        if (LiveUi.ioOpen) IoRow(ui, t)
        if (ui.showMixer) Mixer(ui, t, number)
    }
}

@Composable
fun ClipSlot(ui: UiState, t: TrackUi, s: Int) {
    val clip = t.clips[s]; val col = t.colorC
    val playing = t.playing == s; val queued = t.queued == s; val stopQ = t.queued == -2 && t.playing == s
    val rec = t.recSlot == s && t.recFlags % 10 >= 1
    val selected = ui.selTrack == t.id && ui.selScene == s
    val hasChild = t.isGroup && ui.children(t.id).any { !it.clips[s].empty }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(ROW_H).padding(bottom = 1.dp)) {
        Canvas(
            Modifier.width(22.dp).fillMaxHeight().background(if (clip.empty && !hasChild) Pal.panel2 else col.copy(alpha = 0.5f))
                .mouseButtons(onSecondary = { ui.selTrack = t.id; ui.selScene = s; if (!t.isGroup) menu = true }, hover = { _, _ -> Cursors.hand })   // ПКМ по кнопке запуска не запускает клип, а открывает меню
                .pointerInput(t.id, s) { detectTapGestures(onPress = { ui.press(t, s); tryAwaitRelease(); ui.release(t, s) }) }
        ) {
            ui.tick
            val blink = (ui.tick / 6) % 2 == 0
            val cx = size.width / 2; val cy = size.height / 2; val r = size.height * 0.28f
            if (rec) drawCircle(if (blink || t.recFlags % 10 == 2) Pal.red else Pal.red.copy(alpha = 0.3f), r, Offset(cx, cy))
            else if (clip.empty && !hasChild) {
                if (t.armed && !t.isGroup) drawCircle(Pal.red.copy(alpha = 0.55f), r, Offset(cx, cy), style = Stroke(2f))
                else if (!t.isGroup) drawRect(Pal.dim, Offset(cx - r * 0.7f, cy - r * 0.7f), Size(r * 1.4f, r * 1.4f))
            } else {
                val p = Path().apply { moveTo(cx - r * 0.7f, cy - r); lineTo(cx + r, cy); lineTo(cx - r * 0.7f, cy + r); close() }
                if (stopQ) drawRect(Pal.green, Offset(cx - r * 0.7f, cy - r * 0.7f), Size(r * 1.4f, r * 1.4f))
                else if (playing) drawPath(p, Pal.green)
                else if (queued) { if (blink) drawPath(p, Pal.green) else drawPath(p, Pal.green, style = Stroke(2f)) }
                else drawPath(p, Color.Black.copy(alpha = 0.75f))
            }
        }
        val isDragSrc = SesDrag.srcTrack == t.id && SesDrag.srcScene == s
        val isDropDst = SesDrag.dstTrack == t.id && SesDrag.dstScene == s && !(SesDrag.srcTrack == t.id && SesDrag.srcScene == s)
        val srcTrkObj = if (isDropDst) ui.track(SesDrag.srcTrack) else null
        val canDrop = isDropDst && srcTrkObj != null && ui.clipFits(srcTrkObj, SesDrag.srcScene, t)
        Box(
            Modifier.weight(1f).fillMaxHeight().padding(start = 1.dp)
                .background(when {
                    isDragSrc -> col.copy(alpha = 0.35f)
                    canDrop -> Pal.green.copy(alpha = 0.35f)
                    isDropDst -> Pal.red.copy(alpha = 0.25f)
                    clip.empty -> Pal.panel
                    else -> col.copy(alpha = if (playing) 1f else 0.72f)
                })
                .then(when {
                    canDrop -> Modifier.border(2.dp, Pal.green)
                    isDropDst -> Modifier.border(2.dp, Pal.red)
                    selected -> Modifier.border(2.dp, Color.White)
                    else -> Modifier
                })
                .mouseButtons(onSecondary = { ui.selTrack = t.id; ui.selScene = s; if (!t.isGroup) menu = true }, hover = { _, _ -> Cursors.hand })
                .pointerInput(t.id, s) {
                    detectTapGestures(onTap = { ui.selTrack = t.id; ui.selScene = s; if (!clip.empty) ui.showDetail = true },
                        onDoubleTap = { ui.selTrack = t.id; ui.selScene = s; LiveUi.openDetail(0) },
                        onLongPress = { ui.selTrack = t.id; ui.selScene = s; if (!t.isGroup) menu = true })
                }
                .pointerInput(t.id, s, clip.empty) {
                    if (clip.empty || t.isGroup) return@pointerInput
                    var acc = Offset.Zero
                    detectDragGestures(
                        onDragStart = {
                            acc = Offset.Zero
                            SesDrag.srcTrack = t.id; SesDrag.srcScene = s
                            SesDrag.dstTrack = t.id; SesDrag.dstScene = s
                            SesDrag.copyMode = MouseMods.ctrl
                            ui.selTrack = t.id; ui.selScene = s
                        },
                        onDragEnd = {
                            val dt = ui.track(SesDrag.dstTrack)
                            val ds = SesDrag.dstScene
                            if (dt != null && ds in 0 until ui.sceneCount && !(dt.id == t.id && ds == s) && ui.clipFits(t, s, dt)) {
                                ui.transferClip(t, s, dt, ds, copy = MouseMods.ctrl || SesDrag.copyMode)
                                ui.selTrack = dt.id; ui.selScene = ds
                            }
                            SesDrag.reset()
                        },
                        onDragCancel = { SesDrag.reset() }
                    ) { ch: PointerInputChange, drag: Offset ->
                        ch.consume()
                        acc += drag
                        SesDrag.copyMode = MouseMods.ctrl
                        val vis = ui.visible()
                        val curTi = vis.indexOfFirst { it.id == t.id }
                        val dCols = (acc.x / size.width.coerceAtLeast(40)).roundToInt()
                        val dRows = (acc.y / size.height.coerceAtLeast(24)).roundToInt()
                        val newTi = (curTi + dCols).coerceIn(0, (vis.size - 1).coerceAtLeast(0))
                        SesDrag.dstTrack = vis.getOrNull(newTi)?.id ?: t.id
                        SesDrag.dstScene = (s + dRows).coerceIn(0, ui.sceneCount - 1)
                    }
                }.padding(horizontal = 3.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (!clip.empty) {
                Column {
                    Text((if (clip.code.isNotEmpty()) "⌁ " else "") + clip.name, color = Color.Black, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (clip.type == 2) "${(clip.lenBeats / 4f).toInt()} bars  ♪${clip.notes}" else String.format("%.0f bpm  %.1f bars", clip.srcBpm, clip.lenBeats / 4f), color = Color.Black.copy(alpha = 0.7f), fontSize = 8.sp, maxLines = 1)
                }
                // мини-волна внутри клипа (идея из присланных проектов): пройденная часть темнее
                val peaks = if (clip.type == 1) remember(clip.info[3], clip.name) { FloatArray(WAVE_BINS * 2).also { Native.waveform(t.id, s, WAVE_BINS, it) } } else null
                Canvas(Modifier.fillMaxSize()) {
                    ui.tick
                    val pr = if (t.playing == s) ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] else -1f
                    if (peaks != null) {
                        val bw = size.width / WAVE_BINS
                        for (i in 0 until WAVE_BINS) {
                            val a = maxOf(-peaks[i * 2], peaks[i * 2 + 1]).coerceIn(0.04f, 1f) * size.height * 0.45f
                            val played = pr >= 0f && i.toFloat() / WAVE_BINS <= pr
                            drawRect(Color.Black.copy(alpha = if (played) 0.5f else 0.2f), Offset(i * bw, size.height / 2 - a), Size(bw * 0.7f, a * 2f))
                        }
                    }
                    if (pr >= 0f) { drawRect(Color.Black.copy(alpha = 0.25f), Offset(0f, size.height - 6f), Size(size.width, 6f)); drawRect(Color.Black.copy(alpha = 0.85f), Offset(0f, size.height - 6f), Size(size.width * pr, 6f)) }
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                val item: @Composable (String, () -> Unit) -> Unit = { label, f -> DropdownMenuItem(text = { Text(label, fontSize = 12.sp) }, onClick = { menu = false; f() }) }
                if (t.type == 0) item("Load audio…") { ui.requestLoad(t, s) }
                if (t.isInst) { item(if (clip.empty) "New MIDI clip" else "Edit notes") { if (clip.empty) ui.newMidiClip(t, s); ui.editor = t.id to s }
                    if (clip.empty) item("New Step Sequencer clip") { ui.newStepSeqClip(t, s); ui.editor = t.id to s }
                    if (clip.empty) item("New Strudel ⌁") { ui.newStrudelClip(t, s) }
                    if (clip.code.isNotEmpty()) { item("Code ⌁") { ui.openStrudelCode(t, s) }; item("Bake to MIDI") { ui.bakeStrudel(t, s) } }
                    item("Load .mid…") { ui.requestMidiLoad(t, s) }
                    if (!clip.empty) item("Save .mid…") { ui.requestMidiSave(t, s) } }
                ui.clipClipboard?.let { cb -> val st = ui.track(cb.first); if (st != null && !st.clips[cb.second].empty && ui.clipFits(st, cb.second, t) && !(st.id == t.id && cb.second == s))
                    item("Paste") { ui.transferClip(st, cb.second, t, s, copy = true) } }
                if (!clip.empty) {
                    item("Details") { ui.showDetail = true; ui.detailTab = 0 }
                    item("Rename") { ui.selTrack = t.id; ui.selScene = s; ui.dialog = "renameClip" }
                    item("Duplicate") { ui.duplicateClip(t, s) }
                    item(L("Выше  ↑", "Move Up  ↑")) { ui.moveClipBy(t, s, -1) }
                    item(L("Ниже  ↓", "Move Down  ↓")) { ui.moveClipBy(t, s, 1) }
                    item(L("Переместить в…", "Move to…")) { ui.clipXfer = Triple(t.id, s, false); ui.dialog = "clipMove" }
                    item(L("Копировать в…", "Copy to…")) { ui.clipXfer = Triple(t.id, s, true); ui.dialog = "clipMove" }
                    item("Copy") { ui.clipClipboard = t.id to s; ui.clipClipLen = 0f; ui.message = L("Клип скопирован", "Clip copied") }
                    item("Bounce → new audio track") { ui.bounceToNewTrack(t, s) }
                    item(L("Bounce in Place…", "Bounce in Place…")) { ui.bipDlg = intArrayOf(t.id, s) }
                    item("Delete clip") { ui.deleteClip(t, s) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Mixer
// Реальная высота колонки микшера: padding 4 + Pan 52 + плашка 20 + кнопки 20 + зазоры 2·4 + фейдер (минимум MIX_FADER_MIN).
val MIX_FADER_MIN = 44.dp
val MIX_BASE = 104.dp + MIX_FADER_MIN          // без Sends и XF
val MIX_SENDS = 72.dp                          // ряд Send A/B (52) + PRE/POST (16) + зазоры 2·2
val MIX_XF = 18.dp                             // ряд A|–|B (16) + зазор 2
fun mixerHeight(ui: UiState) = MIX_BASE + (if (ui.showSends) MIX_SENDS else 0.dp) + (if (ui.showXf) MIX_XF else 0.dp)

/** Эффективная раскладка микшера под доступную высоту: сетка клипов всегда сохраняет минимум 4 строки. */
class MixLayout(val h: Dp, val sends: Boolean, val xf: Boolean, val mini: Boolean)
val LocalMix = compositionLocalOf<MixLayout?> { null }
@Composable fun mixLayout(ui: UiState): MixLayout = LocalMix.current ?: MixLayout(mixerHeight(ui), ui.showSends, ui.showXf, false)

fun computeMix(ui: UiState, avail: Dp): MixLayout {
    val io = if (LiveUi.ioOpen) IO_H else 0.dp
    val room = avail - 28.dp - 23.dp - STAT_H - io - ROW_H * 4 - 2.dp
    fun full(s: Boolean, x: Boolean) = MIX_BASE + (if (s) MIX_SENDS else 0.dp) + (if (x) MIX_XF else 0.dp)
    var s = ui.showSends; var x = ui.showXf
    if (full(s, x) > room) x = false
    if (full(s, x) > room) s = false
    if (full(s, x) <= room) return MixLayout(full(s, x), s, x, false)
    return MixLayout(50.dp, false, false, true)   // не хватает места даже для базового микшера: компактный режим без фейдера
}

@Composable
fun Mixer(ui: UiState, t: TrackUi, number: Int) {
    val ml = mixLayout(ui)
    if (ml.mini) { MiniMixer(ui, t, number, ml.h); return }
    Column(Modifier.fillMaxWidth().height(ml.h).background(Pal.panel).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (ml.sends) Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            SendKnobU("Send A", t.cfg[5], Pal.blue) { ui.setTrack(t, Native.T_SENDA, it) }
            SendKnobU("Send B", t.cfg[6], Pal.blue) { ui.setTrack(t, Native.T_SENDB, it) }
        }
        if (ml.sends) Row(Modifier.fillMaxWidth().height(16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            PrePostBtn(ui, t, 0, Modifier.weight(1f).fillMaxHeight()); PrePostBtn(ui, t, 1, Modifier.weight(1f).fillMaxHeight())
        }
        Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.Center) { PanKnob(t.cfg[4], { ui.setTrack(t, Native.T_PAN, it) }) }
        if (ml.xf) Row(Modifier.fillMaxWidth().height(16.dp), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            val x = t.cfg[9].toInt()
            Btn("A", x == 0, Modifier.weight(1f).fillMaxHeight(), Pal.orange) { ui.setTrack(t, Native.T_XF, 0f) }
            Btn("\u2013", x == 1, Modifier.weight(1f).fillMaxHeight(), Pal.dim) { ui.setTrack(t, Native.T_XF, 1f) }
            Btn("B", x == 2, Modifier.weight(1f).fillMaxHeight(), Pal.orange) { ui.setTrack(t, Native.T_XF, 2f) }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            VFader(t.cfg[3], { ui.setTrack(t, Native.T_VOL, it) }, ui, t.id * 2, Modifier.weight(1f).fillMaxHeight())
            DbScale(Modifier.width(20.dp).fillMaxHeight())
        }
        VolPlate(t.cfg[3], "Volume", { ui.setTrack(t, Native.T_VOL, it) }, Modifier.fillMaxWidth().height(22.dp), unit = false)
        Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Btn("$number", t.cfg[7] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_ACTIVE, if (t.cfg[7] > 0.5f) 0f else 1f) }
            Btn("S", t.cfg[8] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.blue) { ui.setTrack(t, Native.T_SOLO, if (t.cfg[8] > 0.5f) 0f else 1f) }
            if (!t.isGroup) Btn("\u25CF", t.armed, Modifier.weight(1f).fillMaxHeight(), Pal.red) { ui.setTrack(t, Native.T_ARM, if (t.armed) 0f else 1f) }
        }
    }
}

/** Мини-микшер (когда места мало): Pan, громкость в дБ и кнопки номер / Solo / Arm. */
@Composable
private fun MiniMixer(ui: UiState, t: TrackUi, number: Int, h: Dp) {
    Column(Modifier.fillMaxWidth().height(h).background(Pal.panel).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            PanPlate(t.cfg[4], { ui.setTrack(t, Native.T_PAN, it) }, Modifier.weight(1f).height(20.dp))
            VolPlate(t.cfg[3], "Volume", { ui.setTrack(t, Native.T_VOL, it) }, Modifier.weight(1f).height(22.dp), unit = false)
        }
        Row(Modifier.fillMaxWidth().height(20.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Btn("$number", t.cfg[7] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_ACTIVE, if (t.cfg[7] > 0.5f) 0f else 1f) }
            Btn("S", t.cfg[8] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.blue) { ui.setTrack(t, Native.T_SOLO, if (t.cfg[8] > 0.5f) 0f else 1f) }
            if (!t.isGroup) Btn("\u25CF", t.armed, Modifier.weight(1f).fillMaxHeight(), Pal.red) { ui.setTrack(t, Native.T_ARM, if (t.armed) 0f else 1f) }
        }
    }
}

@Composable
fun ReturnColumn(ui: UiState, r: Int, vs: ScrollState) {
    val pc = ui.project
    Column(Modifier.width(COL_W).fillMaxHeight().padding(end = 1.dp)) {
        Box(Modifier.fillMaxWidth().height(28.dp).padding(bottom = 1.dp).background(if (r == 0) Pal.retA else Pal.retB).pointerInput(r) { detectTapGestures(onTap = { ui.openBus(r) }, onDoubleTap = { ui.openBus(r) }) }, contentAlignment = Alignment.CenterStart) { Text(if (r == 0) " A Reverb" else " B Delay", fontSize = 11.sp, color = Color.Black) }
        val retEnvs = remember { mutableStateMapOf<String, Int>() }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(vs).background(Pal.panel)) {
            for (sc in 0 until ui.sceneCount) {
                val key = "$r:$sc"
                val env = retEnvs[key] ?: 0
                val isPlaying = ui.playing && ui.selScene == sc && env > 0
                Row(Modifier.fillMaxWidth().height(ROW_H).padding(bottom = 1.dp)
                    .background(if (env > 0) (if (r == 0) Pal.retA else Pal.retB).copy(alpha = if (isPlaying) 0.55f else 0.28f) else Pal.panel2)
                    .clickable {
                        val next = (env + 1) % Names.clipEnv.size
                        retEnvs[key] = next
                    }
                    .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(if (env == 0) "" else "∿ ${Names.clipEnv[env].removePrefix("Env: ")}", color = Pal.text, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (env > 0) Text("✕", color = Pal.dim, fontSize = 9.sp, modifier = Modifier.clickable { retEnvs.remove(key) })
                }
            }
            Spacer(Modifier.height(ROW_H))
        }
        Spacer(Modifier.height(23.dp + STAT_H))
        if (LiveUi.ioOpen) Box(Modifier.fillMaxWidth().height(IO_H).background(Pal.panel), contentAlignment = Alignment.CenterStart) { Text(" Audio To\n Master", fontSize = 8.sp, color = Pal.dim) }
        val ml = mixLayout(ui)
        if (ui.showMixer && ml.h > 0.dp) {
            val h = ml.h
            Column(Modifier.fillMaxWidth().height(h).background(Pal.panel).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (ml.mini) { VolPlate(pc[2 + r], "Return", { ui.setRet(r, 0, it) }, Modifier.fillMaxWidth().height(22.dp), unit = false); return@Column }
                if (r == 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { PctKnob("Size", pc[4], Pal.blue, 0.5f) { ui.setRet(0, 1, it) }; PctKnob("Damp", pc[5], Pal.blue, 0.5f) { ui.setRet(0, 2, it) } }
                } else {
                    Chooser(listOf("1/16", "1/8", "1/8D", "1/4", "1/4D", "1/2", "1 Bar"), (pc[7] * 6.99f).toInt(), { ui.setRet(1, 1, (it + 0.5f) / 7f) }, Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { PctKnob("Fdbk", pc[8], Pal.blue, 0.4f) { ui.setRet(1, 2, it) }; PctKnob("Tone", pc[9], Pal.blue, 0.5f) { ui.setRet(1, 3, it) } }
                }
                VFader(pc[2 + r], { ui.setRet(r, 0, it) }, ui, Native.MAX_TRACKS * 2 + 2 + r * 2, Modifier.weight(1f).fillMaxWidth())
                VolPlate(pc[2 + r], if (r == 0) "Return A" else "Return B", { ui.setRet(r, 0, it) }, Modifier.fillMaxWidth().height(22.dp), unit = false, fontSize = 9.sp)
            }
        }
    }
}

@Composable
fun MasterColumn(ui: UiState, vs: ScrollState, colW: Dp = COL_W) {
    val pc = ui.project
    var followScene by remember { mutableIntStateOf(-1) }
    var followStartBeat by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(ui.playing, ui.selScene) {
        if (ui.playing && ui.selScene >= 0) {
            followScene = ui.selScene
            followStartBeat = ui.snap[0]
        } else {
            followScene = -1
        }
    }
    val fActActive = if (ui.playing && followScene >= 0) ui.sceneFollowAct.getOrElse(followScene) { 0 } else 0
    val fBarsActive = if (followScene >= 0) ui.sceneFollowBars.getOrElse(followScene) { 4 } else 4
    val fProgress = if (fActActive > 0) ((ui.snap[0] - followStartBeat) / (fBarsActive * 4f)).coerceIn(0f, 1f) else 0f
    LaunchedEffect(ui.tick, fActActive, followScene) {
        if (ui.playing && followScene >= 0 && fActActive > 0) {
            if (ui.snap[0] - followStartBeat >= fBarsActive * 4f - 0.02f) {
                val doneScene = followScene
                followScene = -1
                ui.triggerSceneFollow(doneScene)
            }
        }
    }
    Column(Modifier.width(colW).fillMaxHeight().padding(start = 1.dp).background(Pal.bg)) {
        Box(Modifier.fillMaxWidth().height(28.dp).padding(bottom = 1.dp).background(Pal.master).pointerInput(Unit) { detectTapGestures(onTap = { ui.openBus(2) }, onDoubleTap = { ui.openBus(2) }) }, contentAlignment = Alignment.CenterStart) { Text(" Master", fontSize = 11.sp, color = Color.Black) }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(vs)) {
            Column {
                var colorMenuScene by remember { mutableIntStateOf(-1) }
                for (s in 0 until ui.sceneCount) {
                    val scColIdx = ui.sceneColors.getOrElse(s) { -1 }
                    val hasCol = scColIdx >= 0
                    val rowBg = if (hasCol) Pal.trackColor(scColIdx).copy(alpha = if (ui.selScene == s) 0.95f else 0.72f) else if (ui.selScene == s) Pal.panel2 else Pal.panel
                    val txtCol = if (hasCol) Color.Black else Pal.text
                    Box {
                        Row(Modifier.fillMaxWidth().height(ROW_H).padding(bottom = 1.dp)) {
                            Box(Modifier.width(26.dp).fillMaxHeight().background(if (hasCol) Pal.trackColor(scColIdx) else Pal.panel2).pointerInput(s) { detectTapGestures(onTap = { ui.launchScene(s) }) }, contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(12.dp)) { drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, txtCol) }
                            }
                            Box(Modifier.weight(1f).fillMaxHeight().padding(start = 1.dp).background(rowBg)
                                .pointerInput(s) {
                                    detectTapGestures(
                                        onTap = { ui.selScene = s; ui.showDetail = true; ui.detailTab = 3 },
                                        onLongPress = { ui.selScene = s; colorMenuScene = s }
                                    )
                                }, contentAlignment = Alignment.CenterStart) {
                                val fA = ui.sceneFollowAct.getOrElse(s) { 0 }
                            val fB = ui.sceneFollowBars.getOrElse(s) { 4 }
                            val fLbl = if (fA > 0) " →" + listOf("", "Nxt", "Prv", "1st", "Lst", "Rnd", "Agn", "Stp")[fA] + " ${fB}b" else ""
                            Text("${s + 1}" + (if (pc[20 + s] > 20f) " ♩${pc[20 + s].toInt()}" else "") + fLbl, fontSize = 10.sp, color = txtCol, modifier = Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (ui.playing && followScene == s && fA > 0) {
                                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(fProgress).height(2.dp).background(Pal.orange))
                            }
                            }
                        }
                        androidx.compose.material3.DropdownMenu(expanded = colorMenuScene == s, onDismissRequest = { colorMenuScene = -1 }) {
                            Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(L("Цвет сцены ${s + 1}", "Scene ${s + 1} Color"), fontSize = 11.sp, color = Pal.dim)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(22.dp).background(Pal.panel2, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).border(1.dp, Pal.line, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).clickable { ui.setSceneColor(s, -1); colorMenuScene = -1 }, contentAlignment = Alignment.Center) {
                                        Text("×", fontSize = 11.sp, color = Pal.text)
                                    }
                                    for (ci in 0 until 5) {
                                        Box(Modifier.size(22.dp).background(Pal.trackColor(ci), androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).border(if (scColIdx == ci) 2.dp else 0.dp, Color.White, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).clickable { ui.setSceneColor(s, ci); colorMenuScene = -1 })
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (ci in 5 until 10) {
                                        Box(Modifier.size(22.dp).background(Pal.trackColor(ci), androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).border(if (scColIdx == ci) 2.dp else 0.dp, Color.White, androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).clickable { ui.setSceneColor(s, ci); colorMenuScene = -1 })
                                    }
                                }
                            }
                        }
                    }
                }
                Btn("+ scene", false, Modifier.fillMaxWidth().height(ROW_H)) { ui.addScene() }
            }
        }
        Spacer(Modifier.height(STAT_H))
        Btn("Stop All", false, Modifier.fillMaxWidth().height(22.dp).padding(top = 1.dp)) { ui.stopAll() }
        if (ui.arr.on || ui.arrTakenMask != 0L) Btn("◀| Arr", ui.arrTakenMask != 0L, Modifier.fillMaxWidth().height(22.dp).padding(top = 1.dp), Pal.orange) { ui.arrBackToArrangement() }
        if (LiveUi.ioOpen) Box(Modifier.fillMaxWidth().height(IO_H).background(Pal.panel), contentAlignment = Alignment.CenterStart) { Text(" Cue Out 1/2\n Master Out 1/2", fontSize = 8.sp, color = Pal.dim) }
        val ml = mixLayout(ui)
        if (ui.showMixer && ml.h > 0.dp) {
            val h = ml.h
            Column(Modifier.fillMaxWidth().height(h).background(Pal.panel).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (ml.mini) { LongBtn("Lim", pc[14] > 0.5f, Modifier.fillMaxWidth().height(20.dp), Pal.green, { ui.openBus(2, 2) }) { ui.setMaster(3, if (pc[14] > 0.5f) 0f else 1f) }; VolPlate(pc[10], "Master", { ui.setMaster(0, it) }, Modifier.fillMaxWidth().height(22.dp), unit = false); return@Column }
                if (h >= 225.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    PctKnob("Cue", pc[12], Pal.blue, 0.5f) { ui.setMaster(4, it) }
                    Knob("A·B", pc[11], when { pc[11] < 0.495f -> "A ${Math.round((0.5f - pc[11]) * 200f)}%"; pc[11] > 0.505f -> "B ${Math.round((pc[11] - 0.5f) * 200f)}%"; else -> "C" }, Pal.orange, { ui.setMaster(1, it) }, default = 0.5f, bipolar = true,
                        edit = NumEdit((pc[11] - 0.5f) * 200f, -100f, 100f, "% (A−/B+)", 0, 10f, 1f, listOf("Center" to { 0f })) { v -> ui.setMaster(1, v / 200f + 0.5f) }, knob = 28.dp)
                }
                if (h >= 245.dp) Chooser(listOf("Const Pwr", "Linear", "Additive", "DJ Cut"), pc[56].toInt().coerceIn(0, 3), { ui.setMaster(12, it.toFloat()) }, Modifier.fillMaxWidth().height(16.dp))
                Row(Modifier.fillMaxWidth().height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    LongBtn("Lim", pc[14] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.green, { ui.openBus(2, 2) }) { ui.setMaster(3, if (pc[14] > 0.5f) 0f else 1f) }
                    LongBtn("Clp", pc[19] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.orange, { ui.openBus(2, 1) }) { ui.setMaster(7, if (pc[19] > 0.5f) 0f else 1f) }
                }
                VFader(pc[10], { ui.setMaster(0, it) }, ui, Native.MAX_TRACKS * 2, Modifier.weight(1f).fillMaxWidth())
                VolPlate(pc[10], "Master", { ui.setMaster(0, it) }, Modifier.fillMaxWidth().height(22.dp), unit = false, fontSize = 9.sp)
            }
        }
    }
}

/** Портретная панель управления одной рукой: транспорт и запуск сцен внизу экрана. */
@Composable
fun PortraitDock(ui: UiState) {
    Row(Modifier.fillMaxWidth().height(40.dp).background(Pal.frame).padding(horizontal = 3.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Btn(if (ui.playing) "\u275A\u275A" else "\u25B6", ui.playing, Modifier.weight(1.1f).fillMaxHeight(), Pal.green) { ui.togglePlay() }
        Btn("\u25A0", false, Modifier.weight(0.9f).fillMaxHeight()) { ui.stop() }
        Btn("\u25CF", ui.arr.recording, Modifier.weight(0.9f).fillMaxHeight(), Pal.red) { ui.arrSetRecord(!ui.arr.recording) }
        Btn("Tap", false, Modifier.weight(0.9f).fillMaxHeight()) { ui.tap() }
        Btn("\u22A1", false, Modifier.weight(0.7f).fillMaxHeight(), Pal.green) { ui.captureMidi() }
        Btn("\u25C0", false, Modifier.weight(0.8f).fillMaxHeight()) { ui.selScene = max(0, (if (ui.selScene < 0) 0 else ui.selScene) - 1) }
        Btn("GO " + (max(0, ui.selScene) + 1), false, Modifier.weight(1.6f).fillMaxHeight(), Pal.orange) { val s = max(0, ui.selScene); ui.selScene = s; ui.launchScene(s) }
        Btn("\u25B6|", false, Modifier.weight(0.8f).fillMaxHeight()) { ui.selScene = min(ui.sceneCount - 1, (if (ui.selScene < 0) 0 else ui.selScene) + 1) }
    }
}

/** Поле позиции в стиле Live: «такт. доля. 16-я». Тяните вверх/вниз по нужной части числа (такты, доли, шестнадцатые), колесо - то же. Для длины отсчёт с нуля (4. 0. 0 = 4 такта). */
@Composable
fun BbsField(beats: Float, length: Boolean, modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    val b = max(0f, beats) + 1e-4f; val o = if (length) 0 else 1
    val txt = String.format(java.util.Locale.US, "%d. %d. %d", floor(b / 4f).toInt() + o, floor(b % 4f).toInt() + o, floor((b % 1f) * 4f).toInt() + o)
    var seg by remember { mutableIntStateOf(0) }; var acc by remember { mutableFloatStateOf(0f) }; var wid by remember { mutableIntStateOf(1) }
    val cur = rememberUpdatedState(beats); val chg = rememberUpdatedState(onChange)
    val unit = floatArrayOf(4f, 1f, 0.25f)
    fun bump(s: Int, n: Int) { val v = max(if (length) 0.25f else 0f, cur.value + n * unit[s]); chg.value(v) }
    Box(modifier.onSizeChanged { wid = max(1, it.width) }.background(Pal.field, RoundedCornerShape(2.dp))
        .mouseButtons(onWheel = { dy, pos -> bump(((pos.x / wid) * 3f).toInt().coerceIn(0, 2), if (dy < 0f) 1 else -1); true })
        .pointerInput(Unit) { detectVerticalDragGestures(onDragStart = { o -> seg = ((o.x / wid) * 3f).toInt().coerceIn(0, 2); acc = 0f }) { ch, dy -> ch.consume(); acc -= dy; val n = (acc / 8f).toInt(); if (n != 0) { acc -= n * 8f; bump(seg, n) } } },
        contentAlignment = Alignment.Center) { Text(txt, color = Pal.text, fontSize = 12.sp, maxLines = 1) }
}
