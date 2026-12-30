package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.FilenameBuilder
import com.dzianisv.docsapp.core.NameQuality
import com.dzianisv.docsapp.core.RuleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12: the name-part quality gate. Den's phone (v0.1.6) showed the
 * proposal "Other_Undated_9-59-M-G-M_AgentPod-Builder.png" — the
 * "issuer" was OCR of a status bar ("9:59" + icon glyphs read as the
 * single letters M G M). Symbol soup must never become a name part.
 */
class NameQualityTest {

    @Test
    fun nameQualityRejectsSymbolSoup() {
        assertFalse(NameQuality.isMeaningful("9 59 M G M"))
        assertFalse(NameQuality.isMeaningful("9:59 M G M"))
        assertFalse(NameQuality.isMeaningful("IMG_4821"))
        assertFalse(NameQuality.isMeaningful("Screenshot_20261223_222501"))
        assertFalse(NameQuality.isMeaningful("123456"))
        assertFalse(NameQuality.isMeaningful(""))
        assertFalse(NameQuality.isMeaningful(null))
        // Documented trade-off: short symbolic names fail the gate.
        assertFalse(NameQuality.isMeaningful("AT&T"))
        assertFalse(NameQuality.isMeaningful("W-2"))
    }

    @Test
    fun nameQualityAcceptsRealWords() {
        assertTrue(NameQuality.isMeaningful("Costco Wholesale"))
        assertTrue(NameQuality.isMeaningful("AgentPod Builder"))
        assertTrue(NameQuality.isMeaningful("Rent Agreement"))
        assertTrue(NameQuality.isMeaningful("SeedContract"))
        assertTrue(NameQuality.isMeaningful("Groceries"))
    }

    @Test
    fun statusBarLineIsNotAnIssuer() {
        // The exact Den case: first OCR line is a status bar.
        val text = "9:59 M G M\nAgentPod Builder\nTOTAL \$5.00"
        val extracted = RuleExtractor.extract(text)
        assertEquals("AgentPod Builder", extracted.issuer)
        val name = FilenameBuilder.build(
            extracted.category, extracted.isoDate, extracted.issuer,
            extracted.amount, extracted.desc, "png", seed = "x"
        )
        assertFalse("name must not contain the status-bar soup: $name", name.contains("9-59"))
    }

    @Test
    fun junkOnlyTextYieldsNoNamePartsAndZeroConfidence() {
        val extracted = RuleExtractor.extract("9:59\nM G M\n123 4567\n####")
        assertNull(extracted.issuer)
        assertNull(extracted.desc)
        assertEquals(0.0, extracted.confidence, 0.0001)
    }

    @Test
    fun gibberishTokensAreDetected() {
        // Den's real proposal parts (v0.1.15, his phone):
        // "ID_Undated_Meimihhckhmhehtp_000-MAMH9CTMEAHKAJD.pdf"
        assertTrue(NameQuality.isGibberish("Meimihhckhmhehtp"))
        assertTrue(NameQuality.isGibberish("000-MAMH9CTMEAHKAJD"))
        assertTrue(NameQuality.isGibberish("MAMH9CTMEAHKAJD"))
        assertTrue(NameQuality.isGibberish("xkcdqwzxjkl"))
        // Short keyboard mash — the first gate missed these (they are
        // under 7 letters) and a proposal shipped in the smoke
        // screenshots as "Other_Undated_Asdfgh-Hjklpo-Zzqqx_...".
        assertTrue(NameQuality.isGibberish("asdfgh hjklpo zzqqx"))
        assertTrue(NameQuality.isGibberish("qwertz"))
        assertTrue(NameQuality.isGibberish("zzqqx"))
        // Real words and names are not gibberish.
        assertFalse(NameQuality.isGibberish("Costco Wholesale"))
        assertFalse(NameQuality.isGibberish("Schwarzenegger"))
        assertFalse(NameQuality.isGibberish("Northwind"))
        assertFalse(NameQuality.isGibberish("Rhythm"))
        assertFalse(NameQuality.isGibberish("Krzysztof"))
        assertFalse(NameQuality.isGibberish("Invoice 1042"))
        assertFalse(NameQuality.isGibberish(null))
        assertFalse(NameQuality.isGibberish(""))
    }

    @Test
    fun gibberishOnlyTextYieldsNoNameParts() {
        val extracted = RuleExtractor.extract("Meimihhckhmhehtp\n000 MAMH9CTMEAHKAJD\nxkcdqwzxjkl")
        assertNull(extracted.issuer)
        assertNull(extracted.desc)
        val name = FilenameBuilder.build(
            extracted.category, extracted.isoDate, extracted.issuer,
            extracted.amount, extracted.desc, "pdf", seed = "x"
        )
        assertFalse(name.contains("Meimihhckhmhehtp"))
        assertFalse(name.contains("MAMH9CTMEAHKAJD"))
    }

    @Test
    fun slugTokensAreCappedAt16Chars() {
        val name = FilenameBuilder.build(
            "Receipt", "2026-12-01",
            "AVeryLongIssuerNameThatGoesOnForever",
            "12.00", "AnExtremelyLongDescriptionTokenHere", "pdf", seed = "x"
        )
        val tokens = name.removeSuffix(".pdf").split("_", "-")
        assertTrue(
            "every token ≤ 16 chars in $name: $tokens",
            tokens.all { it.length <= FilenameBuilder.MAX_TOKEN_LENGTH }
        )
    }

    @Test
    fun costcoReceiptStillExtracts() {
        val text = "COSTCO WHOLESALE\n123 Main Street\nGroceries 12.99\nTOTAL \$124.50"
        val extracted = RuleExtractor.extract(text)
        assertEquals("Receipt", extracted.category)
        assertEquals("Costco Wholesale", extracted.issuer)
        assertEquals("124.50", extracted.amount)
        // category 0.3 + amount 0.2 + issuer 0.25 (no date in this text)
        assertEquals(0.75, extracted.confidence, 0.0001)
    }
}
