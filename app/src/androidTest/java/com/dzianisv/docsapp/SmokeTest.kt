package com.dzianisv.docsapp

import android.app.UiAutomation
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end smoke test (app-builder skill section 4): launch the app,
 * run the sample receipt through the real OCR -> extractor -> naming
 * pipeline, accept it, and prove it lands in the Documents library with the
 * output file on disk. Screenshots are saved at every step.
 */
class SmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun sampleReceiptEndToEnd() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        screenshot(context, "01-launch")

        // v0.1.5: a fresh install lands on the permission onboarding.
        // This flow is about the pipeline, not permissions (that is
        // AcceptanceGridTest's job) — continue without full access.
        dismissOnboardingIfShown()

        // Documents is the default (and only) tab for content now;
        // the sample flow lives in its Needs review section.
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("tab_documents").performClick()

        // Generate the sample receipt through the real pipeline.
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("Try sample receipt").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Try sample receipt").performScrollTo().performClick()

        // The proposed inbox name must start with Receipt_ (OCR of COSTCO receipt).
        try {
            composeRule.waitUntil(timeoutMillis = 60_000) {
                composeRule.onAllNodesWithText("Receipt_", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            composeRule.onRoot().printToLog("SMOKETEST")
            throw e
        }
        screenshot(context, "02-review-proposal")
        composeRule.onAllNodesWithText("Receipt_", substring = true)[0].assertIsDisplayed()

        // Accept it into the library. Since v0.1.15 the review
        // section can hold auto-processed proposals from earlier
        // tests too — take the first composed Accept (pending sorts
        // newest first, and the sample was just created).
        composeRule.onAllNodesWithText("Accept")[0].performClick()

        // It must show up in the library on Documents (the search and
        // the library live on the same tab now — no navigation).
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("Receipt_", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "03-documents-library")
        composeRule.onAllNodesWithText("Receipt_", substring = true)[0].assertIsDisplayed()

        // And the output file must exist in the app library.
        val library = File(context.filesDir, "library")
        composeRule.waitUntil(timeoutMillis = 30_000) {
            library.listFiles()?.any { it.name.startsWith("Receipt_") } == true
        }
        val files = library.listFiles()?.map { it.name } ?: emptyList()
        assertTrue("expected a Receipt_ file in library, got $files", files.any { it.startsWith("Receipt_") })
        screenshot(context, "04-done")

        // ---- Sign it: draw a signature on the pad, stamp the document ----
        // v0.1.21: signing starts from the document view's one primary
        // button. Search Documents for the sample (search covers the
        // whole index) and open the newest accepted Receipt_ row —
        // search results sort createdAt DESC, so index 0 is ours even
        // when other classes share the DB (AuditFixesTest accepts a
        // Receipt_ too).
        // The concrete result row is explorer_item_<id>: resolve our
        // doc's id from the index (newest accepted Receipt_ — the
        // sample was just accepted; the pattern is AuditFixesTest's).
        val idDb = androidx.room.Room.databaseBuilder(
            context, com.dzianisv.docsapp.data.DocDatabase::class.java, "docs.db"
        ).addMigrations(com.dzianisv.docsapp.data.DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val sampleId = try {
            kotlinx.coroutines.runBlocking {
                idDb.dao().accepted().first()
                    .firstOrNull { it.filename.startsWith("Receipt_") }?.id
            }
        } finally {
            idDb.close()
        }
        assertTrue("sample doc must be in the accepted index", sampleId != null)
        composeRule.onNodeWithTag("search_field").performClick()
        composeRule.onNodeWithTag("search_field").performTextInput("Receipt")
        try {
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("search_count").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) { /* the row wait below is the real gate */ }
        // v0.1.23: same LazyColumn composition trap WireframeScreensTest
        // solves for search_count — the searching branch keeps the list's
        // earlier scroll position, so the result row can sit above the
        // composed window and never compose. Swipe back toward the top
        // on each failed check (finger moves down = content scrolls up).
        composeRule.waitUntil(timeoutMillis = 30_000) {
            val found = composeRule.onAllNodesWithTag("explorer_item_$sampleId")
                .fetchSemanticsNodes().isNotEmpty()
            if (!found) {
                val rs = composeRule.onRoot().fetchSemanticsNode().size
                composeRule.onRoot().performTouchInput {
                    down(androidx.compose.ui.geometry.Offset(rs.width / 2f, rs.height * 0.75f))
                    moveBy(androidx.compose.ui.geometry.Offset(rs.width / 2f, rs.height * 0.75f), 400)
                    up()
                }
            }
            found
        }
        composeRule.onNodeWithTag("explorer_item_$sampleId").performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("view_sign").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("view_sign").performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("Draw signature").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Draw signature").performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("signature_pad").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "05-signature-pad")
        composeRule.onNodeWithTag("signature_pad").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(80f, 140f))
            moveBy(androidx.compose.ui.geometry.Offset(300f, 140f), 150)
            moveBy(androidx.compose.ui.geometry.Offset(520f, 140f), 300)
            up()
        }
        composeRule.onNodeWithTag("signature_save").performClick()

        // Back on the sign screen: apply the signature.
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithTag("apply_signature").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "06-sign-screen")
        composeRule.onNodeWithTag("apply_signature").performClick()

        // A _Signed item appears on Documents and the signed file exists.
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("_Signed", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "07-signed-in-documents")
        composeRule.waitUntil(timeoutMillis = 30_000) {
            library.listFiles()?.any { it.name.contains("_Signed") } == true
        }
        val after = library.listFiles()?.map { it.name } ?: emptyList()
        assertTrue("expected a _Signed file in library, got $after", after.any { it.contains("_Signed") })
        // Original untouched: the unsigned Receipt_ file is still there too.
        assertTrue("original must remain, got $after", after.any { it.startsWith("Receipt_") && !it.contains("_Signed") })
    }

    /** If the first-launch onboarding is showing, leave it via its explicit continue button. */
    private fun dismissOnboardingIfShown() {
        try {
            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodesWithTag("onboarding_skip").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("Try sample receipt").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            return
        }
        if (composeRule.onAllNodesWithTag("onboarding_skip").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("onboarding_skip").performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    private fun screenshot(context: Context, name: String) {
        try {
            val dir = File(context.filesDir, "smoke-screenshots").apply { mkdirs() }
            val file = File(dir, "$name.png")
            var bitmap: android.graphics.Bitmap? = null
            try {
                bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
            } catch (t: Throwable) {
                System.err.println("captureToImage $name failed: $t")
            }
            if (bitmap == null) {
                val automation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
                bitmap = automation.takeScreenshot()
            }
            if (bitmap != null) {
                FileOutputStream(file).use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                bitmap.recycle()
                android.util.Log.i("SMOKESHOT", "wrote ${file.absolutePath} len=${file.length()}")
                // Also export to MediaStore Pictures/DocsAppSmoke: shell
                // cannot read app-private or Android/data dirs on API 35,
                // but public Pictures is adb-pullable for CI evidence.
                try {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DocsAppSmoke")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver.insert(
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                    )
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            java.io.FileInputStream(file).use { it.copyTo(out) }
                        }
                        values.clear()
                        values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                        context.contentResolver.update(uri, values, null, null)
                    }
                } catch (t: Throwable) {
                    System.err.println("mediastore export $name failed: $t")
                }
            } else {
                android.util.Log.e("SMOKESHOT", "no bitmap for $name")
            }
        } catch (t: Throwable) {
            // Screenshots are evidence, never a reason to fail the test.
            System.err.println("screenshot $name failed: $t")
        }
    }
}
