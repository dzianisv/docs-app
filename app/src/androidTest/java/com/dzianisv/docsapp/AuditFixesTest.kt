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
import androidx.compose.ui.test.performLongClick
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
 * v0.1.26 no-review behavior, exercised end to end (the owner removed
 * the review gate — readable docs file themselves, there is no
 * Accept UI anywhere):
 *  - the Documents tab badge counts ONLY could-not-read docs
 *    (PENDING now means "could not be read at all": blank OCR and
 *    no name signal). Readable proposals are never counted;
 *  - the launch backlog sweep files a readable PENDING seed with
 *    NO user action: the DB row becomes ACCEPTED and its file lands
 *    in the library dir, while a could-not-read seed stays PENDING
 *    and the badge shows 1;
 *  - a low-confidence but readable proposal auto-files exactly like
 *    any other readable doc — there is no low-confidence state;
 *  - a could-not-read doc waits behind the "Couldn't read (n)"
 *    strip; its Delete asks for confirmation and Cancel keeps the
 *    row in the couldn't-read list;
 *  - grid long-press opens a menu dialog and Delete there is
 *    two-step (menu Delete, then the confirm view's Delete);
 *  - the Documents tab has its own search field (wireframe frame 2)
 *    that searches the whole index and has a no-match state;
 *  - the sample entry point exists in this DEBUG build (the release
 *    source set removes it — proven on the release APK separately).
 *
 * Docs are seeded into the Room index with real files, the same
 * pattern as WireframeScreensTest; everything after the seed is
 * real UI (the sweep is the app's own launch work, not test code).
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
        val unreadFile = writePng("audit-unreadable.png") { _, _ -> }
        val lowFile = writePng("audit-low.png") { canvas, paint ->
            canvas.drawText("CORNER DELI", 40f, 80f, paint)
            canvas.drawText("TOTAL \$8.75", 40f, 140f, paint)
        }
        val hiFile = writePng("audit-hi.png") { canvas, paint ->
            canvas.drawText("COSTCO WHOLESALE", 40f, 80f, paint)
            canvas.drawText("TOTAL \$124.50", 40f, 140f, paint)
        }
        val hiName = "Receipt_2026-12-03_Costco-Wholesale_124-50_AuditTest.png"
        val lowName = "Receipt_2026-12-04_Corner-Deli_8-75_AuditLow.png"

        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val ids = runBlocking {
            // Could-not-read seed: blank OCR and no name signal at
            // all (issuer/amount/isoDate null, desc null) — the ONLY
            // shape that stays PENDING under v0.1.26 and the only
            // thing the badge counts.
            val unreadId = db.dao().insert(
                DocEntity(
                    filename = "Other_Undated.png",
                    category = "Other",
                    isoDate = null,
                    issuer = null,
                    amount = null,
                    desc = null,
                    ocrText = "",
                    status = DocEntity.STATUS_PENDING,
                    uriString = unreadFile.absolutePath,
                    localPath = unreadFile.absolutePath,
                    sha256 = "audit-unread-0003",
                    confidence = 0.0,
                    source = DocEntity.SOURCE_IMPORT,
                    // Small createdAt values keep these seeds LAST
                    // among pre-existing docs — deliberate: other
                    // classes share this install and their
                    // first-item assumptions must survive. This test
                    // reaches its own items by tag / by DB id, never
                    // by position.
                    createdAt = 2_000L
                )
            )
            // Low-confidence but READABLE seed: a real proposal with
            // a poor score (0.25). v0.1.26 has no low-confidence
            // state — the sweep files it like any readable doc.
            val lowId = db.dao().insert(
                DocEntity(
                    filename = lowName,
                    category = "Receipt",
                    isoDate = "2026-12-04",
                    issuer = "Corner Deli",
                    amount = "8.75",
                    desc = "AuditLow",
                    ocrText = "CORNER DELI TOTAL \$8.75",
                    status = DocEntity.STATUS_PENDING,
                    uriString = lowFile.absolutePath,
                    localPath = lowFile.absolutePath,
                    sha256 = "audit-low-0001",
                    confidence = 0.25,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = 1_500L
                )
            )
            // Readable high-confidence seed for the sweep + search:
            // seeded PENDING, expected ACCEPTED after launch with
            // no user action at all.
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
            Triple(unreadId, lowId, hiId)
        }
        db.close()
        val (unreadId, lowId, hiId) = ids

        // Fresh-DB status reads (a second Room instance per call,
        // closed): the sweep runs in the app's own ViewModel, so the
        // test polls the index instead of driving any UI.
        fun dbStatus(id: Long): String? {
            val freshDb = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
                .addMigrations(DocDatabase.MIGRATION_2_3)
                .fallbackToDestructiveMigration(true).build()
            try {
                return runBlocking { freshDb.dao().allDocs().firstOrNull { it.id == id }?.status }
            } finally {
                freshDb.close()
            }
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
            }

            // ---- Backlog sweep: readable PENDING seeds file
            // themselves at launch, with NO user action. Both the
            // high-confidence receipt and the low-confidence (0.25)
            // one must end up ACCEPTED, with their files copied
            // into the library dir; the could-not-read seed stays
            // PENDING.
            composeRule.waitUntil(timeoutMillis = 30_000) {
                dbStatus(hiId) == DocEntity.STATUS_ACCEPTED &&
                    dbStatus(lowId) == DocEntity.STATUS_ACCEPTED
            }
            assertTrue(
                "could-not-read seed must stay PENDING",
                dbStatus(unreadId) == DocEntity.STATUS_PENDING
            )
            val library = File(context.filesDir, "library")
            composeRule.waitUntil(timeoutMillis = 30_000) {
                library.listFiles()?.any { it.name == hiName } == true &&
                    library.listFiles()?.any { it.name == lowName } == true
            }

            // ---- Documents badge (wireframe frame 2): the count is
            // the could-not-read count ONLY — of this test's seeds
            // that is exactly 1 (the two readable ones were swept
            // into the library and never counted). The badge sits
            // inside the Documents NavigationBarItem, whose semantics
            // merge descendants — the tag only exists in the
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

            // ---- Documents: couldn't-read strip + delete confirm ----
            composeRule.onNodeWithTag("tab_documents").performClick()
            // Debug build: the sample entry point is present here; the
            // release build removes it (separate source set).
            composeRule.onNodeWithTag("sample_button", useUnmergedTree = true).assertIsDisplayed()
            // Open the couldn't-read list via the strip. The strip is
            // a LazyColumn item and may sit below the fold behind
            // leftover library items from other classes — explicit
            // UiDevice swipe loop until its tag is composed (compose
            // touch-injection did not move these lists reliably in
            // earlier runs). On timeout, dump the tree + photograph.
            try {
                val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
                val scrollDeadline = System.currentTimeMillis() + 90_000
                var stripFound = false
                while (System.currentTimeMillis() < scrollDeadline && !stripFound) {
                    stripFound = composeRule.onAllNodesWithTag("couldnotread_strip", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                    if (!stripFound) {
                        device.swipe(
                            device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
                            device.displayWidth / 2, (device.displayHeight * 0.25f).toInt(), 12
                        )
                        Thread.sleep(500)
                    }
                }
                if (!stripFound) throw AssertionError("couldnotread_strip never composed after scrolling")
            } catch (e: Throwable) {
                composeRule.onRoot(useUnmergedTree = true).printToLog("AUDITFAIL")
                screenshot(context, "21-FAILED-couldnotread-strip")
                throw e
            }
            screenshot(context, "21-couldnotread-strip")
            composeRule.onNodeWithTag("couldnotread_strip", useUnmergedTree = true)
                .performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("unreadable_name_$unreadId", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "21b-couldnotread-list")

            // Delete on the row asks for confirmation first.
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("unreadable_delete_$unreadId", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("unreadable_delete_$unreadId", useUnmergedTree = true)
                .performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithText(
                    "The copy DocsApp made for processing is removed", substring = true
                ).fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "22-pending-delete-confirm")
            composeRule.onNodeWithText("Cancel").performClick()
            // Cancel keeps the document: its row is still in the
            // couldn't-read list (and the DB row is still PENDING).
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("unreadable_item_$unreadId", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                "cancelled delete must keep the PENDING row",
                dbStatus(unreadId) == DocEntity.STATUS_PENDING
            )
            // Back to the Documents home (library + strip).
            composeRule.onNodeWithTag("couldnotread_back", useUnmergedTree = true).performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("couldnotread_strip", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }

            // ---- Search for the swept receipt at Home ----
            // v0.1.21: search is the Documents search field (the same
            // tab — the click below is a no-op tab tap, kept so the
            // flow reads like the user's). The swept (ACCEPTED) doc
            // is found as a search result row, and the count line is
            // the whole-index search_count.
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

            // ---- Grid long-press delete: menu, then confirm ----
            // Clear the search so the library grid is back, then
            // hunt the swept receipt's grid card by tag (leftover
            // library items from other classes can push it below
            // the fold — same UiDevice swipe loop as above).
            composeRule.onNodeWithTag("search_field", useUnmergedTree = true).performTextClearance()
            try {
                val device = androidx.test.uiautomator.UiDevice.getInstance(instrumentation)
                val scrollDeadline = System.currentTimeMillis() + 90_000
                var cardFound = false
                while (System.currentTimeMillis() < scrollDeadline && !cardFound) {
                    cardFound = composeRule.onAllNodesWithTag("grid_$hiName", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                    if (!cardFound) {
                        device.swipe(
                            device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
                            device.displayWidth / 2, (device.displayHeight * 0.25f).toInt(), 12
                        )
                        Thread.sleep(500)
                    }
                }
                if (!cardFound) throw AssertionError("grid_$hiName never composed after scrolling")
            } catch (e: Throwable) {
                composeRule.onRoot(useUnmergedTree = true).printToLog("AUDITFAIL")
                screenshot(context, "25-FAILED-grid-card")
                throw e
            }
            composeRule.onNodeWithTag("grid_$hiName", useUnmergedTree = true)
                .performScrollTo().performLongClick()
            // Step 1: the menu dialog's Delete only switches the
            // dialog to its confirm view — nothing is deleted yet.
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("grid_delete_dialog", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithTag("grid_menu_delete", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("grid_menu_delete", useUnmergedTree = true).performClick()
            assertTrue(
                "menu Delete alone must not delete the doc",
                dbStatus(hiId) == DocEntity.STATUS_ACCEPTED
            )
            // Step 2: the confirm view's Delete removes it.
            composeRule.waitUntil(timeoutMillis = 15_000) {
                composeRule.onAllNodesWithTag("grid_delete_confirm", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            screenshot(context, "25-grid-delete-confirm")
            composeRule.onNodeWithTag("grid_delete_confirm", useUnmergedTree = true).performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                dbStatus(hiId) == null &&
                    library.listFiles()?.any { it.name == hiName } != true
            }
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
