package com.sally.rpgplayer

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import java.io.File

class MainActivity : ComponentActivity() {
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    if (Build.VERSION.SDK_INT >= 30) {
      if (!Environment.isExternalStorageManager()) startActivity(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
    } else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    setContent { MaterialTheme(colorScheme = darkColorScheme()) { Browser() } }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  fun Browser() {
    val root = Environment.getExternalStorageDirectory()
    var dir by remember { mutableStateOf(root) }
    var tick by remember { mutableIntStateOf(0) }
    val files = remember(dir, tick) {
      dir.listFiles().orEmpty()
        .filter { it.isDirectory || it.extension.lowercase() in listOf("html", "exe") }
        .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }
    BackHandler(dir != root) { dir = dir.parentFile ?: root }
    Scaffold(topBar = {
      TopAppBar(title = { Text(dir.name) }, actions = { TextButton({ tick++ }) { Text("Muat ulang") } })
    }) { pad ->
      LazyColumn(Modifier.padding(pad).fillMaxSize()) {
        items(files) { f ->
          ListItem(
            headlineContent = { Text(f.name) },
            leadingContent = { Text(if (f.isDirectory) "📁" else "🎮") },
            modifier = Modifier.clickable { if (f.isDirectory) dir = f else open(f) })
        }
      }
    }
  }

  private fun open(f: File) {
    val base = f.parentFile ?: return
    val html = if (f.extension.equals("html", true)) f else
      listOf("www/index.html", "index.html").map { File(base, it) }.firstOrNull { it.isFile }
    if (html != null) startActivity(Intent(this, GameActivity::class.java).putExtra("html", html.path))
    else Toast.makeText(this, "Tidak ada game MV/MZ di sini (VX atau exe terkemas belum didukung)", Toast.LENGTH_LONG).show()
  }
}
