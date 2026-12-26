package com.example.boardoverlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class FloatingWindow(
    private val ctx: Context,
    private val onScan: () -> Unit
) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var label: TextView? = null
    private var lp: WindowManager.LayoutParams? = null

    fun show() {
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

        val gear = chip("⚙")
        gear.setOnClickListener {
            val intent = Intent(ctx, CalibrationActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }
        }

        layout.addView(text)
        layout.addView(scan)
        layout.addView(gear)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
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
                    } else if (!moved && hit(gear, event.rawX, event.rawY)) {
                        gear.performClick()
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(layout, params) }
    }

    fun update(s: String) {
        val view = label ?: return
        view.post { view.text = s }
    }

    fun remove() {
        val view = root ?: return
        runCatching { wm.removeView(view) }
        root = null
        label = null
        lp = null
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
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val w = view.width
        val h = view.height
        return rawX >= loc[0] && rawX < loc[0] + w && rawY >= loc[1] && rawY < loc[1] + h
    }

    private fun dp(v: Int): Int {
        return (v * ctx.resources.displayMetrics.density).toInt()
    }
}
