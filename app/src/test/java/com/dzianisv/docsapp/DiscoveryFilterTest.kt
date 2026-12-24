package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.Discovery
import org.junit.Assert.assertEquals
import org.junit.Test

/** The home-grid filter: processed docs and accepted library names never reappear as "New". */
class DiscoveryFilterTest {

    @Test
    fun dropsSeenUris() {
        val items = listOf("content://media/1" to "a.pdf", "content://media/2" to "b.png")
        val result = Discovery.filterNew(items, seenUris = setOf("content://media/1"), acceptedNames = emptySet())
        assertEquals(listOf("content://media/2" to "b.png"), result)
    }

    @Test
    fun dropsAcceptedNames() {
        val items = listOf("content://folder/9" to "Receipt_2026-01-01_Shop.pdf", "content://folder/10" to "scan.png")
        val result = Discovery.filterNew(items, seenUris = emptySet(), acceptedNames = setOf("Receipt_2026-01-01_Shop.pdf"))
        assertEquals(listOf("content://folder/10" to "scan.png"), result)
    }

    @Test
    fun keepsEverythingWhenNothingSeen() {
        val items = listOf("content://media/1" to "a.pdf")
        assertEquals(items, Discovery.filterNew(items, emptySet(), emptySet()))
    }
}
