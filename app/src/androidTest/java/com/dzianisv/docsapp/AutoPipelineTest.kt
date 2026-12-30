package com.dzianisv.docsapp

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToLog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v0.1.14 — the full user path Den reported broken on his real phone:
 * documents ARE on the phone, but nothing recognized, classified or
 * indexed them. This test seeds a realistic corpus and then does NOT
 * open a single document:
 *
 *  (a) ZephyrContract.pdf — a 3-page PDF whose distinctive word
 *      "ZephyrClause" exists ONLY on page 3 (pre-v0.1.14 the pipeline
 *      OCR'd page 1 only, and Explorer searched accepted docs only,
 *      so this word could never be found);
 *  (b) ReceiptScan.png — a scanned-image receipt, shared into the app
 *      (an image's lawful entry path under the documents-only rule);
 *  (c) PartiesInvoice.docx — a real .docx (pre-v0.1.14 its text was
 *      never extracted at all).
 *
 * Expected, with zero per-doc taps: the background queue processes all
 * three, the Inbox holds their classification proposals, and Explorer
 * search for "ZephyrClause" returns the PDF with a snippet — while it
 * is still sitting in the Inbox, unaccepted.
 */
class AutoPipelineTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun discoveredDocsAreAutoProcessedClassifiedAndSearchable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )
        instrumentation.uiAutomation.executeShellCommand(
            "cmd appops set --uid ${context.packageName} MANAGE_EXTERNAL_STORAGE allow"
        )?.close()

        // ---- Seed the corpus (test process, before the app looks) ----
        seedContractPdf(context)
        seedInvoiceDocx(context)
        val receiptUri = seedReceiptPng(context)

        // The app is launched WITH the share intent for the scanned
        // receipt: onCreate handles it (the real share-in path) and
        // there is exactly ONE activity instance. Two earlier versions
        // delivered the share to a second instance (NEW_TASK destroyed
        // the scenario activity, run 52668982477; an in-task second
        // instance left two Room instances in one process whose flows
        // never invalidated each other, so Explorer missed rows the
        // other instance had inserted, run 52670383788). Real users
        // never run two instances — the test must not either.
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, receiptUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setClassName(context.packageName, "com.dzianisv.docsapp.ui.MainActivity")
        }
        ActivityScenario.launch<MainActivity>(share).use {
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                textExists("Inbox")
            }

            // ---- Inbox: all three proposals, produced automatically ----
            composeRule.onNodeWithText("Inbox").performClick()
            // The proposals sit in a LazyColumn: only the composed
            // window exists in the semantics tree, and compose
            // touch-injection swipes did not move this list in run
            // 52672006532 (all three proposals were in the DB within
            // 16 s; the wait still timed out). Use OS-level UiDevice
            // swipes in an explicit loop — the mechanism
            // AuditFixesTest documented as working — checking for all
            // three names on every pass.
            val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
            val wanted = listOf("Contract_", "Invoice_", "Corner-Store")
            val foundNames = mutableSetOf<String>()
            val deadline = System.currentTimeMillis() + 180_000
            // Bidirectional cycles: proposals land over time and sort
            // newest-first, so the last-processed one (the .docx)
            // sits at the TOP — a down-only loop scrolled past it in
            // run 52674625092 and never came back. Each cycle returns
            // to the top, then steps down, checking after every swipe.
            while (System.currentTimeMillis() < deadline && foundNames.size < wanted.size) {
                repeat(4) {
                    device.swipe(
                        device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(),
                        device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(), 12
                    )
                }
                var steps = 0
                while (System.currentTimeMillis() < deadline && foundNames.size < wanted.size && steps < 8) {
                    wanted.forEach { if (textExists(it)) foundNames += it }
                    if (foundNames.size == wanted.size) break
                    device.swipe(
                        device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
                        device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(), 12
                    )
                    Thread.sleep(500)
                    steps++
                }
            }
            if (foundNames.size < wanted.size) {
                composeRule.onRoot().printToLog("PIPELINE")
                throw AssertionError("auto-processing proposals missing in Inbox: ${wanted - foundNames}")
            }
            screenshot(context, "40-pipeline-inbox")

            // ---- Home grid: the documents, processed, no "New" pile ----
            composeRule.onNodeWithText("Home").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                val found = textExists("Contract_")
                if (!found) scrollDown()
                found
            }
            screenshot(context, "41-pipeline-grid")

            // ---- Explorer: the inside-PDF word finds the PDF, with a
            // snippet, while the doc is still an unaccepted proposal ----
            composeRule.onNodeWithText("Explorer").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("search_field") }
            composeRule.onNodeWithTag("search_field").performClick()
            composeRule.onNodeWithTag("search_field").performTextInput("ZephyrClause")
            try {
                // "governs all renewals" is the snippet text AROUND the
                // match — it exists on screen only if page 3 was OCR'd,
                // indexed, and the snippet rendered (the query text
                // alone would also match the search field itself).
                composeRule.waitUntil(timeoutMillis = 60_000) {
                    textExists("governs all renewals") &&
                        composeRule.onAllNodesWithText("results · searched OCR text", substring = true)
                            .fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("PIPELINE")
                throw AssertionError("search did not find the inside-PDF word", e)
            }
            screenshot(context, "42-pipeline-search-hit")

            // ---- Settings: the pipeline counts are stated, not silent ----
            composeRule.onNodeWithText("Settings").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("settings_pipeline_counts") }
            assertTrue(
                "settings must state the pipeline counts",
                composeRule.onAllNodesWithText("Awaiting review", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            )
            screenshot(context, "43-pipeline-settings")
        }
    }

    private fun scrollDown() {
        try {
            val size = composeRule.onRoot().fetchSemanticsNode().size
            composeRule.onRoot().performTouchInput {
                down(androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.75f))
                moveBy(androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.35f), 300)
                up()
            }
        } catch (t: Throwable) { /* a scroll is best-effort inside a wait */ }
    }

    private fun dismissOnboardingIfShown() {
        try {
            composeRule.waitUntil(timeoutMillis = 8_000) {
                tagExists("onboarding_skip") || textExists("Inbox")
            }
        } catch (e: Throwable) {
            return
        }
        if (tagExists("onboarding_skip")) {
            composeRule.onNodeWithTag("onboarding_skip").performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) { textExists("Inbox") }
        }
    }

    private fun tagExists(tag: String): Boolean = try {
        composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    } catch (e: Throwable) {
        false
    }

    private fun textExists(text: String): Boolean = try {
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    } catch (e: Throwable) {
        false
    }

    /** 3-page contract; the distinctive word lives only on page 3. */
    private fun seedContractPdf(context: Context) {
        val pdf = PdfDocument()
        val paint = Paint().apply { textSize = 27f; color = Color.BLACK }
        fun page(number: Int, lines: List<String>) {
            val p = pdf.startPage(PdfDocument.PageInfo.Builder(612, 792, number).create())
            lines.forEachIndexed { i, line -> p.canvas.drawText(line, 64f, 120f + i * 52f, paint) }
            pdf.finishPage(p)
        }
        page(1, listOf("SERVICES AGREEMENT", "This agreement is between Northwind", "and Contoso Ltd for office services."))
        page(2, listOf("Deliveries happen on weekdays.", "Payment terms are net thirty days.", "Both parties keep records for 7 years."))
        page(3, listOf("ZephyrClause 7.3 governs all renewals.", "Signed by both parties below."))
        insertMedia(
            context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/",
            "ZephyrContract.pdf", "application/pdf"
        ) { out -> pdf.writeTo(out) }
        pdf.close()
    }

    /** A real .docx: text lives in word/document.xml inside the zip. */
    private fun seedInvoiceDocx(context: Context) {
        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""" +
            """<w:p><w:r><w:t>INVOICE 1042</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t>Acme Consulting LLC</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t>Consulting services for December</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t>Total due 450.00</w:t></w:r></w:p>""" +
            """</w:body></w:document>"""
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>""" +
            """</Types>"""
        insertMedia(
            context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/",
            "PartiesInvoice.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        ) { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("[Content_Types].xml"))
                zip.write(contentTypes.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(documentXml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    /** A scanned-receipt image with drawn text; returns its content URI. */
    private fun seedReceiptPng(context: Context): Uri {
        val bitmap = Bitmap.createBitmap(900, 1100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 44f }
        val lines = listOf("CORNER STORE", "RECEIPT", "MILK 3.50", "BREAD 2.50", "TOTAL \$6.00", "THANK YOU")
        lines.forEachIndexed { i, line -> canvas.drawText(line, 80f, 160f + i * 110f, paint) }
        return insertMedia(
            context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/DocsAppSeed/",
            "ReceiptScan.png", "image/png"
        ) { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    private fun insertMedia(
        context: Context,
        collection: Uri,
        relativePath: String,
        name: String,
        mime: String,
        write: (OutputStream) -> Unit
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(collection, values)
            ?: throw AssertionError("MediaStore insert failed for $name")
        context.contentResolver.openOutputStream(uri)?.use(write)
            ?: throw AssertionError("MediaStore openOutputStream failed for $name")
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return uri
    }

    private fun screenshot(context: Context, name: String) {
        try {
            val dir = File(context.filesDir, "smoke-screenshots").apply { mkdirs() }
            val file = File(dir, "$name.png")
            var bitmap: Bitmap? = null
            try {
                bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
            } catch (t: Throwable) {
                System.err.println("captureToImage $name failed: $t")
            }
            if (bitmap == null) {
                bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            }
            if (bitmap != null) {
                FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                bitmap.recycle()
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DocsAppSmoke")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            java.io.FileInputStream(file).use { it.copyTo(out) }
                        }
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        context.contentResolver.update(uri, values, null, null)
                    }
                } catch (t: Throwable) {
                    System.err.println("mediastore export $name failed: $t")
                }
            }
        } catch (t: Throwable) {
            System.err.println("screenshot $name failed: $t")
        }
    }
}
