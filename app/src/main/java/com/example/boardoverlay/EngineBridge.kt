package com.example.boardoverlay

import android.content.Context
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.ArrayDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class EngineBridge(private val ctx: Context) {

    private val lines = LinkedBlockingQueue<String>()
    private val recent = ArrayDeque<String>()
    private val lock = Any()

    private var process: Process? = null
    private var writer: OutputStreamWriter? = null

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
                destroyProcess()
                val path = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")
                if (!path.exists()) {
                    lastError = "нет libstockfish.so"
                    return@synchronized
                }
                try {
                    val proc = ProcessBuilder(path.absolutePath)
                        .redirectErrorStream(true)
                        .directory(path.parentFile)
                        .start()
                    process = proc
                    writer = OutputStreamWriter(proc.outputStream, Charsets.UTF_8)
                    lines.clear()
                    recent.clear()
                    Thread {
                        try {
                            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                                while (true) {
                                    val line = reader.readLine() ?: break
                                    lines.offer(line)
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }.apply {
                        isDaemon = true
                        name = "stockfish-stdout"
                        start()
                    }
                    send("uci")
                    if (!waitFor({ it == "uciok" }, 12_000L)) {
                        lastError = failure("таймаут uciok")
                        destroyProcess()
                        return@synchronized
                    }
                    send("setoption name Threads value 2")
                    send("setoption name Hash value 16")
                    send("isready")
                    if (!waitFor({ it == "readyok" }, 12_000L)) {
                        lastError = failure("таймаут readyok")
                        destroyProcess()
                        return@synchronized
                    }
                    lastError = null
                    readyFlag = true
                } catch (e: Exception) {
                    lastError = failure(e.message ?: e.toString())
                    readyFlag = false
                    destroyProcess()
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
            if (!readyFlag || process == null) return null
            return try {
                lines.clear()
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
                lastError = failure(e.message ?: e.toString())
                readyFlag = false
                null
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            readyFlag = false
            try {
                send("quit")
            } catch (_: Exception) {
            }
            destroyProcess()
        }
    }

    private fun send(cmd: String) {
        val w = writer ?: return
        w.write(cmd)
        w.write("\n")
        w.flush()
    }

    private fun remember(line: String) {
        if (line.isEmpty()) return
        recent.addLast(line)
        while (recent.size > 4) {
            recent.removeFirst()
        }
    }

    private fun waitFor(pred: (String) -> Boolean, timeoutMs: Long): Boolean {
        return waitLine(pred, timeoutMs) != null
    }

    private fun waitLine(pred: (String) -> Boolean, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (process?.isAlive == false && lines.isEmpty()) {
                error(failure("движок завершился"))
            }
            val left = deadline - System.currentTimeMillis()
            if (left <= 0L) return null
            val line = lines.poll(left.coerceAtMost(200L), TimeUnit.MILLISECONDS) ?: continue
            val trimmed = line.trim()
            if (pred(trimmed)) return trimmed
            remember(trimmed)
        }
    }

    private fun failure(reason: String): String {
        val heard = ArrayList<String>()
        heard.addAll(recent)
        val until = System.currentTimeMillis() + 400L
        while (System.currentTimeMillis() < until && heard.size < 6) {
            val line = lines.poll(80L, TimeUnit.MILLISECONDS) ?: continue
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                heard.add(trimmed)
            }
        }
        val code = runCatching { process?.exitValue() }.getOrNull()
        val text = buildString {
            append(reason)
            if (heard.isNotEmpty()) {
                append(": ")
                append(heard.joinToString(" | "))
            }
            if (code != null) {
                append(" (exit ")
                append(code)
                append(')')
            }
        }
        return if (text.length <= 180) text else text.take(177) + "..."
    }

    private fun destroyProcess() {
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        process = null
        writer = null
        lines.clear()
    }
}
