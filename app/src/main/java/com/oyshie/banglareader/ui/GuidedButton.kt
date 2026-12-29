package com.oyshie.banglareader.ui

import android.content.Context
import com.oyshie.banglareader.R

/**
 * All buttons of the talking home page, from the top to the bottom.
 *
 * The screen and the spoken [introduction] both follow this list, and the voice says exactly
 * what is written on the button, so it can't name a wrong place or a button that isn't there.
 *
 * @param home the same button in [MainActivity], which does the work
 * @param label what is written on it, and what the voice calls it
 */
enum class GuidedButton(val home: Int, val label: Int) {
    PHOTO(R.id.takePhoto, R.string.take_photo),
    CONTINUE(R.id.continueReading, R.string.touch_continue),
    IMAGE(R.id.openImage, R.string.open_image),
    PDF(R.id.openPdf, R.string.open_pdf),
    TYPE(R.id.typeText, R.string.type_text),
    LIBRARY(R.id.library, R.string.library_title),
    SAMPLE(R.id.samplePage, R.string.sample_page),
    HELP(R.id.help, R.string.help_privacy),
    INSTRUCTIONS(R.id.buttonMap, R.string.button_map),
    EXIT(R.id.exitApp, R.string.exit_app),
    /** At the very bottom, where it is easiest to find. */
    VOICE(R.id.voiceCommand, R.string.voice_command);

    companion object {
        /** Every button in its place, then how to use the page. */
        fun introduction(context: Context): String {
            val buttons = entries.mapIndexed { i, b ->
                val place = when (b) {
                    entries.first() -> R.string.bn_touch_top
                    entries.last() -> R.string.bn_touch_bottom
                    else -> R.string.bn_touch_below
                }
                context.getString(place, context.getString(b.label), i + 1)
            }
            return (listOf(context.getString(R.string.bn_touch_intro, entries.size)) + buttons + context.getString(R.string.bn_touch_rule) + context.getString(R.string.bn_touch_voice) + context.getString(R.string.bn_touch_end))
                .joinToString(" ")
        }
    }
}
