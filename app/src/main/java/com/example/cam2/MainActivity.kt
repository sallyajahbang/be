package com.example.cam2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.KeyEvent
import android.view.TextureView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private val controller by lazy { CameraController(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { Cam2Theme { CameraApp(controller, onGranted = { startIfResumed() }) } }
    }

    override fun onResume() {
        super.onResume()
        controller.start()
    }

    override fun onPause() {
        controller.stop()
        super.onPause()
    }

    override fun onDestroy() {
        controller.release()
        super.onDestroy()
    }

    private fun startIfResumed() {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) controller.start()
    }

    /** Tombol volume = rana. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && event.repeatCount == 0) {
            controller.takePhoto()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** Tema default Material 3 (warna dinamis di Android 12+, skema bawaan di bawahnya). */
@Composable
private fun Cam2Theme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun CameraApp(controller: CameraController, onGranted: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (it) onGranted()
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraScreen(controller)
        } else {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Izin kamera diperlukan", color = Color.White)
                Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Beri izin")
                }
            }
        }
    }
}

@Composable
private fun CameraScreen(controller: CameraController) {
    val context = LocalContext.current
    val ui by controller.ui.collectAsStateWithLifecycle()
    val dbg by controller.debug.collectAsStateWithLifecycle()
    var focusPoint by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(ui.message) {
        ui.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            controller.clearMessage()
        }
    }
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1200)
            focusPoint = null
        }
    }

    val thumb by produceState<ImageBitmap?>(null, ui.lastUri) {
        val u = ui.lastUri
        value = if (u == null) null else withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(u, Size(160, 160), null).asImageBitmap() }.getOrNull()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {

            // ---- Preview + gestur ---------------------------------------------------------
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(ui.previewAspect)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        controller.surfaceAvailable(st)
                                    }

                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                        controller.surfaceDestroyed(st)
                                        return false // SurfaceTexture dirilis oleh controller setelah kamera ditutup
                                    }

                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                            }
                        },
                        update = { it.scaleX = if (ui.facingBack) 1f else -1f },
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(controller) {
                                detectTapGestures { p ->
                                    focusPoint = p
                                    controller.focusAt(p.x / size.width, p.y / size.height)
                                }
                            }
                            .pointerInput(controller) {
                                detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) controller.zoomBy(zoom) }
                            }
                    )
                    focusPoint?.let { p ->
                        val r = with(LocalDensity.current) { 36.dp.toPx() }
                        Box(
                            Modifier
                                .offset { IntOffset((p.x - r).roundToInt(), (p.y - r).roundToInt()) }
                                .size(72.dp)
                                .border(2.dp, Color.White, CircleShape)
                        )
                    }
                }
            }

            // ---- Kontrol -------------------------------------------------------------------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { controller.cycleFlash() }, enabled = ui.flashAvailable) {
                    Text(if (ui.flashAvailable) "Flash: ${ui.flash.name}" else "No flash")
                }
                Text("%.1fx".format(ui.zoom), color = Color.White)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { controller.adjustEv(-1) }, enabled = ui.evMin < ui.evMax) { Text("−") }
                    Text(
                        "EV %+.1f".format(ui.ev * ui.evStep),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    FilledTonalButton(onClick = { controller.adjustEv(1) }, enabled = ui.evMin < ui.evMax) { Text("+") }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // thumbnail foto terakhir -> buka di galeri
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.DarkGray)
                        .clickable(enabled = ui.lastUri != null) {
                            ui.lastUri?.let {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW).setDataAndType(it, "image/jpeg")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                )
                            }
                        }
                ) {
                    thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }

                // tombol rana
                Box(
                    Modifier
                        .size(76.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(7.dp)
                        .clip(CircleShape)
                        .background(if (ui.capturing) Color.Gray else Color.White)
                        .clickable { controller.takePhoto() }
                )

                if (ui.hasBothFacings) {
                    FilledTonalButton(onClick = { controller.switchCamera() }) {
                        Text(if (ui.facingBack) "Depan" else "Belakang")
                    }
                } else {
                    Box(Modifier.size(56.dp))
                }
            }
        }

        // ---- Debug overlay: kiri atas ------------------------------------------------------
        Text(
            text = dbg.lines.joinToString("\n"),
            color = Color(0xFF00FF66),
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            lineHeight = 11.sp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .systemBarsPadding()
                .padding(4.dp)
                .background(Color(0x99000000), RoundedCornerShape(4.dp))
                .padding(4.dp),
        )
    }
}
