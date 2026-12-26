package com.example.boardoverlay

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class EngineBridge(private val ctx: Context) {

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    @Volatile private var ready = false
    @Volatile var status: String = "старт движка"
        private set

    fun ready(): Boolean = ready

    fun start() {
        ready = false
        status = "старт движка"
        Thread {
            runCatching {
                val bin = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")
                if (!bin.exists() || bin.length() < 100_000L) {
                    error("нет libstockfish.so")
                }
                status = "запуск"
                val proc = ProcessBuilder(bin.absolutePath)
                    .redirectErrorStream(true)
                    .directory(bin.parentFile)
                    .start()
                process = proc
                writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
                reader = BufferedReader(InputStreamReader(proc.inputStream))
                send("uci")
                waitFor("uciok", 12_000)
                send("setoption name Threads value 1")
                send("setoption name Hash value 16")
                send("isready")
                waitFor("readyok", 20_000)
                ready = true
                status = ""
            }.onFailure { e ->
                ready = false
                val msg = e.message ?: e.javaClass.simpleName
                status = "нет движка: ${msg.take(36)}"
            }
        }.start()
    }

    fun bestMove(fen: String, depth: Int = 12): String? = synchronized(this) {
        if (!ready) return null
        return runCatching {
            send("position fen $fen")
            send("go depth $depth")
            val r = reader ?: return@runCatching null
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline) {
                val line = r.readLine() ?: run {
                    ready = false
                    return@runCatching null
                }
                val trimmed = line.trim()
                if (trimmed.startsWith("bestmove")) {
                    val parts = trimmed.split(Regex("\\s+"))
                    return@runCatching if (parts.size >= 2) parts[1] else null
                }
            }
            null
        }.getOrElse {
            ready = false
            null
        }
    }

    fun stop() {
        runCatching { send("quit") }
        runCatching { process?.destroy() }
        runCatching { writer?.close() }
        runCatching { reader?.close() }
        process = null
        writer = null
        reader = null
        ready = false
    }

    private fun waitFor(token: String, timeoutMs: Long) {
        val r = reader ?: error("no reader")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!r.ready()) {
                Thread.sleep(30)
                if (process?.isAlive != true) error("process died")
                continue
            }
            val line = r.readLine() ?: error("engine closed")
            if (line.trim().startsWith(token)) return
        }
        error("timeout $token")
    }

    private fun send(line: String) {
        val w = writer ?: error("no engine")
        w.write(line)
        w.write("\n")
        w.flush()
    }
}
