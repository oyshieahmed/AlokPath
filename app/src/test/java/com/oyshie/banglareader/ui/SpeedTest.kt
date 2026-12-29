package com.oyshie.banglareader.ui

import android.content.Context
import android.content.Intent
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.BlockSource
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.SourceType
import com.oyshie.banglareader.ocr.BanglaOcr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SpeedTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val store = DocumentStore(app)

    private fun document(title: String, text: String?) = ReadingDocument(
        title = title, createdAt = 1L, sourceType = SourceType.IMAGE, complete = true, pageCount = 1,
    ).also { d ->
        if (text != null) d.blocks.add(ReadingBlock(page = 1, text = text, confidence = 90, source = BlockSource.OCR))
        store.save(d)
    }

    @Test fun `a list that did not change is not read again, and changes are seen`() {
        val doc = document("এক", "প্রথম লেখা।")
        val first = store.list().single()
        assertSame(first, store.list().single())

        val changed = store.load(doc.id)!!
        changed.title = "নতুন লম্বা নাম"
        store.save(changed)
        assertEquals("নতুন লম্বা নাম", store.list().single().title)

        document("দুই", "আরেক লেখা।")
        assertEquals(2, store.list().size)
        store.delete(doc.id)
        assertEquals("দুই", store.list().single().title)
    }

    @Test fun `the newest document with text is found`() {
        assertNull(store.newest())
        document("খালি", null)
        assertNull(store.newest())
        val doc = document("লেখা", "পড়ার লেখা।")
        assertEquals(doc.id, store.newest()?.id)
    }

    @Test fun `a Go phone with enough memory gets helpers and a small one does not`() {
        assertEquals(2, BanglaOcr.helpersFor(total = 3700, free = 1200, processors = 8))
        assertEquals(1, BanglaOcr.helpersFor(total = 3700, free = 320, processors = 8))
        assertEquals(0, BanglaOcr.helpersFor(total = 3700, free = 50, processors = 8))
        assertEquals(0, BanglaOcr.helpersFor(total = 1000, free = 700, processors = 8))
    }

    @Test fun `the reading buttons are told every time, and all of them are on the screen`() {
        val doc = document("লেখা", "পড়ার লেখা।")
        repeat(5) {
            val screen = Robolectric.buildActivity(
                ReaderActivity::class.java, Intent(app, ReaderActivity::class.java).putExtra(Extras.DOC_ID, doc.id),
            ).create().get()
            val intro = ReaderActivity::class.java.getDeclaredField("intro").apply { isAccessible = true }.get(screen) as String
            assertTrue(app.getString(R.string.bn_reader_map) in intro)
            assertTrue(app.getString(R.string.bn_skip_map) in intro)
            for (id in listOf(
                R.id.goHome, R.id.previous, R.id.playPause, R.id.next, R.id.stop, R.id.repeat, R.id.bookmark, R.id.slower,
                R.id.faster, R.id.voice, R.id.bookmarks, R.id.edit, R.id.buttonMap, R.id.voiceCommand,
            )) {
                val name = screen.findViewById<android.widget.Button>(id).text.toString()
                assertTrue(name, name in intro)
            }
        }
    }

    @Test fun `the help has no keyboard part and no part for people who can see`() {
        val help = app.getString(R.string.help_text)
        assertFalse("কিবোর্ড" in help)
        assertFalse("দেখতে পান" in help)
        assertTrue("গোপনীয়তা" in help && "১." in help && "৩." in help)
    }
}
