package com.shafin.voxbanglapro

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

@Composable
private fun Gauge(label: String, value: String, frac: Float) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = C.Silver, fontSize = 13.sp); Text(value, color = C.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(5.dp))
        MeterBar(frac)
    }
}

@Composable
fun SystemScreen(vm: VoxVM) {
    LaunchedEffect(vm.serverUrl) { while (true) { vm.pollHealth(); delay(10_000) } }
    val h = vm.health
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Header("Studio System", "Live server health - ${vm.serverUrl}") }
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (h != null) C.Green else C.Crimson))
                    Spacer(Modifier.width(8.dp))
                    Text(if (h != null) "Online - v${h.optString("version")} - up ${h.optInt("uptime_s") / 60} min" else "Unreachable or sleeping", color = C.White, fontWeight = FontWeight.SemiBold)
                }
                if (h == null) Text(vm.healthErr ?: "Checking…", color = C.Silver, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(12.dp))
                PillButton("Wake up server", { vm.wake() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Bolt, enabled = vm.busy == null, busy = vm.busy != null)
            }
        }
        if (h != null) {
            item {
                GlassCard {
                    Label("RESOURCES")
                    Gauge("CPU", "%.0f%%".format(h.optDouble("cpu_pct")), (h.optDouble("cpu_pct") / 100).toFloat())
                    Gauge("RAM", "%.0f / %.0f MB".format(h.optDouble("ram_used_mb"), h.optDouble("ram_limit_mb")), (h.optDouble("ram_pct") / 100).toFloat())
                    val total = h.optDouble("disk_total_gb"); val free = h.optDouble("disk_free_gb")
                    Gauge("Storage", "%.1f GB free of %.1f".format(free, total), if (total > 0) ((total - free) / total).toFloat() else 0f)
                    Text("Voices stored on server: ${h.optInt("voices_stored")}", color = C.Silver, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item {
                GlassCard {
                    Label("ENGINES")
                    val eng = h.optJSONObject("engines")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        eng?.keys()?.asSequence()?.toList()?.forEach { k ->
                            val v = eng.get(k)
                            val good = v == true || v == "loaded" || v == "idle"
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(if (good) C.Green else C.Crimson))
                                Spacer(Modifier.width(8.dp))
                                Text("$k: $v", color = C.White, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(90.dp)) }
    }
}
