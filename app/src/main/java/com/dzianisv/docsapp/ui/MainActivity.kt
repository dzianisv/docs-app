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
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
                    0 -> InboxScreen(vm)
                    1 -> ExplorerScreen(vm)
                    else -> SettingsScreen(vm)
                }
            }
        }
    }
}

@Composable
fun InboxScreen(vm: AppViewModel) {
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

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ListItem(
                headlineContent = { Text("Scan or import a document") },
                supportingContent = { Text("It gets a readable name and is indexed for search.") }
            )
            Column(Modifier.padding(horizontal = 16.dp)) {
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
                    Text("  Scan document")
                }
                OutlinedButton(
                    onClick = { pickLauncher.launch(arrayOf("image/*", "application/pdf")) },
                    modifier = Modifier.fillMaxWidth().testTag("import_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  Import file")
                }
                OutlinedButton(
                    onClick = { vm.ingestSampleReceipt() },
                    modifier = Modifier.fillMaxWidth().testTag("sample_button")
                ) {
                    Icon(Icons.Filled.ReceiptLong, contentDescription = null)
                    Text("  Try sample receipt")
                }
            }
        }
        if (pending.isEmpty()) {
            item {
                ListItem(headlineContent = { Text("Inbox is empty") })
            }
        }
        items(pending, key = { it.id }) { doc ->
            PendingItem(doc, vm)
        }
    }
}

@Composable
fun PendingItem(doc: DocEntity, vm: AppViewModel) {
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
fun ExplorerScreen(vm: AppViewModel) {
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
                TextButton(
                    onClick = { openDoc(context, doc) },
                    modifier = Modifier.padding(start = 16.dp)
                ) { Text("Open") }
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
fun SettingsScreen(vm: AppViewModel) {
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

    LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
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
                Text("  Choose folder")
            }
            if (folder != null) {
                TextButton(onClick = { vm.saveFolder(null) }) { Text("Use app library") }
            }
        }
    }
}
