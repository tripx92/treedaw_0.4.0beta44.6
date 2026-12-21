package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Совместим ли клип дорожки-источника со слотом дорожки-цели: аудио - на аудио-дорожку, MIDI - на MIDI-дорожку. */
fun UiState.clipFits(src: TrackUi, scene: Int, dst: TrackUi): Boolean {
    if (dst.isGroup) return false
    val type = src.clips.getOrNull(scene)?.type ?: return false
    return (type == 1 && dst.type == 0) || (type == 2 && dst.isInst)
}

private fun ClipUi.copyFrom(o: ClipUi) {
    info = o.info.copyOf(); name = o.name; code = o.code; src = o.src; wav = o.wav; wavFrames = o.wavFrames
    markers.clear(); markers.addAll(o.markers)
    env.clear(); o.env.forEach { env.add(it.copy()) }
}

/** Перенос / копирование / обмен клипов. swap: слоты меняются местами. Ссылки Arrangement и дерева секций переписываются вслед за клипом. */
fun UiState.transferClip(t: TrackUi, s: Int, t2: TrackUi, s2: Int, copy: Boolean, swap: Boolean = false) {
    if (s2 < 0 || s2 >= Native.MAX_SCENES) return
    if (t.id == t2.id && s == s2) return
    if (!clipFits(t, s, t2)) { message = L("Клип не подходит для этой дорожки (аудио - на аудио, MIDI - на MIDI)", "This clip does not fit that track (audio to audio, MIDI to MIDI)"); return }
    val dst = t2.clips[s2]; val src = t.clips[s]
    if (swap && !dst.empty && !clipFits(t2, s2, t)) { message = L("Соседний клип нельзя поменять местами", "The neighbouring clip cannot be swapped"); return }
    if (s2 >= sceneCount) sceneCount = s2 + 1
    if (swap) {
        if (!Native.swapClips(t.id, s, t2.id, s2)) return
        val tmp = ClipUi().also { it.copyFrom(dst) }; dst.copyFrom(src); src.copyFrom(tmp)
        for (p in arr.places) { if (p.track == t.id && p.scene == s) { p.track = t2.id; p.scene = s2 } else if (p.track == t2.id && p.scene == s2) { p.track = t.id; p.scene = s } }
    } else {
        if (!Native.duplicateClip(t.id, s, t2.id, s2)) return
        dst.copyFrom(src)
        if (!copy) {
            for (p in arr.places) if (p.track == t.id && p.scene == s) { p.track = t2.id; p.scene = s2 }
            for (n in tree.nodes) for (p in n.places) if (p.track == t.id && p.scene == s) { p.track = t2.id; p.scene = s2 }
            deleteClip(t, s)
        }
    }
    if (swap) for (n in tree.nodes) for (p in n.places) { if (p.track == t.id && p.scene == s) { p.track = t2.id; p.scene = s2 } else if (p.track == t2.id && p.scene == s2) { p.track = t.id; p.scene = s } }
    selTrack = t2.id; selScene = s2; arrPush(); treePush()
    scope.launch { delay(120); refreshClips() }
}

/** Move Up / Move Down: слот меняется местами с соседом (или просто сдвигается в пустой). */
fun UiState.moveClipBy(t: TrackUi, s: Int, d: Int) {
    val s2 = s + d
    if (s2 < 0) { message = L("Выше некуда", "Already at the top"); return }
    if (s2 >= Native.MAX_SCENES) { message = L("Ниже некуда", "Already at the bottom"); return }
    transferClip(t, s, t, s2, copy = false, swap = true)
}

@Composable
fun ClipMoveDialog(ui: UiState) {
    val x = ui.clipXfer; val src = x?.let { ui.track(it.first) }
    if (x == null || src == null) { ui.dialog = null; return }
    val copy = x.third; val s = x.second
    val targets = ui.tracks.filter { ui.clipFits(src, s, it) }
    var tid by remember { mutableIntStateOf(src.id) }
    var scene by remember { mutableIntStateOf(min(Native.MAX_SCENES - 1, s + 1)) }
    LiveDialog(if (copy) L("Копировать клип в…", "Copy clip to…") else L("Переместить клип в…", "Move clip to…"), { ui.dialog = null }, width = 340.dp, actions = {
        Btn(L("Отмена", "Cancel"), false, Modifier.width(68.dp).height(26.dp)) { ui.dialog = null }
        Btn(if (copy) L("Копировать", "Copy") else L("Переместить", "Move"), true, Modifier.width(86.dp).height(26.dp), Pal.orange) {
            val t2 = ui.track(tid); if (t2 != null) ui.transferClip(src, s, t2, scene, copy); ui.dialog = null
        }
    }) {
        Text(L("Дорожка", "Track"), fontSize = 10.sp, color = Pal.dim)
        Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (t in targets) Btn(t.name, tid == t.id, Modifier.fillMaxWidth().height(24.dp), Pal.orange) { tid = t.id }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(L("Сцена", "Scene"), fontSize = 10.sp, color = Pal.dim)
            Btn("−", false, Modifier.width(28.dp).height(24.dp)) { scene = max(0, scene - 1) }
            Text("${scene + 1}", fontSize = 13.sp, color = Pal.text)
            Btn("+", false, Modifier.width(28.dp).height(24.dp)) { scene = min(Native.MAX_SCENES - 1, scene + 1) }
            val d = ui.track(tid)?.clips?.getOrNull(scene)
            if (d != null && !d.empty) Text(L("слот занят: заменится", "slot taken: will replace"), fontSize = 10.sp, color = Pal.orange)
        }
    }
}

private fun min(a: Int, b: Int) = if (a < b) a else b
private fun max(a: Int, b: Int) = if (a > b) a else b
