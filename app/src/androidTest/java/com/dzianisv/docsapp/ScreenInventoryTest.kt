package com.dzianisv.docsapp

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToLog
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.ui.AppViewModel
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * Full screen inventory (v0.1.17 release evidence): Den asked to SEE
 * every tab and screen of the shipped app in the release notes — the
 * v0.1.17 set shipped with only four captures and the Settings tab
 * (the one that used to hold the API-key field) was not among them.
 *
 * One read-only walk over seeded data, in tab order:
 *   60 Home grid · 61 Inbox proposal with the category drop-down
 *   (61b: menu open) · 62 Explorer search · 63–66 Settings in scroll
 *   steps (documents/index, then the Gemini key field, then the
 *   DocsApp AI service switch and the library folder) · 67 Doc view ·
 *   68 Edit name (drop-down) · 69 Signature pad · 70 Place signature ·
 *   71–72 Scan review (preview, then the filters row) · 73 the
 *   could-not-read Inbox state (captured while passing through Inbox).
 *
 * The walk never accepts, deletes, renames or saves a signature
 * (the pad is left via Cancel) — other classes share this install
 * and SmokeTest's sample-first Inbox assumption must survive: the
 * seeds carry tiny createdAt values so they sort LAST, and every
 * seeded item is reached with an explicit UiDevice scroll loop
 * (the AutoPipeline/AuditFixes lesson: compose touch swipes do not
 * move these lists).
 *
 * Scan review is entered through the same public entry the scanner
 * uses (AppViewModel.beginScanReview) with a generated page image —
 * the GMS scanner round-trip itself is not emulator-provable.
 */
class ScreenInventoryTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun fullScreenInventory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )
        val device = UiDevice.getInstance(instrumentation)

        // ---------- Seed files ----------
        val pendingDir = File(context.filesDir, "pending").apply { mkdirs() }
        val pendingFile = File(pendingDir, "inventory-receipt.png")
        drawPage(pendingFile, 600, 800, listOf("INVENTORY MART", "RECEIPT", "PENS 6.25", "TOTAL \$18.25", "THANK YOU"))
        val libraryDir = File(context.filesDir, "library").apply { mkdirs() }
        val acceptedName = "Invoice_2026-12-05_Acme-Consulting_450-00_InventoryTest.png"
        val acceptedFile = File(libraryDir, acceptedName)
        drawPage(acceptedFile, 800, 1000, listOf("ACME CONSULTING LLC", "INVOICE 1042", "INVENTORY SERVICES", "TOTAL \$450.00"))
        // Page image for the scan-review entry.
        val scanDir = File(context.filesDir, "scanseed").apply { mkdirs() }
        val scanFile = File(scanDir, "inventory-scan.jpg")
        drawPage(scanFile, 800, 1000, listOf("SCANNED PAGE", "INVENTORY TEST", "PAGE ONE"), jpeg = true)

        // ---------- Seed the index (second Room instance, closed) ----------
        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val ids = runBlocking {
            val pendingId = db.dao().insert(
                DocEntity(
                    filename = "Receipt_2026-12-06_Inventory-Mart_18-25_InventoryTest.png",
                    category = "Receipt",
                    isoDate = "2026-12-06",
                    issuer = "Inventory Mart",
                    amount = "18.25",
                    desc = "InventoryTest",
                    ocrText = "INVENTORY MART RECEIPT PENS 6.25 TOTAL \$18.25 THANK YOU",
                    status = DocEntity.STATUS_PENDING,
                    uriString = pendingFile.absolutePath,
                    localPath = pendingFile.absolutePath,
                    sha256 = "inventory-pending-0001",
                    confidence = 0.92,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = 3_000L
                )
            )
            val acceptedId = db.dao().insert(
                DocEntity(
                    filename = acceptedName,
                    category = "Invoice",
                    isoDate = "2026-12-05",
                    issuer = "Acme Consulting",
                    amount = "450.00",
                    desc = "InventoryTest",
                    ocrText = "ACME CONSULTING LLC INVOICE 1042 INVENTORY SERVICES TOTAL \$450.00",
                    status = DocEntity.STATUS_ACCEPTED,
                    uriString = acceptedFile.absolutePath,
                    localPath = null,
                    sha256 = "inventory-accepted-0002",
                    confidence = 1.0,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = 2_000L
                )
            )
            val unreadableId = db.dao().insert(
                DocEntity(
                    filename = "Other_Undated_InventoryUnreadable.png",
                    category = "Other",
                    isoDate = null,
                    issuer = null,
                    amount = null,
                    desc = null,
                    // Blank OCR = the could-not-read state (wireframe
                    // screen 11): "No text found" + Rescan / Name
                    // manually. Captured by this walk itself — the
                    // AuditFixes capture of the same state did not
                    // survive the MediaStore export in run 52691423344.
                    ocrText = "",
                    status = DocEntity.STATUS_PENDING,
                    uriString = pendingFile.absolutePath,
                    localPath = pendingFile.absolutePath,
                    sha256 = "inventory-unreadable-0003",
                    confidence = 0.0,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = 2_500L
                )
            )
            Triple(pendingId, acceptedId, unreadableId)
        }
        db.close()
        val (pendingId, acceptedId, unreadableId) = ids

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Inbox") }

            // ---------- 60 · Home grid ----------
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("home_count") }
            // Let any launch-time processing row settle (best effort).
            try {
                composeRule.waitUntil(timeoutMillis = 20_000) { !tagExists("processing_state") }
            } catch (e: Throwable) { /* the counts shot is still valid */ }
            screenshot(context, "60-home-grid")

            // ---------- 61 · Inbox: proposal + category drop-down ----------
            composeRule.onNodeWithText("Inbox").performClick()
            scrollListToTag("category_dropdown_$pendingId", inboxItemIndex(pendingId))
            // Land the WHOLE proposal item in the viewport: the name
            // (top of the item) and the drop-down (bottom) must be
            // composed together for this shot. performScrollTo on the
            // drop-down alone pushed the name off the top and out of
            // composition on the v0.1.17 branch run 52696703253
            // (15 s pending_name timeout), so nudge gently instead.
            val landDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < landDeadline) {
                val nameIn = tagExists("pending_name_$pendingId")
                val dropIn = tagExists("category_dropdown_$pendingId")
                if (nameIn && dropIn) break
                if (dropIn && !nameIn) {
                    device.swipe(
                        device.displayWidth / 2, (device.displayHeight * 0.45f).toInt(),
                        device.displayWidth / 2, (device.displayHeight * 0.6f).toInt(), 20
                    )
                } else {
                    device.swipe(
                        device.displayWidth / 2, (device.displayHeight * 0.6f).toInt(),
                        device.displayWidth / 2, (device.displayHeight * 0.45f).toInt(), 20
                    )
                }
                Thread.sleep(300)
            }
            screenshot(context, "61-inbox-dropdown")
            // Open the drop-down menu itself — proof it is a drop-down.
            composeRule.onNodeWithTag("category_dropdown_$pendingId").performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) { tagExists("category_option_Invoice") }
            screenshot(context, "61b-inbox-dropdown-open")
            device.pressBack()

            // ---------- 73 · Could-not-read state (Inbox) ----------
            scrollListToTag("reprocess_$unreadableId", inboxItemIndex(unreadableId))
            try {
                composeRule.onNodeWithTag("reprocess_$unreadableId").performScrollTo()
            } catch (e: Throwable) { /* already in view */ }
            screenshot(context, "73-could-not-read")

            // ---------- 62 · Explorer search ----------
            composeRule.onNodeWithText("Explorer").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("search_field") }
            composeRule.onNodeWithTag("search_field").performClick()
            composeRule.onNodeWithTag("search_field").performTextInput("Acme")
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithText("InventoryTest", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("INVENTORY")
                throw e
            }
            screenshot(context, "62-explorer-search")

            // ---------- 67 · Doc view (from the search result) ----------
            composeRule.onNodeWithTag("explorer_item_$acceptedId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_rename") }
            screenshot(context, "67-doc-view")

            // ---------- 68 · Edit name (drop-down visible) ----------
            composeRule.onNodeWithTag("view_rename").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("edit_category_dropdown") }
            screenshot(context, "68-edit-name")
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_rename") }

            // ---------- 69/70 · Sign: pad and place-signature ----------
            var padCaptured = false
            var placeCaptured = false
            composeRule.onNodeWithTag("view_sign").performClick()
            // Whichever state the screen is in depends on whether a
            // signature is already saved (SmokeTest saves one; class
            // order is not guaranteed).
            try {
                composeRule.waitUntil(timeoutMillis = 15_000) {
                    tagExists("apply_signature") || tagExists("draw_signature_from_sign")
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("INVENTORY")
                throw e
            }
            if (tagExists("apply_signature")) {
                composeRule.waitUntil(timeoutMillis = 15_000) { tagExists("signature_size") }
                screenshot(context, "70-place-signature")
                placeCaptured = true
            } else {
                composeRule.onNodeWithTag("draw_signature_from_sign").performClick()
                composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("signature_pad") }
                drawStrokeOnPad()
                screenshot(context, "69-signature-pad")
                padCaptured = true
                // Cancel — never Save: a saved signature here would
                // change SmokeTest's sign flow if it runs after us.
                composeRule.onNodeWithText("Cancel").performClick()
                composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("draw_signature_from_sign") }
            }
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_rename") }
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("search_field") }

            // ---------- 63–66 · Settings, in scroll steps ----------
            composeRule.onNodeWithText("Settings").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("settings_scan_result") }
            screenshot(context, "63-settings-documents")
            swipeUp(device)
            screenshot(context, "64-settings-scroll")
            scrollListToTag("gemini_key_field", listOf(2, 3, 1))
            try {
                composeRule.onNodeWithTag("gemini_key_field").performScrollTo()
            } catch (e: Throwable) { /* already in view */ }
            screenshot(context, "65-settings-gemini-key")
            scrollListToTag("ai_service_switch", listOf(2, 3))
            try {
                composeRule.onNodeWithTag("ai_service_switch").performScrollTo()
            } catch (e: Throwable) { /* already in view */ }
            screenshot(context, "66-settings-ai-folder")

            // Pad from Settings if the sign flow did not show it
            // (place-signature was captured instead).
            if (!padCaptured) {
                try {
                    scrollListToTag("draw_signature_button", listOf(1, 0, 2))
                    composeRule.onNodeWithTag("draw_signature_button").performScrollTo()
                    composeRule.onNodeWithTag("draw_signature_button").performClick()
                    composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("signature_pad") }
                    drawStrokeOnPad()
                    screenshot(context, "69-signature-pad")
                    padCaptured = true
                    composeRule.onNodeWithText("Cancel").performClick()
                    composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("settings_scan_result") }
                } catch (e: Throwable) {
                    composeRule.onRoot().printToLog("INVENTORY")
                    throw AssertionError("signature pad not reachable from Settings", e)
                }
            }

            // ---------- 71–72 · Scan review (filters row) ----------
            scenario.onActivity { activity ->
                val vm = ViewModelProvider(activity)[AppViewModel::class.java]
                vm.beginScanReview(listOf(Uri.fromFile(scanFile)))
            }
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("review_preview") }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("INVENTORY")
                throw e
            }
            screenshot(context, "71-scan-review")
            // The review column is a plain verticalScroll (not lazy):
            // everything is composed at once, so scroll by fixed
            // swipes to bring the filters row + actions into view.
            swipeUp(device)
            swipeUp(device)
            screenshot(context, "72-scan-review-filters")
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Settings") }
        }
    }

    private fun drawPage(file: File, w: Int, h: Int, lines: List<String>, jpeg: Boolean = false) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 34f }
        lines.forEachIndexed { i, line -> canvas.drawText(line, 40f, 90f + i * 70f, paint) }
        FileOutputStream(file).use {
            bmp.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 95, it)
        }
        bmp.recycle()
    }

    private fun drawStrokeOnPad() {
        composeRule.onNodeWithTag("signature_pad").performTouchInput {
            down(androidx.compose.ui.geometry.Offset(80f, 140f))
            moveBy(androidx.compose.ui.geometry.Offset(300f, 140f), 150)
            moveBy(androidx.compose.ui.geometry.Offset(520f, 140f), 300)
            up()
        }
    }

    /**
     * OS-level swipe loop until a tag is composed (AutoPipeline pattern).
     *
     * Bidirectional since the v0.1.18 tag run: every suite seeds this
     * shared Inbox with synthetic createdAt values, so the target can
     * sit ABOVE the landing point as well as below it, and the old
     * one-direction loop walked straight past it (run 52693249907:
     * category_dropdown_10 never composed in 90 s while its neighbours
     * sat in the final tree dump). Phase 1 walks down with gentle
     * swipes (more steps = less fling overshoot); halfway through the
     * budget phase 2 walks back up.
     */
    /**
     * Deterministic LazyColumn scroll via the semantics ScrollToIndex
     * action — no gesture physics. The UiDevice swipe search for
     * Inbox items alternately found and never found
     * category_dropdown_10 across runs 52693158136 / 52696703253 /
     * 52698091127 (identical loops, opposite outcomes), while
     * ScrollToIndex is exact. Tries the computed index, then its
     * neighbours, until the tag composes.
     */
    private fun scrollListToTag(tag: String, indices: List<Int>, timeoutMillis: Long = 30_000) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        for (idx in indices) {
            try {
                composeRule.onNode(hasScrollAction()).performScrollToIndex(idx)
            } catch (e: Throwable) { /* not a lazy list / bad index */ }
            val until = minOf(deadline, System.currentTimeMillis() + 6_000)
            while (System.currentTimeMillis() < until) {
                if (tagExists(tag)) return
                Thread.sleep(250)
            }
            if (tagExists(tag)) return
        }
        composeRule.onRoot().printToLog("INVENTORY")
        throw AssertionError("tag '$tag' never composed after ScrollToIndex $indices")
    }

    /**
     * Candidate LazyColumn item indices for a pending doc in the
     * Inbox: 1 header item + 1 batch-accept item when any proposal
     * is at least 95% confident + the doc's position in pending()
     * order (createdAt DESC, the order the Inbox renders).
     */
    private fun inboxItemIndex(docId: Long): List<Int> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.databaseBuilder(ctx, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        val pending = runBlocking { db.dao().pending().first() }
        db.close()
        val pos = pending.indexOfFirst { it.id == docId }.coerceAtLeast(0)
        val header = 1 + if (pending.any { it.confidence >= 0.95 }) 1 else 0
        val base = header + pos
        return listOf(base, base + 1, base - 1, base + 2, base - 2)
            .filter { it >= 0 }.distinct()
    }

    private fun scrollUntilTag(tag: String, device: UiDevice, timeoutMillis: Long) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        val mid = deadline - timeoutMillis / 2
        // Start from the top: four strong down-swipes.
        repeat(4) {
            device.swipe(
                device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(),
                device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(), 12
            )
        }
        while (System.currentTimeMillis() < deadline) {
            if (tagExists(tag)) return
            if (System.currentTimeMillis() < mid) {
                device.swipe(
                    device.displayWidth / 2, (device.displayHeight * 0.7f).toInt(),
                    device.displayWidth / 2, (device.displayHeight * 0.35f).toInt(), 24
                )
            } else {
                device.swipe(
                    device.displayWidth / 2, (device.displayHeight * 0.35f).toInt(),
                    device.displayWidth / 2, (device.displayHeight * 0.7f).toInt(), 24
                )
            }
            Thread.sleep(300)
        }
        composeRule.onRoot().printToLog("INVENTORY")
        throw AssertionError("tag '$tag' never composed after scrolling")
    }

    private fun swipeUp(device: UiDevice) {
        device.swipe(
            device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
            device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(), 12
        )
        Thread.sleep(600)
    }

    private fun swipeDown(device: UiDevice) {
        device.swipe(
            device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(),
            device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(), 12
        )
        Thread.sleep(400)
    }

    private fun tagExists(tag: String): Boolean = try {
        // UNMERGED tree: ListItem merges its descendants, so tags on
        // children of a ListItem (pending_name_*, the Settings AI
        // switch, …) exist ONLY here — the merged-tree check timed
        // out on pending_name in run 52691423344 (the WireframeScreens
        // search_count lesson, v0.1.13).
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    } catch (e: Throwable) {
        false
    }

    private fun textExists(text: String): Boolean = try {
        composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    } catch (e: Throwable) {
        false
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
