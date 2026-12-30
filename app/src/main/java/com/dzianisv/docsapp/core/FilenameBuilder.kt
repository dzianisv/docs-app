package com.dzianisv.docsapp.core

import java.security.MessageDigest

/** Closed category list for document filenames. */
object Categories {
    val ALL = listOf(
        "Receipt", "Invoice", "Contract", "Fine", "Gift-Certificate", "Ticket",
        "Insurance", "Tax", "Medical", "Warranty", "ID", "Letter",
        "Statement", "Certificate", "Other"
    )
}

/**
 * Builds FS-safe filenames: Category_YYYY-MM-DD_Issuer_Amount_Short-desc.ext
 * ASCII slug only, max 80 chars total (desc truncated first), a _<4hex>
 * suffix is appended when [exists] reports a collision.
 */
object FilenameBuilder {
    const val MAX_LENGTH = 80

    /** No single slug token may exceed this (v0.1.16): a name part is a
     *  word or a short name, never a 25-char OCR string. */
    const val MAX_TOKEN_LENGTH = 16

    fun slug(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw.trim()
            .replace(Regex("[^A-Za-z0-9]+"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        if (cleaned.isEmpty()) return ""
        // Capitalize the first letter of each dash-separated word, keep
        // the rest; cap every token at MAX_TOKEN_LENGTH chars.
        return cleaned.split("-").joinToString("-") { word ->
            word.take(MAX_TOKEN_LENGTH)
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    fun amountSlug(amount: String?): String {
        if (amount.isNullOrBlank()) return ""
        val numeric = amount.replace(Regex("[^0-9.]"), "")
        if (numeric.isBlank()) return ""
        return numeric.replace(".", "-").trim('-')
    }

    fun build(
        category: String,
        isoDate: String?,
        issuer: String?,
        amount: String?,
        desc: String?,
        ext: String,
        exists: (String) -> Boolean = { false },
        seed: String = ""
    ): String {
        val cleanExt = ext.lowercase().trimStart('.').ifBlank { "pdf" }
        val cat = if (category in Categories.ALL) category else "Other"
        val datePart = if (!isoDate.isNullOrBlank() && isoDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) isoDate else "Undated"
        val issuerPart = slug(issuer)
        val amountPart = amountSlug(amount)
        var descPart = slug(desc)

        fun assemble(desc: String, suffix: String): String {
            val parts = mutableListOf(cat, datePart)
            if (issuerPart.isNotEmpty()) parts += issuerPart
            if (amountPart.isNotEmpty()) parts += amountPart
            if (desc.isNotEmpty()) parts += desc
            return parts.joinToString("_") + suffix + "." + cleanExt
        }

        var candidate = assemble(descPart, "")
        while (candidate.length > MAX_LENGTH && descPart.isNotEmpty()) {
            descPart = descPart.dropLast(1).trim('-')
            candidate = assemble(descPart, "")
        }
        if (candidate.length > MAX_LENGTH) {
            // Last resort: hard truncate the whole base name.
            val over = candidate.length - MAX_LENGTH
            val base = candidate.removeSuffix(".$cleanExt")
            candidate = base.dropLast(over).trimEnd('_', '-') + "." + cleanExt
        }
        if (exists(candidate)) {
            val hash = sha256Hex(seed + candidate).substring(0, 4)
            var withSuffix = assemble(descPart, "_$hash")
            while (withSuffix.length > MAX_LENGTH && descPart.isNotEmpty()) {
                descPart = descPart.dropLast(1).trim('-')
                withSuffix = assemble(descPart, "_$hash")
            }
            var counter = 1
            var final = withSuffix
            while (exists(final)) {
                val h = sha256Hex(seed + candidate + counter).substring(0, 4)
                final = assemble(descPart, "_$h")
                counter++
            }
            return final
        }
        return candidate
    }

    /**
     * Live validity check for the edit-name screen (wireframe screen 9).
     * Returns a human-readable problem, or null when [name] is a legal
     * DocsApp filename: non-empty, within the cap, slug characters plus
     * one dot before a short alphanumeric extension, no leading dot.
     */
    fun validate(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "Name is empty"
        if (trimmed.length > MAX_LENGTH) return "Name is ${trimmed.length} characters — max is $MAX_LENGTH"
        if (trimmed.startsWith(".")) return "Name must not start with a dot"
        if (trimmed.contains('/') || trimmed.contains('\\')) return "Name must not contain slashes"
        if (!trimmed.matches(Regex("[A-Za-z0-9._-]+"))) return "Only letters, digits, dot, dash and underscore"
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0 || dot == trimmed.length - 1) return "Name needs a file extension, e.g. .pdf"
        val ext = trimmed.substring(dot + 1)
        if (!ext.matches(Regex("[A-Za-z0-9]{2,5}"))) return "Extension must be 2–5 letters or digits"
        if (trimmed.contains("..")) return "Name must not contain \"..\""
        return null
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Signed copy name: same name + "_Signed" before the extension, still
     * within the 80-char cap (base truncated when needed), hash suffix on
     * collision.
     */
    fun signedName(filename: String, exists: (String) -> Boolean = { false }, seed: String = ""): String {
        val dot = filename.lastIndexOf('.')
        val base = if (dot > 0) filename.substring(0, dot) else filename
        val ext = if (dot > 0) filename.substring(dot + 1) else "pdf"
        var trimmed = base
        while (trimmed.length + "_Signed".length + 1 + ext.length > MAX_LENGTH && trimmed.isNotEmpty()) {
            trimmed = trimmed.dropLast(1).trimEnd('_', '-')
        }
        var candidate = trimmed + "_Signed." + ext
        if (exists(candidate)) {
            val hash = sha256Hex(seed + candidate).substring(0, 4)
            var withHash = trimmed + "_Signed_" + hash + "." + ext
            while (withHash.length > MAX_LENGTH && trimmed.isNotEmpty()) {
                trimmed = trimmed.dropLast(1).trimEnd('_', '-')
                withHash = trimmed + "_Signed_" + hash + "." + ext
            }
            candidate = withHash
            var counter = 1
            while (exists(candidate)) {
                val h = sha256Hex(seed + filename + counter).substring(0, 4)
                candidate = trimmed + "_Signed_" + h + "." + ext
                counter++
            }
        }
        return candidate
    }
}
