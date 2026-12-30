package com.dzianisv.docsapp

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * The upgrade path, exercised for the first time (v0.1.13): the
 * dedicated CI job (tool/upgrade-test.sh) installs a v0.1.6 build
 * signed with the stable key, seeds its index through the old app's
 * own UI (a camera photo and a PDF tapped in its grid; the PDF
 * accepted; a plain-text row written through the old app's DAO in the
 * exact shape the v0.1.9 pipeline produced, because no single old
 * build both discovers photos and txt), then installs THIS build over
 * it — a real in-place upgrade, same signature — and runs this test.
 *
 * Expected after the upgrade:
 *  - the photo row and the text row are GONE from the index (the
 *    v0.1.7 / v0.1.10 one-time purges fired on first launch);
 *  - the accepted PDF is still in the Documents library (nothing
 *    accepted is ever purged);
 *  - Settings shows both purge notes with their counts.
 *
 * The test SKIPS itself unless the job passes -e upgradeSeeded true,
 * so the regular fresh-install smoke suite is unaffected.
 */
class UpgradePurgeTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun upgradePurgesPhotosAndTextKeepsAccepted() {
        assumeTrue(
            "only runs in the upgrade CI job (tool/upgrade-test.sh)",
            InstrumentationRegistry.getArguments().getString("upgradeSeeded") == "true"
        )
        val context = ApplicationProvider.getApplicationContext<Context>()

        ActivityScenario.launch(MainActivity::class.java).use {
            // The old app finished onboarding long ago; the main UI
            // must be up directly.
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    composeRule.onAllNodesWithText("Documents").fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("UPGRADE")
                throw e
            }

            // Needs review on Documents: neither the photo nor the
            // text proposal survives (v0.1.21: there is no separate
            // review tab and no "empty" placeholder — the section is
            // simply absent, so the wait is for the Documents screen
            // itself, via its search field or the batch button).
            composeRule.onNodeWithTag("tab_documents").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("search_field").fetchSemanticsNodes().isNotEmpty() ||
                    composeRule.onAllNodesWithTag("accept_all").fetchSemanticsNodes().isNotEmpty()
            }
            // Give the purge (launched from the ViewModel init) time to
            // land if it has not already.
            Thread.sleep(3_000)
            assertTrue(
                "photo rows must be purged on upgrade",
                composeRule.onAllNodesWithText("PXL", substring = true)
                    .fetchSemanticsNodes().isEmpty()
            )
            assertTrue(
                "text rows must be purged on upgrade",
                composeRule.onAllNodesWithText("UpgradeNotes", substring = true)
                    .fetchSemanticsNodes().isEmpty()
            )
            screenshot(context, "30-upgrade-documents")

            // Documents library: the accepted PDF survived the upgrade
            // (already on Documents — no navigation).
            try {
                composeRule.waitUntil(timeoutMillis = 30_000) {
                    // The accepted row carries its BUILT name, not the
                    // device file name: the v0.1.6 pipeline proposed
                    // "Other_Undated.pdf" for the contract PDF and the
                    // driver accepted that row (its own dump in run
                    // 51710862698 proves the name).
                    composeRule.onAllNodesWithText("Other_Undated", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            } catch (e: Throwable) {
                composeRule.onRoot().printToLog("UPGRADE")
                throw AssertionError("accepted document lost in the upgrade", e)
            }
            screenshot(context, "31-upgrade-documents-library")

            // Settings: both purge notes are stated, with counts.
            composeRule.onNodeWithText("Settings").performClick()
            composeRule.waitUntil(timeoutMillis = 30_000) {
                composeRule.onAllNodesWithTag("settings_purge_note").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("settings_purge_note").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_text_purge_note").assertIsDisplayed()
            screenshot(context, "32-upgrade-settings")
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
