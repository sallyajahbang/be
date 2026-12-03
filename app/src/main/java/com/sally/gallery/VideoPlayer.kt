package com.sally.gallery

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * MediaPlayer yang menggambar ke TextureView, supaya frame video ikut terekam backdrop blur.
 * [position] dan [playWhenReady] disimpan pemanggil agar bertahan saat rotasi / pindah halaman.
 */
@Stable
class VideoController(
    private val context: Context,
    private val uri: Uri,
    private val position: MutableIntState,
    private val playWhenReady: MutableState<Boolean>,
) : TextureView.SurfaceTextureListener {
    var durationMs by mutableIntStateOf(0)
        private set
    var aspect by mutableFloatStateOf(0f)
        private set
    var rendered by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    val playing: Boolean get() = playWhenReady.value

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var hostResumed = true

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                playWhenReady.value = false
                pausePlayer()
            }
        }
        .build()

    fun positionMs(): Int = player?.takeIf { prepared }?.currentPosition ?: position.intValue

    fun toggle() {
        playWhenReady.value = !playWhenReady.value
        if (playWhenReady.value) startPlayer() else pausePlayer()
    }

    fun seekTo(ms: Int) {
        position.intValue = ms
        player?.takeIf { prepared }?.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    fun onHostPause() {
        hostResumed = false
        savePosition()
        pausePlayer()
    }

    fun onHostResume() {
        hostResumed = true
        if (playWhenReady.value) startPlayer()
    }

    fun release() {
        savePosition()
        prepared = false
        player?.release()
        player = null
        surface?.release()
        surface = null
        audio.abandonAudioFocusRequest(focus)
    }

    private fun savePosition() {
        player?.takeIf { prepared }?.let { position.intValue = it.currentPosition }
    }

    private fun startPlayer() {
        val p = player?.takeIf { prepared && hostResumed } ?: return
        audio.requestAudioFocus(focus)
        p.start()
    }

    private fun pausePlayer() {
        player?.takeIf { prepared && it.isPlaying }?.pause()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        release()
        val target = Surface(texture)
        surface = target
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(attributes)
            p.setSurface(target)
            p.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) aspect = w.toFloat() / h }
            p.setOnPreparedListener {
                prepared = true
                durationMs = it.duration.coerceAtLeast(0)
                // Seek juga di posisi 0 supaya frame pertama tampil walau sedang dijeda.
                it.seekTo(position.intValue.toLong(), MediaPlayer.SEEK_CLOSEST)
                if (playWhenReady.value) startPlayer()
            }
            p.setOnCompletionListener {
                playWhenReady.value = false
                position.intValue = 0
            }
            p.setOnErrorListener { _, _, _ ->
                failed = true
                prepared = false
                true
            }
            p.setDataSource(context, uri)
            p.prepareAsync()
        } catch (e: Exception) {
            failed = true
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        if (prepared) rendered = true
    }
}
