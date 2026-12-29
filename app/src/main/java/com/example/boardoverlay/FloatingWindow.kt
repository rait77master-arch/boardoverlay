package com.example.boardoverlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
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
    private val onScan: () -> Unit = {}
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
    private var scan: TextView? = null
    private var chevron: TextView? = null
    private var whiteBtn: TextView? = null
    private var blackBtn: TextView? = null
    private var darkBtn: TextView? = null
    private var lightBtn: TextView? = null
    private var calibrateBtn: TextView? = null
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
        layout.elevation = dp(8).toFloat()
        layout.outlineProvider = ViewOutlineProvider.BACKGROUND
        layout.clipToOutline = true

        val top = LinearLayout(ctx)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(12), 0, dp(8), 0)
        top.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        )

        val mark = View(ctx)
        val markLp = LinearLayout.LayoutParams(dp(8), dp(8))
        markLp.marginEnd = dp(8)
        mark.layoutParams = markLp
        dot = mark

        val scanBtn = TextView(ctx)
        scanBtn.text = "Scan"
        scanBtn.textSize = 14f
        scanBtn.setTypeface(Typeface.DEFAULT_BOLD)
        scanBtn.gravity = Gravity.CENTER
        scanBtn.setPadding(dp(14), dp(8), dp(14), dp(8))
        scan = scanBtn

        val gap = View(ctx)
        gap.layoutParams = LinearLayout.LayoutParams(0, 1, 1f)

        val chev = TextView(ctx)
        chev.text = "▾"
        chev.textSize = 16f
        chev.gravity = Gravity.CENTER
        chev.setPadding(dp(10), dp(8), dp(10), dp(8))
        chevron = chev

        top.addView(mark)
        top.addView(scanBtn)
        top.addView(gap)
        top.addView(chev)
        bar = top

        val sheet = LinearLayout(ctx)
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(dp(12), dp(10), dp(12), dp(10))
        sheet.visibility = View.GONE
        sheet.alpha = 0f

        val line = View(ctx)
        line.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1)
        ).apply { bottomMargin = dp(10) }
        sheet.addView(line)
        sheet.tag = line

        val side = segment("Белые", "Чёрные")
        whiteBtn = side.first
        blackBtn = side.second
        sheet.addView(side.third)
        val theme = segment("Тёмная", "Светлая")
        darkBtn = theme.first
        lightBtn = theme.second
        val themeLp = theme.third.layoutParams as LinearLayout.LayoutParams
        themeLp.topMargin = dp(8)
        sheet.addView(theme.third)
        val cal = choice("Калибровка")
        val calLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(40)
        )
        calLp.topMargin = dp(8)
        cal.layoutParams = calLp
        cal.gravity = Gravity.CENTER
        calibrateBtn = cal
        sheet.addView(cal)
        panel = sheet

        layout.addView(top)
        layout.addView(sheet)
        root = layout

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            dp(48),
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
        cal.setOnClickListener {
            val intent = Intent(ctx, CalibrationActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }
        }
        applyTheme()
        runCatching { wm.addView(layout, params) }
    }

    fun setState(next: State) {
        val host = root ?: return
        host.post {
            state = next
            paintDot()
            if (next == State.THINKING) {
                scan?.text = "Scan…"
            }
        }
    }

    fun setExpanded(open: Boolean) {
        val host = root ?: return
        host.post { animate(open) }
    }

    fun update(s: String) {
        val host = root ?: return
        host.post { scan?.text = s }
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
        scan = null
        lp = null
    }

    private fun animate(open: Boolean) {
        val params = lp ?: return
        val view = root ?: return
        val sheet = panel ?: return
        if (open == expanded && heightAnim?.isRunning != true) return
        heightAnim?.cancel()
        expanded = open
        val from = if (params.height > 0) params.height else dp(48)
        val to = if (open) dp(208) else dp(48)
        if (open) {
            sheet.visibility = View.VISIBLE
            val wide = dp(220)
            if (params.width < wide) params.width = wide
        }
        val anim = ValueAnimator.ofInt(from, to)
        anim.duration = if (open) 220L else 180L
        anim.interpolator = DecelerateInterpolator()
        anim.addUpdateListener { value ->
            val h = value.animatedValue as Int
            val t = if (to == from) 1f else (h - from).toFloat() / (to - from).toFloat()
            val along = t.coerceIn(0f, 1f)
            params.height = h
            sheet.alpha = if (open) along else 1f - along
            chevron?.rotation = if (open) 180f * along else 180f * (1f - along)
            runCatching { wm.updateViewLayout(view, params) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (!open) {
                    sheet.visibility = View.GONE
                    sheet.alpha = 0f
                    chevron?.rotation = 0f
                    params.width = WindowManager.LayoutParams.WRAP_CONTENT
                    params.height = dp(48)
                    runCatching { wm.updateViewLayout(view, params) }
                } else {
                    sheet.alpha = 1f
                    chevron?.rotation = 180f
                }
            }
        })
        heightAnim = anim
        anim.start()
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
                        val button = scan
                        val arrow = chevron
                        if (button != null && hit(button, event.rawX, event.rawY)) {
                            onScan()
                        } else if (arrow != null && hit(arrow, event.rawX, event.rawY)) {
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
        val bg = if (dark) Color.BLACK else Color.WHITE
        val fg = if (dark) Color.WHITE else Color.BLACK
        val border = if (dark) Color.parseColor("#22FFFFFF") else Color.parseColor("#22000000")
        val divider = if (dark) Color.parseColor("#33FFFFFF") else Color.parseColor("#33000000")
        val card = rounded(bg, 16, border)
        root?.background = card
        val scanBtn = scan
        if (scanBtn != null) {
            scanBtn.background = rounded(fg, 12, null)
            scanBtn.setTextColor(bg)
        }
        chevron?.setTextColor(fg)
        val line = panel?.tag as? View
        line?.setBackgroundColor(divider)
        val sheet = panel
        if (sheet != null) {
            for (i in 0 until sheet.childCount) {
                val child = sheet.getChildAt(i)
                if (child is LinearLayout) {
                    child.background = rounded(bg, 10, border)
                    (child.tag as? View)?.setBackgroundColor(divider)
                }
            }
        }
        paintChoices()
        paintDot()
        val cal = calibrateBtn
        if (cal != null) {
            cal.setTextColor(fg)
            cal.background = rounded(bg, 10, border)
        }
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
        val bg = if (dark) Color.BLACK else Color.WHITE
        val fg = if (dark) Color.WHITE else Color.BLACK
        if (selected) {
            view.setTextColor(bg)
            view.background = rounded(fg, 10, null)
        } else {
            view.setTextColor(fg)
            view.background = null
        }
    }

    private fun paintDot() {
        val color = when (state) {
            State.IDLE -> Color.parseColor("#4CAF50")
            State.THINKING -> if (dark) Color.parseColor("#FFC107") else Color.parseColor("#FF9800")
            State.ERROR, State.NO_ENGINE, State.NO_CALIBRATION -> Color.parseColor("#F44336")
        }
        val shape = GradientDrawable()
        shape.shape = GradientDrawable.OVAL
        shape.setColor(color)
        dot?.background = shape
    }

    private fun segment(
        left: String,
        right: String
    ): Triple<TextView, TextView, LinearLayout> {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(40)
        )
        val a = choice(left)
        val b = choice(right)
        a.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        b.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        val split = View(ctx)
        split.layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
        row.addView(a)
        row.addView(split)
        row.addView(b)
        row.tag = split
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
            shape.setStroke(dp(1), stroke)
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
