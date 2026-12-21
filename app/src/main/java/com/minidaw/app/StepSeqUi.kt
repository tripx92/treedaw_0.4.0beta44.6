package com.minidaw.app
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Step Sequencer клип (в духе Live 13): линии-высоты со своим числом шагов, скоростью, направлением и свингом; у шага - velocity, смещение, длина, повтор (ratchet) и Chance. */
object Seq {
    const val MAX_LANES = 16; const val MAX_STEPS = 128; const val HDR = 8; const val CELL = 6
    const val LANE_ONLY = 255
    const val F_ON = 0; const val F_VEL = 1; const val F_OFF = 2; const val F_LEN = 3; const val F_REP = 4; const val F_CHANCE = 5
    const val L_PITCH = 0; const val L_STEPS = 1; const val L_DIR = 2; const val L_RATE = 3; const val L_SWING = 4; const val L_MUTE = 5; const val L_CLEAR = 6; const val L_ADD = 7; const val L_DEL = 8
    const val PACK = 1 + MAX_LANES * (HDR + MAX_STEPS * CELL)
    val RATES = listOf("1/4", "1/8", "1/8T", "1/16", "1/16T", "1/32")
    val DIRS = listOf("→", "←", "↔", "?")
    val SWINGS = listOf(0, 10, 20, 30, 40, 50)
    fun lane(d: FloatArray, li: Int) = 1 + li * (HDR + MAX_STEPS * CELL)
    fun cellAt(d: FloatArray, li: Int, st: Int, f: Int) = d[lane(d, li) + HDR + st * CELL + f]
    fun pack(li: Int, st: Int, fld: Int) = li or (st shl 5) or (fld shl 13)
    fun defaultCell(d: FloatArray, base: Int) { d[base] = 0f; d[base + 1] = 100f; d[base + 2] = 0f; d[base + 3] = 100f; d[base + 4] = 1f; d[base + 5] = 100f }
    /** Пустой упакованный массив со значениями по умолчанию (используется при загрузке сессии). */
    fun blank(): FloatArray { val d = FloatArray(PACK); for (li in 0 until MAX_LANES) { val b = lane(d, li); d[b] = 60f; d[b + 1] = 16f; d[b + 3] = 3f; for (s in 0 until MAX_STEPS) defaultCell(d, b + HDR + s * CELL) }; return d }
    val NN = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    fun name(n: Int): String = NN[((n % 12) + 12) % 12] + (n / 12 - 1)
}

/** Упакованный массив -> JSON (только линии и шаги, отличающиеся от значений по умолчанию). */
fun seqToJson(d: FloatArray): org.json.JSONObject {
    val o = org.json.JSONObject(); val lanes = org.json.JSONArray(); val n = d[0].toInt().coerceIn(0, Seq.MAX_LANES)
    for (li in 0 until n) {
        val b = Seq.lane(d, li); val lo = org.json.JSONObject()
        lo.put("p", d[b].toInt()).put("n", d[b + 1].toInt()).put("d", d[b + 2].toInt()).put("r", d[b + 3].toInt()).put("sw", d[b + 4].toInt()).put("m", d[b + 5].toInt())
        val cells = org.json.JSONArray(); val steps = d[b + 1].toInt().coerceIn(1, Seq.MAX_STEPS)
        for (s in 0 until Seq.MAX_STEPS) {
            val c = b + Seq.HDR + s * Seq.CELL
            val dflt = d[c] == 0f && d[c + 1] == 100f && d[c + 2] == 0f && d[c + 3] == 100f && d[c + 4] == 1f && d[c + 5] == 100f
            if (!dflt && (d[c] > 0.5f || s < steps)) cells.put(org.json.JSONArray().put(s).put(d[c].toInt()).put(d[c + 1].toInt()).put(d[c + 2].toInt()).put(d[c + 3].toInt()).put(d[c + 4].toInt()).put(d[c + 5].toInt()))
        }
        lo.put("c", cells); lanes.put(lo)
    }
    o.put("lanes", lanes); return o
}
fun seqFromJson(o: org.json.JSONObject): FloatArray {
    val d = Seq.blank(); val la = o.optJSONArray("lanes") ?: return d; val n = min(la.length(), Seq.MAX_LANES); d[0] = n.toFloat()
    for (li in 0 until n) {
        val lo = la.optJSONObject(li) ?: continue; val b = Seq.lane(d, li)
        d[b] = lo.optInt("p", 60).toFloat(); d[b + 1] = lo.optInt("n", 16).toFloat(); d[b + 2] = lo.optInt("d", 0).toFloat(); d[b + 3] = lo.optInt("r", 3).toFloat(); d[b + 4] = lo.optInt("sw", 0).toFloat(); d[b + 5] = lo.optInt("m", 0).toFloat()
        val ca = lo.optJSONArray("c") ?: continue
        for (k in 0 until ca.length()) { val q = ca.optJSONArray(k) ?: continue; val s = q.optInt(0); if (s < 0 || s >= Seq.MAX_STEPS) continue
            val c = b + Seq.HDR + s * Seq.CELL; for (f in 0 until Seq.CELL) d[c + f] = q.optInt(1 + f).toFloat() }
    }
    return d
}

fun UiState.newStepSeqClip(t: TrackUi, s: Int, bars: Int = 1) {
    hist.purge("c:${t.id}:$s:"); Native.seqPut(t.id, s, null, bars * 4f); t.clips[s].name = "Step ${s + 1}"
    scope.launch { delay(150); refreshClips(); noteRev++ }
}
fun UiState.seqToMidi(t: TrackUi, s: Int) { hist.purge("c:${t.id}:$s:"); Native.seqToNotes(t.id, s); scope.launch { delay(150); refreshClips(); noteRev++ } }
fun UiState.midiToSeq(t: TrackUi, s: Int) {
    hist.purge("c:${t.id}:$s:")
    if (!Native.seqFromNotes(t.id, s)) message = "Конвертация невозможна: клип не MIDI или уже Step Sequencer"
    scope.launch { delay(150); refreshClips(); noteRev++ }
}

private val SEQ_RATE_BEATS = floatArrayOf(1f, 0.5f, 1f / 3f, 0.25f, 1f / 6f, 0.125f)
private fun seqHash(a: UInt, b: UInt, c: UInt): UInt {
    var h = a * 2654435761u xor ((b + 0x9E3779B9u) * 2246822519u) xor ((c + 0x85EBCA6Bu) * 3266489917u)
    h = h xor (h shr 15); h *= 2246822519u; h = h xor (h shr 13); h *= 3266489917u; h = h xor (h shr 16); return h
}
/** Какой шаг линии играет сейчас: повторяет StepSeq.h (patternIndex), клип-время = позиция в клипе + startBeat. Возвращает -1, если клип не играет. */
internal fun seqCurrentStep(clipBeat: Float, rate: Int, steps: Int, dir: Int, lane: Int, trackId: Int): Int {
    val sb = SEQ_RATE_BEATS[rate.coerceIn(0, SEQ_RATE_BEATS.size - 1)]; val n = steps.coerceIn(1, Seq.MAX_STEPS)
    val k = floor(max(0f, clipBeat) / sb).toLong()
    return when (dir) {
        1 -> n - 1 - (k % n).toInt()
        2 -> if (n == 1) 0 else { val per = 2 * n - 2; val m = (k % per).toInt(); if (m < n) m else per - m }
        3 -> (seqHash(k.toUInt(), lane.toUInt(), 0x9E3779B1u * (trackId + 1).toUInt()) % n.toUInt()).toInt()
        else -> (k % n).toInt()
    }
}

private enum class SeqMode(val label: String) { Step("Step"), Vel("Velocity"), Off("Offset"), Len("Length"), Rep("Repeat"), Chance("Chance") }

@Composable
fun StepSeqEditor(ui: UiState, t: TrackUi, s: Int, modifier: Modifier = Modifier) {
    val clip = t.clips[s]
    var rev by remember { mutableIntStateOf(0) }
    val data = remember(t.id, s, ui.noteRev) { FloatArray(Seq.PACK).also { Native.seqGet(t.id, s, it) } }
    var mode by remember { mutableStateOf(SeqMode.Step) }
    val d = LocalDensity.current.density
    val playing = t.playing == s
    fun setCell(li: Int, st: Int, f: Int, v: Float) {
        data[Seq.lane(data, li) + Seq.HDR + st * Seq.CELL + f] = v; Native.seqSet(t.id, s, Seq.pack(li, st, f), v); rev++
    }
    fun setLane(li: Int, f: Int, v: Float) {
        val b = Seq.lane(data, li)
        when (f) { Seq.L_PITCH -> data[b] = v.coerceIn(0f, 127f); Seq.L_STEPS -> data[b + 1] = v.coerceIn(1f, 128f); Seq.L_DIR -> data[b + 2] = v; Seq.L_RATE -> data[b + 3] = v; Seq.L_SWING -> data[b + 4] = v; Seq.L_MUTE -> data[b + 5] = v
            Seq.L_CLEAR -> for (st in 0 until Seq.MAX_STEPS) Seq.defaultCell(data, b + Seq.HDR + st * Seq.CELL) }
        Native.seqSet(t.id, s, Seq.pack(li, Seq.LANE_ONLY, f), v); rev++
    }
    val nLanes = data[0].toInt().also { rev }   // чтение rev подписывает композицию на правки
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("STEP SEQUENCER", color = Pal.orange, fontSize = 11.sp)
            for (m in SeqMode.values()) Btn(m.label, mode == m, Modifier.width(66.dp).height(26.dp), Pal.orange) { mode = m }
            Btn("+ Lane", false, Modifier.width(56.dp).height(26.dp), Pal.green) {
                if (nLanes < Seq.MAX_LANES) { val last = if (nLanes > 0) data[Seq.lane(data, nLanes - 1)] else 34f; val p = (last + 2f).coerceAtMost(127f)
                    Native.seqSet(t.id, s, Seq.pack(0, Seq.LANE_ONLY, Seq.L_ADD), p); data[0] = (nLanes + 1).toFloat()
                    val b = Seq.lane(data, nLanes); data[b] = p; data[b + 1] = 16f; data[b + 2] = 0f; data[b + 3] = 3f; data[b + 4] = 0f; data[b + 5] = 0f
                    for (st in 0 until Seq.MAX_STEPS) Seq.defaultCell(data, b + Seq.HDR + st * Seq.CELL); rev++ }
            }
            Btn("→ MIDI", false, Modifier.width(60.dp).height(26.dp), Pal.blue) { ui.seqToMidi(t, s) }
            Text("клип ${"%.1f".format(clip.lenBeats)} долей · шаг в долях задаёт скорость линии", color = Pal.dim, fontSize = 9.sp)
        }
        for (li in 0 until nLanes) {
            val b = Seq.lane(data, li); val steps = data[b + 1].toInt().coerceIn(1, Seq.MAX_STEPS); val muted = data[b + 5] > 0.5f
            Row(Modifier.fillMaxWidth().height(60.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.width(212.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Btn("−", false, Modifier.width(22.dp).height(24.dp)) { setLane(li, Seq.L_PITCH, data[b] - 1f) }
                        Box(Modifier.width(40.dp).height(24.dp).background(Pal.field), contentAlignment = Alignment.Center) { Text(Seq.name(data[b].toInt()), color = Pal.text, fontSize = 11.sp) }
                        Btn("+", false, Modifier.width(22.dp).height(24.dp)) { setLane(li, Seq.L_PITCH, data[b] + 1f) }
                        Btn("M", muted, Modifier.width(24.dp).height(24.dp), Pal.yellow) { setLane(li, Seq.L_MUTE, if (muted) 0f else 1f) }
                        Btn("C", false, Modifier.width(24.dp).height(24.dp)) { setLane(li, Seq.L_CLEAR, 0f) }
                        Btn("✕", false, Modifier.width(24.dp).height(24.dp), Pal.red) {
                            Native.seqSet(t.id, s, Seq.pack(li, Seq.LANE_ONLY, Seq.L_DEL), 0f)
                            for (q in li until nLanes - 1) { val src = Seq.lane(data, q + 1); val dst = Seq.lane(data, q); System.arraycopy(data, src, data, dst, Seq.HDR + Seq.MAX_STEPS * Seq.CELL) }
                            val last = Seq.lane(data, nLanes - 1); data[last] = 60f; data[last + 1] = 16f; data[last + 2] = 0f; data[last + 3] = 3f; data[last + 4] = 0f; data[last + 5] = 0f
                            for (st in 0 until Seq.MAX_STEPS) Seq.defaultCell(data, last + Seq.HDR + st * Seq.CELL); data[0] = (nLanes - 1).toFloat(); rev++ }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Btn("−", false, Modifier.width(20.dp).height(24.dp)) { setLane(li, Seq.L_STEPS, steps - 1f) }
                        Box(Modifier.width(28.dp).height(24.dp).background(Pal.field), contentAlignment = Alignment.Center) { Text("$steps", color = Pal.text, fontSize = 10.sp) }
                        Btn("+", false, Modifier.width(20.dp).height(24.dp)) { setLane(li, Seq.L_STEPS, steps + 1f) }
                        Chooser(Seq.RATES, data[b + 3].toInt(), { setLane(li, Seq.L_RATE, it.toFloat()) }, Modifier.width(50.dp))
                        Chooser(Seq.DIRS, data[b + 2].toInt(), { setLane(li, Seq.L_DIR, it.toFloat()) }, Modifier.width(36.dp))
                        Chooser(Seq.SWINGS.map { "$it%" }, Seq.SWINGS.indexOfFirst { it >= data[b + 4].toInt() }.coerceAtLeast(0), { setLane(li, Seq.L_SWING, Seq.SWINGS[it].toFloat()) }, Modifier.width(48.dp))
                    }
                }
                val cw = 28f
                Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())) {
                    var paint by remember { mutableStateOf(1f) }
                    fun paintAt(x: Float, y: Float, h: Float, first: Boolean) {
                        val st = (x / (cw * d)).toInt(); if (st < 0 || st >= steps) return
                        val fy = (1f - (y / h)).coerceIn(0f, 1f)
                        when (mode) {
                            SeqMode.Step -> { if (first) paint = if (Seq.cellAt(data, li, st, Seq.F_ON) > 0.5f) 0f else 1f; if (Seq.cellAt(data, li, st, Seq.F_ON) != paint) setCell(li, st, Seq.F_ON, paint) }
                            SeqMode.Vel -> { setCell(li, st, Seq.F_VEL, (1f + fy * 126f).roundToInt().toFloat()); if (Seq.cellAt(data, li, st, Seq.F_ON) < 0.5f) setCell(li, st, Seq.F_ON, 1f) }
                            SeqMode.Off -> setCell(li, st, Seq.F_OFF, ((fy - 0.5f) * 100f).roundToInt().toFloat())
                            SeqMode.Len -> setCell(li, st, Seq.F_LEN, (5f + fy * 195f).roundToInt().toFloat())
                            SeqMode.Rep -> setCell(li, st, Seq.F_REP, (1f + fy * 7f).roundToInt().toFloat())
                            SeqMode.Chance -> setCell(li, st, Seq.F_CHANCE, (fy * 100f).roundToInt().toFloat())
                        }
                    }
                    Canvas(Modifier.width((steps * cw).dp).fillMaxHeight().background(Pal.panel)
                        .pointerInput(li, mode, steps) { detectTapGestures(onTap = { o -> paintAt(o.x, o.y, size.height.toFloat(), true) }) }
                        .pointerInput(li, mode, steps) { detectDragGestures(onDragStart = { o -> paintAt(o.x, o.y, size.height.toFloat(), true) }) { ch, _ -> ch.consume(); paintAt(ch.position.x, ch.position.y, size.height.toFloat(), false) } }) {
                        rev   // перерисовка после правок
                        ui.tick   // читаем здесь (в draw), чтобы 30 fps обновления перерисовывали только эту линию, а не всё дерево
                        val curStep = if (playing) seqCurrentStep(ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] * max(0.25f, clip.lenBeats) + clip.info[4], data[b + 3].toInt(), steps, data[b + 2].toInt(), li, t.id) else -1
                        val w = cw * d; val h = size.height; val col = Pal.orange
                        for (st in 0 until steps) {
                            val x = st * w; val on = Seq.cellAt(data, li, st, Seq.F_ON) > 0.5f
                            val beatStart = (st % 4 == 0); val grp = (st / 4) % 2 == 0
                            drawRect(if (grp) Color.White.copy(alpha = 0.05f) else Color.Transparent, Offset(x, 0f), Size(w, h))
                            drawRect(Pal.line, Offset(x, 0f), Size(w - 1f, h - 1f), style = androidx.compose.ui.graphics.drawscope.Stroke(if (beatStart) 1.6f else 0.6f))
                            val vel = Seq.cellAt(data, li, st, Seq.F_VEL); val off = Seq.cellAt(data, li, st, Seq.F_OFF); val len = Seq.cellAt(data, li, st, Seq.F_LEN)
                            val rep = Seq.cellAt(data, li, st, Seq.F_REP).toInt(); val chance = Seq.cellAt(data, li, st, Seq.F_CHANCE)
                            val c = if (muted) Pal.dim else col
                            when (mode) {
                                SeqMode.Step -> if (on) { drawRect(c.copy(alpha = 0.35f + 0.6f * vel / 127f), Offset(x + 2f, 2f), Size(w - 5f, h - 5f))
                                    if (rep > 1) for (r in 1 until rep) drawRect(Color.Black.copy(alpha = 0.5f), Offset(x + 2f + (w - 5f) * r / rep - 1f, 2f), Size(2f, h - 5f))
                                    if (chance < 100f) drawRect(Color.Black.copy(alpha = 0.55f), Offset(x + 2f, 2f), Size(w - 5f, (h - 5f) * (1f - chance / 100f))) }
                                SeqMode.Vel -> if (on) drawRect(c, Offset(x + 3f, h - 2f - (h - 4f) * vel / 127f), Size(w - 7f, (h - 4f) * vel / 127f))
                                SeqMode.Off -> { drawLine(Pal.dim, Offset(x, h / 2), Offset(x + w, h / 2), 1f); if (on) drawRect(c, Offset(x + 3f, if (off >= 0) h / 2 - (h / 2 - 2f) * off / 50f else h / 2), Size(w - 7f, (h / 2 - 2f) * abs(off) / 50f + 2f)) }
                                SeqMode.Len -> if (on) drawRect(c, Offset(x + 3f, h - 2f - (h - 4f) * len / 200f), Size(w - 7f, (h - 4f) * len / 200f))
                                SeqMode.Rep -> if (on) drawRect(c, Offset(x + 3f, h - 2f - (h - 4f) * rep / 8f), Size(w - 7f, (h - 4f) * rep / 8f))
                                SeqMode.Chance -> if (on) drawRect(c, Offset(x + 3f, h - 2f - (h - 4f) * chance / 100f), Size(w - 7f, (h - 4f) * chance / 100f))
                            }
                        }
                        if (curStep >= 0) { drawRect(Color.White.copy(alpha = 0.22f), Offset(curStep * w, 0f), Size(w, h)); drawRect(Color.White, Offset(curStep * w, 0f), Size(w, 3f)) }
                    }
                }
            }
        }
        if (nLanes == 0) Text("Нет линий: нажмите + Lane", color = Pal.dim, fontSize = 11.sp)
    }
}
