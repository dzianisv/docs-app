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
import com.dzianisv.docsapp.core.Discovery
import com.dzianisv.docsapp.core.FilenameBuilder
import com.dzianisv.docsapp.core.GeminiClient
import com.dzianisv.docsapp.core.Ocr
import com.dzianisv.docsapp.core.RuleExtractor
import com.dzianisv.docsapp.core.SampleReceipt
import com.dzianisv.docsapp.core.SignatureStore
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

/** One card in the home grid: a device document, or an indexed doc. */
data class GridItem(
    val key: String,
    val name: String,
    val uriString: String,
    val isPdf: Boolean,
    val label: String,
    val doc: DocEntity?,
    val found: Discovery.Found?
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val db = Room.databaseBuilder(app, DocDatabase::class.java, "docs.db").fallbackToDestructiveMigration(true).build()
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

    // ---------------- Home grid: documents already on the phone ----------------

    val onboardingDone: StateFlow<Boolean> =
        settings.onboardingDone.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setOnboardingDone(value: Boolean) {
        viewModelScope.launch { settings.setOnboardingDone(value) }
    }

    private val _deviceDocs = MutableStateFlow<List<Discovery.Found>>(emptyList())
    val deviceDocs: StateFlow<List<Discovery.Found>> = _deviceDocs

    /**
     * The home grid: documents found on the device that were never
     * processed ("New"), then inbox docs awaiting triage, then the
     * accepted library. One merged list so the phone's documents are
     * visible with zero import steps.
     */
    val gridItems: StateFlow<List<GridItem>> =
        combine(pending, accepted, _deviceDocs) { pendingDocs, acceptedDocs, found ->
            val items = mutableListOf<GridItem>()
            for (f in found) {
                items += GridItem(
                    key = "dev_${f.uri}",
                    name = f.name,
                    uriString = f.uri.toString(),
                    isPdf = f.isPdf,
                    label = "New",
                    doc = null,
                    found = f
                )
            }
            for (d in pendingDocs) {
                items += GridItem(
                    key = "doc_${d.id}",
                    name = d.filename,
                    uriString = d.uriString,
                    isPdf = d.filename.endsWith(".pdf", true),
                    label = d.category,
                    doc = d,
                    found = null
                )
            }
            for (d in acceptedDocs) {
                items += GridItem(
                    key = "doc_${d.id}",
                    name = d.filename,
                    uriString = d.uriString,
                    isPdf = d.filename.endsWith(".pdf", true),
                    label = if (d.signed) "Signed" else d.category,
                    doc = d,
                    found = null
                )
            }
            items
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var rescanning = false

    /**
     * Listing-only rescan: refreshes the device documents shown in the
     * grid (MediaStore + picked SAF folder). Never ingests anything —
     * processing starts when the user taps a grid item.
     */
    fun rescan(manual: Boolean = false) {
        viewModelScope.launch {
            if (rescanning) return@launch
            rescanning = true
            try {
                val ctx = getApplication<Application>()
                val media = withContext(Dispatchers.IO) { Discovery.findDocuments(ctx) }
                val folder = settings.libraryFolderUri.first()
                val saf = if (folder != null) {
                    withContext(Dispatchers.IO) { Discovery.scanFolder(ctx, folder) }
                } else {
                    emptyList()
                }
                val seen = settings.discoverySeen.first()
                val acceptedNames = withContext(Dispatchers.IO) { dao.acceptedFilenames().toSet() }
                val merged = (media + saf).distinctBy { it.uri.toString() }
                _deviceDocs.value = Discovery.listNew(merged, seen, acceptedNames)
                if (manual) {
                    _message.value = "${_deviceDocs.value.size} unprocessed document(s) on this phone — see the Home grid"
                }
            } catch (e: Exception) {
                if (manual) _message.value = "Rescan failed: ${e.message}"
            } finally {
                rescanning = false
            }
        }
    }

    /** Tapping a "New" grid item: mark it seen and run the rename pipeline on it. */
    fun ingestFound(found: Discovery.Found) {
        viewModelScope.launch { settings.addDiscoverySeen(listOf(found.uri.toString())) }
        ingestUris(listOf(found.uri))
    }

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
                android.util.Log.e("DocsAppPipeline", "sample failed", e)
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
        android.util.Log.i("DocsAppPipeline", "OCR ext=$ext len=${ocrText.length} text=${ocrText.take(200).replace("\n", " | ")}")
        var extracted = RuleExtractor.extract(ocrText)
        val key = settings.geminiApiKey.first()
        if (key.isNotBlank() && ocrText.isNotBlank()) {
            GeminiClient.refine(key, ocrText)?.let { extracted = it }
        }
        val sha = withContext(Dispatchers.IO) { sha256(local) }
        // Duplicate state (wireframe screen 11): the same file content is
        // already indexed — never insert a second copy, say what it is.
        val existing = dao.findBySha(sha)
        if (existing != null) {
            withContext(Dispatchers.IO) { local.delete() }
            _message.value = "Already in library as ${existing.filename} — duplicate skipped"
            return
        }
        val proposed = FilenameBuilder.build(
            category = extracted.category,
            isoDate = extracted.isoDate,
            issuer = extracted.issuer,
            amount = extracted.amount,
            desc = extracted.desc,
            ext = ext,
            seed = sha
        )
        android.util.Log.i("DocsAppPipeline", "proposed=$proposed category=${extracted.category} issuer=${extracted.issuer} amount=${extracted.amount} date=${extracted.isoDate}")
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

    /** "Could not read" state, Rescan action: run OCR + naming on the pending file again. */
    fun reprocess(doc: DocEntity) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val path = doc.localPath ?: return@launch
                val file = File(path)
                if (!file.exists()) return@launch
                dao.delete(doc.id)
                processLocalFile(file, file.extension.lowercase())
            } catch (e: Exception) {
                _message.value = "Rescan failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    /** "Could not read" state, Name manually action: park the doc under Other with an editable placeholder name. */
    fun nameManually(doc: DocEntity) {
        viewModelScope.launch {
            val ext = doc.filename.substringAfterLast('.', "pdf")
            val renamed = FilenameBuilder.build(
                "Other", doc.isoDate, doc.issuer, doc.amount, "Manual-name", ext, seed = doc.sha256
            )
            dao.update(doc.copy(category = "Other", filename = renamed, desc = "Manual-name"))
        }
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


    // ---------------- Signing ----------------

    fun signatureBitmap(): Bitmap? = SignatureStore.load(getApplication())

    fun saveSignature(bitmap: Bitmap) {
        SignatureStore.save(getApplication(), bitmap)
        _message.value = "Signature saved"
    }

    /** Page image used by the sign screen: the image itself, or the last PDF page. */
    suspend fun loadPageBitmap(doc: DocEntity): Bitmap? = withContext(Dispatchers.IO) {
        val path = doc.localPath ?: doc.uriString
        try {
            if (path.endsWith(".pdf", true)) {
                pdfPage(path, lastPage = true, maxWidth = 1400)
            } else if (File(path).exists()) {
                BitmapFactory.decodeFile(path)
            } else null
        } catch (e: Exception) { null }
    }

    private fun pdfPage(path: String, lastPage: Boolean, maxWidth: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        return try {
            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount == 0) return null
                    val index = if (lastPage) renderer.pageCount - 1 else 0
                    renderer.openPage(index).use { page ->
                        val scale = (maxWidth.toFloat() / page.width).coerceAtMost(1f)
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        } catch (e: Exception) { null }
    }

    private fun stamp(base: Bitmap, signature: Bitmap, cxFrac: Float, cyFrac: Float, widthFrac: Float): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)
        val sigWidth = (out.width * widthFrac).toInt().coerceAtLeast(10)
        val sigHeight = (sigWidth * signature.height.toFloat() / signature.width).toInt().coerceAtLeast(10)
        val scaled = Bitmap.createScaledBitmap(signature, sigWidth, sigHeight, true)
        var left = cxFrac * out.width - sigWidth / 2f
        var top = cyFrac * out.height - sigHeight / 2f
        left = left.coerceIn(0f, (out.width - sigWidth).toFloat().coerceAtLeast(0f))
        top = top.coerceIn(0f, (out.height - sigHeight).toFloat().coerceAtLeast(0f))
        canvas.drawBitmap(scaled, left, top, null)
        return out
    }

    /**
     * Creates a NEW signed copy of [doc] in the library; the original is
     * untouched. Placement is given as fractions of the page size
     * (signature center + width), matching the sign-screen preview.
     */
    fun signDocument(doc: DocEntity, cxFrac: Float, cyFrac: Float, widthFrac: Float) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val ctx = getApplication<Application>()
                val signature = SignatureStore.load(ctx)
                    ?: throw IllegalStateException("Draw a signature first")
                val ext = doc.filename.substringAfterLast('.', "pdf").lowercase()
                val sourcePath = doc.localPath ?: doc.uriString
                val stampedFile: File
                val outExt: String
                if (ext == "pdf") {
                    outExt = "pdf"
                    stampedFile = File(pendingDir(), "signed-${UUID.randomUUID()}.pdf")
                    withContext(Dispatchers.IO) { writeSignedPdf(File(sourcePath), signature, cxFrac, cyFrac, widthFrac, stampedFile) }
                } else {
                    outExt = ext
                    val base = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(sourcePath) }
                        ?: throw IllegalStateException("Cannot read document image")
                    val stamped = stamp(base, signature, cxFrac, cyFrac, widthFrac)
                    stampedFile = File(pendingDir(), "signed-${UUID.randomUUID()}.$ext")
                    withContext(Dispatchers.IO) {
                        stampedFile.outputStream().use { out ->
                            if (ext == "png") stamped.compress(Bitmap.CompressFormat.PNG, 100, out)
                            else stamped.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                    }
                }
                val desired = FilenameBuilder.signedName(doc.filename, seed = doc.sha256)
                val (finalName, targetUriString) = placeInLibrary(stampedFile, desired, outExt)
                val targetFile = File(targetUriString)
                val shaSource = if (targetFile.exists()) targetFile else stampedFile
                val sha = withContext(Dispatchers.IO) { sha256(shaSource) }
                withContext(Dispatchers.IO) { stampedFile.delete() }
                dao.insert(
                    doc.copy(
                        id = 0,
                        filename = finalName,
                        status = DocEntity.STATUS_ACCEPTED,
                        uriString = targetUriString,
                        localPath = null,
                        sha256 = sha,
                        signed = true,
                        createdAt = System.currentTimeMillis()
                    )
                )
                _message.value = "Signed copy saved as $finalName"
            } catch (e: Exception) {
                _message.value = "Signing failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private fun writeSignedPdf(source: File, signature: Bitmap, cxFrac: Float, cyFrac: Float, widthFrac: Float, out: File) {
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            android.os.ParcelFileDescriptor.open(source, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val w = (page.width * 1.5f).toInt().coerceAtLeast(1)
                            val h = (page.height * 1.5f).toInt().coerceAtLeast(1)
                            var bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            if (i == renderer.pageCount - 1) {
                                bitmap = stamp(bitmap, signature, cxFrac, cyFrac, widthFrac)
                            }
                            val info = android.graphics.pdf.PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, i).create()
                            val pdfPage = pdf.startPage(info)
                            pdfPage.canvas.drawBitmap(bitmap, 0f, 0f, null)
                            pdf.finishPage(pdfPage)
                        }
                    }
                }
            }
            out.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    /** Copies [source] into the SAF folder (if chosen) or the app library under [desiredName], resolving collisions with a hash suffix. Returns (finalName, uriString). */
    private suspend fun placeInLibrary(source: File, desiredName: String, ext: String): Pair<String, String> {
        val ctx = getApplication<Application>()
        val folder = settings.libraryFolderUri.first()
        fun uniqueName(exists: (String) -> Boolean): String {
            if (!exists(desiredName)) return desiredName
            var counter = 0
            while (true) {
                val hash = FilenameBuilder.sha256Hex(desiredName + counter).substring(0, 4)
                val dot = desiredName.lastIndexOf('.')
                val candidate = desiredName.substring(0, dot) + "_" + hash + "." + desiredName.substring(dot + 1)
                if (!exists(candidate)) return candidate
                counter++
            }
        }
        if (folder != null) {
            val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(folder))
                ?: throw IllegalStateException("Folder not available")
            val name = uniqueName { dir.findFile(it) != null }
            val target = dir.createFile(mimeForExt(ext), name)
                ?: throw IllegalStateException("Cannot create file in chosen folder")
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openOutputStream(target.uri)?.use { outStream ->
                    FileInputStream(source).use { it.copyTo(outStream) }
                } ?: throw IllegalStateException("Cannot write to chosen folder")
            }
            return name to target.uri.toString()
        }
        val dir = libraryDir()
        val name = uniqueName { File(dir, it).exists() }
        val target = File(dir, name)
        withContext(Dispatchers.IO) { source.copyTo(target, overwrite = true) }
        return name to target.absolutePath
    }


    // ---------------- Discovery ----------------

    val discoveryDone: StateFlow<Boolean> =
        settings.discoveryDone.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Finds existing documents via MediaStore and feeds new ones into the inbox pipeline. */
    fun discoverNew() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val ctx = getApplication<Application>()
                val found = withContext(Dispatchers.IO) { com.dzianisv.docsapp.core.Discovery.findDocuments(ctx) }
                val seen = settings.discoverySeen.first()
                val fresh = found.filter { it.uri.toString() !in seen }.take(30)
                settings.addDiscoverySeen(found.map { it.uri.toString() })
                if (fresh.isEmpty()) {
                    _message.value = "No new documents found on this phone"
                } else {
                    _message.value = "Found ${fresh.size} document(s) — processing"
                    for (item in fresh) {
                        try { ingestOne(item.uri) } catch (e: Exception) { /* skip unreadable */ }
                    }
                }
            } catch (e: Exception) {
                _message.value = "Discovery failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    // ---------------- Delete (Explorer) ----------------

    /** Removes the doc from the index AND deletes the library copy. */
    fun deleteAccepted(doc: DocEntity) {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                withContext(Dispatchers.IO) {
                    if (doc.uriString.startsWith("content://")) {
                        try { ctx.contentResolver.delete(Uri.parse(doc.uriString), null, null) } catch (e: Exception) { /* already gone */ }
                    } else {
                        File(doc.uriString).delete()
                    }
                }
                dao.delete(doc.id)
                _message.value = "Deleted ${doc.filename}"
            } catch (e: Exception) {
                _message.value = "Delete failed: ${e.message}"
            }
        }
    }

    // ---------------- Signature from gallery ----------------

    /** Imports a signature image/photo: near-white becomes transparent, then it is stored like a drawn signature. */
    fun saveSignatureFromGallery(uri: Uri) {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val bitmap = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                } ?: throw IllegalStateException("Cannot read image")
                val processed = withContext(Dispatchers.IO) { makeTransparent(bitmap) }
                SignatureStore.save(ctx, processed)
                _message.value = "Signature saved from image"
            } catch (e: Exception) {
                _message.value = "Signature import failed: ${e.message}"
            }
        }
    }

    private fun makeTransparent(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = android.graphics.Color.red(px)
            val g = android.graphics.Color.green(px)
            val b = android.graphics.Color.blue(px)
            val lum = (r + g + b) / 3
            pixels[i] = if (lum > 245) {
                android.graphics.Color.TRANSPARENT
            } else {
                val alpha = ((255 - lum) * 3 / 2).coerceIn(0, 255)
                android.graphics.Color.argb(alpha, r, g, b)
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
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

        private val thumbCache = android.util.LruCache<String, Bitmap>(48)

        /**
         * Thumbnail for any grid item: content:// URIs (MediaStore / SAF)
         * and local files, images and PDF first pages. Cached — the grid
         * never re-renders a page while scrolling.
         */
        fun loadAnyThumbnail(context: android.content.Context, uriString: String, isPdf: Boolean): Bitmap? {
            thumbCache.get(uriString)?.let { return it }
            val bmp = try {
                if (uriString.startsWith("content://")) {
                    val uri = Uri.parse(uriString)
                    if (isPdf) {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                                if (renderer.pageCount == 0) {
                                    null
                                } else {
                                    renderer.openPage(0).use { page ->
                                        val scale = (360f / page.width).coerceAtMost(1f)
                                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        bitmap.eraseColor(android.graphics.Color.WHITE)
                                        page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        bitmap
                                    }
                                }
                            }
                        }
                    } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                        context.contentResolver.loadThumbnail(uri, android.util.Size(360, 360), null)
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                            BitmapFactory.decodeStream(input, null, opts)
                        }
                    }
                } else {
                    val file = File(uriString)
                    if (isPdf || uriString.endsWith(".pdf", true)) {
                        Ocr.pdfFirstPage(file, 360)
                    } else if (file.exists()) {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeFile(uriString, opts)
                    } else {
                        null
                    }
                }
            } catch (e: Exception) {
                null
            }
            if (bmp != null) thumbCache.put(uriString, bmp)
            return bmp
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
