package com.oyshie.banglareader.voice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Button
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchFeedback
import java.util.WeakHashMap

/** A screen that talks by itself, and must be silent while the person speaks. */
interface VoiceScreen {
    /** Two fingers, or a tap beside the buttons, go straight to the text. False when no welcome message is being said. */
    fun skipIntro(): Boolean = false
    fun pauseForVoice()
    /** Back to how it was, just before the button is pressed. */
    fun restoreAfterVoice()
    /** The person has heard enough: it must not go on by itself. */
    fun stayStopped()
    /** After the button was pressed, or when nothing was. */
    fun continueAfterVoice()
}

/**
 * "কথা বলে চালান": the person says a button's name and the app presses that button.
 *
 * It looks at the buttons that are really on the screen, or in the box in front of it, and
 * presses them the way a finger does, so every button does exactly the same either way.
 * It only listens after the person asked for it, for one command at a time. The phone's own
 * speech service turns the sound into words; the app never gets or keeps the sound itself.
 */
class VoiceControl private constructor(private val activity: Activity) {

    private class Choice(val label: String, val names: List<String>, val isCancel: Boolean = false, val press: () -> Unit)

    private val main = Handler(Looper.getMainLooper())
    private val feedback = TouchFeedback(activity)
    private var recognizer: SpeechRecognizer? = null
    private var choices: List<Choice> = emptyList()
    private var askedAgain = 0
    private var language = 0
    private var restarted = false
    private var box: AlertDialog? = null
        get() = field?.takeIf { it.isShowing }
    /** What [box] asks, read out before listening. */
    private var boxQuestion = ""
    private val tooLong = Runnable { notUnderstood(null) }
    private val promptTooLong = Runnable { listen() }

    /** The person pressed "কথা বলে চালান". */
    fun start() {
        current?.cancel()
        when {
            !SpeechRecognizer.isRecognitionAvailable(activity) -> Guide.speak(activity.getString(R.string.bn_voice_none))
            !isAllowed(activity) -> {
                Guide.speak(activity.getString(R.string.bn_voice_permission))
                askedPermission = true
                activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MICROPHONE)
            }
            else -> begin(
                Guide.shorten(activity, "voice", activity.getString(R.string.bn_voice_ask), activity.getString(R.string.bn_voice_ask_short)),
            )
        }
    }

    private var askedPermission = false

    /** The screen is in front again, perhaps because the person answered the phone's question. */
    private fun onScreenShown() {
        if (!askedPermission) return
        askedPermission = false
        if (isAllowed(activity)) start() else Guide.speak(activity.getString(R.string.bn_voice_not_allowed))
    }

    fun onBoxShown(shown: AlertDialog, question: String) {
        box = shown
        boxQuestion = question
    }

    /** Reads out the box that a spoken command opened, and listens for the answer. */
    fun askInBox() {
        if (box == null) return
        current?.cancel()
        choices = findChoices()
        val names = choices.filterNot { it.isCancel }.joinToString("; ") { it.label }
        begin(activity.getString(R.string.bn_voice_box, boxQuestion, names))
    }

    private fun begin(prompt: String) {
        choices = findChoices()
        askedAgain = 0
        restarted = false
        current = this
        (activity as? VoiceScreen)?.pauseForVoice()
        showListening(true)
        ask(prompt)
    }

    /** Listening starts when the question has ended, or the phone would hear the app itself. */
    private fun ask(prompt: String) {
        main.removeCallbacksAndMessages(null)
        Guide.speak(prompt) { if (current === this) main.postDelayed(promptTooLong, 250) }
        main.postDelayed(promptTooLong, 4000L + prompt.length * 130L)
    }

    private fun listen() {
        main.removeCallbacksAndMessages(null)
        if (current !== this) return
        Guide.stop()
        recognizer?.destroy()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGES[language])
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
        if (Build.VERSION.SDK_INT >= 33) {
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(choices.take(40).map { it.label }))
        }
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(activity).also {
                it.setRecognitionListener(Ears(it))
                it.startListening(intent)
            }
            main.postDelayed(tooLong, LISTEN_MS)
        } catch (e: RuntimeException) {
            giveUp(R.string.bn_voice_none)
        }
    }

    private inner class Ears(private val mine: SpeechRecognizer) : RecognitionListener {
        private val active get() = current === this@VoiceControl && recognizer === mine

        override fun onReadyForSpeech(params: Bundle?) {
            if (active) feedback.tapped()
        }

        override fun onResults(results: Bundle?) {
            if (active) onHeard(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty())
        }

        override fun onError(error: Int) {
            if (active) onProblem(error)
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun onProblem(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> notUnderstood(null)
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> giveUp(R.string.bn_voice_internet)
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                if (language < LANGUAGES.lastIndex) {
                    language++
                    listen()
                } else {
                    language = 0
                    giveUp(R.string.bn_voice_no_bangla)
                }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> giveUp(R.string.bn_voice_not_allowed)
            // Busy, or the service was still closing: once more after a moment.
            else -> if (restarted) giveUp(R.string.bn_voice_failed) else {
                restarted = true
                main.removeCallbacksAndMessages(null)
                main.postDelayed(promptTooLong, 600)
            }
        }
    }

    private fun onHeard(heard: List<String>) {
        when (val found = VoiceMatch.find(heard, choices.map { it.names })) {
            is VoiceMatch.Result.Found -> press(choices[found.index])
            is VoiceMatch.Result.Unsure ->
                notUnderstood(activity.getString(R.string.bn_voice_which, choices[found.first].label, choices[found.second].label))
            VoiceMatch.Result.None -> notUnderstood(null)
        }
    }

    private fun notUnderstood(question: String?) {
        if (current !== this) return
        if (++askedAgain > MAX_ASK_AGAIN) giveUp(R.string.bn_voice_give_up)
        else {
            feedback.wrong()
            ask(question ?: activity.getString(R.string.bn_voice_again))
        }
    }

    private fun press(choice: Choice) {
        end()
        feedback.correct()
        val screen = activity as? VoiceScreen
        if (choice.isCancel) {
            screen?.stayStopped()
            choice.press()
            return
        }
        val before = box
        screen?.restoreAfterVoice()
        pressing = true
        try {
            choice.press()
        } finally {
            pressing = false
        }
        // Buttons in a box do their work a moment later.
        main.postDelayed({
            if (activity.isFinishing || current != null) return@postDelayed
            if (box != null && box !== before) askInBox() else screen?.continueAfterVoice()
        }, 150)
    }

    private fun giveUp(message: Int) {
        end()
        feedback.wrong()
        val screen = activity as? VoiceScreen
        Guide.speak(activity.getString(message)) {
            if (current == null && !activity.isFinishing) {
                screen?.restoreAfterVoice()
                screen?.continueAfterVoice()
            }
        }
    }

    /** The person touched the screen instead. */
    fun cancel() {
        if (current !== this) return
        end()
        Guide.stop()
        (activity as? VoiceScreen)?.run { restoreAfterVoice(); continueAfterVoice() }
    }

    private fun end() {
        main.removeCallbacksAndMessages(null)
        current = null
        recognizer?.destroy()
        recognizer = null
        showListening(false)
    }

    private fun showListening(on: Boolean) {
        val button: Button? = box?.findViewById(R.id.voiceCommand) ?: activity.findViewById(R.id.voiceCommand)
        button?.setText(if (on) R.string.voice_listening else R.string.voice_command)
    }

    // ---- What can be pressed now ----

    private fun findChoices(): List<Choice> {
        val found = mutableListOf<Choice>()
        (box?.window ?: activity.window)?.decorView?.let { collect(it, found) }
        // Where the screen has a button to cancel, that one is meant.
        val cancel = activity.getString(R.string.cancel)
        if (found.none { it.label == cancel }) {
            found += Choice(cancel, VoiceNames.CANCEL, isCancel = true) { Guide.speak(activity.getString(R.string.bn_voice_cancelled)) }
        }
        return found
    }

    private fun collect(view: View, into: MutableList<Choice>) {
        if (view.visibility != View.VISIBLE || view.id == R.id.voiceCommand) return
        when {
            view is AdapterView<*> -> collectRows(view, into)
            view is Button -> if (view.isEnabled && view.hasOnClickListeners() && view.text.isNotBlank()) {
                val label = view.text.toString()
                val playing = label == activity.getString(R.string.pause)
                into += Choice(label, listOf(label) + VoiceNames.of(view.id, playing)) { view.performClick() }
                if (view.id == R.id.playPause) {
                    // The voice calls it "চালু বা থামান", so both words are understood: what it does
                    // already, it goes on doing.
                    val other = activity.getString(if (playing) R.string.play else R.string.pause)
                    into += Choice(other, listOf(other) + VoiceNames.of(view.id, !playing)) {
                        if (!playing) Guide.speak(activity.getString(R.string.bn_paused_short))
                    }
                }
            }
            view is ViewGroup -> for (i in 0 until view.childCount) collect(view.getChildAt(i), into)
        }
    }

    /** Rows are also known by their number, and the ones that must be scrolled to work too. */
    private fun collectRows(list: AdapterView<*>, into: MutableList<Choice>) {
        val adapter = list.adapter ?: return
        for (i in 0 until adapter.count) {
            val text = (adapter.getItem(i) as? CharSequence)?.toString()
            val label = activity.getString(R.string.bn_choice_item, i + 1, text ?: activity.getString(R.string.block_actions_title, i + 1))
            val names = listOfNotNull("${i + 1}", activity.getString(R.string.block_actions_title, i + 1), text)
            into += Choice(label, names) {
                val row = list.getChildAt(i - list.firstVisiblePosition) ?: list
                list.performItemClick(row, i, adapter.getItemId(i))
            }
        }
    }

    companion object {
        private val all = WeakHashMap<Activity, VoiceControl>()

        fun of(activity: Activity): VoiceControl = all.getOrPut(activity) { VoiceControl(activity) }

        /** The one that is asking or listening now. */
        private var current: VoiceControl? = null
        val isBusy get() = current != null

        /** True while a spoken command presses a button. */
        var pressing = false
            private set

        /** The person said yes to speaking: the microphone may be used. */
        fun isAllowed(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun onScreenShown(activity: Activity) {
            all[activity]?.onScreenShown()
        }

        fun cancelCurrent() {
            current?.cancel()
        }

        /** Never listen after the person left the screen. */
        fun onScreenLeft(activity: Activity) {
            current?.takeIf { it.activity === activity }?.run {
                end()
                Guide.stop()
            }
        }

        fun onScreenClosed(activity: Activity) {
            all.remove(activity)
        }

        private const val REQ_MICROPHONE = 77
        private const val LISTEN_MS = 15_000L
        private const val MAX_ASK_AGAIN = 2
        private val LANGUAGES = listOf("bn-BD", "bn-IN")
    }
}
