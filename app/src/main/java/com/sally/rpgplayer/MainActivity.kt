package com.sally.rpgplayer

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape

data class Game(val name: String, val path: String)

private fun indexOf(dir: File): File? =
  listOf("www/index.html", "index.html").map { File(dir, it) }.firstOrNull { it.isFile }
    ?: dir.listFiles()?.firstOrNull { it.extension.equals("html", true) }

private fun jsonText(f: File, vararg keys: String): String? = runCatching {
  var o = JSONObject(f.readText().removePrefix("\uFEFF"))
  for (k in keys.dropLast(1)) o = o.getJSONObject(k)
  o.optString(keys.last()).trim().ifBlank { null }
}.getOrNull()

private fun titleOf(dir: File): String {
  val web = indexOf(dir)?.parentFile ?: dir
  return jsonText(File(web, "data/System.json"), "gameTitle")
    ?: jsonText(File(dir, "package.json"), "window", "title")
    ?: if (dir.name == "www") dir.parentFile?.name.orEmpty() else dir.name
}

private fun iconOf(dir: File): ImageBitmap? {
  val base = if (dir.name == "www") dir.parentFile ?: dir else dir
  val exes = base.listFiles().orEmpty()
    .filter { it.extension.equals("exe", true) && !it.name.startsWith("notification", true) }
    .sortedBy { !it.name.equals("Game.exe", true) }
  val bmp = exes.firstNotNullOfOrNull { exeIcon(it) }
    ?: indexOf(dir)?.parentFile?.let { BitmapFactory.decodeFile(File(it, "icon/icon.png").path) }
  return bmp?.asImageBitmap()
}

class MainActivity : ComponentActivity() {
  private val prefs by lazy { getSharedPreferences("library", MODE_PRIVATE) }

  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    if (Build.VERSION.SDK_INT >= 30) {
      if (!Environment.isExternalStorageManager()) startActivity(
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
    } else requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    setContent { MaterialTheme(colorScheme = Pink) { Surface { App() } } }
  }

  // stored newest first
  private fun load(): List<Game> {
    val a = JSONArray(prefs.getString("games", "[]"))
    return List(a.length()) { a.getJSONObject(it).let { o -> Game(o.getString("name"), o.getString("path")) } }
  }

  private fun store(list: List<Game>) = prefs.edit().putString("games",
    JSONArray(list.map { JSONObject().put("name", it.name).put("path", it.path) }).toString()).apply()

  @Composable
  fun App() {
    var games by remember { mutableStateOf(load()) }
    var picking by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<File?>(null) }
    var removing by remember { mutableStateOf<Game?>(null) }
    fun update(list: List<Game>) { games = list; store(list) }

    if (picking) Picker(onCancel = { picking = false }) { dir ->
      if (indexOf(dir) == null) toast("Tidak ada game MV/MZ di folder ini")
      else { chosen = dir; picking = false }
    } else Library(games, { picking = true }, { removing = it })

    chosen?.let { dir ->
      var name by remember(dir) { mutableStateOf(titleOf(dir)) }
      AlertDialog(
        onDismissRequest = { chosen = null },
        icon = { Glyph(R.drawable.ic_game) },
        title = { Text("Nama game") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = {
          TextButton({
            update(listOf(Game(name.trim(), dir.path)) + games.filter { it.path != dir.path })
            chosen = null
          }, enabled = name.isNotBlank()) { Text("Tambah") }
        },
        dismissButton = { TextButton({ chosen = null }) { Text("Batal") } })
    }

    removing?.let { g ->
      AlertDialog(
        onDismissRequest = { removing = null },
        icon = { Glyph(R.drawable.ic_delete) },
        title = { Text("Hapus ${g.name} dari daftar?") },
        text = { Text("File game tidak ikut terhapus.") },
        confirmButton = { TextButton({ update(games - g); removing = null }) { Text("Hapus") } },
        dismissButton = { TextButton({ removing = null }) { Text("Batal") } })
    }
  }

  @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
  @Composable
  fun Library(games: List<Game>, onAdd: () -> Unit, onHold: (Game) -> Unit) {
    Scaffold(
      topBar = { TopAppBar(title = { Text("Game Saya") }) },
      floatingActionButton = { ExtendedFloatingActionButton(onClick = onAdd, icon = { Glyph(R.drawable.ic_add) }, text = { Text("Tambah game") }) }
    ) { pad ->
      LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.padding(pad).fillMaxSize(),
        contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(games, key = { it.path }) { g ->
          val icon by produceState<ImageBitmap?>(null, g.path) { value = withContext(Dispatchers.IO) { iconOf(File(g.path)) } }
          Card(Modifier.combinedClickable(onClick = { play(g) }, onLongClick = { onHold(g) })) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
              val art = icon
              if (art != null) Image(art, g.name, Modifier.fillMaxSize().padding(12.dp))
              else Glyph(R.drawable.ic_game, 64)
            }
            Text(g.name, Modifier.padding(8.dp), minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  fun Picker(onCancel: () -> Unit, onPick: (File) -> Unit) {
    val root = Environment.getExternalStorageDirectory()
    var dir by remember { mutableStateOf(root) }
    val dirs = remember(dir) {
      dir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name.lowercase() }
    }
    BackHandler { if (dir == root) onCancel() else dir = dir.parentFile ?: root }
    Scaffold(
      topBar = { TopAppBar(
        title = { Text(if (dir == root) "Penyimpanan" else dir.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton({ if (dir == root) onCancel() else dir = dir.parentFile ?: root }) { Glyph(R.drawable.ic_back) } },
        actions = { IconButton(onCancel) { Glyph(R.drawable.ic_close) } }) },
      bottomBar = { Button({ onPick(dir) }, Modifier.fillMaxWidth().padding(12.dp)) { Glyph(R.drawable.ic_check); Spacer(Modifier.width(8.dp)); Text("Pilih folder ini") } }
    ) { pad ->
      LazyColumn(Modifier.padding(pad).fillMaxSize()) {
        items(dirs) { f ->
          val isGame = remember(f) { indexOf(f) != null }
          Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { dir = f },
            shape = RoundedCornerShape(20.dp)) {
            ListItem(
              headlineContent = { Text(f.name) },
              supportingContent = if (isGame) ({ Text("Game terdeteksi") }) else null,
              leadingContent = {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                  Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Glyph(if (isGame) R.drawable.ic_game else R.drawable.ic_folder)
                  }
                }
              },
              colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
          }
        }
      }
    }
  }

  @Composable
  private fun Glyph(id: Int, size: Int = 24) =
    Icon(painterResource(id), null, Modifier.size(size.dp), tint = MaterialTheme.colorScheme.primary)

  private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

  private fun play(g: Game) {
    val html = indexOf(File(g.path)) ?: return toast("Folder game tidak ditemukan")
    startActivity(Intent(this, GameActivity::class.java).putExtra("html", html.path))
  }
}
