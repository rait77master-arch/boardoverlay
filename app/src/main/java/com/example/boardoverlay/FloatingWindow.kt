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
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatingWindow(
    private val ctx: Context,
    private val onScan: () -> Unit = {},
    private val onOpponent: ((String) -> Unit)? = null,
    private val onReset: (() -> Unit)? = null,
    private val onSide: (() -> Unit)? = null,
    private val onMode: (() -> Unit)? = null
) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var label: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var input: EditText? = null
    private var menu = false
    private var hintView: DotView? = null
    private var hintLp: WindowManager.LayoutParams? = null
    private var hintAnim: ValueAnimator? = null
    private var hintToken = 0

    fun show() {
        if (onOpponent != null) {
            showManual()
            return
        }
        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.HORIZONTAL
        layout.setBackgroundColor(Color.parseColor("#E61A1A1A"))
        val pad = dp(10)
        layout.setPadding(pad, pad, pad, pad)

        val text = TextView(ctx)
        text.setTextColor(Color.WHITE)
        text.textSize = 16f
        text.setPadding(dp(6), dp(4), dp(10), dp(4))
        text.text = "…"
        label = text

        val scan = chip("Скан")
        scan.setOnClickListener { onScan() }
        val typing = chip("Ввод")
        typing.setOnClickListener { onMode?.invoke() }

        val gear = chip("⚙")
        val side = chip(sideLabel())
        val corners = chip("Углы")
        side.visibility = View.GONE
        corners.visibility = View.GONE
        side.setOnClickListener {
            val prefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
            val next = !prefs.getBoolean("playWhite", true)
            prefs.edit().putBoolean("playWhite", next).commit()
            side.text = if (next) "Белые" else "Чёрные"
            onSide?.invoke()
        }
        corners.setOnClickListener {
            val intent = Intent(ctx, CalibrationActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }
        }
        gear.setOnClickListener {
            menu = !menu
            val vis = if (menu) View.VISIBLE else View.GONE
            side.visibility = vis
            corners.visibility = vis
        }

        layout.addView(text)
        layout.addView(scan)
        layout.addView(typing)
        layout.addView(gear)
        layout.addView(side)
        layout.addView(corners)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 20
        params.y = 240
        lp = params
        root = layout

        var downRawX = 0f
        var downRawY = 0f
        var offsetX = 0f
        var offsetY = 0f
        layout.setOnTouchListener { _, event ->
            val p = lp ?: return@setOnTouchListener false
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
                    runCatching { wm.updateViewLayout(layout, p) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - downRawX) > 8f || abs(event.rawY - downRawY) > 8f
                    if (!moved && hit(scan, event.rawX, event.rawY)) {
                        scan.performClick()
                    } else if (!moved && hit(typing, event.rawX, event.rawY)) {
                        typing.performClick()
                    } else if (!moved && hit(gear, event.rawX, event.rawY)) {
                        gear.performClick()
                    } else if (!moved && hit(side, event.rawX, event.rawY)) {
                        side.performClick()
                    } else if (!moved && hit(corners, event.rawX, event.rawY)) {
                        corners.performClick()
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(layout, params) }
    }

    fun clearMove() {
        input?.post { input?.text?.clear() }
    }

    private fun showManual() {
        val layout = LinearLayout(ctx)
        layout.orientation = LinearLayout.VERTICAL
        layout.setBackgroundColor(Color.parseColor("#E61A1A1A"))
        val pad = dp(8)
        layout.setPadding(pad, pad, pad, pad)

        val row1 = LinearLayout(ctx)
        row1.orientation = LinearLayout.HORIZONTAL
        val text = TextView(ctx)
        text.setTextColor(Color.WHITE)
        text.textSize = 18f
        text.setPadding(dp(6), dp(4), dp(10), dp(4))
        text.text = "…"
        label = text

        val gear = chip("⚙")
        val toScan = chip("Скан")
        val side = chip(sideLabel())
        val reset = chip("Новая")
        side.visibility = View.GONE
        reset.visibility = View.GONE
        side.setOnClickListener {
            val prefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
            val next = !prefs.getBoolean("playWhite", true)
            prefs.edit().putBoolean("playWhite", next).commit()
            side.text = if (next) "Белые" else "Чёрные"
            onSide?.invoke()
        }
        reset.setOnClickListener { onReset?.invoke() }
        toScan.setOnClickListener { onMode?.invoke() }
        gear.setOnClickListener {
            menu = !menu
            val vis = if (menu) View.VISIBLE else View.GONE
            side.visibility = vis
            reset.visibility = vis
        }
        row1.addView(text)
        row1.addView(toScan)
        row1.addView(gear)
        row1.addView(side)
        row1.addView(reset)

        val row2 = LinearLayout(ctx)
        row2.orientation = LinearLayout.HORIZONTAL
        val field = EditText(ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault))
        field.hint = "ход соперника, e7-e5"
        field.setHintTextColor(Color.parseColor("#88FFFFFF"))
        field.setTextColor(Color.WHITE)
        field.textSize = 16f
        field.setSingleLine(true)
        field.setBackgroundColor(Color.parseColor("#FF2A2A2A"))
        field.setPadding(dp(10), dp(6), dp(10), dp(6))
        field.minEms = 5
        field.imeOptions = EditorInfo.IME_ACTION_DONE
        field.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                submitMove(v.text.toString(), v)
                true
            } else {
                false
            }
        }
        input = field
        val ok = chip("Ответ")
        ok.setOnClickListener { submitMove(field.text.toString(), field) }
        row2.addView(field)
        row2.addView(ok)
        layout.addView(row1)
        layout.addView(row2)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 20
        params.y = 180
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        lp = params
        root = layout

        var offsetX = 0f
        var offsetY = 0f
        text.setOnTouchListener { _, event ->
            val p = lp ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    offsetX = event.rawX - p.x
                    offsetY = event.rawY - p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = (event.rawX - offsetX).toInt()
                    p.y = (event.rawY - offsetY).toInt()
                    runCatching { wm.updateViewLayout(layout, p) }
                    true
                }
                else -> true
            }
        }
        runCatching { wm.addView(layout, params) }
    }

    private fun submitMove(text: String, field: View) {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(field.windowToken, 0)
        onOpponent?.invoke(text)
    }

    fun update(s: String) {
        val view = label ?: return
        view.post { view.text = s }
    }

    fun playHint(x1: Float, y1: Float, x2: Float, y2: Float, sq: Float) {
        val host = label ?: return
        val token = ++hintToken
        host.post {
            if (token != hintToken) return@post
            runHint(token, x1, y1, x2, y2, sq)
        }
    }

    fun remove() {
        hintToken++
        clearHintView()
        val view = root ?: return
        runCatching { wm.removeView(view) }
        root = null
        label = null
        lp = null
    }

    private fun runHint(token: Int, x1: Float, y1: Float, x2: Float, y2: Float, sq: Float) {
        clearHintView()
        val d = (sq * 0.46f).toInt().coerceIn(dp(22), dp(72))
        val dot = DotView(ctx)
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
        placeDot(dot, params, x1, y1, 0.15f, 0)
        if (runCatching { wm.addView(dot, params) }.isFailure) return
        hintView = dot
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
            placeDot(dot, params, x, y, grow, (255f * fade).toInt())
            runCatching { wm.updateViewLayout(dot, params) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (token == hintToken) clearHintView()
            }
        })
        hintAnim = anim
        anim.start()
    }

    private fun placeDot(dot: DotView, params: WindowManager.LayoutParams, x: Float, y: Float, grow: Float, ink: Int) {
        dot.grow = grow
        dot.ink = ink
        params.x = (x - params.width / 2f).toInt()
        params.y = (y - params.height / 2f).toInt()
        dot.invalidate()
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

    private fun sideLabel(): String {
        val white = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
            .getBoolean("playWhite", true)
        return if (white) "Белые" else "Чёрные"
    }

    private fun chip(title: String): TextView {
        val view = TextView(ctx)
        view.text = title
        view.setTextColor(Color.WHITE)
        view.textSize = 16f
        view.setBackgroundColor(Color.parseColor("#FF000000"))
        view.setPadding(dp(12), dp(6), dp(12), dp(6))
        return view
    }

    private fun hit(view: TextView, rawX: Float, rawY: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val w = view.width
        val h = view.height
        return rawX >= loc[0] && rawX < loc[0] + w && rawY >= loc[1] && rawY < loc[1] + h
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
