package com.sally.logcam.ui

import android.app.Application
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import com.sally.logcam.camera.CamCaps
import com.sally.logcam.camera.CamSettings
import com.sally.logcam.camera.CameraEngine
import com.sally.logcam.camera.ProfileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

class CamViewModel(app: Application) : AndroidViewModel(app) {
    val engine = CameraEngine(app)
    private val store = ProfileStore(app)

    private val _settings = MutableStateFlow(initial())
    val settings: StateFlow<CamSettings> = _settings
    val profiles = MutableStateFlow(store.list())

    init {
        engine.apply(_settings.value)
    }

    private fun initial(): CamSettings {
        val first = engine.cameras.firstOrNull { it.back } ?: engine.cameras.firstOrNull()
        return sanitize(CamSettings(cameraId = first?.id ?: "0"))
    }

    fun capsOf(id: String): CamCaps? = engine.cameras.firstOrNull { it.id == id }

    fun update(f: CamSettings.() -> CamSettings) {
        val n = sanitize(_settings.value.f())
        _settings.value = n
        engine.apply(n)
    }

    private fun sanitize(s0: CamSettings): CamSettings {
        val caps = capsOf(s0.cameraId) ?: engine.cameras.firstOrNull() ?: return s0
        val s = if (caps.id != s0.cameraId) s0.copy(cameraId = caps.id) else s0
        val want = Size(s.recW, s.recH)
        val size = if (want in caps.sizes) want
        else caps.sizes.minByOrNull { abs(it.width * it.height - want.width * want.height) } ?: want
        val fpsList = caps.fpsFor(size)
        val fps = if (s.fps in fpsList) s.fps else fpsList.minByOrNull { abs(it - s.fps) } ?: 30
        val shutters = caps.shutterOptions(fps)
        val shut = if (s.shutterDenom in shutters) s.shutterDenom
        else shutters.minByOrNull { abs(it - s.shutterDenom) } ?: fps
        return s.copy(
            recW = size.width, recH = size.height, fps = fps, shutterDenom = shut,
            iso = s.iso.coerceIn(caps.isoMin, caps.isoMax),
            focusDiopter = s.focusDiopter.coerceIn(0f, caps.minFocusDiopter),
            kelvin = s.kelvin.coerceIn(2000, 10000),
            bitrateMbps = s.bitrateMbps.coerceIn(8, 200),
            logK = s.logK.coerceIn(4f, 200f),
        )
    }

    fun saveProfile(name: String) {
        store.save(name, _settings.value)
        profiles.value = store.list()
    }

    fun loadProfile(name: String) {
        val loaded = store.load(name, _settings.value) ?: return
        update { loaded }
    }

    fun deleteProfile(name: String) {
        store.delete(name)
        profiles.value = store.list()
    }

    fun record() = engine.startRecording()
    fun stop() = engine.stopRecording()

    override fun onCleared() {
        engine.release()
    }
}
