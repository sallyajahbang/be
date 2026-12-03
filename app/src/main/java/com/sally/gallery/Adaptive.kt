package com.sally.gallery

import android.content.res.Configuration
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Lebar minimum satu sel grid; jumlah kolom mengikuti lebar layar. */
private const val MIN_CELL_DP = 120

/** Ukuran UI yang bergantung pada orientasi/ukuran layar. */
class UiMetrics(
    val columns: Int,
    val toolbarHeight: Dp,
    val toolbarFade: Dp,
    val headerTop: Dp,
    val headerBottom: Dp,
)

@Composable
fun uiMetrics(): UiMetrics {
    val config = LocalConfiguration.current
    val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    return UiMetrics(
        columns = (config.screenWidthDp / MIN_CELL_DP).coerceAtLeast(3),
        toolbarHeight = if (landscape) 48.dp else 56.dp,
        toolbarFade = if (landscape) 8.dp else 16.dp,
        headerTop = if (landscape) 10.dp else 18.dp,
        headerBottom = if (landscape) 6.dp else 8.dp,
    )
}

/** Jarak dari notch dan navigation bar di sisi kiri/kanan (muncul saat landscape). */
@Composable
fun Modifier.sideInsetsPadding(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
