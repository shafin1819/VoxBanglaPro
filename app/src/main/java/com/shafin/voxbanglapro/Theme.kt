package com.shafin.voxbanglapro

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object C {
    val Obsidian = Color(0xFF09090B)
    val Card = Color(0xFF131318)
    val Border = Color(0xFF27272F)
    val Crimson = Color(0xFFE50914)
    val Coral = Color(0xFFFF3B47)
    val White = Color(0xFFF4F4F6)
    val Silver = Color(0xFFA1A1AA)
    val Green = Color(0xFF22C55E)
}

@Composable
fun VoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Crimson, onPrimary = C.White, secondary = C.Coral,
            background = C.Obsidian, surface = C.Card, onSurface = C.White, onBackground = C.White,
            surfaceVariant = C.Card, onSurfaceVariant = C.Silver, outline = C.Border
        ),
        content = content
    )
}
