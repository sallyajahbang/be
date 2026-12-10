package com.contoh.tgclient.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.contoh.tgclient.R
import com.contoh.tgclient.ui.icons.SallyIcons
import androidx.compose.runtime.livedata.observeAsState
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.TgApp
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// ViewModel TDLib disimpan di Application, jadi semua layar memakai instance yang sama
@Composable
fun rememberTdViewModel(): TdViewModel {
    val app = LocalContext.current.applicationContext as TgApp
    return remember(app) { ViewModelProvider(app)[TdViewModel::class.java] }
}

private val hhmm = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }

fun formatTime(unixSeconds: Int): String = hhmm.get().format(Date(unixSeconds * 1000L))

fun letterOf(title: String?): String {
    val t = title.orEmpty().trim()
    if (t.isEmpty()) return "?"
    val cp = t.codePointAt(0)
    return String(Character.toChars(Character.toUpperCase(cp)))
}

private val AvatarPalette: List<Color> = listOf(
    0xFFE57373.toInt(), 0xFFF06292.toInt(), 0xFFBA68C8.toInt(), 0xFF7986CB.toInt(), 0xFF4FC3F7.toInt(),
    0xFF4DB6AC.toInt(), 0xFF81C784.toInt(), 0xFFFFB74D.toInt(), 0xFFA1887F.toInt(), 0xFF90A4AE.toInt(),
).map { Color(it) }

// Avatar lingkaran: foto profil jika ada, jika tidak huruf pertama judul di atas warna tetap per chat
@Composable
fun Avatar(id: Long, title: String?, path: String?, size: Dp = 52.dp, modifier: Modifier = Modifier) {
    val background = AvatarPalette[(abs(id % AvatarPalette.size)).toInt()]
    val photo by rememberSampledImage(path?.ifEmpty { null }, 96)
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = photo, label = "avatar") { bitmap ->
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = letterOf(title),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
fun UnreadBadge(count: Int, muted: Boolean = false) {
    AnimatedVisibility(
        visible = count > 0,
        enter = scaleIn() + fadeIn(),
        exit = scaleOut() + fadeOut(),
    ) {
        Box(
            Modifier
                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                .clip(CircleShape)
                .background(if (muted) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (muted) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

// Error dari ViewModel ditampilkan sebagai snackbar.
// Pesan disalin dulu ke state lokal, supaya snackbar tidak ikut dibatalkan saat error di-consume.
@Composable
fun ErrorSnackbar(vm: TdViewModel, host: SnackbarHostState) {
    val error by vm.errorMessage.observeAsState()
    var pending by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(error) {
        val message = error ?: return@LaunchedEffect
        pending = message
        vm.consumeError()
    }
    LaunchedEffect(pending) {
        val message = pending ?: return@LaunchedEffect
        host.showSnackbar(message)
        pending = null
    }
}

fun openExternal(context: Context, path: String, mime: String?) {
    try {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, if (mime.isNullOrEmpty()) "*/*" else mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Tidak ada aplikasi untuk membuka berkas ini", Toast.LENGTH_SHORT).show()
    } catch (e: IllegalArgumentException) {
        Toast.makeText(context, "Berkas tidak bisa dibuka", Toast.LENGTH_SHORT).show()
    }
}


// Top bar sederhana. Tingginya menyesuaikan isi, jadi judul + subjudul tidak terpotong.
@Composable
fun AppBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Row(
            Modifier
                .statusBarsPadding()
                .heightIn(min = 64.dp)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 4.dp)) {
                    Icon(SallyIcons.Back, contentDescription = stringResource(R.string.back))
                }
            } else {
                Spacer(Modifier.width(16.dp))
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            actions()
        }
    }
}
