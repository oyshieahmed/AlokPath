package com.oyshie.banglareader.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import kotlin.math.max
import kotlin.math.roundToInt

/** Turns photos and PDF pages into bitmaps of a size the OCR engine handles well. */
object ImageLoader {

    /** Longest side of the image sent to OCR. Bigger is slower and uses more memory. */
    const val MAX_SIDE = 3000

    /** Most pages read from one PDF, to keep time and memory bounded. */
    const val MAX_PDF_PAGES = 60

    class UnreadableFileException(message: String) : Exception(message)

    /** Address of the sample page that ships inside the app, for testing. */
    val SAMPLE_PAGE: Uri = Uri.parse("asset:///sample/bangla_page.jpg")
    val SAMPLE_ENGLISH: Uri = Uri.parse("asset:///sample/english_page.jpg")
    val SAMPLE_MIXED: Uri = Uri.parse("asset:///sample/mixed_page.jpg")

    private fun open(context: Context, uri: Uri): java.io.InputStream? =
        if (uri.scheme == "asset") context.assets.open(uri.path!!.trimStart('/'))
        else context.contentResolver.openInputStream(uri)

    fun loadImage(context: Context, uri: Uri): Bitmap {

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Note: a bounds-only decode always returns null, so check the stream, not the result.
        val stream = open(context, uri) ?: throw UnreadableFileException("The file could not be opened.")
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw UnreadableFileException("This file is not a picture the phone can read.")
        }

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = open(context, uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw UnreadableFileException("This file is not a picture the phone can read.")

        val rotation = try {
            open(context, uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) {
            0
        }
        return ensureArgb(scaleAndRotate(decoded, rotation))
    }

    /** The OCR engine only accepts 32-bit colour bitmaps (grey JPEGs can decode differently). */
    private fun ensureArgb(src: Bitmap): Bitmap {
        if (src.config == Bitmap.Config.ARGB_8888) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, false)
        src.recycle()
        return out
    }

    private fun scaleAndRotate(src: Bitmap, rotation: Int): Bitmap {
        val longest = max(src.width, src.height)
        val scale = if (longest > MAX_SIDE) MAX_SIDE.toFloat() / longest else 1f
        if (scale == 1f && rotation == 0) return src
        val m = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotation.toFloat())
        }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    /** An open PDF. Render pages one at a time with [renderPage], then [close] it. */
    class Pdf(context: Context, uri: Uri) : Closeable {
        private val fd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw UnreadableFileException("The PDF could not be opened.")
        private val renderer: PdfRenderer = try {
            PdfRenderer(fd)
        } catch (e: Exception) {
            fd.close()
            throw UnreadableFileException("This PDF could not be read. It may be damaged or password protected.")
        }

        val pageCount: Int get() = renderer.pageCount

        fun renderPage(index: Int): Bitmap {
            renderer.openPage(index).use { page ->
                // Aim for about 300 dpi text, capped at MAX_SIDE.
                val pointsLongest = max(page.width, page.height).coerceAtLeast(1)
                val scale = minOf(300f / 72f, MAX_SIDE.toFloat() / pointsLongest)
                val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bmp
            }
        }

        override fun close() {
            renderer.close()
            fd.close()
        }
    }
}
