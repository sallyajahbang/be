package com.sally.scratchlauncher.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FB2FF),
    secondary = Color(0xFF9AD1D4),
    background = Color(0xFF121212),
    surface = Color(0xFF1B1B1B),
)

@Composable
fun ScratchLauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = MaterialTheme.typography,
        content = content
    )
}
