package com.sally.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sally.glass.glass
import kotlinx.coroutines.CompletableDeferred

private val DialogEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** Tujuan pindah: folder yang sudah ada, atau nama folder baru. */
sealed interface Destination {
    class Existing(val folder: MediaFolder) : Destination
    class New(val name: String) : Destination
}

sealed interface AppDialog {
    class Confirm(
        val title: String,
        val text: String,
        val action: String,
        val danger: Boolean,
        val result: CompletableDeferred<Boolean>,
    ) : AppDialog

    class Pick(
        val title: String,
        val folders: List<MediaFolder>,
        val result: CompletableDeferred<Destination?>,
    ) : AppDialog

    class Rename(
        val title: String,
        val initial: String,
        val result: CompletableDeferred<String?>,
    ) : AppDialog
}

/**
 * Dialog sebagai fungsi suspend: `if (dialogs.confirm(...)) { ... }`.
 * Hasilnya ditunggu sampai user memilih atau menutup dialog.
 */
@Stable
class DialogController {
    var current by mutableStateOf<AppDialog?>(null)
        private set

    private suspend fun <T> show(dialog: AppDialog, result: CompletableDeferred<T>): T {
        current = dialog
        try {
            return result.await()
        } finally {
            if (current === dialog) current = null
        }
    }

    suspend fun confirm(title: String, text: String, action: String, danger: Boolean = false): Boolean {
        val result = CompletableDeferred<Boolean>()
        return show(AppDialog.Confirm(title, text, action, danger, result), result)
    }

    suspend fun pickFolder(title: String, folders: List<MediaFolder>): Destination? {
        val result = CompletableDeferred<Destination?>()
        return show(AppDialog.Pick(title, folders, result), result)
    }

    suspend fun rename(title: String, initial: String): String? {
        val result = CompletableDeferred<String?>()
        return show(AppDialog.Rename(title, initial, result), result)
    }
}

private class LastDialog {
    var value: AppDialog? = null
}

/** Menampilkan dialog aktif; dialog terakhir tetap terkomposisi sampai animasi keluarnya selesai. */
@Composable
fun AppDialogHost(controller: DialogController) {
    val dialog = controller.current
    val last = remember { LastDialog() }
    if (dialog != null) last.value = dialog
    val shown = last.value ?: return
    key(shown) {
        val visible = dialog === shown
        when (shown) {
            is AppDialog.Confirm -> ConfirmDialog(shown, visible)
            is AppDialog.Pick -> PickDialog(shown, visible)
            is AppDialog.Rename -> RenameDialog(shown, visible)
        }
    }
}

/**
 * Kerangka dialog: latar gelap memudar, panel masuk dari bawah (sheet) atau membesar dari tengah.
 * Back dan ketuk latar menutup. BackHandler baru didaftarkan saat tampil, jadi prioritasnya
 * di atas viewer yang sudah terbuka lebih dulu.
 */
@Composable
fun DialogScaffold(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    sheet: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (visible) BackHandler(onBack = onDismiss)
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(if (sheet) Alignment.BottomCenter else Alignment.Center),
            enter = if (sheet) {
                slideInVertically(tween(320, easing = DialogEasing)) { it } + fadeIn(tween(200))
            } else {
                scaleIn(tween(260, easing = DialogEasing), initialScale = 0.9f) + fadeIn(tween(200))
            },
            exit = if (sheet) {
                slideOutVertically(tween(240)) { it } + fadeOut(tween(200))
            } else {
                scaleOut(tween(180), targetScale = 0.94f) + fadeOut(tween(160))
            },
        ) {
            // Ketukan di panel tidak boleh tembus ke latar (yang akan menutup dialog).
            Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = { }) }) {
                content()
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) {
    BasicText(
        text = text,
        style = TextStyle(color = galleryColors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold),
    )
}

@Composable
fun GTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = galleryColors.textMuted) {
    BasicText(
        text = text,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(indication = null, interactionSource = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        style = TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
private fun PillButton(text: String, danger: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = galleryColors
    BasicText(
        text = text,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background((if (danger) DangerColor else c.accent).copy(alpha = if (enabled) 1f else 0.35f))
            .clickable(enabled = enabled, indication = null, interactionSource = null, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        style = TextStyle(color = Color(0xFF08131C), fontSize = 15.sp, fontWeight = FontWeight.Bold),
    )
}

@Composable
private fun ConfirmDialog(d: AppDialog.Confirm, visible: Boolean) {
    val c = galleryColors
    DialogScaffold(visible = visible, onDismiss = { d.result.complete(false) }) {
        Column(
            Modifier
                .padding(horizontal = 28.dp)
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface)
                .padding(start = 22.dp, end = 14.dp, top = 22.dp, bottom = 12.dp),
        ) {
            PanelTitle(d.title)
            Spacer(Modifier.height(8.dp))
            BasicText(d.text, style = TextStyle(color = c.textMuted, fontSize = 14.sp, lineHeight = 20.sp))
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GTextButton("Batal", onClick = { d.result.complete(false) })
                Spacer(Modifier.width(6.dp))
                PillButton(d.action, d.danger, onClick = { d.result.complete(true) })
            }
        }
    }
}

private val InvalidNameChars = Regex("[/\\\\:*?\"<>|\\u0000]")

private fun cleanName(raw: String): String? {
    val name = raw.trim()
    if (name.isEmpty() || name == "." || name == ".." || InvalidNameChars.containsMatchIn(name)) return null
    return name
}

/** Isian nama + tombol; dipakai untuk ganti nama folder dan membuat folder baru. */
@Composable
private fun NameForm(
    title: String,
    initial: String,
    action: String,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val c = galleryColors
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    val valid = cleanName(value.text) != null
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(Modifier.padding(start = 22.dp, end = 14.dp, top = 22.dp, bottom = 12.dp)) {
        PanelTitle(title)
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            textStyle = TextStyle(color = c.text, fontSize = 16.sp),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { cleanName(value.text)?.let(onConfirm) }),
            modifier = Modifier
                .padding(end = 8.dp)
                .fillMaxWidth()
                .focusRequester(focus)
                .clip(RoundedCornerShape(14.dp))
                .background(c.chip)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        )
        Spacer(Modifier.height(6.dp))
        BasicText(
            text = if (value.text.isNotEmpty() && !valid) "Nama tidak boleh memuat / \\ : * ? \" < > |" else " ",
            style = TextStyle(color = DangerColor, fontSize = 12.sp),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GTextButton("Batal", onClick = onCancel)
            Spacer(Modifier.width(6.dp))
            PillButton(action, danger = false, enabled = valid) { cleanName(value.text)?.let(onConfirm) }
        }
    }
}

@Composable
private fun RenameDialog(d: AppDialog.Rename, visible: Boolean) {
    val c = galleryColors
    DialogScaffold(visible = visible, onDismiss = { d.result.complete(null) }, modifier = Modifier.imePadding()) {
        Box(
            Modifier
                .padding(horizontal = 28.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(c.surface),
        ) {
            NameForm(
                title = d.title,
                initial = d.initial,
                action = "Simpan",
                onConfirm = { d.result.complete(it) },
                onCancel = { d.result.complete(null) },
            )
        }
    }
}

@Composable
private fun PickDialog(d: AppDialog.Pick, visible: Boolean) {
    val c = galleryColors
    var creating by remember { mutableStateOf(false) }
    DialogScaffold(
        visible = visible,
        onDismiss = { d.result.complete(null) },
        modifier = Modifier.imePadding(),
        sheet = true,
    ) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(SheetShape)
                .background(c.surface)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(top = 10.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(c.chipPressed),
            )
            AnimatedContent(
                targetState = creating,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                label = "pick",
            ) { isCreating ->
                if (isCreating) {
                    NameForm(
                        title = "Folder baru",
                        initial = "",
                        action = "Buat dan pindah",
                        onConfirm = { d.result.complete(Destination.New(it)) },
                        onCancel = { creating = false },
                    )
                } else {
                    Column {
                        Box(Modifier.padding(start = 22.dp, top = 16.dp, bottom = 8.dp)) { PanelTitle(d.title) }
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            item(key = "new") {
                                PickRow(
                                    name = "Folder baru…",
                                    sub = null,
                                    cover = null,
                                    onClick = { creating = true },
                                )
                            }
                            items(d.folders, key = { it.path }) { folder ->
                                PickRow(
                                    name = folder.name,
                                    sub = "${folder.media.size} item",
                                    cover = folder.media.firstOrNull(),
                                    onClick = { d.result.complete(Destination.Existing(folder)) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(name: String, sub: String?, cover: MediaItem?, onClick: () -> Unit) {
    val c = galleryColors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.chip),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Thumb(cover, showBadge = false)
            } else {
                GalleryIcon(icon = GIcon.Plus, tint = c.accent, iconSize = 22.dp)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                text = name,
                maxLines = 1,
                style = TextStyle(
                    color = if (cover == null) c.accent else c.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            if (sub != null) BasicText(sub, style = TextStyle(color = c.textMuted, fontSize = 12.sp))
        }
    }
}

private class LastText {
    var text: String = ""
}

/** Pesan singkat berbentuk pil: muncul dari bawah sambil memudar, lalu menghilang sendiri. */
@Composable
fun ToastHost(message: String?, modifier: Modifier = Modifier) {
    val last = remember { LastText() }
    if (message != null) last.text = message
    val pill = RoundedCornerShape(50)
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(280, easing = DialogEasing)) { it / 2 } +
            scaleIn(tween(240, easing = DialogEasing), initialScale = 0.9f),
        exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 2 },
    ) {
        BasicText(
            text = last.text,
            modifier = Modifier
                .clip(pill)
                .glass(pill, Color(0xE6101216))
                .padding(horizontal = 18.dp, vertical = 11.dp),
            style = TextStyle(color = galleryColors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}
