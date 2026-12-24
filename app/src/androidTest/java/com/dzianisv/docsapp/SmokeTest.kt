package com.dzianisv.docsapp

import android.app.UiAutomation
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * End-to-end smoke test (app-builder skill section 4): launch the app,
 * run the sample receipt through the real OCR -> extractor -> naming
 * pipeline, accept it, and prove it lands in the Explorer with the
 * output file on disk. Screenshots are saved at every step.
 */
class SmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun sampleReceiptEndToEnd() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        screenshot(context, "01-launch")

        // Generate the sample receipt through the real pipeline.
        composeRule.onNodeWithText("Try sample receipt").assertIsDisplayed().performClick()

        // The proposed inbox name must start with Receipt_ (OCR of COSTCO receipt).
        composeRule.waitUntil(timeoutMillis = 60_000) {
            composeRule.onAllNodesWithText("Receipt_", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "02-inbox-proposal")
        composeRule.onAllNodesWithText("Receipt_", substring = true)[0].assertIsDisplayed()

        // Accept it into the library.
        composeRule.onNodeWithContentDescription("Accept").performClick()

        // It must show up in the Explorer.
        composeRule.onNodeWithText("Explorer").performClick()
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("Receipt_", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        screenshot(context, "03-explorer")
        composeRule.onAllNodesWithText("Receipt_", substring = true)[0].assertIsDisplayed()

        // And the output file must exist in the app library.
        val library = File(context.filesDir, "library")
        composeRule.waitUntil(timeoutMillis = 30_000) {
            library.listFiles()?.any { it.name.startsWith("Receipt_") } == true
        }
        val files = library.listFiles()?.map { it.name } ?: emptyList()
        assertTrue("expected a Receipt_ file in library, got $files", files.any { it.startsWith("Receipt_") })
        screenshot(context, "04-done")
    }

    private fun screenshot(context: Context, name: String) {
        try {
            val dir = File(context.getExternalFilesDir(null), "smoke-screenshots").apply { mkdirs() }
            val file = File(dir, "$name.png")
            val automation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val bitmap = automation.takeScreenshot()
            if (bitmap != null) {
                FileOutputStream(file).use { out -> bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                bitmap.recycle()
            }
        } catch (t: Throwable) {
            // Screenshots are evidence, never a reason to fail the test.
            System.err.println("screenshot $name failed: $t")
        }
    }
}
