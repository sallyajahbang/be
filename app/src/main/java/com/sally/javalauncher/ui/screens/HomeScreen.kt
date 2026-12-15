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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Beranda: ringkasan versi yang dipilih + tombol Play.
 *
 * TODO (tahap engine): onClick Play saat ini cuma placeholder. Nanti di sini
 * yang dipanggil adalah fungsi yang menyiapkan JVM bridge + render surface
 * (lihat com.sally.javalauncher.core) lalu start sesi game.
 */
@Composable
fun HomeScreen() {
    var selectedVersion by remember { mutableStateOf("Belum ada versi terpasang") }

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
            text = selectedVersion,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp)
        )
        Button(
            onClick = { /* TODO: start game session via core engine bridge */ },
            modifier = Modifier
                .width(220.dp)
                .height(56.dp),
            colors = ButtonDefaults.buttonColors()
        ) {
            Text("MAIN", style = MaterialTheme.typography.titleMedium)
        }
    }
}
