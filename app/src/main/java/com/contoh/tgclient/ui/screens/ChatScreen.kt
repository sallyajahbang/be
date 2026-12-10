package com.contoh.tgclient.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import com.contoh.tgclient.FileSaver
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.common.AppBar
import com.contoh.tgclient.ui.common.ErrorSnackbar
import com.contoh.tgclient.ui.common.openExternal
import com.contoh.tgclient.ui.icons.SallyIcons
import com.contoh.tgclient.ui.nav.Navigator
import com.contoh.tgclient.ui.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: TdViewModel, route: Route.Chat, nav: Navigator) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages: List<TdViewModel.MessageItem> by vm.messageList.observeAsState(emptyList())
    val forumInfo by vm.forumInfo.observeAsState()
    val fileEvent by vm.fileEvent.observeAsState()
    val hint by vm.hint.observeAsState()
    val sendBlock by vm.sendBlock.observeAsState()

    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    // Daftar ditampilkan terbalik (reverseLayout), jadi pesan terbaru ada di indeks 0 di bagian bawah
    val ordered = remember(messages) { messages.reversed() }

    var input by rememberSaveable { mutableStateOf("") }
    var highlightId by remember { mutableLongStateOf(0L) }
    var pendingJump by remember { mutableLongStateOf(0L) }
    var initialScrollDone by remember { mutableStateOf(false) }

    DisposableEffect(route.chatId, route.threadId) {
        vm.openChat(route.chatId, route.threadId)
        onDispose { vm.closeChat(route.chatId, route.threadId) }
    }

    ErrorSnackbar(vm, snackbar)

    // Grup forum: buka daftar topik lebih dulu (sama seperti sebelumnya)
    LaunchedEffect(forumInfo) {
        val info = forumInfo ?: return@LaunchedEffect
        if (!route.fromTopics && route.threadId == 0L && info.chatId == route.chatId && info.isForum) {
            nav.replaceTop(Route.Topics(route.chatId, route.title))
        }
    }

    // Hasil unduhan / buka berkas dari ViewModel
    LaunchedEffect(fileEvent) {
        val ev = fileEvent ?: return@LaunchedEffect
        vm.consumeFileEvent()
        val mime = ev.media.mime.orEmpty()
        when {
            ev.save -> scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { FileSaver.save(context, ev.path, ev.media.name, ev.media.mime) }
                }
                snackbar.showSnackbar(
                    result.fold(
                        onSuccess = { "Tersimpan: $it" },
                        onFailure = { "Gagal menyimpan: ${it.message}" },
                    ),
                )
            }
            mime.startsWith("image/") -> nav.push(Route.Viewer(ev.path))
            ev.media.playable -> nav.push(Route.Player(ev.path, ev.media.name.orEmpty()))
            else -> openExternal(context, ev.path, mime)
        }
    }

    // Pesan terbaru di indeks 0 (bawah). Saat pertama dibuka langsung ke bawah.
    val newestId = ordered.firstOrNull()?.id ?: 0L
    LaunchedEffect(newestId) {
        if (newestId == 0L) return@LaunchedEffect
        if (!initialScrollDone) {
            listState.scrollToItem(0)
            initialScrollDone = true
        } else if (listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0)
        }
    }

    // Muat pesan lama saat sudah mendekati bagian atas (indeks besar)
    val lastVisibleIndex by remember {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
    }
    LaunchedEffect(lastVisibleIndex, ordered.size) {
        if (ordered.isNotEmpty() && lastVisibleIndex >= ordered.size - 4) vm.loadOlder()
    }

    // Tandai pesan yang terlihat sebagai sudah dibaca, setelah gulir berhenti
    LaunchedEffect(ordered) {
        snapshotFlow { listState.isScrollInProgress to listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .filter { !it.first }
            .map { it.second }
            .distinctUntilChanged()
            .collect { indices ->
                val ids = indices.mapNotNull { ordered.getOrNull(it)?.id }.filter { it != 0L }
                if (ids.isNotEmpty()) vm.markRead(ids)
            }
    }

    // Lompat ke pesan asal dari kutipan; jika belum termuat, minta ViewModel memuatnya dulu
    fun jumpTo(id: Long) {
        val idx = ordered.indexOfFirst { it.id == id }
        if (idx >= 0) {
            scope.launch { listState.animateScrollToItem(idx) }
            highlightId = id
        } else {
            pendingJump = id
            vm.jumpTo(id)
        }
    }

    LaunchedEffect(pendingJump, ordered) {
        if (pendingJump == 0L) return@LaunchedEffect
        val idx = ordered.indexOfFirst { it.id == pendingJump }
        if (idx >= 0) {
            listState.animateScrollToItem(idx)
            highlightId = pendingJump
            pendingJump = 0L
        }
    }

    LaunchedEffect(highlightId) {
        if (highlightId != 0L) {
            delay(1400)
            highlightId = 0L
        }
    }

    fun send() {
        if (input.isBlank()) return
        vm.sendText(input)
        input = ""
    }

    Scaffold(
        topBar = {
            AppBar(
                title = route.title,
                subtitle = route.threadTitle,
                onBack = { nav.pop() },
            )
        },
        bottomBar = {
            val blocked = sendBlock.orEmpty()
            if (blocked.isNotEmpty()) {
                BlockedBar(blocked)
            } else {
                MessageInputBar(
                    value = input,
                    onValueChange = { input = it },
                    onSend = { send() },
                    modifier = Modifier.imePadding(),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val hintText = hint.orEmpty()
            AnimatedVisibility(visible = hintText.isNotEmpty()) {
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(12.dp),
                )
            }

            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                items(ordered, key = { it.id }) { message ->
                    MessageRow(
                        message = message,
                        highlighted = message.id == highlightId,
                        onMedia = { media, save -> vm.requestFile(media, save) },
                        onReply = { target -> jumpTo(target) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val canSend = value.isNotBlank()
    val sendColor by animateColorAsState(
        targetValue = if (canSend) scheme.primary else scheme.surfaceContainerHighest,
        animationSpec = tween(220),
        label = "sendColor",
    )
    val iconColor by animateColorAsState(
        targetValue = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant,
        animationSpec = tween(220),
        label = "sendIcon",
    )

    Row(
        modifier
            .fillMaxWidth()
            .background(scheme.surface)
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surfaceContainerHigh,
        ) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.message_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onSend,
            enabled = canSend,
            modifier = Modifier.size(48.dp),
            shape = androidx.compose.foundation.shape.CircleShape,
            color = sendColor,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = SallyIcons.Send,
                    contentDescription = stringResource(R.string.send),
                    tint = iconColor,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

// Pengganti kolom ketik saat pengguna tidak bisa mengirim pesan (channel, dibatasi, keluar, diblokir, dll.)
@Composable
private fun BlockedBar(reason: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(scheme.surfaceContainer)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(SallyIcons.Lock, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = reason,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}
