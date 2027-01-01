package com.dzianisv.docsapp.core

/** Result of the naming pipeline for one document. */
data class ExtractedDoc(
    val category: String,
    val isoDate: String?,
    val issuer: String?,
    val amount: String?,
    val desc: String?,
    val confidence: Double
)

/**
 * Quality gate for name parts (v0.1.12): a description or issuer token
 * must be a real word or name, not OCR symbol soup. Den's phone showed
 * the proposal "Other_Undated_9-59-M-G-M_AgentPod-Builder.png" — the
 * "issuer" was the status-bar line "9:59 M G M" (time + icon glyphs
 * OCR'd as single letters). A part passes only when it contains at
 * least one real word (a run of 3+ letters) and letters make up at
 * least half of its alphanumeric characters (kills "IMG_4821",
 * "Screenshot_20261223_222501", "9 59 M G M"). Trade-off, accepted:
 * short symbolic issuers like "AT&T" or "W-2" fail the gate and the
 * document is named by its other fields instead.
 */
object NameQuality {
    fun isMeaningful(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val letters = raw.count { it.isLetter() }
        val alnum = raw.count { it.isLetterOrDigit() }
        if (alnum == 0 || letters == 0) return false
        if (letters * 2 < alnum) return false
        // At least one token that starts with a run of 3+ letters.
        return raw.split(Regex("[^A-Za-z0-9]+")).any { token ->
            token.takeWhile { it.isLetter() }.length >= 3
        }
    }

    /**
     * Gibberish gate (v0.1.16): a part can pass [isMeaningful] and still
     * be an OCR-garbled random string — Den's phone showed the proposal
     * "ID_Undated_Meimihhckhmhehtp_000-MAMH9CTMEAHKAJD.pdf", where both
     * name parts are random character strings that happen to be mostly
     * letters. A token looks random when any of these hold:
     *  - 7+ letters with a run of 5+ consonants ("Meimihhckhmhehtp");
     *  - 7+ letters with almost no vowels (vowel ratio < 0.18);
     *  - hash-like: 10+ chars mixing digits with a long all-uppercase
     *    letter run ("MAMH9CTMEAHKAJD").
     * Trade-off, accepted (same class as the isMeaningful trade-off):
     * an occasional consonant-heavy real name (a Slavic surname) is
     * dropped and the document gets the clean fallback name instead —
     * a wrong-but-clean name beats letter soup, and the user can
     * always rename.
     */
    fun isGibberish(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return raw.split(Regex("[^A-Za-z0-9]+")).any { token -> tokenLooksRandom(token) }
    }

    private val KEYBOARD_ROWS = listOf(
        "qwertyuiop", "asdfghjkl", "zxcvbnm",
        "poiuytrewq", "lkjhgfdsa", "mnbvcxz"
    )

    private fun tokenLooksRandom(token: String): Boolean {
        val letters = token.filter { it.isLetter() }
        // Vowels for the ratio: aeiou, plus 'y' when it is not the
        // first letter ("rhythm", "Krzysztof" keep their vowel).
        fun vowelCount(s: String): Int = s.mapIndexed { i, c ->
            val lc = c.lowercaseChar()
            lc in "aeiou" || (lc == 'y' && i > 0)
        }.count { it }
        // No vowels at all in 5+ letters: "zzqqx", "bcdfg".
        if (letters.length >= 5 && vowelCount(letters) == 0) return true
        // Almost no vowels in 6+ letters. 15%, not 18: "Rhythm" is
        // 1/6 = 16.7% and is a real word (the y-vowel counts); the
        // mash tokens this rule used to catch at 18% ("hjklpo",
        // "asdfgh", "qwertz") are still caught by the keyboard-row
        // rule below.
        if (letters.length >= 6 && vowelCount(letters) * 100 < letters.length * 15) return true
        if (letters.length >= 7) {
            var run = 0
            letters.forEachIndexed { i, c ->
                val lc = c.lowercaseChar()
                val isVowel = lc in "aeiou" || (lc == 'y' && i > 0)
                run = if (isVowel) 0 else run + 1
                if (run >= 5) return true
            }
            if (run >= 5) return true
        }
        // Keyboard mash: a 4+ char run along a keyboard row ("asdf",
        // "qwer") inside a 6+ char token.
        val lower = token.lowercase()
        if (token.length >= 6 && KEYBOARD_ROWS.any { row ->
                (0..row.length - 4).any { i -> lower.contains(row.substring(i, i + 4)) }
            }
        ) {
            return true
        }
        val hasDigit = token.any { it.isDigit() }
        if (hasDigit && token.length >= 10 && letters.length >= 8 &&
            letters.all { it.isUpperCase() }
        ) {
            return true
        }
        return false
    }

    /** A name part is usable only when it is meaningful AND not gibberish. */
    fun isUsable(raw: String?): Boolean = isMeaningful(raw) && !isGibberish(raw)
}

/**
 * Rule-based extractor: dates, amounts, issuer and category heuristics
 * over OCR text. No network, no ML — runs first, Gemini only refines.
 */
object RuleExtractor {

    private val isoDateRe = Regex("""(20\d{2})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val usDateRe = Regex("""(\d{1,2})\s*[/.-]\s*(\d{1,2})\s*[/.-]\s*(20\d{2})""")
    private val monthNameRe = Regex(
        """(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\.?\s+(\d{1,2}),?\s+(20\d{2})""",
        RegexOption.IGNORE_CASE
    )
    private val moneyRe = Regex("""\$\s?(\d{1,3}(?:,\d{3})*(?:\.\d{2})|\d+\.\d{2})""")
    private val totalRe = Regex(
        """(TOTAL|AMOUNT DUE|BALANCE DUE|GRAND TOTAL)[^\d$]*\$\s?(\d{1,3}(?:,\d{3})*(?:\.\d{2})|\d+\.\d{2})""",
        RegexOption.IGNORE_CASE
    )

    private val months = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )

    fun extractDate(text: String): String? {
        isoDateRe.find(text)?.let { m ->
            return iso(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        usDateRe.find(text)?.let { m ->
            return iso(m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        monthNameRe.find(text)?.let { m ->
            val month = months[m.groupValues[1].lowercase().take(3)] ?: return null
            return iso(m.groupValues[3].toInt(), month, m.groupValues[2].toInt())
        }
        return null
    }

    private fun iso(y: Int, mo: Int, d: Int): String? =
        if (mo in 1..12 && d in 1..31) "%04d-%02d-%02d".format(y, mo, d) else null

    fun extractAmount(text: String): String? {
        totalRe.find(text)?.let { return it.groupValues[2].replace(",", "") }
        val all = moneyRe.findAll(text).map { it.groupValues[1].replace(",", "") }.toList()
        if (all.isEmpty()) return null
        // Receipt invariant, useful when OCR scrambles lines and the TOTAL
        // label lands far from its amount: total + change = cash tendered.
        // If such a triple exists, the total is the amount that is neither
        // the cash nor the change.
        val values = all.mapNotNull { it.toDoubleOrNull() }.distinct()
        if (text.contains("TOTAL", ignoreCase = true) && values.size >= 3) {
            for (cash in values) {
                for (change in values) {
                    if (change >= cash) continue
                    val total = cash - change
                    val match = values.firstOrNull { kotlin.math.abs(it - total) < 0.011 }
                    if (match != null && match != change && match > change) {
                        return if (match % 1.0 == 0.0) match.toInt().toString() + ".00"
                               else "%.2f".format(java.util.Locale.US, match)
                    }
                }
            }
        }
        return all.maxByOrNull { it.toDoubleOrNull() ?: 0.0 }
    }

    /**
     * Document-identity evidence (v0.1.27): markers that say what a
     * document IS, as opposed to topics it merely mentions. A tax
     * return is full of other categories' vocabulary — health-insurance
     * premiums on Schedule A, medical expenses, withholding — and the
     * flat first-match order in [extractCategory] let the word
     * "insurance" anywhere in a 12-page FreeTaxUSA return classify the
     * whole return as Insurance (Den's phone, 2026-12-31: his tax
     * return was filed as Insurance_2026-12-28_…). Identity evidence
     * is therefore evaluated BEFORE every topic keyword here, and the
     * same precedence is applied after AI refinement in the pipeline
     * merge: a document carrying tax-return identity markers is Tax,
     * whatever else it talks about.
     */
    fun strongCategory(text: String): String? =
        if (hasTaxReturnEvidence(text.uppercase())) "Tax" else null

    private val scheduleRe = Regex("""\bSCHEDULE\s+[A-Z]{1,2}\b""")

    /** Tax-preparation software produces tax documents and nothing else. */
    private val taxPreparers = listOf(
        "FREETAXUSA", "TURBOTAX", "H&R BLOCK", "HR BLOCK", "TAXACT",
        "TAXSLAYER", "JACKSON HEWITT", "LIBERTY TAX", "CREDIT KARMA TAX",
        "CASH APP TAXES"
    )

    private fun hasTaxReturnEvidence(t: String): Boolean {
        if ("TAX RETURN" in t || "TAX STATEMENT" in t) return true
        if ("1040" in t || "W-2" in t || "1099" in t) return true
        if ("ADJUSTED GROSS INCOME" in t || "TAXABLE INCOME" in t) return true
        if ("INTERNAL REVENUE SERVICE" in t) return true
        if (scheduleRe.containsMatchIn(t)) return true
        if (taxPreparers.any { it in t }) return true
        return false
    }

    fun extractCategory(text: String): String {
        val t = text.uppercase()
        strongCategory(text)?.let { return it }
        return when {
            "GIFT CERTIFICATE" in t || "GIFT CARD" in t -> "Gift-Certificate"
            "PARKING TICKET" in t || "CITATION" in t || "FINE" in t || "VIOLATION" in t -> "Fine"
            "INVOICE" in t -> "Invoice"
            "CONTRACT" in t || "AGREEMENT" in t -> "Contract"
            "INSURANCE" in t || "POLICY NO" in t || "POLICY NUMBER" in t -> "Insurance"
            "W-2" in t || "1040" in t || "TAX RETURN" in t || "TAX STATEMENT" in t -> "Tax"
            "PRESCRIPTION" in t || "CLINIC" in t || "MEDICAL" in t || "PATIENT" in t -> "Medical"
            "WARRANTY" in t -> "Warranty"
            "PASSPORT" in t || "DRIVER LICENSE" in t || "DRIVER'S LICENSE" in t -> "ID"
            "BOARDING PASS" in t || "ADMIT ONE" in t || "TICKET" in t -> "Ticket"
            "STATEMENT" in t || "ACCOUNT SUMMARY" in t -> "Statement"
            "CERTIFICATE OF" in t -> "Certificate"
            "RECEIPT" in t || "TOTAL" in t && "$" in t -> "Receipt"
            else -> "Other"
        }
    }

    fun extractIssuer(text: String): String? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in lines.take(4)) {
            val letters = line.count { it.isLetter() }
            if (letters >= 3 && line.length <= 40 && !line.any { it == '$' }) {
                val cleaned = line.replace(Regex("[^A-Za-z0-9 &.'-]"), " ").trim()
                // v0.1.12: symbol soup ("9 59 M G M") is not an issuer.
                // v0.1.16: neither is a random character string.
                if (cleaned.isNotEmpty() && NameQuality.isUsable(cleaned)) {
                    return cleaned.split(Regex("\\s+")).joinToString(" ") { w ->
                        if (w.length > 1 && w.all { it.isUpperCase() || !it.isLetter() }) {
                            w.lowercase().replaceFirstChar { it.uppercase() }
                        } else w
                    }
                }
            }
        }
        return null
    }

    fun extractDesc(text: String, category: String): String? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // First plausible item line: has letters, no $, not a header keyword.
        val skip = listOf("TOTAL", "SUBTOTAL", "TAX", "CHANGE", "CASH", "VISA", "MASTERCARD", "THANK YOU", "STORE", "TEL", "PHONE")
        for (line in lines.drop(1)) {
            val up = line.uppercase()
            if (line.length in 3..30 && line.any { it.isLetter() } && '$' !in line &&
                skip.none { up.startsWith(it) } && extractDate(line) == null
            ) {
                val cleaned = line.replace(Regex("[^A-Za-z0-9 ]"), "").trim()
                if (cleaned.isNotEmpty() && NameQuality.isUsable(cleaned)) return cleaned
            }
        }
        return when (category) {
            "Receipt" -> "Purchase"
            "Invoice" -> "Billing"
            else -> null
        }
    }

    fun extract(text: String): ExtractedDoc {
        if (text.isBlank()) return ExtractedDoc("Other", null, null, null, null, 0.1)
        val category = extractCategory(text)
        val date = extractDate(text)
        val amount = extractAmount(text)
        val issuer = extractIssuer(text)
        val desc = extractDesc(text, category)
        var score = 0.0
        if (category != "Other") score += 0.3
        if (date != null) score += 0.25
        if (amount != null) score += 0.2
        if (issuer != null) score += 0.25
        return ExtractedDoc(category, date, issuer, amount, desc, minOf(score, 0.95))
    }
}
