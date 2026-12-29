package com.example.boardoverlay

import android.app.Application
import android.os.Process
import java.io.File
import java.io.FileOutputStream

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        step(this, "App.onCreate")
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val text = "JAVA: " + error.stackTraceToString().take(4000)
                FileOutputStream(File(filesDir, "crash.txt"), true).use { out ->
                    out.write(text.toByteArray())
                    out.write('\n'.code)
                    out.flush()
                }
                step(this, "uncaught ${thread.name}")
            } catch (_: Exception) {
            }
            Process.killProcess(Process.myPid())
        }
    }

    companion object {
        fun step(ctx: Application, line: String) {
            write(ctx.filesDir, line)
        }

        fun step(ctx: android.content.Context, line: String) {
            write(ctx.filesDir, line)
        }

        private fun write(dir: File, line: String) {
            try {
                FileOutputStream(File(dir, "steps.txt"), true).use { out ->
                    out.write("${System.currentTimeMillis()} $line\n".toByteArray())
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }

        fun dump(ctx: android.content.Context): String {
            val sb = StringBuilder()
            for (name in listOf("crash.txt", "native_steps.txt", "steps.txt")) {
                val file = File(ctx.filesDir, name)
                if (!file.exists() || file.length() == 0L) continue
                val lines = file.readLines()
                sb.append("=== ").append(name).append(" ===\n")
                sb.append(lines.takeLast(20).joinToString("\n"))
                sb.append("\n\n")
            }
            return sb.toString()
        }

        fun hasDump(ctx: android.content.Context): Boolean {
            val crash = File(ctx.filesDir, "crash.txt")
            if (crash.exists() && crash.length() > 0L) return true
            val native = File(ctx.filesDir, "native_steps.txt")
            if (!native.exists() || native.length() == 0L) return false
            return runCatching { native.readText().contains("SIGNAL") }.getOrDefault(false)
        }

        fun clearDump(ctx: android.content.Context) {
            listOf("crash.txt", "native_steps.txt", "steps.txt").forEach { name ->
                File(ctx.filesDir, name).delete()
            }
        }
    }
}
