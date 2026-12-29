package com.example.boardoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardMathTest {

    @Test
    fun borderMedianIgnoresCornerOutliers() {
        val px = IntArray(32 * 32) { pack(109, 150, 76) }
        px[0] = pack(255, 0, 0)
        px[31] = pack(255, 0, 0)
        px[31 * 32] = pack(255, 0, 0)
        px[31 * 32 + 31] = pack(255, 0, 0)
        px[2 * 32 + 2] = pack(20, 20, 20)
        assertEquals(pack(109, 150, 76) and 0xFFFFFF, BoardMath.borderColor(px, 32, 2))
    }

    @Test
    fun validStartAndRejectsIllegal() {
        val start = startGrid()
        assertTrue(BoardMath.validPosition(start))
        start[0][4] = ' '
        assertFalse(BoardMath.validPosition(start))
        val adjacent = startGrid()
        adjacent[0][4] = ' '
        adjacent[6][4] = 'k'
        assertFalse(BoardMath.validPosition(adjacent))
        val pawn = startGrid()
        pawn[1][0] = ' '
        pawn[0][0] = 'P'
        assertFalse(BoardMath.validPosition(pawn))
        val many = startGrid()
        many[3][0] = 'P'
        assertFalse(BoardMath.validPosition(many))
    }

    @Test
    fun fenSideCastlingAndSafe() {
        val start = startGrid()
        val white = BoardMath.buildFen(start, blackToMove = false)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            white
        )
        val black = BoardMath.buildFen(start, blackToMove = true)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1",
            black
        )
        assertTrue(BoardMath.safeFen(white!!))
        assertTrue(BoardMath.safeFen(black!!))
        assertFalse(BoardMath.safeFen("8/8/8/8/8/8/8/8 w - - 0 1"))
        assertFalse(BoardMath.safeFen("P7/8/8/8/4k3/8/8/4K3 w - - 0 1"))
        assertFalse(BoardMath.safeFen("8/8/8/8/4k3/8/8/4K3 w - - 0 1x"))
        val moved = startGrid()
        moved[7][4] = ' '
        moved[6][4] = 'K'
        val fen = BoardMath.buildFen(moved, blackToMove = false)
        assertTrue(fen!!.endsWith(" kq - 0 1"))
        assertFalse(fen.contains("KQ"))
        assertTrue(BoardMath.safeFen(fen))
    }

    @Test
    fun movesAndOrientation() {
        assertEquals("O-O", BoardMath.formatMove("e1g1"))
        assertEquals("O-O", BoardMath.formatMove("e8g8"))
        assertEquals("O-O-O", BoardMath.formatMove("e1c1"))
        assertEquals("O-O-O", BoardMath.formatMove("e8c8"))
        assertEquals("e2-e4", BoardMath.formatMove("e2e4"))
        assertEquals("e7-e8 ферзь", BoardMath.formatMove("e7e8q"))
        assertEquals("e7-e8 конь", BoardMath.formatMove("e7e8n"))
        assertEquals("a7-a8 ладья", BoardMath.formatMove("a7a8r"))
        assertEquals("c7-c8 слон", BoardMath.formatMove("c7c8b"))
        assertEquals("e2e4", BoardMath.parseMove("e2-e4", whiteToMove = true))
        assertEquals("e7e5", BoardMath.parseMove("e7e5", whiteToMove = false))
        assertEquals("e4e6", BoardMath.parseMove("e4-e6", whiteToMove = true))
        assertEquals("e7e8q", BoardMath.parseMove("e7-e8q", whiteToMove = false))
        assertEquals("e1g1", BoardMath.parseMove("O-O", whiteToMove = true))
        assertEquals("e8c8", BoardMath.parseMove("0-0-0", whiteToMove = false))
        assertEquals(null, BoardMath.parseMove("привет", whiteToMove = true))
        val white = BoardMath.screenSquares("e2e4", playWhite = true)
        assertEquals(4 to 6, white!!.first)
        assertEquals(4 to 4, white.second)
        val black = BoardMath.screenSquares("e2e4", playWhite = false)
        assertEquals(3 to 1, black!!.first)
        assertEquals(3 to 3, black.second)
        val blackMove = BoardMath.screenSquares("e7e5", playWhite = false)
        assertEquals(3 to 6, blackMove!!.first)
        assertEquals(3 to 4, blackMove.second)
    }

    @Test
    fun replayKeepsCastlingEnPassantAndPromotion() {
        val castle = BoardMath.replay(
            listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5", "e1g1")
        )
        assertEquals(' ', castle[7][4])
        assertEquals('K', castle[7][6])
        assertEquals(' ', castle[7][7])
        assertEquals('R', castle[7][5])
        val ep = BoardMath.replay(listOf("e2e4", "e7e6", "e4e5", "d7d5", "e5d6"))
        assertEquals('P', ep[2][3])
        assertEquals(' ', ep[3][3])
        val promo = BoardMath.replay(emptyList())
        BoardMath.applyUci(promo, "a7a8q")
        assertEquals('q', promo[0][0])
        assertEquals(' ', promo[1][0])
    }

    @Test
    fun matchEmptyPieceAndHighlight() {
        val dark = pieceTemplate(40, 40, 40)
        val templates = listOf("bK" to dark, "wQ" to pieceTemplate(248, 246, 240))
        val green = flat(109, 150, 76)
        val cream = flat(237, 237, 206)
        assertNull(BoardMath.matchName(green, templates))
        assertNull(BoardMath.matchName(cream, templates))
        val onGreen = paint(green, dark)
        assertEquals("bK", BoardMath.matchName(onGreen, templates))
        val onCream = paint(cream, templates[1].second)
        assertEquals("wQ", BoardMath.matchName(onCream, templates))
        assertEquals("bK", BoardMath.matchName(blend(onGreen, 255, 230, 70, 0.35), templates))
        assertEquals("bK", BoardMath.matchName(blend(onGreen, 210, 50, 50, 0.30), templates))
        assertNull(BoardMath.matchName(dot(green), templates))
    }

    private fun startGrid(): Array<CharArray> {
        val rows = arrayOf(
            "rnbqkbnr",
            "pppppppp",
            "        ",
            "        ",
            "        ",
            "        ",
            "PPPPPPPP",
            "RNBQKBNR"
        )
        return Array(8) { rank ->
            CharArray(8) { file ->
                val c = rows[rank][file]
                if (c == ' ') ' ' else c
            }
        }
    }

    private fun pack(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun flat(r: Int, g: Int, b: Int): IntArray {
        return IntArray(32 * 32) { pack(r, g, b) }
    }

    private fun pieceTemplate(r: Int, g: Int, b: Int): IntArray {
        val px = IntArray(32 * 32)
        for (y in 8 until 24) {
            for (x in 8 until 24) {
                px[y * 32 + x] = pack(r, g, b)
            }
        }
        return px
    }

    private fun paint(bg: IntArray, tmpl: IntArray): IntArray {
        val out = bg.copyOf()
        for (i in out.indices) {
            if ((tmpl[i] ushr 24) >= 160) out[i] = tmpl[i]
        }
        return out
    }

    private fun blend(cell: IntArray, r: Int, g: Int, b: Int, alpha: Double): IntArray {
        val out = IntArray(cell.size)
        for (i in cell.indices) {
            val c = cell[i]
            val rr = (((c shr 16) and 0xFF) * (1.0 - alpha) + r * alpha).toInt().coerceIn(0, 255)
            val gg = (((c shr 8) and 0xFF) * (1.0 - alpha) + g * alpha).toInt().coerceIn(0, 255)
            val bb = ((c and 0xFF) * (1.0 - alpha) + b * alpha).toInt().coerceIn(0, 255)
            out[i] = pack(rr, gg, bb)
        }
        return out
    }

    private fun dot(cell: IntArray): IntArray {
        val out = cell.copyOf()
        for (y in 14 until 18) {
            for (x in 14 until 18) {
                out[y * 32 + x] = pack(70, 70, 70)
            }
        }
        return out
    }
}
