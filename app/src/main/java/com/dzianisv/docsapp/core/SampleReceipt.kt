package com.dzianisv.docsapp.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * Generates a sample receipt bitmap with drawn text. Runs through the real
 * OCR -> extractor -> naming pipeline; the instrumented test depends on it.
 */
object SampleReceipt {
    fun bitmap(): Bitmap {
        val width = 900
        val height = 1200
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            isAntiAlias = false
            typeface = android.graphics.Typeface.MONOSPACE
        }
        var y = 90f
        fun line(text: String, size: Float, step: Float) {
            paint.textSize = size
            canvas.drawText(text, 60f, y, paint)
            y += step
        }
        line("COSTCO WHOLESALE", 64f, 90f)
        line("Store 123 Seattle WA", 40f, 70f)
        line("12/23/2026  10:42 AM", 40f, 90f)
        line("Groceries", 44f, 70f)
        line("Milk 2gal        6.99", 40f, 60f)
        line("Eggs 24ct        8.49", 40f, 60f)
        line("Bread            4.25", 40f, 90f)
        line("TOTAL          $124.50", 48f, 80f)
        line("Cash           $130.00", 40f, 60f)
        line("Change           $5.50", 40f, 90f)
        line("THANK YOU", 44f, 70f)
        return bitmap
    }
}
