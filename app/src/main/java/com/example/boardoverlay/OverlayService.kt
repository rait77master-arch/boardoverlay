package com.example.boardoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import java.io.File

class OverlayService : Service() {

    private var capture: ScreenCaptureService? = null
    private var engine: EngineBridge? = null
    private var window: FloatingWindow? = null
    private var projection: MediaProjection? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppUpdater.check(this)
        if (intent == null || !intent.hasExtra("code") || !intent.hasExtra("data")) {
            return START_NOT_STICKY
        }
        val code = intent.getIntExtra("code", 0)
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra("data", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Intent>("data")
        }
        if (data == null) {
            return START_NOT_STICKY
        }

        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel("chess", "chess", NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)
        val notification = Notification.Builder(this, "chess")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("BoardOverlay")
            .setContentText("BoardOverlay")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                1,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1, notification)
        }

        if (window != null) {
            window?.remove()
            window = null
        }
        capture?.stop()
        capture = null
        engine?.stop()
        engine = null
        runCatching { projection?.stop() }
        projection = null

        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = projectionManager.getMediaProjection(code, data)
        projection = proj

        val eng = EngineBridge(this)
        eng.start()
        engine = eng

        val bin = File(applicationInfo.nativeLibraryDir, "libstockfish.so")
        val bootUntil = System.currentTimeMillis() + 3_000L
        val bootLine = if (bin.exists()) {
            "движок: ${bin.name} ${bin.absolutePath}"
        } else {
            "нет движка: not extracted: ${bin.absolutePath}"
        }

        val reader = BoardReader(this)
        lateinit var win: FloatingWindow
        win = FloatingWindow(this) {
            val src = FrameHolder.last
            if (src == null || src.isRecycled) {
                win.update("нет кадра")
                return@FloatingWindow
            }
            val copy = src.copy(Bitmap.Config.ARGB_8888, false)
            if (copy == null) {
                win.update("нет кадра")
                return@FloatingWindow
            }
            win.update("скан…")
            Thread {
                val msg = try {
                    reader.autoCalibrate(copy)
                } catch (e: Exception) {
                    "скан: " + (e.message ?: "ошибка")
                }
                copy.recycle()
                win.update(msg)
            }.apply {
                isDaemon = true
                name = "board-scan"
                start()
            }
        }
        win.show()
        win.update(bootLine)
        window = win

        val cap = ScreenCaptureService(this, proj) { bmp ->
            val previous = FrameHolder.last
            FrameHolder.last = bmp
            val err = eng.lastError
            val text = if (System.currentTimeMillis() < bootUntil && (err == null || err == "запуск" || eng.ready())) {
                bootLine
            } else if (!reader.calibrated()) {
                "⚙ калибровка"
            } else if (!reader.hasTemplates()) {
                "нет шаблонов"
            } else if (!eng.ready()) {
                "нет движка: " + (err ?: "не запущен")
            } else {
                val fen = reader.read(bmp)
                fen?.let { eng.bestMove(it) ?: "—" } ?: "пусто"
            }
            runCatching { win.update(text) }
            if (previous != null && previous !== bmp && !previous.isRecycled) {
                previous.recycle()
            }
        }
        capture = cap
        cap.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capture?.stop()
        engine?.stop()
        window?.remove()
        runCatching { projection?.stop() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
