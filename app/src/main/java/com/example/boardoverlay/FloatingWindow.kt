package com.example.boardoverlay

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class FloatingWindow(
    private val ctx: Context,
    private val onScan: () -> Unit = {},
    private val onOpponent: ((String) -> Unit)? = null,
    private val onReset: (() -> Unit)? = null,
    private val onSide: (() -> Unit)? = null,
    private val onMode: (() -> Unit)? = null
) {

    class Arrow(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var label: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var arrowView: ArrowView? = null
    private var arrowLp: WindowManager.LayoutParams? = null
    private var input: EditText? = null
    private var menu = false

    fun show() {
        if (onOpponent != null) {
            showManual()
            return
        }
        val arrow = ArrowView(ctx)
        val arrowWindow = makeArrowParams()
        arrowView = arrow
        arrowLp = arrowWindow
        runCatching { wm.addView(arrow, arrowWindow) }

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

    fun update(s: String, arrow: Arrow? = null) {
        val view = label ?: return
        view.post {
            view.text = s
            val drawn = arrowView ?: return@post
            val params = arrowLp
            if (arrow == null) {
                drawn.show = false
                if (params != null) params.alpha = 0f
            } else {
                drawn.x1 = arrow.x1
                drawn.y1 = arrow.y1
                drawn.x2 = arrow.x2
                drawn.y2 = arrow.y2
                drawn.show = true
                if (params != null) params.alpha = 0.75f
            }
            drawn.invalidate()
            if (params != null) {
                runCatching { wm.updateViewLayout(drawn, params) }
            }
        }
    }

    fun remove() {
        val view = root ?: return
        runCatching { wm.removeView(view) }
        val arrow = arrowView
        if (arrow != null) {
            runCatching { wm.removeView(arrow) }
        }
        root = null
        label = null
        lp = null
        arrowView = null
        arrowLp = null
    }

    private fun sideLabel(): String {
        val white = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
            .getBoolean("playWhite", true)
        return if (white) "Белые" else "Чёрные"
    }

    private fun makeArrowParams(): WindowManager.LayoutParams {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val params = WindowManager.LayoutParams(
            metrics.widthPixels,
            metrics.heightPixels,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 0
        params.y = 0
        // Ниже порога Android 12, иначе окно съедает нажатия по доске.
        params.alpha = 0f
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return params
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

    private class ArrowView(ctx: Context) : View(ctx) {
        var x1 = 0f
        var y1 = 0f
        var x2 = 0f
        var y2 = 0f
        var show = false

        init {
            isClickable = false
            isFocusable = false
            setOnTouchListener { _, _ -> false }
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F5C518")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F5C518")
            style = Paint.Style.FILL
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            if (!show) return
            val widthPx = 6f * resources.displayMetrics.density
            line.strokeWidth = widthPx
            canvas.drawLine(x1, y1, x2, y2, line)
            val ang = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
            val len = 18f * resources.displayMetrics.density
            path.reset()
            path.moveTo(x2, y2)
            path.lineTo(
                (x2 + cos(ang + 2.6) * len).toFloat(),
                (y2 + sin(ang + 2.6) * len).toFloat()
            )
            path.lineTo(
                (x2 + cos(ang - 2.6) * len).toFloat(),
                (y2 + sin(ang - 2.6) * len).toFloat()
            )
            path.close()
            canvas.drawPath(path, head)
        }
    }
}
