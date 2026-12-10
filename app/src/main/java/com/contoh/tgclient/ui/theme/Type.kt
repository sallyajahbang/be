package com.contoh.tgclient.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.sp
import com.contoh.tgclient.R

// Font custom: Plus Jakarta Sans lewat Downloadable Fonts (Google Play Services).
// Jika font belum bisa dimuat, Compose otomatis memakai font sistem.
private val fontProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

private val plusJakarta = GoogleFont("Plus Jakarta Sans")

val SallyFont = FontFamily(
    Font(plusJakarta, fontProvider, FontWeight.Normal),
    Font(plusJakarta, fontProvider, FontWeight.Medium),
    Font(plusJakarta, fontProvider, FontWeight.SemiBold),
    Font(plusJakarta, fontProvider, FontWeight.Bold),
)

val SallyTypography: Typography = with(Typography()) {
    fun TextStyle.family() = copy(fontFamily = SallyFont)
    Typography(
        displayLarge = displayLarge.family(),
        displayMedium = displayMedium.family(),
        displaySmall = displaySmall.family(),
        headlineLarge = headlineLarge.family().copy(fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.family().copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.family().copy(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
        titleLarge = titleLarge.family().copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = titleMedium.family().copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = titleSmall.family().copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = bodyLarge.family().copy(fontSize = 16.sp, lineHeight = 23.sp),
        bodyMedium = bodyMedium.family().copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = bodySmall.family().copy(fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = labelLarge.family().copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
        labelMedium = labelMedium.family().copy(fontWeight = FontWeight.Medium, fontSize = 12.sp),
        labelSmall = labelSmall.family().copy(fontWeight = FontWeight.Medium, fontSize = 11.sp),
    )
}
