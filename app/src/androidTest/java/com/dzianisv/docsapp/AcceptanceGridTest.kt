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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.dzianisv.docsapp.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * The v0.1.5 acceptance test, mirroring Den's wording on the spec page:
 * fresh install -> grant permissions through the app's own first-launch
 * onboarding -> the documents already on the phone are visible in the
 * home grid. Zero import taps. An empty grid here fails the build.
 *
 * The seeded documents are inserted into MediaStore by the test process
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
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("onboarding_screen").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("onboarding_screen").assertIsDisplayed()
        screenshot(context, "00-onboarding")

        // Seed two documents on the device storage (Documents-equivalent
        // Download collection for the PDF, Pictures for the image).
        seedPdf(context)
        seedPng(context)

        // Step 1: images permission, granted in the real system dialog.
        composeRule.onNodeWithTag("onboarding_allow").assertIsDisplayed().performClick()
        clickSystemGrantButton(device)
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("onboarding_all_files").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("onboarding_finish").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "00b-onboarding-step2")

        // Step 2: all-files access. If the step is shown, open Settings,
        // simulate the toggle result with appops, and come back.
        if (composeRule.onAllNodesWithTag("onboarding_all_files").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("onboarding_all_files").performClick()
            Thread.sleep(3_000)
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand("cmd appops set --uid com.dzianisv.docsapp MANAGE_EXTERNAL_STORAGE allow")
                ?.close()
            Thread.sleep(1_000)
            device.pressBack()
        }
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("onboarding_finish").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "00c-onboarding-ready")
        composeRule.onNodeWithTag("onboarding_finish").performClick()

        // The grid must now list the seeded documents — no import tap.
        try {
            composeRule.waitUntil(timeoutMillis = 60_000) {
                composeRule.onAllNodesWithText("SeedContract.pdf", substring = true)
                    .fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithText("SeedReceipt.png", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            composeRule.onRoot().printToLog("ACCEPTANCE")
            throw AssertionError("home grid did not show the seeded documents", e)
        }
        screenshot(context, "00d-home-grid-seeded")
        composeRule.onNodeWithTag("grid_SeedContract.pdf").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_SeedReceipt.png").assertIsDisplayed()
        assertTrue(
            "seeded docs must be badged as New",
            composeRule.onAllNodesWithText("New").fetchSemanticsNodes().isNotEmpty()
        )

        // Wireframe screen 2 controls: the "N docs · auto-scanned" line,
        // the sort chips and the grid/list toggle must all be there.
        composeRule.onNodeWithTag("home_count").assertIsDisplayed()
        assertTrue(
            "count line must report the docs",
            composeRule.onAllNodesWithText("docs · auto-scanned", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithTag("sort_name").assertIsDisplayed()
        composeRule.onNodeWithTag("home_view_list").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithTag("home_list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("grid_SeedContract.pdf").assertIsDisplayed()
        screenshot(context, "00e-home-list-view")
        composeRule.onNodeWithTag("home_view_grid").performClick()
    }

    /** Clicks the grant button of the system permission dialog, whatever its exact label. */
    private fun clickSystemGrantButton(device: UiDevice) {
        val labels = listOf("Allow all", "Allow", "Allow access", "While using the app")
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            for (label in labels) {
                val obj = device.findObject(By.text(label))
                if (obj != null) {
                    obj.click()
                    return
                }
            }
            val byId = device.findObject(
                By.res("com.android.permissioncontroller", "permission_allow_button")
            ) ?: device.findObject(By.res("com.google.android.permissioncontroller", "permission_allow_button"))
            if (byId != null) {
                byId.click()
                return
            }
            device.wait(Until.hasObject(By.pkg("com.android.permissioncontroller")), 1_000)
            Thread.sleep(500)
        }
        throw AssertionError("system permission dialog grant button not found")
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

    private fun seedPng(context: Context) {
        val bitmap = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { textSize = 44f; color = Color.BLACK }
        canvas.drawText("SEED RECEIPT", 60f, 140f, paint)
        canvas.drawText("Store - total 12.50", 60f, 220f, paint)
        insertMedia(
            context,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "Pictures/",
            "SeedReceipt.png",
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
