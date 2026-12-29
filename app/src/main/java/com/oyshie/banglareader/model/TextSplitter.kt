package com.oyshie.banglareader.model

/** Text helpers that don't depend on Android, so they can be unit tested. */
object TextSplitter {

    /** Splits typed or pasted text into paragraphs at blank lines. */
    fun paragraphs(text: String): List<String> =
        text.replace("\r\n", "\n")
            .split(Regex("\\n\\s*\\n"))
            .map { cleanOcrParagraph(it) }
            .filter { it.isNotEmpty() }

    /**
     * Joins the lines of one OCR paragraph into one line and tidies it, for Bangla and
     * English alike.
     */
    fun cleanOcrParagraph(text: String): String {
        val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        val bangla = text.count { it in '\u0980'..'\u09FF' }
        val english = latin > 0 && latin > 1.5 * bangla
        return text
            // English words cut at a line end: "infor-\nmation" is "information".
            .replace(Regex("(?<=[a-z])-[ \\t]*\\n[ \\t]*(?=[a-z])"), "")
            .replace(Regex("[ \\t]*\\n[ \\t]*"), " ")
            // Printed ligatures and curly quotes, so the voice reads them as letters.
            .replace("\uFB01", "fi").replace("\uFB02", "fl").replace("\uFB00", "ff")
            .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
            // A straight bar is "I" in English text, and the Bangla full stop (dari) in Bangla.
            .let { if (english) it.replace(Regex("(?<![A-Za-z])\\|(?![A-Za-z])"), "I") else it }
            .replace('|', '।')
            // The reader sometimes writes the vowel sign া as ৷ (a currency sign that looks
            // like a dari), so "সিঙ্গাড়া" became "সিঙ্গাড়৷" and was spoken with a stop.
            // Joined to a letter it is া (or ো after ে); standing alone it is a dari.
            .replace("ে\u09F7", "ো")
            .replace(Regex("(?<=[\u0985-\u09B9\u09BC\u09CD\u09DC-\u09DF])\u09F7"), "া")
            .replace('\u09F7', '।')
            .let(::joinBrokenLetters)
            // Assamese ra and wa (ৰ, ৱ) are never used in Bangla; the reader means ব.
            .replace('\u09F0', 'ব')
            .replace('\u09F1', 'ব')
            .replace(Regex("[ \\t]{2,}"), " ")
            .let(::spaceSentences)
            // A lone small "l" in English is "I": "Then l went" is "Then I went".
            .let { if (english) it.replace(Regex("(?<![\\p{L}\\p{M}\\p{N}'.-])l(?=('(m|ll|ve|d))?(\\s|$))"), "I") else it }
            // No space before English punctuation: "town ." becomes "town."
            .let { if (english) it.replace(Regex(" +(?=[.,;:!?])"), "") else it }
            .trim()
    }

    /**
     * Repairs Bangla spellings that can't exist, only seen when the reader slips: a vowel
     * sign cut off from its letter ("কর ে"), two vowel signs on one letter ("সাজানোে"), and
     * a colon for the ঃ in words like দুঃখ. Words that could be right are never touched.
     */
    private fun joinBrokenLetters(text: String): String =
        text.replace(Regex("(?<=[\u0995-\u09B9\u09BC\u09DC-\u09DF]) +(?=[\u09BE-\u09CC\u0981-\u0983](?![\u09BE-\u09CC]))"), "")
            .replace("\u09C7\u09BE", "\u09CB").replace("\u09C7\u09D7", "\u09CC")
            .replace(Regex("([\u09BE-\u09CC])[\u09BE-\u09CC]+"), "$1")
            .replace(Regex("(?<![\\p{L}\\p{M}])(দু|নি|অত|অন্ত|পুন|প্রাত|স্বত):(?=[\u0995-\u09B9])"), "$1\u0983")

    /**
     * Spaces around sentence ends, so the voice pauses in the right place: "ফেরে ।সে" is
     * "ফেরে। সে" and "home.Then" is "home. Then". Numbers (3.5), short forms (U.S.) and
     * web addresses stay as they are.
     */
    private fun spaceSentences(text: String): String =
        text.replace(Regex("(?<=[\\p{L}\\p{M}\\p{N}\"')]) +(?=[।॥])"), "")
            .replace(Regex("(?<=[।॥])(?=[\\p{L}\\p{N}])"), " ")
            .replace(Regex("(?<=[a-z]{2}[.?!])(?=[A-Z][a-z])"), " ")
            .replace(Regex("(?<=[\\p{L}\\p{M}],)(?=\\p{L})"), " ")

    /**
     * Respells a few joined letters the way they are said, only for the voice; the text
     * on screen stays as written. হ্ম is said "mm" (ব্রহ্ম = brommo, ব্রাহ্মণ = brammon)
     * and হ্ন "nn" (চিহ্ন = chinno, অপরাহ্ন = oporanno), but the voice read the হ.
     */
    fun forSpeech(text: String): String =
        text.replace("হ্ম", "ম্ম").replace("হ্ন", "ন্ন")

    /**
     * Cuts a long block into pieces the speech engine accepts, preferring to cut
     * after a sentence end: Bangla dari (।), double dari (॥), . ? or !
     */
    fun speechChunks(text: String, maxLength: Int): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= maxLength) return listOf(clean)

        val sentences = Regex("[^।॥.?!]+[।॥.?!]*\\s*").findAll(clean).map { it.value }.toList()
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (s in sentences) {
            if (current.length + s.length > maxLength && current.isNotEmpty()) {
                out.add(current.toString().trim())
                current.clear()
            }
            if (s.length > maxLength) {
                // One very long sentence: cut at spaces.
                var rest = s
                while (rest.length > maxLength) {
                    var cut = rest.lastIndexOf(' ', maxLength)
                    if (cut <= 0) cut = maxLength
                    out.add(rest.substring(0, cut).trim())
                    rest = rest.substring(cut)
                }
                current.append(rest)
            } else {
                current.append(s)
            }
        }
        if (current.isNotBlank()) out.add(current.toString().trim())
        return out.filter { it.isNotEmpty() }
    }

    /**
     * Splits a paragraph into sentences after a dari (।), double dari (॥), ? ! or .
     * followed by a space, so numbers like 3.5 stay whole. Nothing is changed or dropped.
     */
    fun sentences(paragraph: String): List<String> =
        paragraph.trim().split(Regex("(?<=[।॥?!.])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** First few words of a block, for lists and bookmarks. */
    fun preview(text: String, maxChars: Int = 60): String {
        val t = text.trim()
        if (t.length <= maxChars) return t
        val cut = t.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 } ?: maxChars
        return t.substring(0, cut).trimEnd() + "…"
    }
}
