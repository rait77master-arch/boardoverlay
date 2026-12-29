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

class OverlayService : Service() {

    private var capture: ScreenCaptureService? = null
    private var engine: EngineBridge? = null
    private var window: FloatingWindow? = null
    private var projection: MediaProjection? = null

    private val loopLock = Any()
    private var pendingFrame: Bitmap? = null
    private var runId = 0L
    private var loopOn = false
    private var frameThread: Thread? = null

    private var stableFen: String? = null
    private var stableCount = 0
    private var sentFen: String? = null
    private var shownMove: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        App.step(this, "OverlayService.onStartCommand start")
        AppUpdater.check(this)
        if (App.hasDump(this)) {
            startActivity(Intent(this, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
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

        stopLoop()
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
        stableFen = null
        stableCount = 0
        sentFen = null
        shownMove = null

        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = projectionManager.getMediaProjection(code, data)
        projection = proj

        try {
            App.step(this, "start engine")
        } catch (_: Exception) {
        }

        val eng = EngineBridge(this)
        eng.start()
        engine = eng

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
                // Сразу после калибровки принудительно запускаем распознавание на текущем кадре
                if (msg == "доска найдена") {
                    val latest = FrameHolder.last
                    if (latest != null && !latest.isRecycled) {
                        val fresh = latest.copy(Bitmap.Config.ARGB_8888, false)
                        if (fresh != null) {
                            submitFrame(fresh)
                        }
                    }
                    win.update("распознаю…")
                }
            }.apply {
                isDaemon = true
                name = "board-scan"
                start()
            }
        }
        win.show()
        win.update("engine: init...")
        window = win

        loopOn = true
        val thread = Thread {
            frameLoop(reader, eng, win)
        }
        thread.isDaemon = true
        thread.name = "board-frame"
        frameThread = thread
        thread.start()

        val cap = ScreenCaptureService(this, proj) { bmp ->
            val previous = FrameHolder.last
            FrameHolder.last = bmp
            val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
            if (previous != null && previous !== bmp && !previous.isRecycled) {
                previous.recycle()
            }
            if (copy != null) {
                submitFrame(copy)
            }
        }
        capture = cap
        cap.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopLoop()
        capture?.stop()
        engine?.stop()
        window?.remove()
        runCatching { projection?.stop() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun submitFrame(bmp: Bitmap) {
        synchronized(loopLock) {
            val old = pendingFrame
            pendingFrame = bmp
            runId++
            if (old != null && old !== bmp && !old.isRecycled) {
                old.recycle()
            }
            (loopLock as Object).notifyAll()
        }
    }

    private fun stopLoop() {
        synchronized(loopLock) {
            loopOn = false
            val old = pendingFrame
            pendingFrame = null
            if (old != null && !old.isRecycled) {
                old.recycle()
            }
            (loopLock as Object).notifyAll()
        }
        frameThread?.interrupt()
        frameThread = null
    }

    private fun frameLoop(reader: BoardReader, eng: EngineBridge, win: FloatingWindow) {
        while (true) {
            val taken = synchronized(loopLock) {
                while (loopOn && pendingFrame == null) {
                    try {
                        (loopLock as Object).wait()
                    } catch (_: InterruptedException) {
                        return
                    }
                }
                if (!loopOn) return
                val frame = pendingFrame ?: return
                pendingFrame = null
                frame to runId
            }
            val frame = taken.first
            val id = taken.second
            try {
                handleFrame(frame, id, reader, eng, win)
            } catch (_: Exception) {
                if (isCurrent(id)) {
                    win.update("не распознано")
                }
            } finally {
                if (!frame.isRecycled) {
                    frame.recycle()
                }
            }
        }
    }

    private fun handleFrame(
        frame: Bitmap,
        id: Long,
        reader: BoardReader,
        eng: EngineBridge,
        win: FloatingWindow
    ) {
        val err = eng.lastError
        if (err != null && err != "запуск") {
            publish(id, err, null, win)
            return
        }
        if (!eng.ready()) {
            publish(id, "engine: init...", null, win)
            return
        }
        if (!reader.calibrated()) {
            publish(id, "⚙ калибровка", null, win)
            return
        }
        if (!reader.hasTemplates()) {
            publish(id, "нет шаблонов", null, win)
            return
        }
        val fen = reader.read(frame)
        if (fen == null) {
            publish(id, "не распознано", null, win)
            return
        }
        if (fen == stableFen) {
            stableCount++
        } else {
            stableFen = fen
            stableCount = 1
        }
        if (fen == sentFen) {
            publish(id, moveText(shownMove), arrowFor(shownMove), win)
            return
        }
        if (stableCount < STABLE_FRAMES) {
            publish(id, "…", null, win)
            return
        }
        val move = eng.bestMove(fen)
        sentFen = fen
        shownMove = move
        if (isCurrent(id)) {
            publish(id, moveText(move), arrowFor(move), win)
        }
    }

    private fun moveText(move: String?): String {
        if (move.isNullOrBlank()) return "—"
        return BoardMath.formatMove(move)
    }

    private fun arrowFor(move: String?): FloatingWindow.Arrow? {
        if (move.isNullOrBlank() || move.length < 4) return null
        val prefs = getSharedPreferences("cal", MODE_PRIVATE)
        val left = prefs.getFloat("left", 0f)
        val top = prefs.getFloat("top", 0f)
        val sq = prefs.getFloat("sq", 0f)
        val playWhite = prefs.getBoolean("playWhite", true)
        if (sq <= 0f) return null
        val squares = BoardMath.screenSquares(move, playWhite) ?: return null
        val from = squares.first
        val to = squares.second
        val x1 = left + (from.first + 0.5f) * sq
        val y1 = top + (from.second + 0.5f) * sq
        val x2 = left + (to.first + 0.5f) * sq
        val y2 = top + (to.second + 0.5f) * sq
        return FloatingWindow.Arrow(x1, y1, x2, y2)
    }

    private fun publish(id: Long, text: String, arrow: FloatingWindow.Arrow?, win: FloatingWindow) {
        if (!isCurrent(id)) return
        win.update(text, arrow)
    }

    private fun isCurrent(id: Long): Boolean {
        return synchronized(loopLock) { loopOn && id == runId }
    }

    companion object {
        private const val STABLE_FRAMES = 2
    }
}
