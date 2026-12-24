package com.dzianisv.docsapp.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile

/**
 * Finds documents already on the phone, from the same MediaStore sources
 * the Android Files app surfaces: PDFs and images in Documents, Downloads,
 * Pictures and DCIM (where scanner apps put their output), plus the
 * user-picked SAF folder.
 *
 * Scoped storage: images are covered by READ_MEDIA_IMAGES; PDFs owned by
 * other apps need All files access (MANAGE_EXTERNAL_STORAGE) or a SAF
 * folder pick — the first-launch onboarding asks for exactly those.
 */
object Discovery {
    data class Found(val uri: Uri, val name: String, val mime: String? = null) {
        val isPdf: Boolean
            get() = mime == "application/pdf" || name.endsWith(".pdf", true)
    }

    private val DOC_MIMES = setOf("application/pdf", "image/jpeg", "image/png")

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
            val selection = "(" +
                "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR " +
                "${MediaStore.Files.FileColumns.MIME_TYPE} = ? OR " +
                "${MediaStore.Files.FileColumns.MIME_TYPE} = ?) AND (" +
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ? OR " +
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ? OR " +
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ? OR " +
                "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf(
                "application/pdf", "image/jpeg", "image/png",
                "Documents/%", "Download/%", "Pictures/%", "DCIM/%"
            )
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

    /** Lists documents inside the user-picked SAF folder (depth <= 2). */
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
                        if (DOC_MIMES.contains(type ?: "") ||
                            name.endsWith(".pdf", true) || name.endsWith(".jpg", true) ||
                            name.endsWith(".jpeg", true) || name.endsWith(".png", true)
                        ) {
                            results += Found(child.uri, name, type)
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
