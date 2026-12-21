package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun VideoWindowOverlay(ui: UiState) {
    val vt = ui.videoTrack
    if (!vt.windowOpen && !vt.fullscreen) return

    val beat = ui.snap[0]
    val activeClip = vt.activeClipAt(beat)
    val relSec = if (activeClip != null) ((beat - activeClip.startBeat).coerceAtLeast(0f) * 60f / ui.bpm.coerceAtLeast(1f)) + activeClip.offsetSec else 0f

    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val frameBucket = (relSec * 12f).roundToInt()
    LaunchedEffect(activeClip?.sourcePath, frameBucket) {
        if (activeClip != null) extractVideoFrameBitmap(activeClip.sourcePath, relSec.toDouble())?.let { frame = it }
        else frame = null
    }

    if (vt.fullscreen) {
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { vt.fullscreen = false }) }) {
            VideoFrameContent(frame, activeClip, Modifier.fillMaxSize())
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp).background(Pal.panel.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("🎬 ${activeClip?.name ?: "No video"}  ·  ${String.format("%.2f", relSec)}s", color = Pal.text, fontSize = 11.sp)
                Btn("⤡", false, Modifier.width(28.dp).height(24.dp), Pal.orange) { vt.fullscreen = false }
                Btn("✕", false, Modifier.width(28.dp).height(24.dp), Pal.red) { vt.fullscreen = false; vt.windowOpen = false }
            }
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .offset { IntOffset(vt.winX.roundToInt(), vt.winY.roundToInt()) }
                .width(340.dp).height(225.dp)
                .clip(RoundedCornerShape(8.dp)).background(Pal.panel)
                .border(1.dp, Pal.orange, RoundedCornerShape(8.dp))
        ) {
            Row(
                Modifier.fillMaxWidth().height(26.dp).background(Color(0xFF1E222A))
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            vt.winX = (vt.winX + drag.x).coerceIn(0f, 1100f)
                            vt.winY = (vt.winY + drag.y).coerceIn(0f, 680f)
                        }
                    }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("🎬 VIDEO", color = Pal.orange, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                Text(activeClip?.name ?: L("Нет активного клипа", "No active clip"), color = Pal.text, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${String.format("%.1f", relSec)}s", color = Pal.dim, fontSize = 9.sp)
                Btn("⛶", false, Modifier.width(24.dp).height(20.dp), Pal.blue) { vt.fullscreen = true }
                Btn("✕", false, Modifier.width(24.dp).height(20.dp), Pal.red) { vt.windowOpen = false }
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { vt.fullscreen = true }) }, contentAlignment = Alignment.Center) {
                VideoFrameContent(frame, activeClip, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun VideoFrameContent(frame: ImageBitmap?, clip: VideoClipItem?, modifier: Modifier) {
    if (frame != null) {
        Image(bitmap = frame, contentDescription = clip?.name, contentScale = ContentScale.Fit, modifier = modifier)
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("🎬", fontSize = 24.sp)
            Text(clip?.name ?: L("Загрузите .mp4 / .mov / .mkv / .webm из браузера", "Load .mp4 / .mov / .mkv / .webm from Browser"), color = Pal.dim, fontSize = 11.sp)
            if (clip != null) Text(L("Двойной клик — на весь экран", "Double-click for fullscreen"), color = Pal.orange, fontSize = 10.sp)
        }
    }
}
