package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.OcrWord
import com.oyshie.banglareader.ocr.PageStrips
import com.oyshie.banglareader.ocr.PageTurn
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageStripsTest {
    private val w = 600
    private val h = 1500

    /** Lines of print, 30 pixels tall, one every 60 pixels. */
    private fun page() = ByteArray(w * h) { i -> (if (i / w % 60 in 10 until 40 && i % w in 50 until 550) 0 else 255).toByte() }

    @Test fun cutsOnlyThroughBlankPaper() {
        val starts = PageStrips.starts(page(), w, h, 3)
        assertEquals(3, starts.size)
        for (y in starts.drop(1)) assertFalse("cut at $y goes through a line", y % 60 in 10 until 40)
    }

    @Test fun aPageWithoutBlankPlacesStaysWhole() {
        assertEquals(listOf(0), PageStrips.starts(ByteArray(w * h), w, h, 3))
        assertEquals(listOf(0), PageStrips.starts(ByteArray(w * h) { -1 }, w, h, 3))
        assertEquals(listOf(0), PageStrips.starts(page(), w, h, 1))
    }

    private fun word(text: String, left: Int, right: Int, top: Int, line: Int, para: Int) =
        OcrWord(text, left, top, right, top + 30, 90f, line, para)

    @Test fun joinedWordsKeepTheirPlaceAndACutParagraphIsWholeAgain() {
        val first = listOf(word("ক", 50, 550, 100, 0, 0), word("খ", 50, 550, 160, 1, 0))
        val second = listOf(word("গ", 50, 300, 10, 0, 0), word("ঘ", 50, 550, 200, 1, 1))
        val all = PageStrips.join(listOf(first, second), listOf(0, 205))
        assertEquals(listOf(100, 160, 215, 405), all.map { it.top })
        assertEquals(listOf(0, 1, 2, 3), all.map { it.lineId })
        assertEquals("the third line goes on with the paragraph", listOf(0, 0, 0, 1), all.map { it.paraId })
    }

    @Test fun aShortLastLineEndsItsParagraph() {
        val first = listOf(word("ক", 50, 550, 100, 0, 0), word("খ", 50, 200, 160, 1, 0))
        val all = PageStrips.join(listOf(first, listOf(word("গ", 50, 550, 10, 0, 0))), listOf(0, 205))
        assertEquals(listOf(0, 0, 1), all.map { it.paraId })
    }

    @Test fun seesWhichWayTheLinesRunAlsoWhenTilted() {
        val n = 300
        for (tilt in listOf(0f, 0.05f, -0.1f)) {
            val lines = IntArray(n * n) { i -> if (Math.floorMod((i / n + i % n * tilt).toInt(), 24) < 10) 40 else 230 }
            val turned = IntArray(n * n) { i -> lines[i % n * n + i / n] }
            assertFalse(PageTurn.linesRunUpAndDown(lines, n))
            assertTrue(PageTurn.linesRunUpAndDown(turned, n))
        }
    }

    @Test fun `a part to look at never reaches past the picture`() {
        assertArrayEquals(intArrayOf(10, 20, 30, 40), PageStrips.inside(10, 20, 30, 40, 100, 100))
        assertArrayEquals(intArrayOf(90, 95, 10, 5), PageStrips.inside(90, 95, 30, 40, 100, 100))
        assertArrayEquals(intArrayOf(0, 0, 25, 35), PageStrips.inside(-5, -5, 30, 40, 100, 100))
        assertArrayEquals(intArrayOf(99, 99, 1, 1), PageStrips.inside(120, 120, 10, 10, 100, 100))
    }
}
