package com.oyshie.banglareader.model

import com.oyshie.banglareader.ocr.PageTilt
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

class PageTiltTest {
    private val print = java.util.Random(7).let { r -> IntArray(9973) { r.nextInt(100) } }

    /** Rows of short dark strokes, like words, turned clockwise by [degrees]. */
    private fun page(degrees: Double, w: Int = 300, h: Int = 400): IntArray {
        val c = cos(Math.toRadians(degrees)); val s = sin(Math.toRadians(degrees))
        return IntArray(w * h) { i ->
            val x = i % w - w / 2.0; val y = i / w - h / 2.0
            val u = x * c + y * s; val v = -x * s + y * c
            val row = floor(v / 14).toInt()
            val inLine = v - row * 14 < 6 && u > -110 && u < 110 && v > -150 && v < 150
            // Uneven letters and word gaps, as in real print.
            val letter = print[Math.floorMod(row * 131 + floor(u / 3).toInt(), print.size)]
            if (inLine && letter < 60) 40 else 210
        }
    }

    @Test fun findsHowCrookedThePageIs() {
        for (d in listOf(0, 5, 12, 25, 40, -8, -20, -40)) assertEquals("$d", d.toFloat(), PageTilt.find(page(d.toDouble()), 300, 400), 2f)
    }

    @Test fun quarterTurnsAreLeftToTheOtherCheck() {
        for (d in listOf(90, 180, 270)) assertEquals("$d", 0f, PageTilt.find(page(d.toDouble()), 300, 400), 2f)
        assertEquals(15f, PageTilt.find(page(195.0), 300, 400), 2f)
    }

    @Test fun noLinesMeansNoTilt() {
        assertEquals(0f, PageTilt.find(IntArray(300 * 400) { 200 }, 300, 400))
        val r = java.util.Random(1)
        assertEquals(0f, PageTilt.find(IntArray(300 * 400) { r.nextInt(256) }, 300, 400))
    }
}
