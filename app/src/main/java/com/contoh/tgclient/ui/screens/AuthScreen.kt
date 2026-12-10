package com.contoh.tgclient.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.contoh.tgclient.BuildConfig
import com.contoh.tgclient.R
import com.contoh.tgclient.TdViewModel
import com.contoh.tgclient.ui.icons.SallyIcons

private data class AuthUi(
    @StringRes val title: Int,
    val placeholder: String = "",
    val keyboard: KeyboardOptions = KeyboardOptions.Default,
    val password: Boolean = false,
    val canInput: Boolean = false,
    val canResend: Boolean = false,
    val busy: Boolean = false,
)

private fun authUiFor(step: TdViewModel.AuthStep): AuthUi = when (step) {
    TdViewModel.AuthStep.PHONE -> AuthUi(
        R.string.enter_phone, "+62 812 3456 7890",
        KeyboardOptions(keyboardType = KeyboardType.Phone), canInput = true,
    )
    TdViewModel.AuthStep.CODE -> AuthUi(
        R.string.enter_code, "12345",
        KeyboardOptions(keyboardType = KeyboardType.Number), canInput = true, canResend = true,
    )
    TdViewModel.AuthStep.PASSWORD -> AuthUi(
        R.string.enter_password, "Kata sandi",
        KeyboardOptions(keyboardType = KeyboardType.Password), password = true, canInput = true,
    )
    TdViewModel.AuthStep.REGISTER -> AuthUi(
        R.string.enter_register, "Nama depan Nama belakang",
        KeyboardOptions(capitalization = KeyboardCapitalization.Words), canInput = true,
    )
    TdViewModel.AuthStep.EMAIL -> AuthUi(
        R.string.enter_email, "nama@email.com",
        KeyboardOptions(keyboardType = KeyboardType.Email), canInput = true,
    )
    TdViewModel.AuthStep.EMAIL_CODE -> AuthUi(
        R.string.enter_email_code, "12345",
        KeyboardOptions(keyboardType = KeyboardType.Number), canInput = true,
    )
    TdViewModel.AuthStep.OTHER_DEVICE -> AuthUi(R.string.other_device, busy = true)
    TdViewModel.AuthStep.CLOSED -> AuthUi(R.string.closed)
    else -> AuthUi(R.string.connecting, busy = true)
}

@Composable
fun AuthScreen(vm: TdViewModel) {
    val step by vm.authStep.observeAsState(TdViewModel.AuthStep.INIT)
    val connection by vm.connection.observeAsState("")
    val error by vm.errorMessage.observeAsState()
    val apiMissing = BuildConfig.TG_API_ID == 0

    var input by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(error) {
        val e = error ?: return@LaunchedEffect
        message = e
        vm.consumeError()
    }
    LaunchedEffect(step) {
        if (step != TdViewModel.AuthStep.READY) message = null
    }

    val ui = authUiFor(step)
    val shownError = if (apiMissing) stringResource(R.string.api_missing) else message

    fun submit() {
        val text = input.trim()
        if (text.isEmpty()) return
        message = null
        val sent = when (step) {
            TdViewModel.AuthStep.PHONE -> { vm.sendPhone(text); true }
            TdViewModel.AuthStep.CODE -> { vm.sendCode(text); true }
            TdViewModel.AuthStep.PASSWORD -> { vm.sendPassword(text); true }
            TdViewModel.AuthStep.REGISTER -> {
                val sp = text.indexOf(' ')
                val first = if (sp < 0) text else text.substring(0, sp)
                val last = if (sp < 0) "" else text.substring(sp + 1).trim()
                vm.sendRegistration(first, last)
                true
            }
            TdViewModel.AuthStep.EMAIL -> { vm.sendEmail(text); true }
            TdViewModel.AuthStep.EMAIL_CODE -> { vm.sendEmailCode(text); true }
            else -> false
        }
        if (sent) input = ""
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BrandMark()
            Spacer(Modifier.height(28.dp))

            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it / 8 })
                        .togetherWith(fadeOut(tween(160)) + slideOutVertically(tween(200)) { -it / 8 })
                },
                label = "authHeader",
            ) { s ->
                Text(
                    text = stringResource(authUiFor(s).title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(24.dp))

            if (ui.canInput) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(ui.placeholder) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    keyboardOptions = ui.keyboard.copy(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    visualTransformation = if (ui.password) PasswordVisualTransformation() else VisualTransformation.None,
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { submit() },
                    enabled = !apiMissing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(stringResource(R.string.submit), style = MaterialTheme.typography.labelLarge)
                }
                if (ui.canResend) {
                    TextButton(onClick = { vm.resendCode() }) {
                        Text(stringResource(R.string.resend_code))
                    }
                }
            }

            if (ui.busy) {
                Spacer(Modifier.height(20.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                )
            }

            AnimatedVisibility(visible = shownError != null, enter = fadeIn(), exit = fadeOut()) {
                Text(
                    text = shownError.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }

            if (connection.orEmpty().isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = connection.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// Logo animasi: kotak gradasi yang berdenyut pelan
@Composable
private fun BrandMark() {
    val transition = rememberInfiniteTransition(label = "brand")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            }
            .size(88.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(scheme.primary, scheme.secondary))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = SallyIcons.Chat,
            contentDescription = null,
            tint = scheme.onPrimary,
            modifier = Modifier.size(42.dp),
        )
    }
}
