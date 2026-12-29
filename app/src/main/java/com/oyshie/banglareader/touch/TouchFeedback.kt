package com.oyshie.banglareader.touch

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings

/** One gentle buzz and a bright tone for right; two long buzzes and a low tone for wrong. */
class TouchFeedback(private val context: Context) {

    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    fun correct() {
        vibrate(CORRECT)
        tone?.startTone(ToneGenerator.TONE_PROP_ACK, TONE_MS)
    }

    fun wrong() {
        vibrate(WRONG)
        tone?.startTone(ToneGenerator.TONE_PROP_NACK, TONE_MS)
    }

    /** The tap was felt: helps counting taps, and tells that a photo is coming. */
    fun tapped() = vibrate(TAP)

    /** The app has opened. */
    fun opened() {
        vibrate(CORRECT)
        tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, TONE_MS)
    }

    /** Follows the phone's own touch-vibration setting: if the person turned it off, it stays off. */
    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        val v = vibrator?.takeIf { it.hasVibrator() } ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(
                VibrationEffect.createWaveform(pattern, -1),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
            )
            return
        }
        val allowed = Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        if (!allowed) return
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1)) else v.vibrate(pattern, -1)
    }

    companion object {
        /** Kept for the whole app: making a new one for every screen slows its opening. */
        private val tone: ToneGenerator? by lazy {
            try {
                // The same volume the app's voice uses.
                ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
            } catch (e: RuntimeException) {
                null // The phone has no free sound channel: vibration still works.
            }
        }

        // Wait, buzz, wait, buzz... in milliseconds.
        val CORRECT = longArrayOf(0, 70)
        val TAP = longArrayOf(0, 30)
        val WRONG = longArrayOf(0, 220, 130, 220)
        private const val TONE_VOLUME = 60
        private const val TONE_MS = 250
    }
}
