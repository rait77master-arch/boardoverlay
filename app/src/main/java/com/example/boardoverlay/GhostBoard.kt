package com.example.boardoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class GhostBoard(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
    private val pieces = HashMap<Char, Bitmap>()
    private val view = BoardView(ctx)
    private var lp: WindowManager.LayoutParams? = null
    private var shown = false
    private var editing = false

    private var grid = BoardMath.replay(emptyList())
    private var playWhite = true
    private var hint: String? = null

    fun show() {
        if (shown) return
        loadPieces()
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val fallback = metrics.widthPixels.toFloat()
        val size = prefs.getFloat("ghostS", fallback).toInt().coerceAtLeast(dp(160))
        val left = prefs.getFloat("ghostL", (metrics.widthPixels - size) / 2f)
        val top = prefs.getFloat("ghostT", (metrics.heightPixels - size) / 2f)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags(false),
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = left.toInt()
        params.y = top.toInt()
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        lp = params
        val added = runCatching { wm.addView(view, params) }.isSuccess
        shown = added
    }

    fun showPosition(next: Array<CharArray>, white: Boolean, move: String?) {
        grid = next
        playWhite = white
        hint = move
        view.post { view.invalidate() }
    }

    fun toggleAlign(): Boolean {
        editing = !editing
        val params = lp
        if (params != null && shown) {
            params.flags = flags(editing)
            runCatching { wm.updateViewLayout(view, params) }
        }
        if (!editing) save()
        view.invalidate()
        return editing
    }

    fun remove() {
        if (shown) {
            runCatching { wm.removeView(view) }
        }
        shown = false
        lp = null
    }

    private fun save() {
        val params = lp ?: return
        prefs.edit()
            .putFloat("ghostL", params.x.toFloat())
            .putFloat("ghostT", params.y.toFloat())
            .putFloat("ghostS", params.width.toFloat())
            .commit()
    }

    private fun flags(touchable: Boolean): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_SECURE
        if (!touchable) {
            f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return f
    }

    private fun loadPieces() {
        if (pieces.isNotEmpty()) return
        val names = mapOf(
            'K' to "wK", 'Q' to "wQ", 'R' to "wR", 'B' to "wB", 'N' to "wN", 'P' to "wP",
            'k' to "bK", 'q' to "bQ", 'r' to "bR", 'b' to "bB", 'n' to "bN", 'p' to "bP"
        )
        for ((ch, name) in names) {
            val bmp = runCatching {
                ctx.assets.open("pieces/$name.png").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            if (bmp != null) pieces[ch] = bmp
        }
    }

    private fun dp(v: Int): Int {
        return (v * ctx.resources.displayMetrics.density).toInt()
    }

    private inner class BoardView(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val piecePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var drag = false
        private var resize = false
        private var startRawX = 0f
        private var startRawY = 0f
        private var startX = 0
        private var startY = 0
        private var startSize = 0
        private var pinch = 0f
        private var pinchSize = 0f
        private var pinchCx = 0f
        private var pinchCy = 0f

        override fun onDraw(canvas: Canvas) {
            val sq = width / 8f
            if (sq <= 0f) return
            if (editing) {
                fill.color = Color.argb(36, 255, 255, 255)
                for (row in 0 until 8) {
                    for (col in 0 until 8) {
                        if ((row + col) % 2 == 0) {
                            canvas.drawRect(col * sq, row * sq, (col + 1) * sq, (row + 1) * sq, fill)
                        }
                    }
                }
                line.color = Color.argb(200, 255, 255, 255)
                line.strokeWidth = 3f * resources.displayMetrics.density
                canvas.drawRect(1f, 1f, width - 1f, height - 1f, line)
            }
            val pieceAlpha = if (editing) 210 else 78
            for (rank in 0 until 8) {
                for (file in 0 until 8) {
                    val ch = grid[rank][file]
                    if (ch == ' ') continue
                    val cell = BoardMath.screenCell(file, rank, playWhite)
                    drawPiece(canvas, ch, cell.first, cell.second, sq, pieceAlpha)
                }
            }
            val move = hint
            if (!move.isNullOrBlank() && move.length >= 4) {
                val from = BoardMath.screenSquares(move, playWhite)
                if (from != null) {
                    val a = from.first
                    val b = from.second
                    val cx1 = (a.first + 0.5f) * sq
                    val cy1 = (a.second + 0.5f) * sq
                    val cx2 = (b.first + 0.5f) * sq
                    val cy2 = (b.second + 0.5f) * sq
                    line.color = Color.argb(if (editing) 220 else 150, 255, 255, 255)
                    line.strokeWidth = 2.5f * resources.displayMetrics.density
                    canvas.drawLine(cx1, cy1, cx2, cy2, line)
                    val src = squareOf(move, 0)
                    val piece = if (src != null) grid[src.first][src.second] else ' '
                    if (piece != ' ') {
                        drawPiece(canvas, piece, b.first, b.second, sq, if (editing) 255 else 200)
                    }
                    if (src != null && (piece == 'K' || piece == 'k') && abs(b.first - a.first) == 2) {
                        val rook = if (piece == 'K') 'R' else 'r'
                        val rookCol = if (b.first > a.first) b.first - 1 else b.first + 1
                        drawPiece(canvas, rook, rookCol, b.second, sq, if (editing) 255 else 200)
                    }
                }
            }
        }

        private fun drawPiece(canvas: Canvas, ch: Char, col: Int, row: Int, sq: Float, alpha: Int) {
            val bmp = pieces[ch] ?: return
            val inset = sq * 0.08f
            val dst = android.graphics.RectF(
                col * sq + inset,
                row * sq + inset,
                (col + 1) * sq - inset,
                (row + 1) * sq - inset
            )
            piecePaint.alpha = alpha
            canvas.drawBitmap(bmp, null, dst, piecePaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!editing) return false
            val params = lp ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pinch = 0f
                    drag = true
                    resize = event.x > width - dp(56) && event.y > height - dp(56)
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    startSize = params.width
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2) {
                        pinch = spacing(event)
                        pinchSize = params.width.toFloat()
                        pinchCx = params.x + pinchSize / 2f
                        pinchCy = params.y + pinchSize / 2f
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2 && pinch > 0f) {
                        val size = (pinchSize * spacing(event) / pinch).toInt()
                        place(params, pinchCx, pinchCy, size)
                    } else if (resize) {
                        val delta = max(event.rawX - startRawX, event.rawY - startRawY)
                        val metrics = DisplayMetrics()
                        @Suppress("DEPRECATION")
                        wm.defaultDisplay.getRealMetrics(metrics)
                        val limit = min(metrics.widthPixels, metrics.heightPixels)
                        val size = (startSize + delta).toInt().coerceIn(dp(160), limit)
                        params.width = size
                        params.height = size
                        params.x = startX
                        params.y = startY
                        runCatching { wm.updateViewLayout(this, params) }
                    } else if (drag) {
                        params.x = (startX + event.rawX - startRawX).toInt()
                        params.y = (startY + event.rawY - startRawY).toInt()
                        runCatching { wm.updateViewLayout(this, params) }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    drag = false
                    resize = false
                    pinch = 0f
                    save()
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    pinch = 0f
                    return true
                }
            }
            return true
        }

        private fun place(params: WindowManager.LayoutParams, cx: Float, cy: Float, raw: Int) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            val limit = min(metrics.widthPixels, metrics.heightPixels)
            val size = raw.coerceIn(dp(160), limit)
            params.width = size
            params.height = size
            params.x = (cx - size / 2f).toInt()
            params.y = (cy - size / 2f).toInt()
            runCatching { wm.updateViewLayout(this, params) }
        }

        private fun spacing(event: MotionEvent): Float {
            if (event.pointerCount < 2) return 1f
            return hypot(
                event.getX(0) - event.getX(1),
                event.getY(0) - event.getY(1)
            ).coerceAtLeast(1f)
        }
    }

    private fun squareOf(uci: String, at: Int): Pair<Int, Int>? {
        if (uci.length < at + 2) return null
        val file = uci[at] - 'a'
        val row = '8' - uci[at + 1]
        if (file !in 0..7 || row !in 0..7) return null
        return row to file
    }
}
