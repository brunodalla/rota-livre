package io.github.brunodalla.rotalivre.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Yellow = Color(0xFFFFE600)
val Green = Color(0xFF1F7A3A)
val DarkGreen = Color(0xFF14532A)
val Ink = Color(0xFF1A1A1A)
val Amber = Color(0xFFC9A400)
val Orange = Color(0xFFFB8C00)

@Composable
fun RotaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Green,
            onPrimary = Color.White,
            secondary = Yellow,
            onSecondary = Ink,
            background = Color(0xFFF2F2F2),
            surface = Color.White,
        ),
        content = content,
    )
}
