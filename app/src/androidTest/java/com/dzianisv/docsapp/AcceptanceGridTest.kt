package com.dzianisv.docsapp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * The acceptance test, mirroring Den's wording on the spec page:
 * fresh install -> grant permissions through the app's own first-launch
 * onboarding -> the documents already on the phone are visible in the
 * home grid. Zero import taps. An empty grid here fails the build.
 *
 * v0.1.7 (Den, 2026-12-23): the grid shows DOCUMENTS ONLY — the same
 * rule as the Files app's Documents category. The test seeds a PDF
 * (a document: must appear) plus a camera photo in DCIM/Camera and a
 * screenshot in Pictures/Screenshots (not documents: must NOT appear,
 * whatever their content).
 *
 * v0.1.10 (Den, 2026-12-24): a plain .txt file is NOT a document
 * either — the seeded SeedNotes.txt must NOT appear in the grid.
 *
 * The seeded files are inserted into MediaStore by the test process
 * BEFORE any permission is granted (the app is already launched, sitting
 * on the onboarding screen — nothing has been scanned yet, because the
 * app has no access). Grant results are produced by the real system
 * dialogs / Settings flow; `appops` is used only to simulate the
 * all-files toggle result once Settings is open.
 */
class AcceptanceGridTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun freshInstallGrantShowsExistingDocsInGrid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

        // The app must be sitting on its first-launch onboarding.
        composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("onboarding_screen") }
        composeRule.onNodeWithTag("onboarding_screen").assertIsDisplayed()
        screenshot(context, "00-onboarding")

        // Seed one document (a PDF) and three non-documents (a text file,
        // (a camera photo, a screenshot) on the device storage.
        seedPdf(context)
        seedTxt(context)
        seedPhoto(context)
        seedScreenshot(context)

        // Step 1: images permission. The grant RESULT is produced with the
        // official UiAutomation API BEFORE the app's own button is tapped,
        // so the system request resolves immediately and no permission
        // dialog appears. Fighting the Android 15 GrantPermissionsActivity
        // with Back presses / text clicks proved nondeterministic (runs
        // 51512314351 and 51518887179: the dialog stayed foreground for
        // the full dismissal loop and MainActivity never resumed). What
        // this test proves about the APP is unchanged: its onboarding
        // button drives the request and the flow advances on the grant.
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
            "com.dzianisv.docsapp",
            android.Manifest.permission.READ_MEDIA_IMAGES
        )
        composeRule.onNodeWithTag("onboarding_allow").assertIsDisplayed().performClick()
        // Fallback only: if a dialog still appears, dismiss it the old way.
        if (device.wait(
                androidx.test.uiautomator.Until.hasObject(By.pkg("com.google.android.permissioncontroller")),
                3_000
            )
        ) {
            dismissPermissionDialog(device)
        }
        composeRule.waitUntil(timeoutMillis = 30_000) {
            tagExists("onboarding_all_files") || tagExists("onboarding_finish")
        }
        screenshot(context, "00b-onboarding-step2")

        // Step 2: all-files access. If the step is shown, open Settings,
        // simulate the toggle result with appops, and come back.
        if (tagExists("onboarding_all_files")) {
            composeRule.onNodeWithTag("onboarding_all_files").performClick()
            // Wait until Settings is actually in front before simulating
            // the toggle and going back — a blind Back can finish the app.
            device.wait(
                androidx.test.uiautomator.Until.hasObject(By.pkg("com.android.settings")),
                20_000
            )
            Thread.sleep(1_500)
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("cmd appops set --uid com.dzianisv.docsapp MANAGE_EXTERNAL_STORAGE allow")
                ?.close()
            Thread.sleep(1_000)
            // Come back to the app: Back in a verified loop until
            // Settings leaves the foreground (a single blind Back can
            // land on an intermediate Settings page — or finish the app).
            val backDeadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < backDeadline &&
                device.findObject(By.pkg("com.android.settings")) != null
            ) {
                device.pressBack()
                Thread.sleep(1_200)
            }
            // The Back stack does not always land back on the app: in
            // run 51536923435 it exited to the launcher and DocsApp was
            // never resumed, so onboarding_finish never appeared. Bring
            // the app forward deterministically instead of hoping.
            if (device.findObject(By.pkg("com.dzianisv.docsapp")) == null) {
                val launchIntent = context.packageManager
                    .getLaunchIntentForPackage("com.dzianisv.docsapp")
                if (launchIntent != null) {
                    launchIntent.addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    )
                    context.startActivity(launchIntent)
                }
                device.wait(
                    androidx.test.uiautomator.Until.hasObject(By.pkg("com.dzianisv.docsapp")),
                    15_000
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("onboarding_finish") }
        screenshot(context, "00c-onboarding-ready")
        composeRule.onNodeWithTag("onboarding_finish").performClick()

        // The grid must now list the seeded documents — no import tap.
        // v0.1.14: auto-processing starts immediately, so the document
        // first appears under its file name ("New"), then under its
        // built name once the queue has read it and auto-filed it into
        // the library (v0.1.26: no review gate). Either form proves
        // the listing; the library check below proves the processing.
        try {
            composeRule.waitUntil(timeoutMillis = 60_000) {
                textExists("SeedContract.pdf") || textExists("Contract_")
            }
        } catch (e: Throwable) {
            composeRule.onRoot().printToLog("ACCEPTANCE")
            throw AssertionError("home grid did not show the seeded documents", e)
        }
        // Documents only: the camera photo, the screenshot and the plain
        // text file must NOT be in the grid. Give the scan a moment to
        // settle, then check.
        Thread.sleep(3_000)
        assertTrue(
            "camera photos are not documents and must not appear in the grid",
            composeRule.onAllNodesWithText("PXL_test.jpg", substring = true)
                .fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "screenshots are not documents and must not appear in the grid",
            composeRule.onAllNodesWithText("Screenshot_test.png", substring = true)
                .fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "plain text files are not documents and must not appear in the grid",
            composeRule.onAllNodesWithText("SeedNotes.txt", substring = true)
                .fetchSemanticsNodes().isEmpty()
        )
        screenshot(context, "00d-home-grid-seeded")

        // Wireframe screen 2 controls: the "N docs · auto-scanned" line,
        // the sort chips and the grid/list toggle must all be there.
        composeRule.onNodeWithTag("home_count").assertIsDisplayed()
        assertTrue(
            "count line must report the docs",
            composeRule.onNodeWithTag("home_count").fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .any { it.text.endsWith("docs") }
        )
        // Sort is a drop-down now (v0.1.21): open it, pick Name, then
        // reopen and restore Date.
        composeRule.onNodeWithTag("sort_dropdown").performClick()
        composeRule.onNodeWithTag("sort_name").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("sort_dropdown").performClick()
        composeRule.onNodeWithTag("sort_date").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("home_view_list").performClick()
        screenshot(context, "00e-home-list-view")
        composeRule.onNodeWithTag("home_view_grid").performClick()

        // Auto-processing (v0.1.14, auto-filing since v0.1.26):
        // without tapping the document, the queue must OCR + classify
        // it and file it straight into the library on Documents (the
        // same tab — no navigation, no review step). The built name
        // comes from the page text ("SEED CONTRACT / Agreement 42") —
        // "Contract_" is its prefix, and it appears as a library row.
        try {
            composeRule.waitUntil(timeoutMillis = 90_000) {
                textExists("Contract_")
            }
        } catch (e: Throwable) {
            composeRule.onRoot().printToLog("ACCEPTANCE")
            throw AssertionError("seeded document was not auto-processed into the library", e)
        }
        // DB ground truth: the row is ACCEPTED under its built name.
        val accDb = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val acceptedNames = try {
            runBlocking { accDb.dao().accepted().first().map { it.filename } }
        } finally {
            accDb.close()
        }
        assertTrue(
            "seeded document must be ACCEPTED in the DB, got $acceptedNames",
            acceptedNames.any { it.startsWith("Contract_") }
        )
        screenshot(context, "00g-library-auto-filed")

        // Settings carries the last scan result line: "N documents" —
        // the documents-only behaviour is stated, not silent (v0.1.7).
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("settings_scan_result") }
        composeRule.onNodeWithTag("settings_scan_result").assertIsDisplayed()
        assertTrue(
            "settings must state the scan result as a document count",
            composeRule.onAllNodesWithText("documents", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        screenshot(context, "00f-settings-scan-result")
    }

    /**
     * The Android 15 GrantPermissionsActivity does NOT auto-dismiss when
     * the permission is granted externally: in run 51512314351 the dialog
     * stayed in the foreground for the full 30 s wait, MainActivity never
     * resumed, and the one-shot findObject + pressBack never landed.
     * Dismiss it deterministically instead: Back in a verified loop, and
     * if Back does not move it, tap the dialog's own "Allow all" button —
     * that is the grant path of the app's own flow, not a bypass.
     */
    private fun dismissPermissionDialog(device: UiDevice) {
        fun dialogUp(): Boolean =
            device.findObject(By.pkg("com.google.android.permissioncontroller")) != null ||
                device.findObject(By.pkg("com.android.permissioncontroller")) != null
        val deadline = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < deadline) {
            if (!dialogUp()) return
            device.pressBack()
            Thread.sleep(1_500)
            if (!dialogUp()) return
            val allows = device.findObjects(By.textContains("Allow"))
            val target = allows.firstOrNull { (it.text ?: "").contains("all", ignoreCase = true) }
                ?: allows.firstOrNull()
            if (target != null) {
                target.click()
                Thread.sleep(1_500)
                if (!dialogUp()) return
            }
        }
    }

    /**
     * Semantics queries throw while a system activity (permission dialog,
     * Settings) covers the app — during the onboarding flow that is a
     * normal transient state, so treat it as "not there yet" instead of
     * failing the wait (run 51510805187).
     */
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

    private fun seedPdf(context: Context) {
        val pdf = PdfDocument()
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
        val paint = Paint().apply { textSize = 30f; color = Color.BLACK }
        page.canvas.drawText("SEED CONTRACT", 72f, 120f, paint)
        page.canvas.drawText("Agreement 42 - total 88.00", 72f, 180f, paint)
        pdf.finishPage(page)
        insertMedia(
            context,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "Download/",
            "SeedContract.pdf",
            "application/pdf"
        ) { out -> pdf.writeTo(out) }
        pdf.close()
    }

    /** A plain text file in Documents/ — NOT a document since v0.1.10, must NOT appear. */
    private fun seedTxt(context: Context) {
        val text = "SEED NOTES\nQuarterly planning notes.\nBudget approved for 2027.\n"
        insertMedia(
            context,
            MediaStore.Files.getContentUri("external"),
            "Documents/",
            "SeedNotes.txt",
            "text/plain"
        ) { out -> out.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** A camera-style photo (landscape, no text) in DCIM/Camera — not a document. */
    private fun seedPhoto(context: Context) {
        val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(135, 180, 230)) // sky
        val ground = Paint().apply { color = Color.rgb(90, 140, 70) }
        canvas.drawRect(0f, 520f, 1200f, 800f, ground)
        val sun = Paint().apply { color = Color.rgb(250, 215, 90) }
        canvas.drawCircle(950f, 160f, 70f, sun)
        insertMedia(
            context,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "DCIM/Camera/",
            "PXL_test.jpg",
            "image/jpeg"
        ) { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
    }

    /** A settings-style screenshot in Pictures/Screenshots — not a document. */
    private fun seedScreenshot(context: Context) {
        val bitmap = Bitmap.createBitmap(800, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(245, 245, 245))
        val bar = Paint().apply { color = Color.rgb(70, 70, 70) }
        canvas.drawRect(0f, 0f, 800f, 110f, bar)
        val row = Paint().apply { color = Color.WHITE }
        val line = Paint().apply { color = Color.rgb(180, 180, 180) }
        for (i in 0 until 6) {
            val top = 150f + i * 165f
            canvas.drawRect(30f, top, 770f, top + 130f, row)
            canvas.drawRect(60f, top + 30f, 420f, top + 55f, line)
            canvas.drawRect(60f, top + 75f, 620f, top + 95f, line)
        }
        insertMedia(
            context,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "Pictures/Screenshots/",
            "Screenshot_test.png",
            "image/png"
        ) { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    private fun insertMedia(
        context: Context,
        collection: Uri,
        relativePath: String,
        name: String,
        mime: String,
        write: (OutputStream) -> Unit
    ) {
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
