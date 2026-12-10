package com.contoh.tgclient.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.common.EmptyState
import com.contoh.tgclient.ui.common.ErrorSnackbar
import com.contoh.tgclient.ui.common.UnreadBadge
import com.contoh.tgclient.ui.icons.SallyIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicsScreen(
    vm: TdViewModel,
    chatId: Long,
    title: String,
    onBack: () -> Unit,
    onOpenTopic: (TdViewModel.TopicItem) -> Unit,
) {
    val topics: List<TdViewModel.TopicItem> by vm.topicList.observeAsState(emptyList())
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(chatId) { vm.loadTopics(chatId) }
    ErrorSnackbar(vm, snackbar)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            stringResource(R.string.topics),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(SallyIcons.Back, contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (topics.isEmpty()) {
            EmptyState(SallyIcons.Topic, stringResource(R.string.no_topics), Modifier.padding(padding))
        } else {
            LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(topics, key = { it.threadId }) { topic ->
                    TopicRow(
                        topic = topic,
                        onClick = { onOpenTopic(topic) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopicRow(topic: TdViewModel.TopicItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // Warna ikon topik dari TDLib (RGB); 0 berarti tidak ada, pakai warna tema
    val accent = if (topic.color == 0) MaterialTheme.colorScheme.primary else Color(topic.color or 0xFF000000.toInt())
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(SallyIcons.Topic, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(
            text = topic.name.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        UnreadBadge(topic.unread)
    }
}
