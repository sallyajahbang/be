package com.sally.gallery

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sally.glass.glass

/** Warna aksi berbahaya (hapus). */
val DangerColor = Color(0xFFFF7A7A)

class BarAction(
    val icon: GIcon,
    val label: String,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Toolbar aksi berbentuk pil dengan latar blur, gayanya sama dengan tab bar.
 * Dipakai di viewer (hapus, bagikan, wallpaper) dan menggantikan tab bar saat multi-select.
 */
@Composable
fun ActionBar(actions: List<BarAction>, modifier: Modifier = Modifier) {
    val pill = RoundedCornerShape(50)
    Row(
        modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 10.dp)
            .clip(pill)
            .glass(pill, Color(0x99000000))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        actions.forEach { ActionBarItem(it) }
    }
}

@Composable
private fun ActionBarItem(action: BarAction) {
    val c = galleryColors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "barItem",
    )
    val tint = if (action.danger) DangerColor else c.text

    Column(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (action.enabled) 1f else 0.35f)
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = action.enabled,
                onClick = action.onClick,
            )
            .padding(horizontal = 18.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GalleryIcon(icon = action.icon, tint = tint, iconSize = 20.dp)
        Spacer(Modifier.height(2.dp))
        BasicText(
            text = action.label,
            style = TextStyle(color = tint, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}
