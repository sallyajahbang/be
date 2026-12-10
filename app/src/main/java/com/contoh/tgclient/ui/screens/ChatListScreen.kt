package com.contoh.tgclient.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.common.AppBar
import com.contoh.tgclient.ui.common.Avatar
import com.contoh.tgclient.ui.common.EmptyState
import com.contoh.tgclient.ui.common.ErrorSnackbar
import com.contoh.tgclient.ui.common.UnreadBadge
import com.contoh.tgclient.ui.common.formatTime
import com.contoh.tgclient.ui.icons.SallyIcons

@Composable
fun ChatListScreen(vm: TdViewModel, onOpenChat: (TdViewModel.ChatItem) -> Unit) {
    val chats: List<TdViewModel.ChatItem> by vm.chatList.observeAsState(emptyList())
    val connection by vm.connection.observeAsState("")
    var archive by rememberSaveable { mutableStateOf(vm.isArchiveMode()) }
    var confirmLogout by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    ErrorSnackbar(vm, snackbar)

    Scaffold(
        topBar = {
            AppBar(
                title = stringResource(if (archive) R.string.archive_title else R.string.chats),
                subtitle = connection.orEmpty().ifEmpty { null },
                actions = {
                    IconButton(onClick = {
                        archive = !archive
                        vm.setArchiveMode(archive)
                    }) {
                        Icon(
                            imageVector = if (archive) SallyIcons.Chat else SallyIcons.Archive,
                            contentDescription = stringResource(
                                if (archive) R.string.show_chats else R.string.show_archive,
                            ),
                        )
                    }
                    IconButton(onClick = { confirmLogout = true }) {
                        Icon(SallyIcons.Logout, contentDescription = stringResource(R.string.logout))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (chats.isEmpty()) {
            EmptyState(
                icon = SallyIcons.Chat,
                text = stringResource(R.string.no_chats),
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(modifier = Modifier.padding(padding)) {
                items(chats, key = { it.id }) { chat ->
                    ChatRow(
                        chat = chat,
                        onClick = { onOpenChat(chat) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(stringResource(R.string.logout)) },
            text = { Text(stringResource(R.string.logout_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    vm.logOut()
                }) { Text(stringResource(R.string.logout)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

// Baris chat. Chat yang disematkan diberi latar tipis dan ikon pin, chat yang dibisukan diberi ikon bisu.
@Composable
private fun ChatRow(chat: TdViewModel.ChatItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .background(if (chat.pinned) scheme.surfaceContainerLow else scheme.background)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(id = chat.id, title = chat.title, path = chat.avatarPath, size = 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = chat.title.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (chat.muted) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = SallyIcons.Mute,
                        contentDescription = null,
                        tint = scheme.outline,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = chat.preview.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = if (chat.date > 0) formatTime(chat.date) else "",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Box(Modifier.heightIn(min = 20.dp), contentAlignment = Alignment.CenterEnd) {
                if (chat.unread > 0) {
                    UnreadBadge(chat.unread, muted = chat.muted)
                } else if (chat.pinned) {
                    Icon(
                        imageVector = SallyIcons.Pin,
                        contentDescription = null,
                        tint = scheme.outline,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
