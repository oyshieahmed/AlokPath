package com.oyshie.banglareader.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSplitterTest {

    @Test
    fun paragraphsSplitOnBlankLines() {
        val text = "প্রথম লাইন\nএকই অনুচ্ছেদ\n\n  \nদ্বিতীয় অনুচ্ছেদ\r\n\r\nতৃতীয়"
        assertEquals(
            listOf("প্রথম লাইন একই অনুচ্ছেদ", "দ্বিতীয় অনুচ্ছেদ", "তৃতীয়"),
            TextSplitter.paragraphs(text),
        )
    }

    @Test
    fun ocrLinesAreJoinedWithoutChangingWords() {
        assertEquals("আমি ভাত খাই।", TextSplitter.cleanOcrParagraph("আমি  ভাত\n  খাই।\n"))
        assertEquals("a b", TextSplitter.cleanOcrParagraph("a    b"))
    }

    @Test
    fun shortTextIsOneChunk() {
        assertEquals(listOf("আমি ভাত খাই।"), TextSplitter.speechChunks(" আমি ভাত খাই। ", 100))
        assertTrue(TextSplitter.speechChunks("   ", 100).isEmpty())
    }

    @Test
    fun longTextSplitsAtDari() {
        val s = "এটা প্রথম বাক্য। এটা দ্বিতীয় বাক্য। এটা তৃতীয় বাক্য।"
        val chunks = TextSplitter.speechChunks(s, 20)
        assertEquals(listOf("এটা প্রথম বাক্য।", "এটা দ্বিতীয় বাক্য।", "এটা তৃতীয় বাক্য।"), chunks)
    }

    @Test
    fun veryLongSentenceIsCutAtSpacesAndNothingIsLost() {
        val words = List(200) { "শব্দ$it" }
        val s = words.joinToString(" ")
        val chunks = TextSplitter.speechChunks(s, 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertEquals(words, chunks.joinToString(" ").split(" ").filter { it.isNotEmpty() })
    }

    @Test
    fun previewCutsAtWord() {
        assertEquals("ছোট", TextSplitter.preview("ছোট"))
        val p = TextSplitter.preview("এক দুই তিন চার পাঁচ ছয় সাত আট নয় দশ এগারো বারো তেরো চোদ্দ", 20)
        assertTrue(p.endsWith("…"))
        assertTrue(p.length <= 21)
    }

    @Test
    fun sentencesSplitAfterDariButKeepNumbers() {
        assertEquals(
            listOf("আমি বই পড়ি।", "তুমি কী পড়ো?", "দাম 3.5 টাকা।", "শেষ"),
            TextSplitter.sentences("আমি বই পড়ি। তুমি কী পড়ো?  দাম 3.5 টাকা। শেষ"),
        )
        assertEquals(listOf("একটাই বাক্য"), TextSplitter.sentences(" একটাই বাক্য "))
    }

    @Test
    fun straightBarBecomesDari() {
        org.junit.Assert.assertEquals("ক্লাস হয়। ক্লাস নেন", TextSplitter.cleanOcrParagraph("ক্লাস হয়| ক্লাস নেন"))
    }

    @Test
    fun englishSentencesAreFound() {
        org.junit.Assert.assertTrue(com.oyshie.banglareader.speech.SpeechPlayer.isEnglish("The village market opens every Thursday."))
        org.junit.Assert.assertFalse(com.oyshie.banglareader.speech.SpeechPlayer.isEnglish("আমাদের স্কুলে Computer Club শুরু হয়েছে।"))
        org.junit.Assert.assertFalse(com.oyshie.banglareader.speech.SpeechPlayer.isEnglish("গ্রামের পাশ দিয়ে একটি ছোট নদী।"))
    }

    @Test
    fun currencySignReadAsVowelIsFixed() {
        assertEquals("চা আর সিঙ্গাড়া খেলাম। এগুলো কোনো", TextSplitter.cleanOcrParagraph("চা আর সিঙ্গাড়৷ খেলাম ৷ এগুলে৷ কোনে৷"))
    }

    @Test
    fun conjunctsAreRespelledForTheVoice() {
        assertEquals("ব্রম্ম আর চিন্ন", TextSplitter.forSpeech("ব্রহ্ম আর চিহ্ন"))
    }

    @Test
    fun englishTextIsTidied() {
        assertEquals(
            "| said the information is in our town. I can't wait.".replace("|", "I"),
            TextSplitter.cleanOcrParagraph("| said the infor-\nmation is in our town . I can’t wait."),
        )
        assertEquals("আমি ভাত খাই।", TextSplitter.cleanOcrParagraph("আমি ভাত খাই|"))
    }

    @Test
    fun tReadAsPlusIsFixed() {
        val fix = com.oyshie.banglareader.ocr.BanglaOcr.Companion::fixT
        assertEquals("the", fix("+he"))
        assertEquals("Mott", fix("Mot+"))
        assertEquals("think", fix("4hink"))
        assertEquals("to", fix("+o"))
        assertEquals("It", fix("T+"))
        assertEquals("4", fix("4"))
        assertEquals("2+2", fix("2+2"))
    }

    private fun clean(t: String) = TextSplitter.cleanOcrParagraph(t)

    @Test fun impossibleBanglaSpellingsAreRepaired() {
        assertEquals("সাজানো ছিল।", clean("সাজানোে৷ ছিল |"))
        assertEquals("কাজ করে।", clean("কাজ কর ে।"))
        assertEquals("দুঃখ নিঃশ্বাস অতঃপর", clean("দু:খ নি:শ্বাস অত:পর"))
        assertEquals("সময়: সকাল, নাম:রহিম", clean("সময়: সকাল, নাম:রহিম"))
    }

    @Test fun sentencesGetTheRightSpaces() {
        assertEquals("সে School থেকে ফেরে। মা বসে আছেন।", clean("সে School থেকে ফেরে ।মা বসে আছেন ।"))
        assertEquals("We went home. Then it rained, and we slept.", clean("We went home.Then it rained,and we slept ."))
        assertEquals("Then I went. I'm fine.", clean("Then l went. l'm fine."))
    }

    @Test fun correctTextIsNeverChanged() {
        for (t in listOf(
            "আমার ছোট বোন Rima প্রতিদিন সকালে Computer ক্লাসে যায়। সে বলে, \"ভাইয়া, আজ আমাদের Internet নিয়ে নতুন পাঠ আছে।\"",
            "টিকিটের দাম ৫০ টাকা। মোট 1,240 টাকা, গতি ৩.৫ আর সময় ১০:৩০।",
            "The U.S. team paid $3.50 at 10:30 a.m. on www.example.com, e.g. for tea.",
            "বউ, ঐক্য, ঔষধ, আইন, কৈ, মৌমাছি, চাঁদ, দুঃখ, বাংলা, হঠাৎ, ব্রহ্ম।",
            "তিনি বললেন, 'খাওয়া-দাওয়া করো!' Project-এর কাজ শেষ?",
        )) assertEquals(t, clean(t))
    }
}
