package com.dzianisv.docsapp.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.dzianisv.docsapp.core.FilenameBuilder
import com.dzianisv.docsapp.core.GeminiClient
import com.dzianisv.docsapp.core.Ocr
import com.dzianisv.docsapp.core.RuleExtractor
import com.dzianisv.docsapp.core.SampleReceipt
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val db = Room.databaseBuilder(app, DocDatabase::class.java, "docs.db").build()
    val dao = db.dao()
    val settings = SettingsStore(app)

    val pending: StateFlow<List<DocEntity>> =
        dao.pending().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accepted: StateFlow<List<DocEntity>> =
        dao.accepted().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val geminiKey: StateFlow<String> =
        settings.geminiApiKey.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val folderUri: StateFlow<String?> =
        settings.libraryFolderUri.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private fun pendingDir(): File =
        File(getApplication<Application>().filesDir, "pending").apply { mkdirs() }

    fun libraryDir(): File =
        File(getApplication<Application>().filesDir, "library").apply { mkdirs() }

    /** Entry point for picked / shared / scanned files. */
    fun ingestUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                for (uri in uris) ingestOne(uri)
            } catch (e: Exception) {
                _message.value = "Import failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun ingestOne(source: Uri) {
        val ctx = getApplication<Application>()
        val mime = ctx.contentResolver.getType(source)
        val ext = when {
            mime == "application/pdf" -> "pdf"
            mime?.startsWith("image/") == true -> mime.substringAfter('/').replace("jpeg", "jpg")
            source.lastPathSegment?.endsWith(".pdf", true) == true -> "pdf"
            else -> "jpg"
        }
        val local = File(pendingDir(), "${UUID.randomUUID()}.$ext")
        withContext(Dispatchers.IO) {
            ctx.contentResolver.openInputStream(source)?.use { input ->
                local.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("Cannot read $source")
        }
        processLocalFile(local, ext)
    }

    /** Generates the sample receipt and runs the real pipeline on it. */
    fun ingestSampleReceipt() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val local = File(pendingDir(), "sample-${UUID.randomUUID()}.png")
                withContext(Dispatchers.IO) {
                    local.outputStream().use { SampleReceipt.bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                processLocalFile(local, "png")
            } catch (e: Exception) {
                _message.value = "Sample failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun processLocalFile(local: File, ext: String) {
        val ctx = getApplication<Application>()
        val ocrText = try {
            if (ext == "pdf") {
                val bmp = withContext(Dispatchers.IO) { Ocr.pdfFirstPage(local) }
                if (bmp != null) Ocr.fromBitmap(bmp) else ""
            } else {
                val first = Ocr.fromUri(ctx, Uri.fromFile(local))
                if (first.isNotBlank()) {
                    first
                } else {
                    // Retry once at 2x scale — small or low-contrast scans
                    // often read cleanly when enlarged.
                    val bmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(local.absolutePath) }
                    if (bmp != null) {
                        val scaled = Bitmap.createScaledBitmap(bmp, bmp.width * 2, bmp.height * 2, true)
                        Ocr.fromBitmap(scaled)
                    } else ""
                }
            }
        } catch (e: Exception) {
            ""
        }
        var extracted = RuleExtractor.extract(ocrText)
        val key = settings.geminiApiKey.first()
        if (key.isNotBlank() && ocrText.isNotBlank()) {
            GeminiClient.refine(key, ocrText)?.let { extracted = it }
        }
        val sha = withContext(Dispatchers.IO) { sha256(local) }
        val proposed = FilenameBuilder.build(
            category = extracted.category,
            isoDate = extracted.isoDate,
            issuer = extracted.issuer,
            amount = extracted.amount,
            desc = extracted.desc,
            ext = ext,
            seed = sha
        )
        dao.insert(
            DocEntity(
                filename = proposed,
                category = extracted.category,
                isoDate = extracted.isoDate,
                issuer = extracted.issuer,
                amount = extracted.amount,
                desc = extracted.desc,
                ocrText = ocrText,
                status = DocEntity.STATUS_PENDING,
                uriString = local.absolutePath,
                localPath = local.absolutePath,
                sha256 = sha,
                confidence = extracted.confidence
            )
        )
    }

    fun setCategory(doc: DocEntity, category: String) {
        viewModelScope.launch {
            val ext = doc.filename.substringAfterLast('.', "pdf")
            val renamed = FilenameBuilder.build(
                category, doc.isoDate, doc.issuer, doc.amount, doc.desc, ext, seed = doc.sha256
            )
            dao.update(doc.copy(category = category, filename = renamed))
        }
    }

    fun deletePending(doc: DocEntity) {
        viewModelScope.launch {
            doc.localPath?.let { withContext(Dispatchers.IO) { File(it).delete() } }
            dao.delete(doc.id)
        }
    }

    fun accept(doc: DocEntity) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val ctx = getApplication<Application>()
                val source = File(doc.localPath ?: doc.uriString)
                val ext = doc.filename.substringAfterLast('.', "pdf")
                val folder = settings.libraryFolderUri.first()
                val finalName: String
                val targetUriString: String
                if (folder != null) {
                    val tree = DocumentFile.fromTreeUri(ctx, Uri.parse(folder))
                    val dir = tree ?: throw IllegalStateException("Folder not available")
                    finalName = FilenameBuilder.build(
                        doc.category, doc.isoDate, doc.issuer, doc.amount, doc.desc, ext,
                        exists = { name -> dir.findFile(name) != null },
                        seed = doc.sha256
                    )
                    val target = dir.createFile(mimeForExt(ext), finalName)
                        ?: throw IllegalStateException("Cannot create file in chosen folder")
                    withContext(Dispatchers.IO) {
                        ctx.contentResolver.openOutputStream(target.uri)?.use { out ->
                            FileInputStream(source).use { it.copyTo(out) }
                        } ?: throw IllegalStateException("Cannot write to chosen folder")
                    }
                    targetUriString = target.uri.toString()
                } else {
                    val dir = libraryDir()
                    finalName = FilenameBuilder.build(
                        doc.category, doc.isoDate, doc.issuer, doc.amount, doc.desc, ext,
                        exists = { name -> File(dir, name).exists() },
                        seed = doc.sha256
                    )
                    val target = File(dir, finalName)
                    withContext(Dispatchers.IO) { source.copyTo(target, overwrite = true) }
                    targetUriString = target.absolutePath
                }
                withContext(Dispatchers.IO) { source.delete() }
                dao.update(
                    doc.copy(
                        filename = finalName,
                        status = DocEntity.STATUS_ACCEPTED,
                        uriString = targetUriString,
                        localPath = null
                    )
                )
                _message.value = "Saved as $finalName"
            } catch (e: Exception) {
                _message.value = "Accept failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveGeminiKey(value: String) {
        viewModelScope.launch { settings.setGeminiApiKey(value) }
    }

    fun saveFolder(uriString: String?) {
        viewModelScope.launch { settings.setLibraryFolderUri(uriString) }
    }

    fun clearMessage() { _message.value = null }

    private fun mimeForExt(ext: String): String = when (ext.lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "application/octet-stream"
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Collects document URIs from a share/view intent (skill: accept null / wildcard types). */
        fun collectUris(intent: Intent?): List<Uri> {
            if (intent == null) return emptyList()
            val uris = LinkedHashSet<Uri>()
            @Suppress("DEPRECATION")
            (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris += it }
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris += it }
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
            }
            intent.data?.let { uris += it }
            return uris.toList()
        }

        /** Decodes a downscaled thumbnail for an image file or a PDF first page. */
        fun loadThumbnail(doc: DocEntity, maxPx: Int = 400): Bitmap? {
            val path = doc.localPath ?: doc.uriString
            return try {
                if (path.endsWith(".pdf", true)) {
                    Ocr.pdfFirstPage(File(path), maxPx)
                } else if (File(path).exists()) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    BitmapFactory.decodeFile(path, opts)
                } else null
            } catch (e: Exception) {
                null
            }
        }
    }
}
