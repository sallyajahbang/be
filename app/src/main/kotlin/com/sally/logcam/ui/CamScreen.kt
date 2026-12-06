package com.sally.logcam.ui

import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.sally.logcam.camera.Analysis
import com.sally.logcam.camera.CamCaps
import com.sally.logcam.camera.EngineState
import com.sally.logcam.camera.LogProfile
import kotlinx.coroutines.delay
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val Red = Color(0xFFE53935)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CamScreen(vm: CamViewModel) {
    val s by vm.settings.collectAsState()
    val st by vm.engine.state.collectAsState()
    val pv by vm.engine.previewSize.collectAsState()
    val err by vm.engine.error.collectAsState()
    val note by vm.engine.note.collectAsState()
    val saved by vm.engine.lastSaved.collectAsState()
    val an by vm.engine.analysis.collectAsState()
    val startMs by vm.engine.recordStartMs.collectAsState()
    var panel by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }

    LaunchedEffect(st, startMs) {
        while (st == EngineState.RECORDING && startMs > 0) {
            elapsed = SystemClock.elapsedRealtime() - startMs
            delay(250)
        }
    }

    val rec = st == EngineState.RECORDING
    val caps = vm.capsOf(s.cameraId)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.align(Alignment.Center).aspectRatio(pv.width.toFloat() / pv.height),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {}
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                            vm.engine.surfaceChanged(holder.surface, w, h)
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            vm.engine.surfaceDestroyed()
                        }
                    })
                }
            },
            update = { it.holder.setFixedSize(pv.width, pv.height) },
        )

        // Status kiri atas
        Column(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 12.dp)) {
            if (rec) {
                val sec = elapsed / 1000
                Text("● REC %02d:%02d".format(sec / 60, sec % 60), color = Red, fontSize = 14.sp)
            }
            Text(
                "${s.recW}x${s.recH} · ${s.fps}fps · ${if (s.hevc) "HEVC" else "H.264"} · ${s.bitrateMbps}Mbps · ${s.profile.label}",
                color = Color.White, fontSize = 11.sp,
            )
            err?.let { Text(it, color = Color(0xFFFFAB91), fontSize = 11.sp) }
            note?.let { Text(it, color = Color(0xFFFFE082), fontSize = 11.sp) }
            saved?.let { Text(it, color = Color(0xFFA5D6A7), fontSize = 11.sp) }
            if (caps == null) Text("Kamera tidak ditemukan", color = Color.White, fontSize = 11.sp)
        }

        // Histogram kanan bawah preview
        if (s.analysis) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 12.dp)) {
                Histogram(an, Modifier.width(200.dp).size(width = 200.dp, height = 60.dp))
                Text(
                    "clip ▲%.1f%% ▼%.1f%% · tajam %.1f".format(an.clipHi, an.clipLo, an.sharp),
                    color = Color.White, fontSize = 10.sp,
                )
            }
        }

        // Kontrol kanan
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedButton(onClick = { panel = !panel }) { Text(if (panel) "Tutup" else "PRO", color = Color.White) }
            RecordButton(rec = rec, enabled = st == EngineState.PREVIEW || rec) {
                if (rec) vm.stop() else vm.record()
            }
        }

        AnimatedVisibility(panel, Modifier.align(Alignment.CenterStart)) {
            ProPanel(vm, locked = rec)
        }
    }
}

@Composable
private fun RecordButton(rec: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(76.dp).clip(CircleShape).border(3.dp, Color.White, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (rec) 28.dp else 58.dp)
                .clip(if (rec) RoundedCornerShape(6.dp) else CircleShape)
                .background(if (enabled) Red else Color.Gray)
        )
    }
}

@Composable
private fun Histogram(a: Analysis, modifier: Modifier) {
    Canvas(modifier.background(Color(0x99000000))) {
        val bins = 128
        val merged = FloatArray(bins) { i -> (a.hist[i * 2] + a.hist[i * 2 + 1]).toFloat() }
        val mx = (merged.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val bw = size.width / bins
        for (i in 0 until bins) {
            val hgt = sqrt(merged[i] / mx) * size.height
            drawRect(
                Color.White,
                topLeft = Offset(i * bw, size.height - hgt),
                size = GSize(bw * 0.85f, hgt),
            )
        }
    }
}

// ───────────────────────── Panel PRO ─────────────────────────

private val TABS = listOf("EXP", "FOKUS", "WB", "PROFIL", "VIDEO", "PRESET")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProPanel(vm: CamViewModel, locked: Boolean) {
    val s by vm.settings.collectAsState()
    val caps = vm.capsOf(s.cameraId)
    var tab by remember { mutableStateOf(0) }

    Surface(
        color = Color(0xE6101010), contentColor = Color.White,
        modifier = Modifier.width(360.dp).fillMaxHeight(),
    ) {
        Column {
            ScrollableTabRow(
                selectedTabIndex = tab, containerColor = Color.Transparent,
                contentColor = Color.White, edgePadding = 4.dp,
            ) {
                TABS.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, fontSize = 12.sp) })
                }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (caps == null) {
                    Text("Kamera tidak tersedia")
                } else when (tab) {
                    0 -> ExposureTab(vm, caps)
                    1 -> FocusTab(vm, caps)
                    2 -> WbTab(vm)
                    3 -> ProfileTab(vm, caps)
                    4 -> VideoTab(vm, caps, locked)
                    else -> PresetTab(vm)
                }
            }
        }
    }
}

@Composable
private fun ExposureTab(vm: CamViewModel, caps: CamCaps) {
    val s by vm.settings.collectAsState()
    if (!caps.manualSensor) Text("Kamera ini tidak punya MANUAL_SENSOR; exposure otomatis.", fontSize = 11.sp)
    ToggleRow("Auto exposure", s.autoExposure) { v -> vm.update { copy(autoExposure = v) } }
    if (!s.autoExposure && caps.manualSensor) {
        if (caps.isoMax > caps.isoMin) {
            val t = ln(s.iso.toFloat() / caps.isoMin) / ln(caps.isoMax.toFloat() / caps.isoMin)
            SliderRow("ISO ${s.iso}", t, 0f..1f) { tt ->
                vm.update {
                    copy(iso = (caps.isoMin * (caps.isoMax.toFloat() / caps.isoMin).pow(tt)).roundToInt())
                }
            }
        }
        val opts = caps.shutterOptions(s.fps)
        if (opts.size > 1) {
            val idx = opts.indexOf(s.shutterDenom).coerceAtLeast(0)
            SliderRow("Shutter 1/${s.shutterDenom}", idx.toFloat(), 0f..(opts.size - 1).toFloat(), opts.size - 2) { v ->
                vm.update { copy(shutterDenom = opts[v.roundToInt()]) }
            }
        }
    }
}

@Composable
private fun FocusTab(vm: CamViewModel, caps: CamCaps) {
    val s by vm.settings.collectAsState()
    ToggleRow("Autofocus", s.autoFocus) { v -> vm.update { copy(autoFocus = v) } }
    if (!s.autoFocus) {
        if (caps.minFocusDiopter > 0.01f) {
            val txt = if (s.focusDiopter < 0.05f) "∞" else "%.0f cm".format(100f / s.focusDiopter)
            SliderRow("Fokus $txt", s.focusDiopter, 0f..caps.minFocusDiopter) { v ->
                vm.update { copy(focusDiopter = v) }
            }
        } else Text("Lensa fokus tetap.", fontSize = 11.sp)
    }
}

@Composable
private fun WbTab(vm: CamViewModel) {
    val s by vm.settings.collectAsState()
    ToggleRow("Auto white balance", s.autoWb) { v -> vm.update { copy(autoWb = v) } }
    if (!s.autoWb) {
        SliderRow("Suhu ≈ ${s.kelvin}K", s.kelvin.toFloat(), 2000f..10000f, 79) { v ->
            vm.update { copy(kelvin = (v / 100f).roundToInt() * 100) }
        }
        Text(
            "Kelvin dihitung relatif dari hasil AWB beberapa frame pertama (aproksimasi).",
            fontSize = 10.sp,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileTab(vm: CamViewModel, caps: CamCaps) {
    val s by vm.settings.collectAsState()
    Text("Profil tonemap", fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LogProfile.values().forEach { p ->
            FilterChip(selected = s.profile == p, onClick = { vm.update { copy(profile = p) } },
                label = { Text(p.label) })
        }
    }
    if (s.profile == LogProfile.LOG) {
        val t = ln(s.logK / 4f) / ln(200f / 4f)
        SliderRow("Kekuatan log k=%.0f".format(s.logK), t, 0f..1f) { tt ->
            vm.update { copy(logK = 4f * (50f).pow(tt)) }
        }
    }
    ToggleRow("Hilangkan pemrosesan (NR, edge, shading, stabilisasi, dll)", s.noProcessing) { v ->
        vm.update { copy(noProcessing = v) }
    }
    ToggleRow("Histogram & clipping (C++)", s.analysis) { v -> vm.update { copy(analysis = v) } }
    Text(
        "Sensor manual: ${if (caps.manualSensor) "ya" else "tidak"} · Post-proc manual: ${if (caps.manualPost) "ya" else "tidak"}",
        fontSize = 10.sp,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoTab(vm: CamViewModel, caps: CamCaps, locked: Boolean) {
    val s by vm.settings.collectAsState()
    Text("Kamera", fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        vm.engine.cameras.forEach { c ->
            FilterChip(selected = s.cameraId == c.id, enabled = !locked,
                onClick = { vm.update { copy(cameraId = c.id) } }, label = { Text(c.label, fontSize = 11.sp) })
        }
    }
    Text("Resolusi", fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        caps.sizes.forEach { z ->
            FilterChip(selected = s.recW == z.width && s.recH == z.height, enabled = !locked,
                onClick = { vm.update { copy(recW = z.width, recH = z.height) } },
                label = { Text("${z.width}x${z.height}", fontSize = 11.sp) })
        }
    }
    Text("FPS", fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        caps.fpsFor(android.util.Size(s.recW, s.recH)).forEach { f ->
            FilterChip(selected = s.fps == f, enabled = !locked,
                onClick = { vm.update { copy(fps = f) } }, label = { Text("$f") })
        }
    }
    Text("Codec", fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = !s.hevc, enabled = !locked, onClick = { vm.update { copy(hevc = false) } }, label = { Text("H.264") })
        FilterChip(selected = s.hevc, enabled = !locked, onClick = { vm.update { copy(hevc = true) } }, label = { Text("HEVC") })
    }
    SliderRow("Bitrate ${s.bitrateMbps} Mbps", s.bitrateMbps.toFloat(), 8f..200f, 95, !locked) { v ->
        vm.update { copy(bitrateMbps = v.roundToInt()) }
    }
    ToggleRow("Audio mic (mentah bila didukung)", s.audio, !locked) { v -> vm.update { copy(audio = v) } }
}

@Composable
private fun PresetTab(vm: CamViewModel) {
    val names by vm.profiles.collectAsState()
    var name by remember { mutableStateOf("") }
    OutlinedTextField(
        value = name, onValueChange = { name = it }, singleLine = true,
        label = { Text("Nama profil") }, modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = { if (name.isNotBlank()) { vm.saveProfile(name); name = "" } }, enabled = name.isNotBlank()) {
        Text("Simpan pengaturan saat ini")
    }
    if (names.isEmpty()) Text("Belum ada profil tersimpan.", fontSize = 11.sp)
    names.forEach { n ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(n, Modifier.weight(1f))
            TextButton(onClick = { vm.loadProfile(n) }) { Text("Muat") }
            TextButton(onClick = { vm.deleteProfile(n) }) { Text("Hapus", color = Red) }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun SliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    steps: Int = 0, enabled: Boolean = true, onChange: (Float) -> Unit,
) {
    Column {
        Text(label, fontSize = 12.sp)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange,
            valueRange = range, steps = steps.coerceAtLeast(0), enabled = enabled,
        )
    }
}
