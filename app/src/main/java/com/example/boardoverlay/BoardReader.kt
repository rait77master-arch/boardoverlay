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
        val coarse = search(smallPx, sw, sh, (sw * 0.065f).toInt().coerceAtLeast(14), (sw * 0.14f).toInt(), 3, 4)
            ?: return "не вижу доску"
        val baseLeft = (coarse.x / scale).roundToInt()
        val baseTop = (coarse.y / scale).roundToInt()
        val baseSq = (coarse.sq / scale).roundToInt().coerceAtLeast(8)
        val pad = 24
        val rl = (baseLeft - pad).coerceAtLeast(0)
        val rt = (baseTop - pad).coerceAtLeast(0)
        val rw = (baseSq * 8 + pad * 2).coerceAtMost(bmp.width - rl)
        val rh = (baseSq * 8 + pad * 2).coerceAtMost(bmp.height - rt)
        if (rw < baseSq * 8 || rh < baseSq * 8) {
            save(baseLeft.toFloat(), baseTop.toFloat(), baseSq.toFloat())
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
        val found = fine ?: coarse
        val left = if (fine != null) rl + fine.x else baseLeft
        val top = if (fine != null) rt + fine.y else baseTop
        val sq = if (fine != null) fine.sq else baseSq
        if (sq < 8) {
            return "не вижу доску"
        }
        save(left.toFloat(), top.toFloat(), sq.toFloat())
        return "доска найдена"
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
                    if (score >= 80 && (best == null || score > best!!.score)) {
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
        val inset = (sq * 0.22f).toInt().coerceAtLeast(1)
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
                var r = 0
                var g = 0
                var b = 0
                var n = 0
                val xs = intArrayOf(x0 + inset, x0 + sq - 1 - inset)
                val ys = intArrayOf(y0 + inset, y0 + sq - 1 - inset)
                for (yy in ys) {
                    val row = yy * width
                    for (xx in xs) {
                        val c = px[row + xx]
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                        n++
                    }
                }
                val i = rank * 8 + file
                sr[i] = r / n
                sg[i] = g / n
                sb[i] = b / n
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
        if (contrast < 55) {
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
        if (bad > 8) {
            return 0
        }
        val avg = err / 64
        if (avg > 55) {
            return 0
        }
        return contrast * 2 - avg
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
        val bg = cornerColor(pixA)
        var best = Double.MAX_VALUE
        var bestName: String? = null
        for ((name, tmpl) in templates) {
            if (tmpl.isRecycled || tmpl.width != 32 || tmpl.height != 32) {
                continue
            }
            tmpl.getPixels(pixB, 0, 32, 0, 0, 32, 32)
            var sum = 0L
            var ink = 0
            var hit = 0
            for (i in 0 until 32 * 32) {
                val tb = pixB[i]
                val alpha = (tb ushr 24) and 0xFF
                if (alpha < 160) {
                    continue
                }
                ink++
                val ca = pixA[i]
                val dr = abs(((ca shr 16) and 0xFF) - ((tb shr 16) and 0xFF))
                val dg = abs(((ca shr 8) and 0xFF) - ((tb shr 8) and 0xFF))
                val db = abs((ca and 0xFF) - (tb and 0xFF))
                sum += dr + dg + db
                val cbg = abs(((ca shr 16) and 0xFF) - ((bg shr 16) and 0xFF)) +
                    abs(((ca shr 8) and 0xFF) - ((bg shr 8) and 0xFF)) +
                    abs((ca and 0xFF) - (bg and 0xFF))
                if (cbg > 70) {
                    hit++
                }
            }
            if (ink < 40) {
                continue
            }
            val color = sum.toDouble() / (ink * 3.0)
            val cover = hit.toDouble() / ink
            if (cover < 0.35) {
                continue
            }
            val score = color + (1.0 - cover) * 20.0
            if (score < best) {
                best = score
                bestName = name
            }
        }
        val name = bestName ?: return null
        if (best >= 42.0) {
            return null
        }
        return fenChar(name)
    }

    private fun cornerColor(px: IntArray): Int {
        val idx = intArrayOf(0, 31, 31 * 32, 31 * 32 + 31)
        var r = 0
        var g = 0
        var b = 0
        for (i in idx) {
            val c = px[i]
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
        }
        return (r / 4 shl 16) or (g / 4 shl 8) or (b / 4)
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
