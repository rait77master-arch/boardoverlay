package com.example.boardoverlay

import java.util.Arrays
import kotlin.math.abs

object BoardMath {

    private val light = intArrayOf(237, 237, 206)
    private val green = intArrayOf(109, 150, 76)
    private val highlights = arrayOf(
        intArrayOf(255, 255, 0),
        intArrayOf(255, 220, 60),
        intArrayOf(220, 40, 40),
        intArrayOf(255, 80, 80)
    )

    fun borderColor(px: IntArray, size: Int, inset: Int): Int {
        return sampleRing(px, size, 0, 0, size, inset)
            ?: ((px[0] shr 16 and 0xFF) shl 16) or ((px[0] shr 8 and 0xFF) shl 8) or (px[0] and 0xFF)
    }

    fun perimeterColor(px: IntArray, width: Int, x0: Int, y0: Int, sq: Int): Int? {
        val inset = (sq * 0.04f).toInt().coerceAtLeast(2)
        if (inset * 2 >= sq) return null
        return sampleRing(px, width, x0, y0, sq, inset)
    }

    fun matchName(cell: IntArray, templates: List<Pair<String, IntArray>>): String? {
        if (cell.size != 32 * 32) return null
        val bg = borderColor(cell, 32, 2)
        var bestName: String? = null
        var bestScore = Double.MAX_VALUE
        val distBuf = IntArray(32 * 32)
        fun consider(px: IntArray, bgPacked: Int) {
            for ((name, tmpl) in templates) {
                if (tmpl.size != 32 * 32) continue
                val score = scoreTemplate(px, bgPacked, tmpl, distBuf) ?: continue
                if (score < bestScore) {
                    bestScore = score
                    bestName = name
                }
            }
        }
        consider(cell, bg)
        val canonical = nearestBoard(bg)
        if (canonical != null) {
            val restored = IntArray(cell.size)
            val canPacked = (canonical[0] shl 16) or (canonical[1] shl 8) or canonical[2]
            for (tint in highlights) {
                val alpha = estimateAlpha(bg, canonical, tint) ?: continue
                unblend(cell, alpha, tint, restored)
                consider(restored, canPacked)
            }
        }
        if (bestName == null || bestScore >= 42.0) return null
        return bestName
    }

    fun fenChar(name: String): Char {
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

    fun validPosition(grid: Array<CharArray>): Boolean {
        if (grid.size != 8) return false
        var white = 0
        var black = 0
        var whitePawns = 0
        var blackPawns = 0
        var whiteKings = 0
        var blackKings = 0
        var wkRank = -1
        var wkFile = -1
        var bkRank = -1
        var bkFile = -1
        for (rank in 0 until 8) {
            if (grid[rank].size != 8) return false
            for (file in 0 until 8) {
                when (grid[rank][file]) {
                    ' ', '\u0000' -> Unit
                    'K' -> {
                        white++
                        whiteKings++
                        wkRank = rank
                        wkFile = file
                    }
                    'k' -> {
                        black++
                        blackKings++
                        bkRank = rank
                        bkFile = file
                    }
                    'P' -> {
                        white++
                        whitePawns++
                        if (rank == 0 || rank == 7) return false
                    }
                    'p' -> {
                        black++
                        blackPawns++
                        if (rank == 0 || rank == 7) return false
                    }
                    'Q', 'R', 'B', 'N' -> white++
                    'q', 'r', 'b', 'n' -> black++
                    else -> return false
                }
            }
        }
        if (whiteKings != 1 || blackKings != 1) return false
        if (white > 16 || black > 16) return false
        if (whitePawns > 8 || blackPawns > 8) return false
        if (abs(wkRank - bkRank) <= 1 && abs(wkFile - bkFile) <= 1) return false
        return true
    }

    fun castlingRights(grid: Array<CharArray>): String {
        if (grid.size != 8 || grid.any { it.size != 8 }) return "-"
        val rights = StringBuilder()
        if (grid[7][4] == 'K') {
            if (grid[7][7] == 'R') rights.append('K')
            if (grid[7][0] == 'R') rights.append('Q')
        }
        if (grid[0][4] == 'k') {
            if (grid[0][7] == 'r') rights.append('k')
            if (grid[0][0] == 'r') rights.append('q')
        }
        return if (rights.isEmpty()) "-" else rights.toString()
    }

    fun buildFen(grid: Array<CharArray>, blackToMove: Boolean): String? {
        if (!validPosition(grid)) return null
        val body = StringBuilder()
        for (rank in 0 until 8) {
            if (rank > 0) body.append('/')
            var empty = 0
            for (file in 0 until 8) {
                val c = grid[rank][file]
                if (c == ' ' || c == '\u0000') {
                    empty++
                } else {
                    if (empty > 0) {
                        body.append(empty)
                        empty = 0
                    }
                    body.append(c)
                }
            }
            if (empty > 0) body.append(empty)
        }
        body.append(if (blackToMove) " b " else " w ")
        body.append(castlingRights(grid))
        body.append(" - 0 1")
        return body.toString()
    }

    fun safeFen(fen: String): Boolean {
        val parts = fen.trim().split(Regex("\\s+"))
        if (parts.size != 6) return false
        val ranks = parts[0].split('/')
        if (ranks.size != 8) return false
        var whiteKing = 0
        var blackKing = 0
        for ((ri, rank) in ranks.withIndex()) {
            if (rank.isEmpty()) return false
            var files = 0
            for (ch in rank) {
                when (ch) {
                    in '1'..'8' -> files += ch - '0'
                    'K' -> {
                        files++
                        whiteKing++
                    }
                    'k' -> {
                        files++
                        blackKing++
                    }
                    'P', 'p' -> {
                        files++
                        if (ri == 0 || ri == 7) return false
                    }
                    'Q', 'R', 'B', 'N', 'q', 'r', 'b', 'n' -> files++
                    else -> return false
                }
                if (files > 8) return false
            }
            if (files != 8) return false
        }
        if (whiteKing != 1 || blackKing != 1) return false
        if (parts[1] != "w" && parts[1] != "b") return false
        if (!castleOk(parts[2])) return false
        if (parts[3] != "-" && !parts[3].matches(Regex("^[a-h][36]$"))) return false
        val half = parts[4].toIntOrNull() ?: return false
        val full = parts[5].toIntOrNull() ?: return false
        if (half < 0 || full < 1) return false
        return true
    }

    fun formatMove(uci: String): String {
        val move = uci.trim()
        if (move.length < 4) return move
        val from = move.substring(0, 2)
        val to = move.substring(2, 4)
        if (move.length == 4) {
            return when (move) {
                "e1g1", "e8g8" -> "O-O"
                "e1c1", "e8c8" -> "O-O-O"
                else -> "$from-$to"
            }
        }
        val piece = when (move[4].lowercaseChar()) {
            'q' -> "ферзь"
            'r' -> "ладья"
            'b' -> "слон"
            'n' -> "конь"
            else -> return "$from-$to"
        }
        return "$from-$to $piece"
    }

    fun parseMove(raw: String, whiteToMove: Boolean): String? {
        var s = raw.trim().lowercase()
            .replace('–', '-')
            .replace('—', '-')
            .replace('→', '-')
            .replace(" ", "")
            .replace("=", "")
        if (s.isEmpty()) return null
        when (s) {
            "o-o", "0-0", "oo" -> return if (whiteToMove) "e1g1" else "e8g8"
            "o-o-o", "0-0-0", "ooo" -> return if (whiteToMove) "e1c1" else "e8c8"
        }
        val promo = when {
            s.endsWith("ферзь") -> 'q'
            s.endsWith("ладья") -> 'r'
            s.endsWith("слон") -> 'b'
            s.endsWith("конь") -> 'n'
            else -> null
        }
        if (promo != null) {
            s = when {
                s.endsWith("ферзь") -> s.removeSuffix("ферзь")
                s.endsWith("ладья") -> s.removeSuffix("ладья")
                s.endsWith("слон") -> s.removeSuffix("слон")
                else -> s.removeSuffix("конь")
            }
        }
        val letterPromo = if (promo == null && s.isNotEmpty() && s.last() in "qrbn") {
            val ch = s.last()
            val body = s.dropLast(1)
            val looksLikeMove = if (body.contains('-')) {
                val parts = body.split('-')
                parts.size == 2 && parts[0].length == 2 && parts[1].length == 2
            } else {
                body.length == 4
            }
            if (looksLikeMove) {
                s = body
                ch
            } else {
                null
            }
        } else {
            promo
        }
        val from: String
        val to: String
        if (s.contains('-')) {
            val parts = s.split('-')
            if (parts.size != 2) return null
            from = parts[0]
            to = parts[1]
        } else if (s.length == 4) {
            from = s.substring(0, 2)
            to = s.substring(2, 4)
        } else {
            return null
        }
        if (!squareOk(from) || !squareOk(to)) return null
        return if (letterPromo != null) "$from$to$letterPromo" else "$from$to"
    }

    fun replay(moves: List<String>): Array<CharArray> {
        val back = "rnbqkbnr"
        val front = "RNBQKBNR"
        val grid = Array(8) { rank ->
            CharArray(8) { file ->
                when (rank) {
                    0 -> back[file]
                    1 -> 'p'
                    6 -> 'P'
                    7 -> front[file]
                    else -> ' '
                }
            }
        }
        for (uci in moves) {
            applyUci(grid, uci)
        }
        return grid
    }

    fun applyUci(grid: Array<CharArray>, uci: String) {
        if (uci.length < 4) return
        val from = squareIndex(uci[0], uci[1]) ?: return
        val to = squareIndex(uci[2], uci[3]) ?: return
        val piece = grid[from.first][from.second]
        if (piece == ' ') return
        val white = piece.isUpperCase()
        val fileDelta = to.second - from.second
        if ((piece == 'K' || piece == 'k') && abs(fileDelta) == 2) {
            grid[from.first][from.second] = ' '
            grid[to.first][to.second] = piece
            val rookFrom = if (fileDelta > 0) 7 else 0
            val rookTo = if (fileDelta > 0) 5 else 3
            val rook = grid[from.first][rookFrom]
            grid[from.first][rookFrom] = ' '
            if (rook == 'R' || rook == 'r') {
                grid[from.first][rookTo] = rook
            }
            return
        }
        if ((piece == 'P' || piece == 'p') && from.second != to.second && grid[to.first][to.second] == ' ') {
            grid[from.first][to.second] = ' '
        }
        var placed = piece
        if (uci.length >= 5 && (piece == 'P' || piece == 'p')) {
            val letter = when (uci[4].lowercaseChar()) {
                'r' -> 'R'
                'b' -> 'B'
                'n' -> 'N'
                else -> 'Q'
            }
            placed = if (white) letter else letter.lowercaseChar()
        }
        grid[from.first][from.second] = ' '
        grid[to.first][to.second] = placed
    }

    fun screenCell(file: Int, rank: Int, playWhite: Boolean): Pair<Int, Int> {
        return if (playWhite) file to rank else (7 - file) to (7 - rank)
    }

    fun screenSquares(uci: String, playWhite: Boolean): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
        if (uci.length < 4) return null
        val from = chessSquare(uci[0], uci[1]) ?: return null
        val to = chessSquare(uci[2], uci[3]) ?: return null
        return screenOf(from, playWhite) to screenOf(to, playWhite)
    }

    private fun squareOk(s: String): Boolean {
        return s.length == 2 && s[0] in 'a'..'h' && s[1] in '1'..'8'
    }

    private fun chessSquare(fileCh: Char, rankCh: Char): Pair<Int, Int>? {
        val file = fileCh - 'a'
        val row = '8' - rankCh
        if (file !in 0..7 || row !in 0..7) return null
        return file to row
    }

    private fun screenOf(square: Pair<Int, Int>, playWhite: Boolean): Pair<Int, Int> {
        return screenCell(square.first, square.second, playWhite)
    }

    private fun squareIndex(fileCh: Char, rankCh: Char): Pair<Int, Int>? {
        val file = fileCh - 'a'
        val row = '8' - rankCh
        if (file !in 0..7 || row !in 0..7) return null
        return row to file
    }

    private fun castleOk(token: String): Boolean {
        if (token == "-") return true
        if (token.isEmpty() || token.length > 4) return false
        val seen = BooleanArray(4)
        for (ch in token) {
            val index = "KQkq".indexOf(ch)
            if (index < 0 || seen[index]) return false
            seen[index] = true
        }
        return true
    }

    private fun sampleRing(
        px: IntArray,
        width: Int,
        x0: Int,
        y0: Int,
        sq: Int,
        inset: Int
    ): Int? {
        if (sq <= 0 || inset < 0 || inset * 2 >= sq) return null
        if (x0 < 0 || y0 < 0) return null
        val rs = IntArray(16)
        val gs = IntArray(16)
        val bs = IntArray(16)
        val span = sq - 2 * inset
        val maxAlong = sq - 1 - inset
        var n = 0
        for (edge in 0 until 4) {
            for (k in 0 until 4) {
                var along = inset + (span * k) / 4
                if (along < inset) along = inset
                if (along > maxAlong) along = maxAlong
                val dx: Int
                val dy: Int
                when (edge) {
                    0 -> {
                        dx = along
                        dy = inset
                    }
                    1 -> {
                        dx = sq - 1 - inset
                        dy = along
                    }
                    2 -> {
                        dx = sq - 1 - along
                        dy = sq - 1 - inset
                    }
                    else -> {
                        dx = inset
                        dy = sq - 1 - along
                    }
                }
                val x = x0 + dx
                val y = y0 + dy
                val index = y * width + x
                if (x < 0 || y < 0 || x >= width || index < 0 || index >= px.size) return null
                val color = px[index]
                rs[n] = (color shr 16) and 0xFF
                gs[n] = (color shr 8) and 0xFF
                bs[n] = color and 0xFF
                n++
            }
        }
        Arrays.sort(rs)
        Arrays.sort(gs)
        Arrays.sort(bs)
        val r = (rs[7] + rs[8]) / 2
        val g = (gs[7] + gs[8]) / 2
        val b = (bs[7] + bs[8]) / 2
        return (r shl 16) or (g shl 8) or b
    }

    private fun scoreTemplate(cell: IntArray, bg: Int, tmpl: IntArray, distBuf: IntArray): Double? {
        val br = (bg shr 16) and 0xFF
        val bgG = (bg shr 8) and 0xFF
        val bb = bg and 0xFF
        var ink = 0
        var hit = 0
        for (i in cell.indices) {
            val tb = tmpl[i]
            if ((tb ushr 24) < 160) continue
            val ca = cell[i]
            val dr = abs(((ca shr 16) and 0xFF) - ((tb shr 16) and 0xFF))
            val dg = abs(((ca shr 8) and 0xFF) - ((tb shr 8) and 0xFF))
            val db = abs((ca and 0xFF) - (tb and 0xFF))
            val dt = dr + dg + db
            distBuf[ink] = dt
            ink++
            val cbg = abs(((ca shr 16) and 0xFF) - br) +
                abs(((ca shr 8) and 0xFF) - bgG) +
                abs((ca and 0xFF) - bb)
            // Белая фигура на креме почти сливается с фоном (cbg около 54).
            // Совпадение с шаблоном всё равно считается покрытием, пустая клетка — нет.
            if (cbg > 70 || dt < 36) hit++
        }
        if (ink < 40) return null
        val cover = hit.toDouble() / ink
        if (cover < 0.35) return null
        Arrays.sort(distBuf, 0, ink)
        val keep = (ink * 88 / 100).coerceAtLeast(1)
        var sum = 0L
        for (i in 0 until keep) sum += distBuf[i]
        val color = sum.toDouble() / (keep * 3.0)
        return color + (1.0 - cover) * 20.0
    }

    private fun nearestBoard(bg: Int): IntArray? {
        val comps = intArrayOf((bg shr 16) and 0xFF, (bg shr 8) and 0xFF, bg and 0xFF)
        var best = light
        var bestD = Int.MAX_VALUE
        for (can in arrayOf(light, green)) {
            val d = abs(comps[0] - can[0]) + abs(comps[1] - can[1]) + abs(comps[2] - can[2])
            if (d < bestD) {
                bestD = d
                best = can
            }
        }
        if (bestD > 180) return null
        return best
    }

    private fun estimateAlpha(bg: Int, canonical: IntArray, highlight: IntArray): Double? {
        val comps = intArrayOf((bg shr 16) and 0xFF, (bg shr 8) and 0xFF, bg and 0xFF)
        val alphas = ArrayList<Double>(3)
        for (c in 0..2) {
            val den = highlight[c] - canonical[c]
            if (abs(den) < 40) continue
            alphas.add((comps[c] - canonical[c]).toDouble() / den.toDouble())
        }
        if (alphas.isEmpty()) return null
        var minA = alphas[0]
        var maxA = alphas[0]
        for (value in alphas) {
            if (value < minA) minA = value
            if (value > maxA) maxA = value
        }
        if (maxA - minA > 0.2) return null
        val sorted = alphas.sorted()
        val med = if (sorted.size % 2 == 1) {
            sorted[sorted.size / 2]
        } else {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2.0
        }
        if (med < 0.05 || med > 0.65) return null
        return med
    }

    private fun unblend(cell: IntArray, alpha: Double, highlight: IntArray, out: IntArray) {
        val inv = 1.0 - alpha
        for (i in cell.indices) {
            val color = cell[i]
            val r = ((((color shr 16) and 0xFF) - alpha * highlight[0]) / inv)
            val g = ((((color shr 8) and 0xFF) - alpha * highlight[1]) / inv)
            val b = (((color and 0xFF) - alpha * highlight[2]) / inv)
            out[i] = (0xFF shl 24) or (clampChannel(r) shl 16) or (clampChannel(g) shl 8) or clampChannel(b)
        }
    }

    private fun clampChannel(value: Double): Int {
        val truncated = value.toInt()
        if (truncated < 0) return 0
        if (truncated > 255) return 255
        return truncated
    }
}
