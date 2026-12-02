package com.sally.waclient

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger(this)
        NodeEngine.start(this)
        setContent { MaterialTheme { AppRoot() } }
    }
}

@Composable
fun AppRoot() {
    var status by remember { mutableStateOf<WaApi.Status?>(null) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var pairCode by remember { mutableStateOf<String?>(null) }
    var phone by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Latch: sekali engine merespons, dialog tidak muncul lagi
    var engineReady by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            val s = withContext(Dispatchers.IO) { WaApi.getStatus() }
            status = s
            if (s != null) engineReady = true
            if (s?.status == "waiting_qr") {
                qr = withContext(Dispatchers.IO) { WaApi.getQrBitmap() }
            }
            if (s?.status == "waiting_pairing") {
                pairCode = withContext(Dispatchers.IO) { WaApi.getPairingCode() }
            }
            delay(if (engineReady) 2000 else 500)
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            when (status?.status) {
                "connected" -> Text("Terhubung ke WhatsApp", style = MaterialTheme.typography.titleLarge)

                "waiting_qr" -> {
                    Text("Scan QR di WhatsApp > Perangkat tertaut")
                    Spacer(Modifier.height(16.dp))
                    qr?.let { Image(it.asImageBitmap(), null, Modifier.size(260.dp)) }
                }

                "waiting_pairing" -> {
                    Text("Masukkan kode ini di WhatsApp > Perangkat tertaut > Tautkan dengan nomor HP")
                    Spacer(Modifier.height(16.dp))
                    Text(pairCode ?: "...", style = MaterialTheme.typography.displaySmall)
                }

                "logged_out" -> Text("Sesi keluar. Restart app untuk mulai ulang.")

                else -> Text("Menunggu status...")
            }

            if (status?.status == "waiting_qr" || status?.status == "disconnected" || status == null) {
                Spacer(Modifier.height(24.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Nomor HP (628xxxx), untuk pairing code") },
                    singleLine = true,
                    enabled = engineReady,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = engineReady && !busy && phone.length >= 10,
                    onClick = {
                        busy = true
                        scope.launch {
                            withContext(Dispatchers.IO) { WaApi.requestPairingCode(phone) }
                            busy = false
                        }
                    }
                ) { Text("Minta pairing code") }
            }
        }
    }

    // Modal blokir semua interaksi di bawahnya selama engine belum siap.
    // onDismissRequest kosong dan back/klik luar dimatikan, jadi dialog tidak bisa ditutup manual.
    if (!engineReady) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
        ) {
            Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("Menyiapkan engine...")
                }
            }
        }
    }
}

// Tulis stack trace crash ke Android/data/com.sally.waclient/files/crash.txt
private fun installCrashLogger(context: Context) {
    val base = appBaseDir(context)
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        runCatching {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            File(base, "crash.txt").appendText(
                "=== $time thread=${thread.name}\n${Log.getStackTraceString(error)}\n\n"
            )
        }
        previous?.uncaughtException(thread, error)
    }
}
