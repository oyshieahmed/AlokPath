package com.oyshie.banglareader.ocr

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Finds how crooked a page lies in the picture. A page turned by 10 degrees or more comes out
 * of the text reader as meaningless signs, so it is made level first.
 *
 * Seen along the printed lines, print and blank rows alternate strongly; seen at any other
 * angle they blur together. So the page is looked at from every angle, and the clearest wins.
 * On four real book photos and four drawn pages, each turned six ways, it was at most 3
 * degrees off. Plain Kotlin, so it can be tested on a computer.
 */
object PageTilt {

    /**
     * Degrees that the page is turned clockwise, from -45 to 45: whether it is also sideways
     * or upside down is for [PageTurn] to find. 0 when no printed lines are seen.
     */
    fun find(grey: IntArray, w: Int, h: Int): Float {
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        val weights = ArrayList<Int>()
        val total = Array(h + 1) { IntArray(w + 1) }
        for (y in 0 until h) for (x in 0 until w) {
            total[y + 1][x + 1] = total[y][x + 1] + total[y + 1][x] - total[y][x] + grey[y * w + x]
        }
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = maxOf(0, x - NEAR); val x1 = minOf(w, x + NEAR + 1)
            val y0 = maxOf(0, y - NEAR); val y1 = minOf(h, y + NEAR + 1)
            val around = (total[y1][x1] - total[y0][x1] - total[y1][x0] + total[y0][x0]) / ((x1 - x0) * (y1 - y0))
            val difference = abs(grey[y * w + x] - around)
            if (difference > SHARP) {
                xs += x - w / 2f
                ys += y - h / 2f
                weights += min(difference, 60)
            }
        }
        if (xs.size < 300) return 0f
        val reach = (hypot(w.toFloat(), h.toFloat()) / 2).toInt() + 2
        fun clearness(degrees: Float): Double {
            val c = cos(Math.toRadians(degrees.toDouble())).toFloat()
            val s = sin(Math.toRadians(degrees.toDouble())).toFloat()
            val rows = FloatArray(2 * reach + 4)
            for (i in xs.indices) {
                // Shared between the two nearest rows: whole numbers would make the pixel grid
                // itself look like printed lines at some angles.
                val at = ys[i] * c - xs[i] * s + reach
                val row = at.toInt()
                rows[row] += weights[i] * (row + 1 - at)
                rows[row + 1] += weights[i] * (at - row)
            }
            var changes = 0.0
            var before = 0f
            for (i in 1 until rows.size - 1) {
                val now = (rows[i - 1] + 2 * rows[i] + rows[i + 1]) / 4
                changes += (now - before).toDouble().let { it * it }
                before = now
            }
            return changes
        }
        val all = (-90 until 90).map { it.toFloat() to clearness(it.toFloat()) }
        val rough = all.maxBy { it.second }
        if (rough.second < CLEAR * all.map { it.second }.sorted()[all.size / 2]) return 0f
        val best = (-2..2).map { rough.first + it / 2f }.maxBy { clearness(it) }
        return (best + 45f + 180f) % 90f - 45f
    }

    private const val NEAR = 7
    private const val SHARP = 12
    private const val CLEAR = 4.0
    /** Smaller tilts are handled line by line, see [Dewarp]. */
    const val LEVEL_ENOUGH = 3f
}
