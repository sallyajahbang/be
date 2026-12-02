package com.sally.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AppRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val context = LocalContext.current

    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    var loading by remember { mutableStateOf(granted) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }

    // Daftar & posisi yang sedang dibuka di viewer
    var viewerList by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var viewerStart by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        granted = hasMediaPermission(context)
    }

    LaunchedEffect(granted) {
        if (granted) {
            loading = true
            items = withContext(Dispatchers.IO) { MediaRepository.load(context) }
            loading = false
        }
    }

    if (viewerList.isNotEmpty()) {
        ViewerScreen(
            items = viewerList,
            startIndex = viewerStart,
            onBack = { viewerList = emptyList() },
        )
        return
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Sally Gallery") }) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                !granted -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Aplikasi butuh izin untuk membaca foto, video, dan file RAW.")
                    Button(
                        onClick = { permissionLauncher.launch(requiredPermissions()) },
                        modifier = Modifier.padding(top = 16.dp),
                    ) { Text("Izinkan akses") }
                }

                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                items.isEmpty() -> Text(
                    "Tidak ada media ditemukan",
                    modifier = Modifier.align(Alignment.Center),
                )

                else -> GalleryScreen(
                    items = items,
                    onOpen = { list, index ->
                        viewerStart = index
                        viewerList = list
                    },
                )
            }
        }
    }
}

private fun requiredPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun hasMediaPermission(context: Context): Boolean =
    requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
