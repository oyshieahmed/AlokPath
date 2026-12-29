package com.oyshie.banglareader.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.oyshie.banglareader.model.TextSplitter
import java.util.Locale

/**
 * Speaks one block at a time with the phone's Bangla text-to-speech voice.
 * All callbacks arrive on the main thread.
 */
class SpeechPlayer(
    context: Context,
    private val listener: Listener,
    /** Name of the Bangla voice the person chose earlier, if any. */
    private val preferredVoice: String? = null,
    /** Name of the English voice the person chose earlier, if any. */
    private val preferredEnglishVoice: String? = null,
) : TextToSpeech.OnInitListener {

    enum class Status { STARTING, READY, NO_BANGLA_VOICE, ENGINE_FAILED }

    interface Listener {
        fun onSpeechStatus(status: Status)
        /** The block finished playing to the end (not stopped). */
        fun onBlockFinished(blockIndex: Int)
        fun onSpeechError(blockIndex: Int, message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)

    var status = Status.STARTING
        private set

    /** Each new speak or stop gets a new number, so late callbacks from older speech are ignored. */
    @Volatile
    private var generation = 0

    var rate: Float = 1.0f
        set(value) {
            field = value.coerceIn(MIN_RATE, MAX_RATE)
            tts.setSpeechRate(field)
        }

    override fun onInit(result: Int) {
        if (result != TextToSpeech.SUCCESS) {
            post { setStatus(Status.ENGINE_FAILED) }
            return
        }
        val locale = LOCALES.firstOrNull { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
        if (locale == null || tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            post { setStatus(Status.NO_BANGLA_VOICE) }
            return
        }
        tts.setSpeechRate(rate)
        preferredVoice?.let { name -> banglaVoices().firstOrNull { it.name == name }?.let { tts.voice = it } }
        banglaVoice = tts.voice
        englishVoice = findEnglishVoice()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                val u = Utterance.parse(utteranceId) ?: return
                if (u.isLast) post { if (u.generation == generation) listener.onBlockFinished(u.block) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = onError(utteranceId, -1)

            override fun onError(utteranceId: String?, errorCode: Int) {
                val u = Utterance.parse(utteranceId) ?: return
                post {
                    if (u.generation == generation) {
                        generation++
                        tts.stop()
                        listener.onSpeechError(u.block, errorText(errorCode))
                    }
                }
            }
        })
        post { setStatus(Status.READY) }
    }

    /** Starts speaking [text] as block number [blockIndex], replacing anything playing. */
    fun speak(blockIndex: Int, text: String): Boolean {
        if (status != Status.READY) return false
        val gen = ++generation
        // English sentences are read with an English voice, Bangla ones with the Bangla voice.
        val chunks = languageRuns(TextSplitter.forSpeech(text)).flatMap { (english, run) ->
            // The first sentence goes alone, so the voice doesn't wait for a whole paragraph.
            TextSplitter.speechChunks(run, MAX_CHUNK).map { english to it }
        }.let { all ->
            val (english, first) = all.firstOrNull() ?: return@let all
            val sentences = TextSplitter.sentences(first)
            if (sentences.size < 2) all
            else listOf(english to sentences[0], english to sentences.drop(1).joinToString(" ")) + all.drop(1)
        }
        if (chunks.isEmpty()) {
            post { if (gen == generation) listener.onBlockFinished(blockIndex) }
            return true
        }
        chunks.forEachIndexed { i, (english, chunk) ->
            val id = Utterance(gen, blockIndex, i, chunks.size).id
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            useLanguage(english)
            if (tts.speak(chunk, mode, null, id) != TextToSpeech.SUCCESS) {
                generation++
                tts.stop()
                return false
            }
        }
        return true
    }

    private var banglaVoice: Voice? = null
    private var englishVoice: Voice? = null
    private var speakingEnglish = false

    /** Switches between the Bangla and the English voice; the choice is kept by each queued sentence. */
    private fun useLanguage(english: Boolean) {
        val target = if (english) englishVoice else banglaVoice
        if (english == speakingEnglish || target == null) return
        try {
            tts.voice = target
            speakingEnglish = english
        } catch (e: Exception) {
            // Keep the current voice.
        }
    }

    /** An offline English voice, Indian English first (closest to how English is read in Bangladesh). */
    private fun findEnglishVoice(): Voice? =
        englishVoices().let { list -> list.firstOrNull { it.name == preferredEnglishVoice } ?: list.firstOrNull() }

    /**
     * English voices ready on this phone that work without internet, one copy of
     * each, Indian and American English first. At most 6, so the spoken list stays short.
     */
    fun englishVoices(): List<Voice> = try {
        tts.voices.orEmpty()
            .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            .filter { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
            .filterNot { it.name.endsWith("-language") }
            .sortedWith(compareBy({ it.locale.country != "IN" }, { it.locale.country != "US" }, { it.locale.country != "GB" }, { it.name }))
            .distinctBy { it.name.removeSuffix("-local").removeSuffix("-network") }
            .take(6)
    } catch (e: Exception) {
        emptyList()
    }

    val currentEnglishVoiceName: String? get() = englishVoice?.name

    /** Uses [voice] for English sentences from now on. */
    fun useEnglishVoice(voice: Voice) {
        englishVoice = voice
        speakingEnglish = false // switch again before the next English sentence
    }

    /**
     * Splits text into runs of sentences that are mostly English or mostly Bangla.
     * A Bangla sentence with a few English words stays Bangla.
     */
    private fun languageRuns(text: String): List<Pair<Boolean, String>> {
        if (englishVoice == null) return listOf(false to text)
        val runs = mutableListOf<Pair<Boolean, String>>()
        for (sentence in TextSplitter.sentences(text)) {
            val last = runs.lastOrNull()
            // A sentence with no letters (a number, a sign) keeps the voice it is among.
            val hasLetters = sentence.any { it.isLetter() && it !in '\u09E6'..'\u09EF' }
            val english = if (!hasLetters && last != null) last.first else isEnglish(sentence)
            if (last != null && last.first == english) runs[runs.lastIndex] = english to (last.second + " " + sentence)
            else runs += english to sentence
        }
        return runs.ifEmpty { listOf(false to text) }
    }

    /** Bangla voices ready on this phone: offline voices first. */
    /**
     * The Bangla voices that really sound different. Google's engine lists each voice
     * twice (an offline and an online copy, like "bn-bd-x-ban-local" and
     * "bn-bd-x-ban-network") plus a "bn-BD-language" alias; those are one voice, so
     * only the offline copy is kept.
     */
    fun banglaVoices(): List<Voice> = try {
        val all = tts.voices.orEmpty()
            .filter { it.locale.language == "bn" || it.locale.language == "ben" }
            .filter { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
            .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { it.locale.country != "BD" }, { it.name }))
        val real = all.filterNot { it.name.endsWith("-language") }.ifEmpty { all }
        real.distinctBy { it.name.removeSuffix("-local").removeSuffix("-network") }
    } catch (e: Exception) {
        emptyList()
    }

    /** Name of the voice in use, or null if the engine doesn't say. */
    val currentVoiceName: String? get() = try { tts.voice?.name } catch (e: Exception) { null }

    /** Switches to [voice]. Takes effect from the next thing spoken. */
    fun useVoice(voice: Voice): Boolean {
        val ok = tts.setVoice(voice) == TextToSpeech.SUCCESS
        if (ok) {
            banglaVoice = voice
            speakingEnglish = false
        }
        return ok
    }

    /** Speaks a short spoken message (not part of the document). Finishes with block index [NOTICE]. */
    fun speakNotice(text: String): Boolean = speak(NOTICE, text)

    /** Stops speech right away. No finished callback follows. */
    fun stop() {
        generation++
        tts.stop()
    }

    fun shutdown() {
        generation++
        tts.stop()
        tts.shutdown()
    }

    private fun setStatus(s: Status) {
        status = s
        listener.onSpeechStatus(s)
    }

    private fun post(block: () -> Unit) {
        main.post(block)
    }

    private fun errorText(code: Int) = when (code) {
        TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT ->
            "বাংলা কণ্ঠের ইন্টারনেট দরকার, কিন্তু সংযোগ পাওয়া যায়নি।"
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "বাংলা কণ্ঠ এখনো ডাউনলোড হচ্ছে।"
        TextToSpeech.ERROR_OUTPUT -> "ফোন শব্দ বাজাতে পারেনি।"
        else -> "কথা বলার ব্যবস্থা এই অংশটি পড়তে পারেনি।"
    }

    private data class Utterance(val generation: Int, val block: Int, val chunk: Int, val total: Int) {
        val id get() = "$generation:$block:$chunk:$total"
        val isLast get() = chunk == total - 1

        companion object {

            fun parse(id: String?): Utterance? {
                val p = id?.split(":")?.mapNotNull { it.toIntOrNull() } ?: return null
                return if (p.size == 4) Utterance(p[0], p[1], p[2], p[3]) else null
            }
        }
    }

    companion object {
        /** Block index used for spoken messages. */
        const val NOTICE = -1
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.0f
        private const val MAX_CHUNK = 1000
        private val LOCALES = listOf(Locale("bn", "BD"), Locale("bn", "IN"), Locale("bn"))

        /** More than 60% of the letters are English letters. */
        fun isEnglish(sentence: String): Boolean {
            val latin = sentence.count { it in 'A'..'Z' || it in 'a'..'z' }
            // Bangla digits and stray signs in an English sentence don't make it Bangla.
            val bangla = sentence.count { it in '\u0980'..'\u09FF' && it !in '\u09E6'..'\u09EF' && it != '\u09F7' }
            return latin > 0 && latin > 1.5 * bangla
        }
    }
}
