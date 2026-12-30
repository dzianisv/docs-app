package com.dzianisv.docsapp.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device OCR via the bundled ML Kit Latin text-recognition model. */
object Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun fromUri(context: Context, uri: Uri): String {
        val image = InputImage.fromFilePath(context, uri)
        return run(image)
    }

    suspend fun fromBitmap(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        return run(image)
    }

    private suspend fun run(image: InputImage): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result.text) }
            .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
    }

    /** Renders page 0 of a PDF file to a bitmap (for OCR + thumbnail). */
    fun pdfFirstPage(file: File, maxWidth: Int = 1200): Bitmap? {
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount == 0) return null
                    renderer.openPage(0).use { page -> renderPage(page, maxWidth) }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun renderPage(page: PdfRenderer.Page, maxWidth: Int): Bitmap {
        val scale = (maxWidth.toFloat() / page.width).coerceAtMost(1f)
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (page.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    /**
     * The page cap for PDF recognition: the first [PDF_PAGE_CAP] pages
     * are rendered and OCR'd. Until v0.1.13 only page 1 was read, so a
     * multi-page contract whose terms sit on page 3 was classified from
     * its cover (or not at all) and words inside it were unsearchable —
     * the core of Den's "doesn't recognize and index" report.
     */
    const val PDF_PAGE_CAP = 10

    /**
     * OCRs the first [PDF_PAGE_CAP] pages of a PDF and returns their
     * text joined in page order. Pages that render or read as blank
     * contribute nothing; a page that fails is skipped, not fatal.
     */
    suspend fun pdfText(file: File, maxWidth: Int = 1400): String {
        val pages = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = minOf(renderer.pageCount, PDF_PAGE_CAP)
                    val bitmaps = ArrayList<Bitmap>(count)
                    for (i in 0 until count) {
                        try {
                            renderer.openPage(i).use { page -> bitmaps += renderPage(page, maxWidth) }
                        } catch (e: Exception) { /* skip unreadable page */ }
                    }
                    bitmaps
                }
            }
        } catch (e: Exception) {
            return ""
        }
        val out = StringBuilder()
        for (bmp in pages) {
            try {
                val t = fromBitmap(bmp)
                if (t.isNotBlank()) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(t)
                }
            } catch (e: Exception) { /* skip page */ }
            bmp.recycle()
        }
        return out.toString()
    }
}
