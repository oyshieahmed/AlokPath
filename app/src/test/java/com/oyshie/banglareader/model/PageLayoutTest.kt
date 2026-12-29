package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.OcrWord
import com.oyshie.banglareader.ocr.PageLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class PageLayoutTest {

    /** Builds a line: each pair is (text, left x). Words are 80 px wide, 30 px tall. */
    private fun line(id: Int, para: Int, vararg words: Pair<String, Int>) =
        words.map { (t, x) -> OcrWord(t, x, id * 50, x + 80, id * 50 + 30, 90f, id, para) }

    @Test
    fun twoFullPagesAreReadLeftPageFirst() {
        val words = (0 until 6).flatMap { i ->
            // Left page words at 100..400, right page words at 1100..1400 on the same line.
            line(i, if (i < 3) 0 else 1, "L$i" to 100, "l$i" to 200, "R$i" to 1100, "r$i" to 1200)
        }
        val result = PageLayout.arrange(words, 1500)
        assertEquals(0, result.cutOffColumns)
        assertEquals(
            listOf("L0 l0 L1 l1 L2 l2", "L3 l3 L4 l4 L5 l5", "R0 r0 R1 r1 R2 r2", "R3 r3 R4 r4 R5 r5"),
            result.paragraphs.map { it.text },
        )
    }

    @Test
    fun cutOffStripAtTheEdgeIsLeftOutAndReported() {
        val words = (0 until 6).flatMap { i ->
            line(i, 0, "a$i" to 50, "b$i" to 150, "c$i" to 250, "x$i" to 1400) // x = edge of facing page
        }
        val result = PageLayout.arrange(words, 1500)
        assertEquals(1, result.cutOffColumns)
        assertEquals(listOf((0 until 6).joinToString(" ") { "a$it b$it c$it" }), result.paragraphs.map { it.text })
    }

    @Test
    fun pieceOfALineListedLaterIsPutBackInPlace() {
        // The engine listed the end of line 0 ("e0 f0") after line 1.
        val words = line(0, 0, "a0" to 50, "b0" to 150) + line(1, 0, "a1" to 50, "b1" to 150, "c1" to 250) +
            line(0, 0, "e0" to 300, "f0" to 400).map { it.copy(lineId = 2) }
        val result = PageLayout.arrange(words, 1500)
        assertEquals(listOf("a0 b0 e0 f0 a1 b1 c1"), result.paragraphs.map { it.text })
    }

    @Test
    fun sidePageLinesListedSeparatelyAreLeftOut() {
        // The engine listed the strip of the next page (x = 1400) as lines of their own.
        val main = (0 until 8).flatMap { i -> line(i, 0, "a$i" to 50, "b$i" to 150, "c$i" to 250) }
        val strip = (0 until 8).flatMap { i -> line(i, 1, "x$i" to 1400).map { it.copy(lineId = 100 + i) } }
        val result = PageLayout.arrange(main + strip, 1500)
        assertEquals(1, result.cutOffColumns)
        assertEquals(false, result.paragraphs.any { it.text.contains("x") })
    }

    @Test
    fun oneOffGapInsideASinglePageDoesNotSplitIt() {
        val words = line(0, 0, "a" to 50, "b" to 150, "c" to 700) + line(1, 0, "d" to 50, "e" to 150, "f" to 250)
        val result = PageLayout.arrange(words, 1500)
        assertEquals(listOf("a b c d e f"), result.paragraphs.map { it.text })
        assertEquals(0, result.cutOffColumns)
    }

    /**
     * A photo of an open English book (two pages side by side), read by the engine
     * on the desktop. The whole left page must come before the right page.
     */
    @Test
    fun englishTwoPageSpreadReadsLeftPageThenRight() {
        val tsv = javaClass.classLoader!!.getResourceAsStream("english_spread.tsv")!!.bufferedReader().readLines()
        val words = tsv.drop(1).map { it.split('\t') }
            .filter { it.size >= 12 && it[0] == "5" && it[11].isNotBlank() }
            .map {
                val (block, par, ln) = Triple(it[2].toInt(), it[3].toInt(), it[4].toInt())
                val l = it[6].toInt(); val t = it[7].toInt()
                OcrWord(it[11], l, t, l + it[8].toInt(), t + it[9].toInt(), it[10].toFloat(),
                    block * 10000 + par * 100 + ln, block * 100 + par)
            }
        val width = 2540
        val text = PageLayout.arrange(words, width).paragraphs.joinToString(" ") { it.text }
        val left = text.indexOf("A Visit to the Library")
        val leftEnd = text.indexOf("return my book on time")
        val right = text.indexOf("The Old Banyan Tree")
        val rightEnd = text.indexOf("take its place")
        assert(left in 0 until leftEnd) { text }
        assert(leftEnd < right && right < rightEnd) { text }
        // No right-page words mixed into the left page.
        assert(!text.substring(0, right).contains("banyan")) { text }
    }

    private fun loadTsv(name: String): List<OcrWord> =
        javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().readLines()
            .drop(1).map { it.split('\t') }
            .filter { it.size >= 12 && it[0] == "5" && it[11].isNotBlank() }
            .map {
                val (block, par, ln) = Triple(it[2].toInt(), it[3].toInt(), it[4].toInt())
                val l = it[6].toInt(); val t = it[7].toInt()
                OcrWord(it[11], l, t, l + it[8].toInt(), t + it[9].toInt(), it[10].toFloat(),
                    block * 10000 + par * 100 + ln, block * 100 + par)
            }

    /** The app's own sample page: a 3-line right column must not be mixed into the left one. */
    @Test
    fun shortSecondColumnIsReadAfterTheFirst() {
        val text = PageLayout.arrange(loadTsv("bangla_sample.tsv"), 2000).paragraphs.joinToString(" ") { it.text }
        val leftEnd = text.indexOf("পড়বে")
        val right = text.indexOf("দৃষ্টি")
        assert(leftEnd in 0 until right) { text }
        assert(text.indexOf("রাজধানী") < right) { text }
        assert(text.indexOf("English") > right) { text }
    }
}
