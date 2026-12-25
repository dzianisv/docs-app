package com.dzianisv.docsapp

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Upgrade-job seed (v0.1.12): this file is copied into the v0.1.6
 * worktree by tool/upgrade-test.sh and run there, against the OLD
 * app. It seeds the device + the old app's index with the three
 * classes of content the upgrade purges / preserves act on:
 *
 *  - PXL_upgrade.jpg in DCIM/Camera and UpgradeContract.pdf (a blank
 *    page, so the old pipeline names it from its file name) in
 *    Download — the CI driver then taps both in the OLD app's grid,
 *    so they enter the index through the old app's real UI flows
 *    (photo -> pending, PDF -> pending -> accepted).
 *  - UpgradeNotes.txt in Documents — media only.
 *  - One plain-text PENDING row written through the old app's own
 *    DAO, in the exact shape the v0.1.9 pipeline wrote for a
 *    discovered .txt (pending copy under files/pending/<uuid>.txt,
 *    filename-derived proposal, confidence 0.3). No single old build
 *    both discovers photos (<= v0.1.6) and discovers txt
 *    (>= v0.1.7), so the txt row cannot be produced by one old
 *    build's UI; this row is byte-for-byte the row shape the newer
 *    pipeline produced, and after the 2->3 migration it carries
 *    source='legacy', which the text purge removes.
 */
@RunWith(AndroidJUnit4::class)
class UpgradeSeedTest {

    @Test
    fun seedDeviceAndIndex() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        seedPhoto(context)
        seedPdf(context)
        seedTxtMedia(context)
        seedTxtIndexRow(context)
    }

    private fun seedPhoto(context: Context) {
        val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(135, 180, 230))
        val ground = Paint().apply { color = Color.rgb(90, 140, 70) }
        canvas.drawRect(0f, 520f, 1200f, 800f, ground)
        val sun = Paint().apply { color = Color.rgb(250, 215, 90) }
        canvas.drawCircle(950f, 160f, 70f, sun)
        insertMedia(
            context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "DCIM/Camera/", "PXL_upgrade.jpg", "image/jpeg"
        ) { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
    }

    private fun seedPdf(context: Context) {
        val pdf = PdfDocument()
        // Blank page on purpose: OCR finds no text, so the old app
        // names the proposal from the file name and the accepted name
        // keeps "UpgradeContract" verbatim.
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
        page.canvas.drawColor(Color.WHITE)
        pdf.finishPage(page)
        insertMedia(
            context, MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            "Download/", "UpgradeContract.pdf", "application/pdf"
        ) { out -> pdf.writeTo(out) }
        pdf.close()
    }

    private fun seedTxtMedia(context: Context) {
        val text = "UPGRADE NOTES\nSeeded for the upgrade test.\n"
        insertMedia(
            context, MediaStore.Files.getContentUri("external"),
            "Documents/", "UpgradeNotes.txt", "text/plain"
        ) { out -> out.write(text.toByteArray(Charsets.UTF_8)) }
    }

    private fun seedTxtIndexRow(context: Context) {
        val pendingDir = File(context.filesDir, "pending").apply { mkdirs() }
        val copy = File(pendingDir, "${UUID.randomUUID()}.txt")
        FileOutputStream(copy).use { it.write("UPGRADE NOTES\n".toByteArray(Charsets.UTF_8)) }
        val db = Room.databaseBuilder(context, DocDatabase::class.java, "docs.db")
            .fallbackToDestructiveMigration(true).build()
        runBlocking {
            db.dao().insert(
                DocEntity(
                    filename = "Other_Undated_UpgradeNotes.txt",
                    category = "Other",
                    isoDate = null,
                    issuer = null,
                    amount = null,
                    desc = "UpgradeNotes",
                    ocrText = "",
                    status = DocEntity.STATUS_PENDING,
                    uriString = copy.absolutePath,
                    localPath = copy.absolutePath,
                    sha256 = "upgrade-seed-txt-0001",
                    confidence = 0.3
                )
            )
        }
        db.close()
    }

    private fun insertMedia(
        context: Context,
        collection: Uri,
        relativePath: String,
        name: String,
        mime: String,
        write: (OutputStream) -> Unit
    ) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(collection, values)
            ?: throw AssertionError("MediaStore insert failed for $name")
        context.contentResolver.openOutputStream(uri)?.use(write)
            ?: throw AssertionError("MediaStore openOutputStream failed for $name")
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
    }
}
