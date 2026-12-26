package com.example.boardoverlay

import android.graphics.Bitmap

object FrameHolder {
    @Volatile
    var last: Bitmap? = null
}
