package com.oyshie.banglareader.ocr

import kotlin.math.abs

/** One recognised word and where it is on the photo. */
data class OcrWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float,
    /** Words with the same lineId were found on the same printed line. */
    val lineId: Int,
    /** Words with the same paraId belong to the same paragraph. */
    val paraId: Int,
) {
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/** A paragraph of text in final reading order. */
data class LayoutParagraph(val text: String, val confidence: Int)

data class LayoutResult(
    val paragraphs: List<LayoutParagraph>,
    /** How many columns or pages were cut off at the edge of the photo and left out. */
    val cutOffColumns: Int,
    /** True when many lines of the page touch the photo's left or right edge, so words are missing. */
    val edgeCut: Boolean = false,
    /** Lines left out because the engine was very unsure of them (blur, shadow, picture). */
    val unclearLines: Int = 0,
)

/**
 * Puts the words of a photo into reading order, page by page.
 *
 * What goes wrong without it, on real phone photos of books:
 * - Two facing pages: the OCR engine can join a left-page line with the right-page line beside it.
 * - Sloping or blurry lines: the engine sometimes cuts one printed line into pieces and
 *   lists the pieces far apart, so the end of a line was read several lines later.
 * - A thin strip of the next page at the photo's edge gives only broken half-lines.
 *
 * So this class: finds the gap between pages (a gap that repeats on many lines), splits
 * lines there, puts pieces of the same printed line back together (same height on the
 * page, side by side), orders lines top to bottom, and reads the whole left page before
 * the right page. A narrow cut-off strip is left out and reported instead.
 *
 * Pure Kotlin, so it can be unit tested on a computer.
 */
object PageLayout {

    /** A run of words on one line with no page gap inside. */
    private class Piece(val part: List<OcrWord>) {
        val left get() = part.first().left
        val right get() = part.last().right
        val top get() = part.minOf { it.top }
        val bottom get() = part.maxOf { it.bottom }
        val centerY get() = (top + bottom) / 2
        val height get() = part.map { it.height }.sorted()[part.size / 2]
    }

    /** A printed line, possibly rebuilt from several pieces. */
    private class Line(first: Piece) {
        val pieces = mutableListOf(first)
        val first get() = pieces.minBy { it.left }
        val left get() = pieces.minOf { it.left }
        val right get() = pieces.maxOf { it.right }
    }

    fun arrange(words: List<OcrWord>, imageWidth: Int): LayoutResult {
        if (words.isEmpty() || imageWidth <= 0) return LayoutResult(emptyList(), 0)
        val w = imageWidth.toFloat()

        // 1. Lines in the engine's own order. Words are NOT re-sorted by position: on
        //    blurry or sloping photos some word boxes are too wide, and sorting scrambled lines.
        val lines = words.groupBy { it.lineId }.values.toList()

        // 2. Where does a second page (or column) start? Two kinds of clue:
        //    - a big gap inside a line, when the engine joined both pages' lines;
        //    - a line that starts far from the left margin, when the engine listed the
        //      side page's lines on their own.
        //    A real page start repeats on many lines at about the same x; one-off gaps don't.
        val margin = lines.map { it.first().left }.sorted()[lines.size / 4]
        // A clue is "strong" when it can hardly be anything else than a second column:
        // a gap of over 8% of the photo inside a line, or a line starting a third of the
        // way across. Two strong clues are enough, so a short second column (3 lines on
        // the sample page) is still read on its own instead of mixed into the first.
        val candidates = mutableListOf<Pair<Int, Boolean>>()
        for (line in lines) {
            val gap = bigGap(line)
            for (i in 1 until line.size) {
                val g = line[i].left - line[i - 1].right
                if (g > gap) candidates += line[i].left to (g > 0.08f * w)
            }
            val start = line.first().left
            if (start > margin + 0.1f * w) candidates += start to (start > margin + 0.3f * w)
        }
        candidates.sortBy { it.first }
        val clusters = mutableListOf<MutableList<Int>>()
        val strongIn = mutableListOf<Int>()
        for ((x, strong) in candidates) {
            val last = clusters.lastOrNull()
            if (last != null && x - last.last() <= 0.04f * w) {
                last += x
                if (strong) strongIn[strongIn.lastIndex]++
            } else {
                clusters += mutableListOf(x)
                strongIn += if (strong) 1 else 0
            }
        }
        val needed = maxOf(4f, 0.2f * lines.size)
        // Near the photo's edges a strip of the next page often shows only a few lines,
        // so fewer repeats are enough there.
        val starts = clusters.filterIndexed { k, it ->
            it.size >= needed || strongIn[k] >= 2 ||
                (it.size >= 3 && (it.first() > 0.85f * w || it.last() < 0.2f * w))
        }
            .map { (it.first() - 0.03f * w) to (it.last() + 0.03f * w) }

        // 3. Split lines only at real page gaps.
        val pieces = ArrayList<Piece>()
        for (line in lines) {
            val gap = bigGap(line)
            var start = 0
            for (i in 1 until line.size) {
                val x = line[i].left
                val atPageGap = x - line[i - 1].right > gap && starts.any { p -> x >= p.first && x <= p.second }
                if (atPageGap) {
                    pieces.add(Piece(line.subList(start, i)))
                    start = i
                }
            }
            pieces.add(Piece(line.subList(start, line.size)))
        }

        // 4. Group into columns (pages), left to right.
        val columns = pieces.groupBy { p -> starts.count { st -> p.left.toFloat() >= st.first } }.toSortedMap()

        val paragraphs = mutableListOf<LayoutParagraph>()
        var cut = 0
        var keptLines = 0
        var edgeLines = 0
        var unclear = 0
        for ((_, colPieces) in columns) {
            val left = colPieces.minOf { it.left }
            val right = colPieces.maxOf { it.right }
            val touchesEdge = right > 0.97f * w || left < 0.03f * w
            val narrow = right - left < 0.35f * w
            if (columns.size > 1 && touchesEdge && narrow) {
                cut++
                continue
            }
            val all = rebuildLines(colPieces)
            // A line the engine is very unsure of is nearly always blurred gibberish;
            // reading it aloud only confuses the listener, so it is left out and counted.
            val rebuilt = all.filter { lineConfidence(it) >= MIN_LINE_CONFIDENCE }
            unclear += all.size - rebuilt.size
            keptLines += rebuilt.size
            edgeLines += rebuilt.count { it.left <= 0.01f * w || it.right >= 0.99f * w }

            // 5. Paragraphs: a new one starts where the engine started one.
            var para = mutableListOf<OcrWord>()
            var paraId = Int.MIN_VALUE
            for (line in rebuilt) {
                val id = line.first.part.first().paraId
                if (id != paraId && para.isNotEmpty()) {
                    paragraphs += toParagraph(para)
                    para = mutableListOf()
                }
                paraId = id
                line.pieces.sortedBy { it.left }.forEach { para += it.part }
            }
            if (para.isNotEmpty()) paragraphs += toParagraph(para)
        }
        val edgeCut = keptLines >= 4 && edgeLines * 4 >= keptLines
        return LayoutResult(paragraphs, cut, edgeCut, unclear)
    }

    /**
     * Puts pieces of the same printed line back together, then orders lines top to bottom.
     *
     * Lines on a photo of a book are often curved near the spine, so the end of a line
     * can be two line-heights higher than its start. So a piece is joined where the line
     * it continues actually ends: its first word must start just right of that line's
     * last word, at nearly the same height there.
     */
    private fun rebuildLines(pieces: List<Piece>): List<Line> {
        val lefts = pieces.map { it.left }.sorted()
        val margin = lefts[lefts.size / 5]
        val h = pieces.map { it.height }.sorted()[pieces.size / 2]
        val (starts, rest) = pieces.partition { it.left <= margin + 3 * h }
        val lines = starts.map { Line(it) }.toMutableList()
        for (p in rest.sortedBy { it.left }) {
            val first = p.part.first()
            val home = lines
                .filter { line ->
                    val last = lastWord(line)
                    first.left >= last.right - h && line.pieces.none { q -> p.left < q.right - h && p.right > q.left + h }
                }
                .map { line -> line to abs(expectedY(line, first.left) - cy(first)) }
                .filter { (_, miss) -> miss < 0.6f * h }
                .minByOrNull { it.second }
                ?.first
            if (home != null) home.pieces += p else lines += Line(p)
        }
        // Order by where each line starts: the left end is the least bent part of a line.
        return lines.sortedBy { cy(it.first.part.first()).toInt() }
    }

    private fun cy(w: OcrWord) = (w.top + w.bottom) / 2f

    private fun lastWord(line: Line) = line.pieces.maxBy { it.right }.part.maxBy { it.right }

    /**
     * Where the line would be at [x] if it carried on bending the way its last words do.
     * The slope is fitted to the right-most words of the line and kept small.
     */
    private fun expectedY(line: Line, x: Int): Float {
        val words = line.pieces.flatMap { it.part }.sortedBy { it.right }.takeLast(6)
        val last = words.last()
        if (words.size < 3) return cy(last)
        val mx = words.map { (it.left + it.right) / 2f }.average().toFloat()
        val my = words.map { cy(it) }.average().toFloat()
        var sxy = 0f
        var sxx = 0f
        for (wd in words) {
            val dx = (wd.left + wd.right) / 2f - mx
            sxy += dx * (cy(wd) - my)
            sxx += dx * dx
        }
        val slope = if (sxx > 0f) (sxy / sxx).coerceIn(-0.25f, 0.25f) else 0f
        return cy(last) + slope * (x - (last.left + last.right) / 2f)
    }

    private const val MIN_LINE_CONFIDENCE = 50f

    private fun lineConfidence(line: Line): Float {
        val words = line.pieces.flatMap { it.part }
        val chars = words.sumOf { it.text.length }.coerceAtLeast(1)
        return (words.sumOf { (it.confidence * it.text.length).toDouble() } / chars).toFloat()
    }

    /** A gap more than twice the line's letter height. */
    private fun bigGap(line: List<OcrWord>): Int {
        val heights = line.map { it.height }.sorted()
        return 2 * heights[heights.size / 2]
    }

    private fun toParagraph(words: List<OcrWord>): LayoutParagraph {
        val text = words.joinToString(" ") { it.text }
        val chars = words.sumOf { it.text.length }.coerceAtLeast(1)
        val conf = words.sumOf { (it.confidence * it.text.length).toDouble() } / chars
        return LayoutParagraph(text, conf.toInt().coerceIn(0, 100))
    }
}
