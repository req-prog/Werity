package com.fnfio.bot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder

/** Захват экрана (MediaProjection) и подача кадров в Detector. */
class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var detector: Detector
    private var sw = 0
    private var sh = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("fnfio-capture").apply { start() }
        handler = Handler(thread.looper)
        detector = Detector(this)
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(code, data)
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                handler.post { teardown() }
                stopSelf()
            }
        }, handler)
        setupDisplay()
        instance = this
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "fnfio", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("fnfio")
            .setContentText("Захват экрана активен")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    /** Создаёт (или перенастраивает) виртуальный дисплей под текущий размер экрана. */
    private fun setupDisplay() {
        val proj = projection ?: return
        val s = Screen.real(this)
        sw = s.w
        sh = s.h
        val fw = (s.w * SCALE).toInt().coerceAtLeast(2)
        val fh = (s.h * SCALE).toInt().coerceAtLeast(2)
        val r = ImageReader.newInstance(fw, fh, PixelFormat.RGBA_8888, 2)
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage()
            if (img != null) {
                try {
                    detector.onFrame(img, sw, sh)
                } finally {
                    img.close()
                }
            }
        }, handler)
        val old = vd
        if (old == null) {
            vd = proj.createVirtualDisplay(
                "fnfio", fw, fh, s.dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface, null, handler
            )
        } else {
            old.resize(fw, fh, s.dpi)
            old.surface = r.surface
        }
        reader?.close()
        reader = r
    }

    /** Вызывается при включении бота и повороте экрана. */
    fun reconfigure() {
        handler.post { setupDisplay() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (projection != null) reconfigure()
    }

    private fun teardown() {
        instance = null
        Bot.enabled = false
        vd?.release()
        vd = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
    }

    override fun onDestroy() {
        if (projection != null) teardown()
        instance = null
        thread.quitSafely()
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: CaptureService? = null
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "fnfio_capture"
        private const val SCALE = 0.5f
    }
}
