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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.dzianisv.docsapp.core.Categories
import com.dzianisv.docsapp.data.DocEntity
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    MaterialTheme {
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
            return@MaterialTheme
        }
        var signTarget by remember { mutableStateOf<DocEntity?>(null) }
        var showPad by remember { mutableStateOf(false) }
        var signatureVersion by remember { mutableStateOf(0) }
        if (showPad) {
            SignaturePadScreen(vm) {
                showPad = false
                signatureVersion++
            }
            return@MaterialTheme
        }
        signTarget?.let { doc ->
            SignScreen(
                vm = vm,
                doc = doc,
                signatureVersion = signatureVersion,
                onNeedSignature = { showPad = true },
                onBack = { signTarget = null }
            )
            return@MaterialTheme
        }
        Scaffold(
            topBar = {
                TopAppBar(title = { Text(listOf("Home", "Inbox", "Explorer", "Settings")[tab]) })
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                        label = { Text("Home") }
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Filled.ReceiptLong, contentDescription = "Inbox") },
                        label = { Text("Inbox") }
                    )
                    NavigationBarItem(
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.Search, contentDescription = "Explorer") },
                        label = { Text("Explorer") }
                    )
                    NavigationBarItem(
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
                    0 -> HomeScreen(vm, goInbox = { tab = 1 })
                    1 -> InboxScreen(vm, onSign = { signTarget = it })
                    2 -> ExplorerScreen(vm, onSign = { signTarget = it })
                    else -> SettingsScreen(vm, onDrawSignature = { showPad = true }, signatureVersion = signatureVersion)
                }
            }
        }
    }
}

@Composable
fun InboxScreen(vm: AppViewModel, onSign: (DocEntity) -> Unit) {
    val pending by vm.pending.collectAsState()
    val context = LocalContext.current

    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val uris = mutableListOf<Uri>()
            scanResult?.pdf?.uri?.let { uris += it }
            if (uris.isEmpty()) {
                scanResult?.pages?.forEach { page -> uris += page.imageUri }
            }
            vm.ingestUris(uris)
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.ingestUris(uris) }

    fun requestDiscovery() {
        // Listing-only refresh of the Home grid (the v0.1.4 behaviour of
        // silently doing nothing without a pre-granted permission is gone:
        // permissions are handled by the first-launch onboarding).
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
                    onClick = { pickLauncher.launch(arrayOf("image/*", "application/pdf")) },
                    modifier = Modifier.fillMaxWidth().testTag("import_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("Import file")
                }
                OutlinedButton(
                    onClick = { requestDiscovery() },
                    modifier = Modifier.fillMaxWidth().testTag("rescan_button")
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null)
                    Text("Rescan phone for documents")
                }
                OutlinedButton(
                    onClick = { vm.ingestSampleReceipt() },
                    modifier = Modifier.fillMaxWidth().testTag("sample_button")
                ) {
                    Icon(Icons.Filled.ReceiptLong, contentDescription = null)
                    Text("Try sample receipt")
                }
            }
        }
        if (pending.isEmpty()) {
            item {
                ListItem(headlineContent = { Text("Inbox is empty") })
            }
        }
        items(pending, key = { it.id }) { doc ->
            PendingItem(doc, vm, onSign)
        }
    }
}

@Composable
fun PendingItem(doc: DocEntity, vm: AppViewModel, onSign: (DocEntity) -> Unit) {
    val thumbnail by produceState<Bitmap?>(initialValue = null, doc.id) {
        value = withContext(Dispatchers.IO) { AppViewModel.loadThumbnail(doc) }
    }
    val unreadable = doc.ocrText.isBlank()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        ListItem(
            headlineContent = { Text(doc.filename, modifier = Modifier.testTag("pending_name_${doc.id}")) },
            supportingContent = {
                if (unreadable) {
                    // Could-not-read state (wireframe screen 11).
                    Text("No text found — photo may be blurry.")
                } else {
                    Text("Confidence ${(doc.confidence * 100).toInt()}% · ${doc.category}")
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
                    IconButton(onClick = { vm.deletePending(doc) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete")
                    }
                }
            }
        )
        if (unreadable) {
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
        TextButton(
            onClick = { onSign(doc) },
            modifier = Modifier.padding(start = 16.dp).testTag("sign_${doc.id}")
        ) { Text("Sign") }
        LazyRow(Modifier.padding(horizontal = 16.dp)) {
            items(Categories.ALL) { category ->
                FilterChip(
                    selected = doc.category == category,
                    onClick = { vm.setCategory(doc, category) },
                    label = { Text(category) },
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
        }
    }
}

@Composable
fun ExplorerScreen(vm: AppViewModel, onSign: (DocEntity) -> Unit) {
    val accepted by vm.accepted.collectAsState()
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    val filtered = accepted.filter { doc ->
        (category == null || doc.category == category) &&
            (query.isBlank() ||
                doc.filename.contains(query, true) ||
                doc.ocrText.contains(query, true) ||
                (doc.issuer?.contains(query, true) == true))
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
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (filtered.isEmpty()) {
                item { ListItem(headlineContent = { Text("No documents yet") }) }
            }
            items(filtered, key = { it.id }) { doc ->
                ListItem(
                    headlineContent = { Text(doc.filename, modifier = Modifier.testTag("explorer_name_${doc.id}")) },
                    supportingContent = {
                        Text(listOfNotNull(doc.isoDate, doc.issuer, doc.amount?.let { "$$it" }).joinToString(" · "))
                    },
                    modifier = Modifier.testTag("explorer_item_${doc.id}")
                )
                androidx.compose.foundation.layout.Row {
                    TextButton(
                        onClick = { openDoc(context, doc) },
                        modifier = Modifier.padding(start = 16.dp)
                    ) { Text("Open") }
                    TextButton(
                        onClick = { onSign(doc) },
                        modifier = Modifier.testTag("sign_explorer_${doc.id}")
                    ) { Text("Sign") }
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
    val folder by vm.folderUri.collectAsState()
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
                onClick = onDrawSignature,
                modifier = Modifier.fillMaxWidth().testTag("draw_signature_button")
            ) { Text(if (signature == null) "Draw signature" else "Replace signature") }
            val sigGalleryLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) vm.saveSignatureFromGallery(uri) }
            OutlinedButton(
                onClick = { sigGalleryLauncher.launch(arrayOf("image/*")) },
                modifier = Modifier.fillMaxWidth().testTag("pick_signature_button")
            ) { Text("Pick signature image") }
        }
        item {
            ListItem(
                headlineContent = { Text("Gemini API key (optional)") },
                supportingContent = {
                    Text("Paste a free Google AI Studio key to refine names with Gemini Flash-Lite. Without a key, on-device rules are used.")
                }
            )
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
        }
        item {
            ListItem(
                headlineContent = { Text("Library folder") },
                supportingContent = {
                    Text(folder ?: "App library (default). Choose a folder to save accepted documents there instead.")
                }
            )
            OutlinedButton(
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
        topBar = { TopAppBar(title = { Text("DocsApp") }) }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState())
                .testTag("onboarding_screen")
        ) {
            ListItem(
                headlineContent = { Text("Your documents, already on this phone") },
                supportingContent = {
                    Text("DocsApp lists the PDFs and scans already in Documents, Downloads, Pictures and scanner folders — automatically, in a grid. It needs permission to see them.")
                }
            )
            when {
                !imagesGranted -> {
                    Text("Step 1 of 2: allow access to photos and scanned images.")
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
@Composable
fun HomeScreen(vm: AppViewModel, goInbox: () -> Unit) {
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
            val uris = mutableListOf<Uri>()
            scanResult?.pdf?.uri?.let { uris += it }
            if (uris.isEmpty()) {
                scanResult?.pages?.forEach { page -> uris += page.imageUri }
            }
            if (uris.isNotEmpty()) {
                vm.ingestUris(uris)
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
    fun openItem(item: GridItem) {
        val doc = item.doc
        when {
            doc != null && doc.status == DocEntity.STATUS_ACCEPTED -> openDoc(context, doc)
            doc != null -> goInbox()
            item.found != null -> {
                vm.ingestFound(item.found)
                goInbox()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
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
                onClick = { pickLauncher.launch(arrayOf("image/*", "application/pdf")) },
                modifier = Modifier.padding(start = 8.dp).testTag("home_import_button")
            ) { Text("Import") }
            OutlinedButton(
                onClick = { vm.rescan(manual = true) },
                modifier = Modifier.padding(start = 8.dp).testTag("home_rescan_button")
            ) { Text("Rescan") }
        }
        // Wireframe screen 2: count line, sort control, grid/list toggle.
        androidx.compose.foundation.layout.Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Text(
                "${sortedItems.size} docs · auto-scanned",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("home_count")
            )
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
                    modifier = Modifier.padding(end = 4.dp).testTag("sort_" + label.lowercase())
                )
            }
        }
        if (busy) {
            // Processing state (wireframe screen 11).
            ListItem(
                headlineContent = { Text("Reading text…") },
                supportingContent = { Text("OCR is running on a document. It will appear here when ready.") },
                modifier = Modifier.testTag("processing_state")
            )
            LinearProgressIndicator(Modifier.fillMaxWidth())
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
                            "Your documents in Documents, Downloads, Pictures and scanner folders are hidden until you grant access or pick a folder. The grid is never silently empty."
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
                        onClick = { folderLauncher.launch(null) },
                        modifier = Modifier.padding(start = 8.dp).testTag("home_pick_folder_button")
                    ) { Text("Choose folder") }
                }
            }
        }
        if (listMode) {
            LazyColumn(Modifier.fillMaxSize().testTag("home_list")) {
                items(sortedItems, key = { it.key }) { item ->
                    val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
                        value = withContext(Dispatchers.IO) {
                            AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
                        }
                    }
                    ListItem(
                        headlineContent = { Text(item.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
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
                            .clickable { openItem(item) }
                            .testTag("grid_" + item.name)
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize().testTag("home_grid")
            ) {
                gridItems(sortedItems, key = { it.key }) { item ->
                    GridCard(item, vm) { openItem(item) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GridCard(item: GridItem, vm: AppViewModel, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, item.key) {
        value = withContext(Dispatchers.IO) {
            AppViewModel.loadAnyThumbnail(context, item.uriString, item.isPdf)
        }
    }
    Card(
        onClick = onClick,
        modifier = Modifier.padding(6.dp).testTag("grid_" + item.name)
    ) {
        Column(Modifier.padding(8.dp)) {
            val thumb = thumbnail
            if (thumb != null) {
                Image(
                    thumb.asImageBitmap(), contentDescription = "Document preview",
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    Icons.Filled.ReceiptLong, contentDescription = null,
                    modifier = Modifier.height(48.dp)
                )
            }
            Text(
                item.name,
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
        topBar = { TopAppBar(title = { Text("Draw signature") }) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("Sign with your finger or stylus, then Save. The signature is stored on this device and reused for every document.")
            androidx.compose.material3.Surface(
                tonalElevation = 2.dp,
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
                onClick = { galleryLauncher.launch(arrayOf("image/*")) },
                modifier = Modifier.fillMaxWidth().testTag("signature_gallery")
            ) { Text("Pick signature from gallery") }
            androidx.compose.foundation.layout.Row {
                OutlinedButton(onClick = { strokes.clear(); current = emptyList() }, modifier = Modifier.testTag("signature_clear")) { Text("Clear") }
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
            TopAppBar(
                title = { Text("Sign document") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("Back") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            ListItem(
                headlineContent = { Text(doc.filename) },
                supportingContent = { Text("The signed copy is saved next to the original; the original is not changed.") }
            )
            val pageBitmap = page
            if (pageBitmap == null) {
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
