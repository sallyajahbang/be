package com.sally.rpgplayer

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

private val bg = Color(0xFF191113)
private val card = Color(0xFF2B1F22)
private val pink = Color(0xFFFFB0C8)
private val onPink = Color(0xFF5E1133)
private val deep = Color(0xFF7B2949)
private val light = Color(0xFFFFD9E2)
private val text = Color(0xFFEFDFE1)

val Pink = darkColorScheme(
  primary = pink, onPrimary = onPink, primaryContainer = deep, onPrimaryContainer = light,
  secondary = pink, onSecondary = onPink, secondaryContainer = deep, onSecondaryContainer = light,
  tertiary = pink, onTertiary = onPink, surfaceTint = pink,
  background = bg, onBackground = text, surface = bg, onSurface = text,
  surfaceVariant = card, onSurfaceVariant = Color(0xFFD6C2C5), outline = Color(0xFF9F8C90),
  surfaceContainerLowest = bg, surfaceContainerLow = card, surfaceContainer = card,
  surfaceContainerHigh = card, surfaceContainerHighest = Color(0xFF3D3033)
)
