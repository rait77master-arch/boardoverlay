package com.example.boardoverlay

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    private const val VERSION_URL =
        "https://github.com/rait77master-arch/boardoverlay/releases/download/debug/version.txt"
    private const val APK_URL =
        "https://github.com/rait77master-arch/boardoverlay/releases/download/debug/app-debug.apk"

    @Volatile
    private var started = false

    fun check(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        Thread {
            try {
                run(app)
            } catch (e: Exception) {
                Log.e("BoardOverlay", "update " + (e.message ?: e.toString()))
            }
        }.apply {
            isDaemon = true
            name = "silent-update"
            start()
        }
    }

    private fun run(app: Context) {
        val remote = open(VERSION_URL).inputStream.use { it.readBytes() }
            .toString(Charsets.UTF_8)
            .trim()
            .toIntOrNull() ?: return
        if (remote <= BuildConfig.VERSION_CODE) return
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + app.packageName)
            )
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(settings)
            return
        }
        val apk = File(app.cacheDir, "update.apk")
        open(APK_URL).inputStream.use { input ->
            FileOutputStream(apk).use { output -> input.copyTo(output) }
        }
        if (apk.length() < 1_000_000L) return
        install(app, apk)
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 180_000
        conn.setRequestProperty("User-Agent", "BoardOverlay")
        conn.setRequestProperty("Accept", "application/octet-stream")
        conn.connect()
        if (conn.responseCode !in 200..299) {
            error("http " + conn.responseCode)
        }
        return conn
    }

    private fun install(app: Context, apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            apk.inputStream().use { input ->
                session.openWrite("base", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val callback = Intent(app, UpdateReceiver::class.java)
            callback.setPackage(app.packageName)
            val flags = if (Build.VERSION.SDK_INT >= 31) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pending = PendingIntent.getBroadcast(app, sessionId, callback, flags)
            session.commit(pending.intentSender)
        } finally {
            session.close()
        }
    }
}
