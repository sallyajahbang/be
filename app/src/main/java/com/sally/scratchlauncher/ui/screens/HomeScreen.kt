package com.sally.scratchlauncher.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Landing screen: shows selected version + a Play button.
 * Play currently routes into [com.sally.scratchlauncher.core.LaunchController],
 * which is the piece that still needs a real JVM + GL translation backend
 * wired in (see core/README.md).
 */
@Composable
fun HomeScreen(onOpenVersions: () -> Unit) {
    var selectedVersion by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("No version selected") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Scratch MC Launcher", style = androidx.compose.material3.MaterialTheme.typography.headlineMedium)
        androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(8.dp))
        Text(text = selectedVersion ?: status)

        androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(16.dp))

        OutlinedButton(onClick = onOpenVersions) {
            Text("Select / Install Version")
        }

        androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(8.dp))

        Button(
            onClick = {
                status = if (selectedVersion == null) {
                    "Pick a version first"
                } else {
                    "Launch pipeline not wired yet — see core/LaunchController"
                }
            }
        ) {
            Text("Play")
        }
    }
}
