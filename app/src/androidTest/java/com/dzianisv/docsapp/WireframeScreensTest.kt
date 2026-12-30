package com.dzianisv.docsapp

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToLog
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * Wireframe screens 9 + 10 and the review batch action (v0.1.6;
 * v0.1.21: all of it lives on the Documents tab):
 * a high-confidence pending doc is batch-accepted ("Accept all 95%+"),
 * found by Documents search by an OCR term with a match snippet, renamed in the
 * edit-name screen (the filename rebuilds live from the fields), and its
 * OCR text opens from the document view.
 *
 * The pending doc is seeded directly into the Room index with a real file
 * and confidence 1.0 (what a fully-populated proposal carries); everything
 * after the seed is real UI. Screenshots 10–14 join the smoke evidence.
 */
class WireframeScreensTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun batchAcceptSearchSnippetEditNameAndDocText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )

        // A real file behind the seeded pending doc.
        val pendingDir = File(context.filesDir, "pending").apply { mkdirs() }
        val src = File(pendingDir, "seed-receipt.png")
        val bmp = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 28f }
        canvas.drawText("COSTCO WHOLESALE", 40f, 80f, paint)
        canvas.drawText("TOTAL $124.50", 40f, 140f, paint)
        FileOutputStream(src).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val builtName = "Receipt_2026-12-03_Costco-Wholesale_124-50_SeedTest.png"
        val renamedName = "Receipt_2026-12-03_Costco-Wholesale_124-50_Weekly-Shop.png"

        // Seed the index with a second Room instance, closed before launch.
        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val docId = runBlocking {
            db.dao().insert(
                DocEntity(
                    filename = builtName,
                    category = "Receipt",
                    isoDate = "2026-12-03",
                    issuer = "Costco Wholesale",
                    amount = "124.50",
                    desc = "SeedTest",
                    ocrText = "COSTCO WHOLESALE Seattle WA TOTAL $124.50 Cash $130.00 Change $5.50 THANK YOU",
                    status = DocEntity.STATUS_PENDING,
                    uriString = src.absolutePath,
                    localPath = null,
                    sha256 = "wireframe-seed-0001",
                    confidence = 1.0,
                    // Tagged as a user-brought file: the v0.1.7 upgrade
                    // purge must never remove it (it removes only
                    // auto-discovered photos).
                    source = DocEntity.SOURCE_IMPORT
                )
            )
        }
        db.close()
        assertTrue("seed insert must return an id", docId > 0)

        ActivityScenario.launch(MainActivity::class.java).use {
            // First launch may show the permission onboarding — leave it via
            // its explicit continue button (SmokeTest does the same).
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }

            // ---- Needs review on Documents: batch accept (wireframe action) ----
            composeRule.onNodeWithTag("tab_documents").performClick()
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithTag("accept_all").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("WIREFRAME")
                throw e
            }
            screenshot(context, "10-review-batch")
            composeRule.onNodeWithTag("accept_all").performClick()
            // The seeded doc leaves the inbox.
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("pending_name_$docId").fetchSemanticsNodes().isEmpty()
            }
            // And the accepted file is in the library under the built name.
            val library = File(context.filesDir, "library")
            composeRule.waitUntil(timeoutMillis = 30_000) {
                library.listFiles()?.any { it.name == builtName } == true
            }

            // ---- Documents search with snippet (wireframe frame 4) ----
            // Search lives on Documents itself now — no tab switch.
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("search_field").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("search_field").performClick()
            composeRule.onNodeWithTag("search_field").performTextInput("costco")
            // The result ListItem merges its children into one semantics
            // node, so the snippet is asserted by its text: "Seattle WA
            // TOTAL" occurs only in the OCR snippet of the seeded doc
            // (its fields line has no "Seattle").
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithText("Seattle WA TOTAL", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("WIREFRAME")
                throw e
            }
            // The count line is the first item of the results list;
            // wait for it to exist, photograph the state, then assert
            // visibility (v0.1.12's first run failed the bare assert
            // with "not displayed" and left no evidence — dump the
            // tree if it ever happens again).
            // The count line's Text is a child of a ListItem, which
            // merges its descendants — the tag only exists in the
            // UNMERGED tree (same defect class as the inbox badge,
            // a1b4eb2f; the merged-text wait in v0.1.13 timed out).
            // Same LazyColumn composition trap as the inbox: the
            // count item can sit outside the composed window (the
            // result item below it was found while the count item was
            // not). Scroll back to the top while waiting; on failure
            // dump the unmerged tree as evidence.
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    val found = composeRule.onAllNodesWithTag("search_count", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                    if (!found) {
                    val rs = composeRule.onRoot().fetchSemanticsNode().size
                    composeRule.onRoot().performTouchInput {
                        down(Offset(rs.width / 2f, rs.height * 0.75f))
                        moveBy(Offset(rs.width / 2f, rs.height * 0.75f), 400)
                        up()
                    }
                }
                    found
                }
            } catch (e: Throwable) {
                composeRule.onRoot(useUnmergedTree = true).printToLog("WIREFRAME")
                throw e
            }
            screenshot(context, "11-search-snippet")
            try {
                composeRule.onNodeWithTag("search_count", useUnmergedTree = true)
                    .performScrollTo().assertIsDisplayed()
                composeRule.onNodeWithText("results · searched OCR text", substring = true)
                    .assertIsDisplayed()
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("WIREFRAME")
                throw e
            }

            // ---- Document view (wireframes v5, frame 5) ----
            composeRule.onNodeWithTag("explorer_item_$docId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("view_sign").fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "12-doc-view")

            // ---- Edit name (wireframe frame 9), via the view ⋯ menu ----
            composeRule.onNodeWithTag("view_menu").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("view_rename").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("view_rename").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("edit_about").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("edit_about").performScrollTo().performClick()
            composeRule.onNodeWithTag("edit_about").performTextClearance()
            composeRule.onNodeWithTag("edit_about").performTextInput("Weekly Shop")
            // The filename rebuilds live from the fields (the slug
            // title-cases each word: "Weekly Shop" -> "Weekly-Shop").
            composeRule.waitUntil(timeoutMillis = 15_000) {
                val node = composeRule.onNodeWithTag("edit_filename").fetchSemanticsNode()
                node.config[SemanticsProperties.EditableText].text.contains("Weekly-Shop")
            }
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText("valid name", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "13-edit-name")
            composeRule.onNodeWithTag("edit_save").performClick()

            // Back on the doc view, showing the NEW name (live resolve by id).
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithText(renamedName, substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                "renamed file must exist in the library",
                library.listFiles()?.any { it.name == renamedName } == true
            )

            // ---- View text (OCR), via the view ⋯ menu ----
            composeRule.onNodeWithTag("view_menu").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("view_text").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("view_text").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("ocr_text").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("COSTCO WHOLESALE", substring = true).assertIsDisplayed()
            screenshot(context, "14-doc-text")
        }
    }

    private fun dismissOnboardingIfShown() {
        try {
            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodesWithTag("onboarding_skip").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            return
        }
        if (composeRule.onAllNodesWithTag("onboarding_skip").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("onboarding_skip").performClick()
        }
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
            }
        } catch (t: Throwable) {
            System.err.println("screenshot $name failed: $t")
        }
    }
}
