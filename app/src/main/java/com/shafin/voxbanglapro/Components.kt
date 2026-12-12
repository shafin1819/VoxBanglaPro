package com.shafin.voxbanglapro

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.sin

fun fmtMs(ms: Int): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

@Composable
fun GlassCard(modifier: Modifier = Modifier, pad: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(C.Card)
            .drawBehind {
                drawRect(Brush.radialGradient(listOf(C.Crimson.copy(alpha = 0.16f), Color.Transparent), center = Offset(0f, 0f), radius = size.width * 0.75f))
            }
            .border(1.dp, C.Border, shape).padding(pad),
        content = content
    )
}

@Composable
fun Header(title: String, sub: String) {
    Column(Modifier.padding(bottom = 4.dp)) {
        Text(title, color = C.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(sub, color = C.Silver, fontSize = 13.sp)
    }
}

@Composable
fun Label(text: String) = Text(text, color = C.Silver, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))

@Composable
fun PillButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null,
    enabled: Boolean = true, filled: Boolean = true, busy: Boolean = false, small: Boolean = false
) {
    val fill = if (filled) Brush.horizontalGradient(listOf(C.Crimson, C.Coral)) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
    Row(
        modifier.height(if (small) 38.dp else 48.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(fill)
            .then(if (!filled) Modifier.border(1.dp, C.Crimson, CircleShape) else Modifier)
            .clickable(enabled = enabled && !busy, onClick = onClick)
            .padding(horizontal = if (small) 14.dp else 22.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = C.White, strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, null, tint = C.White, modifier = Modifier.size(if (small) 16.dp else 20.dp))
        if (busy || icon != null) Spacer(Modifier.width(8.dp))
        Text(text, color = C.White, fontWeight = FontWeight.SemiBold, fontSize = if (small) 13.sp else 15.sp, maxLines = 1)
    }
}

@Composable
fun VChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(if (selected) C.Crimson.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (selected) C.Crimson else C.Border, CircleShape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)
    ) { Text(text, color = if (selected) C.Coral else C.Silver, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
}

@Composable
fun MeterBar(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(C.Border)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0f, 1f)).clip(CircleShape).background(Brush.horizontalGradient(listOf(C.Crimson, C.Coral))))
    }
}

@Composable
fun LabeledSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = C.Silver, fontSize = 13.sp)
            Text(valueText, color = C.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(value, onChange, valueRange = range, steps = steps,
            colors = SliderDefaults.colors(thumbColor = C.Coral, activeTrackColor = C.Crimson, inactiveTrackColor = C.Border))
    }
}

@Composable
fun VSwitch(checked: Boolean, onChange: (Boolean) -> Unit) = Switch(
    checked, onChange,
    colors = SwitchDefaults.colors(checkedThumbColor = C.White, checkedTrackColor = C.Crimson, uncheckedThumbColor = C.Silver, uncheckedTrackColor = C.Border, uncheckedBorderColor = C.Border)
)

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = C.White, unfocusedTextColor = C.White, focusedBorderColor = C.Crimson, unfocusedBorderColor = C.Border,
    cursorColor = C.Coral, focusedLabelColor = C.Coral, unfocusedLabelColor = C.Silver,
    focusedPlaceholderColor = C.Silver, unfocusedPlaceholderColor = C.Silver
)

/** Glowing crimson-to-coral bars. Live levels when provided, animated idle shimmer otherwise. */
@Composable
fun Waveform(levels: List<Float>, modifier: Modifier = Modifier, bars: Int = 48) {
    val inf = rememberInfiniteTransition(label = "wave")
    val phase by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "phase")
    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        val step = size.width / bars
        val bw = step * 0.56f
        val cy = size.height / 2f
        for (i in 0 until bars) {
            val idx = levels.size - bars + i
            val v = if (levels.isNotEmpty()) (if (idx >= 0) levels[idx] else 0f)
            else 0.16f + 0.12f * (sin((phase + i * 0.09f) * 6.2831855f) * 0.5f + 0.5f)
            val h = v.coerceIn(0.05f, 1f) * size.height
            val x = i * step + (step - bw) / 2f
            drawRoundRect(C.Crimson.copy(alpha = 0.16f), Offset(x - bw * 0.5f, cy - h / 2f - 3f), Size(bw * 2f, h + 6f), CornerRadius(bw))
            drawRoundRect(Brush.verticalGradient(listOf(C.Coral, C.Crimson)), Offset(x, cy - h / 2f), Size(bw, h), CornerRadius(bw / 2f))
        }
    }
}

@Composable
fun NavBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf("Voices" to Icons.Rounded.Mic, "TTS" to Icons.Rounded.GraphicEq, "Dub" to Icons.Rounded.Movie, "System" to Icons.Rounded.Dns)
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(shape).background(C.Card).border(1.dp, C.Border, shape).padding(6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        items.forEachIndexed { i, (label, icon) ->
            val sel = i == selected
            val bg by animateColorAsState(if (sel) C.Crimson.copy(alpha = 0.22f) else Color.Transparent, label = "bg")
            val tint by animateColorAsState(if (sel) C.Coral else C.Silver, label = "tint")
            Row(
                Modifier.clip(CircleShape).background(bg).clickable { onSelect(i) }
                    .padding(horizontal = 16.dp, vertical = 10.dp).animateContentSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, label, tint = tint)
                AnimatedVisibility(sel) { Text(label, color = tint, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp)) }
            }
        }
    }
}

/** Floating studio player with live seekbar. */
@Composable
fun PlayerBar(p: AudioPlayer) {
    LaunchedEffect(p.playing) { while (p.playing) { p.tick(); delay(150) } }
    GlassCard(Modifier.padding(horizontal = 12.dp), pad = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(C.Crimson, C.Coral))).clickable { p.toggle() },
                contentAlignment = Alignment.Center
            ) { Icon(if (p.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = C.White) }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(p.title, color = C.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Slider(
                    p.pos.toFloat().coerceIn(0f, p.dur.toFloat()), { p.seek(it.toInt()) }, valueRange = 0f..p.dur.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = C.Coral, activeTrackColor = C.Crimson, inactiveTrackColor = C.Border)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtMs(p.pos), color = C.Silver, fontSize = 11.sp); Text(fmtMs(p.dur), color = C.Silver, fontSize = 11.sp)
                }
            }
            IconButton({ p.release() }) { Icon(Icons.Rounded.Close, "Close player", tint = C.Silver) }
        }
    }
}

@Composable
fun BusyBanner(label: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = C.Crimson, trackColor = C.Border)
        Text(
            label, color = C.Silver, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp).clip(CircleShape).background(C.Card).padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}
