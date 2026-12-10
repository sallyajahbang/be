package com.contoh.tgclient.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.livedata.observeAsState
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.common.rememberTdViewModel
import com.contoh.tgclient.ui.screens.AuthScreen
import com.contoh.tgclient.ui.screens.ChatListScreen
import com.contoh.tgclient.ui.screens.ChatScreen
import com.contoh.tgclient.ui.screens.ImageViewerScreen
import com.contoh.tgclient.ui.screens.PlayerScreen
import com.contoh.tgclient.ui.screens.TopicsScreen

sealed interface Route {
    data object Auth : Route
    data object Chats : Route
    data class Topics(val chatId: Long, val title: String) : Route
    data class Chat(
        val chatId: Long,
        val title: String,
        val threadId: Long = 0L,
        val threadTitle: String? = null,
        val fromTopics: Boolean = false,
    ) : Route
    data class Viewer(val path: String) : Route
    data class Player(val path: String, val title: String) : Route
}

// Tumpukan layar sederhana. `forward` menentukan arah animasi geser.
class Navigator(start: Route) {
    val stack = mutableStateListOf(start)
    var forward by mutableStateOf(true)
        private set

    val current: Route get() = stack.last()

    fun push(route: Route) {
        forward = true
        stack.add(route)
    }

    fun pop() {
        if (stack.size > 1) {
            forward = false
            stack.removeAt(stack.lastIndex)
        }
    }

    fun replaceTop(route: Route) {
        forward = true
        stack[stack.lastIndex] = route
    }

    fun replaceAll(route: Route) {
        forward = true
        stack.clear()
        stack.add(route)
    }
}

@Composable
fun AppRoot() {
    val vm = rememberTdViewModel()
    val nav = remember { Navigator(Route.Auth) }
    val step by vm.authStep.observeAsState(TdViewModel.AuthStep.INIT)

    // Status login menentukan layar: sudah masuk -> daftar chat, belum -> login
    LaunchedEffect(step) {
        when (step) {
            TdViewModel.AuthStep.READY -> if (nav.current == Route.Auth) nav.replaceAll(Route.Chats)
            TdViewModel.AuthStep.INIT -> Unit
            else -> if (nav.current != Route.Auth) nav.replaceAll(Route.Auth)
        }
    }

    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    AnimatedContent(
        targetState = nav.current,
        transitionSpec = {
            val dir = if (nav.forward) 1 else -1
            (slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { it / 5 * dir } +
                fadeIn(tween(260)))
                .togetherWith(
                    slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 5 * dir } +
                        fadeOut(tween(180)),
                )
        },
        label = "route",
    ) { route ->
        when (route) {
            Route.Auth -> AuthScreen(vm)
            Route.Chats -> ChatListScreen(
                vm = vm,
                onOpenChat = { chat -> nav.push(Route.Chat(chatId = chat.id, title = chat.title.orEmpty())) },
            )
            is Route.Topics -> TopicsScreen(
                vm = vm,
                chatId = route.chatId,
                title = route.title,
                onBack = { nav.pop() },
                onOpenTopic = { topic ->
                    nav.push(
                        Route.Chat(
                            chatId = route.chatId,
                            title = route.title,
                            threadId = topic.threadId,
                            threadTitle = topic.name,
                            fromTopics = true,
                        ),
                    )
                },
            )
            is Route.Chat -> ChatScreen(vm = vm, route = route, nav = nav)
            is Route.Viewer -> ImageViewerScreen(path = route.path, onBack = { nav.pop() })
            is Route.Player -> PlayerScreen(path = route.path, title = route.title, onBack = { nav.pop() })
        }
    }
}
