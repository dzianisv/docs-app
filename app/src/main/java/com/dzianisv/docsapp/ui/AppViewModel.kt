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
import com.dzianisv.docsapp.core.OfficeText
import com.dzianisv.docsapp.core.RuleExtractor
import com.dzianisv.docsapp.core.SampleReceipt
import com.dzianisv.docsapp.core.SignatureStore
import com.dzianisv.docsapp.data.DocDatabase
import com.dzianisv.docsapp.data.DocEntity
import com.dzianisv.docsapp.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val db = Room.databaseBuilder(app, DocDatabase::class.java, "docs.db")
        .addMigrations(DocDatabase.MIGRATION_2_3)
        .fallbackToDestructiveMigration(true).build()
    val dao = db.dao()
    val settings = SettingsStore(app)

    val pending: StateFlow<List<DocEntity>> =
        dao.pending().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accepted: StateFlow<List<DocEntity>> =
        dao.accepted().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The whole index: inbox proposals + library. Explorer searches this. */
    val indexed: StateFlow<List<DocEntity>> =
        combine(pending, accepted) { p, a -> p + a }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---------------- Background processing (v0.1.14) ----------------

    /** Live progress of the auto-processing queue, shown on Home + Settings. */
    data class ProcessingState(
        val active: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val currentName: String? = null
    )

    private val _processing = MutableStateFlow(ProcessingState())
    val processing: StateFlow<ProcessingState> = _processing

    /**
     * Discovered files whose processing FAILED (uri -> error). They stay
     * on the grid badged "Could not read" and are counted in Settings —
     * silent non-processing was the v0.1.13 defect Den reported.
     */
    private val _failedFound = MutableStateFlow<Map<String, String>>(emptyMap())
    val failedFound: StateFlow<Map<String, String>> = _failedFound

    private val processQueue = ArrayDeque<Discovery.Found>()
    private var processJob: Job? = null
    private var queueDone = 0
    private var queueTotal = 0
    /** URIs already attempted since this process started (failed ones retry on next launch / manual rescan, not on every resume). */
    private val attemptedFound = mutableSetOf<String>()

    private fun enqueueProcessing(items: List<Discovery.Found>, force: Boolean) {
        val fresh = items.filter { f ->
            val key = f.uri.toString()
            (force || key !in attemptedFound) && processQueue.none { it.uri.toString() == key }
        }
        if (fresh.isEmpty()) return
        processQueue.addAll(fresh)
        if (processJob?.isActive == true) {
            queueTotal += fresh.size
            _processing.value = _processing.value.copy(total = queueTotal)
            return
        }
        queueDone = 0
        queueTotal = processQueue.size
        processJob = viewModelScope.launch { runProcessQueue() }
    }

    private suspend fun runProcessQueue() {
        _busy.value = true
        try {
            while (processQueue.isNotEmpty()) {
                val item = processQueue.removeFirst()
                val key = item.uri.toString()
                attemptedFound += key
                _processing.value = ProcessingState(true, queueDone, queueTotal, item.name)
                try {
                    val source =
                        if (item.origin == "saf") DocEntity.SOURCE_SAF else DocEntity.SOURCE_DISCOVERED
                    ingestOne(item.uri, source, item.name)
                    settings.addDiscoverySeen(listOf(key))
                    if (_failedFound.value.containsKey(key)) {
                        _failedFound.value = _failedFound.value - key
                    }
                    _deviceDocs.value = _deviceDocs.value.filterNot { it.uri.toString() == key }
                } catch (e: Exception) {
                    // Visible failure, never silent: the item stays on
                    // the grid badged "Could not read" (tap = retry) and
                    // is counted in the Settings pipeline line.
                    _failedFound.value = _failedFound.value + (key to (e.message ?: "unreadable"))
                }
                queueDone++
                _processing.value = ProcessingState(true, queueDone, queueTotal, null)
            }
        } finally {
            _processing.value = ProcessingState(false, queueDone, queueTotal, null)
            _busy.value = false
        }
    }
    val folderUri: StateFlow<String?> =
        settings.libraryFolderUri.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** v0.1.16: the built-in AI proxy reported its key dead — Home shows
     *  the "AI naming is unavailable — update DocsApp" prompt. */
    val proxyKeyDead: StateFlow<Boolean> =
        settings.proxyKeyDead.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** v0.1.16: built-in AI service toggle (Settings). */
    val aiServiceEnabled: StateFlow<Boolean> =
        settings.aiServiceEnabled.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setAiServiceEnabled(value: Boolean) {
        viewModelScope.launch { settings.setAiServiceEnabled(value) }
    }

    @Volatile
    private var proxyBaseUrlOverride: String? = null

    /** Test/staging hook: point the AI proxy at another base URL. The
     *  in-memory override applies synchronously (a launch intent can
     *  set it before the first ingest runs); the value is also
     *  persisted to Settings. */
    fun setProxyBaseUrl(value: String) {
        proxyBaseUrlOverride = value
        viewModelScope.launch { settings.setProxyBaseUrl(value) }
    }

    /** Documents found by the most recent scan (-1 = never scanned). Shown in Settings. */
    val lastScanCount: StateFlow<Int> =
        settings.lastScanCount.stateIn(viewModelScope, SharingStarted.Eagerly, -1)

    /** Photos the one-time v0.1.7 upgrade purge removed from the index (0 = none). */
    val purgedPhotosCount: StateFlow<Int> =
        settings.purgedPhotosCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Plain text files the one-time v0.1.10 purge removed from the index (0 = none). */
    val purgedTextCount: StateFlow<Int> =
        settings.purgedTextCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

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
        combine(pending, accepted, _deviceDocs, _failedFound) { pendingDocs, acceptedDocs, found, failed ->
            val items = mutableListOf<GridItem>()
            for (f in found) {
                items += GridItem(
                    key = "dev_${f.uri}",
                    name = f.name,
                    uriString = f.uri.toString(),
                    isPdf = f.isPdf,
                    // A file that failed processing says so on its card
                    // (wireframe screen 11) instead of sitting as "New".
                    label = if (failed.containsKey(f.uri.toString())) "Could not read" else "New",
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
     * Rescan: refresh the device documents shown in the grid
     * (MediaStore + picked SAF folder), then AUTO-PROCESS every
     * unprocessed one in the background queue (v0.1.14). Until v0.1.13
     * this only listed: recognition started when the user tapped each
     * grid item one by one, so on a real phone the index stayed empty
     * and nothing was searchable — Den's report. A manual rescan also
     * retries files that failed earlier.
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
                // Settings shows the last scan result — documents only,
                // photos are never counted (they are never discovered).
                settings.setLastScanCount(merged.size)
                _deviceDocs.value = Discovery.listNew(merged, seen, acceptedNames)
                if (manual) {
                    _message.value = "${_deviceDocs.value.size} unprocessed document(s) on this phone — processing them now"
                }
                enqueueProcessing(_deviceDocs.value, force = manual)
            } catch (e: Exception) {
                if (manual) _message.value = "Rescan failed: ${e.message}"
            } finally {
                rescanning = false
            }
        }
    }

    /**
     * Long-press on an unprocessed grid item (v0.1.12): hide it from the
     * grid without ingesting it — the PRD gives the grid a delete
     * option; for a file that was never processed, "delete" means it
     * stops being listed (the file itself is never touched). It joins
     * the discovery-seen set, exactly like a tapped item.
     */
    fun hideFound(found: Discovery.Found) {
        viewModelScope.launch {
            settings.addDiscoverySeen(listOf(found.uri.toString()))
            _deviceDocs.value = _deviceDocs.value.filterNot {
                it.uri.toString() == found.uri.toString()
            }
            _message.value = "${found.name} removed from the grid (the file itself was not touched)"
        }
    }

    /** Tapping a "New" grid item: mark it seen and run the rename pipeline on it. A tap on a "Could not read" item is its retry. */
    fun ingestFound(found: Discovery.Found) {
        val key = found.uri.toString()
        if (_failedFound.value.containsKey(key)) {
            _failedFound.value = _failedFound.value - key
            attemptedFound -= key
        }
        viewModelScope.launch { settings.addDiscoverySeen(listOf(found.uri.toString())) }
        val source =
            if (found.origin == "saf") DocEntity.SOURCE_SAF else DocEntity.SOURCE_DISCOVERED
        viewModelScope.launch {
            _busy.value = true
            try {
                ingestOne(found.uri, source, found.name)
            } catch (e: Exception) {
                _message.value = "Import failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private fun pendingDir(): File =
        File(getApplication<Application>().filesDir, "pending").apply { mkdirs() }

    fun libraryDir(): File =
        File(getApplication<Application>().filesDir, "library").apply { mkdirs() }

    /**
     * Entry point for picked / shared files — an explicit user action, so
     * ANY file type may come in (including photos; the documents-only
     * rule governs auto-discovery, never the user's own picks).
     */
    fun ingestUris(uris: List<Uri>, source: String = DocEntity.SOURCE_IMPORT) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                for (uri in uris) ingestOne(uri, source, null)
            } catch (e: Exception) {
                _message.value = "Import failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun ingestOne(source: Uri, sourceTag: String, knownName: String?) {
        val ctx = getApplication<Application>()
        val mime = ctx.contentResolver.getType(source)
        val displayName = knownName ?: displayNameOf(source)
        // Preserve the real extension: a .docx must stay a .docx (v0.1.6
        // turned every unknown type into a fake .jpg).
        val nameExt = displayName?.substringAfterLast('.', "")
            ?.lowercase()?.takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } }
        val ext = when {
            mime == "application/pdf" -> "pdf"
            !nameExt.isNullOrBlank() -> nameExt
            mime?.startsWith("image/") == true -> mime.substringAfter('/').replace("jpeg", "jpg")
            source.lastPathSegment?.endsWith(".pdf", true) == true -> "pdf"
            else -> "dat"
        }
        val local = File(pendingDir(), "${UUID.randomUUID()}.$ext")
        withContext(Dispatchers.IO) {
            ctx.contentResolver.openInputStream(source)?.use { input ->
                local.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("Cannot read $source")
        }
        processLocalFile(local, ext, sourceTag, displayName)
    }

    /** Display name for a content/file URI, when the provider offers one. */
    private suspend fun displayNameOf(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (e: Exception) {
            null
        }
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
                processLocalFile(local, "png", DocEntity.SOURCE_SAMPLE, "Sample receipt.png")
            } catch (e: Exception) {
                android.util.Log.e("DocsAppPipeline", "sample failed", e)
                _message.value = "Sample failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun processLocalFile(
        local: File,
        ext: String,
        source: String,
        originalName: String?
    ) {
        val ctx = getApplication<Application>()
        // Text sources: PDFs are OCR'd page by page (up to
        // Ocr.PDF_PAGE_CAP pages — v0.1.14; before, only page 1 was
        // read, so multi-page documents were classified from their
        // cover and their inner words were unsearchable). Images are
        // OCR'd. .docx/.odt carry real text in their XML — extracted
        // by OfficeText (before v0.1.14 they were named from the file
        // name and indexed nothing). Other types fall back to the
        // file name below.
        val ocrText = try {
            if (ext == "pdf") {
                withContext(Dispatchers.IO) { Ocr.pdfText(local) }
            } else if (ext == "docx" || ext == "odt") {
                withContext(Dispatchers.IO) { OfficeText.extract(local, ext) }
            } else if (ext in IMAGE_EXTS_FOR_OCR) {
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
            } else {
                ""
            }
        } catch (e: Exception) {
            ""
        }
        android.util.Log.i("DocsAppPipeline", "OCR ext=$ext len=${ocrText.length} text=${ocrText.take(200).replace("\n", " | ")}")
        var extracted = RuleExtractor.extract(ocrText)
        if (ocrText.isBlank() && !originalName.isNullOrBlank()) {
            // No readable text (Office/text file, or an unreadable image):
            // name the proposal from the original file name — its base
            // becomes the description, a date in the name is kept. The
            // base must pass the same word gate as OCR parts (v0.1.12):
            // "IMG_4821" or "Screenshot_20261223_222501" are not names.
            val base = originalName.substringBeforeLast('.', originalName)
            extracted = com.dzianisv.docsapp.core.ExtractedDoc(
                category = "Other",
                isoDate = RuleExtractor.extractDate(originalName),
                issuer = null,
                amount = null,
                desc = base.takeIf {
                    com.dzianisv.docsapp.core.NameQuality.isUsable(it)
                },
                confidence = 0.3
            )
        }
        // AI refinement (v0.1.16, app-builder §13): the app ships no
        // Gemini key. The only route is the DocsApp LLM proxy, which
        // holds the key server-side (the user's-own-key direct route
        // was removed in v0.1.20). If the proxy reports its key dead
        // (401/403), naming continues on the rule extractor and Home
        // shows the update prompt.
        var refinedDoc: com.dzianisv.docsapp.core.ExtractedDoc? = null
        if (ocrText.isNotBlank() && settings.aiServiceEnabled.first()) {
            // DEBUG builds (the instrumented suite) never call the
            // live proxy unless a test explicitly points them at a
            // stub via the override — CI results stay deterministic
            // and the production key's quota is not spent by tests.
            val base = proxyBaseUrlOverride?.takeIf { it.isNotBlank() }
                ?: settings.proxyBaseUrl.first().ifBlank {
                    if (com.dzianisv.docsapp.BuildConfig.DEBUG) ""
                    else com.dzianisv.docsapp.core.AiProxy.DEFAULT_URL
                }
            when (val r = if (base.isBlank()) {
                GeminiClient.RefineResult.Failed
            } else {
                com.dzianisv.docsapp.core.ProxyClient.refine(base, ocrText, originalName)
            }) {
                is GeminiClient.RefineResult.Ok -> {
                    refinedDoc = r.doc
                    settings.setProxyKeyDead(false)
                }
                GeminiClient.RefineResult.KeyRejected ->
                    settings.setProxyKeyDead(true)
                GeminiClient.RefineResult.Failed -> Unit
            }
        }
        if (refinedDoc != null) {
            refinedDoc.let { refined ->
                // Gemini output goes through the same word gate as the
                // rule extractor (v0.1.12) — a refined name must not be
                // symbol soup either. If both name parts were dropped,
                // the refinement is not trusted: cap the confidence.
                val issuer = refined.issuer?.takeIf {
                    com.dzianisv.docsapp.core.NameQuality.isUsable(it)
                }
                val desc = refined.desc?.takeIf {
                    com.dzianisv.docsapp.core.NameQuality.isUsable(it)
                }
                val dropped = (refined.issuer != null && issuer == null) ||
                    (refined.desc != null && desc == null)
                extracted = refined.copy(
                    issuer = issuer,
                    desc = desc,
                    confidence = if (dropped) minOf(refined.confidence, 0.4)
                    else refined.confidence
                )
            }
        }
        // Document-identity precedence (v0.1.27): the refinement may
        // improve name parts, but it must not reclassify a document
        // whose identity the text itself proves — a tax return stays
        // Tax even when the model keys on the insurance words inside
        // it (Den's FreeTaxUSA return filed as Insurance, 2026-12-31).
        RuleExtractor.strongCategory(ocrText)?.let { strong ->
            if (extracted.category != strong) {
                extracted = extracted.copy(category = strong)
            }
        }
        // Central name-quality gate (v0.1.16): whatever the source —
        // rules, filename stem, or AI — a gibberish part never reaches
        // the proposed name. Den's phone showed
        // "ID_Undated_Meimihhckhmhehtp_000-MAMH9CTMEAHKAJD.pdf": OCR
        // garbage tokens that pass the symbol check but are random
        // strings. Drop them; when nothing meaningful remains (no
        // issuer, desc, amount or date), propose the clean fallback —
        // the original file stem, cleaned, when IT is usable, else
        // plain "Document" — and cap the confidence so the proposal
        // carries the "this name is a guess" state.
        run {
            val gatedIssuer = extracted.issuer?.takeIf {
                com.dzianisv.docsapp.core.NameQuality.isUsable(it)
            }
            val gatedDesc = extracted.desc?.takeIf {
                com.dzianisv.docsapp.core.NameQuality.isUsable(it)
            }
            val droppedPart = (extracted.issuer != null && gatedIssuer == null) ||
                (extracted.desc != null && gatedDesc == null)
            var fallbackDesc = gatedDesc
            if (gatedIssuer == null && gatedDesc == null &&
                extracted.amount == null && extracted.isoDate == null
            ) {
                val stem = originalName?.substringBeforeLast('.', originalName)
                val stemSlug = com.dzianisv.docsapp.core.FilenameBuilder.slug(
                    stem?.takeIf { com.dzianisv.docsapp.core.NameQuality.isUsable(it) }
                )
                fallbackDesc = stemSlug.split("-").filter { it.isNotEmpty() }
                    .take(3).joinToString("-").ifEmpty { "Document" }
            }
            extracted = extracted.copy(
                issuer = gatedIssuer,
                desc = fallbackDesc,
                confidence = if (droppedPart) minOf(extracted.confidence, 0.35)
                else extracted.confidence
            )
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
        val newId = dao.insert(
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
                confidence = extracted.confidence,
                source = source
            )
        )
        // Auto-accept (v0.1.26, Den's order): there is no review step.
        // A readable document is filed into the library under its
        // proposed name the moment processing finishes; fixing a name
        // afterwards is an on-demand edit from the document view. The
        // ONLY docs that stay pending are the ones that could not be
        // read at all — no OCR text and no usable name signal — they
        // wait in the "Couldn't read" strip for a manual name.
        val inserted = dao.get(newId)
        if (inserted != null && !couldNotRead(extracted, ocrText)) {
            try {
                acceptInternal(inserted)
            } catch (e: Exception) {
                // Filing failed (storage): the doc stays pending and
                // surfaces in the Couldn't read strip instead of
                // vanishing — it can be named from there.
                android.util.Log.e("DocsAppPipeline", "auto-file failed for $proposed", e)
            }
        }
    }

    /**
     * Could-not-read test (v0.1.26): nothing was read (no OCR text) and
     * no usable name signal survived the gates — the fallback desc
     * "Document" is the marker that even the file name gave nothing.
     */
    private fun couldNotRead(
        extracted: com.dzianisv.docsapp.core.ExtractedDoc,
        ocrText: String
    ): Boolean =
        ocrText.isBlank() &&
            extracted.issuer == null && extracted.amount == null &&
            extracted.isoDate == null &&
            (extracted.desc == null || extracted.desc == "Document")

    /** "Could not read" state, Rescan action: run OCR + naming on the pending file again. */
    fun reprocess(doc: DocEntity) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val path = doc.localPath ?: return@launch
                val file = File(path)
                if (!file.exists()) return@launch
                dao.delete(doc.id)
                // The original base name survives as the doc's desc —
                // feed it back so a re-run rebuilds the same proposal.
                val origName = doc.desc?.let { "$it.${file.extension}" } ?: doc.filename
                processLocalFile(file, file.extension.lowercase(), doc.source, origName)
            } catch (e: Exception) {
                _message.value = "Rescan failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun deletePending(doc: DocEntity) {
        viewModelScope.launch {
            doc.localPath?.let { withContext(Dispatchers.IO) { File(it).delete() } }
            dao.delete(doc.id)
        }
    }

    /** Auto-file core (v0.1.26): copy into the library under a collision-free built name, mark accepted, return the final name. Called by the pipeline itself — there is no user accept step. */
    private suspend fun acceptInternal(doc: DocEntity): String {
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
                return finalName
    }


    // ---------------- Scan ingest + document filters ----------------

    data class ScanPageState(
        val id: String,
        val filePath: String,
        val filter: com.dzianisv.docsapp.core.PageFilter =
            com.dzianisv.docsapp.core.PageFilter.ORIGINAL
    )

    private fun scanDir(): File =
        File(getApplication<Application>().filesDir, "scanpages").apply { mkdirs() }

    /**
     * A finished scan (v0.1.21, wireframes v5): there is no scan-review
     * screen any more — the pages go straight into the pipeline. They
     * are copied into the scan dir as ORIGINAL pages; a single page is
     * processed as a JPEG, multiple pages are rendered into one PDF
     * first (one scan = one document, pages are never split into
     * separate proposals). The document is named and filed into the
     * library automatically. (This is the old finishScanReview body,
     * fed directly.)
     */
    fun ingestScannedPages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                val ctx = getApplication<Application>()
                val pages = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val file = File(scanDir(), "page-${UUID.randomUUID()}.jpg")
                        ctx.contentResolver.openInputStream(uri)?.use { input ->
                            file.outputStream().use { input.copyTo(it) }
                        } ?: throw IllegalStateException("Cannot read scanned page")
                        ScanPageState(id = UUID.randomUUID().toString(), filePath = file.absolutePath)
                    }
                }
                val single = pages.singleOrNull()
                if (single != null) {
                    val f = File(single.filePath)
                    val target = File(pendingDir(), "scan-${UUID.randomUUID()}.jpg")
                    withContext(Dispatchers.IO) { f.copyTo(target, overwrite = true); f.delete() }
                    processLocalFile(target, "jpg", DocEntity.SOURCE_SCAN, "Scanned page.jpg")
                } else {
                    val pdfFile = File(pendingDir(), "scan-${UUID.randomUUID()}.pdf")
                    withContext(Dispatchers.IO) { writePagesPdf(pages, pdfFile) }
                    withContext(Dispatchers.IO) { pages.forEach { File(it.filePath).delete() } }
                    processLocalFile(pdfFile, "pdf", DocEntity.SOURCE_SCAN, "Scanned document.pdf")
                }
                _message.value = "Scan saved — named and filed in the library"
            } catch (e: Exception) {
                _message.value = "Scan failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private fun writePagesPdf(pages: List<ScanPageState>, out: File) {
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            pages.forEachIndexed { index, page ->
                var bitmap = BitmapFactory.decodeFile(page.filePath)
                    ?: throw IllegalStateException("Cannot read page ${index + 1}")
                val maxDim = 2400
                if (bitmap.width > maxDim || bitmap.height > maxDim) {
                    val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
                    bitmap = Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                }
                if (page.filter != com.dzianisv.docsapp.core.PageFilter.ORIGINAL) {
                    bitmap = com.dzianisv.docsapp.core.PageFilters.apply(bitmap, page.filter)
                }
                val info = android.graphics.pdf.PdfDocument.PageInfo
                    .Builder(bitmap.width, bitmap.height, index).create()
                val pdfPage = pdf.startPage(info)
                pdfPage.canvas.drawBitmap(bitmap, 0f, 0f, null)
                pdf.finishPage(pdfPage)
            }
            out.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    // ---------------- Document filters (wireframes v5, frame 5) ----------------

    /** The untouched original kept beside a filtered doc: "<name>.orig". */
    private fun filterOrigFile(file: File): File =
        File(file.parentFile, file.name + ".orig")

    /** The sidecar recording a doc's chosen filter: "<name>.filter" (enum name). */
    private fun filterSidecarFile(file: File): File =
        File(file.parentFile, file.name + ".filter")

    /**
     * The filter currently applied to [doc], read from its sidecar
     * file. Docs behind a content:// URI have no local file DocsApp
     * may rewrite — always ORIGINAL for them.
     */
    fun docFilter(doc: DocEntity): com.dzianisv.docsapp.core.PageFilter {
        if (doc.uriString.startsWith("content://")) {
            return com.dzianisv.docsapp.core.PageFilter.ORIGINAL
        }
        return try {
            val sidecar = filterSidecarFile(File(doc.uriString))
            if (sidecar.exists()) {
                com.dzianisv.docsapp.core.PageFilter.fromName(sidecar.readText().trim())
            } else {
                com.dzianisv.docsapp.core.PageFilter.ORIGINAL
            }
        } catch (e: Exception) {
            com.dzianisv.docsapp.core.PageFilter.ORIGINAL
        }
    }

    /**
     * Applies [filter] to the doc's stored file. The first non-ORIGINAL
     * choice copies the current file to "<name>.orig"; every render
     * starts from that original, so filters never stack and ORIGINAL
     * always restores the untouched scan (the .orig copy is moved back
     * over the file and both sidecars are deleted). Images are
     * re-encoded in place (PNG stays PNG, everything else JPEG 95);
     * PDFs are re-rendered page by page (width capped at 1600px, white
     * background) into a fresh PdfDocument over the file.
     */
    suspend fun applyDocFilter(doc: DocEntity, filter: com.dzianisv.docsapp.core.PageFilter) {
        if (doc.uriString.startsWith("content://")) return
        _busy.value = true
        try {
            withContext(Dispatchers.IO) {
                val file = File(doc.uriString)
                if (!file.exists()) throw IllegalStateException("Document file is missing")
                val orig = filterOrigFile(file)
                val sidecar = filterSidecarFile(file)
                if (filter == com.dzianisv.docsapp.core.PageFilter.ORIGINAL) {
                    if (orig.exists()) {
                        orig.copyTo(file, overwrite = true)
                        orig.delete()
                    }
                    sidecar.delete()
                    return@withContext
                }
                if (!orig.exists()) {
                    file.copyTo(orig, overwrite = true)
                }
                val ext = file.extension.lowercase()
                if (ext == "pdf") {
                    renderFilteredPdf(orig, file, filter)
                } else {
                    val bitmap = BitmapFactory.decodeFile(orig.absolutePath)
                        ?: throw IllegalStateException("Cannot read document image")
                    val filtered = com.dzianisv.docsapp.core.PageFilters.apply(bitmap, filter)
                    file.outputStream().use { out ->
                        if (ext == "png") {
                            filtered.compress(Bitmap.CompressFormat.PNG, 100, out)
                        } else {
                            filtered.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                    }
                }
                sidecar.writeText(filter.name)
            }
        } catch (e: Exception) {
            _message.value = "Filter failed: ${e.message}"
        } finally {
            _busy.value = false
        }
    }

    /** Renders every page of [orig] through [filter] into a new PDF written over [out]. */
    private fun renderFilteredPdf(
        orig: File,
        out: File,
        filter: com.dzianisv.docsapp.core.PageFilter
    ) {
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            android.os.ParcelFileDescriptor.open(
                orig, android.os.ParcelFileDescriptor.MODE_READ_ONLY
            ).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val scale = (1600f / page.width).coerceAtMost(1f)
                            val w = (page.width * scale).toInt().coerceAtLeast(1)
                            val h = (page.height * scale).toInt().coerceAtLeast(1)
                            var bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(
                                bitmap, null, null,
                                android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                            )
                            bitmap = com.dzianisv.docsapp.core.PageFilters.apply(bitmap, filter)
                            val info = android.graphics.pdf.PdfDocument.PageInfo
                                .Builder(bitmap.width, bitmap.height, i).create()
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

    // ---------------- Edit name (wireframe screen 9) ----------------

    /** Collision check for the edit screen: library dir + index (excluding the doc itself) + SAF folder. */
    suspend fun nameTaken(name: String, excludeId: Long): Boolean = withContext(Dispatchers.IO) {
        val clashInIndex = (pending.value + accepted.value).any { it.id != excludeId && it.filename == name }
        if (clashInIndex) return@withContext true
        if (File(libraryDir(), name).exists()) {
            // The doc's own library file is not a clash with itself.
            val self = accepted.value.firstOrNull { it.id == excludeId }
            if (self == null || self.filename != name) return@withContext true
        }
        val folder = settings.libraryFolderUri.first()
        if (folder != null) {
            try {
                val dir = DocumentFile.fromTreeUri(getApplication(), Uri.parse(folder))
                if (dir?.findFile(name) != null) {
                    val self = accepted.value.firstOrNull { it.id == excludeId }
                    if (self == null || self.filename != name) return@withContext true
                }
            } catch (e: Exception) { /* folder unreadable — index check already done */ }
        }
        false
    }

    /**
     * Saves an edit-name result. A pending (could-not-read) doc is also
     * filed into the library under the edited name — naming it IS the
     * filing, there is no separate accept step (v0.1.26). Accepted docs
     * also rename the library file (local rename, or SAF renameTo with
     * a copy+delete fallback).
     */
    fun applyEdit(
        doc: DocEntity,
        category: String,
        isoDate: String?,
        issuer: String?,
        amount: String?,
        desc: String?,
        finalName: String
    ) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val updated = doc.copy(
                    filename = finalName,
                    category = category,
                    isoDate = isoDate?.takeIf { it.isNotBlank() },
                    issuer = issuer?.takeIf { it.isNotBlank() },
                    amount = amount?.takeIf { it.isNotBlank() },
                    desc = desc?.takeIf { it.isNotBlank() }
                )
                if (doc.status == DocEntity.STATUS_PENDING) {
                    val sourceFile = File(doc.localPath ?: doc.uriString)
                    val ext = doc.filename.substringAfterLast('.', "pdf")
                    val (placedName, placedUri) = placeInLibrary(sourceFile, finalName, ext)
                    withContext(Dispatchers.IO) { sourceFile.delete() }
                    dao.update(
                        updated.copy(
                            filename = placedName,
                            status = DocEntity.STATUS_ACCEPTED,
                            uriString = placedUri,
                            localPath = null
                        )
                    )
                } else if (doc.status == DocEntity.STATUS_ACCEPTED && finalName != doc.filename) {
                    val newUri = renameAcceptedFile(doc, finalName)
                    dao.update(updated.copy(uriString = newUri))
                } else {
                    dao.update(updated)
                }
                _message.value = "Saved as $finalName"
            } catch (e: Exception) {
                _message.value = "Rename failed: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun renameAcceptedFile(doc: DocEntity, newName: String): String =
        withContext(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            if (doc.uriString.startsWith("content://")) {
                val uri = Uri.parse(doc.uriString)
                val file = androidx.documentfile.provider.DocumentFile.fromSingleUri(ctx, uri)
                if (file != null && file.renameTo(newName)) {
                    return@withContext uri.toString()
                }
                // Fallback: create the renamed file in the library tree, copy, delete the old.
                val folder = settings.libraryFolderUri.first()
                    ?: throw IllegalStateException("Cannot rename in the chosen folder")
                val dir = DocumentFile.fromTreeUri(ctx, Uri.parse(folder))
                    ?: throw IllegalStateException("Folder not available")
                val ext = newName.substringAfterLast('.', "pdf")
                val target = dir.createFile(mimeForExt(ext), newName)
                    ?: throw IllegalStateException("Cannot create renamed file")
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    ctx.contentResolver.openOutputStream(target.uri)?.use { input.copyTo(it) }
                        ?: throw IllegalStateException("Cannot write renamed file")
                } ?: throw IllegalStateException("Cannot read document")
                try { file?.delete() } catch (e: Exception) { /* old copy may linger on odd providers */ }
                target.uri.toString()
            } else {
                val source = File(doc.uriString)
                val target = File(source.parentFile ?: libraryDir(), newName)
                if (target.exists() && target.absolutePath != source.absolutePath) {
                    throw IllegalStateException("$newName already exists")
                }
                if (!source.renameTo(target)) {
                    source.copyTo(target, overwrite = true)
                    source.delete()
                }
                target.absolutePath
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

    /** Page count for the doc view strip: images = 1, PDFs = real count (0 when unreadable). */
    suspend fun pageCount(doc: DocEntity): Int = withContext(Dispatchers.IO) {
        val path = doc.localPath ?: doc.uriString
        try {
            if (path.endsWith(".pdf", true) && File(path).exists()) {
                android.os.ParcelFileDescriptor.open(
                    File(path), android.os.ParcelFileDescriptor.MODE_READ_ONLY
                ).use { pfd ->
                    android.graphics.pdf.PdfRenderer(pfd).use { it.pageCount }
                }
            } else {
                1
            }
        } catch (e: Exception) {
            1
        }
    }

    /** One page for the doc view: PDF page [index], or the image itself for index 0. */
    suspend fun loadPageAt(doc: DocEntity, index: Int): Bitmap? = withContext(Dispatchers.IO) {
        val path = doc.localPath ?: doc.uriString
        try {
            if (path.endsWith(".pdf", true)) {
                pdfPageAt(path, index, 1400)
            } else if (index == 0 && File(path).exists()) {
                BitmapFactory.decodeFile(path)
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun pdfPageAt(path: String, index: Int, maxWidth: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        return try {
            android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount == 0 || index >= renderer.pageCount) return null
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

    /**
     * The Explorer "Rescan" action: a manual rescan — relists the
     * phone's documents and (v0.1.14) auto-processes everything new,
     * retries included. Before v0.1.14 this hidden button was the ONLY
     * auto-ingest entry point in the app, capped at 30 files, with
     * failures silently skipped.
     */
    fun discoverNew() {
        rescan(manual = true)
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
                        val file = File(doc.uriString)
                        file.delete()
                        // Filter sidecars (v0.1.21) die with the doc.
                        filterOrigFile(file).delete()
                        filterSidecarFile(file).delete()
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

    // ---------------- v0.1.7 upgrade purge ----------------

    private val IMAGE_EXTS_FOR_OCR = setOf("jpg", "jpeg", "png", "webp")

    init {
        runUpgradePurge()
        runTextPurge()
        runAutoAcceptBacklog()
    }

    /** Readability of an already-stored doc (v0.1.26 backlog sweep). */
    private fun storedDocReadable(doc: DocEntity): Boolean =
        doc.ocrText.isNotBlank() || doc.issuer != null || doc.amount != null ||
            doc.isoDate != null || (doc.desc != null && doc.desc != "Document")

    /**
     * Backlog sweep (v0.1.26): proposals left over from the review-gate
     * versions are filed automatically — Den removed the review step
     * ("I am not going to verify it"). Readable leftovers are accepted
     * into the library; the ones that could not be read at all stay
     * pending and form the Couldn't read strip. Runs every launch and
     * is idempotent: a filed doc is ACCEPTED and never revisited here,
     * and a failed filing stays pending and retries next launch.
     */
    private fun runAutoAcceptBacklog() {
        viewModelScope.launch {
            try {
                val backlog = withContext(Dispatchers.IO) { dao.allDocs() }
                    .filter { it.status == DocEntity.STATUS_PENDING }
                for (doc in backlog) {
                    // Never file a row the upgrade purges own: a
                    // discovered/legacy photo or text file is deleted
                    // by them, not accepted — the skip makes the sweep
                    // order-independent against the purges.
                    if (Discovery.isPurgeableImage(doc.source, doc.status, doc.filename, doc.localPath)) continue
                    if (Discovery.isPurgeableTextFile(doc.source, doc.status, doc.filename, doc.localPath)) continue
                    if (!storedDocReadable(doc)) continue
                    try {
                        acceptInternal(doc)
                    } catch (e: Exception) { /* stays pending; visible in the strip */ }
                }
            } catch (e: Exception) {
                // A failed sweep must never block the app.
            }
        }
    }

    /**
     * One-time migration (v0.1.10): remove indexed .txt/.csv files that
     * arrived through auto-discovery — a plain text file is not a
     * document (Den, 2026-12-24). Index rows (and the app's own pending
     * copies) only; original files are never touched. See
     * Discovery.isPurgeableTextFile.
     */
    private fun runTextPurge() {
        viewModelScope.launch {
            try {
                if (settings.purgeTextDone.first()) return@launch
                val doomed = withContext(Dispatchers.IO) {
                    dao.allDocs().filter {
                        Discovery.isPurgeableTextFile(it.source, it.status, it.filename, it.localPath)
                    }
                }
                for (doc in doomed) {
                    withContext(Dispatchers.IO) {
                        doc.localPath?.let { path ->
                            val file = File(path)
                            if (file.parentFile?.absolutePath == pendingDir().absolutePath) {
                                file.delete()
                            }
                        }
                    }
                    dao.delete(doc.id)
                }
                settings.setTextPurgeResult(doomed.size)
                if (doomed.isNotEmpty()) {
                    _message.value =
                        "Removed ${doomed.size} text file(s) that were indexed as documents — plain text files are not documents"
                }
            } catch (e: Exception) {
                // A failed purge must never block the app; it retries next launch.
            }
        }
    }

    /**
     * One-time migration (v0.1.7): remove indexed photos that slipped in
     * through the old image-inclusive auto-discovery — photos are not
     * documents (Den, 2026-12-23). Only index rows (and the app's own
     * pending copies of them) are removed; the original files on the
     * phone are never touched. Accepted library items, imports, scans
     * and SAF-folder items stay — see Discovery.isPurgeableImage.
     * The count is recorded for the Settings scan-result line.
     */
    private fun runUpgradePurge() {
        viewModelScope.launch {
            try {
                if (settings.purgeDone.first()) return@launch
                val doomed = withContext(Dispatchers.IO) {
                    dao.allDocs().filter {
                        Discovery.isPurgeableImage(it.source, it.status, it.filename, it.localPath)
                    }
                }
                for (doc in doomed) {
                    withContext(Dispatchers.IO) {
                        // Only the app's own pending copy is deleted.
                        doc.localPath?.let { path ->
                            val file = File(path)
                            if (file.parentFile?.absolutePath == pendingDir().absolutePath) {
                                file.delete()
                            }
                        }
                    }
                    dao.delete(doc.id)
                }
                settings.setPurgeResult(doomed.size)
                if (doomed.isNotEmpty()) {
                    _message.value =
                        "Removed ${doomed.size} photo(s) that were indexed as documents — photos are not documents"
                }
            } catch (e: Exception) {
                // A failed purge must never block the app; it retries next launch.
            }
        }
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
