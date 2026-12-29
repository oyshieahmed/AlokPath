package com.oyshie.banglareader.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingDocumentTest {

    private fun doc(vararg texts: String): ReadingDocument {
        val d = ReadingDocument(title = "পরীক্ষা", createdAt = 1L, sourceType = SourceType.CAMERA)
        texts.forEachIndexed { i, t -> d.blocks.add(ReadingBlock(page = 1, text = t, confidence = 50 + i * 20, source = BlockSource.OCR)) }
        return d
    }

    @Test
    fun uncertainOnlyForUncheckedLowConfidenceOcr() {
        val d = doc("ক", "খ", "গ") // confidence 50, 70, 90
        assertEquals(listOf(true, false, false), d.blocks.map { it.isUncertain })
        d.blocks[0].reviewed = true
        assertFalse(d.blocks[0].isUncertain)
        val typed = ReadingBlock(page = 1, text = "x", confidence = 0, source = BlockSource.TYPED)
        assertFalse(typed.isUncertain)
    }

    @Test
    fun moveKeepsBlocksAndRejectsOutOfRange() {
        val d = doc("এক", "দুই", "তিন")
        assertEquals(0, d.moveBlock(1, -1))
        assertEquals(listOf("দুই", "এক", "তিন"), d.blocks.map { it.text })
        assertEquals(-1, d.moveBlock(0, -1))
        assertEquals(-1, d.moveBlock(2, +1))
    }

    @Test
    fun mergeMovesBookmarksAndPosition() {
        val d = doc("প্রথম", "দ্বিতীয়", "তৃতীয়")
        val second = d.blocks[1].id
        d.addBookmark(second, 5)
        d.lastBlockId = second
        assertTrue(d.mergeWithNext(0))
        assertEquals(2, d.blocks.size)
        assertEquals("প্রথম দ্বিতীয়", d.blocks[0].text)
        assertEquals(50, d.blocks[0].confidence)
        assertEquals(d.blocks[0].id, d.bookmarks.single().blockId)
        assertEquals(d.blocks[0].id, d.lastBlockId)
        assertFalse(d.mergeWithNext(1))
    }

    @Test
    fun deleteRemovesBookmarksAndMovesPosition() {
        val d = doc("a", "b", "c")
        val mid = d.blocks[1].id
        d.addBookmark(mid, 1)
        d.lastBlockId = mid
        d.deleteBlock(1)
        assertTrue(d.bookmarks.isEmpty())
        assertEquals(d.blocks[1].id, d.lastBlockId) // moved to "c"
        d.lastBlockId = d.blocks[1].id
        d.deleteBlock(1)
        assertEquals(d.blocks[0].id, d.lastBlockId) // last one removed: moves back
        d.deleteBlock(0)
        assertNull(d.lastBlockId)
    }

    @Test
    fun bookmarksAreUniqueAndInReadingOrder() {
        val d = doc("a", "b", "c")
        assertTrue(d.addBookmark(d.blocks[2].id, 1))
        assertTrue(d.addBookmark(d.blocks[0].id, 2))
        assertFalse(d.addBookmark(d.blocks[0].id, 3))
        assertEquals(listOf(0, 2), d.bookmarksInOrder().map { it.second })
    }

    @Test
    fun resumeIndexFallsBackToStart() {
        val d = doc("a", "b")
        assertEquals(0, d.resumeIndex())
        d.lastBlockId = d.blocks[1].id
        assertEquals(1, d.resumeIndex())
        d.lastBlockId = "gone"
        assertEquals(0, d.resumeIndex())
    }

    @Test
    fun jsonRoundTripKeepsEverything() {
        val d = doc("আমার সোনার বাংলা", "Mixed English টেক্সট")
        d.complete = false
        d.pageCount = 3
        d.blocks[1].reviewed = true
        d.addBookmark(d.blocks[1].id, 99)
        d.lastBlockId = d.blocks[1].id
        val back = ReadingDocument.fromJson(org.json.JSONObject(d.toJson().toString()))
        assertEquals(d.id, back.id)
        assertEquals(d.title, back.title)
        assertEquals(false, back.complete)
        assertEquals(3, back.pageCount)
        assertEquals(d.blocks, back.blocks)
        assertEquals(d.bookmarks, back.bookmarks)
        assertEquals(d.lastBlockId, back.lastBlockId)
        assertEquals(SourceType.CAMERA, back.sourceType)
    }
}
