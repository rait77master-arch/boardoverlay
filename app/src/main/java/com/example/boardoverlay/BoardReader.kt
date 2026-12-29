package com.example.boardoverlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlin.math.roundToInt

class BoardReader(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("cal", Context.MODE_PRIVATE)
    private val templates: List<Pair<String, IntArray>> = loadTemplates()
    private val cellPx = IntArray(32 * 32)

    fun calibrated(): Boolean {
        return prefs.getFloat("sq", 0f) > 0f
    }

    fun hasTemplates(): Boolean {
        return templates.isNotEmpty()
    }

    fun autoCalibrate(bmp: Bitmap): String {
        if (bmp.isRecycled || bmp.width < 80 || bmp.height < 80) {
            return "нет кадра"
        }
        val targetW = 400
        val scale = targetW.toFloat() / bmp.width.toFloat()
        val sw = targetW
        val sh = (bmp.height * scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val smallPx = IntArray(sw * sh)
        small.getPixels(smallPx, 0, sw, 0, 0, sw, sh)
        if (small !== bmp) {
            small.recycle()
        }
        val coarse = search(smallPx, sw, sh, (sw * 0.05f).toInt().coerceAtLeast(12), (sw * 0.18f).toInt(), 2, 3)
            ?: return "не вижу доску"
        val baseLeft = (coarse.x / scale).roundToInt()
        val baseTop = (coarse.y / scale).roundToInt()
        val baseSq = (coarse.sq / scale).roundToInt().coerceAtLeast(8)
        val pad = 24
        val rl = (baseLeft - pad).coerceAtLeast(0)
        val rt = (baseTop - pad).coerceAtLeast(0)
        val rw = (baseSq * 8 + pad * 2).coerceAtMost(bmp.width - rl)
        val rh = (baseSq * 8 + pad * 2).coerceAtMost(bmp.height - rt)
        val coarseBox = Box(baseLeft.toFloat(), baseTop.toFloat(), baseSq.toFloat())
        if (rw < baseSq * 8 || rh < baseSq * 8) {
            save(coarseBox.left, coarseBox.top, coarseBox.sq)
            return "доска найдена"
        }
        val region = IntArray(rw * rh)
        bmp.getPixels(region, 0, rw, rl, rt, rw, rh)
        val fine = search(
            region,
            rw,
            rh,
            (baseSq - 8).coerceAtLeast(8),
            baseSq + 8,
            2,
            2,
            (baseLeft - rl - 12).coerceAtLeast(0),
            (baseTop - rt - 12).coerceAtLeast(0),
            (baseLeft - rl + 12).coerceAtMost(rw - 8),
            (baseTop - rt + 12).coerceAtMost(rh - 8)
        )
        val fineBox = if (fine != null && fine.sq >= 8) {
            Box((rl + fine.x).toFloat(), (rt + fine.y).toFloat(), fine.sq.toFloat())
        } else {
            null
        }
        val chosen = chooseBox(bmp, coarseBox, fineBox)
        save(chosen.left, chosen.top, chosen.sq)
        return "доска найдена"
    }

    fun read(bmp: Bitmap): String? {
        if (!calibrated() || !hasTemplates() || bmp.isRecycled) {
            return null
        }
        val left = prefs.getFloat("left", 0f)
        val top = prefs.getFloat("top", 0f)
        val sq = prefs.getFloat("sq", 0f)
        return inspect(bmp, Box(left, top, sq), cellPx).fen
    }

    private data class Box(val left: Float, val top: Float, val sq: Float)

    private data class Seen(val fen: String?, val pieces: Int)

    private fun chooseBox(bmp: Bitmap, coarse: Box, fine: Box?): Box {
        val coarseSeen = inspect(bmp, coarse, IntArray(32 * 32))
        val fineSeen = if (fine == null) null else inspect(bmp, fine, IntArray(32 * 32))
        if (coarseSeen.fen != null && (fineSeen?.fen == null || coarseSeen.pieces >= fineSeen.pieces)) {
            return coarse
        }
        if (fine != null && fineSeen?.fen != null) {
            return fine
        }
        return coarse
    }

    private fun inspect(bmp: Bitmap, box: Box, px: IntArray): Seen {
        if (bmp.isRecycled || box.sq <= 0f) {
            return Seen(null, 0)
        }
        if (bmp.width < box.sq * 8f || bmp.height < box.sq * 8f) {
            return Seen(null, 0)
        }
        val side = box.sq.roundToInt()
        if (side <= 0) {
            return Seen(null, 0)
        }
        val playWhite = prefs.getBoolean("playWhite", true)
        val grid = Array(8) { CharArray(8) { ' ' } }
        var pieces = 0
        for (rank in 0 until 8) {
            for (file in 0 until 8) {
                val x = (box.left + file * box.sq).roundToInt()
                val y = (box.top + rank * box.sq).roundToInt()
                val cell = crop(bmp, x, y, side) ?: continue
                val sized = if (cell.width == 32 && cell.height == 32) {
                    cell
                } else {
                    Bitmap.createScaledBitmap(cell, 32, 32, true)
                }
                sized.getPixels(px, 0, 32, 0, 0, 32, 32)
                val piece = BoardMath.matchName(px, templates)
                if (sized !== cell && sized !== bmp) {
                    sized.recycle()
                }
                if (cell !== bmp) {
                    cell.recycle()
                }
                if (piece != null) {
                    val chessFile = if (playWhite) file else 7 - file
                    val chessRank = if (playWhite) rank else 7 - rank
                    grid[chessRank][chessFile] = BoardMath.fenChar(piece)
                    pieces++
                }
            }
        }
        return Seen(BoardMath.buildFen(grid, blackToMove = !playWhite), pieces)
    }

    private fun save(left: Float, top: Float, sq: Float) {
        prefs.edit()
            .putFloat("left", left)
            .putFloat("top", top)
            .putFloat("sq", sq)
            .commit()
    }

    private data class Hit(val x: Int, val y: Int, val sq: Int, val score: Int)

    private fun search(
        px: IntArray,
        width: Int,
        height: Int,
        minSq: Int,
        maxSq: Int,
        step: Int,
        sqStep: Int,
        minX: Int = 0,
        minY: Int = 0,
        maxX: Int = width,
        maxY: Int = height
    ): Hit? {
        val sr = IntArray(64)
        val sg = IntArray(64)
        val sb = IntArray(64)
        var best: Hit? = null
        var sq = minSq
        val sqHi = maxSq.coerceAtLeast(minSq)
        while (sq <= sqHi) {
            if (sq * 8 > width || sq * 8 > height) {
                break
            }
            var y = minY
            val yHi = (height - sq * 8).coerceAtMost(maxY)
            while (y <= yHi) {
                var x = minX
                val xHi = (width - sq * 8).coerceAtMost(maxX)
                while (x <= xHi) {
                    val score = scoreBoard(px, width, height, x, y, sq, sr, sg, sb)
                    if (score >= 30 && (best == null || score > best!!.score)) {
                        best = Hit(x, y, sq, score)
                    }
                    x += step
                }
                y += step
            }
            sq += sqStep
        }
        return best
    }

    private fun scoreBoard(
        px: IntArray,
        width: Int,
        height: Int,
        left: Int,
        top: Int,
        sq: Int,
        sr: IntArray,
        sg: IntArray,
        sb: IntArray
    ): Int {
        if (sq < 8 || left < 0 || top < 0) {
            return 0
        }
        if (left + sq * 8 > width || top + sq * 8 > height) {
            return 0
        }
        val inset = (sq * 0.04f).toInt().coerceAtLeast(2)
        if (inset * 2 >= sq) {
            return 0
        }
        var er = 0
        var eg = 0
        var eb = 0
        var orr = 0
        var og = 0
        var ob = 0
        for (rank in 0 until 8) {
            for (file in 0 until 8) {
                val x0 = left + file * sq
                val y0 = top + rank * sq
                val color = BoardMath.perimeterColor(px, width, x0, y0, sq) ?: return 0
                val i = rank * 8 + file
                sr[i] = (color shr 16) and 0xFF
                sg[i] = (color shr 8) and 0xFF
                sb[i] = color and 0xFF
                if ((rank + file) and 1 == 0) {
                    er += sr[i]
                    eg += sg[i]
                    eb += sb[i]
                } else {
                    orr += sr[i]
                    og += sg[i]
                    ob += sb[i]
                }
            }
        }
        val emr = er / 32
        val emg = eg / 32
        val emb = eb / 32
        val omr = orr / 32
        val omg = og / 32
        val omb = ob / 32
        val contrast = abs(emr - omr) + abs(emg - omg) + abs(emb - omb)
        if (contrast < 25) {
            return 0
        }
        var err = 0
        var bad = 0
        for (i in 0 until 64) {
            val even = ((i / 8) + (i % 8)) and 1 == 0
            val d = if (even) {
                abs(sr[i] - emr) + abs(sg[i] - emg) + abs(sb[i] - emb)
            } else {
                abs(sr[i] - omr) + abs(sg[i] - omg) + abs(sb[i] - omb)
            }
            err += d
            if (d > 100) {
                bad++
            }
        }
        if (bad > 20) {
            return 0
        }
        val avg = err / 64
        if (avg > 90) {
            return 0
        }
        return contrast * 2 - avg
    }

    private fun loadTemplates(): List<Pair<String, IntArray>> {
        val names = arrayOf(
            "wK", "wQ", "wR", "wB", "wN", "wP",
            "bK", "bQ", "bR", "bB", "bN", "bP"
        )
        val out = ArrayList<Pair<String, IntArray>>(names.size)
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
            val px = IntArray(32 * 32)
            scaled.getPixels(px, 0, 32, 0, 0, 32, 32)
            if (!scaled.isRecycled) {
                scaled.recycle()
            }
            out.add(name to px)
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
}
