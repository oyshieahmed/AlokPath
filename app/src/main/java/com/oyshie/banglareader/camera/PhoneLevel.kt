package com.oyshie.banglareader.camera

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.atan2

/**
 * Tells how to hold the phone flat above a book on a table. A photo taken at a slant makes the
 * lines run together at one side, and a person who can't see the screen has no way to notice.
 *
 * Plain Kotlin, so it can be tested on a computer.
 */
object PhoneLevel {

    enum class Tip { TOP_DOWN, TOP_UP, RIGHT_DOWN, RIGHT_UP }

    /**
     * What to do, from the phone's sense of up (x to its right edge, y to its top, z out of the
     * screen). Null when it is flat enough, or so steep that the book is surely not on a table.
     */
    fun tip(x: Float, y: Float, z: Float): Tip? {
        val slant = Math.toDegrees(atan2(hypot(x, y), z).toDouble())
        if (slant < FLAT_ENOUGH || slant > NOT_ON_A_TABLE) return null
        return if (abs(y) >= abs(x)) { if (y > 0) Tip.TOP_DOWN else Tip.TOP_UP } else { if (x > 0) Tip.RIGHT_DOWN else Tip.RIGHT_UP }
    }

    private const val FLAT_ENOUGH = 14.0
    private const val NOT_ON_A_TABLE = 45.0
}
