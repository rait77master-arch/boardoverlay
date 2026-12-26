package com.example.boardoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager

class ScreenCaptureService(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val onFrame: (Bitmap) -> Unit
) {

    private val handler = Handler(Looper.getMainLooper())
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null

    @Volatile
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) {
                return
            }
            runCatching {
                val image = reader?.acquireLatestImage()
                if (image != null) {
                    image.use { frame ->
                        val bmp = copyFrame(frame)
                        if (bmp != null) {
                            onFrame(bmp)
                        }
                    }
                }
            }
            if (running) {
                handler.postDelayed(this, 1500L)
            }
        }
    }

    fun start() {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = imageReader
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
            }
        }, handler)
        display = projection.createVirtualDisplay(
            "BoardOverlay",
            w,
            h,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            handler
        )
        running = true
        handler.postDelayed(tick, 1500L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
    }

    private fun copyFrame(image: Image): Bitmap? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0 || image.planes.isEmpty()) {
            return null
        }
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0 || rowStride <= 0) {
            return null
        }
        val extra = rowStride - pixelStride * width
        val padded = if (extra > 0) width + extra / pixelStride else width
        val full = Bitmap.createBitmap(padded, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        if (buffer.remaining() < full.byteCount) {
            full.recycle()
            return null
        }
        full.copyPixelsFromBuffer(buffer)
        if (full.width == width && full.height == height) {
            return full
        }
        val cut = Bitmap.createBitmap(full, 0, 0, width, height)
        if (cut !== full) {
            full.recycle()
        }
        return cut
    }
}
