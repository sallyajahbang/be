package com.sally.macro

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast

class RecorderService : Service() {
    companion object { var running = false }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var file: ParcelFileDescriptor? = null
    private var uri: Uri? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i == null || i.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "Recorder", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, RecorderService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "rec").setContentTitle("Recording, tap to stop")
            .setSmallIcon(R.drawable.ic_record).setContentIntent(stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(2, n)
        try {
            start(i.getIntExtra("code", 0), i.getParcelableExtra("data")!!)
            running = true
            OverlayService.redraw?.invoke()
        } catch (e: Exception) {
            Toast.makeText(this, "Cannot record: ${e.message}", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(code: Int, data: Intent) {
        val p = android.graphics.Point()
        @Suppress("DEPRECATION")
        getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(p)
        val k = minOf(1f, 1920f / maxOf(p.x, p.y))
        val w = (p.x * k).toInt() / 2 * 2
        val h = (p.y * k).toInt() / 2 * 2

        val name = "SallyMacro_${System.currentTimeMillis()}.mp4"
        file = if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/SallyMacro")
            }
            uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            contentResolver.openFileDescriptor(uri!!, "rw")
        } else ParcelFileDescriptor.open(java.io.File(getExternalFilesDir(null), name),
            ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)

        @Suppress("DEPRECATION")
        val r = MediaRecorder()
        recorder = r
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setVideoSize(w, h)
        r.setVideoFrameRate(60)
        r.setVideoEncodingBitRate(12_000_000)
        r.setOutputFile(file!!.fileDescriptor)
        r.prepare()

        val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)!!
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, Handler(Looper.getMainLooper()))
        display = mp.createVirtualDisplay("record", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
        r.start()
    }

    override fun onDestroy() {
        val saved = running
        running = false
        var ok = saved
        try { recorder?.stop() } catch (_: Exception) { ok = false }
        recorder?.release(); display?.release(); projection?.stop(); file?.close()
        // rekaman gagal: jangan tinggalkan file rusak
        if (!ok) uri?.let { contentResolver.delete(it, null, null) }
        else Toast.makeText(this, "Saved to Movies/SallyMacro", Toast.LENGTH_LONG).show()
        OverlayService.redraw?.invoke()
        super.onDestroy()
    }
}
