package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val ROW = 46.dp
private val LANE_H = 54.dp
private val RULER = 44.dp
private val HEAD_W = 166.dp
private val laneNames = listOf("Volume", "Pan", "Send A", "Send B", "Cutoff", "Master Vol", "Tempo", "Delay", "Send A Pre", "Send B Pre")
private val toolNames = listOf("Pointer", "Time Sel", "Knife", "Pencil", "Eraser")
private val cuePresets = listOf("Intro", "Build", "Drop", "Break", "Outro", "Verse", "Chorus")


@Composable
private fun ArrangeOverviewBar(ui: UiState, vis: List<TrackUi>, hs: ScrollState, vw: Int, dens: androidx.compose.ui.unit.Density, onScrollTo: (Int) -> Unit) {
    val a = ui.arr
    val totalBeats = max(64f, max(a.loopE + 8f, a.places.maxOfOrNull { it.start + it.len }?.plus(16f) ?: 64f))
    Row(Modifier.fillMaxWidth().height(24.dp).background(Pal.frame).border(0.5.dp, Pal.line)) {
        Box(Modifier.width(HEAD_W).fillMaxHeight().background(Pal.panel2).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
            Text("OVERVIEW", color = Pal.dim, fontSize = 9.sp)
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxHeight().background(Pal.bg)
                .pointerInput(totalBeats, vw, a.zoom) {
                    detectDragGestures { ch, _ ->
                        ch.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val beat = (ch.position.x / w).coerceIn(0f, 1f) * totalBeats
                        val targetPx = ((beat * a.zoom * dens.density) - vw * 0.5f).roundToInt().coerceAtLeast(0)
                        onScrollTo(targetPx)
                    }
                }
                .pointerInput(totalBeats, vw, a.zoom) {
                    detectTapGestures(
                        onTap = { o ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val beat = (o.x / w).coerceIn(0f, 1f) * totalBeats
                            val targetPx = ((beat * a.zoom * dens.density) - vw * 0.5f).roundToInt().coerceAtLeast(0)
                            onScrollTo(targetPx)
                        },
                        onDoubleTap = {
                            if (vw > 0) a.zoom = (vw / dens.density / totalBeats).coerceIn(4f, 120f)
                        }
                    )
                }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                val trkCnt = max(1, vis.size)
                val rowH = (h - 4f) / trkCnt
                // Петля
                if (a.loopOn && a.loopE > a.loopS) {
                    val lx0 = (a.loopS / totalBeats) * w
                    val lx1 = (a.loopE / totalBeats) * w
                    drawRect(Pal.orange.copy(alpha = 0.22f), Offset(lx0, 0f), Size((lx1 - lx0).coerceAtLeast(2f), h))
                }
                // Все клипы проекта
                for (p in a.places) {
                    if (p.muted) continue
                    val ti = vis.indexOfFirst { it.id == p.track }
                    if (ti < 0) continue
                    val col = vis[ti].colorC
                    val x0 = (p.start / totalBeats) * w
                    val cw = ((p.len / totalBeats) * w).coerceAtLeast(2f)
                    drawRect(col.copy(alpha = 0.85f), Offset(x0, 2f + ti * rowH), Size(cw, (rowH - 1f).coerceAtLeast(1.5f)))
                }
                // Playhead
                val phX = (ui.snap[0] / totalBeats) * w
                drawLine(Pal.green, Offset(phX, 0f), Offset(phX, h), 1.5f)
                // Рамка текущего окна просмотра
                if (vw > 0 && a.zoom > 0f) {
                    val visStartB = hs.value / (a.zoom * dens.density)
                    val visLenB = vw / (a.zoom * dens.density)
                    val vx0 = (visStartB / totalBeats).coerceIn(0f, 1f) * w
                    val vwPx = ((visLenB / totalBeats) * w).coerceIn(10f, w - vx0)
                    drawRect(Color.White.copy(alpha = 0.14f), Offset(vx0, 0f), Size(vwPx, h))
                    drawRect(Color.White.copy(alpha = 0.75f), Offset(vx0, 0.5f), Size(vwPx, h - 1f), style = Stroke(1.2f))
                }
            }
        }
    }
}

@Composable
fun ArrangeView(ui: UiState) {
    val a = ui.arr; val hs = rememberScrollState(); val dens = LocalDensity.current; val wheelScope = rememberCoroutineScope()
    val vis = ui.visible().filter { !it.isGroup }
    var vw by remember { mutableIntStateOf(0) }
    var autoOpen by remember { mutableStateOf(true) }
    var showLauncher by remember { mutableStateOf(false) }
    LaunchedEffect(a.follow) {   // Follow, как в Live: при выходе playhead за правый край страница перелистывается
        if (a.follow) snapshotFlow { ui.tick }.collect {
            if (ui.playing && a.on && vw > 0) { val x = (ui.snap[0] * a.zoom * dens.density).roundToInt(); if (x > hs.value + vw - 8 || x < hs.value) hs.scrollTo(max(0, x - 24)) }
        }
    }
    Column(Modifier.fillMaxSize().background(Pal.bg)) {
        // ---- панель инструментов
        Row(Modifier.fillMaxWidth().height(34.dp).background(Pal.panel).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn("● REC", a.recording, Modifier.width(56.dp).height(26.dp), Pal.red) { ui.arrSetRecord(!a.recording) }
            Btn("● Auto", CaptureAuto.armed, Modifier.width(56.dp).height(26.dp), Pal.red) { CaptureAuto.armed = !CaptureAuto.armed }
            Btn("ARR ▶", a.on, Modifier.width(54.dp).height(26.dp), Pal.green) { ui.arrSetOn(!a.on) }
            Btn("|◀", false, Modifier.width(30.dp).height(26.dp)) { ui.arrSeek(0f) }
            Chooser(toolNames, a.tool, { a.tool = it }, Modifier.width(84.dp).height(26.dp))
            Btn("⟋⟍ Fade", a.autoFade, Modifier.width(56.dp).height(26.dp), Pal.green) { a.autoFade = !a.autoFade }
            Btn("[▶", false, Modifier.width(34.dp).height(26.dp), Pal.red) { a.punchIn = ui.snapBeat(); if (a.punchOut <= a.punchIn) a.punchOut = a.punchIn + 16f; ui.arrPunchPush() }
            Btn("◀]", false, Modifier.width(34.dp).height(26.dp), Pal.red) { a.punchOut = max(ui.snapBeat(), a.punchIn + 0.25f); ui.arrPunchPush() }
            Btn("Punch", a.punchOn, Modifier.width(46.dp).height(26.dp), Pal.red) { a.punchOn = !a.punchOn; ui.arrPunchPush() }
            Btn("Loop", a.loopOn, Modifier.width(42.dp).height(26.dp), Pal.orange) { a.loopOn = !a.loopOn; ui.arrLoopPush() }
            Btn("Sel→Loop", false, Modifier.width(66.dp).height(26.dp), Pal.orange) { ui.arrLoopFromSel() }
            Btn("◀M", false, Modifier.width(32.dp).height(26.dp), Pal.yellow) { ui.arrPrevCue() }
            Btn("+M", false, Modifier.width(32.dp).height(26.dp), Pal.yellow) { ui.arrAddCue() }
            Btn("M▶", false, Modifier.width(32.dp).height(26.dp), Pal.yellow) { ui.arrNextCue() }
            Btn("◫ Launcher", showLauncher, Modifier.width(74.dp).height(26.dp), Pal.blue) { showLauncher = !showLauncher }
            Btn("◀| Arr", ui.arrTakenMask != 0L, Modifier.width(58.dp).height(26.dp), Pal.orange) { ui.arrBackToArrangement() }
            Btn("−", false, Modifier.width(26.dp).height(26.dp)) { a.zoom = (a.zoom / 1.3f).coerceAtLeast(4f) }
            Btn("+", false, Modifier.width(26.dp).height(26.dp)) { a.zoom = (a.zoom * 1.3f).coerceAtMost(120f) }
            Chooser(listOf("Snap off", "1/4", "1/2", "1 beat", "1 bar"), when (a.snap) { 0f -> 0; 0.25f -> 1; 0.5f -> 2; 1f -> 3; else -> 4 }, { a.snap = floatArrayOf(0f, 0.25f, 0.5f, 1f, 4f)[it] }, Modifier.width(74.dp))
            Chooser(laneNames, a.laneParam, { a.laneParam = it }, Modifier.width(74.dp))
            Btn("Insert clip", false, Modifier.width(66.dp).height(26.dp)) {
                val t = ui.selectedTrack; if (t != null && ui.selScene >= 0 && !t.clips[ui.selScene].empty) ui.arrAddClip(t, ui.selScene, ui.snapBeat()) else ui.message = "Select a clip in SESSION first"
            }
            Btn("Copy", false, Modifier.width(40.dp).height(26.dp)) { ui.arrCopySel() }
            Btn("Paste", ui.clipClipboard != null, Modifier.width(42.dp).height(26.dp), Pal.green) { ui.arrPaste() }
            Btn("×4", false, Modifier.width(30.dp).height(26.dp), Pal.orange) { ui.arrRepeatSel(4) }
            Btn("×16", false, Modifier.width(34.dp).height(26.dp), Pal.orange) { ui.arrRepeatSel(16) }
            Btn("◀ Snap", false, Modifier.width(56.dp).height(26.dp)) { ui.arrNudgeSel(-1) }
            Btn("Snap ▶", false, Modifier.width(56.dp).height(26.dp)) { ui.arrNudgeSel(1) }
            Btn("Export range", false, Modifier.width(80.dp).height(26.dp), Pal.orange) { ui.dialog = "exportArr" }
            Btn("Bounce→Ses", false, Modifier.width(72.dp).height(26.dp), Pal.orange) { ui.dialog = "arrBounce" }
            Btn("Stems", false, Modifier.width(48.dp).height(26.dp)) { ui.dialog = "stemsArr" }
            val selB = a.selEnd - a.selStart
            Text("range ${"%.1f".format(a.selStart)}–${"%.1f".format(a.selEnd)}" + (if (a.tool == 1 && selB > 0f) "  ·  ${"%.2f".format(selB / 4f)} bars · ${(selB * 60000f / ui.bpm).roundToInt()} ms · ${(selB * 60f / ui.bpm * 48000f).roundToInt()} smp" else ""), color = Pal.dim, fontSize = 10.sp)
        }
        // ---- beta43: Видео-дорожка Arrangement
        val vt = ui.videoTrack
        if (vt.clips.isNotEmpty() || vt.windowOpen) {
            Row(Modifier.fillMaxWidth().height(34.dp).background(Color(0xFF181C24)).border(1.dp, Pal.orange.copy(alpha = 0.45f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.width(HEAD_W - 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("🎬 VID", color = Pal.orange, fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Btn("M", vt.muted, Modifier.width(20.dp).height(20.dp), Pal.red) { vt.muted = !vt.muted }
                    Btn("✂", false, Modifier.width(20.dp).height(20.dp), Pal.blue) { vt.splitAtBeat(ui.snap[0]) }
                    Btn("⛶", vt.windowOpen, Modifier.width(20.dp).height(20.dp), Pal.green) { vt.windowOpen = !vt.windowOpen }
                }
                Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs).padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (vc in vt.clips) {
                        Row(
                            Modifier.width((vc.lenBeats * a.zoom).coerceAtLeast(48f).dp).fillMaxHeight().clip(RoundedCornerShape(4.dp))
                                .background(if (vt.selectedClipId == vc.id) Pal.orange.copy(alpha = 0.85f) else Color(0xFF2D3748))
                                .pointerInput(vc.id) { detectTapGestures(onTap = { vt.selectedClipId = vc.id; vt.windowOpen = true }, onDoubleTap = { vt.selectedClipId = vc.id; vt.fullscreen = true }) }
                                .pointerInput(vc.id, a.zoom) { detectDragGestures { ch, drag -> ch.consume(); val i = vt.clips.indexOfFirst { it.id == vc.id }; if (i >= 0) vt.clips[i] = vt.clips[i].copy(startBeat = (vt.clips[i].startBeat + drag.x / a.zoom).coerceAtLeast(0f)) } }
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${vc.name} (${"%.1f".format(vc.startBeat)}b)", color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("✕", color = Color.White, fontSize = 9.sp, modifier = Modifier.clickable { vt.removeClip(vc.id) }.padding(start = 3.dp))
                        }
                    }
                }
            }
        }
        val headersBlock: @Composable () -> Unit = {
            Column(Modifier.width(HEAD_W).fillMaxHeight().background(Pal.panel)) {
                Row(
                    Modifier.fillMaxWidth().height(RULER).background(Pal.panel2).border(0.5.dp, Pal.line).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Btn("Set", false, Modifier.width(28.dp).height(20.dp)) { ui.captureScene() }
                    Btn("IO", LiveUi.ioOpen, Modifier.width(24.dp).height(20.dp), Pal.orange) { LiveUi.ioOpen = !LiveUi.ioOpen }
                    Btn("M", ui.showMixer, Modifier.width(22.dp).height(20.dp), Pal.orange) { ui.showMixer = !ui.showMixer }
                    Btn("R", a.recording, Modifier.width(22.dp).height(20.dp), Pal.red) { ui.arrSetRecord(!a.recording) }
                }
                Column(Modifier.weight(1f).verticalScroll(ui.arrVs)) {
                    vis.forEachIndexed { idx, t ->
                        val isSel = ui.selTrack == t.id
                        val active = t.cfg[7] > 0.5f
                        val solo = t.cfg[8] > 0.5f
                        Row(
                            Modifier.fillMaxWidth().height(ROW).padding(bottom = 1.dp)
                                .background(if (isSel) Pal.panel2 else Pal.panel)
                                .border(if (isSel) 1.dp else 0.5.dp, if (isSel) Pal.orange else Pal.line)
                                .clickable { ui.selTrack = t.id }
                                .padding(end = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.width(64.dp).fillMaxHeight().background(t.colorC).padding(horizontal = 4.dp, vertical = 2.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (t.isGroup) Text(if (t.folded) "▸" else "▾", color = Color.Black, fontSize = 10.sp, modifier = Modifier.clickable { t.folded = !t.folded })
                                    Text("${idx + 1} ${t.name}", color = Color.Black, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.Center) {
                                Text(if (t.isGroup) "Group" else if (t.isInst) "All Ins" else "Ext. In", color = Pal.dim, fontSize = 8.sp, maxLines = 1)
                                Row(Modifier.fillMaxWidth().height(11.dp).padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Canvas(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color(0xFF22252A))
                                        .pointerInput(t.id) { detectDragGestures { ch, _ -> ch.consume(); ui.setTrack(t, Native.T_VOL, (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)) } }
                                        .pointerInput(t.id) { detectTapGestures(onDoubleTap = { ui.setTrack(t, Native.T_VOL, 0.85f) }) { o -> ui.setTrack(t, Native.T_VOL, (o.x / size.width.toFloat()).coerceIn(0f, 1f)) } }
                                    ) {
                                        ui.tick
                                        val pk = max(ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK], ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 1]).coerceIn(0f, 1f)
                                        drawRect(Pal.green.copy(alpha = 0.7f), Offset.Zero, Size(size.width * pk, size.height))
                                        val vx = t.cfg[3].coerceIn(0f, 1f) * size.width
                                        drawLine(Pal.orange, Offset(vx, 0f), Offset(vx, size.height), 2f)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Btn("${idx + 1}", active, Modifier.width(18.dp).height(20.dp), Pal.yellow) { ui.setTrack(t, Native.T_ACTIVE, if (active) 0f else 1f) }
                                Btn("S", solo, Modifier.width(18.dp).height(20.dp), Pal.blue) { ui.setTrack(t, Native.T_SOLO, if (solo) 0f else 1f) }
                                if (!t.isGroup) Btn("●", t.armed, Modifier.width(18.dp).height(20.dp), Pal.red) { ui.setTrack(t, Native.T_ARM, if (t.armed) 0f else 1f) }
                                val hasAuto = ui.selTrack == t.id && autoOpen
                                Btn("∿", hasAuto, Modifier.width(18.dp).height(20.dp), Pal.orange) {
                                    if (ui.selTrack == t.id) autoOpen = !autoOpen else { ui.selTrack = t.id; autoOpen = true }
                                }
                            }
                        }
                        if (ui.selTrack == t.id && autoOpen) {
                            val ln = a.lane(if (a.laneParam in 5..6) -1 else t.id, a.laneParam)
                            Column(
                                Modifier.fillMaxWidth().height(LANE_H).background(Pal.panel2).border(0.5.dp, Pal.line).padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Chooser(laneNames, a.laneParam, { a.laneParam = it }, Modifier.weight(1f).height(22.dp))
                                    Btn("×", false, Modifier.width(22.dp).height(22.dp), Pal.red) { ln.pts.clear(); ui.arrPush() }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    listOf("Edit", "Pen", "Step").forEachIndexed { mIdx, mName ->
                                        Btn(mName, a.autoMode == mIdx, Modifier.weight(1f).height(20.dp), Pal.orange) { a.autoMode = mIdx }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val timelineBlock: @Composable RowScope.() -> Unit = {
            Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { vw = it.width }.mouseButtons(onWheel = { dy, pos ->
                if (MouseMods.ctrl) {
                    val old = a.zoom; val nz = (old * (if (dy < 0f) 1.15f else 1f / 1.15f)).coerceIn(4f, 120f)
                    if (nz != old) { val beat = (pos.x + hs.value) / dens.density / old; a.zoom = nz; val tgt = (beat * nz * dens.density - pos.x).roundToInt().coerceAtLeast(0); wheelScope.launch { withFrameNanos { }; hs.scrollTo(tgt) } }
                    true
                } else if (MouseMods.shift) { wheelScope.launch { hs.scrollTo((hs.value + dy * 60f * dens.density).roundToInt().coerceAtLeast(0)) }; true }
                else false
            }).horizontalScroll(hs)) {
                val totalW = (a.end() * a.zoom).dp
                Column(Modifier.width(totalW).fillMaxHeight()) {
                    Ruler(ui, totalW, hs, wheelScope)
                    Column(Modifier.weight(1f).verticalScroll(ui.arrVs)) {
                        for (t in vis) {
                            TrackRow(ui, t, dens)
                            if (ui.selTrack == t.id && autoOpen) LaneEditor(ui, t, dens)
                        }
                        Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                            Text("Drop Files and Devices Here", color = Pal.dim.copy(alpha = 0.7f), fontSize = 12.sp)
                        }
                    }
                }
                Canvas(Modifier.width(totalW).fillMaxHeight()) {
                    ui.tick; val ppb = a.zoom * dens.density; val x = ui.snap[0] * ppb
                    if (a.loopOn && a.loopE > a.loopS) drawRect(Pal.orange.copy(alpha = 0.07f), Offset(a.loopS * ppb, 0f), Size((a.loopE - a.loopS) * ppb, size.height))
                    if (a.selEnd > a.selStart + 1e-4f) {
                        val sx = a.selStart * ppb; val sw = (a.selEnd - a.selStart) * ppb
                        drawRect(Pal.blue.copy(alpha = 0.14f), Offset(sx, 0f), Size(sw, size.height))
                        drawLine(Pal.blue.copy(alpha = 0.9f), Offset(sx, 0f), Offset(sx, size.height), 1.5f)
                        drawLine(Pal.blue.copy(alpha = 0.9f), Offset(sx + sw, 0f), Offset(sx + sw, size.height), 1.5f)
                    }
                    drawLine(Pal.red, Offset(x, 0f), Offset(x, size.height), 2f)
                }
            }
        }
        val launcherBlock: @Composable () -> Unit = {
            if (showLauncher) {
                Column(Modifier.width(126.dp).fillMaxHeight().background(Pal.panel2).border(0.5.dp, Pal.line)) {
                    Row(
                        Modifier.fillMaxWidth().height(RULER).background(Pal.frame).border(0.5.dp, Pal.line).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text("LAUNCHER", color = Pal.orange, fontSize = 8.sp, modifier = Modifier.weight(1f))
                        Btn("◀|", ui.arrTakenMask != 0L, Modifier.width(26.dp).height(20.dp), Pal.orange) { ui.arrBackToArrangement() }
                    }
                    Column(Modifier.weight(1f).verticalScroll(ui.arrVs)) {
                        for (t in vis) {
                            Row(
                                Modifier.fillMaxWidth().height(ROW).padding(bottom = 1.dp, start = 2.dp, end = 2.dp)
                                    .background(Pal.bg).border(0.5.dp, Pal.line),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val maxSlots = min(4, ui.sceneCount)
                                for (sc in 0 until maxSlots) {
                                    val c = t.clips[sc]
                                    val isPlay = t.playing == sc
                                    Box(
                                        Modifier.weight(1f).fillMaxHeight().padding(vertical = 2.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(
                                                if (c.empty) Pal.panel2.copy(alpha = 0.5f)
                                                else if (isPlay) Pal.green
                                                else t.colorC.copy(alpha = 0.8f)
                                            )
                                            .mouseButtons(onSecondary = {
                                                if (!c.empty) ui.arrAddClip(t, sc, ui.snapBeat())
                                            })
                                            .clickable {
                                                ui.selTrack = t.id; ui.selScene = sc
                                                if (!c.empty) {
                                                    if (isPlay) ui.stopTrack(t) else { ui.press(t, sc); ui.release(t, sc) }
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (!c.empty) {
                                            Text(
                                                if (isPlay) "▶" else "${sc + 1}",
                                                color = Color.Black,
                                                fontSize = 9.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            if (ui.selTrack == t.id && autoOpen) {
                                Box(Modifier.fillMaxWidth().height(LANE_H).background(Pal.panel2.copy(alpha = 0.4f)))
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.weight(1f)) {
            if (Pal.live) { timelineBlock(); launcherBlock(); headersBlock() }
            else { headersBlock(); launcherBlock(); timelineBlock() }
        }
        ArrMiniMap(ui, vis, hs, dens)
    }
}

/** Миникарта: миниатюры блоков по дорожкам, флажки Cue, видимое окно. Тап - центрировать таймлайн в этой точке. */
@Composable
private fun ArrMiniMap(ui: UiState, vis: List<TrackUi>, hs: ScrollState, dens: androidx.compose.ui.unit.Density) {
    val a = ui.arr
    Canvas(Modifier.fillMaxWidth().height(30.dp).background(Pal.panel).pointerInput(a.zoom) {
        detectTapGestures { o ->
            val end = a.end(); val beat = o.x / size.width * end
            ui.scope.launch { hs.scrollTo(max(0f, beat * a.zoom * dens.density - size.width / 2f).roundToInt()) }
        }
    }) {
        val end = a.end(); val rows = max(1, vis.size); val rh = (size.height - 8f) / rows
        for (p in a.places) { val i = vis.indexOfFirst { it.id == p.track }; if (i < 0) continue
            val tc = vis[i].colorC; drawRect(tc.copy(alpha = 0.9f), Offset(p.start / end * size.width, 8f + i * rh), Size(max(1.5f, p.len / end * size.width), max(1.5f, rh - 1f))) }
        for (c in a.cues) { val x = c.beat / end * size.width; drawLine(Pal.yellow, Offset(x, 0f), Offset(x, size.height), 1.5f); drawCircle(Pal.yellow, 3f, Offset(x, 3f)) }
        if (a.punchOn) drawRect(Pal.red.copy(alpha = 0.2f), Offset(a.punchIn / end * size.width, 0f), Size((a.punchOut - a.punchIn) / end * size.width, size.height))
        val vx0 = hs.value / (a.zoom * dens.density) / end * size.width
        drawRect(Color.White.copy(alpha = 0.25f), Offset(vx0, 0f), Size(max(10f, (hs.viewportSize / (a.zoom * dens.density)) / end * size.width), size.height))
        val px = ui.snap[0] / end * size.width; drawLine(Pal.red, Offset(px, 0f), Offset(px, size.height), 1.5f)
    }
}

/** Copy выбранного блока Arrangement в общий буфер клипов (Paste работает и в Session). */
fun UiState.arrCopySel() {
    val p = arr.selPlace ?: run { message = L("Выберите блок на таймлайне", "Select a block on the timeline"); return }
    clipClipboard = p.track to p.scene; clipClipLen = p.len; message = L("Блок скопирован", "Block copied")
}

/** Paste в Arrangement: сразу после выбранного блока (на той же дорожке), иначе в позицию курсора выбора на выбранной дорожке. */
fun UiState.arrPaste() {
    val cb = clipClipboard ?: run { message = L("Буфер пуст: сначала Copy", "Clipboard is empty: Copy first"); return }
    val src = track(cb.first); if (src == null || src.clips[cb.second].empty) { message = L("Исходный клип удалён", "The source clip no longer exists"); return }
    val sp = arr.selPlace
    val len = if (clipClipLen > 0f) clipClipLen else src.clips[cb.second].lenBeats
    val at = if (sp != null) sp.start + sp.len else snapBeat()
    val np = Place(src.id, cb.second, at, len); arr.places.add(np); arr.selPlace = np; arrPush()
}

/** Repeat ×N: выбранный блок тиражируется N-1 раз подряд сразу после себя. */
fun UiState.arrRepeatSel(n: Int) {
    val p = arr.selPlace ?: run { message = L("Выберите блок на таймлайне", "Select a block on the timeline"); return }
    for (i in 1 until n) arr.places.add(Place(p.track, p.scene, p.start + p.len * i, p.len))
    arrPush(); message = L("Блок повторён ×$n", "Block repeated ×$n")
}

/** Сдвиг выбранного блока на ближайшую линию сетки влево или вправо (без сетки - на 1/4 доли). */
fun UiState.arrNudgeSel(dir: Int) {
    val p = arr.selPlace ?: run { message = L("Выберите блок на таймлайне", "Select a block on the timeline"); return }
    val g = if (arr.snap > 0f) arr.snap else 0.25f
    val k = p.start / g; val r = k.roundToInt()
    val target = if (dir > 0) (if (k < r - 1e-4f) r else r + 1) else (if (k > r + 1e-4f) r else r - 1)
    p.start = max(0f, target * g); arrPush()
}

/** Дорожка-цель для вертикального перетаскивания блока: смещение dy (px) считается от строки исходной дорожки, учитывая раскрытый редактор огибающей. Возвращает (дорожка, сцена) или null. */
private fun UiState.dropTarget(vis: List<TrackUi>, from: TrackUi, p: Place, dyPx: Float, dens: androidx.compose.ui.unit.Density): Pair<TrackUi, Int>? {
    var idx = vis.indexOfFirst { it.id == from.id }; if (idx < 0) return null
    var rest = dyPx; val rowPx = ROW.value * dens.density; val lanePx = LANE_H.value * dens.density
    while (rest > rowPx * 0.5f && idx < vis.size - 1) { rest -= rowPx + (if (selTrack == vis[idx].id) lanePx else 0f); idx++ }
    while (rest < -rowPx * 0.5f && idx > 0) { idx--; rest += rowPx + (if (selTrack == vis[idx].id) lanePx else 0f) }
    val t = vis[idx]; if (t.id == from.id) return null
    val type = from.clips.getOrNull(p.scene)?.type ?: return null
    fun ok(c: ClipUi) = !c.empty && c.type == type
    val sc = if (t.clips.getOrNull(p.scene)?.let { ok(it) } == true) p.scene else t.clips.indexOfFirst { ok(it) }
    return if (sc >= 0) t to sc else null
}

fun UiState.snapBeat(): Float = snap[0].let { b -> if (arr.snap > 0f) (b / arr.snap).roundToInt() * arr.snap else b }

private val rulerPaint = android.graphics.Paint().apply { isAntiAlias = true }
/** Позиция в долях -> «такт.доля.шестнадцатая» (4/4), отсчёт с 1.1.1 */
internal fun fmtBBS(b: Float): String {
    val bb = max(0f, b) + 1e-4f
    return "${kotlin.math.floor(bb / 4f).toInt() + 1}.${kotlin.math.floor(bb % 4f).toInt() + 1}.${kotlin.math.floor((bb % 1f) * 4f).toInt() + 1}"
}
/** Подпись линейки как в Live: такт (1, 2, 3), доли внутри такта (1.2, 1.3), при сильном зуме - шестнадцатые (1.2.3). */
internal fun fmtGridLabel(b: Float, unit: Float): String {
    val bb = max(0f, b) + 1e-4f
    val bar = kotlin.math.floor(bb / 4f).toInt() + 1; val beat = kotlin.math.floor(bb % 4f).toInt() + 1; val sx = kotlin.math.floor((bb % 1f) * 4f).toInt() + 1
    return when {
        beat == 1 && sx == 1 -> "$bar"
        sx == 1 -> "$bar.$beat"
        else -> "$bar.$beat.$sx"
    }
}
internal fun fmtSec(b: Float, bpm: Float): String = String.format(java.util.Locale.US, "%.2f sec", max(0f, b) * 60f / max(1f, bpm))

@Composable
private fun Ruler(ui: UiState, totalW: androidx.compose.ui.unit.Dp, hs: ScrollState, wheelScope: kotlinx.coroutines.CoroutineScope) {
    val a = ui.arr; val dens = LocalDensity.current
    var cueMenu by remember { mutableStateOf<Cue?>(null) }
    var loopMode by remember { mutableIntStateOf(0) } // 0=zoom/pan, 1=loopL, 2=loopR, 3=loopMove, 4=loopNew
    var loopAnchor by remember { mutableFloatStateOf(0f) }
    var loopLen0 by remember { mutableFloatStateOf(4f) }
    var zoomBeat0 by remember { mutableFloatStateOf(0f) }
    fun hitCue(x: Float): Cue? = a.cues.firstOrNull { kotlin.math.abs(it.beat * a.zoom * dens.density - x) < 14f * dens.density }
    fun inLoopRow(y: Float) = y > (RULER.value - 14f) * dens.density
    fun snapB(x: Float): Float { val g = if (a.snap > 0f) a.snap else 0.25f; return max(0f, ((x / dens.density / a.zoom) / g).roundToInt() * g) }
    Box(Modifier.width(totalW).height(RULER)) {
    Canvas(Modifier.fillMaxSize().background(Pal.panel)
        .mouseButtons(
            onSecondary = { o -> if (inLoopRow(o.y)) { a.loopOn = !a.loopOn; ui.arrLoopPush() } else { cueMenu = hitCue(o.x) } },
            onWheel = { dy, pos ->
                val old = a.zoom; val nz = (old * (if (dy < 0f) 1.18f else 1f / 1.18f)).coerceIn(4f, 160f)
                if (nz != old) {
                    val viewX = pos.x - hs.value
                    val beat = pos.x / dens.density / old
                    a.zoom = nz
                    val tgt = (beat * nz * dens.density - viewX).roundToInt().coerceAtLeast(0)
                    wheelScope.launch { withFrameNanos { }; hs.scrollTo(tgt) }
                }
                true
            }
        )
        .pointerInput(a.zoom) {
            detectTapGestures(onTap = { o ->
                    if (inLoopRow(o.y)) { if (a.loopE > a.loopS) { a.loopOn = !a.loopOn; ui.arrLoopPush() } }
                    else { val c = hitCue(o.x); if (c != null) ui.arrSeek(c.beat) else ui.arrSeek(o.x / dens.density / a.zoom) } },
                onLongPress = { o -> if (!inLoopRow(o.y)) cueMenu = hitCue(o.x) },
                onDoubleTap = { o -> if (!inLoopRow(o.y)) { val b = (o.x / dens.density / a.zoom).let { x -> if (a.snap > 0f) (x / a.snap).roundToInt() * a.snap else x }
                    if (hitCue(o.x) == null) { a.cues.add(Cue(max(0f, b), "Cue ${a.cues.size + 1}")) } } })
        }
        .pointerInput(Unit) {
            detectDragGestures(onDragStart = { o ->
                    if (inLoopRow(o.y)) {
                        val ppb = a.zoom * dens.density
                        val lx = a.loopS * ppb; val rx = a.loopE * ppb
                        val edge = 12f * dens.density
                        if (a.loopE > a.loopS + 0.1f && kotlin.math.abs(o.x - lx) <= edge) {
                            loopMode = 1
                        } else if (a.loopE > a.loopS + 0.1f && kotlin.math.abs(o.x - rx) <= edge) {
                            loopMode = 2
                        } else if (a.loopE > a.loopS + 0.1f && o.x > lx && o.x < rx) {
                            loopMode = 3; loopAnchor = snapB(o.x) - a.loopS; loopLen0 = a.loopE - a.loopS
                        } else {
                            loopMode = 4; loopAnchor = snapB(o.x); a.loopS = loopAnchor; a.loopE = loopAnchor + 0.25f
                        }
                    } else {
                        loopMode = 0
                        zoomBeat0 = o.x / dens.density / a.zoom
                    }
                },
                onDragEnd = { if (loopMode > 0) { loopMode = 0; a.loopOn = true; ui.arrLoopPush() } },
                onDragCancel = { loopMode = 0 }) { ch, drag ->
                ch.consume()
                when (loopMode) {
                    1 -> { val b = snapB(ch.position.x); a.loopS = min(b, a.loopE - 0.25f); a.loopOn = true }
                    2 -> { val b = snapB(ch.position.x); a.loopE = max(b, a.loopS + 0.25f); a.loopOn = true }
                    3 -> { val ns = max(0f, snapB(ch.position.x) - loopAnchor); a.loopS = ns; a.loopE = ns + loopLen0; a.loopOn = true }
                    4 -> { val b = snapB(ch.position.x); a.loopS = min(loopAnchor, b); a.loopE = max(max(loopAnchor, b), a.loopS + 0.25f); a.loopOn = true }
                    else -> {
                        if (kotlin.math.abs(drag.y) > 0.2f) {
                            val old = a.zoom
                            val viewX = ch.position.x - hs.value
                            val nz = (old * (1f + drag.y * 0.008f)).coerceIn(4f, 160f)
                            if (nz != old) {
                                a.zoom = nz
                                val tgt = (zoomBeat0 * nz * dens.density - viewX).roundToInt().coerceAtLeast(0)
                                wheelScope.launch { hs.scrollTo(tgt) }
                            }
                        }
                        if (kotlin.math.abs(drag.x) > 0.2f) {
                            wheelScope.launch { hs.scrollTo((hs.value - drag.x).roundToInt().coerceAtLeast(0)) }
                        }
                    }
                }
            }
        }) {
        val d = dens.density; val ppb = a.zoom * d; val beats = size.width / ppb; val h = size.height; val loopY = h - 13f * d
        drawRect(Pal.orange.copy(alpha = 0.18f), Offset(a.selStart * ppb, 0f), Size((a.selEnd - a.selStart) * ppb, loopY))
        if (a.punchOn) { drawRect(Pal.red.copy(alpha = 0.22f), Offset(a.punchIn * ppb, 0f), Size((a.punchOut - a.punchIn) * ppb, loopY))
            drawLine(Pal.red, Offset(a.punchIn * ppb, 0f), Offset(a.punchIn * ppb, h), 3f); drawLine(Pal.red, Offset(a.punchOut * ppb, 0f), Offset(a.punchOut * ppb, h), 3f) }
        // сетка: шестнадцатые (если хватает места), доли, такты
        var i = 0
        while (i * 0.25f <= beats) {
            val bar = i % 16 == 0; val bt = i % 4 == 0
            if (bar || bt || ppb / 4f >= 7f * d) {
                val x = i * 0.25f * ppb
                drawLine(if (bar) Pal.orange else Pal.line, Offset(x, if (bar) 14f * d else if (bt) 28f * d else 32f * d), Offset(x, loopY), 1f)
            }
            i++
        }

        // полоса Loop Selection
        drawRect(Color.Black.copy(alpha = 0.28f), Offset(0f, loopY), Size(size.width, 9f * d))
        if (a.loopE > a.loopS) {
            val lx = a.loopS * ppb; val lw = (a.loopE - a.loopS) * ppb; val lc = if (a.loopOn) Pal.orange else Pal.dim
            drawRect(lc.copy(alpha = if (a.loopOn) 0.9f else 0.5f), Offset(lx, loopY + 1f * d), Size(lw, 7f * d))
            drawRect(Color.Black.copy(alpha = 0.45f), Offset(lx, loopY + 1f * d), Size(3f * d, 7f * d)); drawRect(Color.Black.copy(alpha = 0.45f), Offset(lx + lw - 3f * d, loopY + 1f * d), Size(3f * d, 7f * d))
        }
        for (c in a.cues) { val x = c.beat * ppb; val fl = Path(); fl.moveTo(x, 0f); fl.lineTo(x + 9f * d, 4f * d); fl.lineTo(x, 8f * d); fl.close()
            drawLine(Pal.yellow, Offset(x, 0f), Offset(x, h), 2f); drawPath(fl, Pal.yellow) }
    }
    run {
        var unit = 64f
        for (u in floatArrayOf(0.25f, 0.5f, 1f, 2f, 4f, 8f, 16f, 32f, 64f)) { unit = u; if (u * a.zoom >= 56f) break }
        var k = 0
        while (k * unit <= a.end()) {
            val b = k * unit; val xDp = (b * a.zoom + 3f).dp
            Text(fmtGridLabel(b, unit), color = Pal.text, fontSize = 9.sp, maxLines = 1, modifier = Modifier.offset(x = xDp, y = 2.dp))
            Text(fmtSec(b, ui.bpm), color = Pal.dim, fontSize = 8.sp, maxLines = 1, modifier = Modifier.offset(x = xDp, y = 14.dp))
            k++
        }
    }
    for (c in a.cues) Text(c.name, color = Pal.yellow, fontSize = 8.sp, maxLines = 1, modifier = Modifier.offset(x = (c.beat * a.zoom + 11).dp, y = 0.dp))
    cueMenu?.let { c -> androidx.compose.material3.DropdownMenu(expanded = true, onDismissRequest = { cueMenu = null }, offset = androidx.compose.ui.unit.DpOffset((c.beat * a.zoom).dp, 0.dp)) {
        for (n in cuePresets) androidx.compose.material3.DropdownMenuItem(text = { Text(n, fontSize = 12.sp) }, onClick = { c.name = n; cueMenu = null })
        androidx.compose.material3.DropdownMenuItem(text = { Text("Delete", fontSize = 12.sp, color = Pal.red) }, onClick = { a.cues.remove(c); cueMenu = null })
    } }
    }
}

@Composable
private fun TrackRow(ui: UiState, t: TrackUi, dens: androidx.compose.ui.unit.Density) {
    val a = ui.arr
    Box(Modifier.fillMaxWidth().height(ROW).padding(bottom = 1.dp).background(if (a.dropTrack == t.id) Pal.green.copy(alpha = 0.28f) else Pal.panel)
        .pointerInput(t.id, a.zoom, a.tool) {   // двойной тап (или тап Карандашом) по пустому месту — вставить выбранный клип этой дорожки
            detectTapGestures(onTap = { o -> ui.selTrack = t.id
                if (a.tool == 3) { val sc = if (ui.selTrack == t.id && ui.selScene >= 0 && !t.clips[ui.selScene].empty) ui.selScene else t.clips.indexOfFirst { !it.empty }
                    if (sc >= 0) { var b = o.x / dens.density / a.zoom; if (a.snap > 0f) b = (b / a.snap).roundToInt() * a.snap; ui.arrAddClipAt(t, sc, b) } }
            }, onDoubleTap = { o ->
                val sc = if (ui.selTrack == t.id && ui.selScene >= 0 && !t.clips[ui.selScene].empty) ui.selScene else t.clips.indexOfFirst { !it.empty }
                if (sc >= 0) { var b = o.x / dens.density / a.zoom; if (a.snap > 0f) b = (b / a.snap).roundToInt() * a.snap; ui.arrAddClipAt(t, sc, b) }
            })
        }) {
        if (a.tool == 0 || a.tool == 1) Box(Modifier.fillMaxSize().pointerInput(t.id, a.zoom, a.snap) {   // Сквозное выделение диапазона по всем дорожкам
            var anchor = 0f
            detectDragGestures(onDragStart = { o ->
                a.selPlace = null
                var b = max(0f, o.x / dens.density / a.zoom); if (a.snap > 0f && !MouseMods.shift) b = (b / a.snap).roundToInt() * a.snap
                anchor = b; a.selStart = b; a.selEnd = b
            }) { ch, _ ->
                ch.consume(); var b = max(0f, ch.position.x / dens.density / a.zoom); if (a.snap > 0f && !MouseMods.shift) b = (b / a.snap).roundToInt() * a.snap
                a.selStart = min(anchor, b); a.selEnd = max(anchor, b)
            }
        })
        if (a.tool == 3) Box(Modifier.fillMaxSize().pointerInput(t.id, a.zoom) {   // Draw Mode (✎): протяжка рисует клип нужной длины
            var created: Place? = null; var startB = 0f
            detectDragGestures(
                onDragStart = { o ->
                    ui.selTrack = t.id
                    val sc = if (ui.selScene >= 0 && !t.clips[ui.selScene].empty) ui.selScene else t.clips.indexOfFirst { !it.empty }
                    if (sc >= 0) {
                        var b = o.x / dens.density / a.zoom; if (a.snap > 0f && !MouseMods.shift) b = (b / a.snap).roundToInt() * a.snap
                        startB = max(0f, b)
                        val st = (if (a.snap > 0f) a.snap else 1f).coerceAtLeast(0.25f)
                        val pl = Place(t.id, sc, startB, st)
                        a.places.add(pl); a.selPlace = pl; created = pl
                    }
                },
                onDragEnd = { if (created != null) { created = null; ui.arrPush() } },
                onDragCancel = { created?.let { a.places.remove(it) }; created = null }
            ) { ch, _ ->
                val pl = created ?: return@detectDragGestures; ch.consume()
                var b = ch.position.x / dens.density / a.zoom; if (a.snap > 0f && !MouseMods.shift) b = (b / a.snap).roundToInt() * a.snap
                val st = (if (a.snap > 0f && !MouseMods.shift) a.snap else 0.25f).coerceAtLeast(0.25f)
                pl.start = min(startB, max(0f, b))
                pl.len = max(st, kotlin.math.abs(max(0f, b) - startB))
            }
        })
        Canvas(Modifier.fillMaxSize()) {   // сетка
            val d = dens.density; val ppb = a.zoom * d; val totalBeats = size.width / ppb
            val showBeat = ppb >= 12f * d; val show16 = ppb / 4f >= 9f * d; val shadeBeat = false
            if (!showBeat) {   // далеко: чередуем тёмные / светлые такты
                var bar = 1
                while (bar * 4f <= totalBeats) { drawRect(Color.Black.copy(alpha = 0.06f), Offset(bar * 4f * ppb, 0f), Size(4f * ppb, size.height)); bar += 2 }
            } else if (shadeBeat) {   // близко: чередуем доли
                var bt = 1
                while (bt <= totalBeats) { drawRect(Color.Black.copy(alpha = 0.05f), Offset(bt * ppb, 0f), Size(ppb, size.height)); bt += 2 }
            }
            var i = 0
            while (i * 0.25f <= totalBeats) {
                val bar = i % 16 == 0; val bt = i % 4 == 0
                if (bar || (bt && showBeat) || (!bt && show16)) {
                    val x = i * 0.25f * ppb
                    drawLine(Color.Black.copy(alpha = if (bar) 0.36f else if (bt) 0.16f else 0.08f), Offset(x, 0f), Offset(x, size.height), if (bar) 1.5f else 1f)
                }
                i++
            }
        }
        if (a.selEnd > a.selStart + 1e-4f) {
            Canvas(Modifier.fillMaxSize()) {
                val ppb = a.zoom * dens.density; val sx = a.selStart * ppb; val sw = (a.selEnd - a.selStart) * ppb
                drawRect(Pal.blue.copy(alpha = if (ui.selTrack == t.id) 0.28f else 0.12f), Offset(sx, 0f), Size(sw, size.height))
                drawLine(Pal.blue.copy(alpha = 0.85f), Offset(sx, 0f), Offset(sx, size.height), 1.5f)
                drawLine(Pal.blue.copy(alpha = 0.85f), Offset(sx + sw, 0f), Offset(sx + sw, size.height), 1.5f)
            }
        }
        for (p in a.places.filter { it.track == t.id }) PlaceBlock(ui, t, p, dens)
    }
}

fun UiState.arrAddClipAt(t: TrackUi, scene: Int, at: Float) {
    val len = t.clips[scene].lenBeats; if (len <= 0f) return
    arr.places.add(Place(t.id, scene, max(0f, at), len)); arrPush()
}

@Composable
private fun PlaceBlock(ui: UiState, t: TrackUi, p: Place, dens: androidx.compose.ui.unit.Density) {
    val a = ui.arr; var menu by remember { mutableStateOf(false) }
    var dy by remember { mutableFloatStateOf(0f) }
    var hz by remember { mutableIntStateOf(0) }
    var clickBeat by remember { mutableFloatStateOf(p.start) }
    val clip = t.clips.getOrNull(p.scene); val sel = a.selPlace === p
    val baseLen = (clip?.lenBeats ?: p.len).coerceAtLeast(0.25f)
    val loopOn = (clip?.info?.getOrNull(17) ?: 0f) > 0.5f
    val srcBeats = remember(clip?.frames, clip?.srcBpm, clip?.lenBeats, ui.bpm) {
        if (clip != null && clip.type == 1 && clip.frames > 0) {
            val sb = if (clip.srcBpm > 10f) clip.srcBpm else ui.bpm.toFloat()
            ((clip.frames / 48000f) * (sb / 60f)).coerceAtLeast(0.25f)
        } else baseLen
    }
    val peaks = remember(t.id, p.scene, clip?.frames, clip?.name) {
        if (clip != null && clip.type == 1 && !clip.empty) FloatArray(128).also { Native.waveform(t.id, p.scene, 64, it) } else null
    }
    val midiNotes = remember(t.id, p.scene, clip?.notes, ui.noteRev) {
        if (clip != null && clip.type == 2 && !clip.empty) {
            val buf = FloatArray(256 * 4); val n = Native.getNotes(t.id, p.scene, buf).coerceIn(0, 256)
            FloatArray(n * 4) { buf[it] }
        } else null
    }
    fun snap(v: Float) = if (a.snap > 0f && !MouseMods.shift) (v / a.snap).roundToInt() * a.snap else v
    fun minSt() = (if (a.snap > 0f && !MouseMods.shift) a.snap else 0.125f).coerceAtLeast(0.125f)

    Box(Modifier.offset { IntOffset((p.start * a.zoom * dens.density).roundToInt(), 2 + dy.roundToInt()) }
        .width((p.len * a.zoom).dp).height(ROW - 5.dp).clip(RoundedCornerShape(4.dp))
        .background((if (p.muted) Color(0xFF7D828A) else t.colorC).copy(alpha = if (p.muted) 0.45f else if (dy != 0f) 0.55f else 0.82f))
        .border(if (sel) 2.dp else 1.dp, if (sel) Color.White else Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
        .mouseButtons(onSecondary = { pos ->
            clickBeat = snap(p.start + pos.x / dens.density / a.zoom).coerceIn(p.start, p.start + p.len)
            menu = true
        }, hover = { pos, sz ->
            val e = (8f * dens.density).coerceAtMost(sz.width * 0.25f)
            hz = if (pos.x <= e) 1 else if (pos.x >= sz.width - e) 2 else 0
            if (hz != 0) Cursors.resizeH else Cursors.hand
        })
        .pointerInput(p, a.tool, a.zoom) {
            detectTapGestures(onLongPress = { menu = true },
                onDoubleTap = { a.selPlace = p; ui.selTrack = t.id; ui.selScene = p.scene; ui.tab = 1 },
                onTap = { o -> when (a.tool) {
                    2 -> ui.arrSplit(p, snap(p.start + o.x / dens.density / a.zoom))
                    4 -> { if (a.selPlace === p) a.selPlace = null; a.places.remove(p); ui.arrPush() }
                    else -> { a.selPlace = p; ui.selTrack = t.id; ui.selScene = p.scene }
                } })
        }
        .pointerInput(p, a.zoom, a.tool) {
            if (a.tool != 0) return@pointerInput
            var s0 = 0f; var l0 = 0f; var o0 = 0f; var ax = 0f
            detectDragGestures(onDragStart = { a.selPlace = p; ui.selTrack = t.id; ui.selScene = p.scene; s0 = p.start; l0 = p.len; o0 = p.off; ax = 0f; dy = 0f },
                onDragEnd = {
                    if (dy != 0f) ui.dropTarget(ui.visible().filter { !it.isGroup }, t, p, dy, dens)?.let { p.track = it.first.id; p.scene = it.second; ui.selTrack = it.first.id; ui.selScene = it.second }
                    dy = 0f; a.dropTrack = -1; ui.arrPush()
                }, onDragCancel = { dy = 0f; a.dropTrack = -1 }) { ch, d ->
                ch.consume(); ax += d.x
                val ns = max(0f, snap(s0 + ax / dens.density / a.zoom)); val dl = ns - s0
                p.start = ns; p.len = max(minSt(), l0 - dl); p.off = max(0f, o0 + dl)
                dy += d.y; a.dropTrack = ui.dropTarget(ui.visible().filter { !it.isGroup }, t, p, dy, dens)?.first?.id ?: -1
            }
        }) {
        val alias = a.places.any { it !== p && it.track == p.track && it.scene == p.scene }
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val hh = (14f * dens.density).coerceAtMost(h * 0.45f)
            val bodyH = (h - hh).coerceAtLeast(4f); val midY = hh + bodyH * 0.5f
            drawRect(Color.Black.copy(alpha = 0.22f), Offset.Zero, Size(w, hh))
            // Форма волны для аудио-клипа
            if (peaks != null && srcBeats > 0.05f) {
                val cols = (w / (2.5f * dens.density)).toInt().coerceIn(8, 180)
                val cw = w / cols
                for (c in 0 until cols) {
                    val beatPos = p.off + (c.toFloat() / cols) * p.len
                    val localB = if (loopOn || MouseMods.ctrl) (beatPos % baseLen) else beatPos
                    if (localB < 0f || localB > srcBeats) continue
                    val bin = ((localB / srcBeats) * 64f).toInt().coerceIn(0, 63)
                    val amp = maxOf(-peaks[bin * 2], peaks[bin * 2 + 1]).coerceIn(0.03f, 1f) * bodyH * 0.46f
                    drawRect(Color.Black.copy(alpha = 0.48f), Offset(c * cw, midY - amp), Size((cw * 0.78f).coerceAtLeast(1.2f), amp * 2f))
                }
            }
            // Мини-ноты для MIDI-клипа
            if (midiNotes != null && baseLen > 0.05f) {
                val nCnt = midiNotes.size / 4
                var loP = 127f; var hiP = 0f
                for (i in 0 until nCnt) { val pt = midiNotes[i * 4]; if (pt < loP) loP = pt; if (pt > hiP) hiP = pt }
                val span = (hiP - loP).coerceAtLeast(12f)
                val reps = if (loopOn) ((p.off + p.len) / baseLen).toInt() + 1 else 1
                for (rep in 0 until reps) {
                    val repOff = rep * baseLen - p.off
                    for (i in 0 until nCnt) {
                        val pt = midiNotes[i * 4]; val st = midiNotes[i * 4 + 1] + repOff; val du = midiNotes[i * 4 + 2]
                        if (st + du <= 0f || st >= p.len) continue
                        val x0 = (st.coerceAtLeast(0f) / p.len) * w
                        val x1 = ((st + du).coerceAtMost(p.len) / p.len) * w
                        val ny = hh + (1f - ((pt - loP) / span).coerceIn(0f, 1f)) * (bodyH - 4f) + 1f
                        drawRect(Color.Black.copy(alpha = 0.65f), Offset(x0, ny), Size((x1 - x0).coerceAtLeast(2f), 2.5f))
                    }
                }
            }
            if (baseLen > 0.1f && p.len > baseLen + 0.05f) {
                var b = baseLen - (p.off % baseLen)
                val nw = 4.5f * dens.density; val nh = 4.5f * dens.density
                while (b < p.len - 0.05f) {
                    val x = (b / p.len) * w
                    drawLine(Color.Black.copy(alpha = 0.45f), Offset(x, hh), Offset(x, h), 1f)
                    // Фирменные треугольные выемки (Loop Notches) сверху и снизу на стыке повторов петли (Ableton Live 11)
                    drawPath(Path().apply { moveTo(x - nw, hh); lineTo(x + nw, hh); lineTo(x, hh + nh); close() }, Color.Black.copy(alpha = 0.85f))
                    drawPath(Path().apply { moveTo(x - nw, h); lineTo(x + nw, h); lineTo(x, h - nh); close() }, Color.Black.copy(alpha = 0.85f))
                    b += baseLen
                }
            }
            val fiPx = if (p.fadeIn > 0.01f) ((p.fadeIn / max(0.1f, p.len)) * w).coerceIn(0f, w * 0.5f) else if (p.fade) (12f * dens.density).coerceAtMost(w * 0.25f) else 0f
            val foPx = if (p.fadeOut > 0.01f) ((p.fadeOut / max(0.1f, p.len)) * w).coerceIn(0f, w * 0.5f) else if (p.fade) (12f * dens.density).coerceAtMost(w * 0.25f) else 0f
            if (fiPx > 1f) {
                val fp = Path().apply { moveTo(0f, hh); lineTo(fiPx, hh); lineTo(0f, h); close() }
                drawPath(fp, Color.Black.copy(alpha = 0.28f))
                drawLine(Color.White.copy(alpha = 0.85f), Offset(0f, h), Offset(fiPx, hh), 1.6f)
            }
            if (foPx > 1f) {
                val fp = Path().apply { moveTo(w - foPx, hh); lineTo(w, hh); lineTo(w, h); close() }
                drawPath(fp, Color.Black.copy(alpha = 0.28f))
                drawLine(Color.White.copy(alpha = 0.85f), Offset(w - foPx, hh), Offset(w, h), 1.6f)
            }
        }
        Text((if (alias) "∞ " else "") + (clip?.name?.ifEmpty { "Clip" } ?: "Clip") + (if (clip != null && clip.code.isNotEmpty()) " ⌁" else ""), color = Color.Black, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 1.dp))
        // Верхний левый маркер Fade-In
        Box(
            Modifier.align(Alignment.TopStart).size(11.dp).background(if (p.fadeIn > 0.01f) Pal.orange else Color.White.copy(alpha = 0.45f), RoundedCornerShape(bottomEnd = 3.dp))
                .pointerInput(p, a.zoom) {
                    var f0 = 0f; var ax = 0f
                    detectDragGestures(onDragStart = { a.selPlace = p; f0 = p.fadeIn; ax = 0f }, onDragEnd = { ui.arrPush() }) { ch, d ->
                        ch.consume(); ax += d.x
                        p.fadeIn = (f0 + ax / dens.density / a.zoom).coerceIn(0f, p.len * 0.5f)
                    }
                }
        )
        // Верхний правый маркер Fade-Out
        Box(
            Modifier.align(Alignment.TopEnd).size(11.dp).background(if (p.fadeOut > 0.01f) Pal.orange else Color.White.copy(alpha = 0.45f), RoundedCornerShape(bottomStart = 3.dp))
                .pointerInput(p, a.zoom) {
                    var f0 = 0f; var ax = 0f
                    detectDragGestures(onDragStart = { a.selPlace = p; f0 = p.fadeOut; ax = 0f }, onDragEnd = { ui.arrPush() }) { ch, d ->
                        ch.consume(); ax += d.x
                        p.fadeOut = (f0 - ax / dens.density / a.zoom).coerceIn(0f, p.len * 0.5f)
                    }
                }
        )
        Box(Modifier.align(Alignment.CenterStart).width(8.dp).fillMaxHeight().background(if (hz == 1) Color.White.copy(alpha = 0.35f) else Color.Transparent).pointerInput(p, a.zoom) {
            var s0 = 0f; var l0 = 0f; var o0 = 0f; var ax = 0f
            detectDragGestures(onDragStart = { a.selPlace = p; s0 = p.start; l0 = p.len; o0 = p.off; ax = 0f }, onDragEnd = { ui.arrPush() }) { ch, d ->
                ch.consume(); ax += d.x; val eb = s0 + l0; val ns = snap(s0 + ax / dens.density / a.zoom).coerceIn(0f, eb - minSt())
                p.start = ns; p.len = eb - ns; p.off = max(0f, o0 + (ns - s0))
            }
        })
        Box(Modifier.align(Alignment.CenterEnd).width(8.dp).fillMaxHeight().background(if (hz == 2) Color.White.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.18f)).pointerInput(p, a.zoom) {
            var l0 = 0f; var ax = 0f
            detectDragGestures(onDragStart = { a.selPlace = p; l0 = p.len; ax = 0f }, onDragEnd = { ui.arrPush() }) { ch, d ->
                ch.consume(); ax += d.x; var nl = snap(l0 + ax / dens.density / a.zoom)
                if (MouseMods.ctrl && baseLen > 0.1f) {
                    nl = max(1, (nl / baseLen).roundToInt()) * baseLen
                } else if (!loopOn && clip?.type == 1) {
                    val maxLen = max(minSt(), srcBeats - p.off)
                    nl = nl.coerceAtMost(maxLen)
                }
                p.len = max(minSt(), nl)
            }
        })
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Edit Clip", fontSize = 12.sp) }, onClick = { menu = false; a.selPlace = p; ui.selTrack = t.id; ui.selScene = p.scene; ui.tab = 1 })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Toggle Fades", fontSize = 12.sp) }, onClick = { menu = false; p.fade = !p.fade; ui.arrPush() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Copy", fontSize = 12.sp) }, onClick = { menu = false; a.selPlace = p; ui.arrCopySel() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Paste (after)", fontSize = 12.sp) }, onClick = { menu = false; a.selPlace = p; ui.arrPaste() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Repeat ×4", fontSize = 12.sp) }, onClick = { menu = false; a.selPlace = p; ui.arrRepeatSel(4) })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Duplicate (after)", fontSize = 12.sp) }, onClick = { menu = false; a.places.add(Place(p.track, p.scene, p.start + p.len, p.len)); ui.arrPush() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Create Alias", fontSize = 12.sp) }, onClick = { menu = false; a.places.add(Place(p.track, p.scene, p.start + p.len, p.len).also { it.off = p.off; it.fade = p.fade }); ui.arrPush() })
            if (alias) androidx.compose.material3.DropdownMenuItem(text = { Text("Make Unique", fontSize = 12.sp) }, onClick = { menu = false; ui.arrMakeUnique(t, p) })
            if (clip != null && clip.code.isNotEmpty()) {
                androidx.compose.material3.DropdownMenuItem(text = { Text("Edit Code ⌁", fontSize = 12.sp) }, onClick = { menu = false; ui.openStrudelCode(t, p.scene) })
                androidx.compose.material3.DropdownMenuItem(text = { Text("Make Unique / Bake MIDI", fontSize = 12.sp) }, onClick = { menu = false; ui.arrMakeUniqueBake(t, p) })
            }
            androidx.compose.material3.HorizontalDivider()
            androidx.compose.material3.DropdownMenuItem(text = { Text("Rename", fontSize = 12.sp) }, onClick = { menu = false; ui.selTrack = t.id; ui.selScene = p.scene; ui.dialog = "renameClip" })
            androidx.compose.material3.DropdownMenuItem(text = { Text(if (p.muted) "Activate" else "Deactivate", fontSize = 12.sp) }, onClick = { menu = false; p.muted = !p.muted; ui.arrPush() })
            if (clip != null && !clip.empty) androidx.compose.material3.DropdownMenuItem(text = { Text("Consolidate", fontSize = 12.sp) }, onClick = { menu = false; ui.arrConsolidate(t, p) })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Cut", fontSize = 12.sp) }, onClick = { menu = false; a.selPlace = p; ui.arrCopySel(); a.places.remove(p); a.selPlace = null; ui.arrPush() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Loop Selection", fontSize = 12.sp) }, onClick = { menu = false; a.loopS = p.start; a.loopE = p.start + p.len; a.loopOn = true; ui.arrLoopPush() })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Zoom to Selection", fontSize = 12.sp) }, onClick = {
                menu = false; a.selStart = p.start; a.selEnd = p.start + p.len
                a.zoom = (900f / max(1f, p.len)).coerceIn(8f, 160f)
            })
            if (clip != null && !clip.empty) {
                androidx.compose.material3.DropdownMenuItem(text = { Text(if (loopOn) "Deactivate Loop" else "Activate Loop", fontSize = 12.sp) }, onClick = { menu = false; ui.setClip(t, p.scene, Native.C_LOOP, if (loopOn) 0f else 1f) })
                androidx.compose.material3.DropdownMenuItem(text = { Text("Crop Clip", fontSize = 12.sp) }, onClick = { menu = false; ui.cropClip(t, p.scene) })
                if (clip.type == 1) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Reverse Clip", fontSize = 12.sp) }, onClick = { menu = false; ui.setClip(t, p.scene, Native.C_REVERSE, if ((clip.info.getOrNull(18) ?: 0f) > 0.5f) 0f else 1f) })
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Slice to New MIDI Track", fontSize = 12.sp, color = Pal.green) }, onClick = { menu = false; ui.clipToSampler(t, p.scene, 2, 0, 16, 0.55f) })
                }
                androidx.compose.material3.DropdownMenuItem(text = { Text("Bounce Track", fontSize = 12.sp, color = Pal.orange) }, onClick = { menu = false; ui.bipDlg = intArrayOf(t.id, p.scene) })
            }
            androidx.compose.material3.HorizontalDivider()
            if (clickBeat > p.start + 0.05f && clickBeat < p.start + p.len - 0.05f) {
                androidx.compose.material3.DropdownMenuItem(text = { Text("Split Here (${bbsText(clickBeat)})", fontSize = 12.sp) }, onClick = { menu = false; ui.arrSplit(p, clickBeat) })
            }
            androidx.compose.material3.DropdownMenuItem(text = { Text("Split at Playhead", fontSize = 12.sp) }, onClick = { menu = false; ui.arrSplit(p, ui.snapBeat()) })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Grid: 1 Bar / 1/4 / 1/16", fontSize = 11.sp, color = Pal.dim) }, onClick = {
                menu = false; a.snap = when { a.snap >= 4f -> 1f; a.snap >= 1f -> 0.25f; else -> 4f }
            })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Delete", fontSize = 12.sp, color = Pal.red) }, onClick = { menu = false; if (a.selPlace === p) a.selPlace = null; a.places.remove(p); ui.arrPush() })
        }
    }
}
fun UiState.arrSplit(p: Place, at: Float) {
    if (at <= p.start + 0.1f || at >= p.start + p.len - 0.1f) { message = "Split inside the block"; return }
    val q = Place(p.track, p.scene, at, p.start + p.len - at); q.off = p.off + (at - p.start); q.fade = arr.autoFade
    p.len = at - p.start; arr.places.add(q); arr.selPlace = q; arrPush()
}

/** Make Unique: копия клипа уходит в свободную сцену этой дорожки, блок перенаправляется на копию. */
fun UiState.arrMakeUnique(t: TrackUi, p: Place) {
    val free = t.clips.indexOfFirst { it.empty }
    if (free < 0) { message = "No free scene on this track"; return }
    transferClip(t, p.scene, t, free, copy = true); p.scene = free; arrPush()
}

/** Развязка Alias с запеканием: копия клипа в свободную сцену, у копии Strudel-код очищен (ноты остаются обычным MIDI). */
fun UiState.arrMakeUniqueBake(t: TrackUi, p: Place) {
    arrMakeUnique(t, p); val c = t.clips.getOrNull(p.scene) ?: return
    scope.launch { delay(200); bakeStrudel(t, p.scene) }
}

/** Редактор огибающей: тап — добавить точку, перетаскивание — двигать, долгое нажатие — удалить. */
@Composable
private fun LaneEditor(ui: UiState, t: TrackUi, dens: androidx.compose.ui.unit.Density) {
    val a = ui.arr; val param = a.laneParam; val ln = a.lane(if (param in 5..6) -1 else t.id, param)
    val lo = if (param == 1) -1f else 0f
    fun toY(v: Float, h: Float) = h * (1f - (v - lo) / (1f - lo))
    fun magnet(v: Float): Float { for (m in floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f, -1f, -0.5f)) if (kotlin.math.abs(v - m) < 0.025f && m >= lo) return m; return v }
    var drag by remember { mutableIntStateOf(-1) }
    var last by remember { mutableFloatStateOf(-1f) }
    val laneBg = if (Pal.live) Color(0xFF23262B) else Color(0xFF0E131B)
    Canvas(Modifier.fillMaxWidth().height(LANE_H).background(laneBg)
        .mouseButtons(onSecondary = { o -> val i = nearest(ln, o.x / dens.density / a.zoom); if (i >= 0) { ln.pts.removeAt(i); ui.arrPush() } })   // ПКМ: удалить ближайшую точку
        .pointerInput(t.id, param, a.zoom, a.autoMode) {
            detectTapGestures(onTap = { o ->
                if (a.autoMode != 0 || ln.pts.size >= 64) return@detectTapGestures
                val b = o.x / dens.density / a.zoom; val v = lo + (1f - o.y / size.height) * (1f - lo)
                ln.pts.add(AutoPt(b, magnet(v.coerceIn(lo, 1f)))); ui.arrPush()
            }, onDoubleTap = { o ->     // двойной тап по точке — Hold (ступенька)
                val i = nearest(ln, o.x / dens.density / a.zoom); if (i >= 0) { val q = ln.pts[i]; ln.pts[i] = AutoPt(q.beat, q.v, !q.hold); ui.arrPush() }
            }, onLongPress = { o ->
                val i = nearest(ln, o.x / dens.density / a.zoom); if (i >= 0) { ln.pts.removeAt(i); ui.arrPush() }
            })
        }
        .pointerInput(t.id, param, a.zoom, a.autoMode) {
            detectDragGestures(onDragStart = { o -> drag = if (a.autoMode == 0) nearest(ln, o.x / dens.density / a.zoom) else -1; last = -1f }, onDragEnd = { drag = -1; ui.arrPush() }) { ch, _ ->
                ch.consume()
                val b = max(0f, ch.position.x / dens.density / a.zoom); val v = magnet((lo + (1f - ch.position.y / size.height) * (1f - lo)).coerceIn(lo, 1f))
                if (a.autoMode == 0) { if (drag in ln.pts.indices) { val h = ln.pts[drag].hold; ln.pts[drag] = AutoPt(b, v, h) } }
                else {     // Pencil: точки на шаге сетки; Spray: ступенчатые Hold-точки
                    val st = if (a.snap > 0f) a.snap else 0.25f; val bq = (b / st).roundToInt() * st
                    if (bq != last && ln.pts.size < 64) { last = bq; val i = ln.pts.indexOfFirst { kotlin.math.abs(it.beat - bq) < 1e-3f }; val np = AutoPt(bq, v, a.autoMode == 2)
                        if (i >= 0) ln.pts[i] = np else ln.pts.add(np) }
                }
            }
        }) {
        val ppb = a.zoom * dens.density
        val pts = ln.pts.sortedBy { it.beat }
        if (pts.isNotEmpty()) {
            val path = Path(); path.moveTo(0f, toY(pts[0].v, size.height))
            for ((i, p) in pts.withIndex()) { val prev = pts.getOrNull(i - 1)
                if (prev != null && prev.hold) path.lineTo(p.beat * ppb, toY(prev.v, size.height))
                path.lineTo(p.beat * ppb, toY(p.v, size.height)) }
            path.lineTo(size.width, toY(pts.last().v, size.height))
            val fill = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(fill, t.colorC.copy(alpha = 0.22f))
            drawPath(path, t.colorC, style = Stroke(2.2f))
            for (p in pts) {
                val c = Offset(p.beat * ppb, toY(p.v, size.height))
                if (p.hold) drawRect(Pal.orange, Offset(c.x - 4.5f, c.y - 4.5f), Size(9f, 9f))
                else {
                    drawCircle(t.colorC, 5.5f, c)
                    drawCircle(Color.White, 2.2f, c)
                }
            }
        }
    }
}
private fun nearest(ln: Lane, beat: Float): Int { var bi = -1; var bd = 1e9f; ln.pts.forEachIndexed { i, p -> val d = kotlin.math.abs(p.beat - beat); if (d < bd) { bd = d; bi = i } }; return if (bd < 1.5f) bi else -1 }
