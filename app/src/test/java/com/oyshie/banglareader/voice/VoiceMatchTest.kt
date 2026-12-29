package com.oyshie.banglareader.voice

import com.oyshie.banglareader.R
import com.oyshie.banglareader.voice.VoiceMatch.Result
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMatchTest {
    private val home = listOf(
        R.id.takePhoto to "পাতার ছবি তুলুন", R.id.continueReading to "আবার শুনুন", R.id.openImage to "ছবি খুলুন",
        R.id.openPdf to "পিডিএফ খুলুন", R.id.typeText to "লেখা টাইপ বা পেস্ট করুন", R.id.library to "আমার ডকুমেন্ট",
        R.id.samplePage to "নমুনা পাতা পরীক্ষা করুন", R.id.help to "সাহায্য ও গোপনীয়তা",
        R.id.buttonMap to "বোতামগুলো কোথায় আছে শুনুন", R.id.exitApp to "অ্যাপ বন্ধ করুন",
    )
    private val reader = listOf(
        R.id.goHome to "মূল পাতা", R.id.previous to "আগের অংশ", R.id.playPause to "চালু", R.id.next to "পরের অংশ",
        R.id.stop to "বন্ধ", R.id.repeat to "আবার শুনুন", R.id.bookmark to "বুকমার্ক", R.id.slower to "ধীরে",
        R.id.faster to "দ্রুত", R.id.voice to "কণ্ঠ", R.id.bookmarks to "বুকমার্ক তালিকা", R.id.edit to "লেখা ঠিক করুন",
        R.id.buttonMap to "বোতামের তালিকা",
    )

    private fun find(screen: List<Pair<Int, String>>, vararg heard: String, playing: Boolean = false): Any {
        val names = screen.map { (id, label) -> listOf(if (id == R.id.playPause && playing) "থামান" else label) + VoiceNames.of(id, playing) }
        return when (val r = VoiceMatch.find(heard.toList(), names)) {
            is Result.Found -> screen[r.index].first
            is Result.Unsure -> setOf(screen[r.first].first, screen[r.second].first)
            Result.None -> "none"
        }
    }

    @Test fun everyWrittenNameFindsItsButton() {
        for (screen in listOf(home, reader)) for ((id, label) in screen) assertEquals(label, id, find(screen, label))
    }

    @Test fun everyOtherNameFindsItsButton() {
        for (screen in listOf(home, reader)) for ((id, _) in screen) for (name in VoiceNames.of(id, false)) {
            assertEquals(name, id, find(screen, name))
        }
    }

    @Test fun waysOfAsking() {
        assertEquals(R.id.openPdf, find(home, "আমি পিডিএফ বোতাম চাই"))
        assertEquals(R.id.openPdf, find(home, "PDF"))
        assertEquals(R.id.library, find(home, "আমার ডকুমেন্ট বোতাম চাপুন"))
        assertEquals(R.id.takePhoto, find(home, "পাতার ছবি তুলো"))
        assertEquals(R.id.takePhoto, find(home, "ছবি তুলুন", "ছবি খুলুন"))
        assertEquals(R.id.help, find(home, "সাহায্য চাই"))
        assertEquals(R.id.next, find(reader, "পরের অংশ দাও"))
        assertEquals("spelled another way", R.id.goHome, find(reader, "মুল পাতা"))
    }

    @Test fun unclearWordsPressNothing() {
        assertEquals(setOf(R.id.takePhoto, R.id.openImage), find(home, "ছবি"))
        assertEquals("none", find(home, "আজকে আবহাওয়া কেমন"))
        assertEquals("none", find(home, ""))
        assertEquals("none", find(home))
    }

    @Test fun pauseNeverStartsReading() {
        assertEquals(R.id.playPause, find(reader, "থামান", playing = true))
        assertEquals("none", find(reader, "থামান"))
        assertEquals("none", find(reader, "চালু", playing = true))
    }

    @Test fun rowsByNumber() {
        val rows = (1..12).map { listOf("$it", "অংশ $it") }
        fun row(said: String) = (VoiceMatch.find(listOf(said), rows) as? Result.Found)?.index
        assertEquals(1, row("দুই নম্বর"))
        assertEquals(1, row("দ্বিতীয়"))
        assertEquals(1, row("২"))
        assertEquals(11, row("১২"))
        assertEquals(4, row("অংশ পাঁচ"))
        assertEquals(null, row("২০"))
    }

    @Test fun deleteNeedsAClearYes() {
        val names = listOf(listOf("মুছুন") + VoiceNames.of(android.R.id.button1, false), listOf("বাতিল") + VoiceNames.of(android.R.id.button2, false))
        fun said(s: String) = VoiceMatch.find(listOf(s), names)
        assertEquals(Result.Found(0), said("মুছুন"))
        assertEquals(Result.Found(0), said("হ্যাঁ মুছুন"))
        assertEquals(Result.Found(1), said("না"))
        for (no in listOf("মুছবেন না", "মুছুন না", "না মুছুন", "ঠিক আছে না", "আমি মুছতে চাই না", "বুঝুন")) assert(said(no) != Result.Found(0)) { no }
    }
}
