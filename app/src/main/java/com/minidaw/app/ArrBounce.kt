package com.minidaw.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bounce → Session: выделенный диапазон Arrangement (selStart..selEnd) рендерится прямо в аудио-клип сцены Session, без WAV на диск.
 *  source: 0 = Master, 1 = выбранная дорожка или группа. newTrack = false: результат кладётся на выбранную аудио-дорожку (слот сцены перезаписывается). */
fun UiState.arrBounceToSession(source: Int, scene: Int, newTrack: Boolean) {
    if (busy) return
    val a = arr; val beats = (a.selEnd - a.selStart).toDouble()
    if (beats < 0.25) { message = L("Выделите диапазон на таймлайне Arrangement", "Select a range on the Arrangement timeline"); return }
    val st = selectedTrack
    if (source == 1 && st == null) { message = L("Выберите дорожку или группу", "Select a track or group"); return }
    val reuse = !newTrack && st != null && !st.isGroup && st.type == 0
    busy = true
    scope.launch {
        val dst = if (reuse) st!! else (addTrack(0, -1) ?: run { busy = false; return@launch })
        if (!reuse) { dst.name = (if (source == 1 && st != null) st.name else "Master") + " (arr)"; dst.color = st?.color ?: dst.color; delay(200) }
        if (scene >= sceneCount) sceneCount = scene + 1
        Native.setArrExportStart(a.selStart.toDouble())
        val r = try { withContext(Dispatchers.Default) { Native.bounce2(source, if (source == 1) st!!.id else 0, -2, beats, 0.0, source == 1, dst.id, scene, false) } } catch (e: Throwable) { android.util.Log.e("TreeDAW", "arrBounce", e); -9 }
        if (r < 0) { message = if (r == -2) L("Отменено", "Cancelled") else L("Bounce не удался (код $r)", "Bounce failed (code $r)"); busy = false; return@launch }
        delay(150); refreshClips(); repeat(10) { if (dst.clips[scene].type != 1) { delay(100); refreshClips() } }
        dst.clips[scene].name = "Arr ${"%.0f".format(a.selStart)}–${"%.0f".format(a.selEnd)}"
        selTrack = dst.id; selScene = scene
        message = L("Готово: диапазон Arrangement в сцене ${scene + 1}", "Done: Arrangement range is in scene ${scene + 1}")
        busy = false
    }
}

@Composable
fun ArrBounceDialog(ui: UiState) {
    val st = ui.selectedTrack
    var source by remember { mutableIntStateOf(0) }
    var scene by remember { mutableIntStateOf(if (ui.selScene >= 0) ui.selScene else 0) }
    var newTrack by remember { mutableStateOf(true) }
    val a = ui.arr
    AlertDialog(onDismissRequest = { ui.dialog = null }, title = { Text("Bounce → Session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(L("Диапазон: ${"%.1f".format(a.selStart)}–${"%.1f".format(a.selEnd)} долей", "Range: ${"%.1f".format(a.selStart)}–${"%.1f".format(a.selEnd)} beats"), fontSize = 11.sp)
                Text(L("Источник", "Source"), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(source == 0, { source = 0 }, { Text("Master", fontSize = 11.sp) })
                    FilterChip(source == 1, { source = 1 }, { Text(if (st != null) (if (st.isGroup) "Group: ${st.name}" else "Track: ${st.name}") else L("Дорожка (выберите)", "Track (select)"), fontSize = 11.sp) }, enabled = st != null)
                }
                Text(L("Сцена назначения", "Target scene"), fontSize = 11.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (i in 0 until maxOf(ui.sceneCount, scene + 1)) FilterChip(scene == i, { scene = i }, { Text("${i + 1}", fontSize = 11.sp) })
                    if (ui.sceneCount < Native.MAX_SCENES) FilterChip(false, { scene = ui.sceneCount }, { Text("+", fontSize = 11.sp) })
                }
                Text(L("Куда класть", "Destination"), fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(newTrack, { newTrack = true }, { Text(L("Новая аудио-дорожка", "New audio track"), fontSize = 11.sp) })
                    FilterChip(!newTrack, { newTrack = false }, { Text(L("Выбранная аудио-дорожка (перезапись слота)", "Selected audio track (overwrite slot)"), fontSize = 11.sp) }, enabled = st != null && !st.isGroup && st.type == 0)
                }
            }
        },
        confirmButton = { TextButton({ ui.dialog = null; ui.arrBounceToSession(source, scene, newTrack) }) { Text(L("Рендер", "Render")) } },
        dismissButton = { TextButton({ ui.dialog = null }) { Text(L("Отмена", "Cancel")) } })
}
