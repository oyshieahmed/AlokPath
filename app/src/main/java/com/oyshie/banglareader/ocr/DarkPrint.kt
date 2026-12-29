package com.oyshie.banglareader.ocr

import kotlin.math.abs

/**
 * Makes light print on a dark background readable: white on black pages, coloured title
 * bars, dark boxes. The reading engine expects dark letters on light paper and often reads
 * nothing at all otherwise, so those parts of the picture are turned into their negative.
 *
 * Brightness alone can't tell a dark page from a white page in shadow. The letters can:
 * letters cover much less of a page than its background does, so when the few pixels that
 * differ from the background are lighter than it, the print is light.
 *
 * Ordinary pages come back untouched, as the same array. Dark tables, hands and wood around
 * a book are left alone because they don't have several letter strokes in a row.
 *
 * Plain Kotlin, so it can be tested on a computer.
 */
object DarkPrint {

    private const val NORMAL = -1
    private const val PLAIN = 0
    private const val LIGHT_ON_DARK = 1

    /** @param grey brightness, one value from 0 to 255 per pixel */
    fun fix(grey: IntArray, w: Int, h: Int): IntArray {
        val t = maxOf(16, minOf(w, h) / 24)
        val gx = w / t
        val gy = h / t
        if (gx < 3 || gy < 3) return grey

        // 1. What kind of print does each tile have, and how bright is its background?
        val kind = IntArray(gx * gy)
        val level = IntArray(gx * gy)
        val counts = IntArray(256)
        for (y in 0 until gy) for (x in 0 until gx) {
            // Looks half a tile further on each side, so a tile between two lines still sees print.
            val x0 = maxOf(0, x * t - t / 2)
            val x1 = minOf(w, (x + 1) * t + t / 2)
            val y0 = maxOf(0, y * t - t / 2)
            val y1 = minOf(h, (y + 1) * t + t / 2)
            kind[y * gx + x] = look(grey, w, x0, x1, y0, y1, counts)
            level[y * gx + x] = percentile(counts, 50)
        }

        // 2. Keep only groups of tiles big enough to be a line of print.
        val dark = keepGroups(kind, gx, gy)
        if (dark.none { it }) return grey
        for (i in kind.indices) if (kind[i] == LIGHT_ON_DARK && !dark[i]) kind[i] = PLAIN

        // 3. Empty tiles close by, with the same darkness, belong to it too: the space around a
        //    title or between paragraphs. Ordinary print never does. Not further than a few
        //    tiles, or it would creep across a white page in shadow, one small step at a time.
        val seeds = dark.indices.filter { dark[it] }
        for (i in seeds) {
            val sx = i % gx
            val sy = i / gx
            for (y in maxOf(0, sy - SPREAD)..minOf(gy - 1, sy + SPREAD)) for (x in maxOf(0, sx - SPREAD)..minOf(gx - 1, sx + SPREAD)) {
                val n = y * gx + x
                if (kind[n] == PLAIN && abs(level[n] - level[i]) < SAME_LEVEL) dark[n] = true
            }
        }

        // 4. Turn those parts into their negative. Along the border, where a tile is part dark
        //    box and part paper, each small spot is decided by the brightness around it.
        val out = grey.copyOf()
        val spot = maxOf(1, t / 10)
        for (y in 0 until gy) for (x in 0 until gx) {
            val i = y * gx + x
            val left = x * t
            val top = y * t
            // The last tiles also cover the strip that is left over at the edge.
            val right = if (x == gx - 1) w else left + t
            val bottom = if (y == gy - 1) h else top + t
            val limit = borderLimit(dark, kind, level, x, y, gx, gy)
            if (limit < 0) {
                if (dark[i]) for (py in top until bottom) for (px in left until right) invert(out, grey, py * w + px)
                continue
            }
            for (sy in top until bottom step spot) for (sx in left until right step spot) {
                if (surroundings(grey, w, h, sx + spot / 2, sy + spot / 2, t / 4, counts) >= limit) continue
                for (py in sy until minOf(sy + spot, bottom)) for (px in sx until minOf(sx + spot, right)) invert(out, grey, py * w + px)
            }
        }
        return out
    }

    private fun invert(out: IntArray, grey: IntArray, i: Int) {
        out[i] = 255 - grey[i]
    }

    /** Fills [counts] with the brightness counts of this window and says what print it has. */
    private fun look(grey: IntArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int, counts: IntArray): Int {
        counts.fill(0)
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) counts[grey[y * w + x]]++
        val low = percentile(counts, 2)
        val mid = percentile(counts, 50)
        val high = percentile(counts, 98)
        if (high - low < MIN_CONTRAST) return PLAIN
        val lighter = high - mid
        val darker = mid - low
        if (lighter <= 2 * darker) return if (darker * 10 > lighter * 13) NORMAL else PLAIN

        // Something light on dark. Is it letters? Then many rows cross several strokes.
        val limit = (mid + high) / 2
        var light = 0
        var total = 0
        var rows = 0
        var rowsWithStrokes = 0
        var strokes = 0
        for (y in y0 until y1 step 2) {
            rows++
            var inRow = 0
            var before = true
            for (x in x0 until x1 step 2) {
                val now = grey[y * w + x] > limit
                if (now) light++
                if (now && !before) inRow++
                before = now
                total++
            }
            if (inRow > 0) {
                rowsWithStrokes++
                strokes += inRow
            }
        }
        val letters = light > total * 0.02f && light < total * 0.38f &&
            rowsWithStrokes >= rows * 0.2f && strokes >= rowsWithStrokes * 3
        return if (letters) LIGHT_ON_DARK else PLAIN
    }

    private fun percentile(counts: IntArray, percent: Int): Int {
        val wanted = counts.sum() * percent / 100
        var seen = 0
        for (v in counts.indices) {
            seen += counts[v]
            if (seen > wanted) return v
        }
        return 255
    }

    private fun keepGroups(kind: IntArray, gx: Int, gy: Int): BooleanArray {
        val keep = BooleanArray(kind.size)
        val seen = BooleanArray(kind.size)
        val needed = maxOf(8, (0.012f * gx * gy).toInt())
        for (start in kind.indices) {
            if (kind[start] != LIGHT_ON_DARK || seen[start]) continue
            val group = mutableListOf(start)
            seen[start] = true
            var next = 0
            while (next < group.size) {
                neighbours(group[next++], gx, gy) { n ->
                    if (kind[n] == LIGHT_ON_DARK && !seen[n]) {
                        seen[n] = true
                        group += n
                    }
                }
            }
            val wide = group.maxOf { it % gx } - group.minOf { it % gx } >= 3
            if (group.size >= needed && wide) group.forEach { keep[it] = true }
        }
        return keep
    }

    private inline fun neighbours(i: Int, gx: Int, gy: Int, use: (Int) -> Unit) {
        val x = i % gx
        val y = i / gx
        for (ny in maxOf(0, y - 1)..minOf(gy - 1, y + 1)) for (nx in maxOf(0, x - 1)..minOf(gx - 1, x + 1)) {
            if (nx != x || ny != y) use(ny * gx + nx)
        }
    }

    /**
     * For a tile where a dark part meets clearly lighter paper: the brightness halfway
     * between the two. -1 when the tile isn't on such a border.
     */
    private fun borderLimit(dark: BooleanArray, kind: IntArray, level: IntArray, x: Int, y: Int, gx: Int, gy: Int): Int {
        var darkSum = 0
        var darkCount = 0
        var otherNear = false
        var paperSum = 0
        var paperCount = 0
        for (ny in maxOf(0, y - 2)..minOf(gy - 1, y + 2)) for (nx in maxOf(0, x - 2)..minOf(gx - 1, x + 2)) {
            val n = ny * gx + nx
            val near = abs(nx - x) <= 1 && abs(ny - y) <= 1
            if (dark[n]) {
                if (near) {
                    darkSum += level[n]
                    darkCount++
                }
            } else {
                if (near) otherNear = true
                if (kind[n] == NORMAL) {
                    paperSum += level[n]
                    paperCount++
                }
            }
        }
        if (darkCount == 0 || !otherNear) return -1
        val darkLevel = darkSum / darkCount
        val paper = if (paperCount == 0) 255 else paperSum / paperCount
        return if (paper - darkLevel > 40) (paper + darkLevel) / 2 else -1
    }

    /** The middle brightness of the small square around a point. */
    private fun surroundings(grey: IntArray, w: Int, h: Int, cx: Int, cy: Int, r: Int, counts: IntArray): Int {
        counts.fill(0)
        val step = maxOf(1, r / 6)
        for (y in maxOf(0, cy - r)..minOf(h - 1, cy + r) step step) {
            for (x in maxOf(0, cx - r)..minOf(w - 1, cx + r) step step) counts[grey[y * w + x]]++
        }
        return percentile(counts, 50)
    }

    private const val MIN_CONTRAST = 40
    private const val SAME_LEVEL = 18
    private const val SPREAD = 2
}
