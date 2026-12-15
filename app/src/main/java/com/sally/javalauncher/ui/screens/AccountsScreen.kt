package com.sally.javalauncher.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Login akun. Dua jalur yang biasa dipakai launcher sejenis:
 *  - Microsoft OAuth device-code flow (buat main online, perlu akun berbayar)
 *  - Profil offline/cracked (nama username bebas, cuma buat singleplayer/server
 *    yang mengizinkan offline mode)
 *
 * Belum diimplementasi — ini placeholder UI, logic OAuth & token storage masuk
 * ke package core/ nanti.
 */
@Composable
fun AccountsScreen() {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Akun",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 16.dp)
        )
        Button(
            onClick = { /* TODO: mulai Microsoft OAuth device-code flow */ },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Login dengan Microsoft")
        }
        OutlinedButton(
            onClick = { /* TODO: buat profil offline */ },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) {
            Text("Tambah Profil Offline")
        }
    }
}
