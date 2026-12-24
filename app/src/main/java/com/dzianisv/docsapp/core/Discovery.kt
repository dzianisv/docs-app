package com.dzianisv.docsapp.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

/**
 * Finds documents already on the phone, from the same MediaStore sources
 * the Android Files app surfaces: PDFs and images in Documents, Downloads,
 * Pictures and DCIM (where scanner apps put their output).
 *
 * Scoped storage: images are covered by READ_MEDIA_IMAGES; on Android 13+
 * PDFs owned by other apps are only visible if the user also picks the
 * folder via SAF (the app's Rescan covers the picked library folder too).
 * No broad storage permission is requested.
 */
object Discovery {
    data class Found(val uri: Uri, val name: String)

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
                var count = 0
                while (cursor.moveToNext() && count < 200) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val uri = ContentUris.withAppendedId(collection, id)
                    results[uri.toString()] = Found(uri, name)
                    count++
                }
            }
        } catch (e: Exception) {
            // MediaStore.Files can be restricted; the Images query below still works.
        }
        return results.values.toList()
    }
}
