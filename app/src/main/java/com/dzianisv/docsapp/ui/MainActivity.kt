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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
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
import kotlinx.coroutines.launch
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
        // Wireframes v5: TWO tabs only — 0 = Documents, 1 = Settings.
        // Scan is an action (the raised center button), not a tab.
        var tab by remember { mutableStateOf(0) }
        var selectionMode by remember { mutableStateOf(false) }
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
        // The scanner launcher is hoisted here (v0.1.21): the center
        // Scan button must work from ANY tab. A finished scan goes
        // straight into the pipeline — no scan-review screen — and
        // lands as a proposal in Needs review on Documents. Cancel /
        // non-OK does nothing: no state change, no message.
        val context = LocalContext.current
        val scanLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                val pageUris = scanResult?.pages?.map { it.imageUri } ?: emptyList()
                if (pageUris.isNotEmpty()) {
                    vm.ingestScannedPages(pageUris)
                    tab = 0
                } else {
                    scanResult?.pdf?.uri?.let {
                        vm.ingestUris(listOf(it), DocEntity.SOURCE_SCAN)
                        tab = 0
                    }
                }
            }
        }
        var documentsMenuOpen by remember { mutableStateOf(false) }
        val navColors = sketchNavItemColors()
        Scaffold(
            topBar = {
                TopAppBar(
                    colors = sketchTopAppBarColors(),
                    title = { Text(if (tab == 0) "Documents" else "Settings") },
                    actions = {
                        if (tab == 0) {
                            IconButton(
                                onClick = { documentsMenuOpen = true },
                                modifier = Modifier.testTag("documents_menu")
                            ) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Documents menu")
                            }
                            DropdownMenu(
                                expanded = documentsMenuOpen,
                                onDismissRequest = { documentsMenuOpen = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Rescan phone") },
                                    onClick = {
                                        documentsMenuOpen = false
                                        vm.rescan(manual = true)
                                    },
                                    modifier = Modifier.testTag("documents_menu_rescan")
                                )
                                DropdownMenuItem(
                                    text = { Text("Select multiple") },
                                    onClick = {
                                        documentsMenuOpen = false
                                        selectionMode = true
                                    },
                                    modifier = Modifier.testTag("documents_menu_select")
                                )
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = PaperWhite, tonalElevation = 0.dp) {
                    NavigationBarItem(colors = navColors,
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = {
                            // Wireframes v5, frame 2: the Documents tab
                            // carries its pending count as a badge.
                            BadgedBox(badge = {
                                if (pendingDocs.isNotEmpty()) {
                                    Badge(modifier = Modifier.testTag("documents_badge")) {
                                        Text("${pendingDocs.size}")
                                    }
                                }
                            }) {
                                Icon(Icons.Filled.Description, contentDescription = "Documents")
                            }
                        },
                        label = { Text("Documents") },
                        modifier = Modifier.testTag("tab_documents")
                    )
                    // Raised center Scan button (wireframes v5): a
                    // circular black 56dp button with a ring border,
                    // lifted above the bar, "Scan" label under it.
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .offset(y = (-14).dp)
                                .size(56.dp)
                                .testTag("scan_button")
                                .clickable {
                                    startScanner(context) { req -> scanLauncher.launch(req) }
                                }
                                .background(PaperWhite, CircleShape)
                                .border(2.dp, Ink, CircleShape)
                                .padding(4.dp)
                                .background(Ink, CircleShape)
                        ) {
                            Icon(
                                Icons.Filled.DocumentScanner,
                                contentDescription = "Scan",
                                tint = PaperWhite
                            )
                        }
                        Text(
                            "Scan",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.offset(y = (-10).dp)
                        )
                    }
                    NavigationBarItem(colors = navColors,
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                        modifier = Modifier.testTag("tab_settings")
                    )
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (tab) {
                    0 -> DocumentsScreen(
                        vm,
                        onViewDoc = { viewDoc = it },
                        onSign = { signTarget = it },
                        onEdit = { editTarget = it },
                        selectionMode = selectionMode,
                        onExitSelection = { selectionMode = false }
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

// ---------------- Documents (wireframes v5, frame 2) ----------------

/**
 * THE Documents tab (v0.1.21, wireframes v5): Home + Inbox + Explorer
 * merged into one screen. One search field covers the whole index
 * (Needs review proposals included); below it, the controls row, the
 * Needs review section (proposals are reviewed inline, on cards), and
 * the Library grid/list. Rescans on entry and on every resume — new
 * files appear with no import step.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DocumentsScreen(
    vm: AppViewModel,
    onViewDoc: (DocEntity) -> Unit,
    onSign: (DocEntity) -> Unit,
    onEdit: (DocEntity) -> Unit,
    selectionMode: Boolean,
    onExitSelection: () -> Unit
) {
    val gridItemsList by vm.gridItems.collectAsState()
    val pending by vm.pending.collectAsState()
    val indexed by vm.indexed.collectAsState()
    val folder by vm.folderUri.collectAsState()
    val busy by vm.busy.collectAsState()
    val processing by vm.processing.collectAsState()
    val proxyKeyDead by vm.proxyKeyDead.collectAsState()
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

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.ingestUris(uris) }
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

    var query by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf(0) } // 0 = Date, 1 = Name, 2 = Amount
    var listMode by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var categoryMenuOpen by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    var longPressed by remember { mutableStateOf<GridItem?>(null) }

    val searching = query.isNotBlank()

    // Search results: the WHOLE index (pending + accepted), every query
    // term matched against name / OCR text / fields, plus the category
    // filter. A pending hit is badged "In review" (the old Explorer hid
    // those docs entirely).
    val searchResults = remember(indexed, query, categoryFilter) {
        if (!searching) {
            emptyList()
        } else {
            indexed.filter { doc ->
                (categoryFilter == null || doc.category == categoryFilter) &&
                    com.dzianisv.docsapp.core.Snippet.matchesAll(
                        query, doc.filename, doc.ocrText, doc.issuer, doc.category, doc.isoDate, doc.amount
                    )
            }
        }
    }

    // Library: the merged grid items EXCLUDING docs still in Needs
    // review, then the category filter (unindexed device files have no
    // category — hidden while a filter is set), then the sort.
    val libraryItems = remember(gridItemsList, categoryFilter, sortMode) {
        val base = gridItemsList.filter { item ->
            item.doc?.status != DocEntity.STATUS_PENDING &&
                (categoryFilter == null || (item.doc != null && item.doc.category == categoryFilter))
        }
        when (sortMode) {
            1 -> base.sortedBy { it.name.lowercase() }
            2 -> base.sortedByDescending {
                it.doc?.amount?.replace("$", "")?.replace(",", "")?.toDoubleOrNull() ?: -1.0
            }
            else -> base
        }
    }

    fun toggleSelected(item: GridItem) {
        if (selected.contains(item.key)) selected.remove(item.key) else selected.add(item.key)
    }

    fun openItem(item: GridItem) {
        val doc = item.doc
        when {
            selectionMode -> toggleSelected(item)
            doc != null && doc.status == DocEntity.STATUS_ACCEPTED -> onViewDoc(doc)
            doc != null -> Unit // pending docs are reviewed inline in Needs review, not opened from the library
            item.found != null -> vm.ingestFound(item.found)
        }
    }

    fun deleteItem(item: GridItem) {
        val doc = item.doc
        when {
            doc != null && doc.status == DocEntity.STATUS_ACCEPTED -> vm.deleteAccepted(doc)
            doc != null -> vm.deletePending(doc)
            item.found != null -> vm.hideFound(item.found)
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (proxyKeyDead) {
            // AI revocation state (v0.1.16, app-builder §13): the
            // proxy's server-side key is dead. Naming keeps working
            // on-device; this prompt is non-blocking and links to
            // the store listing, because the fix arrives as an app
            // update (or a server-side key rotation, which clears
            // this state on the next successful refinement).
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
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search all docs — text, issuer, amount") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("search_field")
        )
        LazyColumn(Modifier.weight(1f).testTag("home_grid")) {
        if (searching) {
            item {
                // Wireframe frame 4: the count line says what was searched.
                ListItem(
                    headlineContent = {
                        Text(
                            "${searchResults.size} results · searched OCR text + fields of ${indexed.size} docs",
                            modifier = Modifier.testTag("search_count")
                        )
                    }
                )
            }
            if (searchResults.isEmpty()) {
                item {
                    // No-match state (wireframe frame 4 / states frame).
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
                }
            }
            items(searchResults, key = { it.id }) { doc ->
                val snippet = com.dzianisv.docsapp.core.Snippet.around(doc.ocrText, query)
                ListItem(
                    headlineContent = {
                        Text(
                            doc.filename, fontFamily = FontFamily.Monospace,
                            modifier = Modifier.testTag("explorer_name_${doc.id}")
                        )
                    },
                    supportingContent = {
                        Column {
                            Text(
                                listOfNotNull(
                                    doc.isoDate, doc.issuer, doc.amount?.let { "$$it" }
                                ).joinToString(" · ")
                            )
                            if (doc.status == DocEntity.STATUS_PENDING) {
                                Text("In review — waiting in Needs review")
                            }
                            if (snippet != null) {
                                Text(snippet, modifier = Modifier.testTag("snippet_${doc.id}"))
                            }
                        }
                    },
                    modifier = Modifier
                        .clickable {
                            if (doc.status == DocEntity.STATUS_PENDING) {
                                // Jump back to the review section: clearing
                                // the query returns to the full Documents
                                // view with Needs review on top.
                                query = ""
                            } else {
                                onViewDoc(doc)
                            }
                        }
                        .testTag("explorer_item_${doc.id}")
                )
            }
        } else {
            // ---- Controls row (wireframe frame 2) ----
            item {
                androidx.compose.foundation.layout.Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${libraryItems.size + pending.size} docs",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("home_count")
                    )
                    Box {
                        TextButton(
                            onClick = { sortMenuOpen = true },
                            modifier = Modifier.testTag("sort_dropdown"),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text("Sort: ${listOf("Date", "Name", "Amount")[sortMode]} ▾")
                        }
                        DropdownMenu(
                            expanded = sortMenuOpen,
                            onDismissRequest = { sortMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Date") },
                                onClick = { sortMode = 0; sortMenuOpen = false },
                                modifier = Modifier.testTag("sort_date")
                            )
                            DropdownMenuItem(
                                text = { Text("Name") },
                                onClick = { sortMode = 1; sortMenuOpen = false },
                                modifier = Modifier.testTag("sort_name")
                            )
                            DropdownMenuItem(
                                text = { Text("Amount") },
                                onClick = { sortMode = 2; sortMenuOpen = false },
                                modifier = Modifier.testTag("sort_amount")
                            )
                        }
                    }
                    Box {
                        TextButton(
                            onClick = { categoryMenuOpen = true },
                            modifier = Modifier.testTag("filter_category_dropdown"),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text("Category: ${categoryFilter ?: "All"} ▾")
                        }
                        DropdownMenu(
                            expanded = categoryMenuOpen,
                            onDismissRequest = { categoryMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("All") },
                                onClick = { categoryFilter = null; categoryMenuOpen = false },
                                modifier = Modifier.testTag("filter_category_option_all")
                            )
                            Categories.ALL.forEach { category ->
                                DropdownMenuItem(
                                    text = { Text(category) },
                                    onClick = { categoryFilter = category; categoryMenuOpen = false },
                                    modifier = Modifier.testTag("filter_category_option_$category")
                                )
                            }
                        }
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    IconButton(onClick = { listMode = false }, modifier = Modifier.size(40.dp).testTag("home_view_grid")) {
                        Icon(Icons.Filled.GridView, contentDescription = "Grid view")
                    }
                    IconButton(onClick = { listMode = true }, modifier = Modifier.size(40.dp).testTag("home_view_list")) {
                        Icon(Icons.Filled.ViewList, contentDescription = "List view")
                    }
                    // v0.1.23: primitive chip, NOT an OutlinedButton —
                    // the Material3 button rendered as an empty stadium
                    // outline (v0.1.21) / empty circle (v0.1.22) in this
                    // spot: its content measured zero while every other
                    // button in the app rendered fine. A plain Surface +
                    // clickable + Row has no button internals to lose.
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = PaperWhite,
                        border = SketchBorder,
                        modifier = Modifier.height(40.dp)
                            .clickable { pickLauncher.launch(IMPORT_MIMES) }
                            .testTag("home_import_button")
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Import", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            item {
                // Debug builds only: the sample-receipt entry point is
                // defined in src/debug; the release source set defines
                // it as an empty composable, so no sample/demo
                // affordance ships in the release APK (v0.1.12).
                Column(Modifier.padding(horizontal = 16.dp)) {
                    SampleEntryButton(vm)
                }
            }
            if (selectionMode) {
                item {
                    androidx.compose.foundation.layout.Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${selected.size} selected")
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { confirmDeleteSelected = true },
                            modifier = Modifier.testTag("selection_delete")
                        ) { Text("Delete") }
                        TextButton(
                            onClick = { selected.clear(); onExitSelection() },
                            modifier = Modifier.testTag("selection_done")
                        ) { Text("Done") }
                    }
                }
            }
            // ---- Needs review ----
            // The section exists only while something awaits review or
            // the queue is running — no placeholder (wireframes v5).
            if (pending.isNotEmpty() || processing.active || busy) {
                item {
                    androidx.compose.foundation.layout.Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Needs review (${pending.size})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        // Batch state (wireframe states frame): one tap
                        // accepts every proposal at least 95% confident.
                        if (pending.any { it.confidence >= 0.95 }) {
                            Button(
                                onClick = { vm.acceptAllHighConfidence() },
                                modifier = Modifier.testTag("accept_all")
                            ) { Text("Accept all 95%+") }
                        }
                    }
                }
                if (busy) {
                    item {
                        // Processing state (wireframe states frame): the
                        // auto-processing queue is working — say how far
                        // it is and on what, never just spin (v0.1.14).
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
                    }
                }
                items(pending, key = { it.id }) { doc ->
                    ReviewCard(doc, vm, onSign, onEdit)
                }
            }
            // ---- Library ----
            if (libraryItems.isNotEmpty()) {
                item {
                    Text(
                        "Library",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                if (listMode) {
                    items(libraryItems, key = { it.key }) { item ->
                        val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
                            value = withContext(Dispatchers.IO) {
                                AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
                            }
                        }
                        ListItem(
                            headlineContent = {
                                Text(
                                    item.name, fontFamily = FontFamily.Monospace, maxLines = 2,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            },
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
                                    onLongClick = { if (!selectionMode) longPressed = item }
                                )
                                .background(
                                    if (selectionMode && selected.contains(item.key)) PaperShade else PaperWhite
                                )
                                .testTag("grid_" + item.name)
                        )
                    }
                } else {
                    // Chunked rows of 2 GridCards inside the LazyColumn.
                    items(libraryItems.chunked(2), key = { row -> row.first().key }) { row ->
                        androidx.compose.foundation.layout.Row(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp)
                        ) {
                            for (item in row) {
                                Box(Modifier.weight(1f)) {
                                    GridCard(
                                        item = item,
                                        vm = vm,
                                        selected = selectionMode && selected.contains(item.key),
                                        onClick = { openItem(item) },
                                        onLongClick = { if (!selectionMode) longPressed = item }
                                    )
                                }
                            }
                            if (row.size == 1) {
                                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            // ---- Empty states (wireframe states frame) ----
            if (libraryItems.isEmpty() && pending.isEmpty()) {
                item {
                    ListItem(
                        headlineContent = {
                            Text(
                                if (access) {
                                    // Truly empty state.
                                    "No documents found on this phone yet."
                                } else {
                                    // Permission denied state.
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
                }
                if (!access) {
                    item {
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
            }
        }
    }
    }
    // Long-press delete (PRD: the grid carries a delete option;
    // wireframe states frame: delete is always confirmed). An indexed
    // doc is deleted from the index (+ library copy for accepted);
    // a pending proposal loses only the copy DocsApp made; an
    // unprocessed phone file is only removed from the grid — its file
    // on the phone is never touched.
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
                    deleteItem(item)
                }) { Text(if (doc != null) "Delete" else "Remove") }
            },
            dismissButton = {
                TextButton(onClick = { longPressed = null }) { Text("Cancel") }
            },
            modifier = Modifier.testTag("grid_delete_dialog")
        )
    }
    if (confirmDeleteSelected) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("Delete document?") },
            text = {
                Text(
                    "Delete ${selected.size} selected document(s)? Accepted documents are removed from the library and the index; " +
                        "proposals lose only the copy DocsApp made for processing; unprocessed files just stop being listed."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteSelected = false
                    val targets = gridItemsList.filter { selected.contains(it.key) }
                    targets.forEach { deleteItem(it) }
                    selected.clear()
                    onExitSelection()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteSelected = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * One Needs review proposal card (wireframes v5, frame 2): thumbnail +
 * proposed name + honest state text (could-not-read / low-confidence),
 * the category drop-down with its confidence pill, and ONE primary
 * action — Accept. Everything else (Edit name / Sign / Dismiss) lives
 * in the card's ⋯ menu. Each test tag appears exactly once per card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewCard(doc: DocEntity, vm: AppViewModel, onSign: (DocEntity) -> Unit, onEdit: (DocEntity) -> Unit) {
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
    val lowConfidence = !unreadable && doc.confidence < 0.40
    var confirmDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var categoryExpanded by remember(doc.id) { mutableStateOf(false) }
    OutlinedCard(
        border = SketchBorder,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                thumbnail?.let {
                    Image(
                        it.asImageBitmap(), contentDescription = "Document preview",
                        modifier = Modifier.size(56.dp), contentScale = ContentScale.Fit
                    )
                }
                Column(Modifier.padding(start = if (thumbnail != null) 12.dp else 0.dp)) {
                    Text(
                        doc.filename, fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("pending_name_${doc.id}")
                    )
                    Text(
                        listOfNotNull(doc.issuer, doc.amount?.let { "$$it" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            when {
                unreadable -> {
                    // Could-not-read state (wireframe states frame):
                    // images and PDFs both went through OCR and gave
                    // nothing — say so and offer Rescan / Name manually
                    // below. Other files (rare Office types without
                    // extractable text) are named from the file name.
                    Text(
                        when {
                            isPdf -> "No text found in the first ${com.dzianisv.docsapp.core.Ocr.PDF_PAGE_CAP} pages — it may be handwriting or scanned images."
                            isImage -> "No text found — photo may be blurry."
                            else -> "Named from the file name — tap Edit name to adjust."
                        },
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                lowConfidence -> {
                    Text(
                        "Low confidence — this name is a guess. Check it, or name it yourself.",
                        modifier = Modifier.padding(top = 8.dp).testTag("low_confidence_${doc.id}")
                    )
                }
            }
            // Category picker = ONE drop-down (v0.1.16): a single
            // selector row shows the current category; the menu lists
            // the rest. The confidence pill sits beside it.
            androidx.compose.foundation.layout.Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExposedDropdownMenuBox(
                    expanded = categoryExpanded,
                    onExpandedChange = { categoryExpanded = it },
                    modifier = Modifier.weight(1f)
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
                if (!unreadable) {
                    Text(
                        "${(doc.confidence * 100).toInt()}% sure",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
            if (unreadable || lowConfidence) {
                androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp)) {
                    TextButton(
                        onClick = { vm.nameManually(doc) },
                        modifier = Modifier.testTag("manual_${doc.id}")
                    ) { Text("Name manually") }
                    TextButton(
                        onClick = { vm.reprocess(doc) },
                        modifier = Modifier.testTag("reprocess_${doc.id}")
                    ) { Text("Rescan") }
                }
            }
            androidx.compose.foundation.layout.Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { vm.accept(doc) },
                    modifier = Modifier.weight(1f).testTag("accept_${doc.id}")
                ) { Text("Accept") }
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.testTag("review_menu_${doc.id}")
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Review options")
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Edit name") },
                            onClick = { menuOpen = false; onEdit(doc) },
                            modifier = Modifier.testTag("edit_name_${doc.id}")
                        )
                        if (isSignable(doc)) {
                            DropdownMenuItem(
                                text = { Text("Sign") },
                                onClick = { menuOpen = false; onSign(doc) },
                                modifier = Modifier.testTag("sign_${doc.id}")
                            )
                        }
                        androidx.compose.material3.HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Dismiss") },
                            onClick = { menuOpen = false; confirmDelete = true },
                            modifier = Modifier.testTag("delete_${doc.id}")
                        )
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        // Delete confirm (wireframe states frame) — Dismiss drops the
        // proposal; the original file on the phone stays.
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
    val folder by vm.folderUri.collectAsState()
    val lastScanCount by vm.lastScanCount.collectAsState()
    val purgedPhotos by vm.purgedPhotosCount.collectAsState()
    val purgedText by vm.purgedTextCount.collectAsState()
    val pendingDocs by vm.pending.collectAsState()
    val acceptedDocs by vm.accepted.collectAsState()
    val failedDocs by vm.failedFound.collectAsState()
    val processingState by vm.processing.collectAsState()
    val context = LocalContext.current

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

// ---------------- Library grid card ----------------

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GridCard(
    item: GridItem,
    vm: AppViewModel,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
        value = withContext(Dispatchers.IO) {
            AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
        }
    }
    OutlinedCard(
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) PaperShade else PaperWhite
        ),
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(3.dp, Ink)
        } else {
            SketchBorder
        },
        modifier = Modifier.padding(6.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .testTag("grid_" + item.name)
    ) {
        Box {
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
            if (selected) {
                Text(
                    "✓",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                )
            }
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

// ---------------- Scanner ----------------

/**
 * Opens the ML Kit scanner app (used by the raised center Scan button
 * in DocsAppApp, so it works from any tab). The scanner is its own
 * full-screen experience — DocsApp puts nothing between the tap and
 * the camera (wireframes v5, frame 3).
 */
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
    var menuOpen by remember { mutableStateOf(false) }
    // Filter state (wireframes v5, frame 5): the per-document
    // Original/Grayscale/B&W choice lives here now. Applying a filter
    // re-renders the stored file from its kept original; filterVersion
    // bumps so the preview reloads.
    val filterScope = rememberCoroutineScope()
    var filterVersion by remember(doc.id) { mutableStateOf(0) }
    var currentFilter by remember(doc.id) { mutableStateOf(vm.docFilter(doc)) }
    LaunchedEffect(doc.id) { pageCount = vm.pageCount(doc).coerceAtLeast(1) }
    val pageBitmap by produceState<Bitmap?>(initialValue = null, doc.id, pageIndex, filterVersion) {
        value = vm.loadPageAt(doc, pageIndex)
            ?: withContext(Dispatchers.IO) {
                AppViewModel.loadAnyThumbnail(context, doc.uriString, doc.filename.endsWith(".pdf", true))
            }
    }
    val isImage = doc.filename.substringAfterLast('.', "").lowercase() in
        setOf("jpg", "jpeg", "png", "webp")
    val isPdf = doc.filename.endsWith(".pdf", true)
    val isLocalPath = !doc.uriString.startsWith("content://")
    Scaffold(
        topBar = {
            TopAppBar(colors = sketchTopAppBarColors(),
                title = { Text(doc.filename, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.testTag("view_menu")
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Document menu")
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Share") },
                            onClick = { menuOpen = false; shareDoc(context, doc) },
                            modifier = Modifier.testTag("view_share")
                        )
                        DropdownMenuItem(
                            text = { Text("Open in…") },
                            onClick = { menuOpen = false; openDoc(context, doc) },
                            modifier = Modifier.testTag("view_open")
                        )
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            onClick = { menuOpen = false; onEdit() },
                            modifier = Modifier.testTag("view_rename")
                        )
                        DropdownMenuItem(
                            text = { Text("View text") },
                            onClick = { menuOpen = false; onShowText() },
                            modifier = Modifier.testTag("view_text")
                        )
                        androidx.compose.material3.HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            onClick = { menuOpen = false; confirmDelete = true },
                            modifier = Modifier.testTag("view_delete")
                        )
                    }
                }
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
                        val thumb by produceState<Bitmap?>(initialValue = null, doc.id, index, filterVersion) {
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
            // ONE segmented filter control under the preview
            // (wireframes v5, frame 5) — images and PDFs stored as
            // plain local files only; a content:// doc has no file
            // DocsApp may rewrite.
            if ((isImage || isPdf) && isLocalPath) {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    val filterOptions = listOf(
                        PageFilter.ORIGINAL to "Original",
                        PageFilter.GRAYSCALE to "Grayscale",
                        PageFilter.BW to "B&W"
                    )
                    val filterTags = listOf("filter_original", "filter_grayscale", "filter_bw")
                    filterOptions.forEachIndexed { index, (filter, label) ->
                        val modifier = Modifier.weight(1f)
                            .padding(start = if (index == 0) 0.dp else 8.dp)
                            .testTag(filterTags[index])
                        if (currentFilter == filter) {
                            Button(onClick = {}, modifier = modifier) { Text(label) }
                        } else {
                            OutlinedButton(
                                border = SketchBorder,
                                onClick = {
                                    currentFilter = filter
                                    filterScope.launch {
                                        vm.applyDocFilter(doc, filter)
                                        filterVersion++
                                    }
                                },
                                modifier = modifier
                            ) { Text(label) }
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
            if (isSignable(doc)) {
                // ONE primary button (wireframes v5, frame 5); Share /
                // Open in… / Rename / View text / Delete live in the
                // top-bar ⋯ menu above.
                Button(
                    onClick = onSign,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("view_sign")
                ) { Text("Sign document") }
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
