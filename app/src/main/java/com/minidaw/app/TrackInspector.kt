package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun TrackInspector(ui: UiState, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(true) }
    if (!open) {
        Column(
            modifier.width(22.dp).fillMaxHeight().background(Pal.panel).border(0.5.dp, Pal.line)
                .clickable { open = true }.padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("▸", color = Pal.orange, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            "INSPECTOR".forEach { ch ->
                Text("$ch", color = Pal.dim, fontSize = 8.sp, lineHeight = 9.sp)
            }
        }
        return
    }

    val t = ui.selectedTrack
    val s = ui.selScene
    val clip = if (t != null && s in 0 until Native.MAX_SCENES) t.clips[s] else null
    val arrPlace = if (ui.tab == 1) ui.arr.selPlace else null

    Column(
        modifier.width(224.dp).fillMaxHeight().background(Pal.panel).border(0.5.dp, Pal.line).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Шапка инспектора
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("INSPECTOR", color = Pal.orange, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Btn("◂", false, Modifier.size(20.dp)) { open = false }
        }

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (t == null) {
                Text(L("Выберите дорожку или клип", "Select a track or clip"), color = Pal.dim, fontSize = 11.sp)
            } else {
                // 1. Карточка дорожки (Track Inspector)
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(Pal.bg)
                        .border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(t.colorC)
                                .clickable { t.color = t.color + 1 }
                        )
                        Text(
                            t.name, color = Pal.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable { ui.dialog = "rename" }
                        )
                        Text(if (t.isInst) "MIDI" else if (t.isGroup) "GRP" else "AUD", color = Pal.dim, fontSize = 9.sp)
                    }
                    Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Btn("M", t.cfg[7] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.yellow) { ui.setTrack(t, Native.T_ACTIVE, if (t.cfg[7] > 0.5f) 0f else 1f) }
                        Btn("S", t.cfg[8] > 0.5f, Modifier.weight(1f).fillMaxHeight(), Pal.blue) { ui.setTrack(t, Native.T_SOLO, if (t.cfg[8] > 0.5f) 0f else 1f) }
                        if (!t.isGroup) Btn("R", t.armed, Modifier.weight(1f).fillMaxHeight(), Pal.red) { ui.setTrack(t, Native.T_ARM, if (t.armed) 0f else 1f) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Knob("Volume", t.cfg[3], faderDb(t.cfg[3]) + " dB", Pal.green, { ui.setTrack(t, Native.T_VOL, it) }, default = 0.85f, knob = 40.dp)
                        Knob("Pan", (t.cfg[4] + 1f) / 2f, panText(t.cfg[4]), Pal.green, { ui.setTrack(t, Native.T_PAN, it * 2f - 1f) }, default = 0.5f, bipolar = true, knob = 40.dp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Knob("Send A", t.cfg[5], "${(t.cfg[5] * 100f).roundToInt()}%", Pal.blue, { ui.setTrack(t, Native.T_SENDA, it) }, default = 0f, knob = 38.dp)
                        Knob("Send B", t.cfg[6], "${(t.cfg[6] * 100f).roundToInt()}%", Pal.blue, { ui.setTrack(t, Native.T_SENDB, it) }, default = 0f, knob = 38.dp)
                    }
                    if (!t.isGroup) {
                        val ms = t.cfg[173].roundToInt()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Delay", color = Pal.dim, fontSize = 9.sp)
                            Btn("−", false, Modifier.size(20.dp)) { ui.setTrack(t, Native.T_DELAY, (t.cfg[173] - 1f).coerceIn(-100f, 100f)) }
                            Text("$ms ms", color = Pal.text, fontSize = 10.sp, modifier = Modifier.weight(1f))
                            Btn("+", false, Modifier.size(20.dp)) { ui.setTrack(t, Native.T_DELAY, (t.cfg[173] + 1f).coerceIn(-100f, 100f)) }
                        }
                    }
                }


                // 1b. Device Macros & Modulators (M1..M4 с мгновенной привязкой '→')
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(Pal.bg)
                        .border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("MACROS / MODS", color = Pal.green, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (ui.modBind >= 0) Text("M${ui.modBind + 1} BIND", color = MOD_COLORS[ui.modBind], fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    for (row in 0 until 2) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            for (colIdx in 0 until 2) {
                                val slot = row * 2 + colIdx
                                val b = 65 + slot * 13
                                val mType = t.cfg[b].toInt()
                                val mCol = MOD_COLORS[slot]
                                val binding = ui.modBind == slot
                                val paramIdx = if (mType == 4) 4 else 1
                                val valCur = if (mType == 0) 0f else t.cfg[b + paramIdx]
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Knob(
                                        t.macroNames[slot],
                                        valCur,
                                        if (mType == 0) "Off" else "${(valCur * 100f).roundToInt()}%",
                                        mCol,
                                        { x ->
                                            if (mType == 0) ui.setMod(t, slot, 0, 4f)
                                            ui.setMod(t, slot, paramIdx, x)
                                        },
                                        default = 0f,
                                        knob = 36.dp
                                    )
                                    Btn(
                                        if (binding) "Bind ✓" else "M${slot + 1} →",
                                        binding,
                                        Modifier.width(56.dp).height(18.dp),
                                        mCol
                                    ) {
                                        if (mType == 0) ui.setMod(t, slot, 0, 4f)
                                        ui.modBind = if (binding) -1 else slot
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Карточка клипа (Clip Inspector — если выбран клип)
                if (clip != null && !clip.empty) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(3.dp)).background(Pal.bg)
                            .border(1.dp, Pal.line, RoundedCornerShape(3.dp)).padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("CLIP", color = Pal.blue, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                clip.name, color = Pal.text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).clickable { ui.dialog = "renameClip" }
                            )
                        }
                        Text(
                            String.format(java.util.Locale.US, "Length: %.2f bars  (%.1f beats)", clip.lenBeats / 4f, clip.lenBeats),
                            color = Pal.dim, fontSize = 9.sp
                        )
                        Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            val loopOn = clip.info.getOrNull(17)?.let { it > 0.5f } ?: false
                            Btn("Loop", loopOn, Modifier.weight(1f).fillMaxHeight(), Pal.green) { ui.setClip(t, s, Native.C_LOOP, if (loopOn) 0f else 1f) }
                            if (clip.type == 1) {
                                val revOn = clip.info.getOrNull(18)?.let { it > 0.5f } ?: false
                                Btn("Rev", revOn, Modifier.weight(1f).fillMaxHeight(), Pal.orange) { ui.setClip(t, s, Native.C_REVERSE, if (revOn) 0f else 1f) }
                            }
                            Btn("Edit", false, Modifier.weight(1f).fillMaxHeight(), Pal.blue) { LiveUi.openDetail(0) }
                        }
                        if (arrPlace != null) {
                            Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Btn(if (arrPlace.muted) "Activate" else "Mute", arrPlace.muted, Modifier.weight(1f).fillMaxHeight(), Pal.red) {
                                    arrPlace.muted = !arrPlace.muted; ui.arrPush()
                                }
                                Btn("Consolidate", false, Modifier.weight(1.2f).fillMaxHeight(), Pal.orange) {
                                    ui.arrConsolidate(t, arrPlace)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Единый сворачиваемый Info View внизу инспектора (управляется кнопкой ?)
        InfoViewBox(Modifier.fillMaxWidth())
    }
}

/** Единый блок Info View в левом нижнем углу (синхронизирован с Help.infoOpen и кнопкой ?). */
@Composable
fun InfoViewBox(modifier: Modifier = Modifier) {
    if (!Help.infoOpen) {
        Row(
            modifier.height(22.dp).clip(RoundedCornerShape(3.dp)).background(Pal.panel2)
                .border(0.5.dp, Pal.line, RoundedCornerShape(3.dp))
                .clickable { Help.infoOpen = true }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Info View", color = Pal.dim, fontSize = 9.sp, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(16.dp).clip(RoundedCornerShape(2.dp)).background(Pal.btn),
                contentAlignment = Alignment.Center
            ) { Text("?", color = Pal.orange, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
        return
    }
    Column(
        modifier.height(86.dp).clip(RoundedCornerShape(3.dp)).background(Pal.panel2)
            .border(0.5.dp, Pal.orange.copy(alpha = 0.55f), RoundedCornerShape(3.dp)).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val active = !Help.hoverTitle.isNullOrEmpty()
            Text(
                (Help.hoverTitle ?: "").ifEmpty { "Info View" },
                color = if (active) Pal.orange else Pal.text,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box(
                Modifier.size(16.dp).clip(RoundedCornerShape(2.dp)).background(Pal.orange)
                    .clickable { Help.infoOpen = false },
                contentAlignment = Alignment.Center
            ) { Text("?", color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Pal.line))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(
                (Help.hoverDesc ?: "").ifEmpty {
                    L(
                        "Наведите курсор или коснитесь любого регулятора/кнопки, чтобы увидеть подробную подсказку.",
                        "Hover or touch any knob, slider or button to see its description here."
                    )
                },
                color = Pal.text.copy(alpha = 0.85f),
                fontSize = 9.sp,
                lineHeight = 11.sp
            )
        }
    }
}
