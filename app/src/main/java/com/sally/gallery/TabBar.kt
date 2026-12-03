package com.sally.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sally.glass.glass

enum class GalleryTab(val label: String) { PHOTOS("Foto"), FOLDERS("Folder") }

/** Ruang yang dipakai tab bar di atas navigation bar; grid memberi jarak sebesar ini. */
val TabBarSpace = 64.dp

/** Tab bar mengambang berbentuk pil dengan latar blur. */
@Composable
fun GalleryTabBar(selected: GalleryTab, onSelect: (GalleryTab) -> Unit, modifier: Modifier = Modifier) {
    val c = galleryColors
    val pill = RoundedCornerShape(50)
    Row(
        modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 10.dp)
            .clip(pill)
            .glass(pill, Color(0x99000000))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GalleryTab.entries.forEach { tab ->
            val active = tab == selected
            BasicText(
                text = tab.label,
                modifier = Modifier
                    .clip(pill)
                    .background(if (active) c.accent else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(tab) },
                    )
                    .padding(horizontal = 26.dp, vertical = 10.dp),
                style = TextStyle(
                    color = if (active) Color(0xFF08131C) else c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
    }
}
