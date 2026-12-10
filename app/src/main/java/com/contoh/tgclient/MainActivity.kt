package com.contoh.tgclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.contoh.tgclient.ui.nav.AppRoot
import com.contoh.tgclient.ui.theme.SallyTheme

// Satu Activity untuk seluruh UI (Jetpack Compose + Material 3).
// ViewModel TDLib tetap di TgApp, jadi koneksi tidak terputus saat berpindah layar.
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SallyTheme {
                AppRoot()
            }
        }
    }
}
