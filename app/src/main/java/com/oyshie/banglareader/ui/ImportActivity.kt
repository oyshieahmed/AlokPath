package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.camera.FrameAdvisor
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.SourceType
import com.oyshie.banglareader.ocr.BanglaOcr
import com.oyshie.banglareader.ocr.ImageLoader
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchAnswer
import com.oyshie.banglareader.touch.TouchFeedback
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs text recognition on a photo, picture or PDF, page by page, on the phone.
 * Shows progress, lets the person cancel, and opens the review screen when done.
 */
class ImportActivity : Activity(), TouchAnswer.Cancellable {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    enum class Kind { CAMERA, IMAGE, PDF }

    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    @Volatile private var ocr: BanglaOcr? = null
    private var worker: Thread? = null

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var cancelButton: Button
    private lateinit var retryButton: Button

    private lateinit var kind: Kind
    private lateinit var uri: Uri
    private var givenTitle: String? = null

    /** The picture was upside down or sideways and was turned before reading. */
    @Volatile private var pageTurned = false
    /** Pages cut off at the photo's edge and left out (read by voice as a tip). */
    @Volatile private var cutOff = 0
    @Volatile private var edgeCut = false
    @Volatile private var unclear = 0

    /** True when a long PDF was only partly read because of the page limit. */
    @Volatile private var pdfWasCut = false

    /** Last spoken progress step, so screen readers are not flooded with updates. */
    private var lastAnnounced = -1

    /** Why the photo could not be read, as far as the picture shows. */
    @Volatile private var problem = FrameAdvisor.Advice.GOOD

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_import)
        setupHomeButton()
        setupVoiceButton()
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        cancelButton = findViewById(R.id.cancel)
        retryButton = findViewById(R.id.retry)

        kind = Kind.valueOf(intent.getStringExtra(Extras.KIND) ?: Kind.IMAGE.name)
        val file = inputFile(this)
        if (!file.exists() || file.length() == 0L) {
            status.text = getString(R.string.import_failed, getString(R.string.no_file_received))
            cancelButton.visibility = Button.GONE
            return
        }
        uri = Uri.fromFile(file)
        givenTitle = intent.getStringExtra(Extras.TITLE)

        // বাতিল stops reading at once, says so, and goes back to the home page. Waiting
        // for the reader to wind down could take many seconds with no feedback.
        cancelButton.setOnClickListener {
            cancelled.set(true)
            ocr?.cancel()
            Guide.speak(getString(R.string.bn_cancelled_home))
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_READING_CANCELLED, true),
            )
            finish()
        }
        retryButton.setOnClickListener {
            setResult(RESULT_RETRY, Intent().putExtra(Extras.KIND, kind.name))
            finish()
        }

        status.text = getString(R.string.preparing)
        Guide.init(this)
        Guide.tell(status, getString(R.string.bn_reading))
        main.postDelayed(stillReading, STILL_READING_EVERY_MS)
        worker = Thread({ runImport() }, "ocr").apply { start() }
    }

    /** While reading it stops reading; after a failure it goes back to the home page. */
    override fun cancelByHolding() {
        if (cancelButton.isEnabled && cancelButton.visibility == Button.VISIBLE) cancelButton.performClick()
        else findViewById<Button>(R.id.goHome).performClick()
    }

    /** Says "still reading" every 20 seconds so a person who can't see the screen knows it hasn't stopped. */
    private val stillReading: Runnable = object : Runnable {
        override fun run() {
            if (worker?.isAlive == true && !isDestroyed) {
                Guide.tell(status, getString(R.string.bn_still_reading))
                main.postDelayed(this, STILL_READING_EVERY_MS)
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(stillReading)
        // Leaving this screen (Back, or closing the app) stops reading.
        cancelled.set(true)
        ocr?.cancel()
        super.onDestroy()
    }

    private fun runImport() {
        val blocks = mutableListOf<ReadingBlock>()
        var pagesTotal = 1
        var pagesDone = 0
        try {
            val engine = BanglaOcr.take(this) { percent -> onUi { showProgress(pagesDone + 1, pagesTotal, percent) } }
            ocr = engine
            engine.use {
                if (kind == Kind.PDF) {
                    ImageLoader.Pdf(this, uri).use { pdf ->
                        pagesTotal = minOf(pdf.pageCount, ImageLoader.MAX_PDF_PAGES)
                        if (pdf.pageCount > ImageLoader.MAX_PDF_PAGES) {
                            pdfWasCut = true
                            onUi { status.text = getString(R.string.pdf_too_long, pdf.pageCount, ImageLoader.MAX_PDF_PAGES) }
                        }
                        for (i in 0 until pagesTotal) {
                            if (cancelled.get()) break
                            onUi { showProgress(i + 1, pagesTotal, 0) }
                            val bmp = pdf.renderPage(i)
                            try {
                                val page = engine.recognize(bmp, i + 1, isPhoto = false)
                                if (cancelled.get()) break
                                blocks.addAll(page.blocks)
                                cutOff += page.cutOffColumns
                                edgeCut = edgeCut || page.edgeCut
                                unclear += page.unclearLines
                                pagesDone++
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                } else {
                    onUi { showProgress(1, 1, 0) }
                    var bmp = ImageLoader.loadImage(this, uri)
                    // An upside down page can't be read, so turn the picture first.
                    val level = engine.levelled(bmp)
                    val tilt = kotlin.math.abs(engine.lastTilt)
                    if (level !== bmp) {
                        bmp.recycle()
                        bmp = level
                        if (tilt >= CROOKED) pageTurned = true
                    }
                    // Near 45 degrees, "level" may be a quarter turn away from what the camera saw.
                    if (tilt > 35 || !intent.getBooleanExtra(Extras.TURN_CHECKED, false)) {
                        val turned = BanglaOcr.turnBitmap(bmp, engine.findTurn(bmp).degrees)
                        if (turned !== bmp) {
                            bmp.recycle()
                            bmp = turned
                            pageTurned = true
                        }
                    }
                    try {
                        var page = engine.recognize(bmp, 1, isPhoto = true)
                        if (isUnreadable(page.blocks) && !cancelled.get()) {
                            // Perhaps upside down after all: read it once the other way.
                            val other = BanglaOcr.turnBitmap(bmp, 180)
                            val again = try { engine.recognize(other, 1, isPhoto = true) } finally { other.recycle() }
                            if (sureness(again.blocks) > sureness(page.blocks)) {
                                page = again
                                pageTurned = true
                            }
                        }
                        if (page.blocks.isEmpty() || isUnreadable(page.blocks)) problem = problemOf(bmp)
                        if (!cancelled.get()) {
                            blocks.addAll(page.blocks)
                            cutOff += page.cutOffColumns
                            edgeCut = edgeCut || page.edgeCut
                            unclear += page.unclearLines
                            pagesDone = 1
                        }
                    } finally {
                        bmp.recycle()
                    }
                }
            }
            ocr = null
            onUi { finishImport(blocks, pagesDone, pagesTotal) }
        } catch (e: OutOfMemoryError) {
            onUi {
                showFailure(getString(R.string.out_of_memory))
                Guide.tell(status, getString(R.string.bn_failed))
            }
        } catch (e: Throwable) {
            // Show every failure on screen (with its technical name) instead of closing silently.
            val reason = (e as? ImageLoader.UnreadableFileException)?.message
                ?: "${e.javaClass.simpleName}: ${e.message ?: ""}"
            onUi {
                showFailure(getString(R.string.import_failed, reason))
                Guide.tell(status, getString(R.string.bn_failed))
            }
        } finally {
            ocr = null
            // The copied picture or PDF is private: delete it as soon as reading ends.
            inputFile(this).delete()
        }
    }

    private fun showProgress(page: Int, total: Int, percent: Int) {
        progress.progress = if (total <= 1) percent else (((page - 1) * 100 + percent) / total)
        // Update the spoken status only at page start and every 25%.
        val step = page * 10 + percent / 25
        if (step == lastAnnounced) return
        lastAnnounced = step
        status.text = if (total <= 1) {
            getString(R.string.reading_image, percent / 25 * 25)
        } else {
            getString(R.string.reading_page, page, total, percent / 25 * 25)
        }
    }

    private fun finishImport(blocks: List<ReadingBlock>, pagesDone: Int, pagesTotal: Int) {
        if (isFinishing || isDestroyed) return
        cancelButton.isEnabled = false
        if (cancelled.get()) {
            if (kind == Kind.PDF && pagesDone > 0 && blocks.isNotEmpty()) {
                val question = getString(R.string.cancelled_keep, pagesDone, pagesTotal)
                val box = AlertDialog.Builder(this)
                    .setMessage(question)
                    .setCancelable(false)
                    .setPositiveButton(R.string.keep) { _, _ -> saveAndReview(blocks, pagesDone, complete = false) }
                    .setNegativeButton(R.string.discard) { _, _ -> finish() }
                showBox(question, box, mayCancel = false)
            } else {
                finish()
            }
            return
        }
        if (kind == Kind.CAMERA && intent.getBooleanExtra(Extras.MAY_RETRY, false) && (blocks.isEmpty() || isUnreadable(blocks))) {
            // A blind person should not have to look for a button now: the camera opens again,
            // says what was wrong, and helps to do better. The photo itself is already deleted.
            TouchFeedback(this).wrong()
            Guide.stop()
            setResult(RESULT_RETRY, Intent().putExtra(Extras.KIND, kind.name).putExtra(Extras.PROBLEM, problem.name))
            finish()
            return
        }
        if (blocks.isEmpty()) {
            showFailure(getString(R.string.no_text_found))
            Guide.tell(status, getString(R.string.bn_no_text))
            return
        }
        // Better to say so than to read out meaningless signs.
        if (kind != Kind.PDF && isUnreadable(blocks)) {
            showFailure(getString(R.string.unreadable))
            Guide.tell(status, getString(R.string.bn_unreadable))
            return
        }
        saveAndReview(blocks, pagesDone, complete = pagesDone == pagesTotal && !pdfWasCut)
    }

    private fun saveAndReview(blocks: List<ReadingBlock>, pages: Int, complete: Boolean) {
        val now = System.currentTimeMillis()
        val doc = ReadingDocument(
            title = documentTitle(now),
            createdAt = now,
            sourceType = when (kind) {
                Kind.CAMERA -> SourceType.CAMERA
                Kind.IMAGE -> SourceType.IMAGE
                Kind.PDF -> SourceType.PDF
            },
            complete = complete,
            pageCount = pages,
        )
        doc.blocks.addAll(blocks)
        DocumentStore(this).save(doc)
        main.removeCallbacks(stillReading)
        Guide.stop()
        // Go straight to listening: no need to look at the text first.
        // Checking and fixing the text stays available from the Edit button.
        var intro = ""
        if (pageTurned) intro += " " + getString(R.string.bn_page_turned)
        if (cutOff > 0) intro += " " + getString(R.string.bn_cut_off)
        if (edgeCut) intro += " " + getString(R.string.bn_edge_cut)
        if (unclear > 0) intro += " " + getString(R.string.bn_unclear_lines, unclear)
        // The blurred lines message already tells how to take a better photo.
        if (unclear == 0 && looksPoor(blocks)) {
            intro += " " + Guide.shorten(this, "poor", getString(R.string.bn_low_quality), getString(R.string.bn_low_quality_short))
        }
        startActivity(
            Intent(this, ReaderActivity::class.java)
                .putExtra(Extras.DOC_ID, doc.id)
                .putExtra(Extras.INTRO, intro.trim())
        )
        finish()
    }

    /** Looks at the photo the way the camera looks at its live picture. */
    private fun problemOf(photo: Bitmap): FrameAdvisor.Advice = try {
        val f = minOf(1f, 960f / maxOf(photo.width, photo.height))
        var small = photo
        // Halve first: one big reduction would skip pixels and lose thin letters.
        while (small.width / 2 >= photo.width * f) {
            val next = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
            if (small !== photo) small.recycle()
            small = next
        }
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== photo) small.recycle()
        val grey = ByteArray(pixels.size) { i ->
            val p = pixels[i]
            (((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10).toByte()
        }
        FrameAdvisor().analyze(grey, w, h, w, 0)
    } catch (e: OutOfMemoryError) {
        FrameAdvisor.Advice.GOOD
    }

    /** Average confidence, counted by letters. */
    private fun sureness(blocks: List<ReadingBlock>): Int =
        blocks.sumOf { it.confidence * it.text.length } / blocks.sumOf { it.text.length }.coerceAtLeast(1)

    private fun isUnreadable(blocks: List<ReadingBlock>) = blocks.isNotEmpty() && sureness(blocks) < UNREADABLE

    /** True when the photo was probably hard to read: low average confidence or many unsure parts. */
    private fun looksPoor(blocks: List<ReadingBlock>): Boolean {
        val chars = blocks.sumOf { it.text.length }.coerceAtLeast(1)
        val weighted = blocks.sumOf { it.confidence * it.text.length } / chars
        val unsure = blocks.count { it.isUncertain }
        return weighted < 70 || unsure * 3 > blocks.size
    }

    private fun documentTitle(now: Long): String =
        givenTitle ?: getString(R.string.doc_title_photo, formatDate(now))

    private fun showFailure(message: String) {
        if (isFinishing || isDestroyed) return
        status.text = message
        progress.progress = 0
        cancelButton.visibility = Button.GONE
        retryButton.visibility = Button.VISIBLE
        retryButton.requestFocus()
    }

    private fun onUi(block: () -> Unit) {
        main.post {
            if (!isDestroyed) block()
        }
    }

    companion object {
        private const val STILL_READING_EVERY_MS = 20_000L
        /** Below this the text is mostly wrong signs. */
        private const val UNREADABLE = 50
        /** From this tilt on, the person is told that the page lay crooked. */
        private const val CROOKED = 8

        /** The one place a picture or PDF waits to be read. */
        fun inputFile(context: android.content.Context) = File(File(context.cacheDir, "import"), "input")

        const val RESULT_RETRY = RESULT_FIRST_USER + 1
    }
}
