package com.minidaw.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val examples = listOf(
    "s(\"bd*2 [~ sn] bd [sn cp]\")",
    "s(\"bd(3,8) hh*8, ~ cp ~ <cp rm>\").fast(1)",
    "note(\"c2 [~ c3] eb2 <g1 f1>\").s(\"sawtooth\").lpf(sine.range(300, 2400))",
    "n(\"0 3 7 10 12 10 7 3\").add(12).s(\"fm\")",
    "note(\"<c3 e3 g3 b3>*4\").s(\"pluck\").rev()",
    "s(\"hh*16?\").gain(0.6)")
private val basicNames = listOf("Basic: Drums", "Basic: Euclid + Clap", "Basic: Acid Bass", "Basic: FM Arp", "Basic: Pluck Rev", "Basic: Hats")
private val presetNames = listOf("Presets ▾") + basicNames + StrudelPresets.names
private val presetCodes = listOf("") + examples + StrudelPresets.codes

/** Подсветка синтаксиса + подсветка шагов, играющих прямо сейчас. */
private class StrudelHighlight(val active: List<IntArray>) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val str = buildAnnotatedString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '"' || c == '\'') {
                    val e = s.indexOf(c, i + 1).let { if (it < 0) s.length - 1 else it }
                    withStyle(SpanStyle(color = Pal.green)) { append(s.substring(i, e + 1)) }; i = e + 1
                } else if (c == '.' && i + 1 < s.length && s[i + 1].isLetter()) {
                    var j = i + 1; while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    withStyle(SpanStyle(color = Pal.yellow)) { append(s.substring(i, j)) }; i = j
                } else if (c.isLetter()) {
                    var j = i; while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    withStyle(SpanStyle(color = Pal.orange)) { append(s.substring(i, j)) }; i = j
                } else if (c.isDigit()) { withStyle(SpanStyle(color = Color(0xFFB6A7FF))) { append(c) }; i++ }
                else { append(c); i++ }
            }
        }
        val b = AnnotatedString.Builder(str)
        for (a in active) if (a[0] in 0 until s.length && a[1] <= s.length && a[1] > a[0]) b.addStyle(SpanStyle(background = Pal.orange.copy(alpha = 0.55f), color = Color.Black), a[0], a[1])
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }
}

@Composable
fun SynthCodeView(ui: UiState) {
    val t = ui.selectedTrack; val s = ui.selScene
    var inspector by remember { mutableStateOf(true) }
    var showRack by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Pal.bg).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (t == null || s < 0) { Text("Select a track in SESSION", color = Pal.dim, fontSize = 12.sp); return@Column }
        if (!t.isInst) {
            Text(L("${t.name}: аудиодорожка (Strudel доступен на MIDI-дорожках)", "${t.name}: audio track (Strudel is available on MIDI tracks)"), color = Pal.dim, fontSize = 11.sp)
            DeviceRack(ui, t); return@Column
        }
        val clip = t.clips[s]
        var tv by remember(t.id, s) { mutableStateOf(TextFieldValue(clip.code.ifEmpty { examples[0] })) }
        var err by remember(t.id, s) { mutableStateOf("") }
        val compiled = remember(tv.text) { strudelCompile(tv.text) }
        fun eval() { err = ui.runStrudel(t, s, tv.text); if (err.isEmpty()) { if (!ui.playing) Native.c(Native.OP_PLAY); ui.press(t, s) } }
        var guide by remember { mutableStateOf(false) }
        if (guide) StrudelGuideDialog(onClose = { guide = false }) { code -> tv = TextFieldValue(code); guide = false; eval() }

        // Единая компактная верхняя полоса Strudel Studio (как в Clip View)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("STRUDEL  ›  ${t.name}  ›  slot ${s + 1}", color = Pal.orange, fontSize = 12.sp)
            Btn("EVAL ▶", true, Modifier.width(68.dp).height(26.dp), Pal.orange) { eval() }
            Btn("⏹", false, Modifier.width(30.dp).height(26.dp), Pal.red) { ui.stopTrack(t) }
            Btn(if (inspector) "◀ Inspector" else "Inspector ▶", inspector, Modifier.width(88.dp).height(26.dp), Pal.blue) { inspector = !inspector }
            Btn(if (showRack) "▼ Devices" else "▶ Devices", showRack, Modifier.width(78.dp).height(26.dp), Pal.green) { showRack = !showRack }
            Btn("Freeze → MIDI", clip.code.isNotEmpty(), Modifier.width(92.dp).height(26.dp)) { clip.code = ""; clip.name = "MIDI ${s + 1}" }
            if (clip.type == 2) Btn(L("Ноты ↗", "Notes ↗"), false, Modifier.width(62.dp).height(26.dp), Pal.blue) { ui.tab = 2 }
            Btn("Guide", false, Modifier.width(52.dp).height(26.dp), Pal.blue) { guide = true }
        }

        // Основная рабочая область: слева компактный инспектор, справа просторный редактор паттерна на всю высоту
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (inspector) {
                Column(
                    Modifier.width(236.dp).fillMaxHeight().background(Pal.panel, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                        .border(1.dp, Pal.line, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                        .verticalScroll(rememberScrollState()).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("PATTERN INSPECTOR", color = Pal.orange, fontSize = 10.sp)
                    Chooser(presetNames, 0, { if (it > 0) tv = TextFieldValue(presetCodes[it]) }, Modifier.fillMaxWidth())
                    Text(
                        if (err.isNotEmpty()) "⚠ $err"
                        else if (compiled.error.isNotEmpty() && tv.text.isNotBlank()) "… ${compiled.error}"
                        else "${compiled.count} events · ${compiled.lenBeats / 4} cycle(s)\nCtrl+Enter = Eval",
                        color = if (err.isNotEmpty()) Pal.red else Pal.dim,
                        fontSize = 10.sp
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Pal.line))
                    Text("QUICK SNIPPETS", color = Pal.dim, fontSize = 9.sp)
                    for ((idx, name) in basicNames.withIndex()) {
                        Btn(name, false, Modifier.fillMaxWidth().height(24.dp)) { tv = TextFieldValue(examples[idx]); eval() }
                    }
                }
            }
            val active by remember(t.id, s) { derivedStateOf {
                ui.tick
                if (t.playing != s || compiled.error.isNotEmpty() || clip.code != tv.text) emptyList<IntArray>() else {
                    val pos = ui.snap[Native.SNAP_HDR + t.id * Native.SNAP_TRK + 4] * compiled.lenBeats
                    val out = ArrayList<IntArray>()
                    for (i in 0 until compiled.count) { val st = compiled.notes[i * 4]; val ln = maxOf(compiled.notes[i * 4 + 1], 0.25f); if (pos >= st && pos < st + ln) out.add(intArrayOf(compiled.spans[i * 2], compiled.spans[i * 2 + 1])) }
                    out
                }
            } }
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(Color(0xFF1A1D23), androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .border(1.dp, Pal.line, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .padding(10.dp)
            ) {
                BasicTextField(
                    tv, { tv = it },
                    Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && (e.isCtrlPressed || e.isMetaPressed)) { eval(); true } else false
                    },
                    textStyle = TextStyle(color = Color(0xFFE6EDF3), fontFamily = FontFamily.Monospace, fontSize = 15.sp, lineHeight = 21.sp),
                    cursorBrush = Brush.verticalGradient(listOf(Pal.orange, Pal.orange)),
                    visualTransformation = StrudelHighlight(active)
                )
            }
        }
        if (showRack) {
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ui.busSel >= 0) BusDeviceView(ui) else DeviceRack(ui, t)
            }
        }
    }
}
