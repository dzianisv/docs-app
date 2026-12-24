package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.FilenameBuilder
import com.dzianisv.docsapp.core.RuleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilenameBuilderTest {

    @Test
    fun buildsExpectedReceiptName() {
        val name = FilenameBuilder.build(
            category = "Receipt",
            isoDate = "2026-12-23",
            issuer = "Costco Wholesale",
            amount = "124.50",
            desc = "Groceries",
            ext = "pdf"
        )
        assertEquals("Receipt_2026-12-23_Costco-Wholesale_124-50_Groceries.pdf", name)
    }

    @Test
    fun slugIsAsciiOnly() {
        val slug = FilenameBuilder.slug("Héllo Wörld!  2026 #1")
        assertTrue(slug.matches(Regex("[A-Za-z0-9-]+")))
        assertEquals("H-Llo-W-Rld-2026-1", slug)
    }

    @Test
    fun capsAt80CharsTruncatingDescFirst() {
        val name = FilenameBuilder.build(
            category = "Contract",
            isoDate = "2026-01-01",
            issuer = "Some Very Long Company Name Holdings",
            amount = null,
            desc = "A very long description that will definitely exceed the filename limit for sure",
            ext = "pdf"
        )
        assertTrue("length was ${name.length}", name.length <= 80)
        assertTrue(name.startsWith("Contract_2026-01-01_"))
        assertTrue(name.endsWith(".pdf"))
    }

    @Test
    fun collisionAddsHashSuffix() {
        val name = FilenameBuilder.build(
            category = "Receipt",
            isoDate = "2026-12-23",
            issuer = "Costco",
            amount = "124.50",
            desc = "Groceries",
            ext = "pdf",
            exists = { it == "Receipt_2026-12-23_Costco_124-50_Groceries.pdf" },
            seed = "abc123"
        )
        assertTrue(name, name.matches(Regex("Receipt_2026-12-23_Costco_124-50_Groceries_[0-9a-f]{4}\\.pdf")))
        assertTrue(name.length <= 80)
    }


    @Test
    fun signedNameAppendsSuffix() {
        val name = FilenameBuilder.signedName("Receipt_2026-12-23_Costco_124-50_Groceries.pdf")
        assertEquals("Receipt_2026-12-23_Costco_124-50_Groceries_Signed.pdf", name)
    }

    @Test
    fun signedNameStaysWithinCap() {
        val base = "Contract_2026-01-01_" + "A".repeat(50) + "_Desc.pdf"
        val name = FilenameBuilder.signedName(base)
        assertTrue("length was ${name.length}", name.length <= 80)
        assertTrue(name.endsWith("_Signed.pdf"))
    }

    @Test
    fun signedNameCollisionAddsHash() {
        val name = FilenameBuilder.signedName(
            "Receipt_2026-12-23_Costco_124-50_Groceries.pdf",
            exists = { it.endsWith("_Signed.pdf") },
            seed = "abc123"
        )
        assertTrue(name, name.matches(Regex("Receipt_2026-12-23_Costco_124-50_Groceries_Signed_[0-9a-f]{4}\\.pdf")))
        assertTrue(name.length <= 80)
    }

    @Test
    fun unknownCategoryFallsBackToOther() {
        val name = FilenameBuilder.build("Whatever", null, null, null, null, "jpg")
        assertTrue(name.startsWith("Other_Undated"))
        assertTrue(name.endsWith(".jpg"))
    }
}

class RuleExtractorTest {

    private val sampleReceipt = """
        COSTCO WHOLESALE
        Store 123 Seattle WA
        12/23/2026  10:42 AM
        Groceries
        Milk 2gal        6.99
        Eggs 24ct        8.49
        Bread            4.25
        TOTAL          ${'$'}124.50
        Cash           ${'$'}130.00
        Change           ${'$'}5.50
        THANK YOU
    """.trimIndent()

    @Test
    fun extractsReceiptFields() {
        val doc = RuleExtractor.extract(sampleReceipt)
        assertEquals("Receipt", doc.category)
        assertEquals("2026-12-23", doc.isoDate)
        assertEquals("124.50", doc.amount)
        assertEquals("Costco Wholesale", doc.issuer)
        assertTrue(doc.confidence >= 0.8)
    }

    @Test
    fun extractsInvoice() {
        val doc = RuleExtractor.extract("ACME LLC\nINVOICE #1042\nDate: 2026-11-02\nAMOUNT DUE ${'$'}300.00\n")
        assertEquals("Invoice", doc.category)
        assertEquals("2026-11-02", doc.isoDate)
        assertEquals("300.00", doc.amount)
    }

    @Test
    fun extractsAmountWhenOcrScramblesLines() {
        // ML Kit grouped this receipt by columns: labels and amounts apart.
        // Invariant: total 124.50 + change 5.50 = cash 130.00.
        val scrambled = "COSTCO WHOLESALE\nStore 123 Seattle WA\nTOTAL\nCash\n4.25\n8.49\n\$124.50\n\$130.00\nTHANK YOU\nChange \$5.50"
        assertEquals("124.50", RuleExtractor.extractAmount(scrambled))
    }

    @Test
    fun blankTextIsOther() {
        val doc = RuleExtractor.extract("")
        assertEquals("Other", doc.category)
        assertTrue(doc.confidence <= 0.2)
    }

    @Test
    fun validateAcceptsBuiltNames() {
        assertEquals(null, FilenameBuilder.validate("Receipt_2026-12-23_Costco-Wholesale_124-50_Groceries.pdf"))
        assertEquals(null, FilenameBuilder.validate("Other_scan.jpg"))
    }

    @Test
    fun validateRejectsBadNames() {
        assertTrue(FilenameBuilder.validate("") != null)
        assertTrue(FilenameBuilder.validate("a".repeat(81) + ".pdf") != null)
        assertTrue(FilenameBuilder.validate(".hidden.pdf") != null)
        assertTrue(FilenameBuilder.validate("Receipt 2026.pdf") != null) // spaces are not slug chars
        assertTrue(FilenameBuilder.validate("Receipt/2026.pdf") != null)
        assertTrue(FilenameBuilder.validate("Receipt..pdf") != null)
        assertTrue(FilenameBuilder.validate("Receipt_2026") != null) // no extension
        assertTrue(FilenameBuilder.validate("Receipt_2026.pd f") != null)
    }
}
