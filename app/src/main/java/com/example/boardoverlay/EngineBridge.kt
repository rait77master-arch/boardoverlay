package com.example.boardoverlay

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class EngineBridge(private val ctx: Context) {

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    private var ready = false

    fun start() {
        ready = false
        runCatching {
            val file = File(ctx.filesDir, "stockfish")
            if (!file.exists() || file.length() == 0L) {
                ctx.assets.open("stockfish").use { input ->
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            file.setExecutable(true)
            val proc = ProcessBuilder(file.absolutePath)
                .redirectErrorStream(true)
                .directory(ctx.filesDir)
                .start()
            process = proc
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
            reader = BufferedReader(InputStreamReader(proc.inputStream))
            send("uci")
            send("setoption name Threads value 2")
            send("setoption name Hash value 64")
            send("isready")
            ready = true
        }.onFailure {
            ready = false
        }
    }

    fun bestMove(fen: String, depth: Int = 12): String? = synchronized(this) {
        if (!ready) {
            return null
        }
        runCatching {
            send("position fen $fen")
            send("go depth $depth")
            val r = reader ?: return@runCatching null
            var move: String? = null
            while (true) {
                val line = r.readLine()
                if (line == null) {
                    ready = false
                    break
                }
                val trimmed = line.trim()
                if (trimmed.startsWith("bestmove")) {
                    val parts = trimmed.split(Regex("\\s+"))
                    move = if (parts.size >= 2) parts[1] else null
                    break
                }
            }
            move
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

    private fun send(line: String) {
        val w = writer ?: error("no engine")
        w.write(line)
        w.write("\n")
        w.flush()
    }
}
