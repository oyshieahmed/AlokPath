package com.oyshie.banglareader.camera

import com.oyshie.banglareader.camera.FrameAdvisor.Advice
import com.oyshie.banglareader.ocr.PageTurn.Turn

/**
 * Decides when to look at the live picture for an upside down or sideways book, when to
 * warn about it, and when a photo may be taken by itself. Times are in milliseconds.
 *
 * Plain Kotlin, so the rules can be tested on a computer. Not thread safe: the camera
 * screen uses it from one thread only.
 */
class BookWatch {

    enum class Say { NOTHING, WRONG_WAY, RIGHT_NOW }

    /** The last clear answer about the book in view; null when not known. */
    var turn: Turn? = null
        private set
    private var turnSeenAt = 0L
    private var checking = false
    private var nextCheckAt = 0L
    private var warnedAt = Long.MIN_VALUE / 2
    private var warnings = 0
    private var noPageSince = 0L

    /** True when this frame should be checked. The caller must then report to [result]. */
    fun startCheck(advice: Advice, now: Long): Boolean {
        if (advice == Advice.NO_PAGE) {
            if (noPageSince == 0L) noPageSince = now
            // The book was taken away: the next page may lie differently.
            if (now - noPageSince > PAGE_GONE_MS) turn = null
        } else {
            noPageSince = 0L
        }
        val readable = advice != Advice.NO_PAGE && advice != Advice.TOO_DARK && advice != Advice.HOLD_STILL
        if (!readable || checking || now < nextCheckAt) return false
        checking = true
        return true
    }

    fun result(found: Turn, now: Long): Say {
        checking = false
        val before = turn
        when (found) {
            Turn.UNSURE -> {
                nextCheckAt = now + UNSURE_GAP_MS
                return Say.NOTHING // keep the last clear answer
            }
            Turn.NONE -> {
                turn = Turn.NONE
                turnSeenAt = now
                nextCheckAt = now + FINE_GAP_MS
                return if (before != null && before != Turn.NONE) Say.RIGHT_NOW else Say.NOTHING
            }
            else -> {
                turn = found
                nextCheckAt = now + WRONG_GAP_MS
                // A new answer may come sooner than a repeated one, but not in the middle of a turn.
                val gap = if (found == before) REPEAT_WARNING_MS else CHANGED_WARNING_MS
                if (warnings >= MAX_WARNINGS || now - warnedAt < gap) return Say.NOTHING
                warnings++
                warnedAt = now
                return Say.WRONG_WAY
            }
        }
    }

    /** While the person listens to the warning and turns the book, other advice stays quiet. */
    fun turningBook(now: Long): Boolean = wrongWay && now - warnedAt < TIME_TO_TURN_MS

    /** The book is known to lie upside down or sideways. */
    val wrongWay: Boolean get() = turn != null && turn != Turn.NONE

    /** Seen lying right only a moment ago, so the photo needs no second check. */
    fun surelyRight(now: Long): Boolean = turn == Turn.NONE && now - turnSeenAt < STILL_TRUE_MS

    /** May the photo be taken by itself, with the page in view and still since [goodSince]? */
    fun readyForPhoto(goodSince: Long, now: Long): Boolean {
        val good = now - goodSince
        return when {
            good < GOOD_FOR_MS -> false
            turn == Turn.NONE -> true
            // Warned enough: take the photo anyway. The reading screen turns the page itself.
            wrongWay -> warnings >= MAX_WARNINGS && now - warnedAt > REPEAT_WARNING_MS
            // Still checking, or the check can't tell: never keep the person waiting long.
            else -> good >= WAIT_FOR_CHECK_MS
        }
    }

    companion object {
        /** The frame must stay good this long before the photo is taken by itself. */
        const val GOOD_FOR_MS = 1500L
        const val WAIT_FOR_CHECK_MS = 4000L
        const val MAX_WARNINGS = 3
        const val REPEAT_WARNING_MS = 11_000L
        const val CHANGED_WARNING_MS = 5000L
        const val STILL_TRUE_MS = 6000L
        /** Long enough to hear the message. */
        const val TIME_TO_TURN_MS = 9000L
        const val PAGE_GONE_MS = 1000L
        /** A book lying wrong is looked at again at once, so turning it is noticed quickly. */
        private const val WRONG_GAP_MS = 300L
        private const val UNSURE_GAP_MS = 1200L
        private const val FINE_GAP_MS = 2500L
    }
}
