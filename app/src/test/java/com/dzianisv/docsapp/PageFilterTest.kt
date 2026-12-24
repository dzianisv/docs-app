package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.PageFilter
import com.dzianisv.docsapp.core.PageFilters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PageFilterTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun originalIsIdentity() {
        val px = intArrayOf(argb(10, 20, 30), argb(200, 210, 220))
        assertArrayEquals(px, PageFilters.filterPixels(px, PageFilter.ORIGINAL))
    }

    @Test
    fun grayscaleDropsSaturation() {
        // Pure red has luminance (299*255)/1000 = 76.
        val out = PageFilters.filterPixels(intArrayOf(argb(255, 0, 0)), PageFilter.GRAYSCALE)
        assertEquals(argb(76, 76, 76), out[0])
        // White and black are unchanged by grayscale.
        val wb = PageFilters.filterPixels(intArrayOf(argb(255, 255, 255), argb(0, 0, 0)), PageFilter.GRAYSCALE)
        assertEquals(argb(255, 255, 255), wb[0])
        assertEquals(argb(0, 0, 0), wb[1])
    }

    @Test
    fun bwThresholdsAtPaperWhite() {
        val out = PageFilters.filterPixels(
            intArrayOf(
                argb(250, 250, 250), // paper -> white
                argb(30, 30, 30),    // ink -> black
                argb(120, 120, 120), // grey print (lum 120 <= 140) -> black
                argb(160, 160, 160)  // light grey (lum 160 > 140) -> white
            ),
            PageFilter.BW
        )
        assertEquals(argb(255, 255, 255), out[0])
        assertEquals(argb(0, 0, 0), out[1])
        assertEquals(argb(0, 0, 0), out[2])
        assertEquals(argb(255, 255, 255), out[3])
    }

    @Test
    fun fromNameFallsBackToOriginal() {
        assertEquals(PageFilter.BW, PageFilter.fromName("BW"))
        assertEquals(PageFilter.ORIGINAL, PageFilter.fromName("nope"))
        assertEquals(PageFilter.ORIGINAL, PageFilter.fromName(null))
    }
}
