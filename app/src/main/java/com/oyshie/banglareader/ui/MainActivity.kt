package com.oyshie.banglareader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.TextView
import androidx.core.content.FileProvider
import com.oyshie.banglareader.R
import com.oyshie.banglareader.data.DocumentStore
import com.oyshie.banglareader.ocr.ImageLoader
import com.oyshie.banglareader.speech.Guide
import com.oyshie.banglareader.voice.VoiceControl
import java.io.File

/**
 * Start screen: choose where the text comes from, or continue reading.
 *
 * With TalkBack its list of ordinary buttons is used. Without TalkBack the talking home page
 * ([GuidedTouchActivity]) stands in front of it, and this page only does what was chosen there.
 */
class MainActivity : Activity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(banglaNumbers(newBase))
    }

    private lateinit var store: DocumentStore
    private lateinit var status: TextView
    /** The camera app writes the photo here. Kept across screen restarts. */
    private var pendingPhoto: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opened from its icon while already open: go back to what is there, not a second copy.
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        store = DocumentStore(this)
        status = findViewById(R.id.status)
        findViewById<TextView>(R.id.version).text = getString(
            R.string.version_label,
            packageManager.getPackageInfo(packageName, 0).versionName,
        )
        photoTries = savedInstanceState?.getInt(STATE_TRIES) ?: 0
        pendingPhoto = savedInstanceState?.getString(STATE_PHOTO)?.let { File(it) }
        Guide.init(this)
        findViewById<Button>(R.id.takePhoto).setOnClickListener { takePhoto() }
        findViewById<Button>(R.id.exitApp).setOnClickListener { exitApp() }
        findViewById<Button>(R.id.openImage).setOnClickListener { pickImage() }
        findViewById<Button>(R.id.samplePage).setOnClickListener {
            chooseSample()
        }
        findViewById<Button>(R.id.openPdf).setOnClickListener { pickFile("application/pdf", REQ_PDF) }
        findViewById<Button>(R.id.typeText).setOnClickListener {
            startActivity(Intent(this, TypeTextActivity::class.java))
        }
        findViewById<Button>(R.id.library).setOnClickListener {
            startActivity(Intent(this, LibraryActivity::class.java))
        }
        findViewById<Button>(R.id.voiceCommand).setOnClickListener { VoiceControl.of(this).start() }
        findViewById<Button>(R.id.buttonMap).setOnClickListener { speakButtonMap() }
        findViewById<Button>(R.id.help).setOnClickListener {
            val box = AlertDialog.Builder(this)
                .setTitle(R.string.help_privacy)
                .setMessage(R.string.help_text)
                .setPositiveButton(R.string.ok, null)
            showBox(getString(R.string.help_privacy), box).also(::returnToTalkingPageAfter)
        }
    }

    /** Says, in Bangla, every button on this screen from top to bottom. */
    private fun speakButtonMap() {
        val names = listOf(
            R.id.takePhoto to R.string.bn_btn_photo,
            R.id.continueReading to R.string.bn_btn_continue,
            R.id.openImage to R.string.bn_btn_image,
            R.id.openPdf to R.string.bn_btn_pdf,
            R.id.typeText to R.string.bn_btn_type,
            R.id.library to R.string.bn_btn_library,
            R.id.samplePage to R.string.bn_btn_sample,
            R.id.help to R.string.bn_btn_help,
            R.id.buttonMap to R.string.bn_btn_map,
            R.id.exitApp to R.string.bn_btn_exit,
            R.id.voiceCommand to R.string.voice_command,
        ).filter { (id, _) -> findViewById<Button>(id).visibility == Button.VISIBLE }
        Guide.speak(spokenMap(names.map { getString(it.second) }))
    }

    private fun spokenMap(names: List<String>): String =
        getString(R.string.bn_map_intro, names.size) + " " +
            names.mapIndexed { i, n -> "${i + 1}. $n।" }.joinToString(" ")

    // ---- The talking home page in front of this one ----

    /** Another screen is already opening, so this page is only passing by. */
    private var opening = false
    /** A box is open on this page; the talking page must not cover it. */
    private var boxOpen = false
    private var resumed = false

    private val accessibility by lazy { getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager }
    private val talkBackChanged = AccessibilityManager.TouchExplorationStateChangeListener {
        showTalkingPage()
        if (resumed && Guide.isTalkBackOn(this)) showDocuments()
    }

    private fun showTalkingPage() {
        val talkBack = Guide.isTalkBackOn(this)
        findViewById<View>(R.id.homeList).visibility = if (talkBack) View.VISIBLE else View.INVISIBLE
        if (talkBack || !resumed || opening || boxOpen || isFinishing) return
        // Any message left on this page, such as "no photo was taken", is spoken there.
        val notice = status.text.toString()
        status.text = ""
        startActivityForResult(
            Intent(this, GuidedTouchActivity::class.java).putExtra(GuidedTouchActivity.EXTRA_NOTICE, notice),
            REQ_GUIDED,
        )
    }

    /** Presses the button of the same name on this page, so both ways do exactly the same. */
    private fun onTalkingPageChoice(result: Int, data: Intent?) {
        val chosen = data?.getStringExtra(GuidedTouchActivity.EXTRA_CHOSEN)
            ?.let { name -> GuidedButton.entries.firstOrNull { it.name == name } }
        when {
            result == GuidedTouchActivity.RESULT_TALKBACK -> status.text = getString(R.string.touch_talkback)
            chosen?.home == null -> finish() // Back on the home page leaves the app
            else -> {
                if (chosen == GuidedButton.CONTINUE) prepareContinue()
                findViewById<Button>(chosen.home).performClick()
                if (chosen == GuidedButton.SAMPLE && data.getBooleanExtra(GuidedTouchActivity.EXTRA_BY_VOICE, false)) {
                    VoiceControl.of(this).askInBox()
                }
                // The help is only text on the screen, so it is read out to a person who can't see it.
                if (chosen == GuidedButton.HELP) {
                    Guide.tell(status, getString(R.string.bn_help_close) + " " + getString(R.string.help_text))
                }
            }
        }
    }

    private fun returnToTalkingPageAfter(box: AlertDialog) {
        boxOpen = true
        box.setOnDismissListener {
            boxOpen = false
            showTalkingPage()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        opening = true
    }

    override fun onStart() {
        super.onStart()
        accessibility.addTouchExplorationStateChangeListener(talkBackChanged)
    }

    override fun onStop() {
        accessibility.removeTouchExplorationStateChangeListener(talkBackChanged)
        super.onStop()
    }

    override fun onPause() {
        opening = false
        resumed = false
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        showTalkingPage()
        // Only this page's own list shows them; reading them takes time that a person would feel.
        if (Guide.isTalkBackOn(this)) showDocuments()
    }

    private fun showDocuments() {
        findViewById<Button>(R.id.library).text = getString(R.string.my_documents, store.list().size)
        prepareContinue()
    }

    private fun prepareContinue() {
        val cont = findViewById<Button>(R.id.continueReading)
        val last = store.newest()
        if (last == null) {
            cont.visibility = Button.GONE
        } else {
            cont.visibility = Button.VISIBLE
            cont.text = getString(R.string.continue_reading, last.title)
            cont.setOnClickListener {
                // আবার শুনুন means again from the beginning, not from where it stopped.
                startActivity(
                    Intent(this, ReaderActivity::class.java)
                        .putExtra(Extras.DOC_ID, last.id)
                        .putExtra(Extras.START_BLOCK_ID, last.blocks.first().id),
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TRIES, photoTries)
        pendingPhoto?.let { outState.putString(STATE_PHOTO, it.absolutePath) }
    }

    /** Opens the app's own talking camera, which guides the user to a good photo. */
    private fun takePhoto(problem: String? = null) {
        val file = newPhotoFile()
        pendingPhoto = file
        val intent = Intent(this, GuidedCameraActivity::class.java).putExtra(Extras.OUTPUT_PATH, file.absolutePath)
        problem?.let { intent.putExtra(Extras.PROBLEM, it) }
        startActivityForResult(intent, REQ_CAMERA)
    }

    /** The phone's own camera app: used when the talking camera can't be used. */
    private fun takePhotoWithCameraApp() {
        val file = newPhotoFile()
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            pendingPhoto = file
            Guide.tell(status, getString(R.string.bn_camera_opening))
            startActivityForResult(intent, REQ_CAMERA)
        } catch (e: ActivityNotFoundException) {
            pendingPhoto = null
            status.text = getString(R.string.no_camera_app)
        } catch (e: SecurityException) {
            // The person did not allow the camera; then Android refuses the camera app too.
            pendingPhoto = null
            status.text = getString(R.string.bn_camera_not_allowed)
            Guide.tell(status, getString(R.string.bn_camera_not_allowed))
        }
    }

    /** Photos in a row that could not be read. */
    private var photoTries = 0

    private fun newPhotoFile(): File {
        val dir = File(cacheDir, "capture").apply { mkdirs() }
        // Remove any photo left behind by an earlier attempt.
        dir.listFiles()?.forEach { it.delete() }
        return File(dir, "page-${System.currentTimeMillis()}.jpg")
    }

    /**
     * Opens the phone's photo picker (Android 13+), which shows the gallery and camera
     * photos directly. Older phones get the usual "choose a picture" screen.
     */
    private fun pickImage() {
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES)
        } else {
            Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        }
        try {
            startActivityForResult(intent, REQ_IMAGE)
        } catch (e: ActivityNotFoundException) {
            pickFile("image/*", REQ_IMAGE)
        }
    }

    private fun pickFile(mime: String, request: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime)
        try {
            startActivityForResult(intent, request)
        } catch (e: ActivityNotFoundException) {
            status.text = getString(R.string.no_file_app)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_GUIDED -> onTalkingPageChoice(resultCode, data)
            REQ_CAMERA -> {
                val file = pendingPhoto
                pendingPhoto = null
                val returned = data?.data
                when {
                    resultCode == GuidedCameraActivity.RESULT_FALLBACK -> {
                        file?.delete()
                        takePhotoWithCameraApp()
                    }
                    resultCode != RESULT_OK -> {
                        file?.delete()
                        photoTries = 0
                        status.text = getString(R.string.photo_cancelled)
                        Guide.tell(status, getString(R.string.bn_photo_cancelled))
                    }
                    file != null && file.length() > 0 ->
                        startImport(
                            Uri.fromFile(file), ImportActivity.Kind.CAMERA, file,
                            turnChecked = data?.getBooleanExtra(Extras.TURN_CHECKED, false) == true,
                        )
                    // Some camera apps ignore where we asked them to save and return their own file.
                    returned != null -> {
                        file?.delete()
                        startImport(returned, ImportActivity.Kind.CAMERA, null)
                    }
                    else -> {
                        file?.delete()
                        status.text = getString(R.string.photo_not_received)
                    }
                }
            }
            REQ_IMAGE, REQ_PDF -> {
                val uri = data?.data
                val kind = if (requestCode == REQ_PDF) ImportActivity.Kind.PDF else ImportActivity.Kind.IMAGE
                if (resultCode == RESULT_OK && uri != null) {
                    startImport(uri, kind, null)
                } else if (resultCode == RESULT_OK) {
                    status.text = getString(R.string.no_file_received)
                }
            }
            REQ_IMPORT -> if (resultCode == ImportActivity.RESULT_RETRY) {
                when (data?.getStringExtra(Extras.KIND)) {
                    ImportActivity.Kind.CAMERA.name -> {
                        val problem = data.getStringExtra(Extras.PROBLEM)
                        // The person pressed "try again" themselves: count from the start.
                        photoTries = if (problem == null) 0 else photoTries + 1
                        takePhoto(problem)
                    }
                    ImportActivity.Kind.IMAGE.name -> pickImage()
                    ImportActivity.Kind.PDF.name -> pickFile("application/pdf", REQ_PDF)
                }
            } else {
                photoTries = 0
            }
        }
    }

    /**
     * Copies the picture or PDF into the app's private temporary folder first, then
     * opens the reading screen. The reading screen only ever reads that one file, so
     * nothing can get lost between the two screens. The copy is deleted after reading.
     */
    /** নমুনা পাতা: a spoken choice of a Bangla, English, or mixed sample page. */
    private fun chooseSample() {
        val samples = listOf(
            ImageLoader.SAMPLE_PAGE to getString(R.string.sample_bangla),
            ImageLoader.SAMPLE_ENGLISH to getString(R.string.sample_english),
            ImageLoader.SAMPLE_MIXED to getString(R.string.sample_mixed),
        )
        val box = AlertDialog.Builder(this)
            .setTitle(R.string.sample_choose)
            .setItems(samples.map { it.second }.toTypedArray()) { _, which ->
                startImport(samples[which].first, ImportActivity.Kind.IMAGE, null)
            }
            .setNegativeButton(R.string.cancel, null)
        showBox(getString(R.string.sample_choose), box).also(::returnToTalkingPageAfter)
        speakChoices(status, getString(R.string.sample_choose), samples.map { it.second })
    }

    private fun startImport(uri: Uri, kind: ImportActivity.Kind, deleteAfter: File?, turnChecked: Boolean = false) {
        status.text = getString(R.string.preparing_file)
        val title = when {
            uri == ImageLoader.SAMPLE_PAGE -> getString(R.string.sample_title)
            uri == ImageLoader.SAMPLE_ENGLISH -> getString(R.string.sample_title_english)
            uri == ImageLoader.SAMPLE_MIXED -> getString(R.string.sample_title_mixed)
            kind == ImportActivity.Kind.CAMERA -> null
            else -> displayName(uri)
        }
        try {
            val target = ImportActivity.inputFile(this)
            target.parentFile?.mkdirs()
            val input = if (uri.scheme == "asset") {
                assets.open(uri.path!!.trimStart('/'))
            } else {
                contentResolver.openInputStream(uri)
            } ?: throw IllegalStateException("no data from $uri")
            input.use { inp -> target.outputStream().use { inp.copyTo(it) } }
            deleteAfter?.delete()
            if (target.length() == 0L) throw IllegalStateException("the file is empty")
        } catch (e: Throwable) {
            deleteAfter?.delete()
            status.text = getString(R.string.copy_failed, "${e.javaClass.simpleName}: ${e.message}")
            return
        }
        status.text = ""
        val intent = Intent(this, ImportActivity::class.java).putExtra(Extras.KIND, kind.name)
            .putExtra(Extras.TURN_CHECKED, turnChecked)
            // After a few bad photos in a row the person is asked first, so it can't go round for ever.
            .putExtra(Extras.MAY_RETRY, photoTries < MAX_PHOTO_TRIES)
        title?.let { intent.putExtra(Extras.TITLE, it) }
        startActivityForResult(intent, REQ_IMPORT)
    }

    private fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } else null
        }
    } catch (e: Exception) {
        null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val cameHome = intent.getBooleanExtra(EXTRA_CAME_HOME, false)
        val cancelled = intent.getBooleanExtra(EXTRA_READING_CANCELLED, false)
        if (cameHome || cancelled) status.text = if (cancelled) getString(R.string.bn_touch_cancelled) else ""
    }

    private fun exitApp() {
        Guide.speak(getString(R.string.bn_exiting))
        finishAffinity()
    }

    companion object {
        const val EXTRA_CAME_HOME = "came_home"
        const val EXTRA_READING_CANCELLED = "reading_cancelled"
        private const val REQ_GUIDED = 5
        private const val REQ_CAMERA = 1
        private const val REQ_IMAGE = 2
        private const val REQ_PDF = 3
        private const val REQ_IMPORT = 4
        private const val STATE_PHOTO = "pending_photo"
        private const val STATE_TRIES = "photo_tries"
        private const val MAX_PHOTO_TRIES = 3
    }
}
