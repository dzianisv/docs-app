package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.OfficeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipOutputStream

/** v0.1.14: .docx/.odt text extraction — these files were never read before. */
class OfficeTextTest {

    private fun zipFile(entries: Map<String, String>): File {
        val file = File.createTempFile("office-test", ".zip")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun docxTextIsExtractedWithParagraphBreaks() {
        val xml = """<?xml version="1.0"?><w:document><w:body>""" +
            """<w:p><w:r><w:t>INVOICE 1042</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t>Acme Consulting LLC</w:t></w:r></w:p>""" +
            """<w:p><w:r><w:t>Total due 450.00</w:t></w:r></w:p>""" +
            """</w:body></w:document>"""
        val file = zipFile(mapOf("word/document.xml" to xml))
        val text = OfficeText.extract(file, "docx")
        assertEquals("INVOICE 1042\nAcme Consulting LLC\nTotal due 450.00", text)
    }

    @Test
    fun entitiesAreUnescaped() {
        val text = OfficeText.xmlToText("<w:p><w:r><w:t>Fish &amp; Chips &lt;5&gt;</w:t></w:r></w:p>")
        assertTrue(text.contains("Fish & Chips <5>"))
    }

    @Test
    fun missingPartAndWrongExtYieldEmpty() {
        val file = zipFile(mapOf("other.xml" to "<x/>"))
        assertEquals("", OfficeText.extract(file, "docx"))
        assertEquals("", OfficeText.extract(file, "pdf"))
    }
}
