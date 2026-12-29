package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.PageTurn
import com.oyshie.banglareader.ocr.PageTurn.Reading
import com.oyshie.banglareader.ocr.PageTurn.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTurnTest {
    private var reads = 0

    /** [sure] letters for the picture turned by 0, 90, 180 and 270 degrees, out of [letters]. */
    private fun find(vararg sure: Int, letters: Int = 300): Turn {
        reads = 0
        return PageTurn.find { d -> reads++; Reading(letters, sure[d / 90]) }
    }

    @Test fun uprightPageNeedsOneReading() {
        assertEquals(Turn.NONE, find(250, 0, 10, 0))
        assertEquals(1, reads)
    }

    @Test fun upsideDown() = assertEquals(Turn.HALF, find(10, 0, 250, 0))
    @Test fun upsideDownWithSomeLuckyWords() = assertEquals(Turn.HALF, find(87, 0, 437, 6, letters = 600))
    @Test fun sideways() {
        assertEquals(Turn.RIGHT, find(0, 250, 0, 5))
        assertEquals(Turn.LEFT, find(0, 5, 0, 250))
    }

    @Test fun littleOrUnclearTextNeverGivesAWarning() {
        assertEquals(Turn.UNSURE, find(0, 0, 0, 0))
        assertEquals(Turn.UNSURE, find(8, 0, 39, 0))
        assertEquals(Turn.UNSURE, find(60, 0, 90, 0))
        assertEquals(Turn.UNSURE, find(5, 60, 5, 50))
    }

    @Test fun blurryUprightPageIsLeftAlone() = assertEquals(Turn.NONE, find(60, 0, 10, 0))

    @Test fun onlyConfidentLongerWordsCount() {
        val r = PageTurn.reading(listOf("বাংলা" to 90f, "ab" to 95f, "junk" to 40f, "|।" to 99f))
        assertEquals(5, r.sure)
        assertEquals(11, r.letters)
    }

    @Test fun picksThePartWithPrint() {
        val w = 200; val h = 260
        val grey = IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x in 100..190 && y in 10..90 && (x + y) % 3 == 0) 0 else 255 }
        val p = PageTurn.densestPiece(grey, w, h)
        assertTrue("${p.left},${p.top}", p.left >= 90 && p.top <= 12 && p.left + p.side <= w)
    }
}
