package com.minidaw.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Freeze / Flatten / Bounce in Place. Freeze: рендер в аудио-дорожку «❄», исходная дорожка не обрабатывается (экономия CPU) и возвращается кнопкой Unfreeze.
 *  Flatten: рендер заменяет исходные клипы (MIDI-дорожка становится аудио, инструмент больше не работает), без возврата. */
private val TAIL_SECS = doubleArrayOf(0.0, 1.0, 2.0, 4.0, 8.0, -1.0)
private fun tailLabels() = listOf(L("Нет", "None"), "1 s", "2 s", "4 s", "8 s", L("Авто", "Auto"))

fun UiState.descendants(t: TrackUi): List<TrackUi> = children(t.id).flatMap { listOf(it) + descendants(it) }

/** Авто-хвост: по эффектам дорожки (Reverb 4 с, Delay 3 с, остальные 1 с) и инструменту (+0.5 с release). */
private fun UiState.autoTail(leaves: List<TrackUi>): Double {
    var tail = 0.3
    for (tr in leaves) {
        if (tr.isInst) tail = maxOf(tail, 1.0)
        for (sl in 0 until 4) { val ty = tr.cfg[17 + sl].toInt(); if (ty < 0 || tr.cfg[21 + sl] < 0.5f) continue
            tail = maxOf(tail, when (ty) { 9 -> 4.0; 8 -> 3.0; 4, 5, 6, 7, 14 -> 0.5; else -> 0.8 }) }
    }
    return tail
}

/** Выполняет Freeze / Flatten / Bounce in Place. scene < 0 или scopeTrack - все клипы дорожки; иначе один клип. */
fun UiState.freezeRun(src: TrackUi, scene: Int, scopeTrack: Boolean, flatten: Boolean, tailIdx: Int, dry: Boolean) {
    if (src.frozen) { message = L("Дорожка уже заморожена", "Track is already frozen"); return }
    if (busy) return
    val group = src.isGroup
    val leaves = if (group) descendants(src).filter { !it.isGroup } else listOf(src)
    val scenes = if (scopeTrack) (0 until sceneCount).filter { s -> leaves.any { !it.clips[s].empty } } else listOf(scene)
    if (scenes.isEmpty() || (!scopeTrack && scene < 0)) { message = L("Нечего рендерить: нет клипов", "Nothing to render: no clips"); return }
    val tail = TAIL_SECS[tailIdx].let { if (it < 0) autoTail(leaves) else it }
    val inPlace = flatten && !group && (src.type == 0 || scopeTrack)
    val markFrozen = !flatten && scopeTrack
    val fxOwners = (leaves + (if (group) listOf(src) + descendants(src).filter { it.isGroup } else emptyList())).distinct()
    if (playing) stop()
    busy = true
    scope.launch {
        val restore = ArrayList<Pair<TrackUi, Int>>()
        if (dry) for (tr in fxOwners) for (sl in 0 until 4) if (tr.cfg[17 + sl] >= 0f && tr.cfg[21 + sl] > 0.5f) { bypassFx(tr, sl, false); restore.add(tr to sl) }
        delay(80)
        val dst = if (inPlace) src else (addTrack(0, src.parent) ?: run { busy = false; return@launch })
        if (!inPlace) {
            val i = tracks.indexOf(src); tracks.remove(dst); tracks.add(minOf(tracks.size, i + 1), dst)
            dst.name = src.name + (if (markFrozen || flatten) " ❄" else " (bounce)"); dst.color = src.color
            if (!group) for (p in intArrayOf(Native.T_VOL, Native.T_PAN, Native.T_SENDA, Native.T_SENDB)) setTrack(dst, p, src.cfg[intArrayOf(3, 4, 5, 6)[p]])
            delay(150)
        }
        var ok = true
        for (s in scenes) {
            val len = leaves.maxOf { it.clips[s].lenBeats }; if (len <= 0f) continue
            val looped = leaves.any { !it.clips[s].empty && it.clips[s].info[17] > 0.5f }
            val r = try { withContext(Dispatchers.Default) { Native.bounce2(1, src.id, s, len.toDouble(), tail, true, dst.id, s, looped && tail > 0.0) } } catch (e: Throwable) { android.util.Log.e("TreeDAW", "freeze", e); -9 }
            if (r < 0) { message = when (r) { -2 -> L("Отменено", "Cancelled"); else -> L("Freeze не удался (код $r)", "Freeze failed (code $r)") }; ok = false; break }
            delay(120); refreshClips(); repeat(10) { if (dst.clips[s].type != 1) { delay(100); refreshClips() } }
            dst.clips[s].markers.clear(); dst.clips[s].mkSaved = emptyList()
            setClip(dst, s, Native.C_START, 0f)
            val tag = if (markFrozen || flatten) " ❄" else " (bounce)"; dst.clips[s].name = leaves.firstOrNull { !it.clips[s].empty }?.clips?.get(s)?.name?.let { "$it$tag" } ?: (src.name + tag)
            if (looped && tail > 0.0) { setClip(dst, s, Native.C_LOOP, 1f); setClip(dst, s, Native.C_LEND, len) }
        }
        for ((tr, sl) in restore) bypassFx(tr, sl, true)
        if (ok) {
            if (inPlace) {
                if (src.isInst) setTrack(src, Native.T_TYPE, 0f)                                  // MIDI → аудио: инструмент больше не обрабатывается
                if (!dry) { for (sl in 0 until 4) if (src.cfg[17 + sl] >= 0f) bypassFx(src, sl, false); setTrack(src, Native.T_STRIP, 0f); setTrack(src, Native.T_DRIVE, 0f) }   // эффекты уже «запечены»
                message = L("Flatten готов: клипы заменены аудио" + if (src.isInst) ", инструмент отключён" else "", "Flatten done: clips replaced by audio" + if (src.isInst) ", instrument off" else "")
            } else if (markFrozen) {
                dst.frozenOf = src.id; src.frozenBy = dst.id
                for (tr in fxOwners + src) if (!tr.frozen) setTrack(tr, Native.T_FROZEN, 1f)
                message = L("Дорожка заморожена: инструмент и эффекты не нагружают CPU. «Unfreeze» вернёт её.", "Track frozen: instrument and effects use no CPU. Use Unfreeze to restore it.")
            } else if (flatten && group) {
                for (c in descendants(src).reversed()) deleteTrack(c); deleteTrack(src); dst.name = dst.name.removeSuffix(" ❄")
                message = L("Группа заменена аудио-дорожкой", "Group replaced by an audio track")
            } else message = L("Bounce готов: новая аудио-дорожка", "Bounce done: new audio track")
            selTrack = dst.id; selScene = scenes.first()
        }
        busy = false
    }
}

/** Возвращает замороженную дорожку: размораживает, удаляет аудио-копию. */
fun UiState.unfreeze(src: TrackUi) {
    val group = src.isGroup
    val all = listOf(src) + (if (group) descendants(src) else emptyList())
    for (tr in all) if (tr.frozen) setTrack(tr, Native.T_FROZEN, 0f)
    tracks.firstOrNull { it.id == src.frozenBy }?.let { deleteTrack(it) }
    src.frozenBy = -1; message = L("Дорожка разморожена", "Track unfrozen")
}

/** Flatten замороженной дорожки: исходная дорожка (и вложенные) удаляется, остаётся аудио. Возврата нет. */
fun UiState.flattenFrozen(src: TrackUi) {
    val dst = tracks.firstOrNull { it.id == src.frozenBy } ?: run { unfreeze(src); return }
    dst.name = src.name; dst.frozenOf = -1; dst.color = src.color
    for (c in descendants(src).reversed()) deleteTrack(c)
    deleteTrack(src); selTrack = dst.id; message = L("Flatten: остались только аудио-клипы", "Flatten: only the audio clips remain")
}

@Composable
fun FreezeDialog(ui: UiState) {
    val req = ui.freezeDlg ?: return
    val t = ui.tracks.firstOrNull { it.id == req[0] } ?: run { ui.freezeDlg = null; return }
    val clipScene = req[1]
    var scopeTrack by remember(req.toList()) { mutableStateOf(clipScene < 0) }
    var flatten by remember(req.toList()) { mutableStateOf(false) }
    var tail by remember(req.toList()) { mutableIntStateOf(0) }
    var dry by remember(req.toList()) { mutableStateOf(false) }
    val close = { ui.freezeDlg = null }
    if (t.frozen || t.frozenBy >= 0) {
        LiveDialog(L("Заморожено: ${t.name}", "Frozen: ${t.name}"), close, accent = Pal.blue, width = 340.dp, actions = {
            Btn(L("Закрыть", "Close"), false, Modifier.width(68.dp).height(26.dp)) { close() }
            Btn("Flatten", false, Modifier.width(68.dp).height(26.dp), Pal.yellow) { ui.flattenFrozen(t); close() }
            Btn("Unfreeze", true, Modifier.width(74.dp).height(26.dp), Pal.blue) { ui.unfreeze(t); close() }
        }) {
            Text(L("Unfreeze возвращает инструмент, эффекты и MIDI. Flatten оставляет только аудио (без возврата).", "Unfreeze restores the instrument, effects and MIDI. Flatten keeps only the audio (no way back)."), fontSize = 11.sp, color = Pal.text)
        }
        return
    }
    val inPlaceFlatten = flatten && !t.isGroup && (t.type == 0 || scopeTrack)
    LiveDialog("Freeze / Flatten — ${t.name}", close, accent = Pal.blue, width = 380.dp, actions = {
        Btn(L("Отмена", "Cancel"), false, Modifier.width(68.dp).height(26.dp)) { close() }
        Btn(L("Рендер", "Render"), true, Modifier.width(74.dp).height(26.dp), Pal.orange) { ui.freezeRun(t, clipScene, scopeTrack, flatten, tail, dry); close() }
    }) {
        if (clipScene >= 0) {
            Text(L("Что рендерить", "What to render"), fontSize = 10.sp, color = Pal.dim)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Btn(L("Этот клип", "This clip"), !scopeTrack, Modifier.weight(1f).height(24.dp)) { scopeTrack = false }
                Btn(L("Вся дорожка", "Whole track"), scopeTrack, Modifier.weight(1f).height(24.dp)) { scopeTrack = true }
            }
        }
        Text(L("Результат", "Result"), fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn(L("Freeze (обратимо)", "Freeze (reversible)"), !flatten, Modifier.weight(1f).height(24.dp), Pal.blue) { flatten = false }
            Btn(L("Flatten (заменить)", "Flatten (replace)"), flatten, Modifier.weight(1f).height(24.dp), Pal.orange) { flatten = true }
        }
        Text(L("Хвост эффектов", "Effect tail"), fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { tailLabels().forEachIndexed { i, n -> Btn(n, tail == i, Modifier.weight(1f).height(24.dp)) { tail = i } } }
        Text(L("Эффекты", "Effects"), fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Btn(L("Запечь с FX", "Bake with FX"), !dry, Modifier.weight(1f).height(24.dp)) { dry = false }
            Btn(L("Сухой (FX bypass)", "Dry (FX bypassed)"), dry, Modifier.weight(1f).height(24.dp)) { dry = true }
        }
        Text(when {
            inPlaceFlatten -> L("Клипы заменятся аудио в этой же дорожке" + (if (t.isInst) "; дорожка станет аудио, инструмент отключится." else "."), "Clips are replaced by audio on this track" + (if (t.isInst) "; the track becomes audio and the instrument is switched off." else "."))
            flatten -> L("Создаётся аудио-дорожка" + (if (t.isGroup) ", группа заменяется ею." else " (клип MIDI нельзя заменить на месте - исходник остаётся)."), "An audio track is created" + (if (t.isGroup) " and replaces the group." else " (a single MIDI clip cannot be replaced in place - the original stays)."))
            scopeTrack -> L("Создаётся дорожка «❄», исходная замораживается: инструмент и FX не нагружают CPU.", "A ❄ audio track is created and the source is frozen: instrument and FX use no CPU.")
            else -> L("Клип рендерится в новую аудио-дорожку, исходная не меняется.", "The clip is rendered to a new audio track; the source is unchanged.")
        }, color = Pal.dim, fontSize = 10.sp)
    }
}

/** Честный Bounce in Place одного клипа: инструмент + FX 1..4 + channel strip запекаются (после FX, до фейдера дорожки), хвост петли заворачивается.
 *  Аудио-дорожка без других клипов: клип заменяется в том же слоте, FX и strip уходят в обход (не звучат дважды), фейдер и панорама дорожки не меняются.
 *  MIDI-дорожка без других клипов: дорожка становится аудио (T_TYPE = 0), клип в том же слоте, FX в обходе.
 *  Если на дорожке есть другие клипы, результат кладётся на новую аудио-дорожку рядом, а исходный клип в слоте удаляется, чтобы не дублировать звук. */
fun UiState.bounceInPlaceRun(src: TrackUi, scene: Int, tailIdx: Int) {
    if (busy) return
    if (src.frozen) { message = L("Дорожка заморожена: сначала Unfreeze", "Track is frozen: Unfreeze first"); return }
    val clip = src.clips[scene]; val len = clip.lenBeats
    if (src.isGroup || clip.empty || len <= 0f) { message = L("Нечего рендерить в этом слоте", "Nothing to render in this slot"); return }
    val tail = TAIL_SECS[tailIdx].let { if (it < 0) autoTail(listOf(src)) else it }
    val looped = clip.info[17] > 0.5f
    val others = (0 until sceneCount).any { it != scene && !src.clips[it].empty }
    val newTrack = others
    if (playing) stop()
    busy = true
    scope.launch {
        val dst = if (newTrack) {
            val d = addTrack(0, src.parent) ?: run { busy = false; return@launch }
            val i = tracks.indexOf(src); tracks.remove(d); tracks.add(minOf(tracks.size, i + 1), d)
            d.name = src.name + " (bip)"; d.color = src.color
            for (p in intArrayOf(Native.T_VOL, Native.T_PAN, Native.T_SENDA, Native.T_SENDB)) setTrack(d, p, src.cfg[intArrayOf(3, 4, 5, 6)[p]])
            delay(150); d
        } else src
        val srcName = clip.name.ifBlank { src.name }
        val r = try { withContext(Dispatchers.Default) { Native.bounce2(1, src.id, scene, len.toDouble(), tail, true, dst.id, scene, looped && tail > 0.0) } } catch (e: Throwable) { android.util.Log.e("TreeDAW", "bip", e); -9 }
        if (r < 0) {
            message = if (r == -2) L("Отменено", "Cancelled") else L("Bounce in Place не удался (код $r)", "Bounce in Place failed (code $r)")
            if (newTrack) deleteTrack(dst)
            busy = false; return@launch
        }
        delay(150); refreshClips(); repeat(10) { if (dst.clips[scene].type != 1) { delay(100); refreshClips() } }
        dst.clips[scene].markers.clear(); dst.clips[scene].mkSaved = emptyList()
        setClip(dst, scene, Native.C_START, 0f)
        if (looped && tail > 0.0) { setClip(dst, scene, Native.C_LOOP, 1f); setClip(dst, scene, Native.C_LEND, len) }
        dst.clips[scene].name = "$srcName ❄"
        if (newTrack) {
            deleteClip(src, scene)       // исходный клип убирается, чтобы не звучать дважды
            selTrack = dst.id; selScene = scene
            message = L("Bounce in Place: аудио на новой дорожке «${dst.name}», исходный клип удалён", "Bounce in Place: audio on the new track \"${dst.name}\", source clip removed")
        } else {
            if (src.isInst) setTrack(src, Native.T_TYPE, 0f)                                                   // MIDI → аудио: инструмент больше не работает
            for (sl in 0 until 4) if (src.cfg[17 + sl] >= 0f) bypassFx(src, sl, false)                        // FX 1..4 уже запечены
            setTrack(src, Native.T_STRIP, 0f); setTrack(src, Native.T_DRIVE, 0f)                              // channel strip тоже
            selTrack = src.id; selScene = scene
            message = L("Bounce in Place готов: клип заменён аудио" + (if (looped && tail > 0.0) " (хвост завёрнут в петлю)" else ""), "Bounce in Place done: clip replaced by audio" + (if (looped && tail > 0.0) " (tail wrapped into the loop)" else ""))
        }
        busy = false
    }
}

@Composable
fun BounceInPlaceDialog(ui: UiState) {
    val req = ui.bipDlg ?: return
    val t = ui.tracks.firstOrNull { it.id == req[0] } ?: run { ui.bipDlg = null; return }
    val scene = req[1]
    var tail by remember(req.toList()) { mutableIntStateOf(0) }
    val others = (0 until ui.sceneCount).any { it != scene && !t.clips[it].empty }
    LiveDialog("Bounce in Place — ${t.name} / ${scene + 1}", { ui.bipDlg = null }, width = 370.dp, actions = {
        Btn(L("Отмена", "Cancel"), false, Modifier.width(68.dp).height(26.dp)) { ui.bipDlg = null }
        Btn(L("Рендер", "Render"), true, Modifier.width(74.dp).height(26.dp), Pal.orange) { ui.bounceInPlaceRun(t, scene, tail); ui.bipDlg = null }
    }) {
        Text(L("Хвост эффектов", "Effect tail"), fontSize = 10.sp, color = Pal.dim)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { tailLabels().forEachIndexed { i, n -> Btn(n, tail == i, Modifier.weight(1f).height(24.dp)) { tail = i } } }
        Text(when {
            others -> L("На дорожке есть другие клипы: результат (инструмент + FX 1..4 + фильтр/драйв) ляжет на новую аудио-дорожку рядом, а этот клип будет удалён.", "The track has other clips: the result (instrument + FX 1..4 + filter/drive) goes to a new audio track next to it and this clip is removed.")
            t.isInst -> L("Дорожка станет аудио, клип заменится запечённым в этом же слоте, FX и фильтр уйдут в обход.", "The track becomes audio, the clip is replaced by the baked audio in the same slot, FX and filter are bypassed.")
            else -> L("Клип заменится запечённым аудио в этом же слоте, FX и фильтр уйдут в обход. Фейдер и панорама дорожки не меняются.", "The clip is replaced by the baked audio in the same slot, FX and filter are bypassed. Fader and pan are unchanged.")
        }, color = Pal.dim, fontSize = 10.sp)
        if (t.clips[scene].info[17] > 0.5f) Text(L("Клип зациклен: хвост эффектов заворачивается в начало петли.", "The clip loops: the effect tail wraps into the loop start."), color = Pal.dim, fontSize = 10.sp)
    }
}
