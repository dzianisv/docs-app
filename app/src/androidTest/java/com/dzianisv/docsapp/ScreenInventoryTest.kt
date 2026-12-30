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
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertFalse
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
 * One read-only walk over seeded data, in tab order (v0.1.21,
 * wireframes v5 — two tabs, Documents and Settings, plus the Scan
 * action):
 *   60 Documents home (library grid + the "Couldn't read" strip) ·
 *   61 the couldn't-read list, opened by tapping the strip (61b:
 *   Edit name opened from that list's Name manually button, left
 *   via Back — NOT saved) · 62 Documents search · 63–66 Settings in
 *   scroll steps (documents/index, then the DocsApp AI service
 *   switch and the library folder — and proof the Gemini key field
 *   is gone) · 67 Doc view · 67b Doc view menu · 68 Edit name
 *   (drop-down) · 69 Signature pad · 70 Place signature · 71 a scan
 *   landing in the LIBRARY (via AppViewModel.ingestScannedPages —
 *   scan ingest files automatically, v0.1.26) · 72 Doc view filters
 *   (B&W applied, then Original restored) · 73 the "Couldn't read"
 *   strip on Documents home, captured after returning from the
 *   list via its Back button.
 *
 * v0.1.26: there is no review queue any more. The readable seed is
 * seeded PENDING on purpose — the app's launch sweep files it into
 * the library on its own (the walk treats it as a library doc,
 * seedAuto). The unreadable seed (blank OCR, no name signal) is
 * the only one that stays PENDING, behind the strip. The walk
 * itself never deletes, renames or saves a signature (the pad is
 * left via Cancel) — other classes share this install and
 * SmokeTest's assumptions about it must survive.
 * v0.1.23: the seeds carry current-time createdAt values, so they
 * sort FIRST among pre-existing docs (the old tiny values —
 * 3_000/2_000/2_500 — sorted them LAST, behind ~10 leftover cards
 * from earlier classes, and scroll hunts never reliably reached
 * them). Anything later tests create is newer still, so their
 * assumptions are untouched. Every seeded item is still reached
 * with an explicit UiDevice scroll loop where position matters
 * (the AutoPipeline/AuditFixes lesson: compose touch swipes do
 * not move these lists).
 *
 * The scan step uses the same public entry the hoisted Scan button
 * uses (AppViewModel.ingestScannedPages) with a generated page image —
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
        // The readable seed's file sits in the pending dir because
        // the seed is inserted as PENDING — the launch sweep copies
        // it into the library dir when it files the doc (v0.1.26).
        val autoFile = File(pendingDir, "inventory-receipt.png")
        drawPage(autoFile, 600, 800, listOf("INVENTORY MART", "RECEIPT", "PENS 6.25", "TOTAL \$18.25", "THANK YOU"))
        val libraryDir = File(context.filesDir, "library").apply { mkdirs() }
        val acceptedName = "Invoice_2026-12-05_Acme-Consulting_450-00_InventoryTest.png"
        val acceptedFile = File(libraryDir, acceptedName)
        drawPage(acceptedFile, 800, 1000, listOf("ACME CONSULTING LLC", "INVOICE 1042", "INVENTORY SERVICES", "TOTAL \$450.00"))
        // Page image for the scan-ingest entry.
        val scanDir = File(context.filesDir, "scanseed").apply { mkdirs() }
        val scanFile = File(scanDir, "inventory-scan.jpg")
        drawPage(scanFile, 800, 1000, listOf("SCANNED PAGE", "INVENTORY TEST", "PAGE ONE"), jpeg = true)

        // ---------- Seed the index (second Room instance, closed) ----------
        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .addMigrations(DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        // v0.1.23: seeds are newest-first among pre-existing docs —
        // see the class comment. Later tests create their docs after
        // these seeds, so they still sort ahead of them.
        val now = System.currentTimeMillis()
        val ids = runBlocking {
            // seedAuto: readable, seeded PENDING — the v0.1.26 launch
            // sweep files it into the library (ACCEPTED) with no user
            // action, so the walk treats it as a library doc.
            val seedAutoId = db.dao().insert(
                DocEntity(
                    filename = "Receipt_2026-12-06_Inventory-Mart_18-25_InventoryTest.png",
                    category = "Receipt",
                    isoDate = "2026-12-06",
                    issuer = "Inventory Mart",
                    amount = "18.25",
                    desc = "InventoryTest",
                    ocrText = "INVENTORY MART RECEIPT PENS 6.25 TOTAL \$18.25 THANK YOU",
                    status = DocEntity.STATUS_PENDING,
                    uriString = autoFile.absolutePath,
                    localPath = autoFile.absolutePath,
                    sha256 = "inventory-pending-0001",
                    confidence = 0.92,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = now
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
                    createdAt = now - 2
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
                    // Blank OCR + no name signal = the could-not-read
                    // state (wireframe screen 11): the ONLY shape that
                    // stays PENDING in v0.1.26, behind the "Couldn't
                    // read" strip — "No text found" + Name manually /
                    // Rescan / Delete. Captured by this walk itself —
                    // the AuditFixes capture of the same state did not
                    // survive the MediaStore export in run 52691423344.
                    ocrText = "",
                    status = DocEntity.STATUS_PENDING,
                    uriString = autoFile.absolutePath,
                    localPath = autoFile.absolutePath,
                    sha256 = "inventory-unreadable-0003",
                    confidence = 0.0,
                    source = DocEntity.SOURCE_IMPORT,
                    createdAt = now - 1
                )
            )
            Triple(seedAutoId, acceptedId, unreadableId)
        }
        db.close()
        val (seedAutoId, acceptedId, unreadableId) = ids

        // Fresh-DB id reads (a second Room instance per call,
        // closed) — the launch sweep runs in the app's own
        // ViewModel, so the walk polls the index for its effect.
        fun acceptedIds(): Set<Long> {
            val freshDb = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
                .addMigrations(DocDatabase.MIGRATION_2_3)
                .fallbackToDestructiveMigration(true).build()
            try {
                return runBlocking { freshDb.dao().accepted().first().map { it.id }.toSet() }
            } finally {
                freshDb.close()
            }
        }
        fun pendingIds(): Set<Long> {
            val freshDb = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
                .addMigrations(DocDatabase.MIGRATION_2_3)
                .fallbackToDestructiveMigration(true).build()
            try {
                return runBlocking { freshDb.dao().pending().first().map { it.id }.toSet() }
            } finally {
                freshDb.close()
            }
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            dismissOnboardingIfShown()
            composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Documents") }

            // ---------- 60 · Documents home ----------
            // v0.1.26: wait for the launch sweep first — seedAuto
            // must already be a library (ACCEPTED) doc and the
            // unreadable seed must be the one left PENDING, so the
            // home shot shows the settled state: library grid +
            // the "Couldn't read" strip.
            composeRule.waitUntil(timeoutMillis = 30_000) {
                seedAutoId in acceptedIds() && unreadableId in pendingIds()
            }
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("couldnotread_strip") }
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("home_count") }
            // Let any launch-time processing row settle (best effort).
            try {
                composeRule.waitUntil(timeoutMillis = 20_000) { !tagExists("processing_state") }
            } catch (e: Throwable) { /* the counts shot is still valid */ }
            screenshot(context, "60-documents-home")

            // ---------- 61 · Couldn't-read list (strip tapped) ----------
            composeRule.onNodeWithTag("couldnotread_strip").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("unreadable_name_$unreadableId") }
            screenshot(context, "61-couldnotread-list")

            // ---------- 61b · Edit name from the row's Name manually ----------
            // Opens the Edit name screen; the walk leaves via Back
            // and does NOT save (saving would file the doc into the
            // library under the edited name).
            composeRule.onNodeWithTag("unreadable_name_button_$unreadableId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("edit_filename") }
            screenshot(context, "61b-edit-name-from-unreadable")
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("unreadable_name_$unreadableId") }

            // ---------- 73 · The strip again, back on Documents home ----------
            // 60 already showed the strip on the home grid; 73 is
            // the strip close-up after returning from the list via
            // its Back button.
            composeRule.onNodeWithTag("couldnotread_back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("couldnotread_strip") }
            screenshot(context, "73-couldnotread-strip")

            // ---------- 62 · Documents search ----------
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
            screenshot(context, "62-documents-search")

            // ---------- 67 · Doc view (from the search result) ----------
            composeRule.onNodeWithTag("explorer_item_$acceptedId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_sign") }
            screenshot(context, "67-doc-view")

            // ---------- 67b · Doc view ⋯ menu ----------
            composeRule.onNodeWithTag("view_menu").performClick()
            composeRule.waitUntil(timeoutMillis = 15_000) { tagExists("view_rename") }
            screenshot(context, "67b-doc-view-menu")

            // ---------- 68 · Edit name (drop-down visible) ----------
            composeRule.onNodeWithTag("view_rename").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("edit_category_dropdown") }
            screenshot(context, "68-edit-name")
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_sign") }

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
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("view_sign") }
            composeRule.onNodeWithText("Back").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("search_field") }

            // ---------- 63–66 · Settings, in scroll steps ----------
            composeRule.onNodeWithTag("tab_settings").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("settings_scan_result") }
            screenshot(context, "63-settings-documents")
            swipeUp(device)
            screenshot(context, "64-settings-scroll")
            // v0.1.20: Settings has NO Gemini-key section any more —
            // the AI service switch is the only AI control. The key
            // field sat directly above the switch, so once the switch
            // is scrolled into view the field would be composed too
            // if it still existed.
            scrollUntilTag("ai_service_switch", device, 30_000)
            try {
                composeRule.onNodeWithTag("ai_service_switch").performScrollTo()
            } catch (e: Throwable) { /* already in view */ }
            assertFalse(
                "gemini_key_field must not exist in Settings (removed in v0.1.20)",
                tagExists("gemini_key_field")
            )
            screenshot(context, "65-settings-ai-service")
            swipeUp(device)
            screenshot(context, "66-settings-ai-folder")

            // Pad from Settings if the sign flow did not show it
            // (place-signature was captured instead).
            if (!padCaptured) {
                repeat(5) { swipeDown(device) }
                try {
                    scrollUntilTag("draw_signature_button", device, 30_000)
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

            // ---------- 71 · Scan lands in the LIBRARY ----------
            // v0.1.26: the scanner's pages go straight into the
            // pipeline via AppViewModel.ingestScannedPages and are
            // filed automatically when readable ("Scan saved — named
            // and filed in the library") — the GMS scanner round-trip
            // itself is not emulator-provable, so the walk calls the
            // same entry the hoisted Scan button uses and proves the
            // ACCEPTED (library) count grows.
            composeRule.onNodeWithTag("tab_documents").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("search_field") }
            val acceptedBefore = acceptedIds().size
            scenario.onActivity { activity ->
                val vm = ViewModelProvider(activity)[AppViewModel::class.java]
                vm.ingestScannedPages(listOf(Uri.fromFile(scanFile)))
            }
            try {
                composeRule.waitUntil(timeoutMillis = 60_000) { acceptedIds().size > acceptedBefore }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("INVENTORY")
                throw AssertionError("scanned page never landed in the library", e)
            }
            screenshot(context, "71-scan-in-library")

            // ---------- 72 · Doc view filters (Original / Grayscale / B&W) ----------
            composeRule.onNodeWithTag("search_field").performClick()
            composeRule.onNodeWithTag("search_field").performTextInput("Acme")
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("explorer_item_$acceptedId") }
            composeRule.onNodeWithTag("explorer_item_$acceptedId").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) { tagExists("filter_bw") }
            screenshot(context, "72-doc-view-filters")
            composeRule.onNodeWithTag("filter_bw").performClick()
            Thread.sleep(3_000)
            screenshot(context, "72b-doc-view-filter-bw")
            // Restore the original so other classes see the untouched doc.
            composeRule.onNodeWithTag("filter_original").performClick()
            Thread.sleep(1_000)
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
     * shared Documents screen with synthetic createdAt values, so the target can
     * sit ABOVE the landing point as well as below it, and the old
     * one-direction loop walked straight past it (run 52693249907:
     * unreadable_name_10 never composed in 90 s while its neighbours
     * sat in the final tree dump). Phase 1 walks down with gentle
     * swipes (more steps = less fling overshoot); halfway through the
     * budget phase 2 walks back up.
     */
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
        // children of a ListItem (unreadable_name_*, the Settings AI
        // switch, …) exist ONLY here — the merged-tree check timed
        // out on such a tag in run 52691423344 (the WireframeScreens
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
                tagExists("onboarding_skip") || textExists("Documents")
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
