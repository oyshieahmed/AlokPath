package com.oyshie.banglareader.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.oyshie.banglareader.R
import com.oyshie.banglareader.camera.FrameAdvisor.Advice
import com.oyshie.banglareader.camera.PhoneLevel
import com.oyshie.banglareader.camera.PhoneLevel.Tip
import com.oyshie.banglareader.speech.Guide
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Helping a person who can't see the screen to a photo that can be read. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w360dp-h806dp-xhdpi")
class PhotoHelpTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun waiting() = Guide::class.java.getDeclaredField("pending").apply { isAccessible = true }.get(Guide) as String?

    @Before fun setUp() { Guide.appVisible = true }

    @Test fun phoneIsHeldFlatOverATable() {
        assertNull(PhoneLevel.tip(0.5f, -0.8f, 9.7f))
        assertEquals(Tip.TOP_DOWN, PhoneLevel.tip(0f, 4f, 9f))
        assertEquals(Tip.TOP_UP, PhoneLevel.tip(1f, -4f, 9f))
        assertEquals(Tip.RIGHT_DOWN, PhoneLevel.tip(4f, 1f, 9f))
        assertEquals(Tip.RIGHT_UP, PhoneLevel.tip(-4f, 1f, 9f))
        assertNull("a book held upright", PhoneLevel.tip(0f, 9f, 3f))
    }

    private fun importScreen(mayRetry: Boolean): ImportActivity {
        ImportActivity.inputFile(app).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        return Robolectric.buildActivity(
            ImportActivity::class.java, Intent().putExtra(Extras.KIND, "CAMERA").putExtra(Extras.MAY_RETRY, mayRetry),
        ).create().get()
    }

    private fun nothingFound(a: ImportActivity) = ImportActivity::class.java
        .getDeclaredMethod("finishImport", List::class.java, Int::class.java, Int::class.java).apply { isAccessible = true }
        .invoke(a, emptyList<Any>(), 1, 1)

    @Test fun photoWithoutAPageLeadsBackToTheCamera() {
        val a = importScreen(mayRetry = true)
        ImportActivity::class.java.getDeclaredField("problem").apply { isAccessible = true }.set(a, Advice.NO_PAGE)
        nothingFound(a)
        assertTrue(a.isFinishing)
        assertEquals(ImportActivity.RESULT_RETRY, shadowOf(a).resultCode)
        assertEquals("NO_PAGE", shadowOf(a).resultIntent.getStringExtra(Extras.PROBLEM))

        val b = importScreen(mayRetry = false)
        nothingFound(b)
        assertFalse("after a few times the person decides", b.isFinishing)
        assertEquals(View.VISIBLE, b.findViewById<View>(R.id.retry).visibility)
    }

    @Test fun cameraOpensAgainAFewTimesAndThenAsks() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val shadow = shadowOf(main)
        fun next(): Intent { while (true) { val i = shadow.nextStartedActivityForResult ?: error("nothing started"); if ("Guided" !in "${i.intent.component}" || "Camera" in "${i.intent.component}") return i.intent } }
        fun answer(request: Int, code: Int, data: Intent?) =
            Activity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
                .apply { isAccessible = true }.invoke(main, request, code, data)
        main.findViewById<View>(R.id.takePhoto).performClick()
        val may = mutableListOf<Boolean>()
        repeat(4) { n ->
            val camera = next()
            assertEquals(if (n == 0) null else "NO_PAGE", camera.getStringExtra(Extras.PROBLEM))
            java.io.File(camera.getStringExtra(Extras.OUTPUT_PATH)!!).writeBytes(ByteArray(10))
            answer(1, Activity.RESULT_OK, Intent())
            may += next().getBooleanExtra(Extras.MAY_RETRY, false)
            answer(4, ImportActivity.RESULT_RETRY, Intent().putExtra(Extras.KIND, "CAMERA").putExtra(Extras.PROBLEM, "NO_PAGE"))
        }
        assertEquals(listOf(true, true, true, false), may)
    }

    @Test fun theProblemIsSeenInThePhoto() {
        val a = importScreen(true)
        val look = ImportActivity::class.java.getDeclaredMethod("problemOf", Bitmap::class.java).apply { isAccessible = true }
        fun photo(paper: Int, ink: Int?, x0: Int = 200, x1: Int = 1300) = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); c.drawColor(paper)
            if (ink != null) {
                val p = Paint().apply { color = ink; textSize = 44f }
                for (y in 250..1750 step 70) { c.save(); c.clipRect(x0, 0, x1, 2000); c.drawText("mnhu ".repeat(40), x0.toFloat(), y.toFloat(), p); c.restore() }
            }
        }
        assertEquals(Advice.NO_PAGE, look.invoke(a, photo(Color.LTGRAY, null)))
        assertEquals(Advice.TOO_DARK, look.invoke(a, photo(Color.rgb(15, 15, 15), Color.BLACK)))
        assertEquals(Advice.GOOD, look.invoke(a, photo(Color.WHITE, Color.BLACK)))
        assertEquals(Advice.RAISE, look.invoke(a, photo(Color.WHITE, Color.BLACK, 0, 1500)))
    }

    private fun camera(problem: String? = null): GuidedCameraActivity {
        // There is no camera here: it stays at asking for permission, and the frames are made up.
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        pass(60_000)
        return Robolectric.buildActivity(
            GuidedCameraActivity::class.java,
            Intent().putExtra(Extras.OUTPUT_PATH, "${app.cacheDir}/p.jpg").putExtra(Extras.PROBLEM, problem),
        ).create().get()
    }

    private fun see(a: GuidedCameraActivity, advice: Advice, ms: Long) {
        val m = GuidedCameraActivity::class.java.getDeclaredMethod("onAdvice", Advice::class.java).apply { isAccessible = true }
        var left = ms
        while (left > 0) { m.invoke(a, advice); pass(100); left -= 100 }
    }

    private fun field(name: String) = GuidedCameraActivity::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Test fun lostPersonHearsAWayThatNeedsNoEyes() {
        val a = camera()
        field("startedAt").set(a, SystemClock.elapsedRealtime())
        val heard = mutableSetOf<String?>()
        repeat(15) { see(a, Advice.NO_PAGE, 1000); heard += waiting() }
        assertTrue(a.getString(R.string.bn_cam_find) in heard)
        // Heard to its end: about nine seconds.
        assertEquals(a.getString(R.string.bn_cam_find), waiting())
    }

    @Test fun slantedPhoneIsToldAtMostThreeTimes() {
        val a = camera()
        field("slant").set(a, Tip.TOP_DOWN)
        see(a, Advice.GOOD, 3000 * 4)
        assertEquals(3, field("slantSaid").get(a))
        see(a, Advice.GOOD, 4000)
        assertTrue("then it goes on to the photo", field("goodSince").get(a) as Long > 0)
    }

    @Test fun everyProblemHasItsOwnWords() {
        val a = camera()
        val text = GuidedCameraActivity::class.java.getDeclaredMethod("retryText", String::class.java).apply { isAccessible = true }
        val all = listOf("TOO_DARK", "NO_PAGE", "RAISE", "LOWER", "GOOD").map { text.invoke(a, it) as String }
        assertEquals(5, all.toSet().size)
        assertTrue(all.all { "%" !in it && "বাতিল করতে" in it })
    }

    @Test fun tapWithoutAPageTakesNoPhotoTheFirstTime() {
        val a = camera()
        // Only that there is a camera counts here.
        val capture = androidx.camera.core.ImageCapture.Builder().build()
        field("capture").set(a, capture)
        see(a, Advice.NO_PAGE, 1500)
        val tap = GuidedCameraActivity::class.java.getDeclaredMethod("onTap").apply { isAccessible = true }
        tap.invoke(a)
        assertEquals(a.getString(R.string.bn_cam_nothing_there), waiting())
        assertEquals("no photo waits", 0L, field("tappedAt").get(a))
        see(a, Advice.NO_PAGE, 3000)
        assertEquals("heard to its end", a.getString(R.string.bn_cam_nothing_there), waiting())
        tap.invoke(a)
        assertTrue("the second tap takes it", field("tappedAt").get(a) as Long > 0)
    }
}
