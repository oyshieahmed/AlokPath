package com.oyshie.banglareader.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.View
import android.view.accessibility.AccessibilityManager
import com.oyshie.banglareader.R
import com.oyshie.banglareader.model.TextSplitter
import com.oyshie.banglareader.voice.VoiceControl
import java.util.Locale

/**
 * Spoken guidance in Bangla for people who can't see the screen.
 *
 * - With TalkBack on, TalkBack already reads screen messages, so the guide stays
 *   quiet and only updates the on-screen message (to avoid two voices at once).
 * - With TalkBack off, the guide speaks the Bangla message itself.
 */
object Guide {

    private var tts: TextToSpeech? = null
    private var ready = false
    /** The voice can speak now. On a slow phone it needs some seconds after the app has opened. */
    val isReady get() = ready
    /** The person just came into the app, and hasn't heard its name yet. */
    var justOpened = false
    /** Said as soon as the voice has started. */
    private var pending: String? = null
    private var app: Context? = null
    private var locale: Locale? = null
    private var restarts = 0
    private val main = Handler(Looper.getMainLooper())

    /** Told, with a message for the screen, when this phone can't speak Bangla. */
    var onTrouble: ((message: Int) -> Unit)? = null
    /** Told when the voice is really heard. */
    var onSpeaking: (() -> Unit)? = null

    fun init(context: Context) {
        app = context.applicationContext
        if (tts == null) start()
    }

    private fun start() {
        ready = false
        var engine: TextToSpeech? = null
        // The answer can come before the constructor has returned, so it is handled afterwards.
        engine = TextToSpeech(app) { status -> main.post { engine?.let { if (it === tts) started(it, status) } } }
        tts = engine
    }

    private fun started(engine: TextToSpeech, status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            restart()
            return
        }
        val found = listOf(Locale("bn", "BD"), Locale("bn", "IN"), Locale("bn"))
            .firstOrNull { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
        if (found == null) {
            // Some phones offer Bangla only a moment after the voice has started.
            restart()
            return
        }
        locale = found
        engine.language = found
        useOfflineVoice(engine, app!!)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                main.post {
                    restarts = 0
                    main.removeCallbacks(notHeard)
                    onSpeaking?.invoke()
                }
            }
            override fun onDone(id: String?) {
                main.post {
                    if (id == utterance) after?.also { after = null }?.invoke()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                main.post { if (engine === tts && id?.startsWith(utterance) == true) voiceFailed(engine) }
            }
        })
        ready = true
        pending?.let { speakNow(it) }
    }

    /** The chosen voice could not speak: try the phone's usual Bangla voice, once for each message. */
    private fun voiceFailed(engine: TextToSpeech) {
        val text = lastText ?: return
        if (triedAgain) {
            onTrouble?.invoke(R.string.touch_no_voice)
            return
        }
        triedAgain = true
        // Late errors about the sentences of the first try must not count for this one.
        utterance = "guide${++count}."
        engine.language = locale ?: return
        say(engine, text)
    }

    /** The voice accepted a message but said nothing for a long time: start it again. */
    private val notHeard = Runnable {
        lastText?.let {
            pending = it
            restart()
        }
    }

    /** Sentence by sentence: a slow phone then starts to speak after preparing only the first one. */
    private fun say(engine: TextToSpeech, text: String): Boolean {
        val parts = TextSplitter.sentences(text).ifEmpty { listOf(text) }
        parts.forEachIndexed { i, part ->
            val id = if (i == parts.lastIndex) utterance else "${utterance}part"
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (engine.speak(part, mode, null, id) != TextToSpeech.SUCCESS) return false
        }
        return true
    }

    private var lastText: String? = null
    private var triedAgain = false
    private var count = 0
    private var utterance = ""
    /** Done once the current message has been spoken to its end. */
    private var after: (() -> Unit)? = null

    /** The phone's voice did not start, or was closed by the phone: start it again, a few times. */
    private fun restart() {
        tts?.shutdown()
        tts = null
        ready = false
        if (restarts >= MAX_RESTARTS) {
            restarts = 0
            onTrouble?.invoke(R.string.touch_no_voice)
            return
        }
        restarts++
        main.postDelayed({ if (tts == null) start() }, RESTART_AFTER_MS)
    }

    private const val MAX_RESTARTS = 3
    private const val RESTART_AFTER_MS = 700L
    private const val NOT_HEARD_MS = 10_000L

    /**
     * The phone's default Bangla voice can be an online one, which waits for the
     * internet before it says anything. An offline voice starts speaking at once.
     * The voice the user chose on the reading screen is used when it works offline.
     */
    private fun useOfflineVoice(engine: TextToSpeech, context: Context) {
        try {
            val chosen = context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("speech_voice", null)
            val offline = engine.voices.orEmpty()
                .filter { it.locale.language == "bn" || it.locale.language == "ben" }
                .filter { !it.isNetworkConnectionRequired }
                .filter { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
                .sortedWith(compareBy({ it.name != chosen }, { it.locale.country != "BD" }, { it.name }))
            offline.firstOrNull()?.let { engine.voice = it }
        } catch (e: Exception) {
            // Keep the default voice.
        }
    }

    /** The person chose another Bangla voice: the whole app speaks with it from now on. */
    fun useVoice(voice: Voice) {
        if (ready) tts?.voice = voice
    }

    fun isTalkBackOn(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        return am?.isEnabled == true && am.isTouchExplorationEnabled
    }

    /**
     * Gives feedback: [screenText] is shown (and read by TalkBack if it is on);
     * [banglaSpeech] is spoken by the app when TalkBack is off.
     */
    fun tell(view: View, banglaSpeech: String) {
        // While the microphone is open the app must not talk into it.
        if (isTalkBackOn(view.context) || VoiceControl.isBusy) return
        speak(banglaSpeech)
    }

    /** The first few times the full message, after that the short one. [key] names the counter. */
    fun shorten(context: Context, key: String, full: String, short: String): String {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val heard = prefs.getInt("heard_$key", 0)
        if (heard >= FULL_TIMES) return short
        prefs.edit().putInt("heard_$key", heard + 1).apply()
        return full
    }

    /** Like [tell], but shorter once the person has heard the full message a few times. */
    fun tellShortening(view: View, key: String, full: String, short: String) {
        if (isTalkBackOn(view.context)) return
        speak(shorten(view.context, key, full, short))
    }

    private const val FULL_TIMES = 3

    /** False while the app is in the background: nothing is spoken then. */
    @Volatile var appVisible = true

    fun speak(text: String, then: (() -> Unit)? = null) {
        if (!appVisible) return
        utterance = "guide${++count}."
        after = then
        pending = text
        if (ready) speakNow(text) else if (tts == null && app != null) start()
    }

    /** Silence, also for a message that still waits for the voice to start. */
    fun stop() {
        pending = null
        lastText = null
        after = null
        main.removeCallbacks(notHeard)
        if (ready) tts?.stop()
    }

    private fun speakNow(text: String) {
        lastText = text
        triedAgain = false
        if (tts?.let { say(it, text) } == true) {
            pending = null
            main.removeCallbacks(notHeard)
            main.postDelayed(notHeard, NOT_HEARD_MS)
        } else {
            restart() // [pending] is said when the voice is back
        }
    }
}
