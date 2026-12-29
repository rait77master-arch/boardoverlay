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
                App.step(ctx, "loadLibrary start")
                ensureLoaded()
                if (loadError != null) {
                    lastError = "loadLibrary: $loadError"
                    App.step(ctx, "loadLibrary fail $loadError")
                    readyFlag = false
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                App.step(ctx, "loadLibrary ok")
                App.step(ctx, "extract_net start")
                val big = try {
                    netFile("nn-1c0000000000.nnue", 50_000_000L)
                } catch (e: Exception) {
                    lastError = "нет сети: " + (e.message ?: e.toString())
                    App.step(ctx, "extract_net fail big ${e.message}")
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                val small = try {
                    netFile("nn-37f18f62d772.nnue", 1_000_000L)
                } catch (e: Exception) {
                    lastError = "нет малой сети: " + (e.message ?: e.toString())
                    App.step(ctx, "extract_net fail small ${e.message}")
                    Log.d(TAG, lastError!!)
                    return@synchronized
                }
                App.step(ctx, "extract_net done big=${big.length()} small=${small.length()}")
                try {
                    App.step(ctx, "nativeInit start")
                    Log.d(TAG, "calling nativeInit")
                    val rc = nativeInit(ctx.filesDir.absolutePath)
                    App.step(ctx, "nativeInit rc=$rc")
                    Log.d(TAG, "nativeInit=$rc")
                    if (!rc) {
                        lastError = "nativeInit=false"
                        readyFlag = false
                        return@synchronized
                    }
                    recent.clear()
                    send("uci")
                    if (!waitFor({ it == "uciok" }, 90_000L)) {
                        lastError = fail("таймаут uciok")
                        return@synchronized
                    }
                    App.step(ctx, "uciok")
                    recent.clear()
                    send("setoption name Hash value 16")
                    send("setoption name Threads value 2")
                    send("setoption name EvalFile value ${big.absolutePath}")
                    noteOptions("evalfile_big_set")
                    send("setoption name EvalFileSmall value ${small.absolutePath}")
                    noteOptions("evalfile_small_set")
                    val t0 = System.currentTimeMillis()
                    send("isready")
                    if (!waitFor({ it == "readyok" }, 60_000L)) {
                        lastError = fail("таймаут readyok")
                        return@synchronized
                    }
                    App.step(ctx, "readyok ${System.currentTimeMillis() - t0}ms")
                    lastError = null
                    readyFlag = true
                    Log.d(TAG, "engine ready")
                } catch (t: Throwable) {
                    lastError = "jni: ${t.javaClass.simpleName}: ${t.message}"
                    readyFlag = false
                    App.step(ctx, lastError!!)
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
            if (!BoardMath.safeFen(fen)) {
                Log.d(TAG, "bestMove skipped: bad fen")
                App.step(ctx, "bestMove skipped: bad fen")
                return null
            }
            App.step(ctx, "bestMove start")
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
                    App.step(ctx, "bestMove rc=null")
                    null
                } else {
                    val mv = line.split(Regex("\\s+")).getOrNull(1)
                    val out = if (mv.isNullOrBlank() || mv == "(none)") null else mv
                    App.step(ctx, "bestMove rc=${out ?: "null"}")
                    out
                }
            } catch (e: Exception) {
                lastError = "jni: ${e.javaClass.simpleName}: ${e.message}"
                readyFlag = false
                App.step(ctx, "bestMove fail ${e.message}")
                null
            }
        }
    }

    fun bestFromMoves(moves: List<String>, depth: Int = 12): String? {
        synchronized(lock) {
            if (!readyFlag) return null
            App.step(ctx, "bestFromMoves n=${moves.size}")
            return try {
                recent.clear()
                if (moves.isEmpty()) {
                    send("position startpos")
                } else {
                    send("position startpos moves " + moves.joinToString(" "))
                }
                send("go depth $depth")
                val line = waitLine({ it.startsWith("bestmove") }, 15_000L)
                if (line == null) {
                    try {
                        send("stop")
                    } catch (_: Exception) {
                    }
                    waitLine({ it.startsWith("bestmove") }, 2_000L)
                    App.step(ctx, "bestFromMoves rc=null")
                    null
                } else {
                    val mv = line.split(Regex("\\s+")).getOrNull(1)
                    val out = if (mv.isNullOrBlank() || mv == "(none)") null else mv
                    App.step(ctx, "bestFromMoves rc=${out ?: "null"}")
                    out
                }
            } catch (e: Exception) {
                lastError = "jni: ${e.javaClass.simpleName}: ${e.message}"
                readyFlag = false
                App.step(ctx, "bestFromMoves fail ${e.message}")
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

    private fun noteOptions(tag: String) {
        val heard = drain(400L)
        val bad = heard.firstOrNull { it.contains("No such option", ignoreCase = true) }
        if (bad != null) {
            App.step(ctx, "$tag No such option: $bad")
            Log.d(TAG, bad)
        } else {
            App.step(ctx, tag)
        }
    }

    private fun drain(timeoutMs: Long): List<String> {
        val out = ArrayList<String>()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val line = nativeRead()?.trim() ?: continue
            if (line.isEmpty()) continue
            Log.d(TAG, "< $line")
            out.add(line)
            remember(line)
        }
        return out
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
        App.step(ctx, text)
        return text
    }

    private external fun nativeInit(logDir: String): Boolean
    private external fun nativeSend(command: String)
    private external fun nativeRead(): String?
    private external fun nativeStop()

    companion object {
        private const val TAG = "BoardOverlay"
        private var loadError: String? = null
        private var loaded = false

        private fun ensureLoaded() {
            if (loaded || loadError != null) return
            try {
                System.loadLibrary("stockfish")
                loaded = true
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
