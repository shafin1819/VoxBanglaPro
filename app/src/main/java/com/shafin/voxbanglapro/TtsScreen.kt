package com.shafin.voxbanglapro

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

@Composable
fun VoicePicker(vm: VoxVM) {
    Column {
        Label("CLONED VOICES")
        if (vm.voices.isEmpty()) Text("No clones yet - add one in the Voices tab", color = C.Silver, fontSize = 13.sp)
        else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.voices.values.sortedBy { it.slot }.forEach { v -> VChip(v.name, vm.selected == "slot:${v.slot}") { vm.selected = "slot:${v.slot}" } }
        }
        Spacer(Modifier.height(10.dp))
        Label("PRESET CHARACTERS")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { p -> VChip(p.name, vm.selected == "preset:${p.id}") { vm.selected = "preset:${p.id}" } }
        }
    }
}

@Composable
fun TtsScreen(vm: VoxVM) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Expressive Bangla TTS", "Bangla + Banglish - emotion tags - studio mastering") }
        item { GlassCard { VoicePicker(vm) } }
        item {
            GlassCard {
                Label("SCRIPT  (${vm.text.length}/5000)")
                OutlinedTextField(
                    vm.text, { vm.text = it.take(5000) }, modifier = Modifier.fillMaxWidth(), minLines = 6, maxLines = 14, colors = fieldColors(),
                    placeholder = { Text("বাংলা বা Banglish লিখুন…  e.g. [excited] Ajke amader video ta darun hobe!") }
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    REACTIONS.forEach { r -> VChip("[$r]", false) { vm.insertTag(r) } }
                }
                Spacer(Modifier.height(10.dp))
                PillButton("✨ Auto-Tag Emotions", { vm.autoTag() }, Modifier.fillMaxWidth(), filled = false, enabled = vm.text.isNotBlank())
            }
        }
        item {
            GlassCard {
                LabeledSlider("Emotion intensity", "%.2f".format(vm.intensity), vm.intensity, 0.1f..1.5f) { vm.intensity = it }
                LabeledSlider("Speed", "%.2fx".format(vm.speed), vm.speed, 0.5f..2.0f) { vm.speed = it }
                LabeledSlider("Pitch (semitones)", "%+d".format(vm.pitch.roundToInt()), vm.pitch, -6f..6f, steps = 11) { vm.pitch = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Studio mastering", color = C.White, fontSize = 14.sp)
                        Text("EQ + compressor + limiter", color = C.Silver, fontSize = 11.sp)
                    }
                    VSwitch(vm.master) { vm.master = it }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Generate", { vm.synth() }, Modifier.weight(1f), icon = Icons.Rounded.GraphicEq, enabled = vm.busy == null, busy = vm.busy != null)
                PillButton("Save MP3", { vm.saveTts() }, Modifier.weight(1f), icon = Icons.Rounded.Download, filled = false, enabled = vm.ttsFile != null && vm.busy == null)
            }
        }
        item { Spacer(Modifier.height(90.dp)) }
    }
}
