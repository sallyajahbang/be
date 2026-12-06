package com.sally.logcam.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.media.MediaRecorder
import android.util.Size
import android.view.SurfaceHolder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class CamCaps(
    val id: String,
    val label: String,
    val back: Boolean,
    val sensorOrientation: Int,
    val isoMin: Int,
    val isoMax: Int,
    val expMinNs: Long,
    val expMaxNs: Long,
    val minFocusDiopter: Float,
    val manualSensor: Boolean,
    val manualPost: Boolean,
    val sizes: List<Size>,
    private val fpsBySize: Map<Size, List<Int>>,
    private val previewSizes: List<Size>,
    private val yuvSizes: List<Size>,
) {
    fun fpsFor(size: Size): List<Int> = fpsBySize[size] ?: listOf(30)

    fun shutterOptions(fps: Int): List<Int> =
        SHUTTERS.filter { d -> d >= fps && 1_000_000_000L / d in expMinNs..expMaxNs }
            .ifEmpty { listOf(fps) }

    fun previewFor(rec: Size): Size {
        val cap = if (rec.width * rec.height >= 7_000_000) 1280 * 720 else 1920 * 1080
        val ar = rec.width.toFloat() / rec.height
        val ok = previewSizes.filter { it.width * it.height <= cap }
        return ok.filter { abs(it.width.toFloat() / it.height - ar) < 0.02f }
            .maxByOrNull { it.width * it.height }
            ?: ok.maxByOrNull { it.width * it.height }
            ?: previewSizes.firstOrNull()
            ?: Size(1280, 720)
    }

    fun analysisFor(pv: Size): Size? {
        val ar = pv.width.toFloat() / pv.height
        val small = yuvSizes.filter { it.width <= 800 }
        return small.filter { abs(it.width.toFloat() / it.height - ar) < 0.02f }
            .maxByOrNull { it.width * it.height }
            ?: small.maxByOrNull { it.width * it.height }
    }

    companion object {
        val SHUTTERS = listOf(24, 30, 48, 50, 60, 96, 100, 120, 125, 240, 250, 500, 1000, 2000, 4000, 8000)

        fun build(mgr: CameraManager, id: String): CamCaps? {
            try {
                val c = mgr.getCameraCharacteristics(id)
                val map = c.get(CC.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
                val caps = c.get(CC.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) return null

                val rec = map.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
                var sizes = rec.filter {
                    it.width >= 1280 && (it.width * 9 == it.height * 16 || it.width * 3 == it.height * 4)
                }
                if (sizes.isEmpty()) sizes = rec
                sizes = sizes.distinct().sortedByDescending { it.width * it.height }.take(8)
                if (sizes.isEmpty()) return null

                val fpsMap = sizes.associateWith { sz ->
                    val minDur = map.getOutputMinFrameDuration(MediaRecorder::class.java, sz)
                    listOf(24, 30, 60)
                        .filter { f -> minDur <= 0L || minDur <= 1_000_000_000L / f + 1_000_000L }
                        .ifEmpty { listOf(30) }
                }

                val back = c.get(CC.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
                val fl = c.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val ps = c.get(CC.SENSOR_INFO_PHYSICAL_SIZE)
                val eq = if (fl != null && ps != null) (fl * 43.27f / hypot(ps.width, ps.height)).roundToInt() else null
                val label = (if (back) "Belakang " else "Depan ") + id + (eq?.let { " · ${it}mm" } ?: "")

                val iso = c.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)
                val exp = c.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)

                return CamCaps(
                    id = id,
                    label = label,
                    back = back,
                    sensorOrientation = c.get(CC.SENSOR_ORIENTATION) ?: 90,
                    isoMin = iso?.lower ?: 100,
                    isoMax = iso?.upper ?: 800,
                    expMinNs = exp?.lower ?: 1_000_000L,
                    expMaxNs = exp?.upper ?: 100_000_000L,
                    minFocusDiopter = c.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                    manualSensor = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
                    manualPost = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING),
                    sizes = sizes,
                    fpsBySize = fpsMap,
                    previewSizes = map.getOutputSizes(SurfaceHolder::class.java)?.toList().orEmpty(),
                    yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty(),
                )
            } catch (e: Exception) {
                return null
            }
        }
    }
}
