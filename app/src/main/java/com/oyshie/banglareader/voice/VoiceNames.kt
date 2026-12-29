package com.oyshie.banglareader.voice

import com.oyshie.banglareader.R

/** What people may call a button, besides the words written on it. */
object VoiceNames {
    /** Said by a person who changed their mind. */
    val CANCEL = listOf("বাতিল", "বাতিল করুন", "থাক", "কিছু না", "লাগবে না", "শুনব না", "ক্যানসেল")
    private val PLAY = listOf("চালু করুন", "চালাও", "পড়ুন", "পড়ো", "পড়া শুরু করুন", "শুরু করুন", "প্লে", "play", "start", "চালু")
    private val PAUSE = listOf("থামান", "থামাও", "থামো", "থামুন", "পজ", "pause")

    private val byButton = mapOf(
        R.id.takePhoto to listOf("ছবি তুলুন", "ছবি তোলো", "ছবি তুলব", "ছবি তোলা", "পাতার ছবি", "ক্যামেরা", "ক্যামেরা খুলুন", "ফটো তুলুন"),
        R.id.continueReading to listOf("আবার শুনুন", "আবার শুনব", "আবার শোনাও", "আবার পড়ুন"),
        R.id.openImage to listOf("ছবি খুলুন", "ছবি খোলো", "ছবি খুলব", "গ্যালারি", "গ্যালারি খুলুন"),
        R.id.openPdf to listOf("পিডিএফ", "পি ডি এফ", "পিডিএফ ফাইল", "pdf", "pdf খুলুন"),
        R.id.typeText to listOf("টাইপ", "টাইপ করুন", "লেখা টাইপ করুন", "লেখা পেস্ট করুন", "লিখব"),
        R.id.library to listOf("আমার ডকুমেন্ট", "ডকুমেন্ট", "ডকুমেন্ট খুলুন", "লাইব্রেরি"),
        R.id.samplePage to listOf("নমুনা", "নমুনা পাতা", "নমুনা পরীক্ষা"),
        R.id.help to listOf("সাহায্য", "সাহায্য করুন", "গোপনীয়তা", "হেল্প"),
        R.id.buttonMap to listOf("বোতাম কোথায়", "বোতামগুলো কোথায়", "বোতামের তালিকা", "বোতামের নাম", "সব বোতাম"),
        R.id.exitApp to listOf("অ্যাপ বন্ধ", "এপ বন্ধ করুন", "বন্ধ করুন", "বের হব", "বের হন"),
        R.id.goHome to listOf("মূল পাতা", "মূল পাতায় যান", "হোম", "হোম পেজ", "ফিরে যান", "home"),
        R.id.previous to listOf("আগের", "আগে", "পেছনে", "পেছনের অংশ", "আগের পাতা", "previous", "back"),
        R.id.next to listOf("পরের", "পরে", "সামনে", "নেক্সট", "পরের পাতা", "next"),
        R.id.stop to listOf("বন্ধ", "বন্ধ করুন", "স্টপ", "stop"),
        R.id.repeat to listOf("আবার", "শুরু থেকে", "শুরু থেকে পড়ুন", "repeat"),
        R.id.bookmark to listOf("বুকমার্ক", "বুকমার্ক যোগ করুন", "বুকমার্ক দিন", "bookmark"),
        R.id.bookmarks to listOf("বুকমার্কের তালিকা", "সব বুকমার্ক", "বুকমার্কগুলো", "bookmark list", "bookmarks"),
        R.id.slower to listOf("আস্তে", "ধীরে পড়ুন", "আস্তে পড়ুন", "গতি কমান", "slow"),
        R.id.faster to listOf("তাড়াতাড়ি", "দ্রুত পড়ুন", "জোরে", "গতি বাড়ান", "fast"),
        R.id.voice to listOf("কণ্ঠ বদলান", "গলা", "গলা বদলান", "ভয়েস", "voice", "কন্ঠ"),
        R.id.edit to listOf("ঠিক করুন", "এডিট", "edit"),
        R.id.listen to listOf("পড়ুন", "শুনব"),
        R.id.nextUncertain to listOf("যাচাই", "যাচাই করুন"),
        R.id.rename to listOf("নাম", "নাম পরিবর্তন"),
        R.id.paste to listOf("পেস্ট"),
        R.id.save to listOf("রাখুন", "শুনুন", "সেভ করুন", "সেভ"),
        R.id.cancel to listOf("বাতিল করুন", "ক্যানসেল"),
        R.id.retry to listOf("আবার", "আবার চেষ্টা"),
        R.id.installVoice to listOf("কণ্ঠ ইনস্টল"),
        android.R.id.button1 to listOf("হ্যাঁ", "ঠিক আছে", "ওকে", "ok"),
        android.R.id.button2 to listOf("না", "বাতিল করুন", "ক্যানসেল"),
    )

    /** @param playing for the one button that both starts and pauses: only the name it has now may press it */
    fun of(id: Int, playing: Boolean): List<String> =
        if (id == R.id.playPause) { if (playing) PAUSE else PLAY } else byButton[id].orEmpty()
}
