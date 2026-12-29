package com.oyshie.banglareader.touch

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.AdapterView
import android.widget.Button
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.voice.VoiceControl
import com.oyshie.banglareader.voice.VoiceScreen
import kotlin.math.hypot

/**
 * Makes every screen, and every box, work like the home page: one tap says a button's name,
 * two taps press it, with the "right" sound and a buzz. A tap beside the buttons, or one with
 * two fingers, makes the voice stop. Where something can be cancelled, one finger held down
 * anywhere cancels it, so nobody has to search for that button. Scrolling and text fields
 * work as always.
 *
 * Not used with TalkBack, which has its own taps and sounds.
 */
class TouchAnswer(
    private val activity: Activity,
    private val screen: Window.Callback,
    /** The activity's own window, or that of a box in front of it. */
    private val window: Window = activity.window,
    /** What a finger held down cancels; null when there is nothing to cancel. */
    private val cancel: (() -> Unit)? = (activity as? Cancellable)?.let { it::cancelByHolding },
) : Window.Callback by screen {

    /** A screen with something that can be cancelled. */
    interface Cancellable {
        fun cancelByHolding()
    }

    /** A button, or a row of a list. */
    private class Target(val view: View, val row: Int, val name: String, val press: () -> Unit)

    private val feedback = TouchFeedback(activity)
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop
    private val main = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var downY = 0f
    private var tap = false
    private var named: Target? = null
    /** No second tap came, so what was being read stays stopped. */
    private val forget = Runnable {
        named = null
        (activity as? VoiceScreen)?.stayStopped()
    }

    private val held = Runnable {
        if (!tap || cancel == null) return@Runnable
        tap = false
        val now = SystemClock.uptimeMillis()
        // The button under the finger must not think that it is still pressed.
        val lift = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        screen.dispatchTouchEvent(lift)
        lift.recycle()
        feedback.correct()
        main.removeCallbacks(forget)
        named = null
        cancel.invoke()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (Guide.isTalkBackOn(activity)) return screen.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                VoiceControl.cancelCurrent()
                tap = true
                downX = event.rawX
                downY = event.rawY
                main.removeCallbacks(held)
                // Holding a finger on a text field selects text there.
                if (cancel != null && !isField(window.decorView, downX, downY)) main.postDelayed(held, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> if (hypot(event.rawX - downX, event.rawY - downY) > slop) tap = false
            MotionEvent.ACTION_CANCEL -> tap = false
            // Only the second finger counts: a third one must not stop what the second one started.
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                tap = false
                if ((activity as? VoiceScreen)?.skipIntro() == true) {
                    feedback.correct()
                } else {
                    feedback.tapped()
                    hush()
                }
            }
            MotionEvent.ACTION_UP -> if (tap) {
                tap = false
                val target = targetAt(window.decorView, event.rawX, event.rawY)
                if (target != null) {
                    // The button itself must not see this tap; it is pressed below, or not at all.
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    screen.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    onTap(target)
                    return true
                }
                if ((activity as? VoiceScreen)?.skipIntro() == true) {
                    feedback.correct()
                    return screen.dispatchTouchEvent(event)
                }
                if (isField(window.decorView, event.rawX, event.rawY)) feedback.correct() else feedback.wrong()
                hush()
            }
        }
        return screen.dispatchTouchEvent(event)
    }

    private fun onTap(target: Target) {
        feedback.correct()
        val reader = activity as? VoiceScreen
        val again = named?.let { it.view === target.view && it.row == target.row } == true
        main.removeCallbacks(forget)
        named = null
        val pauses = target.view.id == R.id.playPause && target.name == activity.getString(R.string.pause)
        if (again || pauses) {
            // Pausing never needs a second tap.
            Guide.stop()
            reader?.restoreAfterVoice()
            target.press()
            reader?.continueAfterVoice()
            return
        }
        reader?.pauseForVoice()
        named = target
        main.postDelayed(forget, secondTapMs(activity))
        Guide.speak(
            Guide.shorten(activity, "taps", activity.getString(R.string.bn_touch_name, target.name), target.name),
        )
    }

    private fun hush() {
        main.removeCallbacks(forget)
        Guide.stop()
        (activity as? VoiceScreen)?.pauseForVoice()
        forget.run()
    }

    fun release() {
        main.removeCallbacks(forget)
        main.removeCallbacks(held)
    }

    private fun isOver(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val at = IntArray(2).also { view.getLocationOnScreen(it) }
        return x >= at[0] && y >= at[1] && x < at[0] + view.width && y < at[1] + view.height
    }

    private fun targetAt(view: View, x: Float, y: Float): Target? {
        if (!isOver(view, x, y)) return null
        if (view is AdapterView<*>) {
            val row = (0 until view.childCount).firstOrNull { isOver(view.getChildAt(it), x, y) } ?: return null
            val child = view.getChildAt(row)
            val position = view.firstVisiblePosition + row
            val text = (view.adapter?.getItem(position) as? CharSequence)?.toString()
                ?: activity.getString(R.string.block_actions_title, position + 1)
            return Target(view, position, text) { view.performItemClick(child, position, view.adapter.getItemId(position)) }
        }
        if (view is Button) {
            if (!view.isEnabled || !view.hasOnClickListeners()) return null
            return Target(view, -1, view.text.toString()) { view.performClick() }
        }
        if (view !is ViewGroup) return null
        return (view.childCount - 1 downTo 0).firstNotNullOfOrNull { targetAt(view.getChildAt(it), x, y) }
    }

    /** A place to type in. */
    private fun isField(view: View, x: Float, y: Float): Boolean = isOver(view, x, y) &&
        (view is android.widget.EditText || view is ViewGroup && (0 until view.childCount).any { isField(view.getChildAt(it), x, y) })
}
