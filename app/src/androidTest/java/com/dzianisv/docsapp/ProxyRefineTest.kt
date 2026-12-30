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
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dzianisv.docsapp.ui.MainActivity
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * v0.1.16 — the LLM proxy path (app-builder §13), proven against a
 * local stub, never the live proxy:
 *
 *  Phase 1 (stub healthy): a shared receipt is refined THROUGH the
 *  proxy — the filed document carries the stub's issuer "StubCorp",
 *  which the on-device rule extractor could never produce from this
 *  receipt's text.
 *
 *  Phase 2 (stub answers 403 key_dead — the server-side Gemini key
 *  revoked): another shared receipt is still processed (rules
 *  fallback, document filed), and Home shows the non-blocking
 *  "AI naming is unavailable — update DocsApp" prompt on Documents.
 *
 * The proxy URL reaches the app through the launch-intent extra
 * (MainActivity.EXTRA_PROXY_BASE_URL) → the Settings plumbing.
 */
class ProxyRefineTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    /** Minimal HTTP stub for the proxy contract. */
    private class StubProxy {
        @Volatile var keyDead = false
        val hits = java.util.concurrent.atomic.AtomicInteger(0)
        @Volatile private var running = true
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl: String = "http://127.0.0.1:${server.localPort}"

        init {
            thread(start = true, isDaemon = true) {
                while (running) {
                    try {
                        handle(server.accept())
                    } catch (e: Exception) {
                        if (!running) break
                    }
                }
            }
        }

        private fun handle(socket: Socket) {
            try {
                hits.incrementAndGet()
                socket.soTimeout = 10_000
                val input = socket.getInputStream()
                val headerBuf = StringBuilder()
                var prev3 = ""
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    headerBuf.append(b.toChar())
                    prev3 = (prev3 + b.toChar()).takeLast(4)
                    if (prev3 == "\r\n\r\n") break
                }
                val headers = headerBuf.toString()
                val length = Regex("Content-Length: (\\d+)", RegexOption.IGNORE_CASE)
                    .find(headers)?.groupValues?.get(1)?.toInt() ?: 0
                if (length > 0) input.readNBytes(length)
                val (code, body) = if (keyDead) {
                    403 to """{"error":"key_dead"}"""
                } else {
                    200 to """{"category":"Invoice","date":"2026-12-01","issuer":"StubCorp","amount":"99.00","desc":"Consulting","confidence":0.95}"""
                }
                val out = socket.getOutputStream()
                out.write(
                    ("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n" +
                        body).toByteArray()
                )
                out.flush()
            } catch (e: Exception) {
                System.err.println("stub proxy handle failed: $e")
            } finally {
                try { socket.close() } catch (e: Exception) { /* already closed */ }
            }
        }

        fun close() {
            running = false
            try { server.close() } catch (e: Exception) { /* already closed */ }
        }
    }

    @Test
    fun proxyRefinesAndRevocationShowsUpdatePrompt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.READ_MEDIA_IMAGES
        )
        val stub = StubProxy()
        try {
            // ---------- Phase 1: healthy stub refines via the proxy ----------
            // NOTE: both receipts are drawn DIFFERENTLY from
            // AutoPipelineTest's ReceiptScan.png and from each other —
            // identical bytes mean an identical SHA, and the pipeline
            // (correctly) drops the second copy as a duplicate before
            // any proposal is created (run 52684610001: the stub was
            // hit, the refinement succeeded, and the doc was then
            // dropped as a duplicate of AutoPipelineTest's receipt).
            val receiptA = seedReceiptPng(
                context, "ProxyReceiptA.png",
                listOf("STUB MART", "RECEIPT", "SOUP 5.25", "TOTAL \$5.25", "THANK YOU")
            )
            launchWithShare(context, receiptA, stub.baseUrl).use {
                dismissOnboardingIfShown()
                composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Documents") }
                // Data-level proof first (visibility-independent): the
                // index holds a filed document whose name came from
                // the stub (v0.1.26: processing files it automatically).
                // The Documents LazyColumn only composes the visible window
                // and other suite classes leave pending docs behind, so
                // a plain text wait can miss an item below the fold —
                // the failure mode of the first version of this test.
                val refined = awaitFiledDoc(context) {
                    it.filename.contains("StubCorp")
                }
                assertTrue(
                    "stub proxy was never called (hits=${stub.hits.get()})",
                    stub.hits.get() >= 1
                )
                assertTrue("proxy-refined document missing from the index", refined != null)
                composeRule.onNodeWithTag("tab_documents").performClick()
                swipeSearch("StubCorp", 60_000)
                screenshot(context, "50-proxy-refined-filed")
            }

            // ---------- Phase 2: key revoked server-side ----------
            stub.keyDead = true
            val receiptB = seedReceiptPng(
                context, "ProxyReceiptB.png",
                listOf("CORNER STORE", "RECEIPT", "MILK 9.99", "BREAD 1.25", "TOTAL \$11.24", "OPEN LATE")
            )
            launchWithShare(context, receiptB, stub.baseUrl).use {
                dismissOnboardingIfShown()
                composeRule.waitUntil(timeoutMillis = 30_000) { textExists("Documents") }
                // The doc is still processed on rules (it is named
                // from the OCR text, not by the dead proxy)…
                val fallback = awaitFiledDoc(context) {
                    it.ocrText.contains("CORNER STORE", ignoreCase = true) &&
                        it.ocrText.contains("11.24") &&
                        !it.filename.contains("StubCorp")
                }
                assertTrue("rules-fallback document missing after key death", fallback != null)
                composeRule.onNodeWithTag("tab_documents").performClick()
                swipeSearch("Corner-Store", 60_000)
                // …and Documents carries the update prompt (it sits at
                // the top of the same tab — no navigation, but the
                // swipe search above may have scrolled past it: the
                // prompt is a LazyColumn item now, so scroll back).
                swipeSearch("AI naming is unavailable", 60_000)
                try {
                    composeRule.waitUntil(timeoutMillis = 60_000) { tagExists("ai_update_prompt") }
                } catch (e: Throwable) {
                    composeRule.onRoot().printToLog("PROXY")
                    throw AssertionError("update prompt never appeared after key death", e)
                }
                assertTrue(
                    "prompt must name the state",
                    composeRule.onAllNodesWithText("AI naming is unavailable", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                )
                screenshot(context, "51-proxy-key-dead-update-prompt")
            }
        } finally {
            stub.close()
        }
    }

    /** Poll the index (Room, target context — the AuditFixesTest
     *  pattern) until a filed (accepted) doc matches, or the deadline
     *  passes. Since v0.1.26 processed docs are filed automatically —
     *  nothing readable ever sits in pending. */
    private fun awaitFiledDoc(
        context: Context,
        timeoutMillis: Long = 120_000,
        match: (com.dzianisv.docsapp.data.DocEntity) -> Boolean
    ): com.dzianisv.docsapp.data.DocEntity? {
        val db = androidx.room.Room.databaseBuilder(
            context, com.dzianisv.docsapp.data.DocDatabase::class.java, "docs.db"
        ).addMigrations(com.dzianisv.docsapp.data.DocDatabase.MIGRATION_2_3)
            .fallbackToDestructiveMigration(true).build()
        try {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (System.currentTimeMillis() < deadline) {
                val filed = kotlinx.coroutines.runBlocking {
                    db.dao().accepted().first()
                }
                filed.firstOrNull(match)?.let { return it }
                Thread.sleep(2_000)
            }
            return null
        } finally {
            db.close()
        }
    }

    /** Scroll-search the current list for a text, AutoPipelineTest
     *  style: OS-level swipes, back to the top each cycle. */
    private fun swipeSearch(text: String, timeoutMillis: Long) {
        val device = androidx.test.uiautomator.UiDevice.getInstance(
            InstrumentationRegistry.getInstrumentation()
        )
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            repeat(4) {
                device.swipe(
                    device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(),
                    device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(), 12
                )
            }
            var steps = 0
            while (System.currentTimeMillis() < deadline && steps < 10) {
                if (textExists(text)) return
                device.swipe(
                    device.displayWidth / 2, (device.displayHeight * 0.75f).toInt(),
                    device.displayWidth / 2, (device.displayHeight * 0.3f).toInt(), 12
                )
                Thread.sleep(400)
                steps++
            }
        }
        composeRule.onRoot().printToLog("PROXY")
        throw AssertionError("text '$text' not found in list after scrolling")
    }

    private fun launchWithShare(context: Context, uri: Uri, proxyUrl: String): ActivityScenario<MainActivity> {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(MainActivity.EXTRA_PROXY_BASE_URL, proxyUrl)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setClassName(context.packageName, "com.dzianisv.docsapp.ui.MainActivity")
        }
        return ActivityScenario.launch(share)
    }

    private fun seedReceiptPng(context: Context, name: String, lines: List<String>): Uri {
        val bitmap = Bitmap.createBitmap(1000, 1150, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK; textSize = 46f }
        lines.forEachIndexed { i, line -> canvas.drawText(line, 80f, 170f + i * 115f, paint) }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/DocsAppSeed/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw AssertionError("MediaStore insert failed for $name")
        context.contentResolver.openOutputStream(uri)?.use { out: OutputStream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: throw AssertionError("MediaStore openOutputStream failed for $name")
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
