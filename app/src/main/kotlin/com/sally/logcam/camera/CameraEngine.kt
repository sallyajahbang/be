@file:Suppress("DEPRECATION")

package com.sally.logcam.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.media.AudioManager
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow

enum class EngineState { IDLE, PREVIEW, RECORDING, BUSY }

class Analysis(
    val hist: IntArray = IntArray(256),
    val clipHi: Float = 0f,
    val clipLo: Float = 0f,
    val sharp: Float = 0f,
    val mean: Float = 0f,
)

private data class SessionKey(val id: String, val pw: Int, val ph: Int, val analysis: Boolean)

/**
 * Mesin Camera2: preview SurfaceView + (opsional) analisis YUV kecil + MediaRecorder.
 * Semua operasi kamera berjalan di satu HandlerThread.
 */
class CameraEngine(context: Context) {
    private val ctx = context.applicationContext
    private val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("logcam-camera").also { it.start() }
    private val h = Handler(thread.looper)
    private val analyzer = NativeAnalyzer()

    val cameras: List<CamCaps> = try {
        mgr.cameraIdList.mapNotNull { CamCaps.build(mgr, it) }
    } catch (e: Exception) {
        emptyList()
    }

    val state = MutableStateFlow(EngineState.IDLE)
    val analysis = MutableStateFlow(Analysis())
    val error = MutableStateFlow<String?>(null)
    val note = MutableStateFlow<String?>(null)
    val lastSaved = MutableStateFlow<String?>(null)
    val previewSize = MutableStateFlow(Size(1920, 1080))
    val recordStartMs = MutableStateFlow(0L)

    private var settings = CamSettings()
    private var surface: Surface? = null
    private var surfW = 0
    private var surfH = 0
    private var permitted = false
    private var opening = false
    private var dirty = false
    private var analysisBroken = false

    private var chars: CameraCharacteristics? = null
    private var device: CameraDevice? = null
    private var deviceId: String? = null
    private var session: CameraCaptureSession? = null
    private var sessionKey: SessionKey? = null

    private var reader: ImageReader? = null
    private var analysisSurface: Surface? = null
    private var frameCounter = 0
    private val histBuf = IntArray(256)
    private val statBuf = FloatArray(4)

    private var recorder: MediaRecorder? = null
    private var recSurface: Surface? = null
    private var pfd: ParcelFileDescriptor? = null
    private var outUri: Uri? = null

    private var baseGains: RggbChannelVector? = null
    private var baseCcm: ColorSpaceTransform? = null
    private var awbFrames = 0

    private fun capsFor(id: String) = cameras.firstOrNull { it.id == id }
    private fun has(a: IntArray?, v: Int) = a != null && a.contains(v)

    // ───────────────────────── API publik ─────────────────────────

    fun setPermitted(p: Boolean) {
        h.post { permitted = p; maybeStart() }
    }

    fun apply(s: CamSettings) {
        h.post {
            val prev = settings
            settings = s
            capsFor(s.cameraId)?.let { previewSize.value = it.previewFor(Size(s.recW, s.recH)) }
            if (prev.cameraId != s.cameraId) analysisBroken = false
            when (state.value) {
                EngineState.RECORDING -> pushRequest()
                EngineState.BUSY -> dirty = true
                else -> maybeStart()
            }
        }
    }

    fun surfaceChanged(sf: Surface, w: Int, hh: Int) {
        h.post { surface = sf; surfW = w; surfH = hh; maybeStart() }
    }

    fun surfaceDestroyed() {
        runSync {
            finishRecording(restartPreview = false)
            closeCamera()
            surface = null
            surfW = 0
            surfH = 0
        }
    }

    fun startRecording() {
        h.post {
            if (state.value != EngineState.PREVIEW) return@post
            error.value = null
            lastSaved.value = null
            createSession(true)
        }
    }

    fun stopRecording() {
        h.post { if (state.value == EngineState.RECORDING) finishRecording(restartPreview = true) }
    }

    fun release() {
        runSync { finishRecording(false); closeCamera() }
        thread.quitSafely()
    }

    // ───────────────────────── siklus kamera ─────────────────────────

    private fun runSync(timeoutMs: Long = 2500, block: () -> Unit) {
        val latch = CountDownLatch(1)
        h.post { try { block() } finally { latch.countDown() } }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun maybeStart() {
        val sf = surface ?: return
        if (!permitted || !sf.isValid) return
        val s = settings
        val want = previewSize.value
        if (surfW != want.width || surfH != want.height) return // tunggu surface ter-resize
        if (opening) return
        if (state.value == EngineState.BUSY || state.value == EngineState.RECORDING) { dirty = true; return }
        if (device == null || deviceId != s.cameraId) { openCamera(s.cameraId); return }
        val key = SessionKey(s.cameraId, want.width, want.height, s.analysis && !analysisBroken)
        if (session == null || key != sessionKey) createSession(false) else pushRequest()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(id: String) {
        closeCamera()
        opening = true
        error.value = null
        baseGains = null
        baseCcm = null
        awbFrames = 0
        try {
            chars = mgr.getCameraCharacteristics(id)
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    opening = false
                    if (surface == null) { d.close(); return }
                    device = d
                    deviceId = id
                    createSession(false)
                }

                override fun onDisconnected(d: CameraDevice) {
                    opening = false
                    d.close()
                    if (device === d) { device = null; deviceId = null; session = null; state.value = EngineState.IDLE }
                }

                override fun onError(d: CameraDevice, e: Int) {
                    opening = false
                    d.close()
                    if (device === d) { device = null; deviceId = null; session = null }
                    state.value = EngineState.IDLE
                    error.value = "Kamera error ($e)"
                }
            }, h)
        } catch (e: Exception) {
            opening = false
            error.value = "Gagal membuka kamera: ${e.message}"
        }
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) {}
        session = null
        sessionKey = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        deviceId = null
        releaseReader()
        state.value = EngineState.IDLE
    }

    private fun releaseReader() {
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        analysisSurface = null
    }

    private fun setupReader(): ImageReader? {
        val c = capsFor(settings.cameraId) ?: return null
        val sz = c.analysisFor(previewSize.value) ?: return null
        val r = ImageReader.newInstance(sz.width, sz.height, ImageFormat.YUV_420_888, 2)
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (_: Exception) { null }
            if (img != null) {
                try {
                    frameCounter++
                    if (frameCounter % 4 == 0) analyzeImage(img)
                } finally {
                    img.close()
                }
            }
        }, h)
        reader = r
        return r
    }

    private fun analyzeImage(img: Image) {
        val p = img.planes[0]
        val buf = p.buffer
        if (!buf.isDirect) return
        analyzer.analyze(buf, img.width, img.height, p.rowStride, p.pixelStride, histBuf, statBuf)
        analysis.value = Analysis(histBuf.copyOf(), statBuf[0], statBuf[1], statBuf[2], statBuf[3])
    }

    private fun createSession(recording: Boolean) {
        val dev = device ?: return
        val ps = surface ?: return
        val s = settings
        state.value = EngineState.BUSY
        dirty = false
        try { session?.close() } catch (_: Exception) {}
        session = null
        releaseReader()

        val outs = ArrayList<Surface>()
        outs.add(ps)
        val wantAnalysis = s.analysis && !analysisBroken
        if (wantAnalysis) {
            setupReader()?.let { r -> outs.add(r.surface); analysisSurface = r.surface }
        }
        if (recording) {
            if (!prepareRecorder()) { createSession(false); return }
            outs.add(recSurface!!)
        }
        val pv = previewSize.value
        sessionKey = SessionKey(s.cameraId, pv.width, pv.height, wantAnalysis)

        try {
            dev.createCaptureSession(outs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(cs: CameraCaptureSession) {
                    if (device !== dev) { cs.close(); return }
                    session = cs
                    pushRequest()
                    if (recording) {
                        try {
                            recorder?.start()
                            recordStartMs.value = SystemClock.elapsedRealtime()
                            state.value = EngineState.RECORDING
                        } catch (e: Exception) {
                            error.value = "Gagal mulai rekam: ${e.message}"
                            discardOutput()
                            createSession(false)
                            return
                        }
                    } else {
                        state.value = EngineState.PREVIEW
                    }
                    if (dirty) { dirty = false; maybeStart() }
                }

                override fun onConfigureFailed(cs: CameraCaptureSession) {
                    if (recording) discardOutput()
                    if (wantAnalysis && analysisSurface != null && !analysisBroken) {
                        analysisBroken = true
                        note.value = "Analisis (histogram) tidak didukung dengan konfigurasi ini"
                        createSession(false)
                    } else if (recording) {
                        error.value = "Konfigurasi rekam tidak didukung (coba resolusi/fps lebih rendah)"
                        createSession(false)
                    } else {
                        error.value = "Sesi kamera gagal dikonfigurasi"
                        state.value = EngineState.IDLE
                    }
                }
            }, h)
        } catch (e: Exception) {
            error.value = "Gagal membuat sesi: ${e.message}"
            state.value = EngineState.IDLE
        }
    }

    // ───────────────────────── request manual ─────────────────────────

    private val captureCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult,
        ) {
            if (result.get(CaptureResult.CONTROL_AWB_MODE) == CameraMetadata.CONTROL_AWB_MODE_AUTO) {
                result.get(CaptureResult.COLOR_CORRECTION_GAINS)?.let { baseGains = it }
                result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { baseCcm = it }
                if (awbFrames < AWB_WARMUP) {
                    awbFrames++
                    if (awbFrames == AWB_WARMUP && !settings.autoWb) pushRequest()
                }
            }
        }
    }

    private fun pushRequest() {
        val cs = session ?: return
        try {
            val req = buildRequest() ?: return
            cs.setRepeatingRequest(req, captureCb, h)
        } catch (e: Exception) {
            error.value = "Gagal update kamera: ${e.message}"
        }
    }

    private fun offIf(
        b: CaptureRequest.Builder, c: CameraCharacteristics,
        key: CaptureRequest.Key<Int>, availKey: CameraCharacteristics.Key<IntArray>, off: Int,
    ) {
        if (has(c.get(availKey), off)) b.set(key, off)
    }

    private fun buildRequest(): CaptureRequest? {
        val dev = device ?: return null
        val c = chars ?: return null
        val s = settings
        val ci = capsFor(s.cameraId) ?: return null
        val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)

        surface?.let { b.addTarget(it) }
        analysisSurface?.let { b.addTarget(it) }
        recSurface?.let { b.addTarget(it) }

        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        b.set(CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_OFF)

        // ── Exposure ──
        if (s.autoExposure || !ci.manualSensor) {
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            fpsRange(c, s.fps)?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        } else {
            val frameNs = 1_000_000_000L / s.fps
            val exp = (1_000_000_000L / s.shutterDenom).coerceIn(ci.expMinNs, min(ci.expMaxNs, frameNs).coerceAtLeast(ci.expMinNs))
            b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, s.iso.coerceIn(ci.isoMin, ci.isoMax))
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, frameNs)
            if (c.get(CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE) != null) {
                b.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, 100)
            }
        }

        // ── Fokus ──
        val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        if (s.autoFocus && has(afModes, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        } else {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            if (ci.minFocusDiopter > 0f) {
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDiopter.coerceIn(0f, ci.minFocusDiopter))
            }
        }

        // ── White balance ──
        val gains = baseGains
        val ccm = baseCcm
        val warm = ci.manualPost && awbFrames < AWB_WARMUP
        when {
            s.autoWb || warm -> b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            ci.manualPost && gains != null && ccm != null -> {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinGains(gains, s.kelvin))
                b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, ccm)
            }
            else -> b.set(CaptureRequest.CONTROL_AWB_MODE, awbPreset(c, s.kelvin))
        }

        // ── Hilangkan pemrosesan ──
        if (s.noProcessing) {
            offIf(b, c, CaptureRequest.NOISE_REDUCTION_MODE,
                CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            offIf(b, c, CaptureRequest.EDGE_MODE,
                CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_OFF)
            offIf(b, c, CaptureRequest.HOT_PIXEL_MODE,
                CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES, CameraMetadata.HOT_PIXEL_MODE_OFF)
            offIf(b, c, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
                CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF)
            offIf(b, c, CaptureRequest.SHADING_MODE,
                CameraCharacteristics.SHADING_AVAILABLE_MODES, CameraMetadata.SHADING_MODE_OFF)
            offIf(b, c, CaptureRequest.DISTORTION_CORRECTION_MODE,
                CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES,
                CameraMetadata.DISTORTION_CORRECTION_MODE_OFF)
            offIf(b, c, CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES,
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
            offIf(b, c, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            offIf(b, c, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }

        // ── Profil tonemap (Log / Flat / Linear / Standar) ──
        val tm = c.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)
        val maxPts = c.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 0
        var msg: String? = null
        when {
            s.profile == LogProfile.STD -> {
                if (has(tm, CameraMetadata.TONEMAP_MODE_PRESET_CURVE)) {
                    b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_PRESET_CURVE)
                    b.set(CaptureRequest.TONEMAP_PRESET_CURVE, CameraMetadata.TONEMAP_PRESET_CURVE_SRGB)
                }
            }
            has(tm, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE) && maxPts >= 16 -> {
                b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
                b.set(CaptureRequest.TONEMAP_CURVE, Curves.build(s.profile, s.logK, min(maxPts, 64)))
            }
            has(tm, CameraMetadata.TONEMAP_MODE_GAMMA_VALUE) -> {
                b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_GAMMA_VALUE)
                b.set(CaptureRequest.TONEMAP_GAMMA, Curves.gamma(s.profile))
                msg = "Perangkat tanpa kurva kustom: memakai gamma sebagai pengganti profil"
            }
            else -> msg = "Perangkat ini tidak mendukung profil tonemap manual"
        }
        note.value = msg

        return b.build()
    }

    private fun fpsRange(c: CameraCharacteristics, fps: Int): Range<Int>? {
        val r = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return null
        return r.firstOrNull { it.lower == fps && it.upper == fps }
            ?: r.filter { it.upper == fps }.maxByOrNull { it.lower }
    }

    private fun rgbOf(k: Float): FloatArray {
        val t = k / 100f
        val r = if (t <= 66f) 255f else 329.698727446f * (t - 60f).pow(-0.1332047592f)
        val g = if (t <= 66f) 99.4708025861f * ln(t) - 161.1195681661f
        else 288.1221695283f * (t - 60f).pow(-0.0755148492f)
        val bl = if (t >= 66f) 255f else if (t <= 19f) 1f else 138.5177312231f * ln(t - 10f) - 305.0447927307f
        return floatArrayOf(r.coerceIn(1f, 255f), g.coerceIn(1f, 255f), bl.coerceIn(1f, 255f))
    }

    /** Geser gain AWB terakhir secara relatif terhadap 5500K (aproksimasi). */
    private fun kelvinGains(base: RggbChannelVector, k: Int): RggbChannelVector {
        val ref = rgbOf(5500f)
        val cur = rgbOf(k.toFloat())
        val fr = (ref[0] / cur[0]) / (ref[1] / cur[1])
        val fb = (ref[2] / cur[2]) / (ref[1] / cur[1])
        return RggbChannelVector(base.red * fr, base.greenEven, base.greenOdd, base.blue * fb)
    }

    private fun awbPreset(c: CameraCharacteristics, k: Int): Int {
        val want = when {
            k < 3300 -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
            k < 4600 -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
            k < 5800 -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
            k < 7000 -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            else -> CameraMetadata.CONTROL_AWB_MODE_SHADE
        }
        return if (has(c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES), want)) want
        else CameraMetadata.CONTROL_AWB_MODE_AUTO
    }

    // ───────────────────────── rekam ─────────────────────────

    private fun audioSource(s: CamSettings): Int {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (s.noProcessing && unprocessed) MediaRecorder.AudioSource.UNPROCESSED
        else MediaRecorder.AudioSource.CAMCORDER
    }

    private fun orientationHint(): Int {
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        val deg = when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val ci = capsFor(settings.cameraId)
        val so = ci?.sensorOrientation ?: 90
        return if (ci?.back != false) (so - deg + 360) % 360 else (so + deg) % 360
    }

    private fun prepareRecorder(): Boolean {
        val s = settings
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,
                    "LOGCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/SallyCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore menolak file baru")
            outUri = uri
            val fd = ctx.contentResolver.openFileDescriptor(uri, "w")
                ?: throw IllegalStateException("Tidak bisa membuka file output")
            pfd = fd

            val useAudio = s.audio &&
                ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            if (useAudio) r.setAudioSource(audioSource(s))
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(fd.fileDescriptor)
            r.setVideoEncodingBitRate(s.bitrateMbps * 1_000_000)
            r.setVideoFrameRate(s.fps)
            r.setVideoSize(s.recW, s.recH)
            r.setVideoEncoder(if (s.hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (useAudio) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(192_000)
                r.setAudioSamplingRate(48_000)
            }
            r.setOrientationHint(orientationHint())
            r.prepare()
            recorder = r
            recSurface = r.surface
            true
        } catch (e: Exception) {
            error.value = "Recorder gagal: ${e.message}"
            discardOutput()
            false
        }
    }

    private fun discardOutput() {
        try { recorder?.reset(); recorder?.release() } catch (_: Exception) {}
        recorder = null
        recSurface = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        outUri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
        outUri = null
        recordStartMs.value = 0
    }

    private fun finishRecording(restartPreview: Boolean) {
        val r = recorder ?: return
        try { session?.stopRepeating() } catch (_: Exception) {}
        try { session?.abortCaptures() } catch (_: Exception) {}
        var ok = true
        try { r.stop() } catch (e: RuntimeException) {
            ok = false
            error.value = "Rekaman gagal disimpan (terlalu singkat?)"
        }
        try { r.reset() } catch (_: Exception) {}
        r.release()
        recorder = null
        recSurface = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        val uri = outUri
        outUri = null
        recordStartMs.value = 0
        if (uri != null) {
            try {
                if (ok) {
                    val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    ctx.contentResolver.update(uri, v, null, null)
                    lastSaved.value = "Tersimpan di Movies/SallyCam"
                } else {
                    ctx.contentResolver.delete(uri, null, null)
                }
            } catch (_: Exception) {}
        }
        state.value = EngineState.PREVIEW
        if (restartPreview) createSession(false)
    }

    companion object {
        private const val AWB_WARMUP = 20
    }
}
