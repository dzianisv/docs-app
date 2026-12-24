package com.dzianisv.docsapp.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Stores the reusable signature as a transparent PNG in app-private storage. */
object SignatureStore {
    private fun file(context: Context) = File(context.filesDir, "signature.png")

    fun exists(context: Context): Boolean = file(context).exists()

    fun save(context: Context, bitmap: Bitmap) {
        file(context).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun load(context: Context): Bitmap? {
        val f = file(context)
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null }
    }

    fun delete(context: Context) {
        file(context).delete()
    }
}
