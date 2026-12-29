package com.oyshie.banglareader.voice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.BlockSource
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.SourceType
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.ui.Extras
import com.oyshie.banglareader.ui.GuidedButton
import com.oyshie.banglareader.ui.GuidedTouchActivity
import com.oyshie.banglareader.ui.LibraryActivity
import com.oyshie.banglareader.ui.MainActivity
import com.oyshie.banglareader.ui.ReaderActivity
import com.oyshie.banglareader.ui.ReviewActivity
import com.oyshie.banglareader.ui.TypeTextActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.util.concurrent.TimeUnit

/** Speaking to the app, with a pretend microphone. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w360dp-h806dp-xhdpi")
class VoiceControlTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        Guide.appVisible = true
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val service = ComponentName(app, "Ears")
        shadowOf(app.packageManager).addServiceIfNotPresent(service)
        shadowOf(app.packageManager).addIntentFilterForService(service, IntentFilter("android.speech.RecognitionService"))
    }

    @After fun tearDown() = VoiceControl.cancelCurrent()

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun ears() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    /** No voice speaks in a test, so the longest wait for the question passes first. */
    private fun waitForEars() {
        repeat(120) { if (ShadowSpeechRecognizer.getLatestSpeechRecognizer() === heardWith) pass(500) }
        heardWith = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    }

    private var heardWith: SpeechRecognizer? = null

    private fun say(vararg words: String) {
        waitForEars()
        assertTrue("listening", VoiceControl.isBusy)
        ears().triggerOnResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(*words)) })
        pass(500)
    }

    private fun fail(error: Int) { waitForEars(); ears().triggerOnError(error); pass(500) }

    private fun waiting(): String? = Guide::class.java.getDeclaredField("pending").apply { isAccessible = true }.get(Guide) as String?

    private fun document(parts: Int = 4): String {
        val doc = ReadingDocument(title = "ক", createdAt = 1, sourceType = SourceType.TYPED,
            blocks = (1..parts).map { ReadingBlock(page = 1, text = "খ $it", confidence = 90, source = BlockSource.OCR) }.toMutableList())
        DocumentStore(app).save(doc)
        return doc.id
    }

    private fun home() = Robolectric.buildActivity(GuidedTouchActivity::class.java).setup()
    private fun <A : Activity> open(type: Class<A>, id: String? = null) =
        Robolectric.buildActivity(type, Intent().putExtra(Extras.DOC_ID, id)).setup().get()
    private fun Activity.press(id: Int) = findViewById<Button>(id).performClick()
    private fun started(a: Activity) = shadowOf(a).nextStartedActivity?.component?.className?.substringAfterLast('.')

    @Test fun everyHomeButtonOpensBySpeaking() {
        document()
        for (b in GuidedButton.entries - GuidedButton.VOICE) {
            val a = home().get()
            a.press(R.id.voiceCommand)
            say(a.getString(b.label))
            assertFalse(VoiceControl.isBusy)
            if (b == GuidedButton.INSTRUCTIONS) {
                assertEquals(GuidedButton.introduction(a), waiting())
            } else {
                assertTrue("$b", a.isFinishing)
                assertEquals(b.name, shadowOf(a).resultIntent.getStringExtra(GuidedTouchActivity.EXTRA_CHOSEN))
            }
        }
    }

    @Test fun permissionIsAskedOnceAndNoIsRespected() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val c = home()
        val a = c.get()
        a.press(R.id.voiceCommand)
        assertEquals(a.getString(R.string.bn_voice_permission), waiting())
        assertFalse(VoiceControl.isBusy)
        c.pause().resume()
        assertEquals(a.getString(R.string.bn_voice_not_allowed), waiting())
        a.press(R.id.voiceCommand)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        c.pause().resume()
        assertTrue(VoiceControl.isBusy)
    }

    @Test fun unclearSpeechAsksAgainThenGivesUp() {
        val a = home().get()
        a.press(R.id.voiceCommand)
        say("ছবি")
        val which = waiting()!!
        assertTrue(which, which.contains(a.getString(R.string.take_photo)) && which.contains(a.getString(R.string.open_image)))
        say("কিছু একটা")
        assertEquals(a.getString(R.string.bn_voice_again), waiting())
        fail(SpeechRecognizer.ERROR_NO_MATCH)
        assertFalse(VoiceControl.isBusy)
        assertEquals(a.getString(R.string.bn_voice_give_up), waiting())
        assertFalse(a.isFinishing)
    }

    @Test fun problemsAreSpoken() {
        val a = home().get()
        a.press(R.id.voiceCommand)
        fail(SpeechRecognizer.ERROR_NETWORK)
        assertEquals(a.getString(R.string.bn_voice_internet), waiting())
        a.press(R.id.voiceCommand)
        fail(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertTrue("another kind of Bangla is tried", VoiceControl.isBusy)
        fail(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertEquals(a.getString(R.string.bn_voice_no_bangla), waiting())
    }

    @Test fun touchingOrLeavingStopsListening() {
        val c = home()
        c.get().press(R.id.voiceCommand)
        assertTrue(VoiceControl.isBusy)
        c.pause()
        assertFalse(VoiceControl.isBusy)
    }

    @Test fun readerButtons() {
        val a = open(ReaderActivity::class.java, document())
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.voiceCommand).visibility)
        fun part() = a.findViewById<TextView>(R.id.blockText).text.toString()
        a.press(R.id.voiceCommand); say("পরের অংশ")
        assertEquals("খ 2", part())
        a.press(R.id.voiceCommand); say("আগের")
        assertEquals("খ 1", part())
        a.press(R.id.voiceCommand); say("লেখা ঠিক করুন")
        assertEquals("ReviewActivity", started(a))
    }

    @Test fun readingGoesOnAfterACommandAndPauseMeansPause() {
        val a = open(ReaderActivity::class.java, document())
        val playing = ReaderActivity::class.java.getDeclaredField("playing").apply { isAccessible = true }
        playing.set(a, true)
        ReaderActivity::class.java.getDeclaredMethod("updatePlayButton").apply { isAccessible = true }.invoke(a)
        a.press(R.id.voiceCommand)
        assertEquals("silent while listening", false, playing.get(a))
        // The pretend phone has no voice, so what counts is that the screen was reading when the button was pressed.
        say("থামান")
        assertEquals(false, playing.get(a))
        assertEquals(a.getString(R.string.speech_paused), a.findViewById<TextView>(R.id.status).text.toString())
    }

    /** As the phone may hear them, while the welcome message is being said. */
    @Test fun everyReadingButtonAnswersToItsNames() {
        val id = document()
        val ids = listOf(R.id.goHome, R.id.previous, R.id.next, R.id.stop, R.id.repeat, R.id.bookmark, R.id.slower,
            R.id.faster, R.id.voice, R.id.bookmarks, R.id.edit, R.id.buttonMap)
        val a = open(ReaderActivity::class.java, id)
        val names = ids.map { listOf(a.findViewById<Button>(it).text.toString()) + VoiceNames.of(it, false) } +
            listOf(listOf(a.getString(R.string.play)) + VoiceNames.of(R.id.playPause, false)) +
            listOf(listOf(a.getString(R.string.pause)) + VoiceNames.of(R.id.playPause, true))
        val wrong = names.flatMapIndexed { i, all -> all.filter { VoiceMatch.find(listOf(it), names) != VoiceMatch.Result.Found(i) } }
        assertEquals(emptyList<String>(), wrong)
        for ((heard, i) in listOf("বুক মার্ক" to 5, "Bookmark" to 5, "বুক মার্ক তালিকা" to 9, "আগের অংশে যান" to 1, "পরেরঅংশ" to 2, "Next" to 2))
            assertEquals(heard, VoiceMatch.Result.Found(i), VoiceMatch.find(listOf(heard), names))
    }

    @Test fun aSpokenButtonSaysWhatItDidAndReadingGoesOn() {
        val a = open(ReaderActivity::class.java, document())
        fun field(name: String) = ReaderActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
        fun read() {
            // Pressing play is what makes the text be read; the pretend phone's voice never gets ready.
            val player = field("player").get(a)
            player.javaClass.getDeclaredField("status").apply { isAccessible = true }
                .set(player, com.oyshie.banglareader.speech.SpeechPlayer.Status.READY)
            field("playing").set(a, true)
            ReaderActivity::class.java.getDeclaredMethod("updatePlayButton").apply { isAccessible = true }.invoke(a)
        }
        val spoken = { shadowOf(field("player").get(a).let { p -> p.javaClass.getDeclaredField("tts").apply { isAccessible = true }.get(p) as android.speech.tts.TextToSpeech }).lastSpokenText?.toString() }
        for ((word, reply) in listOf(
            "বুকমার্ক" to R.string.bn_bookmark_added_short, "বুক মার্ক" to R.string.bn_bookmark_exists_short,
            "আগের অংশ" to R.string.bn_first_part_short,
        )) {
            read(); a.press(R.id.voiceCommand); say(word)
            assertEquals(word, a.getString(reply), spoken())
            assertEquals("$word: goes on", true, field("playing").get(a))
        }
        read(); a.press(R.id.voiceCommand); say("দ্রুত")
        assertEquals(a.getString(R.string.bn_speed_short, 110), spoken())
        read(); a.press(R.id.voiceCommand); say("চালু")
        assertEquals("was reading already", true, field("playing").get(a))
        assertEquals("খ 1", spoken())
        read(); a.press(R.id.voiceCommand); say("থামান")
        assertEquals(false, field("playing").get(a))
        a.press(R.id.voiceCommand); say("বুকমার্ক তালিকা")
        assertTrue(ShadowAlertDialog.getLatestDialog().isShowing)
    }

    @Test fun deletingADocumentBySpeakingAsksFirst() {
        val id = document()
        val a = open(LibraryActivity::class.java)
        a.press(R.id.voiceCommand); say("এক নম্বর")
        val actions = ShadowAlertDialog.getLatestDialog() as AlertDialog
        assertTrue(actions.isShowing)
        assertTrue("the box is read out", waiting()!!.contains(a.getString(R.string.rename)))
        say("মুছুন")
        val sure = ShadowAlertDialog.getLatestDialog() as AlertDialog
        assertTrue(sure !== actions && sure.isShowing)
        assertNotNull(DocumentStore(app).load(id))
        say("না")
        assertFalse(sure.isShowing)
        assertNotNull("no keeps it", DocumentStore(app).load(id))
        a.press(R.id.voiceCommand); say("প্রথম"); say("মুছুন"); say("হ্যাঁ")
        assertNull(DocumentStore(app).load(id))
    }

    @Test fun sayingCancelDoesNothingElse() {
        val a = open(ReaderActivity::class.java, document())
        a.press(R.id.voiceCommand); say("কিছু না")
        assertFalse(VoiceControl.isBusy)
        assertEquals(a.getString(R.string.bn_voice_cancelled), waiting())
        assertFalse(a.isFinishing)
        assertNull(started(a))
    }

    private fun touch(w: android.view.Window, x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            android.view.MotionEvent.obtain(now, now, action, x, y, 0).also { w.callback.dispatchTouchEvent(it) }.recycle()
        }
        pass(200)
    }

    private fun touch(w: android.view.Window, v: View) {
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        touch(w, at[0] + v.width / 2f, at[1] + v.height / 2f)
    }

    @Test fun onEveryScreenOneTapNamesAndTwoTapsPress() {
        val id = document()
        val a = open(ReaderActivity::class.java, id)
        val next = a.findViewById<Button>(R.id.next)
        fun part() = a.findViewById<TextView>(R.id.blockText).text.toString()
        touch(a.window, next)
        assertTrue(waiting()!!.startsWith(next.text))
        assertEquals("one tap only names", "খ 1", part())
        touch(a.window, next)
        assertEquals("খ 2", part())
        touch(a.window, next); pass(5000); touch(a.window, next)
        assertEquals("too late for a second tap", "খ 2", part())

        val l = open(LibraryActivity::class.java)
        val row = l.findViewById<android.widget.ListView>(R.id.list).getChildAt(0)
        touch(l.window, row)
        assertTrue(waiting()!!.startsWith("ক"))
        assertNull(ShadowAlertDialog.getLatestDialog())
        touch(l.window, row)
        assertTrue(ShadowAlertDialog.getLatestDialog().isShowing)
    }

    private fun hold(w: android.view.Window, x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, x, y, 0).also { w.callback.dispatchTouchEvent(it) }.recycle()
        pass(1000)
        android.view.MotionEvent.obtain(now, now + 1000, android.view.MotionEvent.ACTION_UP, x, y, 0).also { w.callback.dispatchTouchEvent(it) }.recycle()
        pass(200)
    }

    @Test fun holdingAFingerAnywhereCancelsTheReadingOfAPage() {
        val file = com.oyshie.banglareader.ui.ImportActivity.inputFile(app)
        for ((x, y) in listOf(100f to 300f, 360f to 800f, 600f to 1500f)) {
            file.parentFile!!.mkdirs(); file.writeBytes(ByteArray(10))
            val a = Robolectric.buildActivity(com.oyshie.banglareader.ui.ImportActivity::class.java, Intent().putExtra(Extras.KIND, "IMAGE")).setup().get()
            pass(100)
            // Without a text reader this fails at once here, and then "try again" has the same place.
            // How long its message is there depends on the computer; on a phone it is this one.
            a.findViewById<android.widget.TextView>(R.id.status).setText(R.string.unreadable); pass(100)
            val middle = listOf(R.id.cancel, R.id.retry).map { a.findViewById<View>(it) }.single { it.visibility == View.VISIBLE }
            assertTrue("fills the middle: ${middle.height}", middle.height > 700)
            System.getenv("SHOT")?.let { shot ->
                val root = a.window.decorView
                val picture = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                root.draw(android.graphics.Canvas(picture))
                java.io.File(shot.replace(".png", "-Import.png")).outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            }
            hold(a.window, x, y)
            assertTrue(a.isFinishing)
            assertEquals("MainActivity", started(a))
        }
    }

    @Test fun holdingAFingerCancelsABoxAndNothingElse() {
        val id = document()
        val a = open(LibraryActivity::class.java)
        val list = a.findViewById<android.widget.ListView>(R.id.list)
        list.performItemClick(list, 0, 0)
        val box = ShadowAlertDialog.getLatestDialog() as AlertDialog
        pass(100)
        val row = box.listView.getChildAt(box.listView.childCount - 1)
        val at = IntArray(2).also { row.getLocationOnScreen(it) }
        hold(box.window!!, at[0] + 50f, at[1] + 20f)
        assertFalse(box.isShowing)
        assertEquals(a.getString(R.string.bn_voice_cancelled), waiting())
        assertNotNull(DocumentStore(app).load(id))
        assertTrue(ShadowAlertDialog.getLatestDialog() === box)
    }

    @Test fun oneTapAnywhereStopsReading() {
        val a = open(ReaderActivity::class.java, document())
        val playing = ReaderActivity::class.java.getDeclaredField("playing").apply { isAccessible = true }
        fun read() {
            playing.set(a, true)
            ReaderActivity::class.java.getDeclaredMethod("updatePlayButton").apply { isAccessible = true }.invoke(a)
        }
        read(); touch(a.window, a.findViewById(R.id.textScroll)); pass(5000)
        assertEquals("beside the buttons", false, playing.get(a))
        read(); touch(a.window, a.findViewById(R.id.playPause))
        assertEquals("one tap is enough to pause", false, playing.get(a))
        assertEquals(a.getString(R.string.speech_paused), a.findViewById<TextView>(R.id.status).text.toString())
        read(); touch(a.window, a.findViewById(R.id.slower)); pass(5000)
        assertEquals("named only, and stays quiet", false, playing.get(a))
    }

    private fun twoFingers(w: android.view.Window) {
        val t = android.os.SystemClock.uptimeMillis()
        val ids = Array(2) { n -> android.view.MotionEvent.PointerProperties().apply { id = n; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
        // Over the buttons: where the fingers are must not matter.
        val at = Array(2) { n -> android.view.MotionEvent.PointerCoords().apply { x = 200f + 200 * n; y = 1000f; pressure = 1f; size = 1f } }
        val second = 1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
        for ((action, n) in listOf(
            android.view.MotionEvent.ACTION_DOWN to 1,
            android.view.MotionEvent.ACTION_POINTER_DOWN or second to 2,
            android.view.MotionEvent.ACTION_POINTER_UP or second to 2,
            android.view.MotionEvent.ACTION_UP to 1,
        )) {
            android.view.MotionEvent.obtain(t, t, action, n, ids, at, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                .also { w.callback.dispatchTouchEvent(it) }.recycle()
        }
    }

    @Test fun twoFingersOrATapOnTheTextSkipTheButtonNamesAndStartReading() {
        val a = open(ReaderActivity::class.java, document())
        fun field(name: String) = ReaderActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
        val player = field("player").get(a)
        val ready = player.javaClass.getDeclaredField("status").apply { isAccessible = true }
        val skips = listOf({ twoFingers(a.window) }, { touch(a.window, a.findViewById(R.id.textScroll)) })
        for (skip in skips) {
            ready.set(player, com.oyshie.banglareader.speech.SpeechPlayer.Status.READY)
            field("playing").set(a, true); field("introPlaying").set(a, true)
            skip()
            assertEquals("goes on with the text", true, field("playing").get(a))
            assertEquals(false, field("introPlaying").get(a))
            skip(); pass(5000)
            assertEquals("the next one stops it", false, field("playing").get(a))
        }
    }

    @Test fun boxOpenedByTouchHasItsOwnSpeakingButton() {
        document()
        val a = open(LibraryActivity::class.java)
        a.findViewById<android.widget.ListView>(R.id.list).let { it.performItemClick(it, 0, 0) }
        val box = ShadowAlertDialog.getLatestDialog() as AlertDialog
        assertFalse(VoiceControl.isBusy)
        box.findViewById<Button>(R.id.voiceCommand).performClick()
        say("শুনুন")
        assertEquals("ReaderActivity", started(a))
    }

    /** Choosing used to leave the voice reading the rest of the list. */
    @Test fun choosingInABoxStopsTheListBeingReadOut() {
        document()
        val a = open(LibraryActivity::class.java)
        fun openBox(): AlertDialog {
            a.findViewById<android.widget.ListView>(R.id.list).let { it.performItemClick(it, 0, 0) }
            pass(100)
            assertTrue(waiting()!!.contains(a.getString(R.string.rename)))
            return ShadowAlertDialog.getLatestDialog() as AlertDialog
        }
        val box = openBox()
        val row = box.listView.getChildAt(0)
        val at = IntArray(2).also { row.getLocationOnScreen(it) }
        repeat(2) { touch(box.window!!, at[0] + row.width / 2f, at[1] + row.height / 2f) }
        assertNull("silent at once", waiting())
        pass(300)
        assertFalse(box.isShowing)
        assertEquals("ReaderActivity", started(a))

        openBox().cancel()
        pass(100)
        assertNull("silent after Back", waiting())
    }

    @Test fun sampleBoxChosenBySpeakingIsAnsweredBySpeaking() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        val opened = shadowOf(a).nextStartedActivityForResult
        c.pause()
        shadowOf(a).receiveResult(opened.intent, GuidedTouchActivity.RESULT_CHOSEN,
            Intent().putExtra(GuidedTouchActivity.EXTRA_CHOSEN, "SAMPLE").putExtra(GuidedTouchActivity.EXTRA_BY_VOICE, true))
        c.resume()
        assertTrue(VoiceControl.isBusy)
        say("ইংরেজি পাতা")
        assertEquals("ImportActivity", shadowOf(a).nextStartedActivityForResult?.intent?.component?.className?.substringAfterLast('.'))
    }

    @Test fun otherScreensHaveTheButtonAtTheBottom() {
        val id = document()
        for (a in listOf(open(ReviewActivity::class.java, id), open(TypeTextActivity::class.java), open(LibraryActivity::class.java), open(ReaderActivity::class.java, id))) {
            val v = a.findViewById<View>(R.id.voiceCommand)
            val at = IntArray(2).also { v.getLocationOnScreen(it) }
            val content = a.findViewById<View>(android.R.id.content)
            val end = IntArray(2).also { content.getLocationOnScreen(it) }[1] + content.height
            assertEquals(a.javaClass.simpleName, View.VISIBLE, v.visibility)
            System.getenv("SHOT")?.let { shot ->
                val root = a.window.decorView
                val picture = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                root.draw(android.graphics.Canvas(picture))
                java.io.File(shot.replace(".png", "-${a.javaClass.simpleName}.png")).outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            }
            assertTrue("${a.javaClass.simpleName} height ${v.height} bottom ${at[1] + v.height} of $end", v.height >= 96 && end - (at[1] + v.height) in 0..60)
        }
    }
}
