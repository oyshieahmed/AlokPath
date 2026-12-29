package com.oyshie.banglareader.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.BlockSource
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.SourceType
import com.oyshie.banglareader.model.TextSplitter

/** Lets the person type or paste text and listen to it. Useful when there is no printed page. */
class TypeTextActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_type_text)
        setupHomeButton()
        setupVoiceButton()
        val title = findViewById<EditText>(R.id.title)
        val text = findViewById<EditText>(R.id.text)
        val status = findViewById<TextView>(R.id.status)
        Guide.init(this)
        if (savedInstanceState == null) {
            Guide.tellShortening(status, "type", withVoicePlace(getString(R.string.bn_type_open)), getString(R.string.bn_type_open_short))
        }

        findViewById<Button>(R.id.paste).setOnClickListener {
            val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            if (pasted.isNullOrBlank()) {
                status.text = getString(R.string.clipboard_empty)
                Guide.tell(status, getString(R.string.bn_clipboard_empty))
            } else {
                text.text.insert(text.selectionStart.coerceAtLeast(0), pasted)
                text.requestFocus()
                Guide.tell(status, getString(R.string.bn_pasted))
            }
        }

        findViewById<Button>(R.id.save).setOnClickListener {
            val paragraphs = TextSplitter.paragraphs(text.text.toString())
            if (paragraphs.isEmpty()) {
                status.text = getString(R.string.text_empty)
                Guide.tell(status, getString(R.string.bn_text_empty))
                text.requestFocus()
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            val doc = ReadingDocument(
                title = title.text.toString().trim().ifEmpty { getString(R.string.doc_title_typed, formatDate(now)) },
                createdAt = now,
                sourceType = SourceType.TYPED,
            )
            // One part per sentence, so Next and Previous move sentence by sentence.
            paragraphs.flatMap { TextSplitter.sentences(it) }.forEach {
                doc.blocks.add(ReadingBlock(page = 1, text = it, confidence = 100, source = BlockSource.TYPED, reviewed = true))
            }
            DocumentStore(this).save(doc)
            startActivity(Intent(this, ReaderActivity::class.java).putExtra(Extras.DOC_ID, doc.id))
            finish()
        }
    }
}
