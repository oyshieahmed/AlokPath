package com.oyshie.banglareader.touch

import com.oyshie.banglareader.touch.TapReader.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class TapReaderTest {
    private val r = TapReader(maxMove = 30f, secondTapMs = 1500)

    private fun tap(button: Int?, at: Long): Result {
        r.down(button, 10f, 10f)
        return r.up(button, 12f, 11f, at)
    }

    @Test fun firstTapNamesSecondOpens() {
        assertEquals(Result.Name(3), tap(3, 1000))
        assertEquals(Result.Open(3), tap(3, 1600))
        assertEquals("a third tap starts again", Result.Name(3), tap(3, 1700))
    }

    @Test fun aLateSecondTapOnlyNamesAgain() {
        tap(3, 1000)
        assertEquals(Result.Name(3), tap(3, 2600))
        assertEquals(Result.Open(3), tap(3, 3000))
    }

    @Test fun anotherButtonIsNamedNotOpened() {
        tap(3, 1000)
        assertEquals(Result.Name(4), tap(4, 1200))
        assertEquals(Result.Open(4), tap(4, 1400))
    }

    @Test fun besideTheButtons() {
        tap(3, 1000)
        assertEquals(Result.Outside, tap(null, 1200))
        assertEquals("starts again", Result.Name(3), tap(3, 1300))
    }

    @Test fun slidingOrTwoFingersNeverOpen() {
        tap(3, 1000)
        r.down(3, 10f, 10f); r.move(200f, 10f)
        assertEquals(Result.Name(3), r.up(3, 10f, 10f, 1200))
        assertEquals(Result.Name(3), tap(3, 1300))
        r.down(3, 10f, 10f); r.secondFinger()
        assertEquals(Result.Name(3), r.up(3, 10f, 10f, 1400))
    }

    @Test fun afterALongPressNothingHappens() {
        r.down(3, 10f, 10f); r.reset()
        assertEquals(Result.Nothing, r.up(3, 10f, 10f, 2000))
        assertEquals(Result.Name(3), tap(3, 2100))
    }
}
