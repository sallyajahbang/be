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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sally.javalauncher.ui.viewmodel.VersionRowState
import com.sally.javalauncher.ui.viewmodel.VersionsViewModel

/**
 * UI murni: semua state (daftar versi, status download) dan proses download
 * sebenarnya hidup di VersionsViewModel, bukan di sini. Jadi pindah tab lewat
 * bottom nav tidak membatalkan download yang sedang jalan ataupun bikin
 * daftar versi ke-fetch ulang — lihat komen di VersionsViewModel.
 */
@Composable
fun VersionsScreen(viewModel: VersionsViewModel = viewModel()) {
    val versions = viewModel.versions
    val loadError = viewModel.loadError
    val rowStates = viewModel.rowStates

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Versi Minecraft",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        when {
            loadError != null -> Column {
                Text(
                    "Gagal memuat daftar versi: $loadError",
                    color = MaterialTheme.colorScheme.error
                )
                TextButton(onClick = { viewModel.retryLoad() }) { Text("Coba lagi") }
            }

            versions == null -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.padding(32.dp))
            }

            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(versions, key = { it.id }) { version ->
                    val state = rowStates[version.id] ?: VersionRowState.NotInstalled

                    Card(modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(version.id) },
                            supportingContent = {
                                when (state) {
                                    is VersionRowState.Installing -> Column {
                                        Text(state.label, style = MaterialTheme.typography.bodySmall)
                                        LinearProgressIndicator(
                                            progress = {
                                                if (state.total > 0) state.done / state.total.toFloat() else 0f
                                            },
                                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                        )
                                    }
                                    is VersionRowState.Error -> Text(
                                        "Gagal: ${state.message}",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    else -> Text(version.type)
                                }
                            },
                            trailingContent = {
                                when (state) {
                                    VersionRowState.NotInstalled, is VersionRowState.Error -> IconButton(
                                        onClick = { viewModel.install(version) }
                                    ) {
                                        Icon(Icons.Filled.Download, contentDescription = "Unduh ${version.id}")
                                    }
                                    VersionRowState.Installed -> Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = "Terpasang",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    is VersionRowState.Installing -> CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
