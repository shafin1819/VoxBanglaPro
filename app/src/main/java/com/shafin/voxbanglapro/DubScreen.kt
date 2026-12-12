package com.shafin.voxbanglapro

import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

@Composable
fun DubScreen(vm: VoxVM) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.pickVideo(uri) }
    val idle = vm.busy == null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("AI Video Dubbing", "English MP4 to natural Bangla - BGM & SFX preserved") }
        item {
            GlassCard {
                Label("1 - SOURCE VIDEO")
                Text(vm.dubName ?: "No video selected", color = C.White, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Pick MP4", { picker.launch("video/*") }, Modifier.weight(1f), icon = Icons.Rounded.VideoFile, filled = false, enabled = idle)
                    PillButton("Analyze", { vm.analyze() }, Modifier.weight(1f), icon = Icons.Rounded.AutoAwesome, enabled = idle && vm.dubFile != null)
                }
                Spacer(Modifier.height(14.dp))
                VoicePicker(vm)
            }
        }
        if (vm.segs.isNotEmpty()) {
            item { Text("2 - Bangla script (${vm.segs.size} segments)", color = C.White, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            itemsIndexed(vm.segs) { i, s ->
                GlassCard(pad = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("%.1f - %.1fs".format(s.start, s.end), color = C.Silver, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        VChip(s.emotion, true) { vm.segs[i] = s.copy(emotion = EMOTIONS[(EMOTIONS.indexOf(s.emotion) + 1) % EMOTIONS.size]) }
                    }
                    Text(s.en, color = C.Silver, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
                    OutlinedTextField(s.bn, { vm.segs[i] = s.copy(bn = it) }, modifier = Modifier.fillMaxWidth(), colors = fieldColors())
                }
            }
            item {
                GlassCard {
                    Label("3 - STUDIO MIXER")
                    LabeledSlider("Voice volume", "${(vm.voiceVol * 100).roundToInt()}%", vm.voiceVol, 0f..2f) { vm.voiceVol = it }
                    LabeledSlider("Background BGM / SFX volume", "${(vm.bgmVol * 100).roundToInt()}%", vm.bgmVol, 0f..2f) { vm.bgmVol = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Auto-ducking", color = C.White, fontSize = 14.sp)
                            Text("Lowers BGM while speaking, restores in pauses", color = C.Silver, fontSize = 11.sp)
                        }
                        VSwitch(vm.duck) { vm.duck = it }
                    }
                    Spacer(Modifier.height(12.dp))
                    PillButton("Render dubbed video", { vm.render() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Movie, enabled = idle, busy = !idle)
                }
            }
        }
        val out = vm.dubOut
        if (out != null) {
            item {
                GlassCard {
                    Label("PREVIEW")
                    AndroidView(
                        factory = { c -> VideoView(c).also { v -> val mc = MediaController(c); mc.setAnchorView(v); v.setMediaController(mc) } },
                        update = { v -> if (v.tag != out.absolutePath) { v.tag = out.absolutePath; v.setVideoPath(out.absolutePath); v.seekTo(1) } },
                        modifier = Modifier.fillMaxWidth().height(220.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    PillButton("Save MP4 to Downloads", { vm.saveDub() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Download, filled = false, enabled = idle)
                }
            }
        }
        item { Spacer(Modifier.height(90.dp)) }
    }
}
