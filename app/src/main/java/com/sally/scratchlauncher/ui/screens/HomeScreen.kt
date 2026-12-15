package com.sally.scratchlauncher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sally.scratchlauncher.core.LaunchController
import com.sally.scratchlauncher.core.LaunchState
import com.sally.scratchlauncher.core.SelectedVersionHolder
import com.sally.scratchlauncher.core.download.GameFilesInstaller
import com.sally.scratchlauncher.core.download.InstallProgress
import com.sally.scratchlauncher.core.download.VersionDetailRepository
import kotlinx.coroutines.launch

/**
 * Landing screen: shows the selected version + a Play button that drives
 * the real install pipeline (GameFilesInstaller via LaunchController).
 * The final native launch step is still a stub — see JvmBridge — so Play
 * will visibly report "install complete, native launch not implemented"
 * rather than silently doing nothing.
 */
@Composable
fun HomeScreen(onOpenVersions: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedVersion by SelectedVersionHolder.selected

    var isBusy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("No version selected") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Scratch MC Launcher", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.padding(8.dp))
        Text(text = selectedVersion?.id ?: statusText)
        if (isBusy) {
            Spacer(modifier = Modifier.padding(4.dp))
            Text(text = statusText, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(modifier = Modifier.padding(16.dp))

        OutlinedButton(onClick = onOpenVersions, enabled = !isBusy) {
            Text("Select / Install Version")
        }

        Spacer(modifier = Modifier.padding(8.dp))

        Button(
            enabled = !isBusy,
            onClick = {
                val version = selectedVersion
                if (version == null) {
                    statusText = "Pick a version first"
                    return@Button
                }
                isBusy = true
                scope.launch {
                    val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
                    val installer = GameFilesInstaller(
                        baseDir = baseDir,
                        detailRepository = VersionDetailRepository(baseDir)
                    )
                    val controller = LaunchController(installer)
                    controller.launch(version) { state ->
                        statusText = when (state) {
                            is LaunchState.Installing -> describeProgress(state.progress)
                            is LaunchState.ReadyToLaunch ->
                                "Files ready (${state.installed.libraryJars.size} libraries). Starting..."
                            is LaunchState.NativeLaunchUnavailable ->
                                "Downloaded OK. Native JVM/GL launch not implemented yet " +
                                    "(see core/jvm/JvmBridge.kt)."
                            is LaunchState.Error ->
                                "Error: ${state.error.message}"
                        }
                        if (state is LaunchState.NativeLaunchUnavailable || state is LaunchState.Error) {
                            isBusy = false
                        }
                    }
                }
            }
        ) {
            if (isBusy) {
                CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
            }
            Text("Play")
        }
    }
}

private fun describeProgress(progress: InstallProgress): String = when (progress) {
    is InstallProgress.Stage -> progress.name
    is InstallProgress.FileProgress ->
        "${progress.completed}/${progress.total}: ${progress.current}"
    is InstallProgress.Failed -> "Failed: ${progress.error.message}"
    InstallProgress.Done -> "Download complete"
}
