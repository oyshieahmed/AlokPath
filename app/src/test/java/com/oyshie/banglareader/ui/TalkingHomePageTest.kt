package com.oyshie.banglareader.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.TextView
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.model.BlockSource
import com.oyshie.banglareader.model.ReadingBlock
import com.oyshie.banglareader.model.ReadingDocument
import com.oyshie.banglareader.model.SourceType
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchFeedback
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The real screens on a simulated phone with the itel A70's Android version and screen size. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w360dp-h806dp-xhdpi")
class TalkingHomePageTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val am get() = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private val vibrator get() = shadowOf(app.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator)

    private fun talkBack(on: Boolean) {
        shadowOf(am).setEnabled(on)
        shadowOf(am).setTouchExplorationEnabled(on)
    }

    @Before fun setUp() { Guide.appVisible = true; talkBack(false) }
    @After fun tearDown() { talkBack(false) }

    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)

    private fun touch(a: Activity, action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, action, x, y, 0).also { a.dispatchTouchEvent(it); it.recycle() }
    }

    private fun view(a: Activity, b: GuidedButton) = a.findViewById<View>(R.id.touchRows).findViewWithTag<Button>(b)

    private fun tap(a: Activity, b: GuidedButton) {
        val v = view(a, b)
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        tapAt(a, at[0] + v.width / 2f, at[1] + v.height / 2f)
    }

    private fun tapAt(a: Activity, x: Float, y: Float) {
        touch(a, MotionEvent.ACTION_DOWN, x, y); pass(80)
        touch(a, MotionEvent.ACTION_UP, x, y); pass(150)
    }

    private fun hold(a: Activity) {
        touch(a, MotionEvent.ACTION_DOWN, 200f, 500f); pass(1500)
        touch(a, MotionEvent.ACTION_UP, 200f, 500f); pass(100)
    }

    private fun openGuided(): ActivityController<GuidedTouchActivity> =
        Robolectric.buildActivity(GuidedTouchActivity::class.java).setup()

    private fun chosen(a: Activity) = shadowOf(a).resultIntent?.getStringExtra(GuidedTouchActivity.EXTRA_CHOSEN)
    private fun result(b: GuidedButton) = Intent().putExtra(GuidedTouchActivity.EXTRA_CHOSEN, b.name)

    private fun saveADocument(): String {
        val doc = ReadingDocument(title = "ক", createdAt = 1, sourceType = SourceType.TYPED,
            blocks = mutableListOf(ReadingBlock(page = 1, text = "খ", confidence = 90, source = BlockSource.OCR)))
        DocumentStore(app).save(doc)
        return doc.id
    }

    private fun main() = Robolectric.buildActivity(MainActivity::class.java).setup()
    private fun next(a: Activity) = shadowOf(a).nextStartedActivityForResult
    private fun name(i: Intent?) = i?.component?.className?.substringAfterLast('.')

    // ---- The Guided Touch screen ----

    @Test fun allHomeButtonsAreOnOneScreenWhereTheVoiceSays() {
        val home = main().get()
        val found = mutableSetOf<Int>()
        fun walk(v: View) { if (v is Button) found += v.id else if (v is android.view.ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) } }
        walk(home.findViewById(R.id.homeList))
        assertEquals(found, GuidedButton.entries.map { it.home }.toSet())

        val c = openGuided()
        val a = c.get()
        val message = a.findViewById<TextView>(R.id.touchMessage)
        Guide.onSpeaking!!()
        assertEquals("the phone is silent", a.getString(R.string.touch_muted), message.text.toString())
        a.getSystemService(android.media.AudioManager::class.java)
            .setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 8, 0)
        c.pause().stop().restart().resume()
        assertEquals(a.getString(if (Guide.isReady) R.string.touch_rule else R.string.touch_voice_starting), message.text.toString())
        Guide.onSpeaking!!()
        assertEquals(a.getString(R.string.touch_rule), message.text.toString())
        pass(0)
        val screen = a.findViewById<View>(R.id.touchRows)
        val text = GuidedButton.introduction(a)
        assertTrue("spoken on opening", spokenOrWaiting().contains(text))
        var bottom = 0
        var from = 0
        for (b in GuidedButton.entries) {
            val v = view(a, b)
            assertTrue("$b is big enough: ${v.height}", v.width > screen.width * 0.85 && v.height >= 96)
            assertTrue("$b is below the one before", v.top >= bottom)
            bottom = v.bottom
            assertEquals(a.getString(b.label), v.text.toString())
            val at = text.indexOf(a.getString(b.label), from)
            assertTrue("$b is explained in order", at >= from)
            from = at
        }
        assertTrue("nothing is cut off", bottom <= screen.height)
        println("INTRO ${text.length}: $text")
        if (System.getenv("SHOT") != null) {
            val root = a.window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bmp))
            java.io.File(System.getenv("SHOT")!!).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        }
    }

    @Test fun oneTapNamesTwoTapsOpenEveryButton() {
        saveADocument()
        for (b in GuidedButton.entries) {
            val a = openGuided().get()
            Guide.speak("x")
            tap(a, b)
            assertTrue("$b is named", spokenOrWaiting().contains(a.getString(R.string.bn_touch_name, a.getString(b.label))))
            assertArrayEquals(TouchFeedback.CORRECT, vibrator.pattern)
            assertFalse(a.isFinishing)
            tap(a, b)
            if (b == GuidedButton.VOICE) {
                assertTrue("this phone can't hear", spokenOrWaiting().contains(a.getString(R.string.bn_voice_none)))
            } else if (b == GuidedButton.INSTRUCTIONS) {
                assertTrue(spokenOrWaiting().contains(GuidedButton.introduction(a)))
            } else {
                assertTrue("$b opens", a.isFinishing)
                assertEquals(b.name, chosen(a))
            }
        }
    }

    @Test fun besideTheButtonsIsWrongAndOpensNothing() {
        val a = openGuided().get()
        val v = a.findViewById<View>(R.id.touchMessage)
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        repeat(2) { tapAt(a, at[0] + v.width / 2f, at[1] + v.height / 2f) }
        assertFalse(a.isFinishing)
        assertArrayEquals(TouchFeedback.WRONG, vibrator.pattern)
    }

    /** The mistake in 1.9.0: touching the screen before the voice had started threw the message away. */
    @Test fun touchingBeforeTheVoiceStartsDoesNotSilenceIt() {
        val a = openGuided().get()
        touch(a, MotionEvent.ACTION_DOWN, 300f, 700f)
        assertTrue(spokenOrWaiting().contains(GuidedButton.introduction(a)))
    }

    /** The phone's voice fails at first, then starts without Bangla, then works. */
    @Test fun aVoiceThatStartsBadlyIsTriedAgain() {
        fun field(name: String) = Guide::class.java.getDeclaredField(name).apply { isAccessible = true }
        fun engine() = field("tts").get(Guide) as android.speech.tts.TextToSpeech?
        field("tts").set(Guide, null); field("ready").set(Guide, false); field("restarts").set(Guide, 0)
        try {
            val a = openGuided().get()
            fun answer(status: Int) { shadowOf(engine()).onInitListener.onInit(status); pass(0) }
            val first = engine()
            answer(android.speech.tts.TextToSpeech.ERROR)
            pass(1000)
            val second = engine()
            assertTrue("started again", second != null && second !== first)
            answer(android.speech.tts.TextToSpeech.SUCCESS)
            pass(1000)
            assertTrue("started again", engine() != null && engine() !== second)
            org.robolectric.shadows.ShadowTextToSpeech.addLanguageAvailability(java.util.Locale("bn", "BD"))
            answer(android.speech.tts.TextToSpeech.SUCCESS)
            assertTrue(GuidedButton.introduction(a).endsWith(shadowOf(engine()).lastSpokenText))
        } finally {
            field("tts").set(Guide, null); field("ready").set(Guide, false)
        }
    }

    /** On a slow phone the voice starts late; a tap in between must not lose what the app says on opening. */
    @Test fun openingSaysTheAppNameAndTapsDoNotLoseTheIntroduction() {
        val c = openGuided()
        val a = c.get()
        val welcome = a.getString(R.string.bn_touch_welcome)
        assertTrue(welcome.contains(a.getString(R.string.app_name)))
        assertTrue(spokenOrWaiting().startsWith(welcome + " " + GuidedButton.introduction(a)))
        assertArrayEquals("felt at once", TouchFeedback.CORRECT, vibrator.pattern)
        tap(a, GuidedButton.PDF)
        assertTrue(spokenOrWaiting().contains(GuidedButton.introduction(a)))
        c.pause().stop().restart().resume()
        assertTrue("coming back to the app: ${spokenOrWaiting()}", spokenOrWaiting().contains(welcome + " " + GuidedButton.introduction(a)))
    }

    @Test fun aPersonWhoDoesNothingIsRemindedOnce() {
        val a = openGuided().get()
        val after = Guide::class.java.getDeclaredField("after").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (after.get(Guide) as () -> Unit)() // the introduction has ended
        pass(11_000)
        assertFalse(spokenOrWaiting().contains(a.getString(R.string.bn_touch_remind)))
        pass(2_000)
        assertTrue(spokenOrWaiting().contains(a.getString(R.string.bn_touch_remind)))
        Guide.speak("x")
        pass(60_000)
        assertFalse(spokenOrWaiting().contains(a.getString(R.string.bn_touch_remind)))
    }

    @Test fun holdingRepeatsInstructionsAndOpensNothing() {
        val a = openGuided().get()
        Guide.speak("x")
        hold(a)
        assertTrue(spokenOrWaiting().contains(GuidedButton.introduction(a)))
        assertFalse(a.isFinishing)
    }

    @Test fun nothingToContinueSaysSo() {
        val a = openGuided().get()
        repeat(2) { tap(a, GuidedButton.CONTINUE) }
        assertFalse(a.isFinishing)
        assertTrue(spokenOrWaiting().contains(a.getString(R.string.bn_touch_nothing_read)))
    }

    @Test fun leavingHalfwayForgetsTheFirstTap() {
        val c = openGuided()
        tap(c.get(), GuidedButton.PHOTO)
        c.pause().resume()
        tap(c.get(), GuidedButton.PHOTO)
        assertFalse(c.get().isFinishing)
    }

    @Test fun turningTalkBackOnClosesTheScreen() {
        val a = openGuided().get()
        talkBack(true)
        assertTrue(a.isFinishing)
        assertEquals(GuidedTouchActivity.RESULT_TALKBACK, shadowOf(a).resultCode)
    }

    @Test fun otherHelpersCanPressAButtonDirectly() {
        val a = openGuided().get()
        view(a, GuidedButton.LIBRARY).performAccessibilityAction(
            android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null)
        assertEquals("LIBRARY", chosen(a))
    }

    // ---- The normal home page ----

    /** Starts the app and makes [b] the choice on the talking page. */
    private fun choose(b: GuidedButton): ActivityController<MainActivity> {
        val c = main(); val a = c.get()
        val opened = next(a)
        assertEquals("GuidedTouchActivity", name(opened.intent))
        c.pause()
        shadowOf(a).receiveResult(opened.intent, GuidedTouchActivity.RESULT_CHOSEN, result(b))
        c.resume()
        return c
    }

    @Test fun everyChoiceOpensItsScreenAndThenComesBack() {
        saveADocument()
        for ((b, screen) in listOf(
            GuidedButton.PHOTO to "GuidedCameraActivity", GuidedButton.CONTINUE to "ReaderActivity",
            GuidedButton.LIBRARY to "LibraryActivity", GuidedButton.TYPE to "TypeTextActivity",
            GuidedButton.IMAGE to MediaStore.ACTION_PICK_IMAGES, GuidedButton.PDF to Intent.ACTION_OPEN_DOCUMENT,
        )) {
            val c = choose(b); val a = c.get()
            val started = next(a).intent
            assertEquals(screen, name(started) ?: started.action)
            assertNull("$b: nothing on top", next(a))
            c.pause().resume()
            assertEquals("GuidedTouchActivity", name(next(a).intent))
        }
    }

    @Test fun boxesStayOpenAndThenLeadBack() {
        for (b in listOf(GuidedButton.HELP, GuidedButton.SAMPLE)) {
            val a = choose(b).get()
            assertNull("$b box is not covered", next(a))
            org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
            pass(100)
            assertEquals("GuidedTouchActivity", name(next(a).intent))
        }
    }

    @Test fun exitAndBackLeaveTheApp() {
        assertTrue(choose(GuidedButton.EXIT).get().isFinishing)
        val c = main(); val a = c.get()
        val opened = next(a)
        c.pause()
        shadowOf(a).receiveResult(opened.intent, Activity.RESULT_CANCELED, null)
        assertTrue(a.isFinishing)
    }

    @Test fun cancelledPhotoComesBackAndSaysSo() {
        val c = choose(GuidedButton.PHOTO); val a = c.get()
        val camera = next(a)
        c.pause()
        shadowOf(a).receiveResult(camera.intent, Activity.RESULT_CANCELED, null)
        c.resume()
        assertEquals(a.getString(R.string.photo_cancelled), next(a).intent.getStringExtra(GuidedTouchActivity.EXTRA_NOTICE))
    }

    @Test fun talkBackGetsTheListWithOneTapButtons() {
        talkBack(true)
        val c = main(); val a = c.get()
        assertNull(next(a))
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.homeList).visibility)
        for ((id, screen) in listOf(R.id.takePhoto to "GuidedCameraActivity", R.id.library to "LibraryActivity", R.id.typeText to "TypeTextActivity")) {
            a.findViewById<Button>(id).performClick()
            assertEquals(screen, name(next(a).intent))
            c.pause().resume()
            assertNull(next(a))
        }
        talkBack(false)
        assertEquals("GuidedTouchActivity", name(next(a).intent))
    }

    @Test fun talkBackTurnedOnLaterLandsOnTheList() {
        val c = main(); val a = c.get()
        val opened = next(a)
        c.pause(); talkBack(true)
        shadowOf(a).receiveResult(opened.intent, GuidedTouchActivity.RESULT_TALKBACK, null)
        c.resume()
        assertNull(next(a))
        assertEquals(a.getString(R.string.touch_talkback), a.findViewById<TextView>(R.id.status).text.toString())
    }

    // ---- The listening page: right and wrong sounds beside the usual buttons ----

    @Test fun listeningPageAnswersEveryTap() {
        val doc = saveADocument()
        val a = Robolectric.buildActivity(ReaderActivity::class.java, Intent().putExtra(Extras.DOC_ID, doc)).setup().get()
        fun tapWindow(v: View, dx: Float, dy: Float) {
            val at = IntArray(2).also { v.getLocationOnScreen(it) }
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val now = SystemClock.uptimeMillis()
                MotionEvent.obtain(now, now, action, at[0] + dx, at[1] + dy, 0).also { a.window.callback.dispatchTouchEvent(it); it.recycle() }
            }
        }
        val button = a.findViewById<View>(R.id.repeat)
        tapWindow(button, button.width / 2f, button.height / 2f)
        assertArrayEquals(TouchFeedback.CORRECT, vibrator.pattern)
        val text = a.findViewById<View>(R.id.position)
        tapWindow(text, 5f, 5f)
        assertArrayEquals(TouchFeedback.WRONG, vibrator.pattern)
    }

    @Test fun messagesGetShortAfterThreeTimes() {
        val said = (1..5).map { Guide.shorten(app, "test", "full", "short") }
        assertEquals(listOf("full", "full", "full", "short", "short"), said)
    }

    /** Text handed to the voice; the simulated phone's voice may not be ready, so it can be waiting. */
    private fun spokenOrWaiting(): String {
        fun field(n: String) = Guide::class.java.getDeclaredField(n).apply { isAccessible = true }.get(Guide)
        val tts = field("tts") as? android.speech.tts.TextToSpeech
        return "${field("pending")} ${field("lastText")} ${tts?.let { shadowOf(it).lastSpokenText }}"
    }
}
