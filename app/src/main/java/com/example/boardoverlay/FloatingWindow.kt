package com.example.boardoverlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatingWindow(
    private val ctx: Context,
    private val onRestart: () -> Unit = {}
) {

    enum class State {
        IDLE,
        THINKING,
        ERROR,
        NO_ENGINE,
        NO_CALIBRATION
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val uiPrefs = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val gamePrefs = ctx.getSharedPreferences("game", Context.MODE_PRIVATE)
    private val calPrefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)

    private var root: LinearLayout? = null
    private var bar: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var dot: View? = null
    private var message: TextView? = null
    private var chevron: TextView? = null
    private var restart: TextView? = null
    private var whiteBtn: TextView? = null
    private var blackBtn: TextView? = null
    private var darkBtn: TextView? = null
    private var lightBtn: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var expanded = false
    private var heightAnim: ValueAnimator? = null
    private var state = State.IDLE
    private var dark = true

    private var hintView: DotView? = null
    private var hintLp: WindowManager.LayoutParams? = null
    private var hintAnim: ValueAnimator? = null
    private var hintToken = 0

    fun show() {
        if (root != null) return
        dark = uiPrefs.getString("theme", "dark") != "light"
        syncColor()

        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.minimumWidth = dp(120)
        layout.setPadding(dp(4), dp(4), dp(4), dp(4))
        layout.outlineProvider = ViewOutlineProvider.BACKGROUND
        layout.clipToOutline = true

        val top = LinearLayout(ctx)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.minimumHeight = dp(48)
        top.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

        val mark = View(ctx)
        val markLp = LinearLayout.LayoutParams(dp(10), dp(10))
        markLp.marginStart = dp(8)
        markLp.marginEnd = dp(8)
        mark.layoutParams = markLp
        dot = mark

        val text = TextView(ctx)
        text.text = "…"
        text.textSize = 16f
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        text.gravity = Gravity.CENTER
        text.maxWidth = dp(178)
        val textLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        text.layoutParams = textLp
        message = text

        val again = TextView(ctx)
        again.text = "Restart"
        again.textSize = 13f
        again.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD))
        again.gravity = Gravity.CENTER
        again.setPadding(dp(12), 0, dp(12), 0)
        again.minimumWidth = dp(48)
        again.minimumHeight = dp(48)
        again.visibility = View.GONE
        restart = again

        val chev = TextView(ctx)
        chev.text = "▼"
        chev.textSize = 16f
        chev.gravity = Gravity.CENTER
        chev.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        chevron = chev

        top.addView(mark)
        top.addView(text)
        top.addView(again)
        top.addView(chev)
        bar = top

        val sheet = LinearLayout(ctx)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(4), dp(6), dp(4), dp(2))
        sheet.visibility = View.GONE
        sheet.alpha = 0f
        sheet.addView(caption("Playing for"))
        val side = segment("Белые", "Чёрные")
        whiteBtn = side.first
        blackBtn = side.second
        sheet.addView(side.third)
        val themeCaption = caption("Theme")
        val themeLp = themeCaption.layoutParams as LinearLayout.LayoutParams
        themeLp.topMargin = dp(8)
        sheet.addView(themeCaption)
        val theme = segment("Тёмная", "Светлая")
        darkBtn = theme.first
        lightBtn = theme.second
        sheet.addView(theme.third)
        panel = sheet

        layout.addView(top)
        layout.addView(sheet)
        root = layout

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = uiPrefs.getInt("x", dp(20))
        params.y = uiPrefs.getInt("y", dp(80))
        lp = params

        wireBar(top)
        layout.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && expanded) {
                setExpanded(false)
                true
            } else {
                false
            }
        }
        whiteBtn?.setOnClickListener { selectColor("w") }
        blackBtn?.setOnClickListener { selectColor("b") }
        darkBtn?.setOnClickListener { selectTheme(true) }
        lightBtn?.setOnClickListener { selectTheme(false) }
        applyTheme()
        runCatching { wm.addView(layout, params) }
    }

    fun setState(next: State) {
        val host = root ?: return
        host.post {
            state = next
            paintDot()
            val failed = next == State.ERROR || next == State.NO_CALIBRATION
            restart?.visibility = if (failed) View.VISIBLE else View.GONE
            if (!expanded) {
                val params = lp ?: return@post
                runCatching { wm.updateViewLayout(host, params) }
            }
        }
    }

    fun setExpanded(open: Boolean) {
        val host = root ?: return
        host.post { animate(open) }
    }

    fun update(s: String) {
        val host = root ?: return
        host.post {
            message?.text = s
            if (!expanded) {
                val params = lp ?: return@post
                runCatching { wm.updateViewLayout(host, params) }
            }
        }
    }

    fun playHint(x1: Float, y1: Float, x2: Float, y2: Float, sq: Float) {
        val host = root ?: return
        val token = ++hintToken
        host.post {
            if (token != hintToken) return@post
            runHint(token, x1, y1, x2, y2, sq)
        }
    }

    fun remove() {
        hintToken++
        clearHintView()
        heightAnim?.cancel()
        heightAnim = null
        val view = root ?: return
        runCatching { wm.removeView(view) }
        root = null
        bar = null
        panel = null
        message = null
        lp = null
    }

    private fun animate(open: Boolean) {
        val params = lp ?: return
        val view = root ?: return
        val sheet = panel ?: return
        if (open == expanded && heightAnim?.isRunning != true) return
        heightAnim?.cancel()
        expanded = open
        val startW = if (view.width > 0) view.width else dp(120)
        val startH = if (view.height > 0) view.height else dp(56)
        if (open) {
            layoutBar(true)
            sheet.visibility = View.VISIBLE
            sheet.alpha = 0f
        } else {
            layoutBar(false)
        }
        val endW = if (open) dp(264) else measureCollapsed().first
        val endH = if (open) measureExpanded() else measureCollapsed().second
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 250L
        anim.interpolator = DecelerateInterpolator()
        anim.addUpdateListener { value ->
            val t = value.animatedValue as Float
            params.width = (startW + (endW - startW) * t).toInt().coerceAtLeast(1)
            params.height = (startH + (endH - startH) * t).toInt().coerceAtLeast(1)
            sheet.alpha = if (open) t else 1f - t
            chevron?.rotation = if (open) 180f * t else 180f * (1f - t)
            runCatching { wm.updateViewLayout(view, params) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (!open) {
                    sheet.visibility = View.GONE
                    sheet.alpha = 0f
                    chevron?.rotation = 0f
                    params.width = WindowManager.LayoutParams.WRAP_CONTENT
                    params.height = WindowManager.LayoutParams.WRAP_CONTENT
                } else {
                    sheet.alpha = 1f
                    chevron?.rotation = 180f
                    params.width = dp(264)
                    params.height = WindowManager.LayoutParams.WRAP_CONTENT
                }
                runCatching { wm.updateViewLayout(view, params) }
            }
        })
        heightAnim = anim
        anim.start()
    }

    private fun layoutBar(fill: Boolean) {
        val text = message ?: return
        val textLp = text.layoutParams as LinearLayout.LayoutParams
        if (fill) {
            textLp.width = 0
            textLp.weight = 1f
        } else {
            textLp.width = LinearLayout.LayoutParams.WRAP_CONTENT
            textLp.weight = 0f
        }
        text.layoutParams = textLp
        val row = bar ?: return
        val rowLp = row.layoutParams as LinearLayout.LayoutParams
        rowLp.width = if (fill) {
            LinearLayout.LayoutParams.MATCH_PARENT
        } else {
            LinearLayout.LayoutParams.WRAP_CONTENT
        }
        row.layoutParams = rowLp
    }

    private fun measureCollapsed(): Pair<Int, Int> {
        val view = root ?: return dp(120) to dp(56)
        val sheet = panel
        val prev = sheet?.visibility
        sheet?.visibility = View.GONE
        view.measure(
            View.MeasureSpec.makeMeasureSpec(dp(264), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val w = view.measuredWidth.coerceIn(dp(120), dp(264))
        val h = view.measuredHeight.coerceAtLeast(dp(48))
        if (prev != null) sheet?.visibility = prev
        return w to h
    }

    private fun measureExpanded(): Int {
        val view = root ?: return dp(200)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(dp(264), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return view.measuredHeight.coerceAtLeast(dp(48))
    }

    private fun wireBar(top: LinearLayout) {
        var downRawX = 0f
        var downRawY = 0f
        var offsetX = 0f
        var offsetY = 0f
        top.setOnTouchListener { _, event ->
            val p = lp ?: return@setOnTouchListener false
            val view = root ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    offsetX = event.rawX - p.x
                    offsetY = event.rawY - p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = (event.rawX - offsetX).toInt()
                    p.y = (event.rawY - offsetY).toInt()
                    runCatching { wm.updateViewLayout(view, p) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    uiPrefs.edit().putInt("x", p.x).putInt("y", p.y).apply()
                    val moved = abs(event.rawX - downRawX) > 8f || abs(event.rawY - downRawY) > 8f
                    if (!moved) {
                        val button = restart
                        if (button != null && button.visibility == View.VISIBLE && hit(button, event.rawX, event.rawY)) {
                            onRestart()
                        } else {
                            setExpanded(!expanded)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun selectColor(color: String) {
        gamePrefs.edit().putString("myColor", color).apply()
        calPrefs.edit().putBoolean("playWhite", color != "b").apply()
        paintChoices()
    }

    private fun selectTheme(useDark: Boolean) {
        uiPrefs.edit().putString("theme", if (useDark) "dark" else "light").apply()
        dark = useDark
        applyTheme()
    }

    private fun syncColor() {
        val color = gamePrefs.getString("myColor", null)
        val value = if (color == "b") "b" else "w"
        if (color == null) {
            gamePrefs.edit().putString("myColor", value).apply()
        }
        calPrefs.edit().putBoolean("playWhite", value != "b").apply()
    }

    private fun applyTheme() {
        val bg = if (dark) Color.parseColor("#111111") else Color.parseColor("#FFFFFF")
        val fg = if (dark) Color.parseColor("#FFFFFF") else Color.parseColor("#111111")
        val track = if (dark) Color.parseColor("#2A2A2A") else Color.parseColor("#ECECEC")
        root?.background = rounded(bg, 28, null)
        message?.setTextColor(fg)
        chevron?.setTextColor(fg)
        chevron?.background = null
        val again = restart
        if (again != null) {
            again.background = rounded(fg, 16, null)
            again.setTextColor(bg)
        }
        val sheet = panel
        if (sheet != null) {
            for (i in 0 until sheet.childCount) {
                val child = sheet.getChildAt(i)
                if (child is TextView) child.setTextColor(fg)
                if (child is LinearLayout) child.background = rounded(track, 24, null)
            }
        }
        paintChoices()
        paintDot()
    }

    private fun paintChoices() {
        val color = gamePrefs.getString("myColor", "w")
        styleChoice(whiteBtn, color != "b")
        styleChoice(blackBtn, color == "b")
        styleChoice(darkBtn, dark)
        styleChoice(lightBtn, !dark)
    }

    private fun styleChoice(view: TextView?, selected: Boolean) {
        if (view == null) return
        val bg = if (dark) Color.parseColor("#111111") else Color.parseColor("#FFFFFF")
        val fg = if (dark) Color.parseColor("#FFFFFF") else Color.parseColor("#111111")
        if (selected) {
            view.setTextColor(bg)
            view.background = rounded(fg, 22, null)
        } else {
            view.setTextColor(fg)
            view.background = null
        }
    }

    private fun paintDot() {
        val color = when (state) {
            State.IDLE -> Color.parseColor("#4CAF50")
            State.THINKING -> Color.parseColor("#FFC107")
            State.ERROR, State.NO_ENGINE, State.NO_CALIBRATION -> Color.parseColor("#F44336")
        }
        val shape = GradientDrawable()
        shape.shape = GradientDrawable.OVAL
        shape.setColor(color)
        dot?.background = shape
    }

    private fun caption(title: String): TextView {
        val view = TextView(ctx)
        view.text = title
        view.textSize = 12f
        view.gravity = Gravity.CENTER
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = dp(6)
        view.layoutParams = lp
        return view
    }

    private fun segment(
        left: String,
        right: String
    ): Triple<TextView, TextView, LinearLayout> {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        )
        val a = choice(left)
        val b = choice(right)
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        lp.marginEnd = dp(2)
        a.layoutParams = lp
        val lp2 = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        lp2.marginStart = dp(2)
        b.layoutParams = lp2
        row.addView(a)
        row.addView(b)
        return Triple(a, b, row)
    }

    private fun choice(title: String): TextView {
        val view = TextView(ctx)
        view.text = title
        view.textSize = 14f
        view.gravity = Gravity.CENTER
        view.setTypeface(Typeface.DEFAULT_BOLD)
        return view
    }

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int?): GradientDrawable {
        val shape = GradientDrawable()
        shape.shape = GradientDrawable.RECTANGLE
        shape.cornerRadius = dp(radiusDp).toFloat()
        shape.setColor(fill)
        if (stroke != null) {
            val px = (1.5f * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            shape.setStroke(px, stroke)
        }
        return shape
    }

    private fun runHint(token: Int, x1: Float, y1: Float, x2: Float, y2: Float, sq: Float) {
        clearHintView()
        val d = (sq * 0.46f).toInt().coerceIn(dp(22), dp(72))
        val marker = DotView(ctx)
        val params = WindowManager.LayoutParams(
            d,
            d,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.alpha = 0.75f
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        placeDot(marker, params, x1, y1, 0.15f, 0)
        if (runCatching { wm.addView(marker, params) }.isFailure) return
        hintView = marker
        hintLp = params
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 1100L
        anim.addUpdateListener { value ->
            if (token != hintToken) return@addUpdateListener
            val t = value.animatedValue as Float
            val grow = (t / 0.16f).coerceIn(0f, 1f)
            val travel = ((t - 0.22f) / 0.56f).coerceIn(0f, 1f)
            val ease = travel * travel * (3f - 2f * travel)
            val x = x1 + (x2 - x1) * ease
            val y = y1 + (y2 - y1) * ease
            val fade = if (t < 0.82f) 1f else (1f - (t - 0.82f) / 0.18f).coerceIn(0f, 1f)
            placeDot(marker, params, x, y, grow, (255f * fade).toInt())
            runCatching { wm.updateViewLayout(marker, params) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (token == hintToken) clearHintView()
            }
        })
        hintAnim = anim
        anim.start()
    }

    private fun placeDot(
        marker: DotView,
        params: WindowManager.LayoutParams,
        x: Float,
        y: Float,
        grow: Float,
        ink: Int
    ) {
        marker.grow = grow
        marker.ink = ink
        params.x = (x - params.width / 2f).toInt()
        params.y = (y - params.height / 2f).toInt()
        marker.invalidate()
    }

    private fun clearHintView() {
        val anim = hintAnim
        val view = hintView
        hintAnim = null
        hintView = null
        hintLp = null
        anim?.cancel()
        if (view != null) {
            runCatching { wm.removeView(view) }
        }
    }

    private fun hit(view: View, rawX: Float, rawY: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + view.width &&
            rawY >= loc[1] && rawY < loc[1] + view.height
    }

    private fun dp(v: Int): Int {
        return (v * ctx.resources.displayMetrics.density).toInt()
    }

    private class DotView(ctx: Context) : View(ctx) {
        var grow = 1f
        var ink = 255
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(cx, cy) * 0.78f * grow.coerceIn(0f, 1f)
            if (r <= 1f || ink <= 0) return
            fill.alpha = (ink * 0.35f).toInt()
            ring.alpha = (ink * 0.7f).toInt()
            ring.strokeWidth = r * 0.16f
            canvas.drawCircle(cx, cy, r, fill)
            canvas.drawCircle(cx, cy, r, ring)
        }
    }
}
