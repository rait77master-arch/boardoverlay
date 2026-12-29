package com.example.boardoverlay

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private var started = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val service = Intent(this, OverlayService::class.java)
            service.putExtra("code", result.resultCode)
            service.putExtra("data", data)
            startForegroundService(service)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.step(this, "MainActivity.onCreate")
        AppUpdater.check(this)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!Settings.canDrawOverlays(this) || started) {
            return
        }
        started = true
        if (intent.getStringExtra("mode") == "scan") {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            captureLauncher.launch(manager.createScreenCaptureIntent())
            return
        }
        val service = Intent(this, OverlayService::class.java)
        service.putExtra("manual", true)
        startForegroundService(service)
        finish()
    }
}
