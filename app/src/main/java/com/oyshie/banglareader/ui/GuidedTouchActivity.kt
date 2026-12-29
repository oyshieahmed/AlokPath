package com.oyshie.banglareader.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.HOLD_MS
import com.oyshie.banglareader.touch.TapReader
import com.oyshie.banglareader.touch.TouchFeedback
import com.oyshie.banglareader.touch.secondTapMs
import com.oyshie.banglareader.voice.VoiceControl

/**
 * The talking home page. All its buttons are on one screen that never scrolls, so each one
 * always has the same place. Every time the person comes here, the voice says how to use the
 * page and where each button is. One tap says a button's name, two taps open it, and a finger
 * held down plays the introduction again (see [TapReader]).
 *
 * This screen only reports what was chosen; [MainActivity] opens it by pressing its own
 * button of the same name. It is never used with TalkBack: TalkBack receives the touches
 * first and gives two taps its own meaning, so this screen closes itself and the list of
 * ordinary buttons in [MainActivity] is used.
 */
class GuidedTouchActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private val buttons = GuidedButton.entries
    private lateinit var views: List<Button>
    private lateinit var message: TextView
    private lateinit var taps: TapReader
    private lateinit var feedback: TouchFeedback
    private val timer = Handler(Looper.getMainLooper())
    private val accessibility by lazy { getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager }
    private val talkBackChanged = AccessibilityManager.TouchExplorationStateChangeListener { on ->
        if (on) leaveForTalkBack()
    }
    private var notice: String? = null
    /** Two fingers were used, so lifting them says nothing. */
    private var hushed = false

    private val heldDown = Runnable {
        if (taps.isResting) {
            taps.reset()
            release()
            explain()
        }
    }

    /** For a person who missed the introduction, or does not know that the screen can be tapped. */
    private val remind = Runnable {
        if (!VoiceControl.isBusy) Guide.speak(getString(R.string.bn_touch_remind))
    }

    private fun explain(vararg before: String?) {
        timer.removeCallbacks(remind)
        val text = before.filterNot { it.isNullOrBlank() } + GuidedButton.introduction(this)
        Guide.speak(text.joinToString(" ")) { timer.postDelayed(remind, REMIND_AFTER_MS) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guided_touch)
        message = findViewById(R.id.touchMessage)
        views = buildButtons()
        // Fingers handled below never reach these. They are for a keyboard, Switch Access and
        // other helpers, which press a button directly.
        views.forEachIndexed { i, b -> b.setOnClickListener { choose(i) } }
        taps = TapReader(MAX_MOVE_DP * resources.displayMetrics.density, secondTapMs(this))
        feedback = TouchFeedback(this)
        Guide.init(this)
        if (savedInstanceState == null) notice = intent.getStringExtra(EXTRA_NOTICE)
    }

    private fun buildButtons(): List<Button> {
        val list = findViewById<LinearLayout>(R.id.touchRows)
        return buttons.map { b ->
            val first = b == GuidedButton.PHOTO
            val view = Button(this, null, 0, R.style.TalkingButton)
            view.text = getString(b.label)
            view.tag = b
            view.id = b.home
            if (first || b == GuidedButton.VOICE) view.setTypeface(view.typeface, Typeface.BOLD)
            if (Build.VERSION.SDK_INT >= 26) {
                // Long names, or a large system font, still fit inside the button.
                view.setAutoSizeTextTypeUniformWithConfiguration(14, if (first) 26 else 20, 1, TypedValue.COMPLEX_UNIT_SP)
            }
            list.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, 0, if (first) 1.6f else if (b == GuidedButton.VOICE) 1.3f else 1f))
            view
        }
    }

    override fun onStart() {
        super.onStart()
        accessibility.addTouchExplorationStateChangeListener(talkBackChanged)
        if (Guide.isTalkBackOn(this)) {
            leaveForTalkBack()
            return
        }
        Guide.onTrouble = { trouble -> message.text = getString(trouble) }
        val rule = getString(if (isMuted()) R.string.touch_muted else R.string.touch_rule)
        message.text = if (Guide.isReady) rule else getString(R.string.touch_voice_starting)
        Guide.onSpeaking = { message.text = rule }
        // In full every time this screen appears, also when the phone was locked in between.
        val welcome = if (Guide.justOpened) getString(R.string.bn_touch_welcome) else null
        // Heard at once, while the voice may still be starting.
        if (Guide.justOpened) feedback.opened()
        Guide.justOpened = false
        explain(welcome, notice)
        notice = null
    }

    /** With the sound turned down nobody would hear the voice, so at least the screen says so. */
    private fun isMuted() =
        (getSystemService(AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    override fun onPause() {
        // Half a double tap must not open anything later.
        forgetTouches()
        super.onPause()
    }

    override fun onStop() {
        Guide.onTrouble = null
        Guide.onSpeaking = null
        accessibility.removeTouchExplorationStateChangeListener(talkBackChanged)
        super.onStop()
    }

    /** All touches on this screen are read here, so a single tap can't open anything by itself. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (isFinishing) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) VoiceControl.cancelCurrent()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                timer.removeCallbacks(remind)
                hushed = false
                val button = buttonAt(event)
                taps.down(button, event.rawX, event.rawY)
                button?.let { views[it].isPressed = true }
                timer.postDelayed(heldDown, maxOf(HOLD_MS, ViewConfiguration.getLongPressTimeout().toLong()))
            }
            MotionEvent.ACTION_MOVE -> taps.move(event.rawX, event.rawY)
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two fingers: the person has heard enough.
                taps.secondFinger()
                hushed = true
                feedback.tapped()
                Guide.stop()
            }
            MotionEvent.ACTION_UP -> {
                timer.removeCallbacks(heldDown)
                release()
                val result = taps.up(buttonAt(event), event.rawX, event.rawY, event.eventTime)
                if (!hushed) when (result) {
                    is TapReader.Result.Name -> {
                        feedback.correct()
                        val name = getString(R.string.bn_touch_name, getString(buttons[result.button].label))
                        // Before the voice has started, a tap must not replace the introduction.
                        if (Guide.isReady) Guide.speak(name) else explain(name)
                    }
                    is TapReader.Result.Open -> choose(result.button)
                    TapReader.Result.Outside -> {
                        feedback.wrong()
                        Guide.stop()
                    }
                    TapReader.Result.Nothing -> Unit
                }
            }
            MotionEvent.ACTION_CANCEL -> forgetTouches()
        }
        return true
    }

    private fun release() = views.forEach { it.isPressed = false }

    private fun buttonAt(event: MotionEvent): Int? {
        val place = IntArray(2)
        return views.indexOfFirst { v ->
            v.getLocationOnScreen(place)
            event.rawX >= place[0] && event.rawX < place[0] + v.width &&
                event.rawY >= place[1] && event.rawY < place[1] + v.height
        }.takeIf { it >= 0 }
    }

    private fun forgetTouches() {
        timer.removeCallbacksAndMessages(null)
        taps.reset()
        release()
    }

    private fun choose(button: Int) {
        if (isFinishing) return
        feedback.correct()
        val chosen = buttons[button]
        when {
            chosen == GuidedButton.INSTRUCTIONS -> explain()
            chosen == GuidedButton.VOICE -> VoiceControl.of(this).start()
            chosen == GuidedButton.CONTINUE && DocumentStore(this).newest() == null ->
                Guide.speak(getString(R.string.bn_touch_nothing_read))
            else -> leave(RESULT_CHOSEN, chosen)
        }
    }

    private fun leaveForTalkBack() {
        if (!isFinishing) leave(RESULT_TALKBACK)
    }

    private fun leave(result: Int, chosen: GuidedButton? = null) {
        forgetTouches()
        Guide.stop()
        setResult(result, chosen?.let { Intent().putExtra(EXTRA_CHOSEN, it.name).putExtra(EXTRA_BY_VOICE, VoiceControl.pressing) })
        finish()
    }

    companion object {
        /** Something to say before the instructions, such as "no photo was taken". */
        const val EXTRA_NOTICE = "notice"
        /** The name of the chosen [GuidedButton]. */
        const val EXTRA_CHOSEN = "chosen"
        /** It was chosen by speaking, so a box that opens now is answered by speaking too. */
        const val EXTRA_BY_VOICE = "by_voice"

        const val RESULT_CHOSEN = RESULT_FIRST_USER + 1
        const val RESULT_TALKBACK = RESULT_FIRST_USER + 2

        private const val REMIND_AFTER_MS = 12_000L
        private const val MAX_MOVE_DP = 32f
    }
}
