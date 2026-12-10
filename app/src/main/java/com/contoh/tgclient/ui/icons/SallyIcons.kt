package com.contoh.tgclient.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

// Ikon custom bergaya garis (outline) dengan ujung membulat, dibuat dari path sendiri.
// Warna ikon diatur lewat tint saat dipakai.
private fun strokeIcon(name: String, vararg paths: String): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
    paths.forEach { data ->
        builder.addPath(
            pathData = addPathNodes(data),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return builder.build()
}

object SallyIcons {
    val Back: ImageVector by lazy {
        strokeIcon("Back", "M15 5.5L8.5 12L15 18.5")
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send", "M4 11.5L20 4L15 20L11.5 13.5Z", "M20 4L11.5 13.5")
    }

    val Archive: ImageVector by lazy {
        strokeIcon("Archive", "M4 6.5H20V9.5H4Z", "M5.5 9.5V19H18.5V9.5", "M10 13.5H14")
    }

    val Chat: ImageVector by lazy {
        strokeIcon(
            "Chat",
            "M5 5H19A1 1 0 0 1 20 6V15A1 1 0 0 1 19 16H11L7 19V16H5A1 1 0 0 1 4 15V6A1 1 0 0 1 5 5Z",
        )
    }

    val Logout: ImageVector by lazy {
        strokeIcon("Logout", "M14 4.5H17.5A2 2 0 0 1 19.5 6.5V17.5A2 2 0 0 1 17.5 19.5H14", "M10 8L6 12L10 16", "M6 12H15")
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play", "M8 5.5V18.5L18.5 12Z")
    }

    val Document: ImageVector by lazy {
        strokeIcon("Document", "M7 3H14L19 8V21H7Z", "M14 3V8H19", "M10 13H15", "M10 17H15")
    }

    val DoubleCheck: ImageVector by lazy {
        strokeIcon("DoubleCheck", "M2.5 12.5L7 17L14.5 8", "M9 16.5L10 17.5L21.5 6")
    }

    val Clock: ImageVector by lazy {
        strokeIcon("Clock", "M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4Z", "M12 8V12.5L15 14.5")
    }

    val Error: ImageVector by lazy {
        strokeIcon("Error", "M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4Z", "M12 8V13", "M12 16V16.01")
    }

    val Topic: ImageVector by lazy {
        strokeIcon("Topic", "M9.5 4L7.5 20", "M16.5 4L14.5 20", "M4.5 9.5H19.5", "M3.5 15H18.5")
    }

    val Pin: ImageVector by lazy {
        strokeIcon("Pin", "M9.5 4.5H14.5L13.7 9.5L16.5 12.5H7.5L10.3 9.5Z", "M12 12.5V20")
    }

    val Mute: ImageVector by lazy {
        strokeIcon("Mute", "M7.5 15V11A4.5 4.5 0 0 1 16.5 11V15L18 17H6Z", "M10.5 20H13.5", "M4.5 4.5L19.5 19.5")
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock", "M7 11H17V19H7Z", "M9 11V8A3 3 0 0 1 15 8V11")
    }
}
