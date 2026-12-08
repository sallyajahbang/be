package com.sally.feather

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

// Ikon garis buatan sendiri, bergaya tipis dan membulat.
private fun line(name: String, data: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()

object FIcons {
    val Back = line("Back", "M15 4 L7 12 L15 20")
    val Forward = line("Forward", "M9 4 L17 12 L9 20")
    val Home = line("Home", "M3 11 L12 3.5 L21 11 M5.5 9.5 V20 H10 V14.5 H14 V20 H18.5 V9.5")
    val Reload = line("Reload", "M19.5 12 A7.5 7.5 0 1 1 16.5 6 M16.8 2.5 V6.4 H12.9")
    val Tabs = line("Tabs", "M8 8 H20 V20 H8 Z M16 8 V4 H4 V16 H8")
    val More = line("More", "M5 12 h0.01 M12 12 h0.01 M19 12 h0.01")
    val Plus = line("Plus", "M12 5 V19 M5 12 H19")
    val Close = line("Close", "M6 6 L18 18 M18 6 L6 18")
    val Undo = line("Undo", "M8 5 L4 9 L8 13 M4 9 H14 A5.5 5.5 0 0 1 14 20 H9")
    val Clock = line("Clock", "M12 3 A9 9 0 1 1 11.99 3 Z M12 7.5 V12 L15.5 14")
    val Download = line("Download", "M12 3.5 V15 M7 10.5 L12 15.5 L17 10.5 M4.5 20 H19.5")
    val Settings = line("Settings", "M4 7 H14 M18 7 H20 M16 5 V9 M4 17 H6 M10 17 H20 M8 15 V19")
    val Copy = line("Copy", "M9 9 H20 V20 H9 Z M15 9 V4 H4 V15 H9")
    val Share = line("Share", "M12 3 V15 M8 7 L12 3 L16 7 M8 11 H5 V21 H19 V11 H16")
    val Trash = line("Trash", "M4 6.5 H20 M9 6.5 V4 H15 V6.5 M6.5 6.5 L7.5 20 H16.5 L17.5 6.5")
    val Open = line("Open", "M13 4 H20 V11 M20 4 L11 13 M18 14 V20 H4 V6 H10")
}
