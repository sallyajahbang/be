package com.sally.javalauncher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.launch.GameLauncher
import com.sally.javalauncher.core.launch.LaunchOptions
import com.sally.javalauncher.core.launch.LaunchResult
import com.sally.javalauncher.core.mojang.MojangRepository
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Beranda: pilih versi terpasang + tombol Play yang benar-benar memanggil
 * GameLauncher end-to-end (fetch detail -> susun argumen -> NativeBridge).
 *
 * Hasilnya saat ini SELALU gagal dengan pesan "native bridge belum
 * mengimplementasikan JVM" — itu diharapkan, lihat komentar di GameLauncher.
 * Yang penting: semua bagian sebelum titik itu (classpath, argumen, deteksi
 * versi terpasang) sudah bisa dicoba dan benar.
 */
@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val gameDirectory = remember { GameDirectory(context) }
    val repository = remember { MojangRepository() }
    val launcher = remember { GameLauncher(gameDirectory, repository) }

    var installedVersions by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedVersion by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var launching by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        installedVersions = gameDirectory.installedVersionIds()
        selectedVersion = installedVersions.firstOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Sally Java Launcher",
            style = MaterialTheme.typography.headlineMedium
        )
        Text(
            text = selectedVersion ?: "Belum ada versi terpasang — unduh dulu di tab Versi",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
        )
        statusMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
        Button(
            enabled = selectedVersion != null && !launching,
            onClick = {
                val versionId = selectedVersion ?: return@Button
                launching = true
                statusMessage = null
                scope.launch {
                    try {
                        val manifest = repository.fetchManifest()
                        val entry = manifest.versions.first { it.id == versionId }
                        val result = launcher.launch(
                            entry,
                            LaunchOptions(
                                username = "Player",
                                uuid = UUID.nameUUIDFromBytes("OfflinePlayer:Player".toByteArray()).toString()
                            )
                        )
                        statusMessage = when (result) {
                            LaunchResult.Started -> "Game dimulai"
                            is LaunchResult.Error -> result.message
                        }
                    } catch (e: Exception) {
                        statusMessage = e.message ?: "Gagal memulai game"
                    } finally {
                        launching = false
                    }
                }
            },
            modifier = Modifier
                .width(220.dp)
                .height(56.dp),
            colors = ButtonDefaults.buttonColors()
        ) {
            Text(if (launching) "MEMULAI..." else "MAIN", style = MaterialTheme.typography.titleMedium)
        }
    }
}
