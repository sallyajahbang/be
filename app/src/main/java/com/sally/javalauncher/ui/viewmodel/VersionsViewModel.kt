package com.sally.javalauncher.ui.viewmodel

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sally.javalauncher.core.GameDirectory
import com.sally.javalauncher.core.mojang.InstallStep
import com.sally.javalauncher.core.mojang.MojangRepository
import com.sally.javalauncher.core.mojang.VersionInstaller
import com.sally.javalauncher.core.mojang.VersionManifestEntry
import kotlinx.coroutines.launch

sealed class VersionRowState {
    data object NotInstalled : VersionRowState()
    data object Installed : VersionRowState()
    data class Installing(val label: String, val done: Int, val total: Int) : VersionRowState()
    data class Error(val message: String) : VersionRowState()
}

/**
 * Scope-nya viewModelScope (bukan scope Composable), dan instance-nya
 * diambil lewat viewModel() di dalam NavHost — jadi otomatis ke-bind ke
 * NavBackStackEntry tab "Versi", bukan ke composable-nya langsung. Berkat
 * saveState/restoreState di bottom nav (lihat MainActivity), ViewModelStore
 * entry itu tidak dibuang cuma karena pindah tab, jadi:
 *  - daftar versi tidak di-fetch ulang tiap balik ke tab ini
 *  - proses download yang sedang jalan TIDAK ikut ke-cancel saat tab lain
 *    dibuka, karena viewModelScope cuma dibatalkan saat ViewModel ini
 *    benar-benar dibersihkan (bukan saat UI-nya lagi tidak ditampilkan)
 */
class VersionsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MojangRepository()
    private val gameDirectory = GameDirectory(application)
    private val installer = VersionInstaller(gameDirectory, repository)

    var versions by mutableStateOf<List<VersionManifestEntry>?>(null)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    val rowStates = mutableStateMapOf<String, VersionRowState>()

    init {
        loadManifest()
    }

    fun retryLoad() {
        loadError = null
        versions = null
        loadManifest()
    }

    fun install(entry: VersionManifestEntry) {
        // Sudah ada proses jalan buat versi ini, jangan dobel-launch kalau
        // tombol ke-tap lagi (mis. karena recomposition).
        if (rowStates[entry.id] is VersionRowState.Installing) return

        rowStates[entry.id] = VersionRowState.Installing("Menyiapkan...", 0, 1)
        viewModelScope.launch {
            try {
                installer.install(entry) { step ->
                    rowStates[entry.id] = when (step) {
                        is InstallStep.Downloading ->
                            VersionRowState.Installing(step.label, step.doneCount, step.totalCount)
                        InstallStep.Done -> VersionRowState.Installed
                    }
                }
            } catch (e: Exception) {
                rowStates[entry.id] = VersionRowState.Error(e.message ?: "unknown")
            }
        }
    }

    private fun loadManifest() {
        viewModelScope.launch {
            try {
                val manifest = repository.fetchManifest()
                versions = manifest.versions
                manifest.versions.forEach { v ->
                    if (gameDirectory.versionJar(v.id).exists()) {
                        rowStates[v.id] = VersionRowState.Installed
                    }
                }
            } catch (e: Exception) {
                loadError = e.message ?: "Gagal mengambil daftar versi"
            }
        }
    }
}
