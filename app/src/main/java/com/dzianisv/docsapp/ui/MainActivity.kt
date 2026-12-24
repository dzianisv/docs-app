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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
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
                TopAppBar(title = { Text(listOf("Inbox", "Explorer", "Settings")[tab]) })
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Filled.ReceiptLong, contentDescription = "Inbox") },
                        label = { Text("Inbox") }
                    )
                    NavigationBarItem(
                        selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.Filled.Search, contentDescription = "Explorer") },
                        label = { Text("Explorer") }
                    )
                    NavigationBarItem(
                        selected = tab == 2, onClick = { tab = 2 },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") }
                    )
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (tab) {
                    0 -> InboxScreen(vm, onSign = { signTarget = it })
                    1 -> ExplorerScreen(vm, onSign = { signTarget = it })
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

    val discoveryDone by vm.discoveryDone.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.discoverNew() }
    fun requestDiscovery() {
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.Manifest.permission.READ_MEDIA_IMAGES
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) vm.discoverNew() else permissionLauncher.launch(permission)
    }
    LaunchedEffect(discoveryDone) {
        // First run: discover silently ONLY if the permission is already
        // granted — never pop a permission dialog at launch. The Rescan
        // button is the explicit place that asks.
        if (!discoveryDone) {
            val permission = if (android.os.Build.VERSION.SDK_INT >= 33) {
                android.Manifest.permission.READ_MEDIA_IMAGES
            } else {
                android.Manifest.permission.READ_EXTERNAL_STORAGE
            }
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, permission) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) vm.discoverNew()
        }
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
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        ListItem(
            headlineContent = { Text(doc.filename, modifier = Modifier.testTag("pending_name_${doc.id}")) },
            supportingContent = {
                Text("Confidence ${(doc.confidence * 100).toInt()}% · ${doc.category}")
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
