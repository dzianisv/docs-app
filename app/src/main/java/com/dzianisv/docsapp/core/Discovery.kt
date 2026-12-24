package com.dzianisv.docsapp.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile

/**
 * Finds documents already on the phone. Auto-discovery mirrors the
 * Android Files app's "Documents" category (Den, 2026-12-23): it filters
 * by document MIME type, not by folder or content. Plain image files
 * (camera photos, screenshots) are NEVER auto-discovered — the Files
 * app puts them under "Images", and so do we. Images become documents
 * only via the app's scanner, an explicit import/share, or the
 * user-picked SAF library folder ([scanFolder]).
 *
 * Scoped storage: document files owned by other apps need All files
 * access (MANAGE_EXTERNAL_STORAGE) or a SAF folder pick — the
 * first-launch onboarding asks for exactly those.
 */
object Discovery {
    data class Found(
        val uri: Uri,
        val name: String,
        val mime: String? = null,
        /** "media" = MediaStore auto-discovery; "saf" = user-picked library folder. */
        val origin: String = "media"
    ) {
        val isPdf: Boolean
            get() = mime == "application/pdf" || name.endsWith(".pdf", true)
        val isImage: Boolean
            get() = isImageFile(name, mime)
    }

    /**
     * The document MIME set for auto-discovery. Plain text is NOT a
     * document (Den, 2026-12-24): text/plain (.txt) and text/csv (.csv)
     * were in the v0.1.7 set and Den's grid filled with .txt files —
     * removed in v0.1.10. A .txt becomes a document only when the user
     * imports or shares it in explicitly.
     */
    val DOCUMENT_MIMES = setOf(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/rtf",
        "text/rtf",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/epub+zip"
    )

    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")

    /** True when [mime] is one of the auto-discovered document types. */
    fun isDocumentMime(mime: String?): Boolean =
        mime != null && mime.lowercase() in DOCUMENT_MIMES

    /** True when the file is a plain image (photo/screenshot), by MIME or extension. */
    fun isImageFile(name: String, mime: String?): Boolean {
        if (mime != null && mime.lowercase().startsWith("image/")) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTS
    }

    /**
     * v0.1.7 upgrade purge (pure, unit-tested): an indexed row is removed
     * when it is an image whose source is auto-discovery. Rows written
     * before the source column existed are "legacy": a pending legacy
     * image is purged unless its pending copy came from the scanner or
     * the sample (those file names carry the scan-/sample- prefix) —
     * import copies and discovery copies are both UUID-named, and the
     * auto-discovered junk is exactly what this purge exists to remove.
     * Accepted rows are the user's library and always stay, as do
     * imported/scanned/SAF rows under the new source tagging.
     */
    fun isPurgeableImage(source: String, status: String, filename: String, localPath: String?): Boolean {
        if (!isImageFile(filename, null)) return false
        if (source == "discovered") return true
        if (source != "legacy") return false
        if (status != "PENDING") return false
        val base = localPath?.substringAfterLast('/') ?: return true
        return !base.startsWith("scan-") && !base.startsWith("sample-")
    }

    private val TEXT_EXTS = setOf("txt", "csv")
    private val TEXT_MIMES = setOf("text/plain", "text/csv")

    /** True when the file is a plain text file (.txt/.csv), by name or MIME. */
    fun isPlainTextFile(name: String, mime: String?): Boolean {
        if (mime != null && mime.lowercase() in TEXT_MIMES) return true
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in TEXT_EXTS
    }

    /**
     * v0.1.10 upgrade purge (pure, unit-tested): the same rule as
     * [isPurgeableImage], for plain text files. .txt/.csv rows that
     * arrived through auto-discovery are removed — Den: "For some
     * reason it shows txt. Not reason." Accepted rows, explicit
     * imports, scans and SAF-folder items always stay.
     */
    fun isPurgeableTextFile(source: String, status: String, filename: String, localPath: String?): Boolean {
        if (!isPlainTextFile(filename, null)) return false
        if (source == "discovered") return true
        if (source != "legacy") return false
        if (status != "PENDING") return false
        val base = localPath?.substringAfterLast('/') ?: return true
        return !base.startsWith("scan-") && !base.startsWith("sample-")
    }

    private val SAF_MIMES = setOf("application/pdf", "image/jpeg", "image/png")

    fun findDocuments(context: Context): List<Found> {
        val results = LinkedHashMap<String, Found>()
        try {
            val collection = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.RELATIVE_PATH
            )
            // Documents only, by MIME type, anywhere on shared storage —
            // the same rule the Files app's Documents category applies.
            val placeholders = DOCUMENT_MIMES.joinToString(", ") { "?" }
            val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} IN ($placeholders)"
            val args = DOCUMENT_MIMES.toTypedArray()
            context.contentResolver.query(
                collection, projection, selection, args,
                "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                var count = 0
                while (cursor.moveToNext() && count < 200) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = cursor.getString(mimeCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    results[uri.toString()] = Found(uri, name, mime)
                    count++
                }
            }
        } catch (e: Exception) {
            // MediaStore.Files can be restricted without storage access;
            // whatever was found (possibly nothing) is returned.
        }
        return results.values.toList()
    }

    /**
     * Lists documents inside the user-picked SAF folder (depth <= 2).
     * The picked folder is the user's document library by definition, so
     * images inside it DO count as documents (unlike auto-discovery).
     */
    fun scanFolder(context: Context, treeUriString: String): List<Found> {
        val results = mutableListOf<Found>()
        try {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return emptyList()
            fun walk(dir: DocumentFile, depth: Int) {
                if (results.size >= 200) return
                for (child in dir.listFiles()) {
                    if (results.size >= 200) return
                    if (child.isDirectory) {
                        if (depth < 2) walk(child, depth + 1)
                    } else {
                        val name = child.name ?: continue
                        val type = child.type
                        if (SAF_MIMES.contains(type ?: "") || isDocumentMime(type) ||
                            name.endsWith(".pdf", true) || name.endsWith(".jpg", true) ||
                            name.endsWith(".jpeg", true) || name.endsWith(".png", true)
                        ) {
                            results += Found(child.uri, name, type, origin = "saf")
                        }
                    }
                }
            }
            walk(root, 0)
        } catch (e: Exception) {
            // Folder revoked or gone — the grid just shows the rest.
        }
        return results
    }

    /**
     * Pure grid filter on (uriString, name) pairs: drops URIs already
     * processed (they live in the index as pending/accepted docs) and
     * files whose name matches an accepted library document.
     */
    fun filterNew(
        items: List<Pair<String, String>>,
        seenUris: Set<String>,
        acceptedNames: Set<String>
    ): List<Pair<String, String>> =
        items.filter { (uri, name) -> uri !in seenUris && name !in acceptedNames }

    /** [filterNew] applied to [Found] items. */
    fun listNew(found: List<Found>, seenUris: Set<String>, acceptedNames: Set<String>): List<Found> {
        val keep = filterNew(found.map { it.uri.toString() to it.name }, seenUris, acceptedNames)
            .map { it.first }.toSet()
        return found.filter { it.uri.toString() in keep }
    }
}
