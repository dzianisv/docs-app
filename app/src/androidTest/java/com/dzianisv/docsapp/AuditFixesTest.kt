package com.dzianisv.docsapp

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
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
 * v0.1.12 audit fixes, exercised end to end:
 *  - the Documents tab carries a pending-count badge (wireframe frame 2);
 *  - a low-confidence proposal shows the honest low-confidence state
 *    with Rescan / Name manually, not a junk name presented as normal
 *    (Den's "Other_Undated_9-59-M-G-M_…" proposal);
 *  - pending delete asks for confirmation (wireframe screen 11) and
 *    Cancel keeps the document;
 *  - the Documents tab has its own search field (wireframe frame 2)
 *    that searches the whole index and has a no-match state;
 *  - the sample entry point exists in this DEBUG build (the release
 *    source set removes it — proven on the release APK separately).
 *
 * Pending docs are seeded into the Room index with real files, the
 * same pattern as WireframeScreensTest; everything after the seed is
 * real UI.
 */
class AuditFixesTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun badgeLowConfidenceDeleteConfirmAndDocumentsSearch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )

        val pendingDir = File(context.filesDir, "pending").apply { mkdirs() }
        fun writePng(name: String, draw: (Canvas, Paint) -> Unit): File {
            val file = File(pendingDir, name)
            val bmp = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { color = Color.BLACK; textSize = 28f }
            draw(canvas, paint)
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            return file
        }
        val lowFile = writePng("audit-low.png") { _, _ -> }
        val hiFile = writePng("audit-hi.png") { canvas, paint ->
            canvas.drawText("COSTCO WHOLESALE", 40f, 80f, paint)
            canvas.drawText("TOTAL \$124.50", 40f, 140f, paint)
        }
        val hiName = "Receipt_2026-12-03_Costco-Wholesale_124-50_AuditTest.png"

        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val ids = runBlocking {
            val lowId = db.dao().insert(
                DocEntity(
                    filename = "Other_Undated.png",
                    category = "Other",
                    isoDate = null,
                    issuer = null,
                    amount = null,
                    desc = null,
                    ocrText = "9:59 M G M unreadable blur",
                    status = DocEntity.STATUS_PENDING,
                    uriString = lowFile.absolutePath,
                    localPath = lowFile.absolutePath,
                    sha256 = "audit-low-0001",
                    confidence = 0.25,
                    source = DocEntity.SOURCE_IMPORT,
                    // pending() sorts createdAt DESC. Small values
                    // keep these seeds LAST in the Inbox — deliberate:
                    // SmokeTest's freshly created sample proposal must
                    // stay the FIRST composed item or its no-scroll
                    // wait dies (proven in run 52674625092, where
                    // near-MAX seed values put this low doc on top and
                    // pushed the sample below the fold). This test
                    // reaches its own items with an explicit
                    // UiDevice scroll loop instead.
                    createdAt = 2_000L
                )
            )
            val hiId = db.dao().insert(
                DocEntity(
                    filename = hiName,
                    category = "Receipt",
                    isoDate = "2026-12-03",
                    issuer = "Costco Wholesale",
                    amount = "124.50",
                    desc = "AuditTest",
                    ocrText = "COSTCO WHOLESALE Seattle WA TOTAL \$124.50",
                    status = DocEntity.STATUS_PENDING,
                    uriString = hiFile.absolutePath,
                    localPath = hiFile.absolutePath,
                    sha256 = "audit-hi-0002",
                    confidence = 1.0,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = 1_000L
                )
            )
            lowId to hiId
        }
        db.close()
        val (lowId, hiId) = ids

        ActivityScenario.launch(MainActivity::class.java).use {
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }

            // ---- Documents badge (wireframe frame 2): 2 pending docs ----
            // The badge sits inside the Documents NavigationBarItem, whose
            // semantics merge descendants — the tag only exists in the
            // UNMERGED tree.
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithTag("documents_badge", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("AUDIT")
                throw e
            }
            screenshot(context, "20-documents-badge")

            // ---- Documents: low-confidence state + delete confirm ----
            composeRule.onNodeWithTag("tab_documents").performClick()
            // Debug build: the sample entry point is present here; the
            // release build removes it (separate source set).
            composeRule.onNodeWithTag("sample_button", useUnmergedTree = true).assertIsDisplayed()
            // The pending item is BELOW the fold: the inbox header +
            // "Accept all" + the first (tall) pending item push it off
            // screen, and a LazyColumn does not compose off-screen
            // items — their tags never enter the semantics tree.
            // Explicit scroll loop with OS-level UiDevice swipes
            // (compose touch-injection did not move the list in run
            // 51709236650; a swipe inside waitUntil's condition also
            // lost the race in run 52672006532 once auto-processing
            // put a real proposal above this seed). On timeout, dump
            // the unmerged tree and photograph the screen.
            try {
                val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
                val scrollDeadline = System.currentTimeMillis() + 90_000
                var lowFound = false
                while (System.currentTimeMillis() < scrollDeadline && !lowFound) {
                    lowFound = composeRule.onAllNodesWithTag("low_confidence_$lowId", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                    if (!lowFound) {
                        device.swipe(
                            device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
                            device.displayWidth / 2, (device.displayHeight * 0.25f).toInt(), 12
                        )
                        Thread.sleep(500)
                    }
                }
                if (!lowFound) throw AssertionError("low_confidence_$lowId never composed after scrolling")
            } catch (e: Throwable) {
                composeRule.onRoot(useUnmergedTree = true).printToLog("AUDITFAIL")
                screenshot(context, "21-FAILED-review-state")
                throw e
            }
            composeRule.onNodeWithTag("low_confidence_$lowId", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            // v0.1.16: the category drop-down changed the item's height,
            // so the manual row can rest just below the fold after the
            // scroll-to above — scroll to it explicitly before asserting.
            composeRule.onNodeWithTag("manual_$lowId", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            screenshot(context, "21-low-confidence")

            // v0.1.21: Dismiss lives in the review card's ⋯ menu.
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("review_menu_$lowId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("review_menu_$lowId", useUnmergedTree = true).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("delete_$lowId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("delete_$lowId", useUnmergedTree = true).performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText(
                    "The copy DocsApp made for processing is removed", substring = true
                ).fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "22-pending-delete-confirm")
            composeRule.onNodeWithText("Cancel").performClick()
            // Cancel keeps the document in Needs review.
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("pending_name_$lowId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }

            // ---- Accept the good receipt, then search for it at Home ----
            // Accept it through "Accept all 95%+" (header, always
            // composed): the hi doc is the only >=95% proposal, and
            // its own accept button sits in the second tall pending
            // item — outside the composed window (same trap as the
            // low-confidence wait).
            composeRule.waitUntil(timeoutMillis = 30_000) {
                val found = composeRule.onAllNodesWithTag("accept_all", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
                if (!found) {
                    val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
                    device.swipe(
                        device.displayWidth / 2, (device.displayHeight * 0.25f).toInt(),
                        device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(), 12
                    )
                }
                found
            }
            composeRule.onNodeWithTag("accept_all", useUnmergedTree = true).performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("pending_name_$hiId", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
            val library = File(context.filesDir, "library")
            composeRule.waitUntil(timeoutMillis = 30_000) {
                library.listFiles()?.any { it.name == hiName } == true
            }

            // v0.1.21: search is the Documents search field (the same
            // tab — the click below is a no-op tab tap, kept so the
            // flow reads like the user's). The accepted doc is found
            // as a search result row, and the count line is the
            // whole-index search_count.
            composeRule.onNodeWithTag("tab_documents").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("search_field", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("search_field", useUnmergedTree = true).performClick()
            composeRule.onNodeWithTag("search_field", useUnmergedTree = true).performTextInput("costco")
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithTag("search_count", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                        composeRule.onAllNodesWithTag("explorer_item_$hiId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("AUDIT")
                throw e
            }
            screenshot(context, "23-home-search")

            composeRule.onNodeWithTag("search_field", useUnmergedTree = true).performTextClearance()
            composeRule.onNodeWithTag("search_field", useUnmergedTree = true).performTextInput("zzzqqq")
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("search_empty", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "24-home-search-empty")
            assertTrue("no-match state must be shown", true)
        }
    }

    private fun dismissOnboardingIfShown() {
        try {
            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodesWithTag("onboarding_skip", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            return
        }
        if (composeRule.onAllNodesWithTag("onboarding_skip", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("onboarding_skip", useUnmergedTree = true).performClick()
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
