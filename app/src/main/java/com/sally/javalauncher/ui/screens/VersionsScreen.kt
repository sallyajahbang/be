package com.sally.javalauncher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.mojang.InstallStep
import com.sally.javalauncher.core.mojang.MojangRepository
import com.sally.javalauncher.core.mojang.VersionInstaller
import com.sally.javalauncher.core.mojang.VersionManifestEntry
import kotlinx.coroutines.launch

private sealed class RowState {
    data object NotInstalled : RowState()
    data object Installed : RowState()
    data class Installing(val label: String, val done: Int, val total: Int) : RowState()
    data class Error(val message: String) : RowState()
}

@Composable
fun VersionsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val repository = remember { MojangRepository() }
    val gameDirectory = remember { GameDirectory(context) }
    val installer = remember { VersionInstaller(gameDirectory, repository) }

    var versions by remember { mutableStateOf<List<VersionManifestEntry>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val rowStates = remember { mutableStateMapOf<String, RowState>() }

    LaunchedEffect(Unit) {
        try {
            val manifest = repository.fetchManifest()
            versions = manifest.versions
            // Tandai versi yang file jar-nya sudah ada sebagai Installed
            manifest.versions.forEach { v ->
                if (gameDirectory.versionJar(v.id).exists()) {
                    rowStates[v.id] = RowState.Installed
                }
            }
        } catch (e: Exception) {
            loadError = e.message ?: "Gagal mengambil daftar versi"
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Versi Minecraft",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        when {
            loadError != null -> Text(
                "Gagal memuat daftar versi: $loadError",
                color = MaterialTheme.colorScheme.error
            )

            versions == null -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.padding(32.dp))
            }

            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(versions!!, key = { it.id }) { version ->
                    val state = rowStates[version.id] ?: RowState.NotInstalled

                    Card(modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(version.id) },
                            supportingContent = {
                                when (state) {
                                    is RowState.Installing -> Column {
                                        Text(state.label, style = MaterialTheme.typography.bodySmall)
                                        LinearProgressIndicator(
                                            progress = {
                                                if (state.total > 0) state.done / state.total.toFloat() else 0f
                                            },
                                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                        )
                                    }
                                    is RowState.Error -> Text(
                                        "Gagal: ${state.message}",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    else -> Text(version.type)
                                }
                            },
                            trailingContent = {
                                when (state) {
                                    RowState.NotInstalled, is RowState.Error -> IconButton(onClick = {
                                        rowStates[version.id] = RowState.Installing("Menyiapkan...", 0, 1)
                                        scope.launch {
                                            try {
                                                installer.install(version) { step ->
                                                    rowStates[version.id] = when (step) {
                                                        is InstallStep.Downloading ->
                                                            RowState.Installing(step.label, step.doneCount, step.totalCount)
                                                        InstallStep.Done -> RowState.Installed
                                                    }
                                                }
                                            } catch (e: Exception) {
                                                rowStates[version.id] = RowState.Error(e.message ?: "unknown")
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Filled.Download, contentDescription = "Unduh ${version.id}")
                                    }
                                    RowState.Installed -> Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = "Terpasang",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    is RowState.Installing -> CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
