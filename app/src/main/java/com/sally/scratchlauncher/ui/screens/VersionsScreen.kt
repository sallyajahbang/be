package com.sally.scratchlauncher.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sally.scratchlauncher.core.SelectedVersionHolder
import com.sally.scratchlauncher.core.download.MojangVersion
import com.sally.scratchlauncher.core.download.VersionManifestRepository

@Composable
fun VersionsScreen(onBack: () -> Unit) {
    var versions by remember { mutableStateOf<List<MojangVersion>>(emptyList()) }
    var loadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            versions = VersionManifestRepository().fetchReleaseVersions()
        } catch (e: Exception) {
            loadError = e.message ?: "Failed to load version list"
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("< Back") }

        when {
            loadError != null -> Text("Error: $loadError")
            versions.isEmpty() -> Text("Loading versions...")
            else -> LazyColumn {
                items(versions) { version ->
                    ListItem(
                        headlineContent = { Text(version.id) },
                        supportingContent = { Text(version.type) },
                        modifier = Modifier.clickable {
                            SelectedVersionHolder.selected.value = version
                            onBack()
                        }
                    )
                }
            }
        }
    }
}
