package com.dzianisv.docsapp.core

import android.graphics.Bitmap

/** Page filters offered on the scan-review screen (wireframe screen 8). */
enum class PageFilter {
    ORIGINAL, GRAYSCALE, BW;

    companion object {
        fun fromName(name: String?): PageFilter =
            values().firstOrNull { it.name == name } ?: ORIGINAL
    }
}

object PageFilters {
    /**
     * Pure pixel transform (ARGB ints) — kept Android-free so the filter
     * maths is unit-testable on the JVM. GRAYSCALE drops saturation;
     * BW thresholds luminance at 55% (paper white stays white, ink and
     * grey print go black).
     */
    fun filterPixels(pixels: IntArray, filter: PageFilter): IntArray {
        if (filter == PageFilter.ORIGINAL) return pixels
        // Bit ops only (no android.graphics.Color) so this stays
        // unit-testable on the JVM.
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val lum = (299 * r + 587 * g + 114 * b) / 1000
            out[i] = when (filter) {
                PageFilter.GRAYSCALE -> (0xFF shl 24) or (lum shl 16) or (lum shl 8) or lum
                PageFilter.BW -> if (lum > 140) -0x1 else -0x1000000
                PageFilter.ORIGINAL -> px
            }
        }
        return out
    }

    /** Returns a NEW bitmap with [filter] applied; the source is not recycled. */
    fun apply(source: Bitmap, filter: PageFilter): Bitmap {
        if (filter == PageFilter.ORIGINAL) return source
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val filtered = filterPixels(pixels, filter)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(filtered, 0, w, 0, 0, w, h)
        return out
    }
}
