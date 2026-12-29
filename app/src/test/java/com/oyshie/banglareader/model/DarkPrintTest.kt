package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.DarkPrint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkPrintTest {
    private val w = 960
    private val h = 1200

    private fun stroke(x: Int, y: Int) = y % 40 < 22 && x % 12 < 4

    /** A page of letter-like strokes; [colours] gives paper and ink for each height. */
    private fun page(shade: (Int) -> Int = { 0 }, colours: (y: Int) -> Pair<Int, Int>) = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        val (paper, ink) = colours(y)
        val v = if (x in 80..880 && stroke(x, y)) ink else paper
        (v - shade(x)).coerceIn(0, 255)
    }

    @Test fun ordinaryPagesAreNotTouched() {
        for ((paper, ink) in listOf(250 to 10, 200 to 60, 110 to 20)) {
            val p = page { paper to ink }
            assertSame(p, DarkPrint.fix(p, w, h))
        }
    }

    @Test fun whitePageInHeavyShadowIsNotTouched() {
        val p = page(shade = { it * 150 / w }) { 230 to 40 }
        assertSame(p, DarkPrint.fix(p, w, h))
    }

    @Test fun blackPageBecomesWhite() {
        val p = page { 10 to 240 }
        val out = DarkPrint.fix(p, w, h)
        for (y in 200..1000 step 7) for (x in 200..800 step 5) assertEquals(255 - p[y * w + x], out[y * w + x])
    }

    @Test fun onlyTheDarkBoxOnAWhitePageIsTurned() {
        val p = page { y -> if (y in 480..760) 20 to 240 else 245 to 15 }
        val out = DarkPrint.fix(p, w, h)
        for (x in 200..800 step 5) {
            for (y in listOf(100, 300, 420, 830, 1100)) assertEquals("paper $x,$y", p[y * w + x], out[y * w + x])
            for (y in listOf(520, 600, 700)) assertEquals("box $x,$y", 255 - p[y * w + x], out[y * w + x])
        }
    }

    @Test fun darkTableAroundAPageIsNotTouched() {
        val p = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if (x < 200 || y > 1000) 25 + (x * 7 + y * 3) % 9 else if (x in 260..900 && stroke(x, y)) 20 else 220
        }
        val out = DarkPrint.fix(p, w, h)
        assertTrue(p.contentEquals(out))
    }
}
