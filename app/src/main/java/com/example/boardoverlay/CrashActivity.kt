package com.example.boardoverlay

import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class CrashActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        root.setPadding(24, 24, 24, 24)
        val text = TextView(this)
        text.setTextColor(Color.WHITE)
        text.textSize = 14f
        text.text = App.dump(this).ifBlank { "пусто" }
        val ok = Button(this)
        ok.text = "OK"
        ok.setOnClickListener {
            App.clearDump(this)
            finish()
        }
        root.addView(text)
        root.addView(ok)
        setContentView(root)
    }
}
