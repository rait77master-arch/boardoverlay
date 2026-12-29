package com.example.boardoverlay

import android.graphics.Bitmap
import android.os.Bundle
import android.view.MotionEvent
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.min

class CalibrationActivity : AppCompatActivity() {

    private var tap = 0
    private var x1 = 0f
    private var y1 = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val src = FrameHolder.last
        if (src == null || src.isRecycled) {
            finish()
            return
        }
        val bmp = src.copy(Bitmap.Config.ARGB_8888, false)
        if (bmp == null) {
            finish()
            return
        }
        val image = ImageView(this)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        image.setImageBitmap(bmp)
        setContentView(image)
        image.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                onBoardTap(v.width, v.height, bmp, event.x, event.y)
            }
            true
        }
    }

    private fun onBoardTap(viewW: Int, viewH: Int, bmp: Bitmap, x: Float, y: Float) {
        val bmpW = bmp.width.toFloat()
        val bmpH = bmp.height.toFloat()
        if (viewW <= 0 || viewH <= 0 || bmpW <= 0f || bmpH <= 0f) {
            return
        }
        val scale = min(viewW / bmpW, viewH / bmpH)
        if (scale <= 0f) {
            return
        }
        val offX = (viewW - bmpW * scale) / 2f
        val offY = (viewH - bmpH * scale) / 2f
        val bx = (x - offX) / scale
        val by = (y - offY) / scale
        if (bx < 0f || by < 0f || bx > bmpW || by > bmpH) {
            return
        }
        if (tap == 0) {
            x1 = bx
            y1 = by
            tap = 1
            return
        }
        if (bx <= x1 || by <= y1) {
            return
        }
        val sq = (abs(bx - x1) + abs(by - y1)) / 16f
        if (sq < 8f) {
            return
        }
        getSharedPreferences("cal", MODE_PRIVATE)
            .edit()
            .putFloat("left", x1)
            .putFloat("top", y1)
            .putFloat("sq", sq)
            .apply()
        finish()
    }
}
