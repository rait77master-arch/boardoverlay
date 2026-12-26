package com.example.boardoverlay

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque

class EngineBridge(private val ctx: Context) {

    private val recent = ArrayDeque<String>()
    private val lock = Any()

    @Volatile
    private var readyFlag = false

    @Volatile
    var lastError: String? = null

    fun ready(): Boolean = readyFlag

    fun start() {
        Thread {
            synchronized(lock) {
                readyFlag = false
                lastError = "запуск"
                if (loadError != null) {
                    lastError = "loadLibrary: $loadError"
                    readyFlag = false
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                val big = try {
                    netFile("nn-1c0000000000.nnue", 50_000_000L)
                } catch (e: Exception) {
                    lastError = "нет сети: " + (e.message ?: e.toString())
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                val small = try {
                    netFile("nn-37f18f62d772.nnue", 1_000_000L)
                } catch (e: Exception) {
                    lastError = "нет малой сети: " + (e.message ?: e.toString())
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                try {
                    Log.d(TAG, "calling nativeInit")
                    val rc = nativeInit()
                    Log.d(TAG, "nativeInit=$rc")
                    if (!rc) {
                        lastError = "nativeInit=false"
                        readyFlag = false
                        Log.d(TAG, lastError!!)
                        return@synchronized
                    }
                    recent.clear()
                    send("uci")
                    if (!waitFor({ it == "uciok" }, 5_000L)) {
                        lastError = fail("таймаут uciok")
                        return@synchronized
                    }
                    recent.clear()
                    send("setoption name EvalFile value ${big.absolutePath}")
                    send("setoption name EvalFileSmall value ${small.absolutePath}")
                    send("setoption name Threads value 2")
                    send("setoption name Hash value 16")
                    send("isready")
                    if (!waitFor({ it == "readyok" }, 30_000L)) {
                        lastError = fail("таймаут readyok")
                        return@synchronized
                    }
                    lastError = null
                    readyFlag = true
                    Log.d(TAG, "engine ready")
                } catch (t: Throwable) {
                    lastError = "jni: ${t.javaClass.simpleName}: ${t.message}"
                    readyFlag = false
                    Log.d(TAG, lastError!!)
                }
            }
        }.apply {
            isDaemon = true
            name = "engine-start"
            start()
        }
    }

    fun bestMove(fen: String, depth: Int = 12): String? {
        synchronized(lock) {
            if (!readyFlag) return null
            return try {
                recent.clear()
                send("position fen $fen")
                send("go depth $depth")
                val line = waitLine({ it.startsWith("bestmove") }, 15_000L)
                if (line == null) {
                    try {
                        send("stop")
                    } catch (_: Exception) {
                    }
                    waitLine({ it.startsWith("bestmove") }, 2_000L)
                    null
                } else {
                    val mv = line.split(Regex("\\s+")).getOrNull(1)
                    if (mv.isNullOrBlank() || mv == "(none)") null else mv
                }
            } catch (e: Exception) {
                lastError = "jni: ${e.javaClass.simpleName}: ${e.message}"
                readyFlag = false
                null
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            readyFlag = false
            try {
                nativeSend("quit")
            } catch (_: Exception) {
            }
            try {
                nativeStop()
            } catch (_: Exception) {
            }
        }
    }

    private fun netFile(name: String, minBytes: Long): File {
        val dir = File(ctx.filesDir, "nnue")
        if (!dir.exists() && !dir.mkdirs()) {
            error("не создать каталог nnue")
        }
        val out = File(dir, name)
        if (out.exists() && out.length() >= minBytes) {
            return out
        }
        ctx.assets.open(name).use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        }
        if (out.length() < minBytes) {
            error(name + " короткий")
        }
        return out
    }

    private fun send(cmd: String) {
        Log.d(TAG, "> $cmd")
        nativeSend(cmd)
    }

    private fun remember(line: String) {
        if (line.isEmpty()) return
        recent.addLast(line)
        while (recent.size > 6) {
            recent.removeFirst()
        }
    }

    private fun waitFor(pred: (String) -> Boolean, timeoutMs: Long): Boolean {
        return waitLine(pred, timeoutMs) != null
    }

    private fun waitLine(pred: (String) -> Boolean, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (System.currentTimeMillis() >= deadline) return null
            val line = nativeRead()?.trim()
            if (line == null) continue
            if (line.isEmpty()) continue
            Log.d(TAG, "< $line")
            if (pred(line)) return line
            remember(line)
        }
    }

    private fun fail(reason: String): String {
        val text = buildString {
            append(reason)
            if (recent.isNotEmpty()) {
                append(": ")
                append(recent.joinToString(" | "))
            }
        }
        return text
    }

    private external fun nativeInit(): Boolean
    private external fun nativeSend(command: String)
    private external fun nativeRead(): String?
    private external fun nativeStop()

    companion object {
        private const val TAG = "BoardOverlay"
        private var loadError: String? = null

        init {
            try {
                System.loadLibrary("stockfish")
            } catch (e: UnsatisfiedLinkError) {
                loadError = e.message
                Log.d(TAG, "loadLibrary: $loadError")
            } catch (e: Throwable) {
                loadError = "${e.javaClass.simpleName}: ${e.message}"
                Log.d(TAG, "loadLibrary: $loadError")
            }
        }
    }
}
