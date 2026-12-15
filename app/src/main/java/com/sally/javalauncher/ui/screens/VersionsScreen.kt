package com.sally.javalauncher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class MinecraftVersion(val id: String, val type: String, val installed: Boolean)

// Data contoh. Nanti diganti dengan hasil fetch dari version manifest Mojang
// (https://launchermeta.mojang.com/mc/game/version_manifest_v2.json) lewat
// repository di package core/.
private val sampleVersions = listOf(
    MinecraftVersion("1.21.4", "release", installed = false),
    MinecraftVersion("1.20.1", "release", installed = true),
    MinecraftVersion("1.19.4", "release", installed = false),
)

@Composable
fun VersionsScreen() {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Versi Minecraft",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sampleVersions) { version ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(version.id) },
                        supportingContent = { Text(version.type) },
                        trailingContent = {
                            if (!version.installed) {
                                Icon(Icons.Filled.Download, contentDescription = "Unduh ${version.id}")
                            } else {
                                Text("Terpasang", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    )
                }
            }
        }
    }
}
