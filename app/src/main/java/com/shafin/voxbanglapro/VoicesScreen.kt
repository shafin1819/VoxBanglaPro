package com.shafin.voxbanglapro

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import java.io.File

@Composable
fun VoicesScreen(vm: VoxVM) {
    var recSlot by remember { mutableStateOf<Int?>(null) }
    var pickSlot by remember { mutableStateOf<Int?>(null) }
    var renameSlot by remember { mutableStateOf<Int?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val s = pickSlot
        if (uri != null && s != null) vm.importVoice(s, uri)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Voice Cloning Studio", "20 slots - 30s minimum - 90-180s for 95%+ accuracy") }
        item {
            GlassCard {
                Label("PRESET CHARACTERS - tap to use, no cloning needed")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PRESETS.forEach { p ->
                        val sel = vm.selected == "preset:${p.id}"
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (sel) C.Crimson.copy(alpha = 0.12f) else Color.Transparent)
                                .border(1.dp, if (sel) C.Crimson else C.Border, RoundedCornerShape(14.dp))
                                .clickable { vm.selected = "preset:${p.id}"; vm.message = "Selected ${p.name}" }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = C.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(p.blurb, color = C.Silver, fontSize = 12.sp)
                            }
                            if (sel) Icon(Icons.Rounded.Check, null, tint = C.Coral)
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("My voices", color = C.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                PillButton("Sync", { vm.syncNow() }, icon = Icons.Rounded.Refresh, filled = false, small = true, enabled = vm.busy == null)
            }
        }
        items(20) { i ->
            val slot = i + 1
            val v = vm.voices[slot]
            if (v == null) {
                GlassCard(pad = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Slot $slot - empty", color = C.Silver, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        PillButton("Upload", { pickSlot = slot; picker.launch("audio/*") }, icon = Icons.Rounded.UploadFile, filled = false, small = true, enabled = vm.busy == null)
                        Spacer(Modifier.width(8.dp))
                        PillButton("Record", { recSlot = slot }, icon = Icons.Rounded.Mic, small = true, enabled = vm.busy == null)
                    }
                }
            } else {
                val sel = vm.selected == "slot:$slot"
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Slot $slot - ${v.name}", color = C.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("%.0fs - SNR %.0f dB - %s".format(v.seconds, v.snr, if (v.denoise) "denoised" else "raw"), color = C.Silver, fontSize = 12.sp)
                        }
                        VChip(if (sel) "Selected" else "Use", sel) { vm.selected = "slot:$slot" }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Accuracy meter", color = C.Silver, fontSize = 12.sp)
                        Text("${v.accuracy}%", color = C.Coral, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    MeterBar(v.accuracy / 100f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton({ vm.playVoice(slot) }) { Icon(Icons.Rounded.PlayArrow, "Play", tint = C.White) }
                        IconButton({ renameSlot = slot }) { Icon(Icons.Rounded.Edit, "Rename", tint = C.Silver) }
                        IconButton({ vm.delete(slot) }) { Icon(Icons.Rounded.Delete, "Delete", tint = C.Coral) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(90.dp)) }
    }

    recSlot?.let { s -> RecordDialog(vm, s) { recSlot = null } }
    renameSlot?.let { s ->
        var name by remember(s) { mutableStateOf(vm.voices[s]?.name ?: "") }
        AlertDialog(
            onDismissRequest = { renameSlot = null }, containerColor = C.Card,
            title = { Text("Rename voice", color = C.White) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, colors = fieldColors()) },
            confirmButton = { TextButton({ if (name.isNotBlank()) vm.rename(s, name.trim()); renameSlot = null }) { Text("Save", color = C.Coral) } },
            dismissButton = { TextButton({ renameSlot = null }) { Text("Cancel", color = C.Silver) } }
        )
    }
}

@Composable
fun RecordDialog(vm: VoxVM, slot: Int, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val recorder = remember { Recorder() }
    val levels = remember { mutableStateListOf<Float>() }
    var recording by remember { mutableStateOf(false) }
    var secs by remember { mutableFloatStateOf(0f) }
    var task by remember { mutableIntStateOf(0) }
    var noise by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("Voice $slot") }
    val file = remember { File(ctx.cacheDir, "rec_$slot.wav") }
    DisposableEffect(Unit) { onDispose { recorder.stop() } }

    fun begin() {
        try {
            levels.clear(); secs = 0f
            recorder.start(file, noise, { l -> levels.add(l); if (levels.size > 48) levels.removeAt(0) }, { s -> secs = s })
            recording = true
        } catch (e: Exception) { vm.message = e.message }
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else vm.message = "Microphone permission denied"
    }

    Dialog(onDismissRequest = { if (!recording) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassCard(Modifier.padding(16.dp)) {
            Text("Record voice - slot $slot", color = C.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(name, { name = it }, label = { Text("Voice name") }, singleLine = true, enabled = !recording, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Noise cancellation", color = C.White, fontSize = 14.sp)
                    Text("Mic NoiseSuppressor + server spectral gating", color = C.Silver, fontSize = 11.sp)
                }
                VSwitch(noise) { if (!recording) noise = it }
            }
            Spacer(Modifier.height(8.dp))
            Waveform(if (recording) levels else emptyList())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("%d:%02d".format(secs.toInt() / 60, secs.toInt() % 60), color = C.White, fontWeight = FontWeight.Bold)
                Text(if (secs < 30f) "min 0:30 - ${30 - secs.toInt()}s to go" else "~${estAccuracy(secs)}% accuracy", color = if (secs < 30f) C.Silver else C.Coral, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            val t = TASKS[task]
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Crimson.copy(alpha = 0.10f))
                    .border(1.dp, C.Crimson.copy(alpha = 0.4f), RoundedCornerShape(14.dp)).padding(12.dp)
            ) {
                Text("Emotion task ${task + 1}/5 - ${t.emotion}", color = C.Coral, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(t.bn, color = C.White, fontSize = 16.sp)
                Spacer(Modifier.height(2.dp))
                Text(t.en, color = C.Silver, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            if (!recording) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Cancel", onDismiss, Modifier.weight(1f), filled = false)
                    PillButton("Start", {
                        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
                        else perm.launch(Manifest.permission.RECORD_AUDIO)
                    }, Modifier.weight(1f), icon = Icons.Rounded.Mic)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Next task", { task = (task + 1) % TASKS.size }, Modifier.weight(1f), icon = Icons.Rounded.SkipNext, filled = false)
                    PillButton("Stop & save", {
                        recorder.stop(); recording = false
                        vm.importRecorded(slot, name, file, noise); onDismiss()
                    }, Modifier.weight(1f), icon = Icons.Rounded.Stop, enabled = secs >= 30f)
                }
            }
        }
    }
}
