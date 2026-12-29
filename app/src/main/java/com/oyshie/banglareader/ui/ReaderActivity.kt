package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.speech.tts.Voice
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.TextSplitter
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.speech.SpeechPlayer
import com.oyshie.banglareader.voice.VoiceScreen
import kotlin.math.roundToInt

/**
 * "Bangla speech playback" with navigation and bookmarks.
 * Reads one part at a time, moves on automatically, and remembers where the person stopped.
 * The text always stays on screen, even when speech is not available.
 */
class ReaderActivity : Activity(), SpeechPlayer.Listener, VoiceScreen {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private lateinit var store: DocumentStore
    private lateinit var doc: ReadingDocument
    private lateinit var player: SpeechPlayer

    private lateinit var titleView: TextView
    private lateinit var positionView: TextView
    private lateinit var statusView: TextView
    private lateinit var textView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var playPause: Button
    private lateinit var installVoice: Button

    private var index = 0
    private var playing = false

    /** The whole text was read to the end; the next play starts again from the top. */
    private var finished = false
    /** Bangla message to speak first, then start reading by itself (after a new photo). */
    private var intro: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)
        setupHomeButton()
        setupVoiceButton()
        store = DocumentStore(this)

        val loaded = intent.getStringExtra(Extras.DOC_ID)?.let { store.load(it) }
        if (loaded == null || loaded.blocks.isEmpty()) {
            finish()
            return
        }
        doc = loaded
        val start = doc.indexOfBlock(intent.getStringExtra(Extras.START_BLOCK_ID))
        index = if (start >= 0) start else doc.resumeIndex()

        titleView = findViewById(R.id.docTitle)
        positionView = findViewById(R.id.position)
        statusView = findViewById(R.id.status)
        textView = findViewById(R.id.blockText)
        scroll = findViewById(R.id.textScroll)
        playPause = findViewById(R.id.playPause)
        installVoice = findViewById(R.id.installVoice)

        playPause.setOnClickListener { togglePlay() }
        findViewById<Button>(R.id.previous).setOnClickListener { go(index - 1) }
        findViewById<Button>(R.id.next).setOnClickListener { go(index + 1) }
        findViewById<Button>(R.id.stop).setOnClickListener {
            stopSpeech(getString(R.string.speech_stopped), brief("stopped", R.string.bn_stopped, R.string.bn_stopped_short))
        }
        findViewById<Button>(R.id.repeat).setOnClickListener { fromStart() }
        findViewById<Button>(R.id.bookmark).setOnClickListener { addBookmark() }
        findViewById<Button>(R.id.bookmarks).setOnClickListener { showBookmarks() }
        findViewById<Button>(R.id.slower).setOnClickListener { changeRate(-0.1f) }
        findViewById<Button>(R.id.faster).setOnClickListener { changeRate(+0.1f) }
        findViewById<Button>(R.id.voice).setOnClickListener { chooseVoice() }
        findViewById<Button>(R.id.buttonMap).setOnClickListener {
            stopSpeech(null)
            val map = getString(R.string.bn_reader_map)
            if (!player.speakNotice(map)) Guide.speak(map)
        }
        findViewById<Button>(R.id.edit).setOnClickListener {
            stopSpeech(null)
            startActivity(Intent(this, ReviewActivity::class.java).putExtra(Extras.DOC_ID, doc.id))
        }
        installVoice.setOnClickListener { openVoiceInstall() }

        intro = if (savedInstanceState == null) {
            listOfNotNull(
                intent.getStringExtra(Extras.INTRO)?.ifEmpty { null },
                // Said every time, or a person who can't see the buttons would not know them.
                // One tap goes straight to the text (see [skipIntro]).
                getString(R.string.bn_skip_map),
                getString(R.string.bn_reader_map),
                getString(R.string.bn_done),
            ).joinToString(" ")
        } else {
            null
        }
        Guide.stop()
        player = newPlayer()
        say(getString(R.string.speech_starting))
        render()
    }

    override fun onRestart() {
        super.onRestart()
        // Back from the edit screen: reload, and stay on the same part if it still exists.
        val currentId = doc.blocks.getOrNull(index)?.id
        val reloaded = store.load(doc.id)
        if (reloaded == null || reloaded.blocks.isEmpty()) {
            finish()
            return
        }
        doc = reloaded
        val i = doc.indexOfBlock(currentId)
        index = if (i >= 0) i else index.coerceIn(0, doc.blocks.lastIndex)
        render()
        // The person may have just installed a Bangla voice.
        if (player.status == SpeechPlayer.Status.NO_BANGLA_VOICE) {
            player.shutdown()
            player = newPlayer()
        }
    }

    override fun onStop() {
        // Never keep talking after the person leaves this screen.
        // That includes the spoken button guide, not only the document.
        introPlaying = false
        heldForVoice = false
        if (::player.isInitialized) {
            player.stop()
            if (playing) {
                playing = false
                updatePlayButton()
            }
        }
        if (::doc.isInitialized) savePosition()
        super.onStop()
    }

    override fun onDestroy() {
        if (::player.isInitialized) player.shutdown()
        super.onDestroy()
    }

    // ---- Speech callbacks ----

    override fun onSpeechStatus(status: SpeechPlayer.Status) {
        installVoice.visibility = View.GONE
        say(when (status) {
            SpeechPlayer.Status.STARTING -> getString(R.string.speech_starting)
            SpeechPlayer.Status.READY -> {
                intro?.let { text ->
                    intro = null
                    playing = true
                    updatePlayButton()
                    introPlaying = player.speakNotice(text)
                }
                getString(R.string.speech_ready)
            }
            SpeechPlayer.Status.NO_BANGLA_VOICE -> {
                installVoice.visibility = View.VISIBLE
                getString(R.string.speech_no_bangla)
            }
            SpeechPlayer.Status.ENGINE_FAILED -> {
                installVoice.visibility = View.VISIBLE
                getString(R.string.speech_failed)
            }
        })
    }

    override fun onBlockFinished(blockIndex: Int) {
        if (blockIndex == SpeechPlayer.NOTICE) {
            // The welcome message ended: start reading the document.
            introPlaying = false
            if (playing) speakCurrent()
            return
        }
        if (!playing || blockIndex != index) return
        if (index < doc.blocks.lastIndex) {
            index++
            savePosition()
            render()
            speakCurrent()
        } else {
            playing = false
            finished = true
            updatePlayButton()
            say(getString(R.string.speech_finished), brief("finished_options", R.string.bn_finished_options, R.string.bn_finished_options_short))
        }
    }

    override fun onSpeechError(blockIndex: Int, message: String) {
        playing = false
        updatePlayButton()
        say(getString(R.string.speech_error, message))
    }

    // ---- Speaking to the app ----

    /** It was reading when the person started to speak. */
    private var heldForVoice = false
    /** [playing] was restored, but nothing is being read yet. */
    private var silent = false
    /** What the pressed button did, said before the reading goes on. */
    private var reply: String? = null

    /** The welcome message, with the places of the buttons, is being said. */
    private var introPlaying = false

    override fun skipIntro(): Boolean {
        if (!introPlaying || !playing) return false
        speakCurrent()
        return true
    }

    override fun pauseForVoice() {
        if (!::player.isInitialized) return
        val wasPlaying = playing || heldForVoice
        introPlaying = false
        reply = null
        player.stop()
        playing = false
        heldForVoice = wasPlaying
        updatePlayButton()
    }

    override fun restoreAfterVoice() {
        if (!heldForVoice) return
        heldForVoice = false
        playing = true
        silent = true
        updatePlayButton()
    }

    override fun stayStopped() {
        heldForVoice = false
    }

    override fun continueAfterVoice() {
        val answer = reply
        reply = null
        val goOn = playing && silent && !isFinishing
        silent = false
        // First what the button did, then the text again.
        if (goOn && (answer == null || !player.speakNotice(answer))) speakCurrent()
    }

    // ---- Controls ----

    private fun togglePlay() {
        if (playing) stopSpeech(getString(R.string.speech_paused), brief("paused", R.string.bn_paused, R.string.bn_paused_short)) else play()
    }

    private fun play() {
        heldForVoice = false
        if (player.status != SpeechPlayer.Status.READY) {
            onSpeechStatus(player.status)
            return
        }
        if (finished && index == doc.blocks.lastIndex) {
            index = 0
            savePosition()
            render()
        }
        finished = false
        playing = true
        updatePlayButton()
        say(getString(R.string.speech_playing))
        speakCurrent()
    }

    /** আবার শুনুন: read the whole text again from the first part. */
    private fun fromStart() {
        player.stop()
        playing = false
        index = 0
        savePosition()
        render()
        finished = false
        play()
    }

    private fun speakCurrent() {
        introPlaying = false
        silent = false
        if (!player.speak(index, doc.blocks[index].text)) {
            playing = false
            updatePlayButton()
            say(getString(R.string.speech_error, ""))
        }
    }

    private fun stopSpeech(message: String?, bangla: String? = null) {
        introPlaying = false
        heldForVoice = false
        player.stop()
        playing = false
        updatePlayButton()
        if (message != null) say(message, bangla)
    }

    private fun go(newIndex: Int) {
        if (newIndex < 0) {
            say(getString(R.string.first_part), brief("first_part", R.string.bn_first_part, R.string.bn_first_part_short))
            return
        }
        if (newIndex > doc.blocks.lastIndex) {
            say(getString(R.string.last_part), brief("last_part", R.string.bn_last_part, R.string.bn_last_part_short))
            return
        }
        index = newIndex
        savePosition()
        render()
        if (playing) {
            say(getString(R.string.jumped_to, index + 1))
            speakCurrent()
        } else {
            say(getString(R.string.jumped_to, index + 1), brief("part", R.string.bn_part, R.string.bn_part_short, index + 1))
        }
    }

    private fun changeRate(delta: Float) {
        val newRate = ((player.rate + delta) * 10).roundToInt() / 10f
        player.rate = newRate
        prefs().edit().putFloat(PREF_RATE, player.rate).apply()
        val msg = getString(R.string.speed_is, (player.rate * 100).roundToInt())
        if (playing && !silent) {
            say(msg)
            speakCurrent() // restart this part at the new speed
        } else {
            say(msg, brief("speed", R.string.bn_speed, R.string.bn_speed_short, (player.rate * 100).roundToInt()))
        }
        findViewById<Button>(R.id.slower).contentDescription = "${getString(R.string.slower)}. $msg"
        findViewById<Button>(R.id.faster).contentDescription = "${getString(R.string.faster)}. $msg"
    }

    private fun addBookmark() {
        val added = doc.addBookmark(doc.blocks[index].id, System.currentTimeMillis())
        if (added) store.save(doc)
        say(
            getString(if (added) R.string.bookmark_added else R.string.bookmark_exists),
            if (added) brief("bookmark_added", R.string.bn_bookmark_added, R.string.bn_bookmark_added_short) else brief("bookmark_exists", R.string.bn_bookmark_exists, R.string.bn_bookmark_exists_short),
        )
    }

    private fun showBookmarks() {
        val marks = doc.bookmarksInOrder()
        if (marks.isEmpty()) {
            say(getString(R.string.no_bookmarks), getString(R.string.bn_no_bookmarks))
            return
        }
        if (playing) stopSpeech(null)
        val labels = marks.map { (_, i) ->
            val b = doc.blocks[i]
            getString(R.string.bookmark_row, b.page, TextSplitter.preview(b.text))
        }.toTypedArray()
        val box = AlertDialog.Builder(this)
            .setTitle(R.string.bookmarks)
            .setItems(labels) { _, which ->
                val (mark, i) = marks[which]
                val markBox = AlertDialog.Builder(this)
                    .setTitle(labels[which])
                    .setPositiveButton(R.string.go_to) { _, _ -> go(i) }
                    .setNeutralButton(R.string.remove) { _, _ ->
                        doc.bookmarks.removeAll { it.id == mark.id }
                        store.save(doc)
                        say(getString(R.string.bookmark_removed), getString(R.string.bn_bookmark_removed))
                    }
                    .setNegativeButton(R.string.cancel, null)
                showBox(labels[which], markBox)
            }
            .setNegativeButton(R.string.cancel, null)
        showBox(getString(R.string.bookmarks), box)
        speakChoices(statusView, getString(R.string.bookmarks), labels.toList())
    }

    /**
     * One list of every voice: Bangla voices first, then English voices. Choosing one
     * says a short sentence in it, so the person hears the difference right away.
     */
    private fun chooseVoice() {
        val bangla = player.banglaVoices()
        val english = player.englishVoices()
        if (player.status != SpeechPlayer.Status.READY || bangla.isEmpty()) {
            say(getString(R.string.voice_none), getString(R.string.voice_none))
            return
        }
        if (bangla.size == 1 && english.size <= 1) {
            say(getString(R.string.voice_only_one), getString(R.string.voice_only_one))
            return
        }
        fun key(name: String?) = name?.removeSuffix("-local")?.removeSuffix("-network")
        fun country(v: Voice) = when (v.locale.country) {
            "BD" -> "বাংলাদেশ"; "IN" -> "ভারত"; "US" -> "আমেরিকা"; "GB" -> "ইংল্যান্ড"; "AU" -> "অস্ট্রেলিয়া"
            else -> v.locale.displayCountry
        }
        val currentBangla = key(player.currentVoiceName)
        val currentEnglish = key(player.currentEnglishVoiceName)
        val choices = bangla.mapIndexed { i, v -> Triple(false, v, getString(R.string.voice_row_bangla, i + 1, country(v))) } +
            english.mapIndexed { i, v -> Triple(true, v, getString(R.string.voice_row_english, i + 1, country(v))) }
        val labels = choices.map { (isEnglish, v, label) ->
            val inUse = key(v.name) == if (isEnglish) currentEnglish else currentBangla
            if (inUse) label + ", " + getString(R.string.voice_current) else label
        }
        if (playing) stopSpeech(null)
        val box = AlertDialog.Builder(this)
            .setTitle(R.string.voice_title)
            .setItems(labels.toTypedArray()) { _, which ->
                // The list may still be being read out, which would hold up the new voice.
                Guide.stop()
                val (isEnglish, v, label) = choices[which]
                if (isEnglish) {
                    player.useEnglishVoice(v)
                    prefs().edit().putString(PREF_EN_VOICE, v.name).apply()
                    say(label)
                    player.speakNotice(getString(R.string.voice_sample_english))
                } else if (player.useVoice(v)) {
                    prefs().edit().putString(PREF_VOICE, v.name).apply()
                    Guide.useVoice(v)
                    say(label)
                    player.speakNotice(getString(R.string.voice_sample_bangla))
                } else {
                    say(getString(R.string.voice_failed))
                }
            }
            .setNegativeButton(R.string.cancel, null)
        showBox(getString(R.string.voice_title), box)
        speakChoices(statusView, getString(R.string.voice_title), labels)
    }

    /**
     * Shows a short message under the title. Screen readers announce it; if the
     * message is the same as before, it is announced again and briefly flashes,
     * so every button press gets a visible and spoken answer.
     */
    private fun say(message: String, bangla: String? = null) {
        // With TalkBack off, nothing on screen is spoken, so say short Bangla feedback
        // ourselves, but never over the document while it is being read.
        if (bangla != null && !Guide.isTalkBackOn(this)) {
            if (!playing) player.speakNotice(bangla) else if (silent) reply = bangla
        }
        if (statusView.text.toString() == message) {
            statusView.announceForAccessibility(message)
        } else {
            statusView.text = message
        }
        statusView.alpha = 0.2f
        statusView.animate().alpha(1f).setDuration(300).start()
    }

    /** What to do next, said in full the first few times and in a few words after that. */
    private fun brief(key: String, full: Int, short: Int, vararg args: Any): String? {
        // With TalkBack on this isn't spoken, so it doesn't count as heard.
        if (Guide.isTalkBackOn(this)) return null
        // The full message tells how to start reading, but it goes on by itself.
        if (playing) return getString(short, *args)
        return Guide.shorten(this, key, getString(full, *args), getString(short, *args))
    }

    // ---- Display ----

    private fun render() {
        val block = doc.blocks[index]
        titleView.text = doc.title
        positionView.text = getString(R.string.position, index + 1, doc.blocks.size, block.page)
        textView.text = block.text
        scroll.scrollTo(0, 0)
        updatePlayButton()
    }

    private fun updatePlayButton() {
        playPause.text = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun savePosition() {
        val id = doc.blocks.getOrNull(index)?.id ?: return
        if (doc.lastBlockId != id) {
            doc.lastBlockId = id
            store.save(doc)
        }
    }

    private fun newPlayer() = SpeechPlayer(this, this, prefs().getString(PREF_VOICE, null), prefs().getString(PREF_EN_VOICE, null)).also {
        it.rate = prefs().getFloat(PREF_RATE, 1.0f)
    }

    private fun prefs() = getSharedPreferences("settings", MODE_PRIVATE)

    // ---- Keyboard ----

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> togglePlay()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!playing) play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (playing) stopSpeech(getString(R.string.speech_paused))
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_S -> stopSpeech(getString(R.string.speech_stopped))
            KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_MEDIA_NEXT -> go(index + 1)
            KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> go(index - 1)
            KeyEvent.KEYCODE_R -> fromStart()
            KeyEvent.KEYCODE_B -> addBookmark()
            KeyEvent.KEYCODE_V -> chooseVoice()
            else -> return super.onKeyUp(keyCode, event)
        }
        return true
    }

    companion object {
        private const val PREF_RATE = "speech_rate"
        private const val PREF_VOICE = "speech_voice"
        private const val PREF_EN_VOICE = "speech_voice_english"
    }
}
