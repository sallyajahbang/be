package com.sally.logcam.camera

import android.content.Context
import org.json.JSONObject
import java.io.File

enum class LogProfile(val label: String) {
    STD("Standar"), FLAT("Flat"), LOG("Log"), LINEAR("Linear")
}

data class CamSettings(
    val cameraId: String = "0",
    val recW: Int = 1920,
    val recH: Int = 1080,
    val fps: Int = 30,
    val hevc: Boolean = true,
    val bitrateMbps: Int = 60,
    val audio: Boolean = true,
    val autoExposure: Boolean = false,
    val iso: Int = 100,
    val shutterDenom: Int = 60,
    val autoFocus: Boolean = false,
    val focusDiopter: Float = 0f,
    val autoWb: Boolean = false,
    val kelvin: Int = 5500,
    val profile: LogProfile = LogProfile.LOG,
    val logK: Float = 20f,
    val noProcessing: Boolean = true,
    val analysis: Boolean = false,
)

fun CamSettings.toJson(): JSONObject = JSONObject().apply {
    put("cameraId", cameraId)
    put("recW", recW)
    put("recH", recH)
    put("fps", fps)
    put("hevc", hevc)
    put("bitrateMbps", bitrateMbps)
    put("audio", audio)
    put("autoExposure", autoExposure)
    put("iso", iso)
    put("shutterDenom", shutterDenom)
    put("autoFocus", autoFocus)
    put("focusDiopter", focusDiopter.toDouble())
    put("autoWb", autoWb)
    put("kelvin", kelvin)
    put("profile", profile.name)
    put("logK", logK.toDouble())
    put("noProcessing", noProcessing)
    put("analysis", analysis)
}

fun settingsFromJson(j: JSONObject, b: CamSettings): CamSettings = b.copy(
    cameraId = j.optString("cameraId", b.cameraId),
    recW = j.optInt("recW", b.recW),
    recH = j.optInt("recH", b.recH),
    fps = j.optInt("fps", b.fps),
    hevc = j.optBoolean("hevc", b.hevc),
    bitrateMbps = j.optInt("bitrateMbps", b.bitrateMbps),
    audio = j.optBoolean("audio", b.audio),
    autoExposure = j.optBoolean("autoExposure", b.autoExposure),
    iso = j.optInt("iso", b.iso),
    shutterDenom = j.optInt("shutterDenom", b.shutterDenom),
    autoFocus = j.optBoolean("autoFocus", b.autoFocus),
    focusDiopter = j.optDouble("focusDiopter", b.focusDiopter.toDouble()).toFloat(),
    autoWb = j.optBoolean("autoWb", b.autoWb),
    kelvin = j.optInt("kelvin", b.kelvin),
    profile = runCatching { LogProfile.valueOf(j.optString("profile", b.profile.name)) }.getOrDefault(b.profile),
    logK = j.optDouble("logK", b.logK.toDouble()).toFloat(),
    noProcessing = j.optBoolean("noProcessing", b.noProcessing),
    analysis = j.optBoolean("analysis", b.analysis),
)

/** Simpan/muat preset (profil) ke filesDir/profiles/<nama>.json */
class ProfileStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "profiles").apply { mkdirs() }

    fun list(): List<String> =
        dir.listFiles()?.filter { it.extension == "json" }?.map { it.nameWithoutExtension }?.sorted()
            ?: emptyList()

    fun save(name: String, s: CamSettings): String {
        val safe = name.trim().replace(Regex("[^A-Za-z0-9 _.-]"), "_").take(40).ifBlank { "profil" }
        File(dir, "$safe.json").writeText(s.toJson().toString(2))
        return safe
    }

    fun load(name: String, base: CamSettings): CamSettings? = runCatching {
        settingsFromJson(JSONObject(File(dir, "$name.json").readText()), base)
    }.getOrNull()

    fun delete(name: String) {
        File(dir, "$name.json").delete()
    }
}
