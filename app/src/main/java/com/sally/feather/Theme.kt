package com.sally.feather

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold)
)

val IosBlue = Color(0xFF007AFF)

@Composable
fun FeatherTheme(content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        colorScheme = lightColorScheme(primary = IosBlue),
        typography = Typography(
            displaySmall = t.displaySmall.copy(fontFamily = Inter),
            titleLarge = t.titleLarge.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
            titleMedium = t.titleMedium.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
            titleSmall = t.titleSmall.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
            bodyLarge = t.bodyLarge.copy(fontFamily = Inter),
            bodyMedium = t.bodyMedium.copy(fontFamily = Inter),
            bodySmall = t.bodySmall.copy(fontFamily = Inter),
            labelLarge = t.labelLarge.copy(fontFamily = Inter),
            labelMedium = t.labelMedium.copy(fontFamily = Inter),
            labelSmall = t.labelSmall.copy(fontFamily = Inter)
        ),
        content = content
    )
}
