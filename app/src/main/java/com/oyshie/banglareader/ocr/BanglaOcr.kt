package com.oyshie.banglareader.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.leptonica.android.AdaptiveMap
import com.googlecode.leptonica.android.Convert
import com.googlecode.leptonica.android.Pix
import com.googlecode.leptonica.android.ReadFile
import com.googlecode.leptonica.android.WriteFile
import com.googlecode.tesseract.android.TessBaseAPI
import com.oyshie.banglareader.model.BlockSource
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.TextSplitter
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask

/**
 * On-device Bangla + English text recognition with Tesseract.
 * Images never leave the phone. Create one, call [recognize] for each page, then [close].
 */
class BanglaOcr(
    context: Context,
    /** Extra readers that share the work on each page; see [helpersFor]. */
    helpers: Int = 0,
    @Volatile private var onProgress: (percent: Int) -> Unit,
) : AutoCloseable {

    /** Quiet while a piece is only being tried out, so progress doesn't jump. */
    @Volatile private var checkingTurn = false

    private val api = TessBaseAPI { values -> if (!checkingTurn) partDone(0, values.percent) }

    init {
        val dataRoot = installLanguageData(context)
        if (!api.init(dataRoot.absolutePath + File.separator, "ben+eng")) {
            api.recycle()
            throw IllegalStateException("লেখা চেনার যন্ত্র চালু হয়নি।")
        }
        // Automatic layout: finds columns and paragraphs and orders them for reading.
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        // Keep spaces between words as printed.
        api.setVariable("preserve_interword_spaces", "1")
        // Bangla and English are both read, with no setting: a blind reader can't tell which
        // a page needs. Smudged Bangla read as English junk is cleaned up word by word
        // afterwards (see recheckEnglish).
    }

    /** What one page gave: paragraphs in reading order, and how many cut-off pages were left out. */
    class PageResult(
        val blocks: List<ReadingBlock>,
        val cutOffColumns: Int,
        val edgeCut: Boolean = false,
        val unclearLines: Int = 0,
    )

    /**
     * Is this page upside down or sideways? Reads only a small piece of it, so it takes a
     * small part of the time of [recognize]. Any problem counts as "not sure".
     */
    fun findTurn(bitmap: Bitmap): PageTurn.Turn {
        // A small copy answers just as surely as a big photo, and many times faster.
        val seen = smallCopy(bitmap)
        // Crooked print can't be read at all, so it is made level first.
        val small = levelled(seen)
        if (small !== seen && seen !== bitmap) seen.recycle()
        return try {
            var letters = 0
            val turn = turnOf(small, PageTurn.PIECE) { letters = maxOf(letters, it) }
            // Big print, or a photo from close by: the small piece had too few words. Read more of it.
            if (turn == PageTurn.Turn.UNSURE && letters < PageTurn.FEW_LETTERS) turnOf(small, PageTurn.BIG_PIECE) {} else turn
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /** How crooked the page was in the last picture given to [levelled], in degrees clockwise. */
    @Volatile var lastTilt = 0f
        private set

    /** The picture turned a little so that the printed lines are level. The same bitmap when they are. */
    fun levelled(bitmap: Bitmap): Bitmap {
        lastTilt = 0f
        return try {
            val f = TILT_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
            var small = bitmap
            // Halve again and again: a single big reduction would skip pixels and lose thin letters.
            while (maxOf(small.width, small.height) >= TILT_SIDE * 2) {
                val next = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
                if (small !== bitmap) small.recycle()
                small = next
            }
            val w = (bitmap.width * f).toInt().coerceAtLeast(1)
            val h = (bitmap.height * f).toInt().coerceAtLeast(1)
            val exact = Bitmap.createScaledBitmap(small, w, h, true)
            if (small !== bitmap && small !== exact) small.recycle()
            val pixels = IntArray(w * h)
            exact.getPixels(pixels, 0, w, 0, 0, w, h)
            if (exact !== bitmap) exact.recycle()
            for (i in pixels.indices) {
                val p = pixels[i]
                pixels[i] = ((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10
            }
            lastTilt = PageTilt.find(pixels, w, h)
            if (kotlin.math.abs(lastTilt) < PageTilt.LEVEL_ENOUGH) bitmap else tiltedBack(bitmap, lastTilt, pixels)
        } catch (e: OutOfMemoryError) {
            bitmap
        }
    }

    /** The new corners get the usual brightness of the picture, so they don't look like print. */
    private fun tiltedBack(src: Bitmap, degrees: Float, grey: IntArray): Bitmap {
        val m = android.graphics.Matrix().apply { postRotate(-degrees) }
        val area = android.graphics.RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        m.mapRect(area)
        m.postTranslate(-area.left, -area.top)
        val f = minOf(1f, ImageLoader.MAX_SIDE / maxOf(area.width(), area.height()))
        m.postScale(f, f)
        val out = Bitmap.createBitmap((area.width() * f).toInt(), (area.height() * f).toInt(), Bitmap.Config.ARGB_8888)
        val usual = grey.sorted()[grey.size / 2]
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.rgb(usual, usual, usual))
        canvas.drawBitmap(src, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun turnOf(bitmap: Bitmap, share: Float, onLetters: (Int) -> Unit): PageTurn.Turn {
        checkingTurn = true
        var piece: Bitmap? = null
        try {
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            piece = printedPiece(bitmap, share)
            return PageTurn.find(linesRunUpAndDown(piece)) { degrees ->
                if (stopped) throw InterruptedException()
                val turned = turnBitmap(piece, degrees)
                try {
                    readQuickly(turned).also { onLetters(it.letters) }
                } finally {
                    if (turned !== piece) turned.recycle()
                }
            }
        } catch (e: Exception) {
            return PageTurn.Turn.UNSURE
        } finally {
            if (piece !== bitmap) piece?.recycle()
            api.clear()
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            checkingTurn = false
        }
    }

    private fun smallCopy(bitmap: Bitmap): Bitmap {
        if (maxOf(bitmap.width, bitmap.height) <= TURN_SIDE * 1.2f) return bitmap
        var now = bitmap
        // Halve first: a single big reduction would skip pixels and lose thin letters.
        while (maxOf(now.width, now.height) >= TURN_SIDE * 2) {
            val next = Bitmap.createScaledBitmap(now, now.width / 2, now.height / 2, true)
            if (now !== bitmap) now.recycle()
            now = next
        }
        val f = TURN_SIDE.toFloat() / maxOf(now.width, now.height)
        if (f >= 1f) return now
        val exact = Bitmap.createScaledBitmap(now, (now.width * f).toInt(), (now.height * f).toInt(), true)
        if (now !== bitmap && now !== exact) now.recycle()
        return exact
    }

    private fun linesRunUpAndDown(piece: Bitmap): Boolean {
        val n = minOf(piece.width, piece.height, 300)
        val copy = Bitmap.createScaledBitmap(piece, n, n, true)
        val pixels = IntArray(n * n)
        copy.getPixels(pixels, 0, n, 0, 0, n, n)
        if (copy !== piece) copy.recycle()
        for (i in pixels.indices) pixels[i] = pixels[i] shr 8 and 0xff
        return PageTurn.linesRunUpAndDown(pixels, n)
    }

    private fun printedPiece(bitmap: Bitmap, share: Float): Bitmap {
        val step = maxOf(1, minOf(bitmap.width, bitmap.height) / 200)
        val w = bitmap.width / step
        val h = bitmap.height / step
        // Halve again and again: a single big reduction would skip pixels and lose thin letters.
        var small = bitmap
        while (small.width / 2 >= w) {
            val next = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
            if (small !== bitmap) small.recycle()
            small = next
        }
        val exact = Bitmap.createScaledBitmap(small, w, h, true)
        if (small !== bitmap && small !== exact) small.recycle()
        val pixels = IntArray(w * h)
        exact.getPixels(pixels, 0, w, 0, 0, w, h)
        if (exact !== bitmap) exact.recycle()
        for (i in pixels.indices) {
            val p = pixels[i]
            pixels[i] = ((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10
        }
        val at = PageTurn.densestPiece(pixels, w, h, share)
        return Bitmap.createBitmap(bitmap, at.left * step, at.top * step, at.side * step, at.side * step)
    }

    private fun readQuickly(piece: Bitmap): PageTurn.Reading {
        val clean = cleanedPhoto(piece, straighten = false)
        api.setImage(clean)
        clean.recycle()
        api.getUTF8Text() // runs the reading
        val found = mutableListOf<Pair<String, Float>>()
        val it = api.resultIterator ?: return PageTurn.reading(found)
        try {
            it.begin()
            do {
                val text = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                if (!text.isNullOrEmpty()) found += text to it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
            } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
        } finally {
            it.delete()
        }
        return PageTurn.reading(found)
    }

    /** Extra readers, each on its own thread, that read parts of a page at the same time. */
    private val threads = if (helpers > 0) Executors.newFixedThreadPool(helpers) else null
    private val percents = IntArray(helpers + 1)
    private val others: List<Future<BanglaOcr>> = (1..helpers).map { i ->
        threads!!.submit<BanglaOcr> { BanglaOcr(context, 0) { percent -> partDone(i, percent) } }
    }

    private fun partDone(part: Int, percent: Int) {
        percents[part] = percent
        onProgress(percents.take(partsNow).average().toInt())
    }

    @Volatile private var partsNow = 1

    /** Reads one page and returns its paragraphs in reading order. */
    fun recognize(bitmap: Bitmap, pageNumber: Int, isPhoto: Boolean): PageResult {
        val page = if (isPhoto) cleanedPhoto(bitmap) else printedPage(bitmap)
        val words = try {
            readInParts(page)
        } finally {
            page.recycle()
        }
        val layout = PageLayout.arrange(words, bitmap.width)
        val blocks = layout.paragraphs.mapNotNull { p ->
            val text = TextSplitter.cleanOcrParagraph(p.text)
            if (text.none { ch -> ch.isLetterOrDigit() }) null
            else ReadingBlock(page = pageNumber, text = text, confidence = p.confidence, source = BlockSource.OCR)
        }
        return PageResult(blocks, layout.cutOffColumns, layout.edgeCut, layout.unclearLines)
    }

    private fun readInParts(page: Pix): List<OcrWord> {
        val w = page.width
        val h = page.height
        val grey = if (threads != null) WriteFile.writeBytes8(page)?.takeIf { it.size >= w * h } else null
        val starts = if (grey == null) listOf(0) else PageStrips.starts(grey, w, h, others.size + 1)
        percents.fill(0)
        partsNow = starts.size
        if (grey == null || starts.size == 1) return readWords(page)

        fun read(reader: BanglaOcr, i: Int): List<OcrWord> {
            val end = starts.getOrElse(i + 1) { h }
            val strip = ReadFile.readBytes8(grey.copyOfRange(starts[i] * w, end * w), w, end - starts[i])
            return try {
                reader.readWords(strip)
            } finally {
                strip.recycle()
            }
        }
        val jobs = (1 until starts.size).map { i ->
            threads!!.submit<List<OcrWord>> { read(others[i - 1].get(), i) }
        }
        val parts = mutableListOf(read(this, 0))
        jobs.forEachIndexed { k, job ->
            parts += try {
                job.get()
            } catch (e: ExecutionException) {
                // A helper that could not start, for example for lack of memory: read that part here.
                if (stopped) emptyList() else read(this, k + 1)
            }
        }
        return PageStrips.join(parts, starts)
    }

    private var pageWidth = 0
    private var pageHeight = 0

    /** Reads only this part next. The engine crashes the app when the part reaches past the picture's edge. */
    private fun look(left: Int, top: Int, width: Int, height: Int) {
        val part = PageStrips.inside(left, top, width, height, pageWidth, pageHeight)
        api.setRectangle(part[0], part[1], part[2], part[3])
    }

    /** Reads what is on [page] and mends the words the engine often gets wrong. */
    @Synchronized
    private fun readWords(page: Pix): List<OcrWord> {
        if (stopped) return emptyList()
        api.setImage(page)
        pageWidth = page.width
        pageHeight = page.height
        // getHOCRText runs recognition and, unlike getUTF8Text, reports progress
        // and can be stopped by cancel(). The iterator then walks the result word by word.
        api.getHOCRText(0)
        val words = mutableListOf<OcrWord>()
        val it = api.resultIterator ?: return words
        try {
            it.begin()
            var line = -1
            var para = -1
            do {
                if (it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_PARA)) para++
                if (it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) line++
                val text = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                if (text.isNullOrEmpty()) continue
                val box = it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                words += OcrWord(
                    text = text,
                    left = box.left,
                    top = box.top,
                    right = box.right,
                    bottom = box.bottom,
                    confidence = it.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD),
                    lineId = line,
                    paraId = para,
                )
            } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            // Endings first: once "Project-4qq" is "Project-এর" it is no longer
            // mistaken for a smudged Bangla word.
            joinSplitEnglish(words)
            words.removeAll { w -> w.text.isEmpty() }
            recheckSuffixes(words)
            recheckGluedSuffixes(words)
            recheckEnglish(words)
            fixEnglishPage(words)
            words.removeAll { w -> w.text.isEmpty() }
        } finally {
            it.delete()
            api.clear()
        }
        return words
    }

    /**
     * Smudged Bangla words are sometimes read as English
     * letters or digits ("হয়" became "BW", "নাই" became "NS", "করে" became "Sa"). Real English words
     * are read with high confidence (89-96 in our tests); this junk scored 16-69.
     * So unsure English words are read again with English letters forbidden; the Bangla
     * reading is kept when it finds Bangla letters, and very unsure junk is left out.
     * On two book photos this turned most junk words into the right Bangla words or
     * removed them, while words like "ICT", "Room" and "Computer" stayed English.
     * Measured on 6 simulated photos of Bangla pages: 1.6% wrong letters, against 1.4%
     * when English is forbidden outright, so Bangla pages lose almost nothing.
     */
    /**
     * Bangla endings joined to English words or numbers ("Room 12-এ", "Project-এর",
     * "Over-এ") confuse the reader in two ways. The ending can come out as English
     * ("12-4", "Project-4qq"), or the Bangla ending makes it read the English word as
     * Bangla junk ("০"০:-এ" for "Over-এ"). Each side of the hyphen is read again in its
     * own script. On 5 sample pages this fixed all 14 such words.
     */
    /**
     * Reads an English word again as English, inside the given box. Returns null when
     * the result is not a clear English word.
     */
    private fun readEnglish(left: Int, top: Int, right: Int, bottom: Int, minConfidence: Int): String? {
        api.setVariable("tessedit_char_blacklist", "")
        api.setVariable("tessedit_char_whitelist", ENGLISH_LETTERS)
        api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_WORD)
        val l = maxOf(0, left)
        val t = maxOf(0, top)
        look(l, t, maxOf(1, right - l), maxOf(1, bottom - t))
        val text = api.utF8Text?.trim().orEmpty().trimEnd('.', ',')
        val ok = text.isNotEmpty() && ' ' !in text && text.count { it in 'A'..'Z' || it in 'a'..'z' } >= 2 &&
            api.meanConfidence() >= minConfidence
        return if (ok) text else null
    }

    /**
     * English words sometimes come out cut in two: "Scho ol", "Inte met". Two English
     * pieces very close together on one line, the second starting in lower case, are
     * read again as one word and kept joined when that reading is clear.
     */
    private fun joinSplitEnglish(words: MutableList<OcrWord>) {
        fun latin(t: String) = t.isNotEmpty() && t.trimEnd('.', ',', ';', ':', '!', '?').all { it in 'A'..'Z' || it in 'a'..'z' }
        try {
            var i = 0
            while (i < words.size - 1 && !stopped) {
                val a = words[i]
                val b = words[i + 1]
                val h = (a.height + b.height) / 2
                val gap = b.left - a.right
                if (a.lineId == b.lineId && latin(a.text) && latin(b.text) && b.text[0].isLowerCase() &&
                    a.text.last().isLetter() && gap < h / 4
                ) {
                    val pad = h / 4
                    val joined = readEnglish(a.left - pad, minOf(a.top, b.top) - pad, b.right + pad, maxOf(a.bottom, b.bottom) + pad, 60)
                    if (joined != null && joined.length >= a.text.length + b.text.length - 1) {
                        words[i] = a.copy(text = joined, right = b.right, top = minOf(a.top, b.top), bottom = maxOf(a.bottom, b.bottom))
                        words[i + 1] = b.copy(text = "")
                        i++
                    }
                }
                i++
            }
        } catch (e: Exception) {
            // Keep the pieces.
        } finally {
            api.setVariable("tessedit_char_whitelist", "")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        }
    }

    /**
     * Like [recheckSuffixes], for an English word read as junk with its Bangla ending
     * glued on and no hyphen: "চ9]9০৮এর" for "Project-এর". The part before the ending is
     * read again as English.
     */
    private fun recheckGluedSuffixes(words: MutableList<OcrWord>) {
        try {
            for (i in words.indices) {
                if (stopped) break
                val w = words[i]
                if ('-' in w.text) continue
                val tail = w.text.takeLastWhile { it in "।.,;:!?" }
                val body = w.text.dropLast(tail.length)
                val ending = BANGLA_ENDINGS.filter { body.endsWith(it) && body.length > it.length }
                    .maxByOrNull { it.length } ?: continue
                val before = body.dropLast(ending.length)
                val junk = before.any { it.code in 33..126 } && before.any { it in '\u0980'..'\u09FF' }
                if (!junk) continue
                val cutAt = w.left + (w.right - w.left) * before.length / body.length
                val pad = w.height / 4
                val english = readEnglish(w.left - pad, w.top - pad, cutAt, w.bottom + pad, 60) ?: continue
                words[i] = w.copy(text = "$english-$ending$tail")
            }
        } catch (e: Exception) {
            // Keep the first reading.
        } finally {
            api.setVariable("tessedit_char_whitelist", "")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        }
    }

    private fun recheckSuffixes(words: MutableList<OcrWord>) {
        val targets = words.indices.filter { i ->
            val t = words[i].text
            t.indexOf('-') > 0 && t.indexOf('-') < t.length - 1
        }
        if (targets.isEmpty()) return
        try {
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_WORD)
            for (i in targets) {
                if (stopped) break
                val w = words[i]
                val cut = w.text.indexOf('-')
                var before = w.text.substring(0, cut)
                val after = w.text.substring(cut + 1)
                val tail = after.takeLastWhile { it in "।.,;:!?" }
                var ending = after.dropLast(tail.length)
                val hyphenAt = w.left + (w.right - w.left) * cut / w.text.length
                val pad = w.height / 4
                val top = maxOf(0, w.top - pad)
                val tall = w.height + 2 * pad

                val beforeIsBangla = before.any { it in '\u0980'..'\u09FF' } && before.none { it.isDigit() }
                val beforeIsEnglish = before.all { it.code < 128 && (it.isLetterOrDigit() || it in ".,'") }
                val longNumber = before.length >= 3 && before.all { it in '0'..'9' }
                if (beforeIsBangla && !beforeIsEnglish) continue // a Bangla word like খাওয়া-দাওয়া
                if (!beforeIsEnglish || longNumber) {
                    api.setVariable("tessedit_char_blacklist", "")
                    api.setVariable("tessedit_char_whitelist", ENGLISH_LETTERS)
                    val left = maxOf(0, w.left - pad)
                    look(left, top, hyphenAt - left, tall)
                    val text = api.utF8Text?.trim().orEmpty().replace(Regex("\\s+"), "").trimEnd('.', ',')
                    if (text.isNotEmpty() && api.meanConfidence() >= 50) before = text
                    api.setVariable("tessedit_char_whitelist", "")
                }
                if (before.any { it in '\u0980'..'\u09FF' }) continue
                val numberRange = ending.isNotEmpty() && ending.all { it in '0'..'9' }
                if (numberRange && ending.length >= 2) continue // "2024-25", "017-1234"
                // An English compound like "well-known" or "X-ray" on an English line is
                // left alone: only short endings among Bangla words are read again.
                if (ending !in BANGLA_ENDINGS && (ending.length > 3 || !nextToBangla(words, i))) continue
                if (ending !in BANGLA_ENDINGS) {
                    api.setVariable("tessedit_char_blacklist", NOT_BANGLA)
                    look(maxOf(0, hyphenAt), top, w.right - hyphenAt + pad, tall)
                    var text = api.utF8Text?.trim().orEmpty().trimStart('-', '–').trimEnd('।', '.', ',')
                    if (text.length == 2 && text.endsWith('র')) text = "এর" // "ণর", "এব" style misreads
                    ending = when {
                        text in BANGLA_ENDINGS && api.meanConfidence() >= 25 -> text
                        numberRange -> ending // "3-4" stays when no Bangla ending is found
                        else -> ""
                    }
                    api.setVariable("tessedit_char_blacklist", "")
                }
                words[i] = w.copy(text = before + (if (ending.isEmpty()) "" else "-$ending") + tail)
            }
        } catch (e: Exception) {
            // Keep what has been fixed so far.
        } finally {
            api.setVariable("tessedit_char_whitelist", "")
            api.setVariable("tessedit_char_blacklist", "")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        }
    }

    /**
     * True when the word sits among Bangla words. Punctuation and numbers are skipped,
     * and up to two words on each side are looked at, so "Juice CATS ।" and
     * "মোট 1,240 Bre ।" still count. A word right before a দাঁড়ি counts too, since
     * English sentences end with a full stop.
     */
    /**
     * On a mostly English page, handwriting-style fonts (like diary books) give two kinds
     * of junk: Bangla signs among English words ("প্ think", "because that one ৬২") and
     * "t" read as "+" or "4" ("+he", "Mot+", "4hink"). Bangla bits are read again as
     * English, or left out; the "+" and "4" are turned back into "t".
     */
    private fun fixEnglishPage(words: MutableList<OcrWord>) {
        val withLetters = words.count { w -> w.text.any { it.isLetter() } }
        val latinWords = words.count { w -> w.text.any { it in 'A'..'Z' || it in 'a'..'z' } && w.text.none { it in '\u0980'..'\u09FF' } }
        if (withLetters == 0 || latinWords * 10 < withLetters * 7) return
        fun latin(w: OcrWord) = w.text.any { it in 'A'..'Z' || it in 'a'..'z' } && w.text.none { it in '\u0980'..'\u09FF' }
        try {
            for (i in words.indices) {
                if (stopped) break
                val w = words[i]
                if (w.text.any { it in '\u0980'..'\u09FF' }) {
                    val near = listOfNotNull(words.getOrNull(i - 2), words.getOrNull(i - 1), words.getOrNull(i + 1), words.getOrNull(i + 2))
                    if (near.isEmpty() || near.count(::latin) * 2 < near.size) continue
                    val pad = w.height / 4
                    api.setVariable("tessedit_char_blacklist", "")
                    api.setVariable("tessedit_char_whitelist", ENGLISH_LETTERS + "'!?;:\"")
                    api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_WORD)
                    look(maxOf(0, w.left - pad), maxOf(0, w.top - pad), w.right - w.left + 2 * pad, w.height + 2 * pad)
                    val text = api.utF8Text?.trim().orEmpty()
                    val ok = text.isNotEmpty() && ' ' !in text && text.any { it.isLetter() } && api.meanConfidence() >= 50
                    words[i] = w.copy(text = if (ok) text else "")
                } else if (latin(w)) {
                    words[i] = w.copy(text = fixT(w.text))
                }
            }
        } catch (e: Exception) {
            // Keep what was fixed.
        } finally {
            api.setVariable("tessedit_char_whitelist", "")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        }
    }

    /** Set per page: a দাঁড়ি-like bar only means Bangla on a mostly Bangla page. */
    private var pageMostlyBangla = true

    @Volatile private var stopped = false

    private fun nextToBangla(words: List<OcrWord>, i: Int): Boolean {
        if (pageMostlyBangla && beforeDari(words, i)) return true
        fun real(w: OcrWord) = w.text.any { it.isLetter() }
        val before = (i - 1 downTo 0).asSequence().map { words[it] }.filter(::real).take(2)
        val after = (i + 1 until words.size).asSequence().map { words[it] }.filter(::real).take(2)
        return (before + after).any { w -> w.text.any { it in '\u0980'..'\u09FF' } }
    }

    private fun beforeDari(words: List<OcrWord>, i: Int): Boolean {
        val w = words[i].text
        if (w.endsWith('|') || w.endsWith('।')) return true
        val next = words.getOrNull(i + 1)?.text ?: return false
        return next.startsWith('|') || next.startsWith('।')
    }

    private fun recheckEnglish(words: MutableList<OcrWord>) {
        val withLetters = words.count { w -> w.text.any { it.isLetter() } }
        val banglaWords = words.count { w -> w.text.any { it in '\u0980'..'\u09FF' } }
        val mostlyBangla = withLetters > 0 && banglaWords * 2 > withLetters
        pageMostlyBangla = mostlyBangla
        val suspicious = words.indices.filter { i ->
            val w = words[i]
            val foreign = w.text.none { it in '\u0980'..'\u09FF' } && w.text.any { it.code < 128 && it.isLetterOrDigit() }
            // On English pages, unsure English words stay English unless Bangla is right
            // next to them: "visitors’" must not be turned into Bangla.
            foreign && ((mostlyBangla && beforeDari(words, i)) || (nextToBangla(words, i) && w.confidence < 90f) ||
                (mostlyBangla && w.confidence < 50f))
        }
        // The old, stricter test: words this unsure may also become a weaker Bangla reading.
        fun veryUnsure(i: Int): Boolean {
            val w = words[i]
            val core = w.text.trim('.', ',', ';', ':', '!', '?', '|', '(', ')', '[', ']', '"', '\'', '’', '‘', '“', '”', '-', '_')
            val shortOdd = core.length <= 3 && (core.all { it in 'A'..'Z' } || core.any { it in '0'..'9' })
            return w.confidence < 50f || (nextToBangla(words, i) && (w.confidence < 75f || (shortOdd && w.confidence < 85f)))
        }
        if (suspicious.isEmpty()) return
        try {
            api.setVariable("tessedit_char_blacklist", NOT_BANGLA)
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_WORD)
            for (i in suspicious) {
                if (stopped) break
                val w = words[i]
                val pad = w.height / 4
                look(maxOf(0, w.left - pad), maxOf(0, w.top - pad), w.right - w.left + 2 * pad, w.height + 2 * pad)
                val text = api.utF8Text?.trim().orEmpty()
                val conf = api.meanConfidence().toFloat()
                val englishPart = SUFFIX.find(w.text)?.groupValues?.get(1)
                    ?.takeIf { part -> part.count { it in 'A'..'Z' || it in 'a'..'z' } >= 3 }
                val cleanBangla = text.any { it in '\u0980'..'\u09FF' } &&
                    text.none { (it.code < 128 && it.isLetterOrDigit()) || it in "[]{}<>|\\/" }
                if (englishPart != null) {
                    // "Project-4qq": the English word is real, only its ending is unclear.
                    words[i] = w.copy(text = englishPart)
                } else if (cleanBangla && conf >= 75f && conf >= w.confidence) {
                    // A clear Bangla word misread as English: "RCA" for "হলো", "CATS" for
                    // "খেতে". Real English words score under 60 when read as Bangla.
                    words[i] = w.copy(text = text.replace(Regex("\\s+"), ""), confidence = conf)
                } else if (!veryUnsure(i)) {
                    // A believable English word: keep it.
                } else if ((cleanBangla || text == "।" || text == "॥") && conf >= 25f) {
                    words[i] = w.copy(text = text.replace(Regex("\\s+"), ""), confidence = conf)
                } else if (w.confidence < (if (nextToBangla(words, i)) 72f else 50f)) {
                    // Neither a Bangla nor a believable English word: leave it out.
                    words[i] = w.copy(text = "")
                }
            }
        } catch (e: Exception) {
            // Keep the first reading.
        } finally {
            api.setVariable("tessedit_char_blacklist", "")
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
        }
    }

    /**
     * Straightens lines that bend near the spine of a book (see [Dewarp]).
     * Returns null when the page is already flat or anything goes wrong.
     */
    private fun straightened(even: Pix): Pix? = try {
        val w = even.width
        val h = even.height
        val bytes = WriteFile.writeBytes8(even)
        if (bytes == null || bytes.size < w * h) {
            null
        } else {
            val gray = IntArray(w * h) { bytes[it].toInt() and 0xff }
            val out = Dewarp.straighten(gray, w, h)
            if (out === gray) null else ReadFile.readBytes8(ByteArray(w * h) { out[it].toByte() }, w, h)
        }
    } catch (e: Throwable) {
        null
    }

    /** A PDF page is already clean; only light print on dark parts needs help. */
    private fun printedPage(bitmap: Bitmap): Pix {
        val grey = greyOf(bitmap)
        return darkFixed(grey)?.also { grey.recycle() } ?: grey
    }

    private fun greyOf(bitmap: Bitmap): Pix {
        val colour = ReadFile.readBitmap(bitmap) ?: throw IllegalStateException("bitmap")
        return try {
            Convert.convertTo8(colour) ?: throw IllegalStateException("grey")
        } finally {
            colour.recycle()
        }
    }

    /** Dark letters on light paper everywhere (see [DarkPrint]), or null when the page already is. */
    private fun darkFixed(grey: Pix): Pix? = try {
        val w = grey.width
        val h = grey.height
        val bytes = WriteFile.writeBytes8(grey)
        if (bytes == null || bytes.size < w * h) {
            null
        } else {
            val before = IntArray(w * h) { bytes[it].toInt() and 0xff }
            val after = DarkPrint.fix(before, w, h)
            if (after === before) null else ReadFile.readBytes8(ByteArray(w * h) { after[it].toByte() }, w, h)
        }
    } catch (e: Throwable) {
        null
    }

    /**
     * Phone photos often have shadows and uneven light, which hide whole columns
     * from the engine. Turning the photo grey and evening out the background
     * (a "background normalisation") fixes most of that. In a test with a
     * simulated dim, unevenly lit photo it recovered a column that was lost
     * completely before. If cleaning fails, the original photo is used.
     */
    private fun cleanedPhoto(bitmap: Bitmap, straighten: Boolean = true): Pix {
        // Light print on a dark background first, or evening out the light would erase it.
        val grey = printedPage(bitmap)
        val even = try {
            AdaptiveMap.backgroundNormMorph(grey)
        } catch (e: Exception) {
            null
        }
        if (even == null) return grey
        grey.recycle()
        val flat = if (straighten) straightened(even) else null
        if (flat != null) even.recycle()
        return flat ?: even
    }

    /** Asks a running [recognize] call to stop early. Safe to call from another thread. */
    fun cancel() {
        stopped = true
        api.stop()
        others.forEach { if (it.isDone) runCatching { it.get().cancel() } }
    }

    @Synchronized
    override fun close() {
        // The helpers first finish what they are doing, on their own threads.
        others.forEach { helper -> threads?.execute { runCatching { helper.get().close() } } }
        threads?.shutdown()
        api.recycle()
    }

    companion object {
        /** Longest side of the copy used to see which way up a page is. */
        private const val TURN_SIDE = 1280
        /** Longest side of the copy used to see how crooked a page is. */
        private const val TILT_SIDE = 400

        /**
         * How many extra readers this phone can run at once. Android calls every "Go" phone a phone
         * with little memory, also those with 3 or 4 GB, so the memory itself is looked at.
         */
        fun helpersFor(context: Context): Int {
            val now = android.app.ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(now)
            return helpersFor(now.totalMem shr 20, (now.availMem - now.threshold) shr 20, Runtime.getRuntime().availableProcessors())
        }

        /** Sizes in MB. */
        fun helpersFor(total: Long, free: Long, processors: Int): Int {
            if (total < ENOUGH_MEMORY_MB) return 0
            return minOf(processors / 2 - 1, (free / HELPER_MB).toInt() - 1).coerceIn(0, 2)
        }

        private const val ENOUGH_MEMORY_MB = 1500
        /** More than one reader needs while it works on a third of a page. */
        private const val HELPER_MB = 150L

        private var prepared: FutureTask<BanglaOcr>? = null

        /** Starts loading the readers now, for a page that is about to come. Get them with [take]. */
        @Synchronized
        fun prepare(context: Context) {
            if (prepared != null) return
            val app = context.applicationContext
            prepared = FutureTask { BanglaOcr(app, helpersFor(app)) {} }.also { Thread(it, "ocr-load").start() }
        }

        /** The prepared readers, or new ones. */
        fun take(context: Context, onProgress: (percent: Int) -> Unit): BanglaOcr {
            val ready = try { takePrepared()?.get() } catch (e: ExecutionException) { null }
            return ready?.also { it.onProgress = onProgress } ?: BanglaOcr(context, helpersFor(context), onProgress)
        }

        /** No page came after all. */
        fun dropPrepared() {
            val unused = takePrepared() ?: return
            Thread { try { unused.get().close() } catch (e: ExecutionException) { /* It never loaded. */ } }.start()
        }

        @Synchronized
        private fun takePrepared() = prepared.also { prepared = null }

        /** Turns a picture clockwise. Returns the same bitmap when there is nothing to turn. */
        fun turnBitmap(src: Bitmap, degrees: Int): Bitmap {
            if (degrees == 0) return src
            val m = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
            return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        }

        /** Latin letters and symbols that don't appear in ordinary Bangla text. */
        /** An English word or number, a hyphen, and a short ending read as English. */
        private val SUFFIX = Regex("^([\\x21-\\x7E]*[A-Za-z0-9])-([A-Za-z0-9]{1,3})([.,;:!?।]?)$")

        private const val ENGLISH_LETTERS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789,."

        /** "+he" → "the", "Mot+" → "Mott", "4hink" → "think", "T+" → "It". */
        fun fixT(word: String): String {
            if (word == "T+" || word == "T+.") return word.replace("T+", "It")
            var t = word.replace(Regex("(?<=[A-Za-z])\\+|\\+(?=[A-Za-z])"), "t")
            t = t.replace(Regex("^4(?=[a-z]{2,})"), "t")
            return t
        }

        /** Common Bangla endings written after a hyphen on English words and numbers. */
        private val BANGLA_ENDINGS = setOf(
            "এ", "এর", "এই", "য়", "য়ে", "র", "রা", "কে", "তে", "টি", "টা", "টির", "টার", "গুলো", "গুলি", "দের", "ের", "েরা", "ও", "ই", "সহ",
        )

        private const val NOT_BANGLA =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789|\\{}[]<>_~^@#$&*=+₹©®"
        // ben = Tesseract's most accurate ("best") Bangla model, converted to 8-bit integers:
        // twice as fast on the phone, 1.8 MB instead of 11 MB, and almost the same accuracy
        // (1.4% vs 1.2% character errors in our photo test). eng = the fast English model.
        private val FILES = listOf("ben.traineddata", "eng.traineddata")

        /** Copies the language files from the app package to storage the engine can read. */
        @Synchronized
        fun installLanguageData(context: Context): File {
            val root = File(context.filesDir, "ocr")
            val tessdata = File(root, "tessdata").apply { mkdirs() }
            for (name in FILES) {
                val target = File(tessdata, name)
                val expected = context.assets.openFd("tessdata/$name").use { it.length }
                if (target.exists() && target.length() == expected) continue
                val tmp = File(tessdata, "$name.tmp")
                context.assets.open("tessdata/$name").use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                if (!tmp.renameTo(target)) throw IllegalStateException("Could not prepare OCR data.")
            }
            return root
        }
    }
}
