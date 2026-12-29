package com.oyshie.banglareader.camera

import kotlin.math.abs

/**
 * Looks at live camera frames and decides what a blind user should do to get a
 * good photo of the page: move left or right, raise or lower the phone, hold still,
 * or find more light. When the frame is good several times in a row the camera
 * takes the photo by itself.
 *
 * How it sees text without reading it: printed text makes many small, sharp
 * light-dark changes. The frame is cut into a grid; a cell with many such
 * changes is "text". If text reaches an edge of the frame, part of the page is
 * outside the photo. If text reaches two opposite edges, the phone is too close.
 *
 * Pure Kotlin (only a brightness array as input), so it can be tested on a computer.
 */
class FrameAdvisor {

    enum class Advice { TOO_DARK, NO_PAGE, HOLD_STILL, RAISE, MOVE_LEFT, MOVE_RIGHT, MOVE_FORWARD, MOVE_BACK, LOWER, GOOD }

    private var previous: FloatArray? = null

    /**
     * @param lum brightness plane (Y plane of the camera image), one byte per pixel
     * @param rotation degrees the frame must be turned clockwise to look upright (0, 90, 180, 270)
     */
    fun analyze(lum: ByteArray, width: Int, height: Int, rowStride: Int, rotation: Int): Advice {
        // 1. Small upright copy, about SMALL pixels on the short side.
        val step = maxOf(1, minOf(width, height) / SMALL)
        val sw = width / step
        val sh = height / step
        val turned = rotation == 90 || rotation == 270
        val w = if (turned) sh else sw
        val h = if (turned) sw else sh
        val img = IntArray(w * h)
        var sum = 0L
        // Each small pixel is the average of a step x step block, which also smooths camera noise.
        val area = step * step
        for (y in 0 until sh) for (x in 0 until sw) {
            var block = 0
            for (dy in 0 until step) {
                val row = (y * step + dy) * rowStride + x * step
                for (dx in 0 until step) block += lum[row + dx].toInt() and 0xff
            }
            val v = block / area
            val (ux, uy) = when (rotation) {
                90 -> (sh - 1 - y) to x
                180 -> (sw - 1 - x) to (sh - 1 - y)
                270 -> y to (sw - 1 - x)
                else -> x to y
            }
            img[uy * w + ux] = v
            sum += v
        }
        // A black page with white print is dark too, but its letters are bright.
        val dark = sum / (w * h) < DARK
        if (dark && img.count { it > BRIGHT } < img.size * BRIGHT_SHARE) return Advice.TOO_DARK.also { previous = null }

        // 2. Average light-dark change per grid cell.
        val gx = if (w <= h) SHORT_CELLS else LONG_CELLS
        val gy = if (w <= h) LONG_CELLS else SHORT_CELLS
        val cells = FloatArray(gx * gy)
        val counts = IntArray(gx * gy)
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val i = y * w + x
            val g = abs(img[i + 1] - img[i]) + abs(img[i + w] - img[i])
            val c = (y * gy / h) * gx + (x * gx / w)
            cells[c] += g.toFloat()
            counts[c]++
        }
        for (c in cells.indices) if (counts[c] > 0) cells[c] /= counts[c]

        // Bright spots without print, like a lamp in a dark room.
        if (dark && cells.count { it > TEXT } < cells.size * 0.15) return Advice.TOO_DARK.also { previous = null }

        // 3. Is the phone moving? Compare with the last frame.
        val last = previous
        previous = cells
        val moving = last != null && last.size == cells.size &&
            cells.indices.sumOf { abs(cells[it] - last[it]).toDouble() } / cells.size > MOVING

        return decide(cells, gx, gy, moving)
    }

    companion object {
        private const val SMALL = 240
        private const val SHORT_CELLS = 12
        private const val LONG_CELLS = 16
        private const val DARK = 45
        private const val BRIGHT = 100
        private const val BRIGHT_SHARE = 0.02
        private const val TEXT = 8f
        private const val MOVING = 3.0

        /** The rules, kept separate so they can be tested on a hand-made grid. */
        fun decide(cells: FloatArray, gx: Int, gy: Int, moving: Boolean): Advice {
            val text = BooleanArray(cells.size) { cells[it] > TEXT }
            val total = text.count { it }
            if (total < cells.size * 0.04) return Advice.NO_PAGE
            if (moving) return Advice.HOLD_STILL

            fun at(x: Int, y: Int) = text[y * gx + x]
            val rows = (0 until gy).filter { y -> (0 until gx).count { x -> at(x, y) } >= 2 }
            val cols = (0 until gx).filter { x -> (0 until gy).count { y -> at(x, y) } >= 2 }
            if (rows.isEmpty() || cols.isEmpty()) return Advice.NO_PAGE

            val left = (0 until gy).count { at(0, it) } >= maxOf(2, rows.size / 4)
            val right = (0 until gy).count { at(gx - 1, it) } >= maxOf(2, rows.size / 4)
            val top = (0 until gx).count { at(it, 0) } >= maxOf(2, cols.size / 4)
            val bottom = (0 until gx).count { at(it, gy - 1) } >= maxOf(2, cols.size / 4)

            val area = (rows.last() - rows.first() + 1).toFloat() * (cols.last() - cols.first() + 1) / (gx * gy)
            return when {
                (left && right) || (top && bottom) -> Advice.RAISE
                left -> Advice.MOVE_LEFT
                right -> Advice.MOVE_RIGHT
                top -> Advice.MOVE_FORWARD
                bottom -> Advice.MOVE_BACK
                area < 0.35f -> Advice.LOWER
                else -> Advice.GOOD
            }
        }
    }
}
