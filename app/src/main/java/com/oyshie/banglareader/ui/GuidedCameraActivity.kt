package com.oyshie.banglareader.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.KeyEvent
import android.view.Surface
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.oyshie.banglareader.R
import com.oyshie.banglareader.camera.PhoneLevel
import com.oyshie.banglareader.camera.BookWatch
import com.oyshie.banglareader.camera.FrameAdvisor
import com.oyshie.banglareader.camera.FrameAdvisor.Advice
import com.oyshie.banglareader.ocr.BanglaOcr
import com.oyshie.banglareader.ocr.PageTurn
import com.oyshie.banglareader.ocr.PageTurn.Turn
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.touch.TouchFeedback
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's own camera for people who can't see the screen.
 *
 * While the user aims, it says in Bangla what to do ("move the phone to the left",
 * "raise the phone a little", "hold still"). When the whole page, or both pages of an
 * open book, are in the picture and the phone is still, it takes the photo by itself.
 * Tapping anywhere on the screen, or a volume key, takes the photo as soon as the phone is still.
 *
 * Before the photo, the live picture is also checked for a book that lies upside down or
 * sideways, and the person is told how to turn it.
 *
 * Result: RESULT_OK with the photo saved to the file given in [Extras.OUTPUT_PATH];
 * RESULT_FALLBACK when this camera can't be used, so the phone's camera app is used instead.
 */
class GuidedCameraActivity : Activity(), LifecycleOwner {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private lateinit var adviceView: TextView
    private lateinit var output: File
    private lateinit var analysisThread: ExecutorService
    private val advisor = FrameAdvisor()

    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var taking = false

    private var lastSpoken: Advice? = null
    private var lastSpokenAt = 0L
    private var goodSince = 0L
    private var darkSince = 0L
    private var torchOn = false
    private var startedAt = 0L
    private var lastHintAt = 0L

    /** Reads a small piece of the live picture to see which way up the book is. */
    private val checkThread: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var checker: BanglaOcr? = null
    @Volatile private var closing = false
    private var photoUsed = false
    /** Used on the main thread only. */
    private val book = BookWatch()
    /** How crooked the book lay in the last checked frame, in degrees clockwise. */
    @Volatile private var tiltSeen = 0f
    private var crookedSaid = 0
    private var crookedSaidAt = 0L

    /** What is being said is heard to its end until then; only a photo or good news comes before. */
    private var quietUntil = 0L
    private var noPageSince = 0L
    private var findSaidAt = 0L
    /** The person was told that no page is in view; the next tap takes the photo all the same. */
    private var refusedAt = 0L
    /** How the phone is slanted now, and how often that was said. */
    private var slant: PhoneLevel.Tip? = null
    private var slantSaid = 0
    private var slantSaidAt = 0L
    private val slantWatch = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            slant = PhoneLevel.tip(e.values[0], e.values[1], e.values[2])
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    /** Set to have the next camera frame copied for a check. */
    private val frameWanted = AtomicBoolean(false)

    /** "The book is right now" is being said until then. */
    private var newsUntil = 0L

    private lateinit var feedback: TouchFeedback
    private val timer = Handler(Looper.getMainLooper())
    /** When the person tapped; the photo is taken once the phone is still again. 0: no tap waits. */
    private var tappedAt = 0L
    /** Counts photos, so a late answer about an earlier one is ignored. */
    private var shot = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registry.currentState = Lifecycle.State.CREATED
        setContentView(R.layout.activity_camera)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra(Extras.OUTPUT_PATH)
        if (path == null) {
            setResult(RESULT_FALLBACK)
            finish()
            return
        }
        output = File(path)
        adviceView = findViewById(R.id.advice)
        findViewById<Button>(R.id.shutter).setOnClickListener { onTap() }
        // The person changed their mind: a finger held down goes back without a photo.
        findViewById<Button>(R.id.shutter).setOnLongClickListener {
            feedback.correct()
            timer.removeCallbacksAndMessages(null)
            finish()
            true
        }
        feedback = TouchFeedback(this)
        analysisThread = Executors.newSingleThreadExecutor()
        Guide.init(this)

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            Guide.speak(getString(R.string.bn_camera_permission))
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERMISSION)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMISSION) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            setResult(RESULT_FALLBACK)
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        registry.currentState = Lifecycle.State.STARTED
    }

    override fun onResume() {
        super.onResume()
        val sensors = getSystemService(SENSOR_SERVICE) as? SensorManager
        (sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))
            ?.let { sensors?.registerListener(slantWatch, it, SensorManager.SENSOR_DELAY_UI) }
        registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onPause() {
        // A tap still waiting must not take a photo after the person has left.
        tappedAt = 0L
        timer.removeCallbacks(photoAfterTap)
        (getSystemService(SENSOR_SERVICE) as? SensorManager)?.unregisterListener(slantWatch)
        registry.currentState = Lifecycle.State.STARTED
        super.onPause()
    }

    override fun onStop() {
        registry.currentState = Lifecycle.State.CREATED
        super.onStop()
    }

    override fun onDestroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        if (::analysisThread.isInitialized) analysisThread.shutdown()
        closing = true
        if (!photoUsed) BanglaOcr.dropPrepared()
        timer.removeCallbacksAndMessages(null)
        checker?.cancel()
        // After a check that may still be running, never during it.
        checkThread.execute { checker?.close() }
        checkThread.shutdown()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event?.repeatCount == 0) onTap() // holding the key is still one press
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun startCamera() {
        // Loading the reader takes a moment, so it starts now and not at the first check.
        checkThread.execute { if (!closing) checker = try { BanglaOcr(this) {} } catch (e: Throwable) { null } }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = findViewById<PreviewView>(R.id.preview).surfaceProvider
                }
                val photo = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setTargetRotation(Surface.ROTATION_0) // the screen is locked upright
                    .build()
                // Fine enough to read print. If this phone can't do it beside the photo, its usual size.
                val fine = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    ).build()
                provider.unbindAll()
                camera = try {
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, photo, frames(fine))
                } catch (e: IllegalArgumentException) {
                    provider.unbindAll()
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, photo, frames(null))
                }
                capture = photo
                startedAt = SystemClock.elapsedRealtime()
                lastHintAt = startedAt
                if (tappedAt != 0L) {
                    // Tapped while the camera was starting: that photo is taken now.
                    tappedAt = startedAt
                    timer.postDelayed(photoAfterTap, STEADY_MAX_MS)
                    return@addListener
                }
                say(
                    intent.getStringExtra(Extras.PROBLEM)?.let { retryText(it) }
                        ?: Guide.shorten(this, "camera", getString(R.string.bn_camera_intro), getString(R.string.bn_camera_intro_short)),
                    force = true,
                )
            } catch (e: Exception) {
                setResult(RESULT_FALLBACK)
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun frames(size: ResolutionSelector?): ImageAnalysis {
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .apply { if (size != null) setResolutionSelector(size) }
            .build()
        analysis.setAnalyzer(analysisThread) { image ->
            var advice = Advice.NO_PAGE
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                val turned = image.imageInfo.rotationDegrees
                advice = advisor.analyze(bytes, image.width, image.height, plane.rowStride, turned)
                // Moving pictures are blurred, so the check waits for a still one.
                if (advice != Advice.HOLD_STILL && frameWanted.compareAndSet(true, false)) {
                    checkBook(bytes, image.width, image.height, plane.rowStride, turned)
                }
            } finally {
                image.close()
            }
            runOnUiThread { onAdvice(advice) }
        }
        return analysis
    }

    /** Which way up is the book in this frame? Answers on the main thread, later. */
    private fun checkBook(lum: ByteArray, width: Int, height: Int, rowStride: Int, rotation: Int) {
        try {
            checkThread.execute {
                val turn = try {
                    val ocr = checker
                    // Letters in a coarse picture are too small to read. Then the reading screen checks the photo.
                    if (ocr == null || closing || maxOf(width, height) < MIN_CHECK_SIZE) Turn.UNSURE
                    else {
                        val frame = greyBitmap(lum, width, height, rowStride, rotation)
                        try { ocr.findTurn(frame).also { tiltSeen = ocr.lastTilt } } finally { frame.recycle() }
                    }
                } catch (e: Throwable) {
                    Turn.UNSURE // a failed check must never stop the camera
                }
                runOnUiThread { onBookChecked(turn) }
            }
        } catch (e: RejectedExecutionException) {
            // The screen is closing.
        }
    }

    private fun onBookChecked(turn: Turn) {
        val now = SystemClock.elapsedRealtime()
        // Not while a photo is being taken: its messages come first.
        if (isFinishing || isDestroyed) return
        val say = book.result(turn, now)
        if (taking || tappedAt != 0L) return
        when (say) {
            BookWatch.Say.NOTHING -> {
                if (turn != Turn.NONE) return
                val crooked = kotlin.math.abs(tiltSeen) >= CROOKED
                if (!crooked && crookedSaid > 0 && crookedSaidAt != 0L) {
                    // The person turned the book after the warning, and should know that it helped.
                    crookedSaidAt = 0L
                    newsUntil = now + CHANGE_GAP_MS
                    Guide.speak(getString(R.string.bn_book_right_now))
                } else {
                    // The reading makes a crooked page level by itself, so this never keeps anyone waiting for long.
                    if (!crooked || crookedSaid >= MAX_CROOKED || now - crookedSaidAt < CROOKED_AGAIN_MS) return
                    crookedSaid++
                    crookedSaidAt = now
                    newsUntil = now + CROOKED_MESSAGE_MS
                    Guide.speak(getString(if (tiltSeen > 0) R.string.bn_book_crooked_left else R.string.bn_book_crooked_right))
                }
            }
            BookWatch.Say.RIGHT_NOW -> {
                newsUntil = now + CHANGE_GAP_MS
                Guide.speak(getString(R.string.bn_book_right_now))
            }
            BookWatch.Say.WRONG_WAY -> {
                val message = getString(
                    when (turn) {
                        Turn.RIGHT -> R.string.bn_book_turn_right
                        Turn.LEFT -> R.string.bn_book_turn_left
                        else -> R.string.bn_book_upside_down
                    },
                )
                adviceView.text = message
                feedback.wrong()
                Guide.speak(message)
            }
        }
        lastSpoken = null
        lastSpokenAt = now
        lastHintAt = now
        goodSince = 0L
        darkSince = 0L
    }

    private fun onAdvice(advice: Advice) {
        if (taking || isFinishing) return
        val now = SystemClock.elapsedRealtime()
        noPageSince = if (advice != Advice.NO_PAGE) 0L else if (noPageSince == 0L) now else noPageSince
        if (tappedAt != 0L) {
            // The tap itself shakes the phone. Wait for a still picture, but not for long.
            if (capture != null && now - tappedAt >= STEADY_MIN_MS && advice != Advice.HOLD_STILL) takePhoto(manual = true)
            return
        }
        if (book.startCheck(advice, now)) frameWanted.set(true)
        if (book.turningBook(now)) return
        adviceView.text = getString(textFor(advice))

        // Turn the phone's light on by itself when it stays too dark.
        if (advice == Advice.TOO_DARK) {
            if (darkSince == 0L) darkSince = now
            if (!torchOn && now - darkSince > 1500 && camera?.cameraInfo?.hasFlashUnit() == true) {
                torchOn = true
                camera?.cameraControl?.enableTorch(true)
                say(getString(R.string.bn_cam_light_on), force = true)
                return
            }
        } else {
            darkSince = 0L
        }

        // The whole page is in view, but seen from the side.
        val tip = slant
        if (advice == Advice.GOOD && tip != null && (slantSaid < MAX_SLANT || now - slantSaidAt < SLANT_GAP_MS)) {
            goodSince = 0L
            adviceView.text = getString(slantText(tip))
            if (slantSaid < MAX_SLANT && now >= newsUntil && now - lastSpokenAt >= SLANT_GAP_MS) {
                slantSaid++
                slantSaidAt = now
                say(getString(slantText(tip)), force = true)
            }
            return
        }

        if (advice == Advice.GOOD) {
            if (goodSince == 0L) {
                goodSince = now
                // "All good" would be untrue while the book lies wrong.
                if (!book.wrongWay && now >= newsUntil) say(getString(R.string.bn_cam_good), force = true)
            } else if (book.readyForPhoto(goodSince, now)) {
                takePhoto(manual = false)
            }
            return
        }
        goodSince = 0L

        // While the user can't get it right, remind them of the tap-anywhere shortcut.
        if (advice != Advice.NO_PAGE && now >= quietUntil && now - lastHintAt > HINT_EVERY_MS && now - startedAt > HINT_EVERY_MS) {
            lastHintAt = now
            say(getString(R.string.bn_cam_hint), force = true)
            return
        }
        if (noPageSince != 0L && now - noPageSince > LOST_MS && now - findSaidAt > FIND_AGAIN_MS && now >= quietUntil) {
            // "Hold it over the book" did not help: tell a way that needs no eyes.
            findSaidAt = now
            say(getString(R.string.bn_cam_find), force = true)
            return
        }
        say(getString(speechFor(advice)), advice)
    }

    private fun slantText(tip: PhoneLevel.Tip) = when (tip) {
        PhoneLevel.Tip.TOP_DOWN -> R.string.cam_top_down
        PhoneLevel.Tip.TOP_UP -> R.string.cam_top_up
        PhoneLevel.Tip.RIGHT_DOWN -> R.string.cam_right_down
        PhoneLevel.Tip.RIGHT_UP -> R.string.cam_right_up
    }

    /** What was wrong with the last photo and what to do now. */
    private fun retryText(problem: String): String {
        val (what, how) = when (Advice.entries.firstOrNull { it.name == problem }) {
            Advice.TOO_DARK -> R.string.bn_retry_dark to R.string.bn_retry_dark_tip
            Advice.NO_PAGE -> R.string.bn_retry_none to R.string.bn_retry_none_tip
            Advice.RAISE, Advice.MOVE_LEFT, Advice.MOVE_RIGHT, Advice.MOVE_FORWARD, Advice.MOVE_BACK ->
                R.string.bn_retry_cut to R.string.bn_retry_cut_tip
            Advice.LOWER -> R.string.bn_retry_far to R.string.bn_retry_far_tip
            Advice.HOLD_STILL, Advice.GOOD, null -> R.string.bn_retry_blur to R.string.bn_retry_blur_tip
        }
        return getString(R.string.bn_retry, getString(what), getString(how))
    }

    /** Speaks a new instruction soon, but repeats the same one only every few seconds. */
    private fun say(text: String, advice: Advice? = null, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now < maxOf(quietUntil, newsUntil)) return
        // The next advice waits: half a sentence helps nobody.
        quietUntil = now + text.length * MS_PER_LETTER
        val changed = advice != lastSpoken
        val wait = if (changed) CHANGE_GAP_MS else REPEAT_GAP_MS
        if (!force && now - lastSpokenAt < wait) return
        lastSpoken = advice
        lastSpokenAt = now
        Guide.speak(text)
    }

    private val photoAfterTap = Runnable { if (tappedAt != 0L && !isFinishing) takePhoto(manual = true) }

    /** Every tap is answered at once, with a short buzz and a word, whatever the camera is doing. */
    private fun onTap() {
        if (isFinishing) return
        feedback.tapped()
        if (taking || tappedAt != 0L) {
            Guide.speak(getString(if (capture == null) R.string.bn_cam_wait else R.string.bn_cam_busy))
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (capture != null && noPageSince != 0L && now - noPageSince > SURELY_NO_PAGE_MS && (refusedAt == 0L || now - refusedAt > REFUSED_MS)) {
            // Such a photo would only cost time. A second tap takes it anyway, in case the camera is wrong.
            refusedAt = now
            feedback.wrong()
            say(getString(R.string.bn_cam_nothing_there), force = true)
            return
        }
        refusedAt = 0L
        tappedAt = now
        if (capture == null) {
            Guide.speak(getString(R.string.bn_cam_wait))
            return
        }
        Guide.speak(getString(R.string.bn_cam_auto_taking))
        timer.postDelayed(photoAfterTap, STEADY_MAX_MS)
    }

    private fun takePhoto(manual: Boolean) {
        val cap = capture ?: return
        if (taking) return
        taking = true
        tappedAt = 0L
        timer.removeCallbacksAndMessages(null)
        val thisShot = ++shot
        if (!manual) Guide.speak(getString(R.string.bn_cam_auto_taking))
        adviceView.text = getString(R.string.cam_taking)
        output.parentFile?.mkdirs()
        // Loads while the photo is being saved, so that the reading starts sooner.
        BanglaOcr.prepare(this)
        // Some phones' cameras get stuck and never answer. Then the person can try again.
        timer.postDelayed({ if (taking && shot == thisShot) onPhotoFailed() }, PHOTO_TIMEOUT_MS)
        try {
            cap.takePicture(
                ImageCapture.OutputFileOptions.Builder(output).build(),
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        if (shot == thisShot && !isFinishing && !isDestroyed) usePhoto()
                    }

                    override fun onError(e: ImageCaptureException) {
                        if (shot == thisShot) onPhotoFailed()
                    }
                },
            )
        } catch (e: IllegalStateException) {
            onPhotoFailed()
        }
    }

    private fun onPhotoFailed() {
        if (isFinishing || isDestroyed) return
        shot++
        taking = false
        goodSince = 0L
        timer.removeCallbacksAndMessages(null)
        lastSpoken = null
        lastSpokenAt = SystemClock.elapsedRealtime()
        Guide.speak(getString(R.string.bn_cam_failed))
    }

    /** If the live check did not see the book lying right, the reading screen checks and turns the photo. */
    private fun usePhoto() {
        timer.removeCallbacksAndMessages(null)
        if (torchOn) camera?.cameraControl?.enableTorch(false)
        Guide.speak(getString(R.string.bn_cam_taken))
        photoUsed = true
        setResult(RESULT_OK, Intent().putExtra(Extras.TURN_CHECKED, book.surelyRight(SystemClock.elapsedRealtime())))
        finish()
    }

    private fun textFor(a: Advice) = when (a) {
        Advice.TOO_DARK -> R.string.cam_dark
        Advice.NO_PAGE -> R.string.cam_no_page
        Advice.HOLD_STILL -> R.string.cam_still
        Advice.RAISE -> R.string.cam_raise
        Advice.MOVE_LEFT -> R.string.cam_left
        Advice.MOVE_RIGHT -> R.string.cam_right
        Advice.MOVE_FORWARD -> R.string.cam_forward
        Advice.MOVE_BACK -> R.string.cam_back
        Advice.LOWER -> R.string.cam_lower
        Advice.GOOD -> R.string.cam_good
    }

    private fun speechFor(a: Advice) = textFor(a)

    companion object {
        const val RESULT_FALLBACK = RESULT_FIRST_USER + 1
        private const val REQ_PERMISSION = 7
        private const val CHANGE_GAP_MS = 1800L
        private const val REPEAT_GAP_MS = 4500L
        private const val HINT_EVERY_MS = 30_000L
        private const val MIN_CHECK_SIZE = 1000
        private const val CROOKED = 12f
        private const val CROOKED_MESSAGE_MS = 6000L
        /** After a tap: at least, and at most, this long until the photo. */
        private const val STEADY_MIN_MS = 250L
        private const val STEADY_MAX_MS = 900L
        private const val PHOTO_TIMEOUT_MS = 12_000L
        private const val MAX_CROOKED = 2
        private const val CROOKED_AGAIN_MS = 10_000L
        /** After this many tips about the slant the photo is taken all the same. */
        private const val MAX_SLANT = 3
        private const val SLANT_GAP_MS = 3500L
        /** Without a page for this long, the person needs a better tip. */
        private const val LOST_MS = 9000L
        private const val FIND_AGAIN_MS = 25_000L
        private const val SURELY_NO_PAGE_MS = 700L
        private const val REFUSED_MS = 20_000L
        /** About how long the voice takes. */
        private const val MS_PER_LETTER = 75L

        /** The brightness part of a camera frame as an upright picture. */
        fun greyBitmap(lum: ByteArray, width: Int, height: Int, rowStride: Int, rotation: Int): Bitmap {
            val pixels = IntArray(width * height)
            for (y in 0 until height) for (x in 0 until width) {
                val v = lum[y * rowStride + x].toInt() and 0xff
                pixels[y * width + x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v
            }
            val asSeen = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
            return BanglaOcr.turnBitmap(asSeen, rotation).also { if (it !== asSeen) asSeen.recycle() }
        }
    }
}
