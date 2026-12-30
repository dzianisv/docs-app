package com.dzianisv.docsapp

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * v0.1.16 — Den's real proposal was
 * "ID_Undated_Meimihhckhmhehtp_000-MAMH9CTMEAHKAJD.pdf" (25%): OCR
 * garbage tokens slugged straight into the name. This test shares an
 * image whose "text" is random character strings and asserts the
 * proposal that lands in the index is the clean fallback: no gibberish
 * token, no slug token longer than the 16-char cap.
 */
class GibberishNameTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun gibberishOcrYieldsCleanFallbackName() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )
        val uri = seedGibberishPng(context)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setClassName(context.packageName, "com.dzianisv.docsapp.ui.MainActivity")
        }
        ActivityScenario.launch<MainActivity>(share).use {
            dismissOnboardingIfShown()

            // Find OUR document in the index by its OCR text (other
            // suite classes may leave their own docs behind). Since
            // v0.1.26 the pipeline files it automatically — it lands
            // in the accepted index, never in a review queue.
            val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
                .addMigrations(DocDatabase.MIGRATION_2_3)
                .fallbackToDestructiveMigration(true).build()
            var ours: DocEntity? = null
            val deadline = System.currentTimeMillis() + 120_000
            while (System.currentTimeMillis() < deadline && ours == null) {
                val accepted = runBlocking { db.dao().accepted().first() }
                ours = accepted.firstOrNull {
                    it.ocrText.contains("Meimihhckhmhehtp", ignoreCase = true) ||
                        it.ocrText.contains("MAMH9CTMEAHKAJD", ignoreCase = true) ||
                        it.ocrText.contains("qwertz", ignoreCase = true)
                }
                if (ours == null) Thread.sleep(2_000)
            }
            db.close()
            if (ours == null) {
                composeRule.onRoot().printToLog("GIBBERISH")
                fail("gibberish document was never processed into the index")
            }
            val name = ours!!.filename
            assertFalse("gibberish issuer token in name: $name",
                name.contains("Meimihhckhmhehtp", ignoreCase = true))
            assertFalse("gibberish hash token in name: $name",
                name.contains("MAMH9CTMEAHKAJD", ignoreCase = true))
            assertFalse("gibberish token in name: $name",
                name.contains("xkcdqwzxjkl", ignoreCase = true))
            assertFalse("keyboard-mash token in name: $name",
                name.contains("Asdfgh", ignoreCase = true))
            assertFalse("keyboard-mash token in name: $name",
                name.contains("Zzqqx", ignoreCase = true))
            val tokens = name.substringBeforeLast('.').split("_", "-")
            assertTrue(
                "every slug token ≤ 16 chars in $name: $tokens",
                tokens.all { it.length <= 16 }
            )

            // The Documents library shows the clean name — screenshot
            // it for the release page.
            composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Documents") }
            composeRule.onNodeWithTag("tab_documents").performClick()
            composeRule.waitUntil(timeoutMillis = 60_000) {
                textExists(name.substringBeforeLast('.').take(24))
            }
            screenshot(context, "52-gibberish-fallback-name")
        }
    }

    private fun seedGibberishPng(context: Context): Uri {
        val bitmap = Bitmap.createBitmap(1000, 1100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 46f }
        val lines = listOf(
            "Meimihhckhmhehtp",
            "000 MAMH9CTMEAHKAJD",
            "xkcdqwzxjkl qwertz",
            "asdfgh hjklpo zzqqx"
        )
        lines.forEachIndexed { i, line -> canvas.drawText(line, 60f, 180f + i * 130f, paint) }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "GibberishScan.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/DocsAppSeed/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw AssertionError("MediaStore insert failed for GibberishScan.png")
        context.contentResolver.openOutputStream(uri)?.use { out: OutputStream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: throw AssertionError("MediaStore openOutputStream failed")
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        return uri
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
            composeRule.waitUntil(timeoutMillis = 15_000) { textExists("Documents") }
        }
    }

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
