package com.example.cam2

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit

/** Objek hasil deteksi. Koordinat 0..1 pada frame tegak (belum di-mirror untuk kamera depan). */
data class Det(val tid: Int?, val label: String, val l: Float, val t: Float, val r: Float, val b: Float) {
    fun contains(x: Float, y: Float) = x in l..r && y in t..b
    val area: Float get() = (r - l) * (b - t)
}

enum class FlashMode { OFF, AUTO, ON }

/**
 * Satu frame preview bokeh (sudah tegak + di-blur). [bmp] dipakai ulang secara bergiliran,
 * [seq] berubah tiap frame supaya UI tahu harus menggambar ulang.
 */
data class BokehFrame(val bmp: Bitmap, val seq: Long)

/** Mask subjek pada orientasi tegak: a[i] 0..255, 255 = subjek. */
private class AlphaMask(val w: Int, val h: Int, val a: ByteArray)

data class UiState(
    val facingBack: Boolean = true,
    val hasBothFacings: Boolean = false,
    val flash: FlashMode = FlashMode.AUTO,
    val flashAvailable: Boolean = false,
    val zoom: Float = 1f,
    val maxZoom: Float = 1f,
    /** lebar/tinggi preview seperti yang tampil di layar (potret). */
    val previewAspect: Float = 3f / 4f,
    val capturing: Boolean = false,
    val cameraOpen: Boolean = false,
    val lastUri: Uri? = null,
    val message: String? = null,
    val bokeh: Boolean = false,
    val selectedTid: Int? = null,
)

data class DebugInfo(val lines: List<String> = listOf("menunggu kamera…"))

/**
 * Pengendali Camera2 untuk mode foto.
 *
 * Threading:
 *  - Semua state kamera hanya disentuh di [camHandler] (thread "cam2-camera").
 *  - Penyimpanan JPEG di [saveHandler], analisis luma di [analysisHandler]. Ketiganya terpisah
 *    supaya UI thread dan pipeline preview tidak pernah menunggu I/O.
 */
class CameraController(context: Context) {

    private companion object {
        const val TAG = "Cam2"
        const val JPEG_QUALITY = 95
        const val MAX_PREVIEW_PIXELS = 1920L * 1080L
        const val MAX_ANALYSIS_PIXELS = 400_000L
        const val CAPTURE_TIMEOUT_MS = 2500L
        const val TAP_FOCUS_HOLD_MS = 4000L
        const val DEBUG_PERIOD_MS = 250L
        const val ANALYSIS_EVERY_N_FRAMES = 3
        const val ZOOM_SMOOTHING = 0.25f
        /** Segmentasi subjek untuk preview bokeh: tiap N frame analisis (mask dipakai ulang di antaranya). */
        const val SEG_EVERY_N_FRAMES = 6
        const val SEG_TIMEOUT_MS = 1500L
        /** Pelacakan pilihan: EMA kotak (0..1 = seluruhnya kotak baru), IoU minimum, dan jumlah miss sebelum lepas. */
        const val SEL_SMOOTH = 0.5f
        const val SEL_MIN_IOU = 0.2f
        const val SEL_MAX_MISS = 12
    }

    private enum class Phase { PREVIEW, WAITING_LOCK, WAITING_PRECAPTURE, WAITING_NON_PRECAPTURE, CAPTURING }

    private class Cfg(
        val id: String,
        val facingBack: Boolean,
        val sensorOrientation: Int,
        val active: Rect,
        val previewSize: Size,
        val jpegSize: Size,
        val analysisSize: Size?,
        val maxZoom: Float,
        val afAvailable: Boolean,
        val flashAvailable: Boolean,
        val hwLevel: String,
    )

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private val camThread = HandlerThread("cam2-camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val saveThread = HandlerThread("cam2-save").apply { start() }
    private val saveHandler = Handler(saveThread.looper)
    private val analysisThread = HandlerThread("cam2-analysis").apply { start() }
    private val analysisHandler = Handler(analysisThread.looper)
    private val segThread = HandlerThread("cam2-seg").apply { start() }
    private val segHandler = Handler(segThread.looper)
    private val camExecutor = Executor { camHandler.post(it) }

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    private val _debug = MutableStateFlow(DebugInfo())
    val debug: StateFlow<DebugInfo> = _debug.asStateFlow()
    private val _bokehFrame = MutableStateFlow<BokehFrame?>(null)
    /** Preview bokeh live; null = tampilkan preview kamera biasa. */
    val bokehFrame: StateFlow<BokehFrame?> = _bokehFrame.asStateFlow()

    private val nativeInfo: String = try {
        NativeBridge.info()
    } catch (t: Throwable) {
        Log.e(TAG, "native lib gagal dimuat", t); "native: GAGAL"
    }

    // ---- state yang hanya disentuh di camHandler -------------------------------------------
    private var cfg: Cfg? = null
    private var started = false
    private var opening = false
    private var surfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var jpegReader: ImageReader? = null
    private var analysisReader: ImageReader? = null

    private var flash = FlashMode.AUTO
    private var zoom = 1f
    private var tapRegions: Array<MeteringRectangle>? = null
    private var tapFocusActive = false
    private var zoomTarget = 1f
    @Volatile private var bokehOn = false
    @Volatile private var selectedTid: Int? = null
    @Volatile private var selRect: RectF? = null
    private var missCount = 0                // hanya di analysisHandler
    @Volatile private var shotBokehRect: RectF? = null
    @Volatile private var shotOrientation = 0
    private val _det = MutableStateFlow<List<Det>>(emptyList())
    val detections: StateFlow<List<Det>> = _det.asStateFlow()
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    private val segmenter = SubjectSegmentation.getClient(
        SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
    )
    // ---- bokeh live (segHandler + analysisHandler) -----------------------------------------
    @Volatile private var liveMask: AlphaMask? = null
    private val segBusy = AtomicBoolean(false)
    private var segCounter = 0               // hanya di analysisHandler
    private val liveBitmaps = arrayOfNulls<Bitmap>(3)   // ring: UI bisa masih menggambar slot sebelumnya
    private var liveBitmapIdx = 0            // hanya di analysisHandler
    private var bokehSeq = 0L                // hanya di analysisHandler
    // status untuk debug overlay
    @Volatile private var segOk = 0
    @Volatile private var segFail = 0
    @Volatile private var segStatus = "-"
    @Volatile private var renderRc = 0

    private var phase = Phase.PREVIEW
    private var capturing = false
    private var usedLock = false

    private var lastAf: Int? = null
    private var lastAe: Int? = null
    private var lastIso: Int? = null
    private var lastExpNs: Long? = null
    private var lastFocusDiopter: Float? = null
    private var lastFrameDurNs: Long? = null

    private var fpsWindowStart = 0L
    private var fpsFrames = 0
    private var fps = 0f

    // ---- state lintas thread ---------------------------------------------------------------
    @Volatile private var deviceOrientation = 0
    @Volatile private var analysisSnap: FloatArray? = null
    @Volatile private var tPressed = 0L
    @Volatile private var tShutter = 0L
    @Volatile private var tCaptured = 0L
    @Volatile private var tSaved = 0L
    @Volatile private var saveMs = 0L
    @Volatile private var saveBytes = 0
    @Volatile private var lastPath = "-"
    private val analysisOut = FloatArray(5)
    private var analysisCounter = 0

    private val orientationListener = object : OrientationEventListener(appContext) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation != ORIENTATION_UNKNOWN) deviceOrientation = orientation
        }
    }

    init {
        cfg = buildCfg(true) ?: buildCfg(false)
        cfg?.let { applyCfgToUi(it) }
            ?: _ui.update { it.copy(message = "Kamera tidak ditemukan") }
        _ui.update { it.copy(hasBothFacings = buildCfg(true) != null && buildCfg(false) != null) }
    }

    // =========================================================================================
    // API publik (aman dipanggil dari thread mana pun)
    // =========================================================================================

    fun start() = camHandler.post {
        started = true
        orientationListener.enable()
        camHandler.removeCallbacks(debugTicker)
        camHandler.post(debugTicker)
        maybeOpen()
    }

    fun stop() = camHandler.post {
        started = false
        orientationListener.disable()
        camHandler.removeCallbacks(debugTicker)
        closeCamera()
    }

    fun release() {
        camHandler.post {
            started = false
            orientationListener.disable()
            camHandler.removeCallbacks(debugTicker)
            closeCamera()
            surfaceTexture?.release()
            surfaceTexture = null
            camThread.quitSafely()
        }
        saveThread.quitSafely()
        analysisThread.quitSafely()
        segThread.quitSafely()
    }

    fun surfaceAvailable(st: SurfaceTexture) = camHandler.post {
        surfaceTexture = st
        maybeOpen()
    }

    /** Dipanggil dari onSurfaceTextureDestroyed; SurfaceTexture kita rilis sendiri setelah kamera ditutup. */
    fun surfaceDestroyed(st: SurfaceTexture) = camHandler.post {
        closeCamera()
        if (surfaceTexture === st) surfaceTexture = null
        st.release()
    }

    fun takePhoto() = camHandler.post { onTakePhoto() }

    fun switchCamera() = camHandler.post {
        val c = cfg ?: return@post
        val next = buildCfg(!c.facingBack) ?: return@post
        closeCamera()
        cfg = next
        zoom = 1f; zoomTarget = 1f; tapRegions = null; tapFocusActive = false
        applyCfgToUi(next)
        maybeOpen()
    }

    fun cycleFlash() = camHandler.post {
        val c = cfg ?: return@post
        if (!c.flashAvailable) return@post
        flash = when (flash) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.OFF
        }
        _ui.update { it.copy(flash = flash) }
        pushRepeating()
    }

    /** Pinch hanya mengubah target; zoom sebenarnya mengejar target tiap frame (lihat animateZoom). */
    fun zoomBy(factor: Float) = camHandler.post {
        val c = cfg ?: return@post
        zoomTarget = zoomCurve(zoomTarget, factor, c.maxZoom)
    }

    /** Pilih objek di titik sentuh (koordinat preview 0..1). Tidak mengubah fokus. */
    fun onPreviewTap(nx: Float, ny: Float) = camHandler.post {
        val c = cfg ?: return@post
        val ux = if (c.facingBack) nx else 1f - nx
        val hit = detections.value.filter { it.contains(ux, ny) }.minByOrNull { it.area } ?: return@post
        selectedTid = hit.tid
        selRect = RectF(hit.l, hit.t, hit.r, hit.b)
        _ui.update { it.copy(selectedTid = hit.tid) }
    }

    fun toggleBokeh() = camHandler.post {
        bokehOn = !bokehOn
        if (!bokehOn) {
            liveMask = null
            _bokehFrame.value = null
        }
        _ui.update { it.copy(bokeh = bokehOn) }
    }

    /**
     * Kurva zoom khusus untuk pinch. Sensitivitas dibuat bertingkat:
     *  - dekat 1x (wide) gerakan jari sangat halus, untuk framing presisi;
     *  - makin ke tele, sensitivitas naik kuadratik, supaya zoom 10x tetap bisa dicapai cepat.
     * Zoom dihitung di skala log agar terasa linear bagi mata. Pinch-in di dekat 1x otomatis
     * snap ke 1.0x.
     */
    private fun zoomCurve(current: Float, factor: Float, maxZoom: Float): Float {
        if (maxZoom <= 1f) return 1f
        val pos = (ln(current) / ln(maxZoom)).coerceIn(0f, 1f)   // 0 = 1x, 1 = zoom maks
        val sens = 0.35f + 1.4f * pos * pos
        var z = exp(ln(current) + ln(factor) * sens).coerceIn(1f, maxZoom)
        if (factor < 1f && z < 1.05f) z = 1f
        return z
    }

    /** [nx], [ny] = posisi sentuhan ternormalisasi (0..1) pada preview yang tampil. */
    fun focusAt(nx: Float, ny: Float) = camHandler.post {
        val c = cfg ?: return@post
        val s = session ?: return@post
        val b = previewBuilder ?: return@post
        if (phase != Phase.PREVIEW) return@post

        tapRegions = arrayOf(MeteringRectangle(regionAround(c, nx, ny), MeteringRectangle.METERING_WEIGHT_MAX - 1))
        tapFocusActive = c.afAvailable
        applyCommon(b, c)
        try {
            if (c.afAvailable) {
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
                s.capture(b.build(), null, camHandler)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, camHandler)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            }
            s.setRepeatingRequest(b.build(), previewCallback, camHandler)
        } catch (e: Exception) {
            Log.w(TAG, "focusAt gagal", e)
        }
        camHandler.removeCallbacks(resetTapFocus)
        camHandler.postDelayed(resetTapFocus, TAP_FOCUS_HOLD_MS)
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }

    // =========================================================================================
    // Pemilihan kamera & ukuran
    // =========================================================================================

    private fun buildCfg(back: Boolean): Cfg? {
        val want = if (back) CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
        try {
            for (id in manager.cameraIdList) {
                val c = manager.getCameraCharacteristics(id)
                if (c.get(CameraCharacteristics.LENS_FACING) != want) continue
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                if (caps != null && !caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) continue
                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue

                val jpeg = map.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { area(it) } ?: continue
                val ratio = jpeg.width.toFloat() / jpeg.height
                fun same(s: Size) = abs(s.width.toFloat() / s.height - ratio) < 0.02f

                val prevAll = map.getOutputSizes(SurfaceTexture::class.java) ?: continue
                val preview = prevAll.filter { same(it) && area(it) <= MAX_PREVIEW_PIXELS }.maxByOrNull { area(it) }
                    ?: prevAll.filter { area(it) <= MAX_PREVIEW_PIXELS }.maxByOrNull { area(it) }
                    ?: prevAll.minByOrNull { area(it) } ?: continue

                val analysis = map.getOutputSizes(ImageFormat.YUV_420_888)
                    ?.filter { same(it) && area(it) <= MAX_ANALYSIS_PIXELS }
                    ?.maxByOrNull { area(it) }

                val rawMaxZoom: Float = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper ?: 1f
                } else {
                    c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
                }
                val maxZoom = rawMaxZoom.coerceIn(1f, 10f)

                val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "L3"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXT"
                    else -> "?"
                }
                return Cfg(
                    id = id,
                    facingBack = back,
                    sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                    active = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: continue,
                    previewSize = preview,
                    jpegSize = jpeg,
                    analysisSize = analysis,
                    maxZoom = maxZoom,
                    afAvailable = afModes?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true,
                    flashAvailable = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                    hwLevel = level,
                )
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "buildCfg gagal", e)
        }
        return null
    }

    private fun area(s: Size) = s.width.toLong() * s.height

    private fun applyCfgToUi(c: Cfg) {
        val rotated = c.sensorOrientation % 180 == 90
        val aspect = if (rotated) c.previewSize.height.toFloat() / c.previewSize.width
        else c.previewSize.width.toFloat() / c.previewSize.height
        _ui.update {
            it.copy(
                facingBack = c.facingBack, flashAvailable = c.flashAvailable, flash = flash,
                zoom = 1f, maxZoom = c.maxZoom,
                previewAspect = aspect, cameraOpen = false,
            )
        }
    }

    // =========================================================================================
    // Buka / tutup kamera & session
    // =========================================================================================

    @SuppressLint("MissingPermission")
    private fun maybeOpen() {
        if (!started || surfaceTexture == null || device != null || opening) return
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        val c = cfg ?: return
        opening = true
        try {
            manager.openCamera(c.id, stateCallback, camHandler)
        } catch (e: Exception) {
            opening = false
            postMessage("Gagal membuka kamera: ${e.message}")
        }
    }

    private val stateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(cd: CameraDevice) {
            opening = false
            if (!started || cd.id != cfg?.id || surfaceTexture == null) {
                cd.close()
                maybeOpen()
                return
            }
            device = cd
            createSession(withAnalysis = true)
        }

        override fun onDisconnected(cd: CameraDevice) {
            opening = false
            cd.close()
            if (device === cd) device = null
            closeCamera()
        }

        override fun onError(cd: CameraDevice, error: Int) {
            opening = false
            cd.close()
            if (device === cd) device = null
            closeCamera()
            postMessage("Error kamera ($error)")
        }
    }

    private fun createSession(withAnalysis: Boolean) {
        val c = cfg ?: return
        val dev = device ?: return
        val st = surfaceTexture ?: return
        releaseOutputs()

        st.setDefaultBufferSize(c.previewSize.width, c.previewSize.height)
        val ps = Surface(st)
        previewSurface = ps

        val jr = ImageReader.newInstance(c.jpegSize.width, c.jpegSize.height, ImageFormat.JPEG, 3)
        jr.setOnImageAvailableListener({ r -> onJpegAvailable(r) }, saveHandler)
        jpegReader = jr

        val outputs = mutableListOf(OutputConfiguration(ps), OutputConfiguration(jr.surface))
        val useAnalysis = withAnalysis && c.analysisSize != null
        if (useAnalysis) {
            val a = c.analysisSize!!
            val ar = ImageReader.newInstance(a.width, a.height, ImageFormat.YUV_420_888, 3)
            ar.setOnImageAvailableListener({ r -> onAnalysisAvailable(r) }, analysisHandler)
            analysisReader = ar
            outputs += OutputConfiguration(ar.surface)
        }

        val cb = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (device !== dev) {
                    s.close(); return
                }
                session = s
                startPreview()
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                Log.w(TAG, "configure gagal (analysis=$useAnalysis)")
                if (useAnalysis && device === dev) createSession(withAnalysis = false)
                else postMessage("Konfigurasi sesi kamera gagal")
            }
        }
        try {
            dev.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, camExecutor, cb))
        } catch (e: Exception) {
            postMessage("Gagal membuat sesi: ${e.message}")
        }
    }

    private fun startPreview() {
        val dev = device ?: return
        val s = session ?: return
        val c = cfg ?: return
        val ps = previewSurface ?: return
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(ps)
            analysisReader?.let { b.addTarget(it.surface) }
            applyCommon(b, c)
            previewBuilder = b
            phase = Phase.PREVIEW
            s.setRepeatingRequest(b.build(), previewCallback, camHandler)
            _ui.update { it.copy(cameraOpen = true) }
        } catch (e: Exception) {
            postMessage("Gagal memulai preview: ${e.message}")
        }
    }

    private fun releaseOutputs() {
        try { analysisReader?.close() } catch (_: Exception) {}
        try { jpegReader?.close() } catch (_: Exception) {}
        analysisReader = null
        jpegReader = null
        previewSurface?.release()
        previewSurface = null
    }

    private fun closeCamera() {
        camHandler.removeCallbacks(captureTimeout)
        camHandler.removeCallbacks(resetTapFocus)
        phase = Phase.PREVIEW
        capturing = false
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        previewBuilder = null
        releaseOutputs()
        _ui.update { it.copy(cameraOpen = false, capturing = false) }
    }

    // =========================================================================================
    // Parameter request
    // =========================================================================================

    private fun applyCommon(b: CaptureRequest.Builder, c: Cfg) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        if (c.afAvailable) {
            b.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (tapFocusActive) CameraMetadata.CONTROL_AF_MODE_AUTO else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
        }
        val ae = when {
            !c.flashAvailable -> CameraMetadata.CONTROL_AE_MODE_ON
            flash == FlashMode.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
            flash == FlashMode.ON -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            else -> CameraMetadata.CONTROL_AE_MODE_ON
        }
        b.set(CaptureRequest.CONTROL_AE_MODE, ae)
        b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            b.set(CaptureRequest.SCALER_CROP_REGION, cropFor(c, zoom))
        }
        tapRegions?.let {
            b.set(CaptureRequest.CONTROL_AF_REGIONS, it)
            b.set(CaptureRequest.CONTROL_AE_REGIONS, it)
        }
    }

    private fun pushRepeating() {
        val c = cfg ?: return
        val b = previewBuilder ?: return
        val s = session ?: return
        applyCommon(b, c)
        try {
            s.setRepeatingRequest(b.build(), previewCallback, camHandler)
        } catch (e: Exception) {
            Log.w(TAG, "pushRepeating gagal", e)
        }
    }

    private fun cropFor(c: Cfg, z: Float): Rect {
        val a = c.active
        val w = (a.width() / z).toInt()
        val h = (a.height() / z).toInt()
        val l = a.left + (a.width() - w) / 2
        val t = a.top + (a.height() - h) / 2
        return Rect(l, t, l + w, t + h)
    }

    /** Ubah titik sentuh (koordinat layar potret) menjadi persegi pada koordinat sensor. */
    private fun regionAround(c: Cfg, nxIn: Float, nyIn: Float): Rect {
        val nx = if (c.facingBack) nxIn else 1f - nxIn        // preview depan dicerminkan di UI
        val ny = nyIn
        val (sx, sy) = when (c.sensorOrientation) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
        val crop = cropFor(c, zoom)
        val cx = crop.left + sx * crop.width()
        val cy = crop.top + sy * crop.height()
        val half = (max(crop.width(), crop.height()) * 0.08f).roundToInt()
        val a = c.active
        val l = (cx.roundToInt() - half).coerceIn(a.left, a.right - 2 * half - 1)
        val t = (cy.roundToInt() - half).coerceIn(a.top, a.bottom - 2 * half - 1)
        return Rect(l, t, l + 2 * half, t + 2 * half)
    }

    private val resetTapFocus = Runnable {
        tapRegions = null
        tapFocusActive = false
        val c = cfg ?: return@Runnable
        val s = session ?: return@Runnable
        val b = previewBuilder ?: return@Runnable
        if (phase != Phase.PREVIEW) return@Runnable
        applyCommon(b, c)
        try {
            if (c.afAvailable) {
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
                s.capture(b.build(), null, camHandler)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
            }
            s.setRepeatingRequest(b.build(), previewCallback, camHandler)
        } catch (e: Exception) {
            Log.w(TAG, "resetTapFocus gagal", e)
        }
    }

    // =========================================================================================
    // Hasil frame preview + state machine pengambilan foto
    // =========================================================================================

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            handleResult(result)
        }
    }

    private fun handleResult(result: CaptureResult) {
        val now = SystemClock.elapsedRealtime()
        if (fpsWindowStart == 0L) fpsWindowStart = now
        fpsFrames++
        if (now - fpsWindowStart >= 1000) {
            fps = fpsFrames * 1000f / (now - fpsWindowStart)
            fpsFrames = 0
            fpsWindowStart = now
        }
        lastAf = result.get(CaptureResult.CONTROL_AF_STATE)
        lastAe = result.get(CaptureResult.CONTROL_AE_STATE)
        lastIso = result.get(CaptureResult.SENSOR_SENSITIVITY)
        lastExpNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        lastFocusDiopter = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
        lastFrameDurNs = result.get(CaptureResult.SENSOR_FRAME_DURATION)

        if (phase == Phase.PREVIEW) animateZoom()
        when (phase) {
            Phase.WAITING_LOCK -> {
                val af = lastAf
                if (af == null || af == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    af == CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                ) {
                    val ae = lastAe
                    if (ae == null || ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED) captureStill()
                    else runPrecapture()
                }
            }
            Phase.WAITING_PRECAPTURE -> {
                val ae = lastAe
                if (ae == null || ae == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE ||
                    ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED ||
                    ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED
                ) phase = Phase.WAITING_NON_PRECAPTURE
            }
            Phase.WAITING_NON_PRECAPTURE -> {
                val ae = lastAe
                if (ae == null || ae != CameraMetadata.CONTROL_AE_STATE_PRECAPTURE) captureStill()
            }
            else -> Unit
        }
    }

    /** Zoom mengejar zoomTarget secara eksponensial di skala log; setiap frame preview = satu langkah. */
    private fun animateZoom() {
        if (zoom == zoomTarget) return
        val c = cfg ?: return
        val diff = ln(zoomTarget) - ln(zoom)
        zoom = if (abs(diff) < 0.002f) zoomTarget
        else exp(ln(zoom) + diff * ZOOM_SMOOTHING).coerceIn(1f, c.maxZoom)
        _ui.update { it.copy(zoom = zoom) }
        pushRepeating()
    }

    private fun onTakePhoto() {
        val c = cfg ?: return
        if (session == null || capturing || phase != Phase.PREVIEW) return
        capturing = true
        usedLock = false
        shotBokehRect = if (bokehOn) selRect?.let { RectF(it) } else null
        shotOrientation = jpegOrientation(c)
        tPressed = SystemClock.elapsedRealtime()
        tShutter = 0; tCaptured = 0; tSaved = 0
        _ui.update { it.copy(capturing = true) }

        // Jalur cepat: fokus & eksposur sudah siap -> langsung jepret (shutter lag minimal).
        val afReady = !c.afAvailable || lastAf == CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            lastAf == CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED
        val aeReady = lastAe == null || lastAe == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
            lastAe == CameraMetadata.CONTROL_AE_STATE_LOCKED
        if (afReady && aeReady && !(flash == FlashMode.ON && c.flashAvailable)) {
            captureStill()
            return
        }
        usedLock = true
        camHandler.postDelayed(captureTimeout, CAPTURE_TIMEOUT_MS)
        if (c.afAvailable) lockFocus() else runPrecapture()
    }

    private val captureTimeout = Runnable {
        if (phase != Phase.PREVIEW && phase != Phase.CAPTURING) {
            Log.w(TAG, "timeout AF/AE, jepret paksa")
            captureStill()
        }
    }

    private fun lockFocus() {
        val b = previewBuilder ?: return abortCapture()
        val s = session ?: return abortCapture()
        try {
            phase = Phase.WAITING_LOCK
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            s.capture(b.build(), previewCallback, camHandler)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
        } catch (e: Exception) {
            Log.w(TAG, "lockFocus gagal", e); abortCapture()
        }
    }

    private fun runPrecapture() {
        val b = previewBuilder ?: return abortCapture()
        val s = session ?: return abortCapture()
        try {
            phase = Phase.WAITING_PRECAPTURE
            b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
            s.capture(b.build(), previewCallback, camHandler)
            b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
        } catch (e: Exception) {
            Log.w(TAG, "precapture gagal", e); abortCapture()
        }
    }

    private fun captureStill() {
        if (phase == Phase.CAPTURING) return
        camHandler.removeCallbacks(captureTimeout)
        val c = cfg ?: return abortCapture()
        val dev = device ?: return abortCapture()
        val s = session ?: return abortCapture()
        val jr = jpegReader ?: return abortCapture()
        phase = Phase.CAPTURING
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(jr.surface)
            applyCommon(b, c)
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation(c))
            b.set(CaptureRequest.JPEG_QUALITY, JPEG_QUALITY.toByte())
            s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureStarted(se: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frameNumber: Long) {
                    tShutter = SystemClock.elapsedRealtime()
                }

                override fun onCaptureCompleted(se: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    tCaptured = SystemClock.elapsedRealtime()
                    finishCapture()
                }

                override fun onCaptureFailed(se: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                    postMessage("Pengambilan foto gagal")
                    finishCapture()
                }
            }, camHandler)
        } catch (e: Exception) {
            Log.w(TAG, "captureStill gagal", e)
            postMessage("Pengambilan foto gagal: ${e.message}")
            abortCapture()
        }
    }

    private fun finishCapture() {
        val c = cfg
        val b = previewBuilder
        val s = session
        if (usedLock && c != null && b != null && s != null) {
            try {
                if (c.afAvailable && !tapFocusActive) b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
                b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL)
                s.capture(b.build(), null, camHandler)
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE)
            } catch (e: Exception) {
                Log.w(TAG, "unlock gagal", e)
            }
        }
        phase = Phase.PREVIEW
        capturing = false
        _ui.update { it.copy(capturing = false) }
    }

    private fun abortCapture() {
        camHandler.removeCallbacks(captureTimeout)
        phase = Phase.PREVIEW
        capturing = false
        _ui.update { it.copy(capturing = false) }
    }

    /** Rumus resmi dari dokumentasi CameraCharacteristics.SENSOR_ORIENTATION. */
    private fun jpegOrientation(c: Cfg): Int {
        val dev = (deviceOrientation + 45) / 90 * 90 % 360
        val sign = if (c.facingBack) -1 else 1
        return (c.sensorOrientation + dev * sign + 360) % 360
    }

    // =========================================================================================
    // Simpan JPEG (thread cam2-save)
    // =========================================================================================

    private fun onJpegAvailable(reader: ImageReader) {
        val image = try { reader.acquireNextImage() } catch (e: Exception) { null } ?: return
        try {
            savePhoto(image)
        } catch (e: Exception) {
            Log.e(TAG, "simpan gagal", e)
            postMessage("Gagal menyimpan foto: ${e.message}")
        } finally {
            image.close()
        }
    }

    private fun savePhoto(image: Image) {
        val buf = image.planes[0].buffer
        val size = buf.remaining()
        val bokehRect = shotBokehRect
        val jpeg = if (bokehRect != null) ByteArray(size).also { buf.duplicate().get(it) } else null
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val name = "IMG_$stamp.jpg"
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cam2")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            postMessage("Gagal membuat file foto")
            return
        }
        val t0 = SystemClock.elapsedRealtime()
        var written = -1
        try {
            resolver.openFileDescriptor(uri, "w")?.use { pfd ->
                written = NativeBridge.writeBuffer(buf, size, pfd.fd)   // C++: write() langsung dari buffer kamera
            }
        } catch (e: Exception) {
            Log.e(TAG, "tulis gagal", e)
        }
        if (written != size) {
            resolver.delete(uri, null, null)
            postMessage("Tulis file gagal ($written/$size)")
            return
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        val t1 = SystemClock.elapsedRealtime()
        saveMs = t1 - t0
        saveBytes = size
        tSaved = t1
        lastPath = "Pictures/Cam2/$name"
        _ui.update { it.copy(lastUri = uri) }
        if (bokehRect != null && jpeg != null) {
            try {
                makeBokeh(jpeg, bokehRect, shotOrientation)
            } catch (e: Exception) {
                Log.w(TAG, "bokeh gagal", e)
                postMessage("Bokeh gagal: ${e.message}")
            }
        }
    }

    // =========================================================================================
    // Analisis luma (thread cam2-analysis) -> C++/NEON
    // =========================================================================================

    /** Deteksi objek pada frame analisis (thread cam2-analysis). */
    private fun detect(img: Image) {
        val c = cfg ?: return
        val rot = c.sensorOrientation
        val objs = try {
            Tasks.await(objectDetector.process(InputImage.fromMediaImage(img, rot)), 400, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "deteksi gagal", e)
            return
        }
        val rotated = rot % 180 == 90
        val upW = (if (rotated) img.height else img.width).toFloat()
        val upH = (if (rotated) img.width else img.height).toFloat()
        val list = objs.map { o ->
            val b = o.boundingBox
            Det(
                o.trackingId,
                o.labels.firstOrNull()?.text ?: "objek",
                (b.left / upW).coerceIn(0f, 1f),
                (b.top / upH).coerceIn(0f, 1f),
                (b.right / upW).coerceIn(0f, 1f),
                (b.bottom / upH).coerceIn(0f, 1f),
            )
        }
        _det.value = list
        updateSelection(list)
    }

    private fun iou(d: Det, r: RectF): Float {
        val il = max(d.l, r.left)
        val it = max(d.t, r.top)
        val ir = min(d.r, r.right)
        val ib = min(d.b, r.bottom)
        val inter = max(0f, ir - il) * max(0f, ib - it)
        val union = d.area + (r.right - r.left) * (r.bottom - r.top) - inter
        return if (union <= 0f) 0f else inter / union
    }

    /**
     * Pelacakan objek terpilih. Urutan pencocokan: tracking id, lalu IoU terbesar dengan kotak
     * sebelumnya. Kotak dihaluskan (EMA) supaya tidak bergetar. Kalau objek hilang beberapa kali
     * berturut-turut, pilihan dilepas. Saat bokeh ON dan belum ada pilihan, objek terbesar yang
     * dekat tengah dipilih otomatis supaya efeknya langsung terlihat.
     */
    private fun updateSelection(list: List<Det>) {
        val cur = selRect
        val tid = selectedTid
        var match: Det? = tid?.let { id -> list.firstOrNull { it.tid == id } }
        if (match == null && cur != null) {
            val best = list.maxByOrNull { iou(it, cur) }
            if (best != null && iou(best, cur) >= SEL_MIN_IOU) match = best
        }
        if (match != null) {
            missCount = 0
            val tgt = RectF(match.l, match.t, match.r, match.b)
            selRect = if (cur == null) tgt else RectF(
                cur.left + (tgt.left - cur.left) * SEL_SMOOTH,
                cur.top + (tgt.top - cur.top) * SEL_SMOOTH,
                cur.right + (tgt.right - cur.right) * SEL_SMOOTH,
                cur.bottom + (tgt.bottom - cur.bottom) * SEL_SMOOTH,
            )
            if (match.tid != tid) {
                selectedTid = match.tid
                _ui.update { it.copy(selectedTid = match.tid) }
            }
        } else if (cur != null) {
            if (++missCount > SEL_MAX_MISS) {
                missCount = 0
                selRect = null
                selectedTid = null
                _ui.update { it.copy(selectedTid = null) }
            }
        } else if (bokehOn && list.isNotEmpty()) {
            val pick = list.maxByOrNull { d ->
                val dx = (d.l + d.r) / 2f - 0.5f
                val dy = (d.t + d.b) / 2f - 0.5f
                val dist = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtMost(0.7f)
                d.area * (1f - dist)
            } ?: return
            selectedTid = pick.tid
            selRect = RectF(pick.l, pick.t, pick.r, pick.b)
            _ui.update { it.copy(selectedTid = pick.tid) }
        }
    }

    /**
     * Bokeh per objek pada foto diam: segmentasi subjek, lalu alpha lembut (confidence) dikirim
     * ke C++. Kotak objek terpilih hanya membatasi area tajam secara bertahap, tidak dipotong keras.
     */
    private fun makeBokeh(jpeg: ByteArray, rect: RectF, orientation: Int) {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: error("decode JPEG gagal")
        val upright: Bitmap = if (orientation == 0) decoded else {
            val m = Matrix().apply { postRotate(orientation.toFloat()) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            val mutable = rotated.copy(Bitmap.Config.ARGB_8888, true)
            decoded.recycle()
            rotated.recycle()
            mutable
        }
        try {
            val w = upright.width
            val h = upright.height
            val seg = Tasks.await(segmenter.process(InputImage.fromBitmap(upright, 0)), 8, TimeUnit.SECONDS)
            val conf: FloatBuffer = seg.foregroundConfidenceMask ?: error("mask kosong")
            val alpha = confToAlpha(conf, w, h) ?: run {
                postMessage("Bokeh dibatalkan: ukuran mask tidak cocok")
                return
            }
            // Ada subjek di dalam kotak objek? Kalau tidak, tidak ada yang perlu dijaga tajam.
            val pad = 0.03f
            val x0 = ((rect.left - pad) * w).toInt().coerceIn(0, w)
            val x1 = ((rect.right + pad) * w).toInt().coerceIn(0, w)
            val y0 = ((rect.top - pad) * h).toInt().coerceIn(0, h)
            val y1 = ((rect.bottom + pad) * h).toInt().coerceIn(0, h)
            var any = false
            loop@ for (y in y0 until y1) {
                val row = y * w
                for (x in x0 until x1) {
                    if ((alpha[row + x].toInt() and 0xFF) > 127) { any = true; break@loop }
                }
            }
            if (!any) {
                postMessage("Objek tidak terpisah dari latar, bokeh dilewati")
                return
            }
            val rectArr = floatArrayOf(rect.left, rect.top, rect.right, rect.bottom)
            if (NativeBridge.applyBokeh(upright, alpha, rectArr, bokehRadius(max(w, h))) != 0) {
                postMessage("Bokeh gagal di native")
                return
            }
            saveBitmapJpeg(upright)
        } finally {
            upright.recycle()
        }
    }

    private fun saveBitmapJpeg(bmp: Bitmap) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "BOKEH_$stamp.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Cam2")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert MediaStore gagal")
        val ok = resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) } ?: false
        if (!ok) {
            resolver.delete(uri, null, null)
            error("tulis bokeh gagal")
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        postMessage("Foto bokeh tersimpan")
    }

    /** Radius blur (piksel) dari dimensi terpanjang. Sekitar 3,5% sisi panjang: cukup terlihat. */
    private fun bokehRadius(maxDim: Int) = max(2, maxDim / 28)

    /**
     * Mask confidence (0..1) -> alpha 0..255 berukuran dstW x dstH. ML Kit tidak selalu memberi mask
     * sebesar gambar input, jadi dimensi sumber ditebak (sama dengan tujuan, persegi, atau sesuai
     * aspek), lalu di-resample bilinear. Return null bila tidak ada tebakan yang cocok.
     */
    private fun confToAlpha(conf: FloatBuffer, dstW: Int, dstH: Int): ByteArray? {
        val n = conf.capacity()
        val candidates = ArrayList<Pair<Int, Int>>(3)
        candidates += dstW to dstH
        val side = kotlin.math.sqrt(n.toDouble()).roundToInt()
        if (side > 0 && side * side == n) candidates += side to side
        val sh0 = kotlin.math.sqrt(n.toDouble() * dstH / dstW).roundToInt()
        if (sh0 > 0 && n % sh0 == 0) candidates += (n / sh0) to sh0
        val (sw, sh) = candidates.firstOrNull { it.first * it.second == n } ?: return null

        val out = ByteArray(dstW * dstH)
        for (y in 0 until dstH) {
            val fy = ((y + 0.5f) * sh / dstH - 0.5f).coerceIn(0f, sh - 1f)
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, sh - 1)
            val ty = fy - y0
            for (x in 0 until dstW) {
                val fx = ((x + 0.5f) * sw / dstW - 0.5f).coerceIn(0f, sw - 1f)
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val tx = fx - x0
                val p00 = conf.get(y0 * sw + x0)
                val p10 = conf.get(y0 * sw + x1)
                val p01 = conf.get(y1 * sw + x0)
                val p11 = conf.get(y1 * sw + x1)
                val top = p00 + (p10 - p00) * tx
                val bot = p01 + (p11 - p01) * tx
                val v = (top + (bot - top) * ty).coerceIn(0f, 1f)
                out[y * dstW + x] = (v * 255f + 0.5f).toInt().toByte()
            }
        }
        return out
    }

    /**
     * Bokeh live: segmentasi jalan di [segHandler] tiap SEG_EVERY_N_FRAMES frame, dengan salinan
     * NV21 supaya [Image] bisa langsung ditutup dan thread analisis tidak menunggu ML Kit.
     */
    private fun scheduleLiveSegmentation(img: Image, rot: Int) {
        if (selRect == null) return
        if (++segCounter % SEG_EVERY_N_FRAMES != 0) return
        if (img.planes[0].pixelStride != 1) return
        if (!segBusy.compareAndSet(false, true)) return
        val nv21 = try {
            toNv21(img)
        } catch (e: Exception) {
            segBusy.set(false)
            Log.w(TAG, "salin NV21 gagal", e)
            return
        }
        val w = img.width
        val h = img.height
        segHandler.post {
            try {
                runSegmentation(nv21, w, h, rot)
            } catch (e: Exception) {
                Log.w(TAG, "segmentasi live gagal", e)
            } finally {
                segBusy.set(false)
            }
        }
    }

    private fun toNv21(img: Image): ByteArray {
        val w = img.width
        val h = img.height
        val out = ByteArray(w * h + w * h / 2)
        val yp = img.planes[0]
        val yb = yp.buffer.duplicate()
        for (row in 0 until h) {
            yb.position(row * yp.rowStride)
            yb.get(out, row * w, w)
        }
        val up = img.planes[1]
        val vp = img.planes[2]
        val ub = up.buffer.duplicate()
        val vb = vp.buffer.duplicate()
        var o = w * h
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                out[o++] = vb.get(row * vp.rowStride + col * vp.pixelStride)
                out[o++] = ub.get(row * up.rowStride + col * up.pixelStride)
            }
        }
        return out
    }

    /** Jalankan di segHandler. Mask disimpan di [liveMask] (orientasi tegak). */
    private fun runSegmentation(nv21: ByteArray, w: Int, h: Int, rot: Int) {
        val input = InputImage.fromByteArray(nv21, w, h, rot, InputImage.IMAGE_FORMAT_NV21)
        val seg = Tasks.await(segmenter.process(input), SEG_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val swap = rot % 180 == 90
        val upW = if (swap) h else w
        val upH = if (swap) w else h
        val conf = seg.foregroundConfidenceMask
        if (conf == null) {
            liveMask = null          // tidak ada subjek di frame ini
            segFail++
            segStatus = "mask null"
            return
        }
        val alpha = confToAlpha(conf, upW, upH)
        if (alpha == null) {
            segFail++
            segStatus = "mask ${conf.capacity()} tak cocok ${upW}x$upH"
            return
        }
        liveMask = AlphaMask(upW, upH, alpha)
        segOk++
        segStatus = "ok ${conf.capacity()}"
    }

    private fun nextLiveBitmap(w: Int, h: Int): Bitmap {
        val i = liveBitmapIdx
        liveBitmapIdx = (i + 1) % liveBitmaps.size
        val cur = liveBitmaps[i]
        if (cur != null && cur.width == w && cur.height == h) return cur
        // Tidak di-recycle: slot lama mungkin masih digambar UI.
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { liveBitmaps[i] = it }
    }

    /** Render satu frame analisis: YUV -> tegak -> bokeh (C++), lalu publikasi ke UI. */
    private fun renderLiveBokeh(img: Image, rot: Int) {
        val rect = selRect
        val m = liveMask
        if (rect == null || m == null) {
            renderRc = -100          // belum ada pilihan atau mask
            if (_bokehFrame.value != null) _bokehFrame.value = null
            return
        }
        val swap = rot % 180 == 90
        val ow = if (swap) img.height else img.width
        val oh = if (swap) img.width else img.height
        if (m.w != ow || m.h != oh) {
            renderRc = -200          // mask tidak sesuai ukuran frame
            return
        }
        val bmp = nextLiveBitmap(ow, oh)
        val p0 = img.planes[0]
        val p1 = img.planes[1]
        val p2 = img.planes[2]
        val rc = NativeBridge.renderLiveBokeh(
            bmp, p0.buffer, p1.buffer, p2.buffer,
            img.width, img.height,
            p0.rowStride, p0.pixelStride, p1.rowStride, p1.pixelStride,
            rot, m.a, floatArrayOf(rect.left, rect.top, rect.right, rect.bottom),
            bokehRadius(max(ow, oh)),
        )
        renderRc = rc
        if (rc == 0) _bokehFrame.value = BokehFrame(bmp, ++bokehSeq)
    }

    private fun onAnalysisAvailable(reader: ImageReader) {
        val img = try { reader.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            if (bokehOn) {
                // Setiap frame (bukan hanya tiap ANALYSIS_EVERY_N_FRAMES) supaya preview mulus.
                val rot = cfg?.sensorOrientation ?: return
                scheduleLiveSegmentation(img, rot)
                renderLiveBokeh(img, rot)
            }
            if (++analysisCounter % ANALYSIS_EVERY_N_FRAMES != 0) return
            val p = img.planes[0]
            val rc = NativeBridge.analyzeLuma(p.buffer, img.width, img.height, p.rowStride, p.pixelStride, analysisOut)
            if (rc == 0) analysisSnap = analysisOut.copyOf()
            detect(img)
        } catch (e: Exception) {
            Log.w(TAG, "analisis gagal", e)
        } finally {
            img.close()
        }
    }

    // =========================================================================================
    // Debug overlay
    // =========================================================================================

    private val debugTicker = object : Runnable {
        override fun run() {
            if (!started) return
            _debug.value = DebugInfo(buildDebugLines())
            camHandler.postDelayed(this, DEBUG_PERIOD_MS)
        }
    }

    private fun buildDebugLines(): List<String> {
        val c = cfg
        val l = ArrayList<String>(12)
        if (c == null) return listOf("tidak ada kamera")
        l += "CAM ${c.id} ${if (c.facingBack) "BACK" else "FRONT"} ${c.hwLevel} ${if (device != null) "OPEN" else "CLOSED"}"
        l += "prev ${c.previewSize.width}x${c.previewSize.height} jpeg ${c.jpegSize.width}x${c.jpegSize.height}" +
            (c.analysisSize?.let { " ana ${it.width}x${it.height}${if (analysisReader == null) "(off)" else ""}" } ?: " ana -")
        val sensorFps = lastFrameDurNs?.let { if (it > 0) 1e9f / it else null }
        l += "FPS %.1f  sensor %s".format(Locale.US, fps, sensorFps?.let { "%.1f".format(Locale.US, it) } ?: "-")
        val exp = lastExpNs?.let { if (it > 0) "1/${(1e9 / it).roundToInt()}s" else "-" } ?: "-"
        l += "ISO ${lastIso ?: "-"}  exp $exp  focus ${lastFocusDiopter?.let { "%.2fD".format(Locale.US, it) } ?: "-"}"
        l += "AF ${afName(lastAf)}${if (tapFocusActive) " (tap)" else ""}  AE ${aeName(lastAe)}"
        l += "zoom %.1fx  flash %s  phase %s".format(Locale.US, zoom, flash.name, phase.name)
        val a = analysisSnap
        l += if (a != null) {
            "luma %.0f  sharp %.1f  clip +%.1f%% -%.1f%%  (%.2fms C++)".format(Locale.US, a[0], a[1], a[2], a[3], a[4])
        } else "luma -"
        val tp = tPressed
        if (tp > 0) {
            val lag = if (tShutter > 0) "${tShutter - tp}ms" else "-"
            val cap = if (tCaptured > 0) "${tCaptured - tp}ms" else "-"
            val tot = if (tSaved > 0) "${tSaved - tp}ms" else "-"
            l += "shot: shutter $lag  capture $cap  saved $tot"
            val mbps = if (saveMs > 0) saveBytes / 1048576.0 / (saveMs / 1000.0) else 0.0
            l += "save %dms  %.2fMB  %.0fMB/s".format(Locale.US, saveMs, saveBytes / 1048576.0, mbps)
        } else l += "shot: -"
        val rt = Runtime.getRuntime()
        l += "mem java %dMB  native %dMB".format(
            Locale.US, (rt.totalMemory() - rt.freeMemory()) shr 20, Debug.getNativeHeapAllocatedSize() shr 20
        )
        l += "obj ${_det.value.size}  bokeh ${if (bokehOn) "ON" else "OFF"}  pilih ${if (selRect != null) "ya" else "-"}  miss $missCount"
        if (bokehOn) {
            val m = liveMask
            l += "bokeh live: mask ${m?.let { "${it.w}x${it.h}" } ?: "-"}  seg ok $segOk gagal $segFail ($segStatus)  render $renderRc"
        }
        l += "native: $nativeInfo"
        return l
    }

    private fun afName(s: Int?) = when (s) {
        null -> "-"
        CameraMetadata.CONTROL_AF_STATE_INACTIVE -> "INACTIVE"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN -> "P_SCAN"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "P_FOCUSED"
        CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN -> "A_SCAN"
        CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED -> "LOCKED"
        CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "NOT_LOCKED"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "P_UNFOCUSED"
        else -> "$s"
    }

    private fun aeName(s: Int?) = when (s) {
        null -> "-"
        CameraMetadata.CONTROL_AE_STATE_INACTIVE -> "INACTIVE"
        CameraMetadata.CONTROL_AE_STATE_SEARCHING -> "SEARCH"
        CameraMetadata.CONTROL_AE_STATE_CONVERGED -> "CONVERGED"
        CameraMetadata.CONTROL_AE_STATE_LOCKED -> "LOCKED"
        CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED -> "FLASH_REQ"
        CameraMetadata.CONTROL_AE_STATE_PRECAPTURE -> "PRECAPTURE"
        else -> "$s"
    }

    private fun postMessage(msg: String) {
        Log.w(TAG, msg)
        _ui.update { it.copy(message = msg) }
    }
}
