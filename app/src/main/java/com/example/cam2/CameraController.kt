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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.concurrent.TimeUnit

/** Objek hasil deteksi. Koordinat 0..1 pada frame tegak (belum di-mirror untuk kamera depan). */
data class Det(val tid: Int?, val label: String, val l: Float, val t: Float, val r: Float, val b: Float) {
    fun contains(x: Float, y: Float) = x in l..r && y in t..b
    val area: Float get() = (r - l) * (b - t)
}

enum class FlashMode { OFF, AUTO, ON }



/** Transformasi preview stabilizer: skala dan geser (pecahan dari ukuran preview). */
data class StabState(val scale: Float = 1f, val tx: Float = 0f, val ty: Float = 0f)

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
    val stabilizer: Boolean = false,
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
        /** Pelacakan pilihan: EMA kotak (0..1 = seluruhnya kotak baru), IoU minimum, dan jumlah miss sebelum lepas. */
        const val SEL_SMOOTH = 0.5f
        const val SEL_MIN_IOU = 0.2f
        const val SEL_MAX_MISS = 12
        /** Skala stabilizer (margin geser = (skala-1)/2 per sisi) dan kehalusan gerak per update. */
        const val STAB_SCALE = 1.15f
        const val STAB_SMOOTH = 0.4f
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
    private val camExecutor = Executor { camHandler.post(it) }

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    private val _debug = MutableStateFlow(DebugInfo())
    val debug: StateFlow<DebugInfo> = _debug.asStateFlow()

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
    @Volatile private var stabOn = false
    @Volatile private var selectedTid: Int? = null
    @Volatile private var selRect: RectF? = null
    private var missCount = 0                // hanya di analysisHandler
    private val _det = MutableStateFlow<List<Det>>(emptyList())
    val detections: StateFlow<List<Det>> = _det.asStateFlow()
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )
    // ---- stabilizer: objek terpilih dikunci di posisi kuncinya (analysisHandler kecuali ditandai)
    @Volatile private var stabAnchorSet = false   // di-reset saat pilihan baru (camHandler)
    @Volatile private var stabAx = 0.5f           // posisi kunci di layar, 0..1, kamera depan sudah dicerminkan
    @Volatile private var stabAy = 0.5f
    private var stabTx = 0f                       // geser terhalus yang sedang diterapkan
    private var stabTy = 0f
    private val _stab = MutableStateFlow(StabState())
    /** Transformasi preview untuk stabilizer (dibaca UI). */
    val stab: StateFlow<StabState> = _stab.asStateFlow()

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
        stabAnchorSet = false
        _ui.update { it.copy(selectedTid = hit.tid) }
    }

    /** Stabilizer on/off. Saat ON, posisi objek terpilih saat ini dijadikan kunci. */
    fun toggleStabilizer() = camHandler.post {
        stabOn = !stabOn
        stabAnchorSet = false
        _ui.update { it.copy(stabilizer = stabOn) }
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
        updateStabilizer()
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
     * berturut-turut, pilihan dilepas.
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
        }
    }

    /**
     * Stabilizer: hitung geser preview supaya pusat objek terpilih tetap di posisi kuncinya.
     * Kunci diambil dari posisi objek saat stabilizer dinyalakan atau objek dipilih ulang.
     * Geser dibatasi agar tidak ada tepi kosong di preview.
     */
    private fun updateStabilizer() {
        val r = selRect
        val c = cfg ?: return
        val s = STAB_SCALE
        val lim = (s - 1f) / 2f
        var tgtX = 0f
        var tgtY = 0f
        if (stabOn && r != null) {
            val ux = (r.left + r.right) / 2f
            val uy = (r.top + r.bottom) / 2f
            val cx = if (c.facingBack) ux else 1f - ux   // sama dengan tampilan (kamera depan dicerminkan)
            val cy = uy
            if (!stabAnchorSet) {
                stabAx = cx
                stabAy = cy
                stabAnchorSet = true
            }
            // p' = 0,5 + s·(p − 0,5) + t  ->  t agar p' = kunci
            tgtX = ((stabAx - 0.5f) - s * (cx - 0.5f)).coerceIn(-lim, lim)
            tgtY = ((stabAy - 0.5f) - s * (cy - 0.5f)).coerceIn(-lim, lim)
        } else {
            stabAnchorSet = false
        }
        stabTx += (tgtX - stabTx) * STAB_SMOOTH
        stabTy += (tgtY - stabTy) * STAB_SMOOTH
        val on = stabOn && selRect != null
        _stab.value = if (on) StabState(s, stabTx, stabTy) else StabState()
    }

    private fun onAnalysisAvailable(reader: ImageReader) {
        val img = try { reader.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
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
        l += "obj ${_det.value.size}  stab ${if (stabOn) "ON" else "OFF"}  pilih ${if (selRect != null) "ya" else "-"}  " +
            "geser %.2f,%.2f  miss $missCount".format(Locale.US, stabTx, stabTy)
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
