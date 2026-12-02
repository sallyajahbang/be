package com.sally.gallery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.spacedBy
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

private val FILTERS: List<Pair<String, MediaKind?>> = listOf(
    "Semua" to null,
    "Foto" to MediaKind.IMAGE,
    "GIF" to MediaKind.GIF,
    "Video" to MediaKind.VIDEO,
    "RAW" to MediaKind.RAW,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(items: List<MediaItem>, onOpen: (List<MediaItem>, Int) -> Unit) {
    var filter by rememberSaveable { mutableStateOf<MediaKind?>(null) }
    val visible = remember(items, filter) {
        if (filter == null) items else items.filter { it.kind == filter }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FILTERS.forEach { (label, kind) ->
                FilterChip(
                    selected = filter == kind,
                    onClick = { filter = kind },
                    label = { Text(label) },
                )
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(visible, key = { _, item -> item.uri.toString() }) { index, item ->
                MediaTile(item) { onOpen(visible, index) }
            }
        }
    }
}

@Composable
private fun MediaTile(item: MediaItem, onClick: () -> Unit) {
    Box(
        Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        if (item.kind == MediaKind.RAW) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("RAW", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            AsyncImage(
                model = item.uri,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val badge = when (item.kind) {
            MediaKind.VIDEO -> "▶"
            MediaKind.GIF -> "GIF"
            MediaKind.RAW -> "RAW"
            MediaKind.IMAGE -> null
        }
        if (badge != null) {
            Text(
                text = badge,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}
