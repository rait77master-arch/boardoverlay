package com.example.boardoverlay

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
                val big = try {
                    netFile("nn-1c0000000000.nnue", 50_000_000L)
                } catch (e: Exception) {
                    lastError = "нет сети: " + (e.message ?: e.toString())
                    return@synchronized
                }
                val small = try {
                    netFile("nn-37f18f62d772.nnue", 1_000_000L)
                } catch (e: Exception) {
                    lastError = "нет малой сети: " + (e.message ?: e.toString())
                    return@synchronized
                }
                val bin = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")
                val path = bin.absolutePath
                val exists = bin.exists()
                val length = if (exists) bin.length() else 0L
                val executable = exists && bin.canExecute()
                val probe = if (exists) readElf(bin) else null
                val eType = probe?.eType ?: -1
                val eEntry = probe?.eEntry ?: 0L
                val interp = probe?.interp
                Log.d(
                    "BoardOverlay",
                    "path=$path exists=$exists length=$length canExecute=$executable e_type=$eType e_entry=0x${eEntry.toString(16)} interp=${interp ?: "none"}"
                )
                if (!exists) {
                    lastError = "not extracted: $path"
                    readyFlag = false
                    return@synchronized
                }
                if (!executable) {
                    lastError = "not executable: $path"
                    readyFlag = false
                    return@synchronized
                }
                if (interp.isNullOrEmpty()) {
                    lastError = "no PT_INTERP"
                    readyFlag = false
                    return@synchronized
                }
                val elf = probe?.problem
                if (elf != null) {
                    lastError = elf
                    readyFlag = false
                    return@synchronized
                }
                try {
                    val proc = ProcessBuilder(path)
                        .redirectErrorStream(true)
                        .directory(bin.parentFile)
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
                    if (!waitFor({ it == "uciok" }, 5_000L)) {
                        lastError = failure("таймаут uciok")
                        destroyProcess()
                        return@synchronized
                    }
                    recent.clear()
                    lines.clear()
                    send("setoption name EvalFile value ${big.absolutePath}")
                    send("setoption name EvalFileSmall value ${small.absolutePath}")
                    send("setoption name Threads value 2")
                    send("setoption name Hash value 16")
                    send("isready")
                    if (!waitFor({ it == "readyok" }, 5_000L)) {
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

    private class ElfProbe(
        val eType: Int,
        val eEntry: Long,
        val interp: String?,
        val problem: String?
    )

    private fun readElf(file: File): ElfProbe {
        return try {
            val raw = file.readBytes()
            if (raw.size < 64 ||
                raw[0] != 0x7f.toByte() ||
                raw[1] != 'E'.code.toByte() ||
                raw[2] != 'L'.code.toByte() ||
                raw[3] != 'F'.code.toByte()
            ) {
                return ElfProbe(-1, 0L, null, "bad magic")
            }
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val eType = buf.getShort(16).toInt() and 0xFFFF
            val eMachine = buf.getShort(18).toInt() and 0xFFFF
            val eEntry = buf.getLong(24)
            val phoff = buf.getLong(32)
            val phentsize = buf.getShort(54).toInt() and 0xFFFF
            val phnum = buf.getShort(56).toInt() and 0xFFFF
            var interp: String? = null
            if (phentsize > 0 && phoff >= 0L) {
                for (i in 0 until phnum) {
                    val off = phoff + i.toLong() * phentsize
                    if (off < 0L || off + 40 > raw.size) break
                    val at = off.toInt()
                    val pType = buf.getInt(at)
                    if (pType != 3) continue
                    val pOffset = buf.getLong(at + 8)
                    val pFilesz = buf.getLong(at + 32)
                    if (pOffset < 0L || pFilesz <= 0L || pOffset + pFilesz > raw.size) break
                    val start = pOffset.toInt()
                    val end = (pOffset + pFilesz).toInt()
                    val bytes = raw.copyOfRange(start, end)
                    val zero = bytes.indexOf(0)
                    val slice = if (zero >= 0) bytes.copyOf(zero) else bytes
                    interp = slice.toString(Charsets.UTF_8)
                    break
                }
            }
            val problem = when {
                eType != 2 && eType != 3 -> "bad e_type: $eType"
                eMachine != 183 -> "wrong ABI: " + eMachine.toString(16)
                eEntry == 0L -> "shared library (entry=0), нужен PIE executable"
                else -> null
            }
            ElfProbe(eType, eEntry, interp, problem)
        } catch (e: Exception) {
            ElfProbe(-1, 0L, null, e.message ?: "elf")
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
        val w = writer ?: return
        w.write(cmd)
        w.write("\n")
        w.flush()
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
        var deadSince = -1L
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0L) return null
            val line = lines.poll(left.coerceAtMost(200L), TimeUnit.MILLISECONDS)
            if (line != null) {
                deadSince = -1L
                val trimmed = line.trim()
                if (pred(trimmed)) return trimmed
                remember(trimmed)
                continue
            }
            val proc = process
            val alive = proc != null && proc.isAlive
            if (!alive) {
                if (deadSince < 0L) deadSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - deadSince > 700L) {
                    error("движок завершился")
                }
            }
        }
    }

    private fun failure(reason: String): String {
        val heard = ArrayList<String>()
        heard.addAll(recent)
        val until = System.currentTimeMillis() + 500L
        while (System.currentTimeMillis() < until && heard.size < 12) {
            val line = lines.poll(80L, TimeUnit.MILLISECONDS) ?: continue
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) heard.add(trimmed)
        }
        val code = runCatching {
            val proc = process
            if (proc != null && !proc.isAlive) proc.exitValue() else null
        }.getOrNull()
        val dump = heard.joinToString("\n")
        if (code != null && code != 0) {
            return "exit=$code: " + dump.take(200)
        }
        val interesting = heard.filter {
            it.contains("ERROR", ignoreCase = true) ||
                it.contains("Failed", ignoreCase = true) ||
                it.contains("CANNOT", ignoreCase = true) ||
                it.startsWith("info string")
        }
        val show = if (interesting.isNotEmpty()) interesting.takeLast(3) else heard.takeLast(2)
        val text = buildString {
            append(reason)
            if (show.isNotEmpty()) {
                append(": ")
                append(show.joinToString(" | "))
            }
        }
        return if (text.length <= 240) text else text.take(237) + "..."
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
