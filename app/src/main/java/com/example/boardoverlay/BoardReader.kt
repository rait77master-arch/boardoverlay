package com.example.boardoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlin.math.roundToInt

class BoardReader(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
    private val templates: List<Pair<String, Bitmap>> = loadTemplates()
    private val pixA = IntArray(32 * 32)
    private val pixB = IntArray(32 * 32)

    fun calibrated(): Boolean {
        return prefs.getFloat("sq", 0f) > 0f
    }

    fun hasTemplates(): Boolean {
        return templates.isNotEmpty()
    }

    fun read(bmp: Bitmap): String? {
        if (!calibrated() || !hasTemplates()) {
            return null
        }
        if (bmp.isRecycled) {
            return null
        }
        val left = prefs.getFloat("left", 0f)
        val top = prefs.getFloat("top", 0f)
        val sq = prefs.getFloat("sq", 0f)
        if (sq <= 0f) {
            return null
        }
        if (bmp.width < sq * 8f || bmp.height < sq * 8f) {
            return null
        }
        val side = sq.roundToInt()
        if (side <= 0) {
            return null
        }
        val grid = Array(8) { CharArray(8) { ' ' } }
        for (rank in 0 until 8) {
            for (file in 0 until 8) {
                val x = (left + file * sq).roundToInt()
                val y = (top + rank * sq).roundToInt()
                val cell = crop(bmp, x, y, side) ?: continue
                val sized = if (cell.width == 32 && cell.height == 32) {
                    cell
                } else {
                    Bitmap.createScaledBitmap(cell, 32, 32, true)
                }
                val piece = match(sized)
                if (sized !== cell && sized !== bmp) {
                    sized.recycle()
                }
                if (cell !== bmp) {
                    cell.recycle()
                }
                if (piece != null) {
                    grid[rank][file] = piece
                }
            }
        }
        return buildFen(grid)
    }

    private fun loadTemplates(): List<Pair<String, Bitmap>> {
        val names = arrayOf(
            "wK", "wQ", "wR", "wB", "wN", "wP",
            "bK", "bQ", "bR", "bB", "bN", "bP"
        )
        val out = ArrayList<Pair<String, Bitmap>>(names.size)
        val opts = BitmapFactory.Options()
        opts.inScaled = false
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        for (name in names) {
            val decoded = runCatching {
                ctx.assets.open("pieces/$name.png").use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }.getOrNull() ?: continue
            val scaled = if (decoded.width == 32 && decoded.height == 32) {
                decoded
            } else {
                val s = Bitmap.createScaledBitmap(decoded, 32, 32, true)
                if (s !== decoded) {
                    decoded.recycle()
                }
                s
            }
            out.add(name to scaled)
        }
        return out
    }

    private fun crop(bmp: Bitmap, x: Int, y: Int, size: Int): Bitmap? {
        var cx = x
        var cy = y
        var cw = size
        var ch = size
        if (cx < 0) {
            cw += cx
            cx = 0
        }
        if (cy < 0) {
            ch += cy
            cy = 0
        }
        if (cx >= bmp.width || cy >= bmp.height) {
            return null
        }
        if (cx + cw > bmp.width) {
            cw = bmp.width - cx
        }
        if (cy + ch > bmp.height) {
            ch = bmp.height - cy
        }
        if (cw <= 0 || ch <= 0) {
            return null
        }
        return Bitmap.createBitmap(bmp, cx, cy, cw, ch)
    }

    private fun match(cell: Bitmap): Char? {
        if (cell.width != 32 || cell.height != 32) {
            return null
        }
        cell.getPixels(pixA, 0, 32, 0, 0, 32, 32)
        var best = Double.MAX_VALUE
        var bestName: String? = null
        for ((name, tmpl) in templates) {
            if (tmpl.isRecycled || tmpl.width != 32 || tmpl.height != 32) {
                continue
            }
            tmpl.getPixels(pixB, 0, 32, 0, 0, 32, 32)
            var sum = 0L
            for (i in 0 until 32 * 32) {
                val ca = pixA[i]
                val cb = pixB[i]
                sum += abs(((ca shr 16) and 0xFF) - ((cb shr 16) and 0xFF))
                sum += abs(((ca shr 8) and 0xFF) - ((cb shr 8) and 0xFF))
                sum += abs((ca and 0xFF) - (cb and 0xFF))
            }
            val score = sum.toDouble() / (32.0 * 32.0 * 3.0)
            if (score < best) {
                best = score
                bestName = name
            }
        }
        val name = bestName ?: return null
        if (best >= 28.0) {
            return null
        }
        return fenChar(name)
    }

    private fun fenChar(name: String): Char {
        return when (name) {
            "wK" -> 'K'
            "wQ" -> 'Q'
            "wR" -> 'R'
            "wB" -> 'B'
            "wN" -> 'N'
            "wP" -> 'P'
            "bK" -> 'k'
            "bQ" -> 'q'
            "bR" -> 'r'
            "bB" -> 'b'
            "bN" -> 'n'
            "bP" -> 'p'
            else -> ' '
        }
    }

    private fun buildFen(grid: Array<CharArray>): String {
        val body = StringBuilder()
        for (rank in 0 until 8) {
            if (rank > 0) {
                body.append('/')
            }
            var empty = 0
            for (file in 0 until 8) {
                val c = grid[rank][file]
                if (c == ' ') {
                    empty++
                } else {
                    if (empty > 0) {
                        body.append(empty)
                        empty = 0
                    }
                    body.append(c)
                }
            }
            if (empty > 0) {
                body.append(empty)
            }
        }
        body.append(" w - - 0 1")
        return body.toString()
    }
}
