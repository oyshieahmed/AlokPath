package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.ReadingDocument

/** Lists saved documents. Each can be listened to, checked, renamed or deleted. */
class LibraryActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private lateinit var store: DocumentStore
    private lateinit var list: ListView
    private lateinit var status: TextView
    private lateinit var empty: TextView
    private var docs: List<ReadingDocument> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        setupHomeButton()
        setupVoiceButton()
        store = DocumentStore(this)
        list = findViewById(R.id.list)
        status = findViewById(R.id.status)
        empty = findViewById(R.id.empty)
        list.setOnItemClickListener { _, _, position, _ -> showActions(docs[position]) }
        Guide.init(this)
        announceOnOpen = savedInstanceState == null
    }

    /** Said once when the screen opens, after the list is loaded. */
    private var announceOnOpen = false

    override fun onResume() {
        super.onResume()
        refresh()
        if (announceOnOpen) {
            announceOnOpen = false
            if (docs.isEmpty()) {
                Guide.tell(status, getString(R.string.bn_library_empty))
            } else {
                Guide.tellShortening(
                    status, "library",
                    withVoicePlace(getString(R.string.bn_library_open, docs.size)), getString(R.string.bn_library_open_short, docs.size),
                )
            }
        }
    }

    private fun refresh() {
        docs = store.list()
        empty.visibility = if (docs.isEmpty()) View.VISIBLE else View.GONE
        val rows = docs.map { d ->
            val extra = buildList {
                if (d.uncertainCount > 0) add(getString(R.string.library_row_uncertain, d.uncertainCount))
                if (!d.complete) add(getString(R.string.library_row_incomplete))
            }.joinToString(" ")
            (getString(R.string.library_row, d.title, d.blocks.size, d.pageCount, formatDate(d.updatedAt)) + " " + extra).trim()
        }
        list.adapter = ArrayAdapter(this, R.layout.item_document, rows)
    }

    private fun showActions(d: ReadingDocument) {
        val actions = listOf(
            getString(R.string.listen) to {
                startActivity(Intent(this, ReaderActivity::class.java).putExtra(Extras.DOC_ID, d.id))
            },
            getString(R.string.review_edit) to {
                startActivity(Intent(this, ReviewActivity::class.java).putExtra(Extras.DOC_ID, d.id))
            },
            getString(R.string.rename) to {
                editTextDialog(getString(R.string.rename), d.title, multiLine = false) { t ->
                    if (t.isNotBlank()) {
                        d.title = t.trim()
                        store.save(d)
                        refresh()
                        status.text = getString(R.string.saved)
                    }
                }
            },
            getString(R.string.delete) to {
                confirm(getString(R.string.confirm_delete_doc, d.title), getString(R.string.delete)) {
                    store.delete(d.id)
                    refresh()
                    status.text = getString(R.string.doc_deleted)
                }
            },
        )
        speakChoices(status, d.title, actions.map { it.first })
        val box = AlertDialog.Builder(this)
            .setTitle(d.title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(R.string.cancel, null)
        showBox(d.title, box)
    }
}
