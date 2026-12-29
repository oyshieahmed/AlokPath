package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.ReadingDocument

/**
 * "OCR and reading-order review": shows every part of the document in reading
 * order, marks parts the OCR engine was unsure about, and lets the person fix
 * the text, change the order, join or delete parts before listening.
 */
class ReviewActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private lateinit var store: DocumentStore
    private lateinit var doc: ReadingDocument
    private lateinit var list: ListView
    private lateinit var summary: TextView
    private lateinit var titleView: TextView
    private val adapter = BlockAdapter()
    /** Where "Next part to check" searches from. */
    private var cursor = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_review)
        setupHomeButton()
        setupVoiceButton()
        store = DocumentStore(this)
        list = findViewById(R.id.blocks)
        summary = findViewById(R.id.summary)
        titleView = findViewById(R.id.docTitle)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> showActions(position) }

        findViewById<Button>(R.id.listen).setOnClickListener { listenFrom(null) }
        Guide.init(this)
        if (savedInstanceState == null) {
            Guide.tellShortening(summary, "review", withVoicePlace(getString(R.string.bn_review_open)), getString(R.string.bn_review_open_short))
        }
        findViewById<Button>(R.id.nextUncertain).setOnClickListener { nextUncertain() }
        findViewById<Button>(R.id.rename).setOnClickListener {
            editTextDialog(getString(R.string.rename), doc.title, multiLine = false) { t ->
                if (t.isNotBlank()) {
                    doc.title = t.trim()
                    save(getString(R.string.saved))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Reload every time, because the reader screen may have changed the document.
        val loaded = intent.getStringExtra(Extras.DOC_ID)?.let { store.load(it) }
        if (loaded == null) {
            summary.text = getString(R.string.document_missing)
            finish()
            return
        }
        doc = loaded
        refresh(null)
    }

    private fun refresh(message: String?) {
        titleView.text = doc.title
        val base = if (doc.complete) {
            getString(R.string.review_summary, doc.blocks.size, doc.uncertainCount)
        } else {
            getString(R.string.review_summary_incomplete, doc.blocks.size, doc.uncertainCount)
        }
        summary.text = when {
            doc.blocks.isEmpty() -> getString(R.string.empty_document)
            message != null -> "$message $base"
            else -> base
        }
        findViewById<Button>(R.id.listen).isEnabled = doc.blocks.isNotEmpty()
        adapter.notifyDataSetChanged()
    }

    private fun save(message: String) {
        store.save(doc)
        refresh(message)
    }

    private fun showActions(index: Int) {
        if (index !in doc.blocks.indices) return
        cursor = index
        val block = doc.blocks[index]
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.action_edit) to { editBlock(index) }
        if (block.isUncertain) actions += getString(R.string.action_mark_checked) to {
            block.reviewed = true
            save(getString(R.string.marked_checked))
        }
        actions += getString(R.string.action_listen_here) to { listenFrom(block.id) }
        if (index > 0) actions += getString(R.string.action_move_up) to { move(index, -1) }
        if (index < doc.blocks.lastIndex) {
            actions += getString(R.string.action_move_down) to { move(index, +1) }
            actions += getString(R.string.action_merge) to {
                doc.mergeWithNext(index)
                save(getString(R.string.merged))
                list.setSelection(index)
            }
        }
        actions += getString(R.string.action_delete) to {
            confirm(getString(R.string.confirm_delete_block), getString(R.string.delete)) {
                doc.deleteBlock(index)
                save(getString(R.string.deleted))
                list.setSelection(index.coerceAtMost(doc.blocks.lastIndex).coerceAtLeast(0))
            }
        }
        speakChoices(summary, getString(R.string.block_actions_title, index + 1), actions.map { it.first })
        val box = AlertDialog.Builder(this)
            .setTitle(getString(R.string.block_actions_title, index + 1))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton(R.string.cancel, null)
        showBox(getString(R.string.block_actions_title, index + 1), box)
    }

    private fun editBlock(index: Int) {
        val block = doc.blocks[index]
        editTextDialog(getString(R.string.action_edit), block.text, multiLine = true) { t ->
            val clean = t.trim()
            if (clean.isEmpty()) {
                confirm(getString(R.string.confirm_delete_block), getString(R.string.delete)) {
                    doc.deleteBlock(index)
                    save(getString(R.string.deleted))
                }
            } else {
                block.text = clean
                block.reviewed = true
                save(getString(R.string.saved))
            }
        }
    }

    private fun move(index: Int, direction: Int) {
        val target = doc.moveBlock(index, direction)
        if (target < 0) return
        cursor = target
        save(getString(R.string.moved_to, target + 1))
        list.setSelection(target)
    }

    private fun nextUncertain() {
        val n = doc.blocks.size
        if (n == 0) return
        for (step in 1..n) {
            val i = (cursor + step) % n
            if (doc.blocks[i].isUncertain) {
                list.setSelection(i)
                showActions(i)
                return
            }
        }
        summary.text = getString(R.string.no_uncertain)
    }

    private fun listenFrom(blockId: String?) {
        if (doc.blocks.isEmpty()) return
        val intent = Intent(this, ReaderActivity::class.java).putExtra(Extras.DOC_ID, doc.id)
        blockId?.let { intent.putExtra(Extras.START_BLOCK_ID, it) }
        startActivity(intent)
    }

    private inner class BlockAdapter : BaseAdapter() {
        override fun getCount() = if (::doc.isInitialized) doc.blocks.size else 0
        override fun getItem(position: Int) = doc.blocks[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_block, parent, false)
            val block = doc.blocks[position]
            val label = getString(R.string.block_row, position + 1, block.page)
            val warning = if (block.isUncertain) getString(R.string.block_check, block.confidence) else null
            view.findViewById<TextView>(R.id.label).text = label
            view.findViewById<TextView>(R.id.warning).apply {
                text = warning
                visibility = if (warning == null) View.GONE else View.VISIBLE
            }
            view.findViewById<TextView>(R.id.text).text = block.text
            // Screen readers hear the whole row as one item, warning first.
            view.contentDescription = listOfNotNull(label, warning, block.text).joinToString(" ")
            return view
        }
    }
}
