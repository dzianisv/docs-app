package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.Snippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnippetTest {

    @Test
    fun matchesAllTermsAcrossFields() {
        // "costco" hits the filename/issuer, "total" hits the OCR text:
        // terms may be spread across different fields of the same doc.
        assertTrue(
            Snippet.matchesAll(
                "costco total",
                "Receipt_2026-12-03_Costco.pdf",
                "COSTCO WHOLESALE TOTAL 124.50",
                "Costco Wholesale"
            )
        )
        // "december" appears in no haystack (the date is numeric) -> no match.
        assertFalse(
            Snippet.matchesAll(
                "costco december",
                "Receipt_2026-12-03_Costco.pdf",
                "some ocr text",
                "Costco Wholesale"
            )
        )
    }

    @Test
    fun blankQueryMatchesEverything() {
        assertTrue(Snippet.matchesAll("", "anything"))
        assertTrue(Snippet.matchesAll("   ", null))
    }

    @Test
    fun snippetCentersOnTheMatch() {
        val text = "A".repeat(100) + " Costco Wholesale total 124.50 " + "B".repeat(100)
        val snippet = Snippet.around(text, "costco", radius = 20)
        assertTrue(snippet != null)
        assertTrue(snippet!!.contains("Costco"))
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.endsWith("…"))
    }

    @Test
    fun snippetIsNullWhenTermNotInText() {
        assertNull(Snippet.around("nothing relevant here", "costco"))
    }

    @Test
    fun snippetFlattensWhitespace() {
        val snippet = Snippet.around("line one\n\nline   two COSTCO here", "costco")
        assertEquals("line one line two COSTCO here", snippet)
    }
}
