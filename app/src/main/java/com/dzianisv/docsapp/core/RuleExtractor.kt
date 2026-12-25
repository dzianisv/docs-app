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

    fun extractCategory(text: String): String {
        val t = text.uppercase()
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
                if (cleaned.isNotEmpty() && NameQuality.isMeaningful(cleaned)) {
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
                if (cleaned.isNotEmpty() && NameQuality.isMeaningful(cleaned)) return cleaned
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
