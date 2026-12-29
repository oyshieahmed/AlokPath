package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchAnswer
import com.oyshie.banglareader.voice.VoiceControl

/**
 * Shows a box with its own "কথা বলে চালান" button, because a box covers the one on the screen.
 * The voice reading out the choices stops as soon as one is tapped, or the box is closed.
 * @param question what the box asks, read out when a spoken command opened it
 */
fun Activity.showBox(question: String, builder: AlertDialog.Builder, content: View? = null, mayCancel: Boolean = true): AlertDialog {
    val pad = (16 * resources.displayMetrics.density).toInt()
    val button = Button(this, null, 0, R.style.TalkingButton).apply {
        id = R.id.voiceCommand
        minHeight = 4 * pad
        setText(R.string.voice_command)
        setOnClickListener { VoiceControl.of(this@showBox).start() }
    }
    builder.setView(
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            content?.let { addView(it) }
            addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(pad, 0, pad, 0) })
        },
    )
    val box = builder.show()
    VoiceControl.of(this).onBoxShown(box, question)
    box.setOnCancelListener { Guide.stop() }
    box.window?.let { window ->
        window.callback = TouchAnswer(this, window.callback, window, if (mayCancel) { { cancelBox(box) } } else null).also { answer ->
            window.decorView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) = answer.release()
            })
        }
    }
    return box
}

private fun Activity.cancelBox(box: AlertDialog) {
    box.setOnCancelListener { Guide.speak(getString(R.string.bn_voice_cancelled)) }
    box.cancel()
}

/** The "কথা বলে চালান" button at the bottom of a screen. */
fun Activity.setupVoiceButton() {
    val button = findViewById<Button>(R.id.voiceCommand) ?: return
    button.setOnClickListener { VoiceControl.of(this).start() }
}

/** Adds where the speaking button is. */
fun Activity.withVoicePlace(text: String): String = getString(R.string.bn_voice_place) + " " + text
