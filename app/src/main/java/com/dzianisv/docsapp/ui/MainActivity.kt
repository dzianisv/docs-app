package com.dzianisv.docsapp.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.dzianisv.docsapp.core.Categories
import com.dzianisv.docsapp.core.FilenameBuilder
import com.dzianisv.docsapp.core.PageFilter
import com.dzianisv.docsapp.data.DocEntity
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    companion object {
        /** Launch-intent extra: override the AI proxy base URL (tests/staging). */
        const val EXTRA_PROXY_BASE_URL = "com.dzianisv.docsapp.extra.PROXY_BASE_URL"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Test/staging hook (v0.1.16): an explicit launch intent may
        // point the AI proxy at a stub — the instrumented suite uses
        // it so CI never calls the live proxy. Normal launches (launcher,
        // share sheet) never carry this extra.
        intent?.getStringExtra(EXTRA_PROXY_BASE_URL)?.let { vm.setProxyBaseUrl(it) }
        handleIntent(intent)
        setContent { DocsAppApp(vm) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE || action == Intent.ACTION_VIEW) {
            val uris = AppViewModel.collectUris(intent)
            if (uris.isNotEmpty()) {
                uris.forEach { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e: Exception) { /* transient grant is enough */ }
                }
                vm.ingestUris(uris)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocsAppApp(vm: AppViewModel) {
    DocsAppTheme {
        var tab by remember { mutableStateOf(0) }
        val busy by vm.busy.collectAsState()
        val message by vm.message.collectAsState()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(message) {
            message?.let {
                snackbar.showSnackbar(it)
                vm.clearMessage()
            }
        }
        val onboardingDone by vm.onboardingDone.collectAsState()
        if (!onboardingDone) {
            OnboardingScreen(vm)
            return@DocsAppTheme
        }
        var signTarget by remember { mutableStateOf<DocEntity?>(null) }
        var showPad by remember { mutableStateOf(false) }
        var signatureVersion by remember { mutableStateOf(0) }
        var editTarget by remember { mutableStateOf<DocEntity?>(null) }
        var viewDoc by remember { mutableStateOf<DocEntity?>(null) }
        var textDoc by remember { mutableStateOf<DocEntity?>(null) }
        val reviewActive by vm.reviewActive.collectAsState()
        val acceptedDocs by vm.accepted.collectAsState()
        val pendingDocs by vm.pending.collectAsState()
        // Overlay screens hold a DocEntity snapshot; always resolve it against
        // the live index by id so a rename (name + file path) is reflected
        // when the user comes back from the edit screen.
        fun live(doc: DocEntity): DocEntity =
            acceptedDocs.firstOrNull { it.id == doc.id }
                ?: pendingDocs.firstOrNull { it.id == doc.id }
                ?: doc
        if (showPad) {
            SignaturePadScreen(vm) {
                showPad = false
                signatureVersion++
            }
            return@DocsAppTheme
        }
        signTarget?.let { target ->
            val doc = live(target)
            SignScreen(
                vm = vm,
                doc = doc,
                signatureVersion = signatureVersion,
                onNeedSignature = { showPad = true },
                onBack = { signTarget = null }
            )
            return@DocsAppTheme
        }
        editTarget?.let { target ->
            val doc = live(target)
            EditNameScreen(vm = vm, doc = doc, onBack = { editTarget = null })
            return@DocsAppTheme
        }
        textDoc?.let { target ->
            val doc = live(target)
            DocTextScreen(doc = doc, onBack = { textDoc = null })
            return@DocsAppTheme
        }
        viewDoc?.let { target ->
            val doc = live(target)
            DocViewScreen(
                vm = vm,
                doc = doc,
                onBack = { viewDoc = null },
                onSign = { signTarget = doc },
                onEdit = { editTarget = doc },
                onShowText = { textDoc = doc },
                onDeleted = { viewDoc = null }
            )
            return@DocsAppTheme
        }
        if (reviewActive) {
            ScanReviewScreen(vm = vm, onDone = { tab = 1 })
            return@DocsAppTheme
        }
        val navColors = sketchNavItemColors()
        Scaffold(
            topBar = {
                TopAppBar(colors = sketchTopAppBarColors(), title = { Text(listOf("Home", "Inbox", "Explorer", "Settings")[tab]) })
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = PaperWhite, tonalElevation = 0.dp) {
                    NavigationBarItem(colors = navColors,
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                        label = { Text("Home") }
                    )
                    NavigationBarItem(colors = navColors,
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = {
                            // Wireframe screen 2: the Inbox tab carries
                            // its pending count as a badge ("Inbox · 2").
                            BadgedBox(badge = {
                                if (pendingDocs.isNotEmpty()) {
                                    Badge(modifier = Modifier.testTag("inbox_badge")) {
                                        Text("${pendingDocs.size}")
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.ReceiptLong, contentDescription = "Inbox")
                            }
                        },
                        label = { Text("Inbox") }
                    )
                    NavigationBarItem(colors = navColors,
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.Search, contentDescription = "Explorer") },
                        label = { Text("Explorer") }
                    )
                    NavigationBarItem(colors = navColors,
                        selected = tab == 3, onClick = { tab = 3 },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") }
                    )
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (tab) {
                    0 -> HomeScreen(vm, goInbox = { tab = 1 }, onViewDoc = { viewDoc = it })
                    1 -> InboxScreen(vm, onSign = { signTarget = it }, onEdit = { editTarget = it })
                    2 -> ExplorerScreen(
                        vm,
                        onSign = { signTarget = it },
                        onViewDoc = { viewDoc = it },
                        onEdit = { editTarget = it }
                    )
                    else -> SettingsScreen(vm, onDrawSignature = { showPad = true }, signatureVersion = signatureVersion)
                }
            }
        }
    }
}

/**
 * File types the Import pickers offer (v0.1.12): everything the app can
 * name and index — images and PDFs, plus the Office/ODF/RTF/EPUB
 * document set. Before, only images + PDF were offered, so a .docx on
 * the phone could be discovered but never imported by hand.
 */
private val IMPORT_MIMES = arrayOf(
    "image/*",
    "application/pdf",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.ms-excel",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-powerpoint",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/rtf",
    "application/vnd.oasis.opendocument.text",
    "application/vnd.oasis.opendocument.spreadsheet",
    "application/vnd.oasis.opendocument.presentation",
    "application/epub+zip"
)

@Composable
fun InboxScreen(vm: AppViewModel, onSign: (DocEntity) -> Unit, onEdit: (DocEntity) -> Unit) {
    val pending by vm.pending.collectAsState()
    val context = LocalContext.current

    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pageUris = scanResult?.pages?.map { it.imageUri } ?: emptyList()
            if (pageUris.isNotEmpty()) {
                // Wireframe screen 8: pages go to the review screen first.
                vm.beginScanReview(pageUris)
            } else {
                scanResult?.pdf?.uri?.let { vm.ingestUris(listOf(it), DocEntity.SOURCE_SCAN) }
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.ingestUris(uris) }

    fun requestDiscovery() {
        // Refresh of the Home grid + auto-processing of everything new
        // (v0.1.14). Permissions are handled by the first-launch
        // onboarding — the v0.1.4 behaviour of silently doing nothing
        // without a pre-granted permission is gone.
        vm.rescan(manual = true)
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListItem(
                headlineContent = { Text("Scan or import a document") },
                supportingContent = { Text("It gets a readable name and is indexed for search.") }
            )
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("Filters (B&W, grayscale) and cleanup are available inside the scanner screen.")
                Button(
                    onClick = {
                        val options = GmsDocumentScannerOptions.Builder()
                            .setGalleryImportAllowed(true)
                            .setPageLimit(20)
                            .setResultFormats(
                                GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
                            )
                            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                            .build()
                        val activity = context as Activity
                        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                            .addOnSuccessListener { intentSender ->
                                scanLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                            }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("scan_button")
                ) {
                    Icon(Icons.Filled.PhotoCamera, contentDescription = null)
                    Text("Scan document")
                }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { pickLauncher.launch(IMPORT_MIMES) },
                    modifier = Modifier.fillMaxWidth().testTag("import_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("Import file")
                }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { requestDiscovery() },
                    modifier = Modifier.fillMaxWidth().testTag("rescan_button")
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null)
                    Text("Rescan phone for documents")
                }
                // Debug builds only: the sample-receipt entry point is
                // defined in src/debug; the release source set defines
                // it as an empty composable, so no sample/demo
                // affordance ships in the release APK (v0.1.12 — Den's
                // v0.1.6 phone screenshot showed "Try sample receipt"
                // in the production Inbox).
                SampleEntryButton(vm)
            }
        }
        // Batch state (wireframe screen 11): one tap accepts every
        // proposal that is at least 95% confident.
        val highConfidence = pending.filter { it.confidence >= 0.95 }
        if (highConfidence.isNotEmpty()) {
            item {
                Button(
                    onClick = { vm.acceptAllHighConfidence() },
                    modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("accept_all")
                ) { Text("Accept all 95%+ (${highConfidence.size})") }
            }
        }
        if (pending.isEmpty()) {
            item {
                ListItem(headlineContent = { Text("Inbox is empty") })
            }
        }
        items(pending, key = { it.id }) { doc ->
            PendingItem(doc, vm, onSign, onEdit)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PendingItem(doc: DocEntity, vm: AppViewModel, onSign: (DocEntity) -> Unit, onEdit: (DocEntity) -> Unit) {
    val thumbnail by produceState<Bitmap?>(initialValue = null, doc.id) {
        value = withContext(Dispatchers.IO) { AppViewModel.loadThumbnail(doc) }
    }
    val unreadable = doc.ocrText.isBlank()
    val isImage = doc.filename.substringAfterLast('.', "").lowercase() in
        setOf("jpg", "jpeg", "png", "webp")
    val isPdf = doc.filename.endsWith(".pdf", true)
    // Low-confidence state (v0.1.12): the OCR read something, but the
    // pipeline barely trusts it. Say so plainly and offer the same way
    // out as the could-not-read state, instead of presenting a junk
    // name as a normal proposal (Den's "Other_Undated_9-59-M-G-M_…").
    // v0.1.16: not just images — Den's gibberish proposal was a PDF at
    // 25% and showed no guess state at all.
    val lowConfidence = !unreadable && doc.confidence < 0.40
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        ListItem(
            headlineContent = {
                Text(
                    doc.filename, fontFamily = FontFamily.Monospace,
                    maxLines = 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("pending_name_${doc.id}")
                )
            },
            supportingContent = {
                when {
                    unreadable -> {
                        // Could-not-read state (wireframe screen 11):
                        // images and PDFs both went through OCR and gave
                        // nothing — say so and offer Rescan / Name
                        // manually below. Other files (rare Office types
                        // without extractable text) are named from the
                        // file name.
                        Text(
                            when {
                                isImage -> "No text found — photo may be blurry."
                                isPdf -> "No text found in the first ${com.dzianisv.docsapp.core.Ocr.PDF_PAGE_CAP} pages — it may be handwriting or scanned images."
                                else -> "Named from the file name — tap Edit name to adjust."
                            }
                        )
                    }
                    lowConfidence -> {
                        Text(
                            "Low confidence — this name is a guess. Check it, or name it yourself.",
                            modifier = Modifier.testTag("low_confidence_${doc.id}")
                        )
                    }
                    else -> {
                        Text("Confidence ${(doc.confidence * 100).toInt()}% · ${doc.category}")
                    }
                }
            },
            leadingContent = {
                thumbnail?.let {
                    Image(
                        it.asImageBitmap(), contentDescription = "Document preview",
                        modifier = Modifier.height(56.dp), contentScale = ContentScale.Fit
                    )
                }
            },
            trailingContent = {
                Column {
                    IconButton(onClick = { vm.accept(doc) }, modifier = Modifier.testTag("accept_${doc.id}")) {
                        Icon(Icons.Filled.Check, contentDescription = "Accept")
                    }
                    IconButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("delete_${doc.id}")) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete")
                    }
                }
            }
        )
        if (confirmDelete) {
            // Delete confirm (wireframe screen 11) — pending docs get
            // the same confirm as library docs (v0.1.12).
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete document?") },
                text = {
                    Text("Delete ${doc.filename}? The copy DocsApp made for processing is removed; the original file on your phone stays.")
                },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = false; vm.deletePending(doc) }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                }
            )
        }
        if (unreadable || lowConfidence) {
            androidx.compose.foundation.layout.Row(Modifier.padding(start = 16.dp)) {
                TextButton(
                    onClick = { vm.reprocess(doc) },
                    modifier = Modifier.testTag("reprocess_${doc.id}")
                ) { Text("Rescan") }
                TextButton(
                    onClick = { vm.nameManually(doc) },
                    modifier = Modifier.testTag("manual_${doc.id}")
                ) { Text("Name manually") }
            }
        }
        androidx.compose.foundation.layout.Row {
            if (isSignable(doc)) {
                TextButton(
                    onClick = { onSign(doc) },
                    modifier = Modifier.padding(start = 16.dp).testTag("sign_${doc.id}")
                ) { Text("Sign") }
            }
            TextButton(
                onClick = { onEdit(doc) },
                modifier = Modifier.testTag("edit_name_${doc.id}")
            ) { Text("Edit name") }
        }
        // Category picker = ONE drop-down (v0.1.16, Den: "Poor design.
        // We have use drop-down box."): the 15-chip grid ate four rows
        // under every proposal. A single selector row shows the current
        // category; the menu lists the rest.
        var categoryExpanded by remember(doc.id) { mutableStateOf(false) }
        ExposedDropdownMenuBox(
            expanded = categoryExpanded,
            onExpandedChange = { categoryExpanded = it },
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = doc.category,
                onValueChange = {},
                readOnly = true,
                label = { Text("Category") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                modifier = Modifier.menuAnchor().fillMaxWidth()
                    .testTag("category_dropdown_${doc.id}")
            )
            ExposedDropdownMenu(
                expanded = categoryExpanded,
                onDismissRequest = { categoryExpanded = false }
            ) {
                Categories.ALL.forEach { category ->
                    DropdownMenuItem(
                        text = { Text(category) },
                        onClick = {
                            vm.setCategory(doc, category)
                            categoryExpanded = false
                        },
                        modifier = Modifier.testTag("category_option_$category")
                    )
                }
            }
        }
    }
}

@Composable
fun ExplorerScreen(
    vm: AppViewModel,
    onSign: (DocEntity) -> Unit,
    onViewDoc: (DocEntity) -> Unit,
    onEdit: (DocEntity) -> Unit
) {
    // Search covers the WHOLE index (v0.1.14): until now only ACCEPTED
    // docs were searched, so a processed document sitting in the Inbox
    // was invisible to search — the index looked empty until every doc
    // had been manually accepted.
    val accepted by vm.indexed.collectAsState()
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var year by remember { mutableStateOf<String?>(null) }
    var amountSort by remember { mutableStateOf(false) }
    val years = remember(accepted) {
        accepted.mapNotNull { it.isoDate?.take(4) }.distinct().sortedDescending()
    }
    val searching = query.isNotBlank()
    val yearFilter = year
    val filtered = accepted.filter { doc ->
        (category == null || doc.category == category) &&
            (yearFilter == null || doc.isoDate?.startsWith(yearFilter) == true) &&
            (!searching || com.dzianisv.docsapp.core.Snippet.matchesAll(
                query, doc.filename, doc.ocrText, doc.issuer, doc.category, doc.isoDate, doc.amount
            ))
    }.let { list ->
        if (amountSort) {
            list.sortedByDescending {
                it.amount?.replace(Regex("[^0-9.]"), "")?.toDoubleOrNull() ?: -1.0
            }
        } else {
            list
        }
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search documents") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("search_field")
        )
        LazyRow(Modifier.padding(horizontal = 16.dp)) {
            items(Categories.ALL) { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = if (category == cat) null else cat },
                    label = { Text(cat) },
                    colors = sketchChipColors(),
                    border = sketchChipBorder(),
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
        }
        LazyRow(Modifier.padding(horizontal = 16.dp)) {
            items(years) { y ->
                FilterChip(
                    selected = year == y,
                    onClick = { year = if (year == y) null else y },
                    label = { Text(y) },
                    colors = sketchChipColors(),
                    border = sketchChipBorder(),
                    modifier = Modifier.padding(end = 4.dp).testTag("year_$y")
                )
            }
            item {
                FilterChip(
                    selected = amountSort,
                    onClick = { amountSort = !amountSort },
                    label = { Text("Amount") },
                    colors = sketchChipColors(),
                    border = sketchChipBorder(),
                    modifier = Modifier.padding(end = 4.dp).testTag("sort_amount")
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (searching) {
                item {
                    // Wireframe screen 10: the count line says what was searched.
                    ListItem(
                        headlineContent = {
                            Text(
                                "${filtered.size} results · searched OCR text + fields of ${accepted.size} docs",
                                modifier = Modifier.testTag("search_count")
                            )
                        }
                    )
                }
            }
            if (filtered.isEmpty()) {
                item {
                    if (searching) {
                        // No-match state (wireframe screen 10).
                        ListItem(
                            headlineContent = { Text("Nothing found for '$query'") },
                            supportingContent = { Text("Try fewer words, or Rescan.") },
                            modifier = Modifier.testTag("search_empty")
                        )
                        OutlinedButton(
                            border = SketchBorder,
                            onClick = { vm.discoverNew() },
                            modifier = Modifier.padding(horizontal = 16.dp).testTag("search_rescan")
                        ) { Text("Rescan") }
                    } else {
                        ListItem(headlineContent = { Text("No documents yet") })
                    }
                }
            }
            items(filtered, key = { it.id }) { doc ->
                val snippet = if (searching) {
                    com.dzianisv.docsapp.core.Snippet.around(doc.ocrText, query)
                } else {
                    null
                }
                ListItem(
                    headlineContent = { Text(doc.filename, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("explorer_name_${doc.id}")) },
                    supportingContent = {
                        Column {
                            Text(
                                listOfNotNull(
                                    if (doc.status == DocEntity.STATUS_PENDING) "In inbox" else null,
                                    doc.isoDate, doc.issuer, doc.amount?.let { "$$it" }
                                ).joinToString(" · ")
                            )
                            if (snippet != null) {
                                Text(snippet, modifier = Modifier.testTag("snippet_${doc.id}"))
                            }
                        }
                    },
                    modifier = Modifier
                        .clickable { onViewDoc(doc) }
                        .testTag("explorer_item_${doc.id}")
                )
                androidx.compose.foundation.layout.Row {
                    TextButton(
                        onClick = { openDoc(context, doc) },
                        modifier = Modifier.padding(start = 16.dp)
                    ) { Text("Open") }
                    if (isSignable(doc)) {
                        TextButton(
                            onClick = { onSign(doc) },
                            modifier = Modifier.testTag("sign_explorer_${doc.id}")
                        ) { Text("Sign") }
                    }
                    TextButton(
                        onClick = { onEdit(doc) },
                        modifier = Modifier.testTag("rename_explorer_${doc.id}")
                    ) { Text("Rename") }
                    var confirmDelete by remember { mutableStateOf(false) }
                    TextButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.testTag("delete_explorer_${doc.id}")
                    ) { Text("Delete") }
                    if (confirmDelete) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { confirmDelete = false },
                            title = { Text("Delete document?") },
                            text = { Text("${doc.filename} will be removed from the index and the library copy deleted. This cannot be undone.") },
                            confirmButton = {
                                TextButton(onClick = { confirmDelete = false; vm.deleteAccepted(doc) }) { Text("Delete") }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Signing stamps a bitmap page, so it only exists for PDFs and
 * images. Office/text documents get NO Sign button anywhere (a dead
 * control that opened a screen stuck on "Loading page…" was the
 * v0.1.14 smoke failure: Explorer's first Sign belonged to a .docx).
 */
private fun isSignable(doc: DocEntity): Boolean {
    val name = doc.filename.lowercase()
    return name.endsWith(".pdf") || name.endsWith(".png") || name.endsWith(".jpg") ||
        name.endsWith(".jpeg") || name.endsWith(".webp")
}

private fun openDoc(context: android.content.Context, doc: DocEntity) {
    try {
        val uri: Uri
        val mime: String
        if (doc.uriString.startsWith("content://")) {
            uri = Uri.parse(doc.uriString)
            mime = context.contentResolver.getType(uri) ?: "*/*"
        } else {
            val file = File(doc.uriString)
            uri = FileProvider.getUriForFile(context, "com.dzianisv.docsapp.fileprovider", file)
            mime = when (file.extension.lowercase()) {
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                else -> "*/*"
            }
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        // No viewer installed or file gone — nothing else to do in the MVP.
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel, onDrawSignature: () -> Unit, signatureVersion: Int) {
    val key by vm.geminiKey.collectAsState()
    val geminiKeyRejected by vm.geminiKeyRejected.collectAsState()
    val folder by vm.folderUri.collectAsState()
    val lastScanCount by vm.lastScanCount.collectAsState()
    val purgedPhotos by vm.purgedPhotosCount.collectAsState()
    val purgedText by vm.purgedTextCount.collectAsState()
    val pendingDocs by vm.pending.collectAsState()
    val acceptedDocs by vm.accepted.collectAsState()
    val failedDocs by vm.failedFound.collectAsState()
    val processingState by vm.processing.collectAsState()
    val context = LocalContext.current
    var keyText by remember(key) { mutableStateOf(key) }

    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { /* folder still usable this session */ }
            vm.saveFolder(uri.toString())
        }
    }

    val signature = remember(signatureVersion) { vm.signatureBitmap() }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
        item {
            // Documents-only discovery (v0.1.7): the last scan result is
            // stated here, never silent — documents counted, photos not.
            ListItem(
                headlineContent = { Text("Documents on this phone") },
                supportingContent = {
                    Text(
                        if (lastScanCount >= 0) {
                            "Last scan: $lastScanCount documents. Photos, screenshots and plain text files are not documents and are never listed."
                        } else {
                            "Not scanned yet. Photos, screenshots and plain text files are not documents and are never listed."
                        }
                    )
                },
                // The tag sits on the ListItem itself: ListItem merges
                // its descendants' semantics, which swallows child tags.
                modifier = Modifier.testTag("settings_scan_result")
            )
            OutlinedButton(
                border = SketchBorder,
                onClick = { vm.rescan(manual = true) },
                modifier = Modifier.fillMaxWidth().testTag("settings_rescan_button")
            ) { Text("Rescan phone for documents") }
            // Pipeline counts (v0.1.14): found / awaiting review / in
            // library / could not read — plus live progress while the
            // queue runs. Silent non-processing was the defect; the
            // numbers are always on this screen.
            val couldNotRead = pendingDocs.count { it.ocrText.isBlank() } + failedDocs.size
            ListItem(
                headlineContent = { Text("Index") },
                supportingContent = {
                    Text(
                        "Found ${if (lastScanCount >= 0) lastScanCount else 0} · " +
                            "Awaiting review ${pendingDocs.size} · " +
                            "In library ${acceptedDocs.size} · " +
                            "Could not read $couldNotRead" +
                            if (processingState.active) {
                                " · Processing ${processingState.done} of ${processingState.total}…"
                            } else {
                                ""
                            }
                    )
                },
                modifier = Modifier.testTag("settings_pipeline_counts")
            )
            if (purgedPhotos > 0) {
                ListItem(
                    headlineContent = { Text("Photos removed from the index") },
                    supportingContent = {
                        Text(
                            "$purgedPhotos photo(s) that were indexed as documents were removed by the documents-only update. The original files on your phone were not touched."
                        )
                    },
                    modifier = Modifier.testTag("settings_purge_note")
                )
            }
            if (purgedText > 0) {
                ListItem(
                    headlineContent = { Text("Text files removed from the index") },
                    supportingContent = {
                        Text(
                            "$purgedText text file(s) (.txt/.csv) that were indexed as documents were removed — plain text files are not documents. The original files on your phone were not touched."
                        )
                    },
                    modifier = Modifier.testTag("settings_text_purge_note")
                )
            }
        }
        item {
            ListItem(
                headlineContent = { Text("Signature") },
                supportingContent = { Text(if (signature == null) "No signature saved yet." else "Signature saved. It can be stamped on any document.") }
            )
            signature?.let {
                Image(
                    it.asImageBitmap(), contentDescription = "Saved signature",
                    modifier = Modifier.fillMaxWidth().height(80.dp), contentScale = ContentScale.Fit
                )
            }
            OutlinedButton(
                border = SketchBorder,
                onClick = onDrawSignature,
                modifier = Modifier.fillMaxWidth().testTag("draw_signature_button")
            ) { Text(if (signature == null) "Draw signature" else "Replace signature") }
            val sigGalleryLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) vm.saveSignatureFromGallery(uri) }
            OutlinedButton(
                border = SketchBorder,
                onClick = { sigGalleryLauncher.launch(arrayOf("image/*")) },
                modifier = Modifier.fillMaxWidth().testTag("pick_signature_button")
            ) { Text("Pick signature image") }
        }
        item {
            ListItem(
                headlineContent = { Text("Gemini API key (optional)") },
                supportingContent = {
                    Text("AI naming works out of the box via the DocsApp AI service. Paste your own free Google AI Studio key to call Gemini Flash-Lite directly instead. If AI is unavailable, on-device rules are used.")
                }
            )
            if (geminiKeyRejected) {
                ListItem(
                    headlineContent = { Text("Your Gemini key was rejected") },
                    supportingContent = {
                        Text("Google rejected the key above, so names are being made on-device. Check the key and save it again, or clear it to use the DocsApp AI service.")
                    },
                    modifier = Modifier.testTag("settings_key_rejected")
                )
            }
            OutlinedTextField(
                value = keyText,
                onValueChange = { keyText = it },
                label = { Text("API key") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("gemini_key_field")
            )
            Button(
                onClick = { vm.saveGeminiKey(keyText) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save key") }
            val aiServiceEnabled by vm.aiServiceEnabled.collectAsState()
            ListItem(
                headlineContent = { Text("DocsApp AI service") },
                supportingContent = {
                    Text("Refines names via the DocsApp AI service (document text goes to our stateless naming service and Google Gemini). Turn off to name documents only on this phone.")
                },
                trailingContent = {
                    Switch(
                        checked = aiServiceEnabled,
                        onCheckedChange = { vm.setAiServiceEnabled(it) },
                        modifier = Modifier.testTag("ai_service_switch")
                    )
                }
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Library folder") },
                supportingContent = {
                    Text(folder ?: "App library (default). Choose a folder to save accepted documents there instead.")
                }
            )
            OutlinedButton(
                border = SketchBorder,
                onClick = { folderLauncher.launch(null) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Text("Choose folder")
            }
            if (folder != null) {
                TextButton(onClick = { vm.saveFolder(null) }) { Text("Use app library") }
            }
        }
    }
}

// ---------------- Permission helpers ----------------

private fun imagesPermission(): String =
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        android.Manifest.permission.READ_MEDIA_IMAGES
    } else {
        android.Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun hasImagesPermission(context: android.content.Context): Boolean =
    androidx.core.content.ContextCompat.checkSelfPermission(context, imagesPermission()) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

private fun hasAllFilesAccess(): Boolean =
    android.os.Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager()

private fun openAllFilesSettings(context: android.content.Context) {
    try {
        val intent = Intent(
            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        context.startActivity(intent)
    } catch (e: Exception) {
        try {
            context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        } catch (e2: Exception) { /* no settings screen — the step can be skipped */ }
    }
}

private fun hasAnyAccess(context: android.content.Context, folder: String?): Boolean =
    hasImagesPermission(context) || hasAllFilesAccess() || folder != null

// ---------------- First-launch onboarding ----------------

/**
 * One screen, stock components. Step 1: images permission (the runtime
 * dialog). Step 2: All files access for PDFs/other-app files (a Settings
 * trip, skippable). A SAF folder pick is offered at every step as the
 * no-permission fallback. Finishing — by grant, folder, or the explicit
 * continue button — lands on the Home grid, which rescans immediately.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val folder by vm.folderUri.collectAsState()
    var imagesGranted by remember { mutableStateOf(hasImagesPermission(context)) }
    var allFiles by remember { mutableStateOf(hasAllFilesAccess()) }
    var skipAllFiles by remember { mutableStateOf(false) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                imagesGranted = hasImagesPermission(context)
                allFiles = hasAllFilesAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        imagesGranted = granted || hasImagesPermission(context)
    }
    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { /* folder still usable this session */ }
            vm.saveFolder(uri.toString())
        }
    }

    Scaffold(
        topBar = { TopAppBar(colors = sketchTopAppBarColors(), title = { Text("DocsApp") }) }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
                .testTag("onboarding_screen")
        ) {
            ListItem(
                headlineContent = { Text("Your documents, already on this phone") },
                supportingContent = {
                    Text("DocsApp lists the document files already on this phone — PDFs and Office documents — automatically, in a grid. Photos, screenshots and plain text files are not documents and are never listed. It needs permission to see your files.")
                }
            )
            when {
                !imagesGranted -> {
                    Text("Step 1 of 2: allow access to your files.")
                    Button(
                        onClick = { permissionLauncher.launch(imagesPermission()) },
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_allow")
                    ) { Text("Allow access to documents") }
                }
                !allFiles && !skipAllFiles -> {
                    Text("Step 2 of 2: PDFs and files from other apps need All files access. This opens Settings — switch on \"Allow access to manage all files\", then come back.")
                    Button(
                        onClick = { openAllFilesSettings(context) },
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_all_files")
                    ) { Text("Allow access to PDFs and other files") }
                    TextButton(onClick = { skipAllFiles = true }) { Text("Skip this step") }
                }
                else -> {
                    Text("You are ready. Your documents will appear in the grid.")
                    Button(
                        onClick = { vm.setOnboardingDone(true) },
                        modifier = Modifier.fillMaxWidth().testTag("onboarding_finish")
                    ) { Text("See my documents") }
                }
            }
            OutlinedButton(
                border = SketchBorder,
                onClick = { folderLauncher.launch(null) },
                modifier = Modifier.fillMaxWidth().testTag("onboarding_pick_folder")
            ) { Text("Choose a folder instead") }
            if (folder != null) {
                Text("Folder chosen — its documents will be listed in the grid too.")
            }
            TextButton(
                onClick = { vm.setOnboardingDone(true) },
                modifier = Modifier.testTag("onboarding_skip")
            ) { Text("Continue without full access") }
        }
    }
}

// ---------------- Home grid ----------------

/**
 * THE home screen: a grid of the documents already on the phone
 * (MediaStore + picked folder), merged with the inbox and the library.
 * Rescans on entry and on every resume — new files appear with no
 * import step. Tapping a "New" card sends it to the rename flow.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: AppViewModel, goInbox: () -> Unit, onViewDoc: (DocEntity) -> Unit) {
    val gridItemsList by vm.gridItems.collectAsState()
    val folder by vm.folderUri.collectAsState()
    val context = LocalContext.current
    var resumeTick by remember { mutableStateOf(0) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                resumeTick++
                vm.rescan()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { vm.rescan() }

    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pageUris = scanResult?.pages?.map { it.imageUri } ?: emptyList()
            val pdfUri = scanResult?.pdf?.uri
            if (pageUris.isNotEmpty()) {
                // Wireframe screen 8: pages go to the review screen first.
                vm.beginScanReview(pageUris)
            } else if (pdfUri != null) {
                vm.ingestUris(listOf(pdfUri), DocEntity.SOURCE_SCAN)
                goInbox()
            }
        }
    }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.ingestUris(uris)
            goInbox()
        }
    }
    val folderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { /* folder still usable this session */ }
            vm.saveFolder(uri.toString())
            vm.rescan()
        }
    }

    val access = remember(resumeTick, folder) { hasAnyAccess(context, folder) }
    val busy by vm.busy.collectAsState()
    val processing by vm.processing.collectAsState()
    val proxyKeyDead by vm.proxyKeyDead.collectAsState()
    var sortMode by remember { mutableStateOf(0) } // 0 = Date, 1 = Name, 2 = Amount
    var listMode by remember { mutableStateOf(false) }
    val sortedItems = remember(gridItemsList, sortMode) {
        when (sortMode) {
            1 -> gridItemsList.sortedBy { it.name.lowercase() }
            2 -> gridItemsList.sortedByDescending {
                it.doc?.amount?.replace("$", "")?.replace(",", "")?.toDoubleOrNull() ?: -1.0
            }
            else -> gridItemsList
        }
    }
    // Search on the grid itself (wireframe screen 2, v0.1.12): before,
    // the Home grid had no search at all — search lived only in the
    // Explorer tab, so the first screen Den sees could not be searched.
    // Matches the file name for every item, plus OCR text and fields
    // for items already in the index.
    var homeQuery by remember { mutableStateOf("") }
    val searching = homeQuery.isNotBlank()
    val displayItems = remember(sortedItems, homeQuery) {
        if (!searching) {
            sortedItems
        } else {
            val q = homeQuery.trim()
            sortedItems.filter { item ->
                item.name.contains(q, ignoreCase = true) ||
                    item.doc?.let { doc ->
                        com.dzianisv.docsapp.core.Snippet.matchesAll(
                            q, doc.filename, doc.ocrText, doc.issuer,
                            doc.category, doc.isoDate, doc.amount
                        )
                    } == true
            }
        }
    }
    // Long-press delete (PRD: the grid carries a delete option).
    var longPressed by remember { mutableStateOf<GridItem?>(null) }
    fun openItem(item: GridItem) {
        val doc = item.doc
        when {
            doc != null && doc.status == DocEntity.STATUS_ACCEPTED -> onViewDoc(doc)
            doc != null -> goInbox()
            item.found != null -> {
                vm.ingestFound(item.found)
                goInbox()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (proxyKeyDead) {
            // AI revocation state (v0.1.16, app-builder §13): the
            // proxy's server-side key is dead. Naming keeps working
            // on-device; this prompt is non-blocking and links to the
            // store listing, because the fix arrives as an app update
            // (or a server-side key rotation, which clears this state
            // on the next successful refinement).
            Column(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("ai_update_prompt")
            ) {
                ListItem(
                    headlineContent = { Text("AI naming is unavailable") },
                    supportingContent = {
                        Text("Documents are still named on this phone. Update DocsApp to restore AI naming.")
                    }
                )
                Button(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(com.dzianisv.docsapp.core.AiProxy.PLAY_URL)
                                )
                            )
                        } catch (e: Exception) { /* no browser — prompt stays visible */ }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("ai_update_button")
                ) { Text("Update DocsApp") }
            }
        }
        androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Button(
                onClick = {
                    val options = GmsDocumentScannerOptions.Builder()
                        .setGalleryImportAllowed(true)
                        .setPageLimit(20)
                        .setResultFormats(
                            GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
                            GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
                        )
                        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                        .build()
                    val activity = context as Activity
                    GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
                        .addOnSuccessListener { intentSender ->
                            scanLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                        }
                },
                modifier = Modifier.testTag("home_scan_button")
            ) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null)
                Text("Scan")
            }
            OutlinedButton(
                border = SketchBorder,
                onClick = { pickLauncher.launch(IMPORT_MIMES) },
                modifier = Modifier.padding(start = 8.dp).testTag("home_import_button")
            ) { Text("Import") }
            OutlinedButton(
                border = SketchBorder,
                onClick = { vm.rescan(manual = true) },
                modifier = Modifier.padding(start = 8.dp).testTag("home_rescan_button")
            ) { Text("Rescan") }
        }
        // Wireframe screen 2: the search bar sits on the grid itself.
        OutlinedTextField(
            value = homeQuery,
            onValueChange = { homeQuery = it },
            label = { Text("Search in docs — text, issuer, amount") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .testTag("home_search_field")
        )
        // Wireframe screen 2: count line, sort control, grid/list toggle.
        androidx.compose.foundation.layout.Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            if (searching) {
                Text(
                    "${displayItems.size} results for '$homeQuery'",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("home_search_count")
                )
            } else {
                Text(
                    "${sortedItems.size} docs · auto-scanned",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("home_count")
                )
            }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            IconButton(onClick = { listMode = false }, modifier = Modifier.testTag("home_view_grid")) {
                Icon(Icons.Filled.GridView, contentDescription = "Grid view")
            }
            IconButton(onClick = { listMode = true }, modifier = Modifier.testTag("home_view_list")) {
                Icon(Icons.Filled.ViewList, contentDescription = "List view")
            }
        }
        LazyRow(Modifier.padding(horizontal = 16.dp)) {
            item {
                Text("Sort:", modifier = Modifier.padding(end = 8.dp, top = 10.dp))
            }
            items(listOf("Date", "Name", "Amount")) { label ->
                val mode = listOf("Date", "Name", "Amount").indexOf(label)
                FilterChip(
                    selected = sortMode == mode,
                    onClick = { sortMode = mode },
                    label = { Text(label) },
                    colors = sketchChipColors(),
                    border = sketchChipBorder(),
                    modifier = Modifier.padding(end = 4.dp).testTag("sort_" + label.lowercase())
                )
            }
        }
        if (busy) {
            // Processing state (wireframe screen 11): the auto-processing
            // queue is working through the phone's documents — say how
            // far it is and on what, never just spin (v0.1.14).
            ListItem(
                headlineContent = { Text("Reading text…") },
                supportingContent = {
                    Text(
                        if (processing.active && processing.total > 0) {
                            "Processing ${minOf(processing.done + 1, processing.total)} of ${processing.total}" +
                                (processing.currentName?.let { " — $it" } ?: "")
                        } else {
                            "OCR is running on a document. It will appear here when ready."
                        },
                        modifier = Modifier.testTag("processing_counts")
                    )
                },
                modifier = Modifier.testTag("processing_state")
            )
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (searching && displayItems.isEmpty()) {
            // Home search no-match state (wireframe screens 2 + 10).
            ListItem(
                headlineContent = { Text("Nothing found for '$homeQuery'") },
                supportingContent = { Text("Try fewer words, or Rescan.") },
                modifier = Modifier.testTag("home_search_empty")
            )
        }
        if (gridItemsList.isEmpty()) {
            ListItem(
                headlineContent = {
                    Text(
                        if (access) {
                            // Truly empty state (wireframe screen 11).
                            "No documents found on this phone yet."
                        } else {
                            // Permission denied state (wireframe screen 11).
                            "Permission needed to list your documents"
                        }
                    )
                },
                supportingContent = {
                    Text(
                        if (access) {
                            "Scan a document to get started — it will be named and indexed automatically."
                        } else {
                            "The document files on this phone (PDFs, Office documents) are hidden until you grant access or pick a folder. The grid is never silently empty."
                        }
                    )
                }
            )
            if (!access) {
                androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 16.dp)) {
                    Button(
                        onClick = { vm.setOnboardingDone(false) },
                        modifier = Modifier.testTag("home_grant_button")
                    ) { Text("Grant access") }
                    OutlinedButton(
                        border = SketchBorder,
                        onClick = { folderLauncher.launch(null) },
                        modifier = Modifier.padding(start = 8.dp).testTag("home_pick_folder_button")
                    ) { Text("Choose folder") }
                }
            }
        }
        if (listMode) {
            LazyColumn(Modifier.fillMaxSize().testTag("home_list")) {
                items(displayItems, key = { it.key }) { item ->
                    val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
                        value = withContext(Dispatchers.IO) {
                            AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
                        }
                    }
                    ListItem(
                        headlineContent = { Text(item.name, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                        supportingContent = { Text(item.label) },
                        leadingContent = {
                            thumbnail?.let {
                                Image(
                                    it.asImageBitmap(), contentDescription = "Document preview",
                                    modifier = Modifier.height(56.dp), contentScale = ContentScale.Fit
                                )
                            }
                        },
                        modifier = Modifier
                            .combinedClickable(
                                onClick = { openItem(item) },
                                onLongClick = { longPressed = item }
                            )
                            .testTag("grid_" + item.name)
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().testTag("home_grid")
            ) {
                gridItems(displayItems, key = { it.key }) { item ->
                    GridCard(item, vm, onClick = { openItem(item) }, onLongClick = { longPressed = item })
                }
            }
        }
        // Long-press delete (PRD: grid/list with a delete option;
        // wireframe screen 11: delete is always confirmed). An indexed
        // doc is deleted from the index (+ library copy for accepted);
        // an unprocessed phone file is only removed from the grid —
        // its file on the phone is never touched.
        longPressed?.let { item ->
            val doc = item.doc
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { longPressed = null },
                title = { Text("Delete document?") },
                text = {
                    Text(
                        when {
                            doc != null && doc.status == DocEntity.STATUS_ACCEPTED ->
                                "Delete ${item.name} from the library and the index? This cannot be undone."
                            doc != null ->
                                "Delete ${item.name}? The copy DocsApp made for processing is removed; the original file on your phone stays."
                            else ->
                                "Remove ${item.name} from the grid? The file itself stays on your phone — it just stops being listed."
                        }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        longPressed = null
                        when {
                            doc != null && doc.status == DocEntity.STATUS_ACCEPTED ->
                                vm.deleteAccepted(doc)
                            doc != null -> vm.deletePending(doc)
                            item.found != null -> vm.hideFound(item.found)
                        }
                    }) { Text(if (doc != null) "Delete" else "Remove") }
                },
                dismissButton = {
                    TextButton(onClick = { longPressed = null }) { Text("Cancel") }
                },
                modifier = Modifier.testTag("grid_delete_dialog")
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GridCard(item: GridItem, vm: AppViewModel, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
        value = withContext(Dispatchers.IO) {
            AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
        }
    }
    OutlinedCard(
        border = SketchBorder,
        modifier = Modifier.padding(6.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("grid_" + item.name)
    ) {
        Column(Modifier.padding(8.dp)) {
            val thumb = thumbnail
            if (thumb != null) {
                // Letterboxed on white (v0.1.12): the page is shown
                // whole, like a sheet of paper in its frame. Crop filled
                // the frame with the page's middle band — for a normal
                // document page (text at the top) the card photographed
                // as a blank white box in the v0.1.11 smoke screenshots.
                Image(
                    thumb.asImageBitmap(), contentDescription = "Document preview",
                    modifier = Modifier.fillMaxWidth().height(110.dp).background(PaperWhite),
                    contentScale = ContentScale.Fit
                )
            } else {
                Icon(
                    Icons.Filled.ReceiptLong, contentDescription = null,
                    modifier = Modifier.height(48.dp)
                )
            }
            Text(
                item.name,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp)
            )
            Text(item.label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

// ---------------- Signature pad ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignaturePadScreen(vm: AppViewModel, onDone: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<androidx.compose.ui.geometry.Offset>>() }
    var current by remember { mutableStateOf<List<androidx.compose.ui.geometry.Offset>>(emptyList()) }
    var canvasSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val ink = MaterialTheme.colorScheme.onSurface
    Scaffold(
        topBar = { TopAppBar(colors = sketchTopAppBarColors(), title = { Text("Draw signature") }) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("Sign with your finger or stylus, then Save. The signature is stored on this device and reused for every document.")
            androidx.compose.material3.Surface(
                color = PaperWhite,
                border = SketchBorder,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
                modifier = Modifier.fillMaxWidth().height(280.dp).padding(vertical = 16.dp)
            ) {
                androidx.compose.foundation.Canvas(
                    modifier = Modifier.fillMaxSize()
                        .onSizeChanged { canvasSize = it }
                        .testTag("signature_pad")
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset -> current = listOf(offset) },
                                onDrag = { change, _ -> current = current + change.position },
                                onDragEnd = {
                                    if (current.isNotEmpty()) strokes.add(current)
                                    current = emptyList()
                                }
                            )
                        }
                ) {
                    for (stroke in strokes + listOf(current)) {
                        if (stroke.size > 1) {
                            val path = androidx.compose.ui.graphics.Path()
                            path.moveTo(stroke[0].x, stroke[0].y)
                            for (point in stroke.drop(1)) path.lineTo(point.x, point.y)
                            drawPath(path, color = ink, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 6f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                        } else if (stroke.size == 1) {
                            drawCircle(color = ink, radius = 3f, center = stroke[0])
                        }
                    }
                }
            }
            val galleryLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    vm.saveSignatureFromGallery(uri)
                    onDone()
                }
            }
            OutlinedButton(
                border = SketchBorder,
                onClick = { galleryLauncher.launch(arrayOf("image/*")) },
                modifier = Modifier.fillMaxWidth().testTag("signature_gallery")
            ) { Text("Pick signature from gallery") }
            androidx.compose.foundation.layout.Row {
                OutlinedButton(border = SketchBorder, onClick = { strokes.clear(); current = emptyList() }, modifier = Modifier.testTag("signature_clear")) { Text("Clear") }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
            Button(
                onClick = {
                    if (strokes.isNotEmpty() && canvasSize.width > 0) {
                        vm.saveSignature(renderSignature(strokes, canvasSize))
                    }
                    onDone()
                },
                modifier = Modifier.fillMaxWidth().testTag("signature_save")
            ) { Text("Save signature") }
        }
    }
}

private fun renderSignature(strokes: List<List<androidx.compose.ui.geometry.Offset>>, size: androidx.compose.ui.unit.IntSize): Bitmap {
    val width = 1200
    val height = (1200f * size.height / size.width).toInt().coerceAtLeast(100)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.BLACK
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 10f
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        isAntiAlias = true
    }
    val sx = width.toFloat() / size.width
    val sy = height.toFloat() / size.height
    for (stroke in strokes) {
        if (stroke.size < 2) continue
        val path = android.graphics.Path()
        path.moveTo(stroke[0].x * sx, stroke[0].y * sy)
        for (point in stroke.drop(1)) path.lineTo(point.x * sx, point.y * sy)
        canvas.drawPath(path, paint)
    }
    return bitmap
}

// ---------------- Sign screen ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignScreen(
    vm: AppViewModel,
    doc: DocEntity,
    signatureVersion: Int,
    onNeedSignature: () -> Unit,
    onBack: () -> Unit
) {
    val page by produceState<Bitmap?>(initialValue = null, doc.id) {
        value = vm.loadPageBitmap(doc)
    }
    val signature = remember(signatureVersion) { vm.signatureBitmap() }
    var cx by remember { mutableStateOf(0.78f) }
    var cy by remember { mutableStateOf(0.88f) }
    var widthFrac by remember { mutableStateOf(0.3f) }
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(), 
                title = { Text("Sign document") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("Back") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            ListItem(
                headlineContent = { Text(doc.filename, fontFamily = FontFamily.Monospace) },
                supportingContent = { Text("The signed copy is saved next to the original; the original is not changed.") }
            )
            val pageBitmap = page
            if (!isSignable(doc)) {
                // Defensive: the Sign buttons are hidden for these
                // types, but never sit on "Loading page…" forever.
                Text("This file type can't be signed in the app yet — signing works on PDFs and scanned images.")
            } else if (pageBitmap == null) {
                Text("Loading page…")
            } else {
                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxWidth()
                        .aspectRatio(pageBitmap.width.toFloat() / pageBitmap.height)
                        .onSizeChanged { boxSize = it }
                ) {
                    Image(pageBitmap.asImageBitmap(), contentDescription = "Document page", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    val sig = signature
                    if (sig != null && boxSize.width > 0) {
                        val sigWidthPx = boxSize.width * widthFrac
                        val sigHeightPx = sigWidthPx * sig.height / sig.width
                        Image(
                            sig.asImageBitmap(),
                            contentDescription = "Signature",
                            modifier = Modifier
                                .offset {
                                    androidx.compose.ui.unit.IntOffset(
                                        (cx * boxSize.width - sigWidthPx / 2).toInt(),
                                        (cy * boxSize.height - sigHeightPx / 2).toInt()
                                    )
                                }
                                .width(density.run { sigWidthPx.toDp() })
                                .aspectRatio(sig.width.toFloat() / sig.height)
                                .testTag("signature_overlay")
                                .pointerInput(boxSize) {
                                    detectDragGestures { _, dragAmount ->
                                        cx = (cx + dragAmount.x / boxSize.width).coerceIn(0f, 1f)
                                        cy = (cy + dragAmount.y / boxSize.height).coerceIn(0f, 1f)
                                    }
                                }
                        )
                    }
                }
            }
            if (signature == null) {
                Text("No signature saved yet.")
                Button(onClick = onNeedSignature, modifier = Modifier.fillMaxWidth().testTag("draw_signature_from_sign")) {
                    Text("Draw signature")
                }
            } else {
                Text("Signature size")
                androidx.compose.material3.Slider(
                    value = widthFrac,
                    onValueChange = { widthFrac = it },
                    valueRange = 0.15f..0.5f,
                    modifier = Modifier.testTag("signature_size")
                )
                Text("Drag the signature to position it.")
                Button(
                    onClick = {
                        vm.signDocument(doc, cx, cy, widthFrac)
                        onBack()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("apply_signature")
                ) { Text("Apply signature") }
            }
        }
    }
}

// ---------------- Scan review (wireframe screen 8) ----------------

private fun startScanner(context: android.content.Context, launch: (IntentSenderRequest) -> Unit) {
    val options = GmsDocumentScannerOptions.Builder()
        .setGalleryImportAllowed(true)
        .setPageLimit(20)
        .setResultFormats(
            GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
            GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
        )
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .build()
    val activity = context as Activity
    GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
        .addOnSuccessListener { intentSender -> launch(IntentSenderRequest.Builder(intentSender).build()) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanReviewScreen(vm: AppViewModel, onDone: () -> Unit) {
    val scanPages by vm.scanPages.collectAsState()
    val context = LocalContext.current
    var selectedId by remember { mutableStateOf<String?>(null) }
    val pages = scanPages ?: emptyList()
    val selected = pages.firstOrNull { it.id == selectedId } ?: pages.firstOrNull()
    val selectedIndex = if (selected != null) pages.indexOf(selected) else -1

    val retakeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && selected != null) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages?.map { it.imageUri } ?: emptyList()
            if (uris.isNotEmpty()) vm.replaceScanPage(selected.id, uris)
        }
    }
    val addLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = scanResult?.pages?.map { it.imageUri } ?: emptyList()
            if (uris.isNotEmpty()) vm.appendScanPages(uris)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(), 
                title = { Text("Review scan") },
                navigationIcon = {
                    TextButton(onClick = { vm.cancelScanReview() }) { Text("Back") }
                },
                actions = { Text("${pages.size} pages", Modifier.padding(end = 16.dp)) }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            if (selected == null) {
                Text("No pages in this scan.")
                return@Column
            }
            val preview by produceState<Bitmap?>(initialValue = null, selected.id, selected.filter, selected.filePath) {
                value = vm.scanPagePreview(selected)
            }
            val bmp = preview
            if (bmp != null) {
                Image(
                    bmp.asImageBitmap(), contentDescription = "Scanned page",
                    modifier = Modifier.fillMaxWidth().height(340.dp).testTag("review_preview"),
                    contentScale = ContentScale.Fit
                )
            } else {
                Text("Loading page…")
            }
            Text(
                "Page ${selectedIndex + 1} of ${pages.size} · auto-cropped by ML Kit",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp).testTag("review_page_label")
            )
            LazyRow {
                items(pages, key = { it.id }) { page ->
                    val thumb by produceState<Bitmap?>(initialValue = null, page.id, page.filter, page.filePath) {
                        value = vm.scanPagePreview(page, maxDim = 300)
                    }
                    OutlinedCard(
                        onClick = { selectedId = page.id },
                        border = SketchBorder,
                        modifier = Modifier.padding(end = 8.dp).testTag("review_thumb_${pages.indexOf(page)}")
                    ) {
                        Column(Modifier.padding(6.dp)) {
                            thumb?.let {
                                Image(
                                    it.asImageBitmap(), contentDescription = "Page ${pages.indexOf(page) + 1}",
                                    modifier = Modifier.width(52.dp).height(64.dp),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            Text(
                                "${pages.indexOf(page) + 1}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
            Text(
                "FILTER (THIS PAGE)",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
            )
            LazyRow {
                items(PageFilter.values().toList()) { filter ->
                    FilterChip(
                        selected = selected.filter == filter,
                        onClick = { vm.setScanPageFilter(selected.id, filter) },
                        colors = sketchChipColors(),
                        border = sketchChipBorder(),
                        label = {
                            Text(
                                when (filter) {
                                    PageFilter.ORIGINAL -> "Original"
                                    PageFilter.GRAYSCALE -> "Grayscale"
                                    PageFilter.BW -> "B&W"
                                }
                            )
                        },
                        modifier = Modifier.padding(end = 4.dp)
                            .testTag("filter_" + filter.name.lowercase())
                    )
                }
            }
            androidx.compose.foundation.layout.Row(Modifier.padding(top = 8.dp)) {
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { startScanner(context) { req -> retakeLauncher.launch(req) } },
                    modifier = Modifier.testTag("review_retake")
                ) { Text("Retake") }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { startScanner(context) { req -> addLauncher.launch(req) } },
                    modifier = Modifier.padding(start = 8.dp).testTag("review_add")
                ) { Text("Add page") }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { vm.deleteScanPage(selected.id) },
                    modifier = Modifier.padding(start = 8.dp).testTag("review_delete")
                ) { Text("Delete page") }
            }
            androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp)) {
                TextButton(
                    onClick = { vm.moveScanPage(selected.id, -1) },
                    modifier = Modifier.testTag("review_move_left")
                ) { Text("Move left") }
                TextButton(
                    onClick = { vm.moveScanPage(selected.id, 1) },
                    modifier = Modifier.testTag("review_move_right")
                ) { Text("Move right") }
            }
            Button(
                onClick = {
                    vm.finishScanReview()
                    onDone()
                },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("review_done")
            ) { Text("Done — name it") }
        }
    }
}

// ---------------- Edit name (wireframe screen 9) ----------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditNameScreen(vm: AppViewModel, doc: DocEntity, onBack: () -> Unit) {
    var category by remember(doc.id) { mutableStateOf(doc.category) }
    var date by remember(doc.id) { mutableStateOf(doc.isoDate ?: "") }
    var issuer by remember(doc.id) { mutableStateOf(doc.issuer ?: "") }
    var amount by remember(doc.id) { mutableStateOf(doc.amount ?: "") }
    var about by remember(doc.id) { mutableStateOf(doc.desc ?: "") }
    val ext = doc.filename.substringAfterLast('.', "pdf")
    var manualName by remember(doc.id) { mutableStateOf<String?>(null) }
    val built = remember(category, date, issuer, amount, about, ext, doc.sha256) {
        FilenameBuilder.build(
            category,
            date.ifBlank { null },
            issuer.ifBlank { null },
            amount.ifBlank { null },
            about.ifBlank { null },
            ext,
            seed = doc.sha256
        )
    }
    val name = manualName ?: built
    val error = FilenameBuilder.validate(name)
    var taken by remember(doc.id) { mutableStateOf(false) }
    LaunchedEffect(name) { taken = vm.nameTaken(name, doc.id) }

    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(), 
                title = { Text("Edit name") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("FILE NAME", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(
                value = name,
                onValueChange = { manualName = it },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().testTag("edit_filename"),
                singleLine = false
            )
            Text(
                when {
                    error != null -> "${name.length} / 80 characters · $error"
                    taken -> "${name.length} / 80 characters · a file with this name already exists"
                    else -> "${name.length} / 80 characters · valid name · no file with this name yet"
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp).testTag("edit_validity")
            )
            Text("CATEGORY", style = MaterialTheme.typography.labelLarge)
            // Drop-down, not chips (v0.1.16 — same fix as the Inbox):
            // one row showing the current category.
            var categoryExpanded by remember(doc.id) { mutableStateOf(false) }
            ExposedDropdownMenuBox(
                expanded = categoryExpanded,
                onExpandedChange = { categoryExpanded = it },
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                OutlinedTextField(
                    value = category,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                        .testTag("edit_category_dropdown")
                )
                ExposedDropdownMenu(
                    expanded = categoryExpanded,
                    onDismissRequest = { categoryExpanded = false }
                ) {
                    Categories.ALL.forEach { cat ->
                        DropdownMenuItem(
                            text = { Text(cat) },
                            onClick = {
                                category = cat
                                manualName = null
                                categoryExpanded = false
                            },
                            modifier = Modifier.testTag("edit_category_$cat")
                        )
                    }
                }
            }
            Text("FIELDS", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(
                value = date,
                onValueChange = { date = it; manualName = null },
                label = { Text("Date (YYYY-MM-DD)") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("edit_date"),
                singleLine = true
            )
            OutlinedTextField(
                value = issuer,
                onValueChange = { issuer = it; manualName = null },
                label = { Text("Issuer") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("edit_issuer"),
                singleLine = true
            )
            OutlinedTextField(
                value = amount,
                onValueChange = { amount = it; manualName = null },
                label = { Text("Amount") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("edit_amount"),
                singleLine = true
            )
            OutlinedTextField(
                value = about,
                onValueChange = { about = it; manualName = null },
                label = { Text("About") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("edit_about"),
                singleLine = true
            )
            Button(
                onClick = {
                    vm.applyEdit(doc, category, date, issuer, amount, about, name)
                    onBack()
                },
                enabled = error == null && !taken,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("edit_save")
            ) { Text("Save") }
        }
    }
}

// ---------------- Document view (wireframe screen 4) ----------------

private fun shareDoc(context: android.content.Context, doc: DocEntity) {
    try {
        val uri: Uri
        val mime: String
        if (doc.uriString.startsWith("content://")) {
            uri = Uri.parse(doc.uriString)
            mime = context.contentResolver.getType(uri) ?: "*/*"
        } else {
            val file = File(doc.uriString)
            uri = FileProvider.getUriForFile(context, "com.dzianisv.docsapp.fileprovider", file)
            mime = when (file.extension.lowercase()) {
                "pdf" -> "application/pdf"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                else -> "*/*"
            }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share document"))
    } catch (e: Exception) {
        // No app to share to — nothing else to do.
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocViewScreen(
    vm: AppViewModel,
    doc: DocEntity,
    onBack: () -> Unit,
    onSign: () -> Unit,
    onEdit: () -> Unit,
    onShowText: () -> Unit,
    onDeleted: () -> Unit
) {
    val context = LocalContext.current
    var pageCount by remember(doc.id) { mutableStateOf(1) }
    var pageIndex by remember(doc.id) { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(doc.id) { pageCount = vm.pageCount(doc).coerceAtLeast(1) }
    val pageBitmap by produceState<Bitmap?>(initialValue = null, doc.id, pageIndex) {
        value = vm.loadPageAt(doc, pageIndex)
            ?: withContext(Dispatchers.IO) {
                AppViewModel.loadAnyThumbnail(context, doc.uriString, doc.filename.endsWith(".pdf", true))
            }
    }
    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(), 
                title = { Text(doc.filename, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            val bmp = pageBitmap
            if (bmp != null) {
                Image(
                    bmp.asImageBitmap(), contentDescription = "Document page",
                    modifier = Modifier.fillMaxWidth().height(380.dp).testTag("doc_preview"),
                    contentScale = ContentScale.Fit
                )
            } else {
                Text("Preview unavailable for this file.")
            }
            if (pageCount > 1) {
                Text(
                    "Page ${pageIndex + 1} of $pageCount",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp).testTag("page_indicator")
                )
                LazyRow(Modifier.padding(top = 4.dp)) {
                    items(pageCount) { index ->
                        val thumb by produceState<Bitmap?>(initialValue = null, doc.id, index) {
                            value = vm.loadPageAt(doc, index)
                        }
                        OutlinedCard(
                            onClick = { pageIndex = index },
                            border = SketchBorder,
                            modifier = Modifier.padding(end = 8.dp).testTag("page_thumb_$index")
                        ) {
                            thumb?.let {
                                Image(
                                    it.asImageBitmap(), contentDescription = "Page ${index + 1}",
                                    modifier = Modifier.width(52.dp).height(64.dp),
                                    contentScale = ContentScale.Crop
                                )
                            } ?: Text("${index + 1}", Modifier.padding(12.dp))
                        }
                    }
                }
            }
            ListItem(
                headlineContent = { Text("Category ${doc.category} · Date ${doc.isoDate ?: "—"}") },
                supportingContent = {
                    // Friendly location (v0.1.12): the raw internal
                    // path / content URI is not user information.
                    val stored = if (doc.uriString.startsWith("content://")) {
                        "Library folder"
                    } else {
                        "App library"
                    }
                    Text(
                        "Issuer ${doc.issuer ?: "—"} · Amount ${doc.amount?.let { "$$it" } ?: "—"}" +
                            (if (doc.signed) " · Signed" else "") +
                            "\nStored: $stored · indexed for search"
                    )
                }
            )
            androidx.compose.foundation.layout.Row {
                if (isSignable(doc)) {
                    Button(onClick = onSign, modifier = Modifier.testTag("view_sign")) { Text("Sign") }
                }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { shareDoc(context, doc) },
                    modifier = Modifier.padding(start = 8.dp).testTag("view_share")
                ) { Text("Share") }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = { openDoc(context, doc) },
                    modifier = Modifier.padding(start = 8.dp).testTag("view_open")
                ) { Text("Open") }
            }
            androidx.compose.foundation.layout.Row(Modifier.padding(top = 8.dp)) {
                OutlinedButton(border = SketchBorder, onClick = onEdit, modifier = Modifier.testTag("view_rename")) { Text("Rename") }
                OutlinedButton(
                    border = SketchBorder,
                    onClick = onShowText,
                    modifier = Modifier.padding(start = 8.dp).testTag("view_text")
                ) { Text("View text") }
                TextButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.testTag("view_delete")
                ) { Text("Delete") }
            }
            if (confirmDelete) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text("Delete document?") },
                    text = { Text("Delete ${doc.filename} from the library and the index? This cannot be undone.") },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmDelete = false
                            vm.deleteAccepted(doc)
                            onDeleted()
                        }) { Text("Delete") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                    }
                )
            }
        }
    }
}

// ---------------- OCR text view ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocTextScreen(doc: DocEntity, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(), 
                title = { Text("Document text") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                doc.ocrText.ifBlank { "No text was extracted from this document." },
                modifier = Modifier.testTag("ocr_text")
            )
        }
    }
}
