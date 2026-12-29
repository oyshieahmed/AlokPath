package com.oyshie.banglareader.touch

import kotlin.math.hypot

/**
 * The tap rules of the talking home page, kept apart from Android so they can be tested.
 * The first tap on a button says its name; a second tap on the same button soon after opens it.
 */
class TapReader(private val maxMove: Float, private val secondTapMs: Long) {

    sealed interface Result {
        /** Say what this button is. */
        data class Name(val button: Int) : Result
        data class Open(val button: Int) : Result
        /** The finger was beside the buttons. */
        object Outside : Result
        /** Not a touch to answer, for example the end of a long press. */
        object Nothing : Result
    }

    private var fingerDown = false
    private var tap = false
    private var downButton: Int? = null
    private var downX = 0f
    private var downY = 0f
    private var named: Int? = null
    private var namedAt = 0L

    /** True while one finger rests in place, so a long press may still be recognised. */
    val isResting get() = fingerDown && tap

    fun down(button: Int?, x: Float, y: Float) {
        fingerDown = true
        tap = true
        downButton = button
        downX = x
        downY = y
    }

    fun move(x: Float, y: Float) {
        if (hypot(x - downX, y - downY) > maxMove) tap = false
    }

    /** A second finger touched the screen: this is not a tap. */
    fun secondFinger() {
        tap = false
    }

    /** The finger was lifted over [button]. After sliding, it only names the button, and never opens it. */
    fun up(button: Int?, x: Float, y: Float, now: Long): Result {
        if (!fingerDown) return Result.Nothing
        move(x, y)
        fingerDown = false
        val again = tap && button == downButton && button == named && now - namedAt <= secondTapMs
        named = if (tap && !again) button else null
        namedAt = now
        return when {
            button == null -> Result.Outside
            again -> Result.Open(button)
            else -> Result.Name(button)
        }
    }

    /** Forgets everything: after a long press, or when the person leaves the page. */
    fun reset() {
        fingerDown = false
        tap = false
        named = null
    }
}
