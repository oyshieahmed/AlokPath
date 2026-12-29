package com.oyshie.banglareader.touch

import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager

/** Long enough to hear the name first, and then tap again. */
const val SECOND_TAP_MS = 4000L

/** A finger that stays down this long is holding, not tapping. */
const val HOLD_MS = 900L

/** How soon the second tap must come. Longer for people who asked Android for more time ("Time to take action"). */
fun secondTapMs(context: Context): Long {
    if (Build.VERSION.SDK_INT < 29) return SECOND_TAP_MS
    val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    val wanted = accessibility.getRecommendedTimeoutMillis(SECOND_TAP_MS.toInt(), AccessibilityManager.FLAG_CONTENT_CONTROLS)
    return if (wanted > SECOND_TAP_MS) 2 * SECOND_TAP_MS else SECOND_TAP_MS
}
