package com.example.boardoverlay

import android.content.Context
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

class EngineBridge(private val ctx: Context) {

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    @Volatile private var ready = false
    @Volatile var status: String = "качаю движок"
        private set

    fun ready(): Boolean = ready

    fun start() {
        ready = false
        status = "качаю движок"
        Thread {
            runCatching {
                val file = File(ctx.filesDir, "stockfish")
                if (!file.exists() || file.length() < 500_000L) {
                    copyAsset(file)
                }
                if (!file.exists() || file.length() < 500_000L) {
                    status = "качаю Stockfish"
                    downloadOfficial(file)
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
                status = ""
            }.onFailure {
                ready = false
                status = "нет движка"
            }
        }.start()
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

    private fun copyAsset(file: File) {
        runCatching {
            ctx.assets.open("stockfish").use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
        }
    }

    private fun downloadOfficial(file: File) {
        val url = URL(
            "https://github.com/official-stockfish/Stockfish/releases/download/sf_19/stockfish-android-arm64-universal.tar.gz"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 180_000
            setRequestProperty("User-Agent", "BoardOverlay")
        }
        conn.inputStream.use { raw ->
            GZIPInputStream(raw).use { gzip -> extractBinary(gzip, file) }
        }
        conn.disconnect()
        if (!file.exists() || file.length() < 500_000L) {
            error("stockfish download failed")
        }
    }

    private fun extractBinary(input: InputStream, dest: File) {
        val header = ByteArray(512)
        while (readFully(input, header)) {
            if (header.all { it == 0.toByte() }) return
            val name = cString(header, 0, 100)
            val prefix = cString(header, 345, 155)
            val full = if (prefix.isEmpty()) name else "$prefix/$name"
            val size = octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val isFile = type == '0' || type == '\u0000'
            if (isFile && full.endsWith("stockfish-android-arm64-universal")) {
                FileOutputStream(dest).use { out -> copyExactly(input, out, size) }
                return
            }
            skipExactly(input, padded(size))
        }
    }

    private fun padded(size: Long): Long {
        val rem = size % 512L
        return if (rem == 0L) size else size + (512L - rem)
    }

    private fun cString(buf: ByteArray, off: Int, len: Int): String {
        var end = off
        val stop = off + len
        while (end < stop && buf[end] != 0.toByte()) end++
        return String(buf, off, end - off, Charsets.US_ASCII).trim()
    }

    private fun octal(buf: ByteArray, off: Int, len: Int): Long {
        val text = cString(buf, off, len).trim()
        if (text.isEmpty()) return 0L
        return text.toLong(8)
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var got = 0
        while (got < buf.size) {
            val n = input.read(buf, got, buf.size - got)
            if (n < 0) return got > 0
            got += n
        }
        return true
    }

    private fun copyExactly(input: InputStream, out: OutputStream, size: Long) {
        val buf = ByteArray(8192)
        var left = size
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) error("truncated stockfish")
            out.write(buf, 0, n)
            left -= n
        }
        val pad = padded(size) - size
        skipExactly(input, pad)
    }

    private fun skipExactly(input: InputStream, size: Long) {
        var left = size
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) return
            left -= n
        }
    }

    private fun send(line: String) {
        val w = writer ?: error("no engine")
        w.write(line)
        w.write("\n")
        w.flush()
    }
}
