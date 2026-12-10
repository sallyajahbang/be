package com.contoh.tgclient.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

// Palet "Sally": biru lavender sebagai warna utama, ungu sebagai pendamping, dan hijau mint sebagai aksen.
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9AB6FF),
    onPrimary = Color(0xFF0A1B45),
    primaryContainer = Color(0xFF2A3D74),
    onPrimaryContainer = Color(0xFFDCE4FF),
    secondary = Color(0xFFC6B9FF),
    onSecondary = Color(0xFF2B2160),
    secondaryContainer = Color(0xFF403879),
    onSecondaryContainer = Color(0xFFE6DEFF),
    tertiary = Color(0xFF7FD9C4),
    onTertiary = Color(0xFF00382E),
    tertiaryContainer = Color(0xFF1F4F43),
    onTertiaryContainer = Color(0xFFA0F5DE),
    background = Color(0xFF0D1015),
    onBackground = Color(0xFFE6E9F2),
    surface = Color(0xFF12161D),
    onSurface = Color(0xFFE6E9F2),
    surfaceVariant = Color(0xFF232A36),
    onSurfaceVariant = Color(0xFF9EA7B9),
    outline = Color(0xFF5E6778),
    outlineVariant = Color(0xFF2E3543),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF5C0E0A),
    errorContainer = Color(0xFF5C1E1A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainerLowest = Color(0xFF0A0C10),
    surfaceContainerLow = Color(0xFF151A22),
    surfaceContainer = Color(0xFF1A1F28),
    surfaceContainerHigh = Color(0xFF222934),
    surfaceContainerHighest = Color(0xFF2B3340),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF3A5BC7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE4FF),
    onPrimaryContainer = Color(0xFF0E2A6B),
    secondary = Color(0xFF5B4BB0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6DEFF),
    onSecondaryContainer = Color(0xFF220F5C),
    tertiary = Color(0xFF00897B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFA0F5DE),
    onTertiaryContainer = Color(0xFF00201A),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF181C24),
    surface = Color(0xFFFBFCFF),
    onSurface = Color(0xFF181C24),
    surfaceVariant = Color(0xFFE1E5EE),
    onSurfaceVariant = Color(0xFF454C5C),
    outline = Color(0xFF747C8C),
    outlineVariant = Color(0xFFC5CBD8),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F9),
    surfaceContainer = Color(0xFFEDF0F6),
    surfaceContainerHigh = Color(0xFFE6E9F1),
    surfaceContainerHighest = Color(0xFFDFE3EC),
)

// Sudut membulat yang lebih lembut daripada default Material 3
val SallyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun SallyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Material You: warna mengikuti wallpaper di Android 12+, palet Sally dipakai sebagai cadangan
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = SallyTypography,
        shapes = SallyShapes,
        content = content,
    )
}
