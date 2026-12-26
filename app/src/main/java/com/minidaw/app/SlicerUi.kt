package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private val PAT_FORMULAS = listOf(
    intArrayOf(0, 0, 1, 2, 2, 1, 3, 4, 0, 0, 1, 2, 5, 5, 6, 7),
    intArrayOf(0, 1, 2, 3, 0, 1, 2, 4, 0, 1, 2, 3, 5, 5, 5, 5),
    intArrayOf(0, -1, 1, 2, -1, 3, 1, 4, 0, -1, 2, 3, 5, 6, -1, 7),
    intArrayOf(0, 1, 0, 2, 3, 4, 3, 5, 0, 1, 0, 2, 6, 6, 7, 7),
    intArrayOf(0, 0, 0, 1, 2, 2, 3, 4, 0, 0, 1, 2, 3, 4, 5, 6),
    intArrayOf(0, 2, 1, 3, 0, 2, 4, 5, 0, 2, 1, 3, 6, 4, 7, 5)
)

private fun slicerRandomize(ui: UiState, t: TrackUi, ext: FloatArray, mode: Int) {
    val loaded = (0 until 4).mapNotNull { slot ->
        val frames = ext[152 + slot].toInt()
        val sc = ext[156 + slot].toInt().coerceAtLeast(1)
        if (frames > 64) slot to sc else null
    }
    if (loaded.isEmpty()) {
        ui.message = L("Выберите сэмпл в браузере и нажмите Load (или + Clip)", "Pick a sample in Browser and click Load (or + Clip)")
        return
    }
    val formula = PAT_FORMULAS[Random.nextInt(PAT_FORMULAS.size)]
    val motifMap = HashMap<Int, Pair<Int, Int>>()
    for (k in 0..7) {
        val pick = loaded[Random.nextInt(loaded.size)]
        motifMap[k] = pick.first to Random.nextInt(pick.second)
    }
    for (s in 0 until 16) {
        val b = 16 + s * 8
        val flags = ext[b + 7].roundToInt()
        if ((flags and 2) != 0) continue
        val fVal = formula[s]
        if (mode == 0 || mode == 2) {
            if (fVal < 0) ui.setExt(t, b + 0, -1f)
            else {
                val pair = motifMap[fVal] ?: loaded[0]
                ui.setExt(t, b + 0, pair.first.toFloat())
                if (mode == 0) ui.setExt(t, b + 1, pair.second.toFloat())
            }
        }
        if (mode == 1 && ext[b + 0] >= 0f) {
            val pick = loaded[Random.nextInt(loaded.size)]
            ui.setExt(t, b + 0, pick.first.toFloat())
            ui.setExt(t, b + 1, Random.nextInt(pick.second).toFloat())
        }
        if (mode == 0) {
            ui.setExt(t, b + 2, if (Random.nextFloat() < 0.25f) (0.35f + Random.nextFloat() * 0.45f) else 1.0f)
            ui.setExt(t, b + 3, if (Random.nextFloat() < 0.25f) (0.15f + Random.nextFloat() * 0.45f) else 0.0f)
            ui.setExt(t, b + 4, if (Random.nextFloat() < 0.14f) listOf(2f, 3f).random() else 1f)
            ui.setExt(t, b + 5, 0f); ui.setExt(t, b + 6, 1f)
            ui.setExt(t, b + 7, if (Random.nextFloat() < 0.10f) 1f else 0f)
        }
    }
}

@Composable
private fun SlicerWaveBox(t: TrackUi, ext: FloatArray, curSlot: Int, curStep: Int, hDp: Int) {
    val hasSmp = ext[152 + curSlot] > 64f
    val sliceCnt = ext[156 + curSlot].roundToInt().coerceIn(0, 64)
    val activeSlc = if (curStep in 0..15 && ext[16 + curStep * 8].roundToInt() == curSlot) ext[16 + curStep * 8 + 1].roundToInt() else -1
    var lastHit by remember(t.id, curSlot) { mutableIntStateOf(-1) }
    val slotCol = listOf(Pal.orange, Pal.blue, Pal.green, Pal.yellow)[curSlot.coerceIn(0, 3)]

    Box(
        Modifier.fillMaxWidth().height(hDp.dp).clip(RoundedCornerShape(3.dp))
            .background(Color(0xFF16191F)).border(1.dp, Pal.line, RoundedCornerShape(3.dp))
            .pointerInput(t.id, curSlot, hasSmp, sliceCnt) {
                detectTapGestures { o ->
                    if (!hasSmp) return@detectTapGestures
                 val norm = (o.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 0.999f)
                    var hit = 0
                    for (i in 0 until sliceCnt) {
                        val sp = ext[264 + i]
                        if (sp >= 0f && norm >= sp) hit = i
                    }
                    lastHit = hit
                    Native.noteOn(t.id, 36 + hit, 0.95f)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val mid = h * 0.5f
            if (hasSmp) {
                val hl = if (activeSlc >= 0) activeSlc else lastHit
                if (hl in 0 until sliceCnt) {
                    val x0 = ext[264 + hl].coerceIn(0f, 1f) * w
                    val x1 = (if (hl + 1 < sliceCnt && ext[264 + hl + 1] > 0f) ext[264 + hl + 1] else 1f).coerceIn(0f, 1f) * w
                    if (x1 > x0) drawRect(slotCol.copy(alpha = 0.24f), Offset(x0, 0f), Size(x1 - x0, h))
                }
                val bw = w / 64f
                for (k in 0 until 64) {
                    val amp = ext[200 + k].coerceIn(0.03f, 1f) * (h * 0.44f)
                    drawRect(slotCol.copy(alpha = 0.85f), Offset(k * bw + 0.5f, mid - amp), Size((bw - 1f).coerceAtLeast(1.2f), amp * 2f))
                }
                for (i in 1 until sliceCnt) {
                    val sp = ext[264 + i]
                    if (sp in 0.001f..0.999f) {
                        val sx = sp * w
                        drawLine(Color(0xFF38E8FF).copy(alpha = 0.75f), Offset(sx, 0f), Offset(sx, h), 1.2f)
                    }
                }
            } else {
                for (k in 0 until 48) {
                    val bx = w * (k + 0.5f) / 48f
                    val amp = (0.12f + 0.20f * abs(sin(k * 0.4f))) * h * 0.38f
                    drawLine(Pal.dim.copy(alpha = 0.25f), Offset(bx, mid - amp), Offset(bx, mid + amp), 1.5f)
                }
            }
        }
        Text(
            if (hasSmp) "S${curSlot + 1} · $sliceCnt slices (tap wave to preview)"
            else L("Выберите аудио в Браузере → Load или нажмите + Clip", "Select audio in Browser → Load or click + Clip"),
            color = if (hasSmp) Color.White.copy(alpha = 0.8f) else Pal.dim,
            fontSize = 9.sp,
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun SlicerPanel(ui: UiState, t: TrackUi, bindCol: Color?, expanded: Boolean = false) {
    val c = t.cfg
    val ext = remember(t.id) { FloatArray(640) }
    ui.tick
    Native.instExt(t.id, ext)
    val curSlot = ext[0].roundToInt().coerceIn(0, 3)
    val seqOn = ext[1] > 0.5f
    val upOnly = ext[3] > 0.5f
    val curStep = ext[150].roundToInt()
    var stepTab by remember(t.id) { mutableIntStateOf(0) }
    var clipMenu by remember(t.id) { mutableStateOf(false) }

    LaunchedEffect(ui.keyScale, ui.keyRoot) {
        ui.setExt(t, 2, Native.theoryScaleMask(ui.keyScale, ui.keyRoot).toFloat())
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (sl in 0 until 4) {
                val hashasSmp = ext[152 + sl] > 64f
                val scCnt = ext[156 + sl].roundToInt()
                Btn(if (hashasSmp) "S${sl + 1}·$scCnt" else "S${sl + 1}", curSlot == sl, Modifier.width(44.dp).height(21.dp), if (hashasSmp) Pal.green else Pal.orange) {
                    ui.setExt(t, 0, sl.toFloat())
                }
            }
            Box {
                Btn("+ Clip", false, Modifier.width(48.dp).height(21.dp), Pal.blue) { clipMenu = true }
                DropdownMenu(expanded = clipMenu, onDismissRequest = { clipMenu = false }) {
                    val audioClips = ui.tracks.flatMap { tr ->
                        if (tr.type != 0) emptyList()
                        else (0 until ui.sceneCount).mapNotNull { sc ->
                            val cl = tr.clips.getOrNull(sc)
                            if (cl != null && !cl.empty && cl.type == 1) Triple(tr, sc, cl) else null
                        }
                    }
                    if (audioClips.isEmpty()) DropdownMenuItem(text = { Text(L("Нет аудиоклипов", "No audio clips"), fontSize = 11.sp) }, onClick = { clipMenu = false })
                    else for ((tr, sc, cl) in audioClips) DropdownMenuItem(text = { Text("${tr.name} · ${cl.name}", fontSize = 11.sp) }, onClick = { clipMenu = false; Native.clipToSampler(tr.id, sc, t.id, curSlot, 2, 0, 16, 0.55f) })
                }
            }
            Btn(L("Браузер", "Browser"), ui.showBrowser, Modifier.width(56.dp).height(21.dp), Pal.blue) { ui.showBrowser = true }
            Spacer(Modifier.weight(1f))
            Btn(if (seqOn) "SEQ ON" else "SEQ OFF", seqOn, Modifier.width(54.dp).height(21.dp), Pal.green) { ui.setExt(t, 1, if (seqOn) 0f else 1f) }
        }
        SlicerWaveBox(t, ext, curSlot, curStep, if (expanded) 78 else 42)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Btn("🎲 Rand", false, Modifier.width(58.dp).height(21.dp), Pal.orange) { slicerRandomize(ui, t, ext, 0) }
            Btn("Slices", false, Modifier.width(46.dp).height(21.dp), Pal.blue) { slicerRandomize(ui, t, ext, 1) }
            Btn("Pattern", false, Modifier.width(52.dp).height(21.dp), Pal.blue) { slicerRandomize(ui, t, ext, 2) }
            Btn("Clear", false, Modifier.width(42.dp).height(21.dp)) {
                for (s in 0 until 16) {
                    val b = 16 + s * 8
                    if ((ext[b + 7].roundToInt() and 2) == 0) {
                        ui.setExt(t, b + 2, 1f); ui.setExt(t, b + 3, 0f); ui.setExt(t, b + 4, 1f); ui.setExt(t, b + 5, 0f); ui.setExt(t, b + 6, 1f); ui.setExt(t, b + 7, 0f)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Btn("⚡ Bake", false, Modifier.width(54.dp).height(21.dp), Pal.yellow) {
                ui.bounceToNewTrack(t, ui.selScene.coerceIn(0, ui.sceneCount - 1))
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("Slice", "Gate", "Fade", "Rpt", "Pitch", "Prob").forEachIndexed { idx, lbl ->
                Btn(lbl, stepTab == idx, Modifier.width(42.dp).height(19.dp), Pal.orange) { stepTab = idx }
            }
            Spacer(Modifier.weight(1f))
            Btn(if (upOnly) "+Oct Only" else "±Pitch", upOnly, Modifier.width(56.dp).height(19.dp), Pal.green) { ui.setExt(t, 3, if (upOnly) 0f else 1f) }
            val is16 = c[25 + 5] >= 0.5f
            Btn(if (is16) "1/16" else "1/8", true, Modifier.width(36.dp).height(19.dp), Pal.blue) { ui.setInst(t, 5, if (is16) 0f else 1f) }
        }
        Row(Modifier.fillMaxWidth().height(if (expanded) 72.dp else 52.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (step in 0 until 16) {
                val b = 16 + step * 8
                val smpSlot = ext[b + 0].roundToInt()
                val slcIdx = ext[b + 1].roundToInt()
                val gate = ext[b + 2].coerceIn(0.08f, 1f)
                val fade = ext[b + 3].coerceIn(0f, 1f)
                val rep = ext[b + 4].roundToInt().coerceIn(1, 4)
                val pitch = ext[b + 5].roundToInt().coerceIn(-24, 24)
                val chance = ext[b + 6].coerceIn(0f, 1f)
                val flags = ext[b + 7].roundToInt()
                val rev = (flags and 1) != 0
                val locked = (flags and 2) != 0
                val isPlaying = (curStep == step)
                val slotCol = if (smpSlot < 0) Pal.panel2 else listOf(Pal.orange, Pal.blue, Pal.green, Pal.yellow)[smpSlot.coerceIn(0, 3)]
                val barVal = when (stepTab) {
                    0 -> if (smpSlot < 0) 0f else ((slcIdx % 16) + 1) / 16f
                    1 -> gate; 2 -> fade; 3 -> rep / 4f; 4 -> (pitch + 12f) / 24f; else -> chance
                }
                val cellTxt = when (stepTab) {
                    0 -> if (smpSlot < 0) "—" else "${slcIdx + 1}"
                    1 -> "${(gate * 100).roundToInt()}"; 2 -> "${(fade * 100).roundToInt()}"; 3 -> "${rep}x"
                    4 -> if (pitch > 0) "+$pitch" else "$pitch"; else -> "${(chance * 100).roundToInt()}"
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(2.dp))
                        .background(if (isPlaying) Color.White.copy(alalpha = 0.22f) else Pal.bg)
                        .border(if (isPlaying) 1.5.dp else 0.5.dp, if (isPlaying) Color.White else if (locked) Pal.yellow else Pal.line, RoundedCornerShape(2.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth()
                            .clickable {
                                if (stepTab == 0) {
                                    if (smpSlot < 0) { ui.setExt(t, b + 0, curSlot.toFloat()); ui.setExt(t, b + 1, (step % 16).toFloat()) }
                                    else {
                                        val scMax = ext[156 + smpSlot].roundToInt().coerceAtLeast(1)
                                        if (slcIdx + 1 >= scMax) ui.setExt(t, b + 0, -1f) else ui.setExt(t, b + 1, (slcIdx + 1).toFloat())
                                    }
                                } else if (stepTab == 3) ui.setExt(t, b + 4, ((rep % 4) + 1).toFloat())
                                else ui.setExt(t, b + 7, (flags xor 1).toFloat())
                            }
                            .pointerInput(step, stepTab) {
                                var acc = 0f
                                detectVerticalDragGestures(onDragStart = { acc = 0f }) { ch, dy ->
                                    ch.consume(); acc -= dy
                                    val ticks = (acc / 10f).toInt()
                                    if (ticks != 0) {
                                        acc -= ticks * 10f
                                        when (stepTab) {
                                            0 -> {
                                                val sl = if (smpSlot < 0) curSlot else smpSlot
                                                val scMax = ext[156 + sl].roundToInt().coerceAtLeast(1)
                                                ui.setExt(t, b + 0, sl.toFloat())
                                                ui.setExt(t, b + 1, ((slcIdx + ticks).coerceIn(0, scMax - 1)).toFloat())
                                            }
                                            1 -> ui.setExt(t, b + 2, (gate + ticks * 0.08f).coerceIn(0.1f, 1f))
                                            2 -> ui.setExt(t, b + 3, (fade + ticks * 0.08f).coerceIn(0f, 1f))
                                            3 -> ui.setExt(t, b + 4, (rep + ticks).coerceIn(1, 4).toFloat())
                                            4 -> ui.setExt(t, b + 5, (pitch + ticks).coerceIn(-12, 12).toFloat())
                                            5 -> ui.setExt(t, b + 6, (chance + ticks * 0.08f).coerceIn(0f, 1f))
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(barVal.coerceIn(0f, 1f)).background(slotCol.copy(alalpha = if (rev) 0.45f else 0.78f)))
                        Text(if (rev) "◀$cellTxt" else cellTxt, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                    }
                    Box(
                        Modifier.fillMaxWidth().height(13.dp).background(if (locked) Pal.yellow else Pal.panel2)
                            .clickable { ui.setExt(t, b + 7, (flags xor 2).toFloat()) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (locked) "L" else "${step + 1}", fontSize = 7.sp, color = if (locked) Color.Black else Pal.dim)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (i in 0 until 8) {
                val v = c[25 + i]
                val lbl = Names.instParams.getOrNull(12)?.getOrNull(i) ?: "P$i"
                val txt = when (i) {
                    4 -> "${((v - 0.5f) * 24f).roundToInt()} st"
                    5 -> if (v >= 0.5f) "1/16" else "1/8"
                    6 -> "${(4f + v * 12f).roundToInt()} stp"
                    else -> "${(v * 100f).roundToInt()}%"
                }
                val def = if (i == 0 || i == 5 || i == 6) 1f else if (i == 4) 0.5f else if (i == 7) 0.85f else 0f
                Knob(lbl, v, txt, if (i < 4) Pal.orange else Pal.green, { ui.setInst(t, i, it) }, default = def,
                    mods = ui.modsOn(t, 7, 0, i), bindColor = bindCol, bindDepth = if (ui.modBind >= 0) ui.routeDepth(t, ui.modBind, 7, 0, i) else 0f,
                    onBind = { d -> ui.bindRoute(t, ui.modBind, 7, 0, i, d) }, knob = if (expanded) 38.dp else 32.dp)
            }
        }
    }
}

@Composable
fun SlicerFull(ui: UiState, t: TrackUi, onClose: () -> Unit) {
    val bindCol = if (ui.modBind >= 0) MOD_COLORS[ui.modBind] else null
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = wideDialogProperties(dismissOnClickOutside = true)) {
        Column(Modifier.fillMaxWidth().wrapContentHeight().clip(RoundedCornerShape(6.dp)).background(Pal.bg).border(1.dp, Pal.line, RoundedCornerShape(6.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("SLICER · ${t.name}", color = Pal.orange, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Btn(L("Закрыть", "Close"), false, Modifier.width(88.dp).height(26.dp)) { onClose() }
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(Pal.panel).border(1.dp, Pal.line, RoundedCornerShape(4.dp)).padding(8.dp)) {
                SlicerPanel(ui, t, bindCol, expanded = true)
            }
        }
    }
}
