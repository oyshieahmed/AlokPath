package com.oyshie.banglareader.camera

import com.oyshie.banglareader.camera.BookWatch.Say
import com.oyshie.banglareader.camera.FrameAdvisor.Advice
import com.oyshie.banglareader.ocr.PageTurn.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookWatchTest {
    private val w = BookWatch()

    private fun check(now: Long, found: Turn): Say {
        assertTrue(w.startCheck(Advice.GOOD, now))
        return w.result(found, now)
    }

    @Test fun looksOnlyAtStillReadablePicturesAndOneAtATime() {
        for (a in listOf(Advice.NO_PAGE, Advice.TOO_DARK, Advice.HOLD_STILL)) assertFalse(w.startCheck(a, 1000))
        assertTrue(w.startCheck(Advice.MOVE_LEFT, 1000))
        assertFalse(w.startCheck(Advice.GOOD, 9000))
    }

    @Test fun warnsAtOnceAndSaysWhenTheBookIsRight() {
        assertEquals(Say.WRONG_WAY, check(1000, Turn.HALF))
        assertTrue(w.turningBook(2000))
        assertEquals("not again in the middle of the message", Say.NOTHING, check(2000, Turn.HALF))
        assertEquals("sideways while being turned", Say.NOTHING, check(3000, Turn.LEFT))
        assertEquals(Say.RIGHT_NOW, check(4000, Turn.NONE))
        assertFalse(w.turningBook(4001))
        assertTrue(w.surelyRight(4001))
        assertFalse("too long ago", w.surelyRight(4000 + BookWatch.STILL_TRUE_MS))
    }

    @Test fun rightBookIsPhotographedQuicklyAndWithoutAWord() {
        assertEquals(Say.NOTHING, check(1000, Turn.NONE))
        assertFalse(w.readyForPhoto(1000, 2000))
        assertTrue(w.readyForPhoto(1000, 2500))
    }

    @Test fun unknownNeverHoldsThePhotoForLong() {
        assertFalse(w.readyForPhoto(1000, 3000))
        assertTrue(w.readyForPhoto(1000, 5000))
        assertEquals(Say.NOTHING, check(1000, Turn.UNSURE))
        assertTrue(w.readyForPhoto(1000, 5000))
        assertFalse(w.surelyRight(1000))
    }

    @Test fun wrongBookIsNotPhotographedUntilWarnedEnough() {
        var now = 1000L
        repeat(BookWatch.MAX_WARNINGS) {
            assertEquals(Say.WRONG_WAY, check(now, Turn.HALF))
            assertFalse(w.readyForPhoto(1000, now + 5000))
            now += BookWatch.REPEAT_WARNING_MS
        }
        assertEquals("enough warnings", Say.NOTHING, check(now, Turn.HALF))
        assertTrue(w.readyForPhoto(1000, now + 1))
    }

    @Test fun takingTheBookAwayForgetsTheAnswer() {
        check(1000, Turn.HALF)
        w.startCheck(Advice.NO_PAGE, 2000)
        w.startCheck(Advice.NO_PAGE, 2000 + BookWatch.PAGE_GONE_MS + 1)
        assertNull(w.turn)
    }
}
