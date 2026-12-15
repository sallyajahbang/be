package com.sally.javalauncher.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen() {
    var ramAllocationMb by remember { mutableFloatStateOf(1024f) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Pengaturan",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        ListItem(
            headlineContent = { Text("Alokasi RAM") },
            supportingContent = { Text("${ramAllocationMb.toInt()} MB") }
        )
        Slider(
            value = ramAllocationMb,
            onValueChange = { ramAllocationMb = it },
            valueRange = 512f..4096f,
            steps = 6,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        ListItem(
            headlineContent = { Text("Renderer") },
            supportingContent = { Text("OpenGL ES (default) — opsi Vulkan/ANGLE menyusul") }
        )
        ListItem(
            headlineContent = { Text("Kontrol Layar Sentuh") },
            supportingContent = { Text("Atur posisi tombol virtual (joystick, jump, inventory)") }
        )
    }
}
