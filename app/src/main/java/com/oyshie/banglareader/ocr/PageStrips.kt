package com.oyshie.banglareader.ocr

/**
 * Cuts a page into a few strips, one below the other, so several readers can work at once.
 * A cut is only made through blank paper between two printed lines, never through a line.
 *
 * Plain Kotlin, so it can be tested on a computer.
 */
object PageStrips {

    /** Left, top, width and height of the part, cut so that it lies wholly inside a picture of [w] by [h]. */
    fun inside(left: Int, top: Int, width: Int, height: Int, w: Int, h: Int): IntArray {
        val l = left.coerceIn(0, w - 1)
        val t = top.coerceIn(0, h - 1)
        return intArrayOf(l, t, (left + width).coerceIn(l + 1, w) - l, (top + height).coerceIn(t + 1, h) - t)
    }

    /** Where the strips start; the first is always 0. Fewer than [wanted] when there is no blank place to cut. */
    fun starts(grey: ByteArray, w: Int, h: Int, wanted: Int): List<Int> {
        if (wanted < 2 || h < MIN_STRIP * 2) return listOf(0)
        val ink = IntArray(h) { y ->
            var n = 0
            for (x in y * w until (y + 1) * w) if ((grey[x].toInt() and 0xff) < DARK) n++
            n
        }
        val printed = ink.filter { it > w * 0.004f }.sorted()
        if (printed.isEmpty()) return listOf(0)
        val blank = printed[printed.size / 2] * 0.2f
        val top = ink.indexOfFirst { it > w * 0.004f }
        val bottom = ink.indexOfLast { it > w * 0.004f }

        val cuts = mutableListOf(0)
        for (i in 1 until wanted) {
            val ideal = top + (bottom - top) * i / wanted
            val reach = (bottom - top) * 2 / (5 * wanted)
            // The widest blank band near the ideal place: often the space between two paragraphs.
            var best = -1
            var bestScore = 0f
            var from = -1
            for (y in ideal - reach..ideal + reach + 1) {
                val empty = y in 1 until h && y <= ideal + reach && ink[y] <= blank
                if (empty && from < 0) from = y
                if (!empty && from >= 0) {
                    val middle = (from + y - 1) / 2
                    val score = (y - from) * (1f - 0.5f * kotlin.math.abs(middle - ideal) / reach)
                    if (y - from >= MIN_BLANK && score > bestScore) {
                        best = middle
                        bestScore = score
                    }
                    from = -1
                }
            }
            if (best - cuts.last() >= MIN_STRIP && h - best >= MIN_STRIP) cuts += best
        }
        return cuts
    }

    /**
     * Puts the words of all strips back on one page. A paragraph that was cut in two becomes one again:
     * the lines are close together, and the last line before the cut runs to the end of the text.
     */
    fun join(strips: List<List<OcrWord>>, starts: List<Int>): List<OcrWord> {
        val all = mutableListOf<OcrWord>()
        for ((i, words) in strips.withIndex()) {
            if (words.isEmpty()) continue
            val moved = words.map { it.copy(top = it.top + starts[i], bottom = it.bottom + starts[i]) }
            val lineShift = (all.maxOfOrNull { it.lineId } ?: -1) + 1
            var paraShift = (all.maxOfOrNull { it.paraId } ?: -1) + 1
            if (all.isNotEmpty()) {
                val before = all.filter { it.lineId == all.last().lineId }
                val after = moved.filter { it.lineId == moved.first().lineId }
                val height = (before + after).map { it.height }.sorted()[(before.size + after.size) / 2]
                val close = after.minOf { it.top } - before.maxOf { it.bottom } < 1.2f * height
                val full = before.maxOf { it.right } >= all.map { it.right }.sorted()[all.size * 98 / 100] - 3 * height
                if (close && full) paraShift = all.last().paraId - moved.first().paraId
            }
            all += moved.map { it.copy(lineId = it.lineId + lineShift, paraId = it.paraId + paraShift) }
        }
        return all
    }

    private const val DARK = 150
    private const val MIN_BLANK = 4
    private const val MIN_STRIP = 200
}
