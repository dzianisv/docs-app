package com.dzianisv.docsapp.core

import java.io.File
import java.util.zip.ZipInputStream

/**
 * Text extraction for Office documents (v0.1.14). A .docx/.odt is a zip
 * with the document text in one XML part; until now these files were
 * never read at all — the pipeline named them from their file name at
 * 0.3 confidence and indexed no text, so a discovered invoice .docx
 * was unsearchable and misclassified. Pure JVM (java.util.zip), so it
 * is unit-testable off-device.
 */
object OfficeText {

    /** Extracts the document text, or "" when the file has none / is unreadable. */
    fun extract(file: File, ext: String): String {
        val part = when (ext.lowercase()) {
            "docx" -> "word/document.xml"
            "odt" -> "content.xml"
            else -> return ""
        }
        return try {
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == part) {
                        return xmlToText(zip.readBytes().toString(Charsets.UTF_8))
                    }
                    entry = zip.nextEntry
                }
                ""
            }
        } catch (e: Exception) {
            ""
        }
    }

    /** XML -> plain text: paragraph ends become newlines, tags are dropped, entities unescaped. */
    fun xmlToText(xml: String): String {
        var t = xml
            .replace(Regex("</w:p>\\s*"), "\n")
            .replace(Regex("</text:p>\\s*"), "\n")
            .replace(Regex("<w:tab[^>]*/>"), "\t")
            .replace(Regex("<[^>]+>"), "")
        t = t.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
        return t.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}
