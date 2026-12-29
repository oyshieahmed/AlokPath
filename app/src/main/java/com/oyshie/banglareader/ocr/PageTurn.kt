package com.oyshie.banglareader.ocr

import kotlin.math.abs

/**
 * Finds out if a page is upside down or sideways, by reading a small piece of it.
 *
 * Text only makes sense the right way up: read upside down, almost no word is recognised
 * with confidence. In a test with 19 Bangla, English and mixed pages, clean and blurred,
 * each turned four ways, 140 of 144 pictures were judged right, 4 (a hand-lettered comic
 * page) were "not sure" and none were wrong. "Not sure" always counts as nothing wrong.
 *
 * Plain Kotlin, so the rules can be tested on a computer.
 */
object PageTurn {

    /** How the picture must be turned, clockwise, to be upright. [UNSURE]: too little clear text. */
    enum class Turn(val degrees: Int) { NONE(0), RIGHT(90), HALF(180), LEFT(270), UNSURE(0) }

    /** What one try at reading gave: letters in all words, and letters in confident, longer words. */
    class Reading(val letters: Int, val sure: Int)

    /** Words as text and confidence (0 to 100). */
    fun reading(words: List<Pair<String, Float>>): Reading {
        val real = words.filter { (text, _) -> text.any { it.isLetterOrDigit() } }
        return Reading(
            letters = real.sumOf { it.first.length },
            sure = real.filter { (text, conf) -> conf > 70f && text.length >= 3 }.sumOf { it.first.length },
        )
    }

    /**
     * [read] reads the piece after turning it clockwise by the given degrees. Called as few times
     * as possible: when the lines seem to run up and down ([sideways]), those two turns come first.
     */
    fun find(sideways: Boolean = false, read: (degrees: Int) -> Reading): Turn {
        val order = if (sideways) listOf(90, 270, 0, 180) else listOf(0, 180, 90, 270)
        val sure = mutableListOf<Int>()
        fun tryNext() = read(order[sure.size]).also { sure += it.sure }
        val first = tryNext()
        // The usual case: one quick reading is enough.
        if (first.sure >= MIN_SURE && first.sure >= first.letters * CLEAR_SHARE) return turnFor(order[0])
        tryNext()
        if (maxOf(sure[0], sure[1]) >= MIN_SURE) {
            return when {
                sure[1] >= sure[0] * CLEARLY_BETTER -> turnFor(order[1])
                sure[0] >= sure[1] * CLEARLY_BETTER -> turnFor(order[0])
                else -> Turn.UNSURE
            }
        }
        tryNext()
        tryNext()
        val best = if (sure[2] >= sure[3]) 2 else 3
        val others = maxOf(sure[0], sure[1], sure[5 - best], 1)
        return if (sure[best] < MIN_SURE || sure[best] < others * CLEARLY_BETTER) Turn.UNSURE else turnFor(order[best])
    }

    private fun turnFor(degrees: Int) = Turn.entries.first { it != Turn.UNSURE && it.degrees == degrees }

    /**
     * Do the printed lines seem to run up and down? Rows of print and blank rows between them
     * alternate strongly across the lines, also when the page is a little tilted. Only a hint
     * for what to try first. [grey] is a square of [n] by [n] pixels.
     */
    fun linesRunUpAndDown(grey: IntArray, n: Int): Boolean {
        fun strength(at: (row: Int, along: Int) -> Int): Double {
            var best = 0.0
            for (tilt in -5..5) {
                val sums = LongArray(n)
                for (along in 0 until n) {
                    val move = Math.round(along * tilt * 0.03f)
                    for (row in 0 until n) sums[row] += at(Math.floorMod(row + move, n), along).toLong()
                }
                var changes = 0.0
                for (i in 1 until n) {
                    val d = (sums[i] - sums[i - 1]).toDouble()
                    changes += d * d
                }
                if (changes > best) best = changes
            }
            return best
        }
        return strength { row, along -> grey[along * n + row] } > 1.2 * strength { row, along -> grey[row * n + along] }
    }

    /** A square piece of the picture: left, top and side length. */
    class Piece(val left: Int, val top: Int, val side: Int)

    /** The part of a small grey copy of the picture with the most print in it. */
    fun densestPiece(grey: IntArray, w: Int, h: Int, share: Float = PIECE): Piece {
        val side = (minOf(w, h) * share).toInt().coerceAtLeast(1)
        // Running totals of sharp light-dark changes, so any square can be counted at once.
        val total = Array(h + 1) { IntArray(w + 1) }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val change = if (x < w - 1 && y < h - 1) abs(grey[i + 1] - grey[i]) + abs(grey[i + w] - grey[i]) else 0
            total[y + 1][x + 1] = total[y][x + 1] + total[y + 1][x] - total[y][x] + if (change > SHARP) 1 else 0
        }
        var best = Piece((w - side) / 2, (h - side) / 2, side)
        var most = -1
        for (y in 0..h - side step STEP) for (x in 0..w - side step STEP) {
            val print = total[y + side][x + side] - total[y][x + side] - total[y + side][x] + total[y][x]
            if (print > most) {
                most = print
                best = Piece(x, y, side)
            }
        }
        return best
    }

    private const val MIN_SURE = 40
    private const val CLEAR_SHARE = 0.4f
    private const val CLEARLY_BETTER = 2.5f
    /** Side of the piece that is read, as a share of the picture's short side. */
    const val PIECE = 0.3f
    const val BIG_PIECE = 0.6f
    /** With fewer letters than this in a piece, "not sure" only means that it was too small. */
    const val FEW_LETTERS = 90
    private const val SHARP = 12
    private const val STEP = 4
}
