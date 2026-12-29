package com.oyshie.banglareader.ui

import android.app.Activity
import com.oyshie.banglareader.R
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.util.TypedValue
import android.widget.EditText
import android.widget.FrameLayout
import java.text.DateFormat
import java.util.Date

/** Names of the values passed between screens. */
object Extras {
    const val DOC_ID = "doc_id"
    const val START_BLOCK_ID = "start_block_id"
    const val KIND = "kind"
    const val TITLE = "title"
    /** Bangla message to speak before reading starts automatically. */
    const val INTRO = "intro"
    /** What was wrong with the last photo, as the name of a [com.oyshie.banglareader.camera.FrameAdvisor.Advice]. */
    const val PROBLEM = "problem"
    /** Set when a photo that can't be read should lead straight back to the camera. */
    const val MAY_RETRY = "may_retry"
    /** The guided camera already made sure that the page is the right way up. */
    const val TURN_CHECKED = "turn_checked"
    /** Where the guided camera saves its photo. */
    const val OUTPUT_PATH = "output_path"
}

fun formatDate(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, java.util.Locale.forLanguageTag("bn-BD")).format(Date(millis))

/** Asks a yes/no question before something that can't be undone. */
fun Activity.confirm(message: String, yesLabel: String, onYes: () -> Unit) {
    val box = AlertDialog.Builder(this)
        .setMessage(message)
        .setPositiveButton(yesLabel) { _, _ -> onYes() }
        .setNegativeButton(R.string.cancel, null)
    showBox(message, box)
}

/** Shows a dialog with a text box. [onSave] gets the new text. */
fun Activity.editTextDialog(
    title: String,
    initial: String,
    multiLine: Boolean,
    onSave: (String) -> Unit,
) {
    val input = EditText(this).apply {
        setText(initial)
        setSelection(initial.length)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        contentDescription = title
        inputType = if (multiLine) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        if (multiLine) minLines = 4
    }
    val pad = (16 * resources.displayMetrics.density).toInt()
    val frame = FrameLayout(this).apply {
        setPadding(pad, pad / 2, pad, 0)
        addView(input)
    }
    val box = AlertDialog.Builder(this)
        .setTitle(title)
        .setPositiveButton(com.oyshie.banglareader.R.string.save) { _, _ -> onSave(input.text.toString()) }
        .setNegativeButton(R.string.cancel, null)
    showBox(title, box, frame)
}

/** Opens the phone's screen for downloading a Bangla voice, or speech settings as a fallback. */
fun Activity.openVoiceInstall(): Boolean {
    for (intent in listOf(
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
        Intent("com.android.settings.TTS_SETTINGS"),
    )) {
        try {
            startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    return false
}

/**
 * Formats numbers on screen with Bangla digits (০১২…) whatever the phone's language is.
 * The text itself is already Bangla; this only changes how %d numbers are written.
 */
fun banglaNumbers(base: android.content.Context): android.content.Context {
    val config = android.content.res.Configuration(base.resources.configuration)
    config.setLocale(java.util.Locale.forLanguageTag("bn-BD"))
    return base.createConfigurationContext(config)
}

/** Reads out a pop-up list of choices, numbered from the top, for people who can't see it. */
fun Activity.speakChoices(anchor: android.view.View, title: String, items: List<String>) {
    val list = items.mapIndexed { i, item -> getString(com.oyshie.banglareader.R.string.bn_choice_item, i + 1, item) }.joinToString("; ")
    com.oyshie.banglareader.speech.Guide.tell(anchor, getString(com.oyshie.banglareader.R.string.bn_choices, title, list))
}

/**
 * Wires the মূল পাতা button at the top of a screen: it closes this screen (and any
 * between it and home) and opens the home page, which then says where it is.
 */
fun Activity.setupHomeButton() {
    val button = findViewById<android.widget.Button>(R.id.goHome) ?: return
    button.contentDescription = getString(R.string.go_home_description)
    button.setOnClickListener {
        startActivity(
            android.content.Intent(this, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_CAME_HOME, true),
        )
        finish()
    }
}
