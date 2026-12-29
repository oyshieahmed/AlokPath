package com.oyshie.banglareader.voice

import java.text.Normalizer

/** Finds which button a person named. No Android in here, so it can be tested. */
object VoiceMatch {

    sealed interface Result {
        data class Found(val index: Int) : Result
        /** Two buttons fit equally well, such as "ছবি" for "ছবি তুলুন" and "ছবি খুলুন". */
        data class Unsure(val first: Int, val second: Int) : Result
        object None : Result
    }

    /**
     * @param heard what the phone understood, the most likely first
     * @param names for each button, everything it may be called
     */
    fun find(heard: List<String>, names: List<List<String>>): Result {
        val said = heard.map { words(it) }
        val scores = names.map { calls ->
            val parts = calls.map { words(it) }
            said.withIndex().maxOfOrNull { (rank, h) -> (parts.maxOfOrNull { score(h, it) } ?: 0.0) - rank * RANK_COST } ?: 0.0
        }
        val order = scores.indices.sortedByDescending { scores[it] }
        val best = order.firstOrNull()?.takeIf { scores[it] >= ENOUGH } ?: return Result.None
        val second = order.getOrNull(1)
        if (second != null && scores[best] - scores[second] < CLEARLY_BETTER) return Result.Unsure(best, second)
        return Result.Found(best)
    }

    /** 1 when both have the same words, 0 when they share none. */
    private fun score(heard: List<String>, name: List<String>): Double {
        if (heard.isEmpty() || name.isEmpty()) return 0.0
        // "মুছবেন না" must never press "মুছুন".
        if (NO in heard && NO !in name) return 0.0
        val left = name.toMutableList()
        var same = 0.0
        for (word in heard) {
            val best = left.maxByOrNull { alike(word, it) } ?: break
            val a = alike(word, best)
            if (a > 0) {
                same += a
                left.remove(best)
            }
        }
        // The phone may write one word as two, "বুক মার্ক" for "বুকমার্ক", or two as one.
        val joined = if (heard.size == name.size) 0.0 else alike(heard.joinToString(""), name.joinToString(""))
        return maxOf(joined, 2 * same / (heard.size + name.size))
    }

    private fun alike(a: String, b: String): Double {
        if (a == b) return 1.0
        if (minOf(a.length, b.length) < 3) return 0.0
        val close = 1 - distance(a, b).toDouble() / maxOf(a.length, b.length)
        return if (close >= 0.7) close * 0.8 else 0.0
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            row = next
        }
        return row[b.length]
    }

    /** The words that matter, written one way: letters that sound the same count as the same. */
    internal fun words(text: String): List<String> {
        val all = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC)
            .map { c -> if (c.isLetterOrDigit() || c.category in MARKS) c else ' ' }
            .filter { it != '\u200c' && it != '\u200d' }
            .joinToString("").split(' ').filter { it.isNotBlank() }
            .map { word -> NUMBERS[word] ?: word.map { SOUND[it] ?: it }.filter { it != '\u0981' && it != '\u09BC' }.joinToString("") }
        return all.filter { it !in FILLERS }.ifEmpty { all }
    }

    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)
    private val SOUND = mapOf(
        'ী' to 'ি', 'ূ' to 'ু', 'ণ' to 'ন', 'শ' to 'স', 'ষ' to 'স', 'য' to 'জ', 'ঙ' to 'ং',
    ) + ('০'..'৯').associateWith { '0' + (it - '০') }

    private val NUMBERS = listOf(
        "এক প্রথম ১ one", "দুই দ্বিতীয় ২ two", "তিন তৃতীয় ৩ three", "চার চতুর্থ ৪ four", "পাঁচ পঞ্চম ৫ five",
        "ছয় ষষ্ঠ ৬ six", "সাত সপ্তম ৭ seven", "আট অষ্টম ৮ eight", "নয় নবম ৯ nine", "দশ দশম ১০ ten",
    ).flatMapIndexed { i, all ->
        Normalizer.normalize(all, Normalizer.Form.NFC).split(' ').map { it to (i + 1).toString() }
    }.toMap()

    /** Said around a name, but not part of it: "আমি পিডিএফ বোতাম চাই". */
    private val FILLERS = setOf(
        "আমি", "আমাকে", "চাই", "চাপুন", "চাপো", "চাপ", "দিন", "দাও", "বোতাম", "বোতামে", "বাটন", "বাটনে", "button",
        "নম্বর", "নাম্বার", "নং", "টা", "টি", "প্লিজ", "একটু", "please",
    ).map { w -> w.map { SOUND[it] ?: it }.joinToString("") }.toSet()

    private const val NO = "না"
    private const val ENOUGH = 0.6
    private const val CLEARLY_BETTER = 0.08
    private const val RANK_COST = 0.1
}
