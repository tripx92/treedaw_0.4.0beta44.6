package com.minidaw.app

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

/**
 * Панель анализаторов. Модули (идеи по мотивам обзора MiniMeters, код собственный):
 * Spectrum (L+R / L / R / M / S, наклон, пик-холд, самая громкая частота с нотой, целевая кривая из снимка или файла),
 * Spectrogram, Waveform (цвет по трём полосам), Loudness (LUFS M/S/I, LRA, PLR, True Peak, пики и RMS L/R),
 * Stereometer (Scaled / Linear / Lissajous, цвет по полосам, корреляция, баланс, ширина), Oscilloscope (подстройка под тон), VU.
 * Раскладки: BAR (полоса 66 dp), ONE (один модуль с настройками), QUAD (4 модуля).
 */
object HudMod { const val SPECTRUM = 0; const val SPECTROGRAM = 1; const val WAVE = 2; const val LOUD = 3; const val STEREO = 4; const val SCOPE = 5; const val VU = 6
    val names = listOf("SPECTRUM", "SPECTROGRAM", "WAVEFORM", "LOUDNESS", "STEREO", "SCOPE", "VU")
    val bar = intArrayOf(SPECTROGRAM, WAVE, LOUD, STEREO, VU, SCOPE, SPECTRUM)
    val barWeights = floatArrayOf(1.1f, 1.6f, 0.95f, 0.85f, 0.95f, 1.15f, 2.8f)
    val quad = intArrayOf(SPECTRUM, WAVE, STEREO, LOUD) }

/** Состояние телеметрии: все измерения считает C++ (Meters.h), здесь только опрос и настройки. */
class HudState {
    val NB = 256
    val spec = FloatArray(4 * NB + 5)          // 3*NB: текущая / пик / цель, затем 5 служебных, затем кривая Side для режима M+S
    val stats = FloatArray(16)
    val SC = 512; val scopeBuf = FloatArray(2 * SC); val scopeInfo = FloatArray(2)
    val VN = 1024; val vx = FloatArray(VN); val vy = FloatArray(VN); val vb = FloatArray(VN)
    val SG_COLS = 128; val SG_ROWS = 64
    val sg = Array(SG_COLS) { FloatArray(SG_ROWS) }; private var sgPos = 0
    val WMAX = 2048; val wave = FloatArray(WMAX * 5); val waveS = FloatArray(WMAX * 2); var waveN = 0
    private val _waveMode = mutableIntStateOf(0)   // 0 3-Band Color, 1 Mid / Side
    var waveMode: Int get() = _waveMode.intValue; set(v) { _waveMode.intValue = v; putI("waveMode", v) }
    var peakText by mutableStateOf("-- Hz")
    var vuDb by mutableFloatStateOf(-60f)
    // кэш объектов рисования: ни Path, ни палитра не создаются заново на каждый кадр
    private val paths = Array(8) { Path() }
    fun pth(i: Int): Path { val p = paths[i]; p.reset(); return p }
    val sgLut = Array(32) { Color.Black }; var sgLutPal = -1
    // настройки (в интерфейсе)
    // основные настройки сохраняются в SharedPreferences("treedaw_hud") сразу при изменении и восстанавливаются в init(ctx)
    private var prefs: android.content.SharedPreferences? = null
    private fun putI(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }
    private val _layout = mutableIntStateOf(0); private val _sel = mutableIntStateOf(HudMod.SPECTRUM)
    private val _specChannel = mutableIntStateOf(0); private val _slopeIdx = mutableIntStateOf(2)
    private val _vecMode = mutableIntStateOf(0); private val _scopeTrack = mutableStateOf(true); private val _scopePeriods = mutableIntStateOf(1)
    private val _waveSpeed = mutableIntStateOf(1)
    var layout: Int get() = _layout.intValue; set(v) { _layout.intValue = v; putI("layout", v) }          // 0 BAR, 1 ONE, 2 QUAD, 3 TUNNEL
    var sel: Int get() = _sel.intValue; set(v) { _sel.intValue = v; putI("sel", v) }
    var specChannel: Int get() = _specChannel.intValue; set(v) { _specChannel.intValue = v; putI("specChannel", v) }
    var slopeIdx: Int get() = _slopeIdx.intValue; set(v) { _slopeIdx.intValue = v; putI("slopeIdx", v) }
    var vecMode: Int get() = _vecMode.intValue; set(v) { _vecMode.intValue = v; putI("vecMode", v) }
    var scopeTrack: Boolean get() = _scopeTrack.value; set(v) { _scopeTrack.value = v; putI("scopeTrack", if (v) 1 else 0) }
    var scopePeriods: Int get() = _scopePeriods.intValue; set(v) { _scopePeriods.intValue = v; putI("scopePeriods", v) }
    // осциллограф: источник (-1 = Master, иначе id дорожки), автоследование за выбранной дорожкой; размер FFT спектра (0..3 = 1K..8K)
    private val _scopeSrc = mutableIntStateOf(-1); private val _followSel = mutableStateOf(false); private val _fftIdx = mutableIntStateOf(1)
    var scopeSrc: Int get() = _scopeSrc.intValue; set(v) { _scopeSrc.intValue = v; putI("scopeSrc", v) }
    var followSel: Boolean get() = _followSel.value; set(v) { _followSel.value = v; putI("followSel", if (v) 1 else 0) }
    var fftIdx: Int get() = _fftIdx.intValue; set(v) { _fftIdx.intValue = v.coerceIn(0, 3); putI("fftIdx", v.coerceIn(0, 3)) }
    var selId = -1; private var appliedSrc = -99; private var appliedFft = -99
    var waveSpeed: Int get() = _waveSpeed.intValue; set(v) { _waveSpeed.intValue = v; putI("waveSpeed", v) }
    // расширенные настройки TEL (сохраняются в тех же SharedPreferences)
    private val _smooth = mutableIntStateOf(1); private val _range = mutableIntStateOf(1); private val _fill = mutableStateOf(true)
    private val _sgPal = mutableIntStateOf(1); private val _sgFloor = mutableIntStateOf(0); private val _decay = mutableIntStateOf(2); private val _lufsTgt = mutableIntStateOf(0)
    private val _vecZoom = mutableIntStateOf(0); private val _vecSize = mutableIntStateOf(1); private val _scopeGain = mutableIntStateOf(0); private val _vuRef = mutableIntStateOf(0); private val _tunMode = mutableIntStateOf(0); private val _tunSpeed = mutableIntStateOf(1)
    var vecZoom: Int get() = _vecZoom.intValue; set(v) { _vecZoom.intValue = v; putI("vecZoom", v) }
    var vecSize: Int get() = _vecSize.intValue; set(v) { _vecSize.intValue = v; putI("vecSize", v) }
    var scopeGain: Int get() = _scopeGain.intValue; set(v) { _scopeGain.intValue = v; putI("scopeGain", v) }
    var vuRef: Int get() = _vuRef.intValue; set(v) { _vuRef.intValue = v; putI("vuRef", v) }
    var tunMode: Int get() = _tunMode.intValue; set(v) { _tunMode.intValue = v; putI("tunMode", v) }
    var tunSpeed: Int get() = _tunSpeed.intValue; set(v) { _tunSpeed.intValue = v; putI("tunSpeed", v) }
    val ptBuckets = Array(3) { ArrayList<Offset>(1024) }
    var smooth: Int get() = _smooth.intValue; set(v) { _smooth.intValue = v; putI("smooth", v) }          // 0 Fast, 1 Medium, 2 Slow
    var range: Int get() = _range.intValue; set(v) { _range.intValue = v; putI("range", v) }              // 0 60 dB, 1 90 dB, 2 120 dB
    var fill: Boolean get() = _fill.value; set(v) { _fill.value = v; putI("fill", if (v) 1 else 0) }
    var sgPal: Int get() = _sgPal.intValue; set(v) { _sgPal.intValue = v; putI("sgPal", v) }              // 0 Thermal, 1 Cyan/HUD, 2 Greyscale
    var sgFloor: Int get() = _sgFloor.intValue; set(v) { _sgFloor.intValue = v; putI("sgFloor", v) }      // 0 -90, 1 -70, 2 -50 dB
    var decay: Int get() = _decay.intValue; set(v) { _decay.intValue = v; putI("decay", v) }              // 0 Short, 1 Medium, 2 Long
    var lufsTgt: Int get() = _lufsTgt.intValue; set(v) { _lufsTgt.intValue = v; putI("lufsTgt", v) }      // 0 -14, 1 -9, 2 -23 LUFS
    var full by mutableStateOf(false)   // полноэкранный режим TEL (двойной тап по визуализатору)
    var freeze by mutableStateOf(false); var advOpen by mutableStateOf(false)
    var touchHz by mutableFloatStateOf(0f); var touchDb by mutableFloatStateOf(0f)                        // тап по спектру: частота и уровень в точке
    val rangeDb = intArrayOf(60, 90, 120); val sgFloorDb = intArrayOf(-90, -70, -50); val decayPts = intArrayOf(256, 512, 1024); val lufsTargets = floatArrayOf(-14f, -9f, -23f)
    val atk = floatArrayOf(0.85f, 0.6f, 0.3f); val rel = floatArrayOf(0.4f, 0.12f, 0.035f)
    fun init(ctx: android.content.Context) {
        val p = ctx.getSharedPreferences("treedaw_hud", android.content.Context.MODE_PRIVATE)
        _layout.intValue = p.getInt("layout", 0).coerceIn(0, 3); _sel.intValue = p.getInt("sel", HudMod.SPECTRUM).coerceIn(0, 6)
        _specChannel.intValue = p.getInt("specChannel", 0).coerceIn(0, 5); _slopeIdx.intValue = p.getInt("slopeIdx", 2).coerceIn(0, 3)
        _vecMode.intValue = p.getInt("vecMode", 0).coerceIn(0, 2); _scopeTrack.value = p.getInt("scopeTrack", 1) != 0; _scopePeriods.intValue = p.getInt("scopePeriods", 1).coerceIn(0, 2)
        _waveSpeed.intValue = p.getInt("waveSpeed", 1).coerceIn(0, 2); _waveMode.intValue = p.getInt("waveMode", 0).coerceIn(0, 1)
        _smooth.intValue = p.getInt("smooth", 1).coerceIn(0, 2); _range.intValue = p.getInt("range", 1).coerceIn(0, 2); _fill.value = p.getInt("fill", 1) != 0
        _sgPal.intValue = p.getInt("sgPal", 1).coerceIn(0, 2); _sgFloor.intValue = p.getInt("sgFloor", 0).coerceIn(0, 2); _decay.intValue = p.getInt("decay", 2).coerceIn(0, 2); _lufsTgt.intValue = p.getInt("lufsTgt", 0).coerceIn(0, 2)
        _scopeSrc.intValue = p.getInt("scopeSrc", -1); _followSel.value = p.getInt("followSel", 0) != 0; _fftIdx.intValue = p.getInt("fftIdx", 1).coerceIn(0, 3)
        _vecZoom.intValue = p.getInt("vecZoom", 0).coerceIn(0, 2); _vecSize.intValue = p.getInt("vecSize", 1).coerceIn(0, 2); _scopeGain.intValue = p.getInt("scopeGain", 0).coerceIn(0, 2); _vuRef.intValue = p.getInt("vuRef", 0).coerceIn(0, 2); _tunMode.intValue = p.getInt("tunMode", 0).coerceIn(0, 2); _tunSpeed.intValue = p.getInt("tunSpeed", 1).coerceIn(0, 2)
        prefs = p
    }
    var recMode by mutableIntStateOf(0); var hasTarget by mutableStateOf(false)
    private var clearPeaks = false; private var frame = 0
    val slopes = floatArrayOf(0f, 3f, 4.5f, 6f); val waveCols = intArrayOf(512, 1024, 2048); val periodsList = floatArrayOf(1f, 2f, 4f)
    private val noteNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun clearPeakHold() { clearPeaks = true }
    fun setRec(mode: Int) { recMode = mode; Native.metersCapture(when (mode) { 1 -> 10; 2 -> 60; else -> 0 }, 48000) }

    fun update() {
        val src = if (followSel && selId >= 0) selId else if (followSel) -1 else scopeSrc
        if (src != appliedSrc) { appliedSrc = src; Native.scopeSource(src) }
        if (fftIdx != appliedFft) { appliedFft = fftIdx; Native.metersFftSize(1024 shl fftIdx) }
        Native.metersCfg(specChannel, slopes[slopeIdx], atk[smooth], rel[smooth], 0.4f)
        Native.metersStats(stats)
        val db = 0.5f * (stats[6] + stats[7]); vuDb = if (db > vuDb) db else max(db, vuDb - 1.5f)
        val needSpec = layout == 3 || full || layout != 1 || sel == HudMod.SPECTRUM || sel == HudMod.SPECTROGRAM
        if (needSpec && !freeze) { Native.metersSpectrum(spec, clearPeaks); clearPeaks = false; if (frame % 6 == 0) specText(); pushSg() }
        if (layout == 0 || (layout == 1 && sel == HudMod.SCOPE) || layout == 2 || (full && layout == 0)) Native.metersScope(scopeBuf, SC, 1024, periodsList[scopePeriods], scopeTrack, scopeInfo)
        if (layout == 0 || (layout == 1 && sel == HudMod.STEREO) || layout == 2) Native.metersVector(vx, vy, vb, VN, vecMode)
        waveN = Native.metersWave(wave, waveCols[waveSpeed]); if (waveMode == 1) Native.metersWaveSide(waveS, waveCols[waveSpeed])
        frame++
    }
    fun noteOf(hz: Float): String { val midi = 69.0 + 12.0 * ln(hz / 440.0) / ln(2.0); val n = midi.roundToInt(); val c = ((midi - n) * 100).roundToInt()
        return String.format("%s%d %+dc", noteNames[((n % 12) + 12) % 12], n / 12 - 1, c) }
    private fun specText() {
        val hz = spec[3 * NB]; val d = spec[3 * NB + 1]
        peakText = if (hz < 20f) "-- Hz" else String.format("%.1f dB | %.1f Hz | %s", d, hz, noteOf(hz))
    }
    private fun pushSg() {
        val col = sg[sgPos]; sgPos = (sgPos + 1) % SG_COLS; val per = NB / SG_ROWS
        for (r in 0 until SG_ROWS) { var mx = -120f; for (k in 0 until per) mx = max(mx, spec[r * per + k]); col[r] = ((mx - sgFloorDb[sgFloor]) / (10f - sgFloorDb[sgFloor])).coerceIn(0f, 1f) }
    }
    fun sgColumn(i: Int): FloatArray = sg[(sgPos + i) % SG_COLS]
}

private fun fmtL(v: Float) = if (v <= -100f) "-inf" else String.format("%.1f", v)

@Composable
fun HudPanel(ui: UiState) {
    if (!ui.hudOpen) return
    val h = ui.hud   // без ui.tick: перерисовку делают сами холсты (Canvas) и подписи в TickScope, дерево UI не пересобирается
    when (h.layout) {
        0 -> Row(Modifier.fillMaxWidth().height(66.dp).background(if (Pal.live) Color(0xFF2B2E33) else Color.Black), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            for (i in HudMod.bar.indices) { val m = HudMod.bar[i]
                HudModule(ui, m, false, Modifier.weight(HudMod.barWeights[i]).fillMaxHeight().pointerInput(m) {
                    detectTapGestures(
                        onTap = { h.sel = m; h.layout = 1 },
                        onDoubleTap = { h.sel = m; h.layout = 2 }
                    )
                }) }
        }
        1 -> Column(Modifier.fillMaxWidth().height(190.dp).background(if (Pal.live) Color(0xFF2B2E33) else Color.Black)) {
            HudHeader(ui); HudSettings(ui)
            HudModule(ui, h.sel, true, Modifier.fillMaxWidth().weight(1f))
        }
        3 -> Column(Modifier.fillMaxWidth().height(190.dp).background(if (Pal.live) Color(0xFF2B2E33) else Color.Black)) {
            HudHeader(ui); HudSettings(ui)
            TunnelView(ui, Modifier.fillMaxWidth().weight(1f).clipToBounds().pointerInput(Unit) { detectTapGestures(onDoubleTap = { h.full = true }) })
        }
        else -> Column(Modifier.fillMaxWidth().height(230.dp).background(if (Pal.live) Color(0xFF2B2E33) else Color.Black)) {
            HudHeader(ui)
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                HudModule(ui, HudMod.quad[0], true, Modifier.weight(1f).fillMaxHeight()); HudModule(ui, HudMod.quad[1], true, Modifier.weight(1f).fillMaxHeight()) }
            Spacer(Modifier.height(1.dp))
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                HudModule(ui, HudMod.quad[2], true, Modifier.weight(1f).fillMaxHeight()); HudModule(ui, HudMod.quad[3], true, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** Верхняя строка: раскладка, выбор модуля, запись последних секунд в WAV. */
@Composable
private fun HudHeader(ui: UiState) {
    val h = ui.hud
    Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Chooser(listOf("BAR", "ONE", "QUAD", "TUNNEL"), h.layout, { h.layout = it }, Modifier.weight(1.2f).fillMaxHeight(), Pal.btn)
        if (h.layout == 1) Chooser(listOf("SPEC", "SGRAM", "WAVE", "LOUD", "STEREO", "SCOPE", "VU"), h.sel, { h.sel = it }, Modifier.weight(4f).fillMaxHeight(), Pal.btn)
        else Spacer(Modifier.weight(4f))
        Chooser(listOf("REC off", "REC 10s", "REC 60s"), h.recMode, { h.setRec(it) }, Modifier.weight(2.2f).fillMaxHeight(), Pal.btn)
        Btn("SAVE WAV", false, Modifier.weight(1.3f).fillMaxHeight()) {
            if (h.recMode == 0) ui.message = "Turn REC on first, then SAVE WAV keeps the last seconds"
            else {
                val dir = ui.ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: ui.ctx.filesDir
                val f = java.io.File(dir, "TreeDAW_capture_" + System.currentTimeMillis() / 1000 + ".wav")
                val n = Native.metersSave(f.absolutePath, if (h.recMode == 1) 10f else 60f)
                ui.message = if (n > 0) "Saved " + String.format("%.1f", n / 48000f) + " s: " + f.absolutePath else "Nothing captured yet"
            }
        }
    }
}

/** Вторая строка в режиме ONE: настройки выбранного модуля. */
@Composable
private fun HudSettings(ui: UiState) {
    val h = ui.hud
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) ui.scope.launch {
            val d = withContext(Dispatchers.IO) { AudioDecoder.decode(ui.ctx, uri, 120) }
            if (d == null || d.frames < 8192) { ui.message = "Cannot use this file as a reference"; return@launch }
            val mono = withContext(Dispatchers.Default) { FloatArray(d.frames) { i -> var s = 0f; for (c in 0 until d.channels) s += d.data[i * d.channels + c]; s / d.channels } }
            val ok = withContext(Dispatchers.Default) { Native.metersTargetPcm(mono, mono.size, d.rate.toFloat()) }
            h.hasTarget = ok; ui.message = if (ok) "Reference curve: " + d.name else "Reference too short"
        }
    }
    if (h.advOpen && h.sel == HudMod.SPECTRUM) Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Chooser(listOf("Fast", "Medium", "Slow"), h.smooth, { h.smooth = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
        Chooser(listOf("60 dB", "90 dB", "120 dB"), h.range, { h.range = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
        Btn(if (h.fill) "Fill on" else "Fill off", h.fill, Modifier.weight(2f).fillMaxHeight()) { h.fill = !h.fill }
        Chooser(listOf("1K", "2K", "4K", "8K"), h.fftIdx, { h.fftIdx = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
    }
    Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (h.layout == 3) {
            Chooser(listOf("Wormhole", "Vortex", "Hyperspace"), h.tunMode, { h.tunMode = it }, Modifier.weight(4f).fillMaxHeight(), Pal.btn)
            Chooser(listOf("Slow", "Normal", "Fast"), h.tunSpeed, { h.tunSpeed = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
            Chooser(listOf("L+R", "M+S", "Bass"), h.specChannel, { h.specChannel = it }, Modifier.weight(2.5f).fillMaxHeight(), Pal.btn)
        } else when (h.sel) {
            HudMod.SPECTRUM -> {
                Chooser(listOf("L+R", "L", "R", "M", "S", "M+S"), h.specChannel, { h.specChannel = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
                Chooser(listOf("0", "3", "4.5", "6 dB/oct"), h.slopeIdx, { h.slopeIdx = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
                Btn("PEAK x", false, Modifier.weight(1f).fillMaxHeight()) { h.clearPeakHold() }
                Btn("REF snap", h.hasTarget, Modifier.weight(1.3f).fillMaxHeight()) { h.hasTarget = Native.metersTargetFromAverage(); if (!h.hasTarget) ui.message = "Play something for a few seconds first" }
                Btn("REF file", false, Modifier.weight(1.3f).fillMaxHeight()) { pick.launch(arrayOf("audio/*")) }
                Btn("REF x", false, Modifier.weight(1f).fillMaxHeight()) { Native.metersTargetClear(); h.hasTarget = false }
                Btn("AVG x", false, Modifier.weight(1f).fillMaxHeight()) { Native.metersResetAverage() }
                Btn("❄", h.freeze, Modifier.weight(0.8f).fillMaxHeight(), Pal.blue) { h.freeze = !h.freeze }
                Btn("⚙", h.advOpen, Modifier.weight(0.8f).fillMaxHeight(), Pal.orange) { h.advOpen = !h.advOpen }
            }
            HudMod.WAVE -> { Text("History", color = HPal.dim, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp))
                Chooser(listOf("5 s", "10 s", "20 s"), h.waveSpeed, { h.waveSpeed = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
                Chooser(listOf("3-Band Color", "Mid / Side"), h.waveMode, { h.waveMode = it }, Modifier.weight(4f).fillMaxHeight(), Pal.btn); Spacer(Modifier.weight(2f)) }
            HudMod.STEREO -> { Chooser(listOf("Scaled", "Linear", "Lissajous"), h.vecMode, { h.vecMode = it }, Modifier.weight(3.5f).fillMaxHeight(), Pal.btn); Chooser(listOf("Short", "Med", "Long"), h.decay, { h.decay = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn); Chooser(listOf("1x", "2x", "4x"), h.vecZoom, { h.vecZoom = it }, Modifier.weight(2f).fillMaxHeight(), Pal.btn); Chooser(listOf("1px", "2px", "3px"), h.vecSize, { h.vecSize = it }, Modifier.weight(2f).fillMaxHeight(), Pal.btn) }
            HudMod.SCOPE -> { Btn("PITCH TRACK", h.scopeTrack, Modifier.weight(2f).fillMaxHeight()) { h.scopeTrack = !h.scopeTrack }
                Chooser(listOf("1 per", "2 per", "4 per"), h.scopePeriods, { h.scopePeriods = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn)
                val names = listOf("MST") + ui.tracks.map { it.name }; val cur = if (h.scopeSrc < 0) 0 else (ui.tracks.indexOfFirst { it.id == h.scopeSrc } + 1).coerceAtLeast(0)
                Chooser(names, cur, { i -> h.scopeSrc = if (i == 0) -1 else ui.tracks[i - 1].id; h.followSel = false }, Modifier.weight(3.5f).fillMaxHeight(), Pal.btn)
                Chooser(listOf("1x", "2x", "4x"), h.scopeGain, { h.scopeGain = it }, Modifier.weight(2f).fillMaxHeight(), Pal.btn); Btn("Follow", h.followSel, Modifier.weight(2f).fillMaxHeight(), Pal.blue) { h.followSel = !h.followSel } }
            HudMod.LOUD -> { Btn("RESET", false, Modifier.weight(1.5f).fillMaxHeight()) { Native.analyzerReset() }; Chooser(listOf("-14 LUFS Streaming", "-9 LUFS Club", "-23 LUFS Broadcast"), h.lufsTgt, { h.lufsTgt = it }, Modifier.weight(6f).fillMaxHeight(), Pal.btn); Spacer(Modifier.weight(1f)) }
            HudMod.SPECTROGRAM -> { Chooser(listOf("Thermal", "Cyan / HUD", "Greyscale"), h.sgPal, { h.sgPal = it }, Modifier.weight(3.5f).fillMaxHeight(), Pal.btn); Chooser(listOf("Floor -90", "Floor -70", "Floor -50"), h.sgFloor, { h.sgFloor = it }, Modifier.weight(3.5f).fillMaxHeight(), Pal.btn); Chooser(listOf("1K", "2K", "4K", "8K"), h.fftIdx, { h.fftIdx = it }, Modifier.weight(3f).fillMaxHeight(), Pal.btn) }
            HudMod.VU -> { Text("0 VU =", color = HPal.dim, fontSize = 10.sp, modifier = Modifier.padding(start = 4.dp)); Chooser(listOf("-18 dBFS", "-14 dBFS", "-12 dBFS"), h.vuRef, { h.vuRef = it }, Modifier.weight(5f).fillMaxHeight(), Pal.btn); Spacer(Modifier.weight(3f)) }
            else -> Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun HudModule(ui: UiState, m: Int, detail: Boolean, modifier: Modifier) {
    val h = ui.hud
    Box(modifier.clipToBounds().background(Color(0xFF050505)).then(if (detail && !h.full) Modifier.pointerInput(m) { detectTapGestures(onDoubleTap = { h.full = true }) } else Modifier)) {
        if (m == HudMod.LOUD) { TickScope(ui) { LoudView(ui, h, detail) }; return@Box }
        Canvas(Modifier.fillMaxSize().then(if (m == HudMod.SPECTRUM) Modifier.pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { h.full = !h.full }, onTap = { p ->
                if (h.touchHz > 0f && abs(ln(h.touchHz / 20.0) / ln(1000.0) * size.width - p.x) < 14f) { h.touchHz = 0f }
                else { val hz = (20.0 * 1000.0.pow(p.x / size.width.toDouble())).toFloat(); h.touchHz = hz
                    val bi = ((ln(hz / 20.0) / ln(1000.0)) * h.NB).toInt().coerceIn(0, h.NB - 1); h.touchDb = h.spec[bi]; h.peakText = String.format("%.1f dB | %.1f Hz | %s", h.touchDb, hz, h.noteOf(hz)) }
            })
        } else Modifier)) { ui.tick
            when (m) {
                HudMod.SPECTRUM -> drawSpectrum(h, detail)
                HudMod.SPECTROGRAM -> drawSpectrogram(h)
                HudMod.WAVE -> drawWave(h, detail)
                HudMod.STEREO -> drawStereo(h, detail)
                HudMod.SCOPE -> drawScope(h)
                HudMod.VU -> drawVu(h)
            }
        }
        TickScope(ui) {
        if (m == HudMod.SPECTRUM) Text(h.peakText, color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp))
        if (m == HudMod.SCOPE && detail) Text(if (h.scopeInfo[0] > 0f) String.format("%.1f Hz  %s   %.1f ms", h.scopeInfo[0], h.noteOf(h.scopeInfo[0]), h.scopeInfo[1] * 1000f) else String.format("no pitch   %.1f ms", h.scopeInfo[1] * 1000f),
            color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp))
        if (m == HudMod.STEREO && detail) Text(String.format("corr %+.2f   bal %+.0f%%   width %.0f%%", h.stats[8], h.stats[9] * 100f, h.stats[10] * 100f), color = Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).padding(start = 4.dp))
        if (detail) Text(HudMod.names[m], color = HPal.dim, fontSize = 9.sp, modifier = Modifier.align(Alignment.BottomStart).padding(start = 3.dp))
        }
    }
}

/** Граница рекомпозиции: читает ui.tick только здесь, поэтому каждые 33 мс пересобираются лишь подписи, а не весь HUD / микшер / сетка клипов. */
@Composable
private fun BoxScope.TickScope(ui: UiState, content: @Composable BoxScope.() -> Unit) { ui.tick; content() }

/** Громкость: в полосе — пик-метры и число momentary; в детальном виде — все показания. */
@Composable
private fun BoxScope.LoudView(ui: UiState, h: HudState, detail: Boolean) {
    val s = h.stats
    Canvas(Modifier.fillMaxSize()) { ui.tick; drawLevels(s, detail) }
    if (!detail) {
        Text(fmtL(s[0]) + " LUFS", color = if (s[3] > -1f || s[2] > h.lufsTargets[h.lufsTgt] + 1f) HPal.red else Color.White, fontSize = 11.sp, modifier = Modifier.align(Alignment.Center).background(Color(0xFF14161B), androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
    } else {
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) {
            Text("M  " + fmtL(s[0]) + " LUFS", color = Color.White, fontSize = 12.sp)
            Text("S  " + fmtL(s[1]) + " LUFS", color = Color.White, fontSize = 12.sp)
            Text("I  " + fmtL(s[2]) + " LUFS", color = if (s[2] > h.lufsTargets[h.lufsTgt] + 1f) HPal.red else if (s[2] > h.lufsTargets[h.lufsTgt] - 1f) HPal.green else HPal.orange, fontSize = 12.sp)
            Text("Target " + fmtL(h.lufsTargets[h.lufsTgt]) + " LUFS   Δ " + String.format("%+.1f", s[2] - h.lufsTargets[h.lufsTgt]), color = HPal.dim, fontSize = 10.sp)
            Text("LRA " + String.format("%.1f", s[11]) + " LU", color = Color.White, fontSize = 11.sp)
            Text("PLR " + String.format("%.1f", s[12]) + " dB", color = Color.White, fontSize = 11.sp)
            Text("TP  " + fmtL(s[3]) + " dBTP", color = if (s[3] > -1f) HPal.red else Color.White, fontSize = 11.sp)
            Text("Crest " + String.format("%.1f", s[13]) + " dB", color = HPal.dim, fontSize = 10.sp)
        }
    }
}

private fun dbPos(db: Float) = ((db + 60f) / 60f).coerceIn(0f, 1f)

private fun DrawScope.drawLevels(s: FloatArray, detail: Boolean) {
    val w = size.width; val ht = size.height; val bw = if (detail) 14f else w * 0.16f
    // слева направо: пик L, пик R, RMS L, RMS R
    val vals = floatArrayOf(s[4], s[5], s[6], s[7]); val holds = floatArrayOf(s[14], s[15], s[14], s[15])
    val count = if (detail) 4 else 2
    for (c in 0 until count) {
        val p = dbPos(vals[c]); val x = w * 0.05f + c * (bw + 2f) + (if (c >= 2) 6f else 0f)
        drawRect(Color(0xFF1A1A1A), Offset(x, 0f), Size(bw, ht))
        val col = if (c >= 2) HPal.blue else if (p > 0.97f) HPal.red else if (p > 0.85f) HPal.yellow else HPal.green
        drawRect(col, Offset(x, ht * (1f - p)), Size(bw, ht * p))
        if (c < 2) { val hp = dbPos(holds[c]); drawLine(Color.White, Offset(x, ht * (1f - hp)), Offset(x + bw, ht * (1f - hp)), 1.5f) }
    }
    val sx = w * 0.05f + count * (bw + 2f) + 8f
    for (db in intArrayOf(0, -6, -12, -24, -36, -48)) { val y = ht * (1f - dbPos(db.toFloat())); drawLine(HPal.dim, Offset(sx, y), Offset(sx + 5f, y), 1f) }
}

private val labelPaint = android.graphics.Paint().apply { isAntiAlias = true }
private val SIDE_COLOR = Color(0xFFB07CFF)
/** Подпись на канве: align 0 слева, 1 по центру, 2 справа от x. */
private fun DrawScope.label(text: String, x: Float, y: Float, color: Color, align: Int = 0) {
    labelPaint.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
    labelPaint.textSize = 9.sp.toPx(); labelPaint.textAlign = when (align) { 1 -> android.graphics.Paint.Align.CENTER; 2 -> android.graphics.Paint.Align.RIGHT; else -> android.graphics.Paint.Align.LEFT }
    drawContext.canvas.nativeCanvas.drawText(text, x, y, labelPaint)
}

private fun DrawScope.drawSpectrum(h: HudState, detail: Boolean) {
    val w = size.width; val ht = size.height; val n = h.NB; val s = h.spec
    val span = h.rangeDb[h.range].toFloat()
    fun yOf(db: Float) = ht * (1f - ((db + span - 10f) / span).coerceIn(0f, 1f))
    val dbMarks = (if (span <= 60f) intArrayOf(0, -12, -24, -36, -48) else if (span <= 90f) intArrayOf(0, -12, -24, -36, -48, -60) else intArrayOf(0, -20, -40, -60, -80, -100)).filter { it >= 10 - span }.toIntArray()
    for (db in dbMarks) drawLine(HPal.line.copy(alpha = 0.4f), Offset(0f, yOf(db.toFloat())), Offset(w, yOf(db.toFloat())), 1f)
    val fMarks = doubleArrayOf(50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 20000.0)
    for (f in fMarks) { val xx = (ln(f / 20.0) / ln(1000.0) * w).toFloat(); drawLine(HPal.line.copy(alpha = if (f == 100.0 || f == 1000.0 || f == 10000.0) 1f else 0.45f), Offset(xx, 0f), Offset(xx, ht), 1f) }
    val fill = h.pth(0); val line = h.pth(1); val hold = h.pth(2)
    fill.moveTo(0f, ht)
    for (i in 0 until n) { val x = (i + 0.5f) / n * w; val y = yOf(s[i]); fill.lineTo(x, y); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        val yp = yOf(s[n + i]); if (i == 0) hold.moveTo(x, yp) else hold.lineTo(x, yp) }
    fill.lineTo(w, ht); fill.close()
    if (h.fill) drawPath(fill, Brush.verticalGradient(listOf(Color(0xFFFF6B4A).copy(alpha = 0.72f), Color(0xFFFF2E93).copy(alpha = 0.52f), Color(0xFF5B3EFF).copy(alpha = 0.35f), Color(0xFF1A1E36).copy(alpha = 0.18f))))
    drawPath(hold, Color.White.copy(alpha = 0.45f), style = Stroke(1f))
    drawPath(line, Color(0xFFFF9E7D), style = Stroke(1.45f * density))
    if (h.specChannel == 5) {   // M + S: вторая кривая (Side) другим цветом, полупрозрачная
        val sf = h.pth(3); val sl = h.pth(4); sf.moveTo(0f, ht)
        for (i in 0 until n) { val x = (i + 0.5f) / n * w; val y = yOf(s[3 * n + 5 + i]); sf.lineTo(x, y); if (i == 0) sl.moveTo(x, y) else sl.lineTo(x, y) }
        sf.lineTo(w, ht); sf.close(); drawPath(sf, SIDE_COLOR.copy(alpha = 0.16f)); drawPath(sl, SIDE_COLOR.copy(alpha = 0.9f), style = Stroke(1.35f * density))
        if (detail) { label("MID", 6f, 12f, HPal.orange); label("SIDE", 40f, 12f, SIDE_COLOR) }
    }
    if (s[3 * n + 4] > 0.5f) {   // целевая кривая: форма из файла/снимка, сдвинута к среднему уровню текущего спектра
        var m = 0f; var c = 0; for (i in 0 until n) if (s[i] > -100f) { m += s[i]; c++ }; val off = if (c > 0) m / c else -40f
        val tp = h.pth(5); for (i in 0 until n) { val x = (i + 0.5f) / n * w; val y = yOf(s[2 * n + i] + off); if (i == 0) tp.moveTo(x, y) else tp.lineTo(x, y) }
        drawPath(tp, HPal.yellow, style = Stroke(1.35f * density))
    }
    if (h.touchHz > 0f) {   // тап по графику: частота, нота и уровень в точке касания
        val xx = (ln(h.touchHz / 20.0) / ln(1000.0) * w).toFloat(); drawLine(Color.White.copy(alpha = 0.6f), Offset(xx, 0f), Offset(xx, ht), 1f)
        for (hm in 2..5) { val hf = h.touchHz * hm; if (hf < 20000f) { val hx = (ln(hf / 20.0) / ln(1000.0) * w).toFloat(); drawLine(HPal.yellow.copy(alpha = 0.5f), Offset(hx, 0f), Offset(hx, ht), 1f) } }
    }
    if (detail) {   // подписи шкал: дБ слева, частоты внизу
        for (db in dbMarks) label(if (db == 0) "0" else "$db", 3f, yOf(db.toFloat()) - 2f, HPal.dim)
        for (f in fMarks) { val xx = (ln(f / 20.0) / ln(1000.0) * w).toFloat(); val t = if (f >= 1000.0) (if (f % 1000.0 == 0.0) "${(f / 1000).toInt()}k" else "${f / 1000}k") else "${f.toInt()}"
            label(t, xx.coerceIn(8f, w - 12f), ht - 3f, HPal.dim, 1) }
    }
}

private fun sgColor(pal: Int, v: Float): Color = when (pal) {
    0 -> Color(v.coerceIn(0f, 1f).let { (it * 2f).coerceIn(0f, 1f) }, ((v - 0.4f) * 1.8f).coerceIn(0f, 1f), ((v - 0.8f) * 5f).coerceIn(0f, 1f), 1f)   // Thermal: чёрный - красный - жёлтый - белый
    2 -> Color(v, v, v, 1f)
    else -> if (v < 0.5f) Color(0f, v * 1.6f, v * 2f, 1f) else Color(((v - 0.5f) * 2f).coerceIn(0f, 1f), (0.8f + (v - 0.5f) * 0.4f).coerceIn(0f, 1f), (1f - (v - 0.5f)).coerceIn(0f, 1f), 1f)
}

/** Спектрограмма: 32 уровня яркости (таблица цветов строится при смене палитры), соседние ячейки одного уровня в столбце рисуются одним прямоугольником. */
private fun DrawScope.drawSpectrogram(h: HudState) {
    if (h.sgLutPal != h.sgPal) { for (q in 0 until 32) h.sgLut[q] = sgColor(h.sgPal, q / 31f); h.sgLutPal = h.sgPal }
    val cw = size.width / h.SG_COLS; val rh = size.height / h.SG_ROWS; val rows = h.SG_ROWS
    for (c in 0 until h.SG_COLS) {
        val col = h.sgColumn(c); var r = 0
        while (r < rows) {
            val v = col[r]; if (v < 0.08f) { r++; continue }
            val q = (v.coerceIn(0f, 1f) * 31f).toInt(); var e = r + 1
            while (e < rows && col[e] >= 0.08f && (col[e].coerceIn(0f, 1f) * 31f).toInt() == q) e++
            drawRect(h.sgLut[q], Offset(c * cw, size.height - e * rh), Size(cw + 0.5f, (e - r) * rh + 0.5f))
            r = e
        }
    }
}

/** Waveform: режим 3-Band Color (цвет = смесь трёх полос: низ красный, середина зелёный, верх синий) или Mid / Side (Mid оранжевый, Side фиолетовый, разность L-R). */
private fun DrawScope.drawWave(h: HudState, detail: Boolean) {
    val w = size.width; val ht = size.height; val n = h.waveN; val half = ht / 2
    drawLine(HPal.line, Offset(0f, half), Offset(w, half), 1f)
    if (detail) for (db in intArrayOf(0, -6, -12, -24)) { val a = 10f.pow(db / 20f) * ht * 0.48f
        drawLine(HPal.line.copy(alpha = 0.35f), Offset(0f, half - a), Offset(w, half - a), 1f); drawLine(HPal.line.copy(alpha = 0.35f), Offset(0f, half + a), Offset(w, half + a), 1f)
        label(if (db == 0) "0" else "$db", 3f, half - a - 2f, HPal.dim) }
    if (n < 2) return
    val px = max(1, w.toInt() / 3); val per = max(1f, n / px.toFloat()); val total = h.waveCols[h.waveSpeed]; val first = total - n
    val ms = h.waveMode == 1
    for (x in 0 until px) {
        val a = (x * per).toInt(); val b = min(n, ((x + 1) * per).toInt() + 1)
        var mn = 0f; var mx = 0f; var lo = 0f; var md = 0f; var hi = 0f; var smn = 0f; var smx = 0f
        for (i in a until b) { val o = i * 5; mn = min(mn, h.wave[o]); mx = max(mx, h.wave[o + 1]); lo = max(lo, h.wave[o + 2]); md = max(md, h.wave[o + 3]); hi = max(hi, h.wave[o + 4])
            if (ms) { smn = min(smn, h.waveS[i * 2]); smx = max(smx, h.waveS[i * 2 + 1]) } }
        val xx = (first + a).toFloat() / total * w
        if (ms) {
            drawRect(HPal.orange.copy(alpha = 0.85f), Offset(xx, half - mx.coerceIn(0f, 1f) * ht * 0.48f), Size(3.2f, max(1.5f, (mx - mn).coerceIn(0f, 2f) * ht * 0.48f)))
            if (smx - smn > 1e-5f) drawRect(SIDE_COLOR.copy(alpha = 0.6f), Offset(xx, half - smx.coerceIn(0f, 1f) * ht * 0.48f), Size(3.2f, max(1.5f, (smx - smn).coerceIn(0f, 2f) * ht * 0.48f)))
            continue
        }
        val top = max(lo, max(md, hi)); if (top < 1e-5f) continue
        val col = Color((lo / top).coerceIn(0f, 1f) * 0.9f + 0.1f, (md / top).coerceIn(0f, 1f) * 0.9f + 0.1f, (hi / top).coerceIn(0f, 1f) * 0.9f + 0.1f)
        drawRect(col, Offset(xx, half - mx.coerceIn(0f, 1f) * ht * 0.48f), Size(2.2f, max(1.5f, (mx - mn).coerceIn(0f, 2f) * ht * 0.48f)))
    }
    if (detail && ms) { label("MID", w - 62f, 12f, HPal.orange, 2); label("SIDE", w - 8f, 12f, SIDE_COLOR, 2) }
}

private fun DrawScope.drawScope(h: HudState) {
    val w = size.width; val ht = size.height; val n = h.SC
    drawLine(HPal.line, Offset(0f, ht / 2), Offset(w, ht / 2), 1f)
    val pl = h.pth(6); val pr = h.pth(7)
    for (i in 0 until n) { val x = w * i / (n - 1f); val g = (1 shl h.scopeGain).toFloat(); val yl = ht / 2 - (h.scopeBuf[i] * g).coerceIn(-1f, 1f) * ht * 0.45f; val yr = ht / 2 - (h.scopeBuf[n + i] * g).coerceIn(-1f, 1f) * ht * 0.45f
        if (i == 0) { pl.moveTo(x, yl); pr.moveTo(x, yr) } else { pl.lineTo(x, yl); pr.lineTo(x, yr) } }
    drawPath(pl, HPal.orange, style = Stroke(1.35f * density)); drawPath(pr, HPal.green.copy(alpha = 0.7f), style = Stroke(1f))
}

/** Стереометр: точки окрашены по доминирующей полосе (низ - красный, середина - зелёный, верх - синий). */
private fun DrawScope.drawStereo(h: HudState, detail: Boolean) {
    val bar = if (detail) 10f else 0f
    val cx = size.width / 2; val cy = (size.height - bar) / 2; val rad = min(cx, cy) * 0.92f
    drawCircle(HPal.line, rad, Offset(cx, cy), style = Stroke(1f)); drawLine(HPal.line, Offset(cx, cy - rad), Offset(cx, cy + rad), 1f); drawLine(HPal.line, Offset(cx - rad, cy), Offset(cx + rad, cy), 1f)
    val zm = (1 shl h.vecZoom).toFloat(); val sw = (h.vecSize + 1f) * density
    for (b in 0..2) h.ptBuckets[b].clear()
    for (i in (h.VN - h.decayPts[h.decay]) until h.VN) {
        val px = h.vx[i] * zm; val py = h.vy[i] * zm
        if (px * px + py * py > 1.02f) continue
        val b = h.vb[i].toInt().coerceIn(0, 2)
        h.ptBuckets[b].add(Offset(cx + px * rad, cy - py * rad))
    }
    val cols = arrayOf(HPal.red.copy(alpha = 0.72f), HPal.green.copy(alpha = 0.72f), HPal.blue.copy(alpha = 0.78f))
    for (b in 0..2) if (h.ptBuckets[b].isNotEmpty()) drawPoints(h.ptBuckets[b], PointMode.Points, cols[b], strokeWidth = sw)
    if (detail) {   // корреляция -1..+1
        val y = size.height - bar / 2; val x0 = size.width * 0.1f; val x1 = size.width * 0.9f; val mid = (x0 + x1) / 2; val c = h.stats[8].coerceIn(-1f, 1f)
        drawLine(HPal.line, Offset(x0, y), Offset(x1, y), 2f); drawLine(HPal.dim, Offset(mid, y - 4f), Offset(mid, y + 4f), 1f)
        drawRect(if (c < 0f) HPal.red else HPal.green, Offset(min(mid, mid + c * (x1 - x0) / 2), y - 3f), Size(abs(c) * (x1 - x0) / 2, 6f))
    }
}

/** Стрелочный VU (0 VU = -18 dBFS RMS). */
private fun DrawScope.drawVu(h: HudState) {
    val cx = size.width / 2; val cy = size.height * 0.92f; val rad = min(cx * 0.95f, size.height * 0.85f)
    for (i in 0..10) { val a = Math.toRadians(225.0 - i * 13.5); val t = if (i >= 7) HPal.red else HPal.dim
        drawLine(t, Offset(cx + (rad * 0.85f * cos(a)).toFloat(), cy - (rad * 0.85f * sin(a)).toFloat()), Offset(cx + (rad * cos(a)).toFloat(), cy - (rad * sin(a)).toFloat()), 1.5f) }
    val refOff = when (h.vuRef) { 1 -> -1f; 2 -> -3f; else -> 3f }; val pos = ((h.vuDb + refOff + 38f) / 38f).coerceIn(0f, 1.1f)
    val ang = Math.toRadians(225.0 - pos * 135.0)
    drawLine(HPal.yellow, Offset(cx, cy), Offset(cx + (rad * 0.95f * cos(ang)).toFloat(), cy - (rad * 0.95f * sin(ang)).toFloat()), 2.5f)
    drawCircle(HPal.panel2, 4f, Offset(cx, cy))
}

/** Содержимое полноэкранного режима: TUNNEL, выбранный модуль (ONE) или сетка из четырёх (BAR / QUAD). */
@Composable
fun HudFullContent(ui: UiState, modifier: Modifier) {
    val h = ui.hud
    when (h.layout) {
        3 -> TunnelView(ui, modifier)
        1 -> HudModule(ui, h.sel, true, modifier)
        else -> Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                HudModule(ui, HudMod.quad[0], true, Modifier.weight(1f).fillMaxHeight()); HudModule(ui, HudMod.quad[1], true, Modifier.weight(1f).fillMaxHeight()) }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                HudModule(ui, HudMod.quad[2], true, Modifier.weight(1f).fillMaxHeight()); HudModule(ui, HudMod.quad[3], true, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}
