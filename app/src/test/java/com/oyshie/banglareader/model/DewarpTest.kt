package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.Dewarp
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DewarpTest {

    private val w = 1200
    private val h = 1600

    /** White page with 20 "lines" of dashes (like words) that bend by [bend] pixels. */
    private fun page(bend: Float): IntArray {
        val img = IntArray(w * h) { 235 }
        for (line in 0 until 20) {
            val base = 150 + line * 65
            for (x in 100 until 1100) {
                if ((x / 12) % 6 == 5) continue // gaps between "words"
                val t = (x - 100) / 1000f
                val y0 = base + (bend * t * t).toInt()
                for (y in y0 until y0 + 16) img[y * w + x] = 20
            }
        }
        return img
    }

    /** How far, on average, a line's ink centre moves between its start and its end. */
    private fun drift(img: IntArray): Float {
        var total = 0f
        for (line in 0 until 20) {
            val base = 150 + line * 65
            fun centre(x: Int): Float {
                var s = 0f; var n = 0
                for (y in base - 20 until base + 80) if (img[y * w + x] < 128) { s += y; n++ }
                return if (n == 0) 0f else s / n
            }
            total += kotlin.math.abs(centre(1090) - centre(110))
        }
        return total / 20
    }

    @Test fun flatPageIsLeftAlone() {
        val img = page(0f)
        assertSame(img, Dewarp.straighten(img, w, h))
    }

    @Test fun bentLinesBecomeStraighter() {
        val img = page(40f)
        val out = Dewarp.straighten(img, w, h)
        assertTrue("before ${drift(img)}, after ${drift(out)}", drift(out) < drift(img) / 3)
    }
}
