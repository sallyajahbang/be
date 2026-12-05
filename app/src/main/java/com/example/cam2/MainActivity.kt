package com.example.cam2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.util.Size
import android.view.KeyEvent
import android.view.TextureView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { CameraApp(controller, onGranted = { startIfResumed() }) }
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

/** Warna teks/garis mengikuti mode gelap-terang sistem; tanpa palet custom. */
@Composable
private fun fg(): Color = if (isSystemInDarkTheme()) Color.White else Color.Black

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    BasicText(text, modifier = modifier, style = TextStyle(color = fg(), fontSize = 14.sp))
}

/** Tombol polos: garis tepi + teks, tanpa komponen Material. */
@Composable
private fun PlainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = fg().copy(alpha = if (enabled) 1f else 0.4f)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .clip(shape)
            .border(1.dp, c, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        BasicText(text, style = TextStyle(color = c, fontSize = 14.sp))
    }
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

    Box(Modifier.fillMaxSize()) {
        if (granted) {
            CameraScreen(controller)
        } else {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Label("Izin kamera diperlukan")
                PlainButton("Beri izin", Modifier.padding(top = 12.dp)) { launcher.launch(Manifest.permission.CAMERA) }
            }
        }
    }
}

@Composable
private fun CameraScreen(controller: CameraController) {
    val context = LocalContext.current
    val ui by controller.ui.collectAsStateWithLifecycle()
    val dbg by controller.debug.collectAsStateWithLifecycle()
    val dets by controller.detections.collectAsStateWithLifecycle()
    val stab by controller.stab.collectAsStateWithLifecycle()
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
                // Stabilizer: seluruh isi (preview, kotak deteksi, gestur) digeser/diperbesar sedikit
                // supaya objek terpilih tetap di posisi kuncinya. Tidak mengubah foto yang disimpan.
                Box(
                    Modifier
                        .aspectRatio(ui.previewAspect)
                        .clipToBounds()
                        .graphicsLayer {
                            scaleX = stab.scale
                            scaleY = stab.scale
                            translationX = stab.tx * size.width
                            translationY = stab.ty * size.height
                        }
                ) {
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
                    Canvas(Modifier.fillMaxSize()) {
                        dets.forEach { d ->
                            val l = if (ui.facingBack) d.l else 1f - d.r
                            val r = if (ui.facingBack) d.r else 1f - d.l
                            val sel = d.tid != null && d.tid == ui.selectedTid
                            drawRect(
                                color = if (sel) Color(0xFFFFD600) else Color.White.copy(alpha = 0.6f),
                                topLeft = Offset(l * size.width, d.t * size.height),
                                size = androidx.compose.ui.geometry.Size((r - l) * size.width, (d.b - d.t) * size.height),
                                style = Stroke(width = if (sel) 3.dp.toPx() else 1.5.dp.toPx()),
                            )
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(controller) {
                                detectTapGestures { p ->
                                    focusPoint = p
                                    controller.onPreviewTap(p.x / size.width, p.y / size.height)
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
                                .border(2.dp, fg(), CircleShape)
                        )
                    }
                }
            }

            // ---- Zoom ----------------------------------------------------------------------
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Label("%.1fx".format(ui.zoom))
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
                        .background(Color.Gray)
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
                        .border(4.dp, fg(), CircleShape)
                        .padding(7.dp)
                        .clip(CircleShape)
                        .background(if (ui.capturing) fg().copy(alpha = 0.4f) else fg())
                        .clickable { controller.takePhoto() }
                )

                if (ui.hasBothFacings) {
                    PlainButton(if (ui.facingBack) "Depan" else "Belakang") { controller.switchCamera() }
                } else {
                    Box(Modifier.size(56.dp))
                }
            }
        }

        // ---- Kiri atas: debug overlay + tombol flash -----------------------------------
        Column(
            Modifier.align(Alignment.TopStart).systemBarsPadding().padding(4.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            BasicText(
                text = dbg.lines.joinToString("\n"),
                modifier = Modifier
                    .background(Color(0x99000000), RoundedCornerShape(4.dp))
                    .padding(4.dp),
                style = TextStyle(
                    color = Color(0xFF00FF66),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                ),
            )
            PlainButton(
                if (ui.flashAvailable) "Flash: ${ui.flash.name}" else "No flash",
                Modifier.padding(top = 4.dp),
                enabled = ui.flashAvailable,
            ) { controller.cycleFlash() }
            PlainButton(
                "Stabilizer: ${if (ui.stabilizer) "ON" else "OFF"}",
                Modifier.padding(top = 4.dp),
            ) { controller.toggleStabilizer() }
        }
    }
}
