package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.Discovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

/**
 * v0.1.7 documents-only discovery (Den, 2026-12-23): the Files app's
 * Documents category is a MIME-type filter. Photos and screenshots are
 * never documents, whatever folder they sit in.
 */
class DiscoveryDocumentsTest {

    @Test
    fun documentMimesAreDocuments() {
        for (mime in listOf(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/rtf", "text/rtf",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.presentation",
            "application/epub+zip"
        )) {
            assertTrue("$mime must be a document", Discovery.isDocumentMime(mime))
        }
    }

    @Test
    fun plainTextIsNotADocument() {
        // Den (2026-12-24): "For some reason it shows txt. Not reason."
        assertFalse(Discovery.isDocumentMime("text/plain"))
        assertFalse(Discovery.isDocumentMime("text/csv"))
        assertTrue(Discovery.isPlainTextFile("notes.txt", null))
        assertTrue(Discovery.isPlainTextFile("data.csv", "text/csv"))
        assertTrue(Discovery.isPlainTextFile("export", "text/plain"))
        assertFalse(Discovery.isPlainTextFile("contract.pdf", "application/pdf"))
    }

    @Test
    fun purgeRemovesDiscoveredTextFiles() {
        assertTrue(
            Discovery.isPurgeableTextFile(
                source = "discovered", status = "PENDING",
                filename = "Other_Undated_notes.txt",
                localPath = "/data/files/pending/3f2a1c.txt"
            )
        )
        assertTrue(
            Discovery.isPurgeableTextFile(
                source = "legacy", status = "PENDING",
                filename = "Other_Undated_data.csv",
                localPath = "/data/files/pending/3f2a1c.csv"
            )
        )
    }

    @Test
    fun purgeKeepsAcceptedImportedAndRealDocuments() {
        // Accepted = the user's library; stays.
        assertFalse(
            Discovery.isPurgeableTextFile(
                "legacy", "ACCEPTED", "Other_Undated_notes.txt", null
            )
        )
        // Explicit import stays.
        assertFalse(
            Discovery.isPurgeableTextFile(
                "import", "PENDING", "Other_Undated_notes.txt",
                "/data/files/pending/3f2a1c.txt"
            )
        )
        // SAF library folder item stays.
        assertFalse(
            Discovery.isPurgeableTextFile(
                "saf", "PENDING", "Other_Undated_notes.txt",
                "/data/files/pending/3f2a1c.txt"
            )
        )
        // A real document is never purgeable as text.
        assertFalse(
            Discovery.isPurgeableTextFile(
                "discovered", "PENDING", "Contract_2026-01-01_Agreement.pdf",
                "/data/files/pending/3f2a1c.pdf"
            )
        )
    }

    @Test
    fun imageMimesAreNotDocuments() {
        for (mime in listOf("image/jpeg", "image/png", "image/heic", "image/webp")) {
            assertFalse("$mime must not be auto-discovered", Discovery.isDocumentMime(mime))
        }
        assertFalse(Discovery.isDocumentMime(null))
        assertFalse(Discovery.isDocumentMime("application/octet-stream"))
    }

    @Test
    fun imageDetectionByNameOrMime() {
        assertTrue(Discovery.isImageFile("PXL_20261223_120000.jpg", null))
        assertTrue(Discovery.isImageFile("Screenshot_2026.png", "image/png"))
        assertTrue(Discovery.isImageFile("photo.heic", null))
        assertFalse(Discovery.isImageFile("contract.pdf", "application/pdf"))
        assertFalse(Discovery.isImageFile("notes.txt", "text/plain"))
    }

    @Test
    fun purgeRemovesLegacyPendingDiscoveredImages() {
        // The exact junk from Den's phone: a screenshot proposed as a doc.
        assertTrue(
            Discovery.isPurgeableImage(
                source = "legacy", status = "PENDING",
                filename = "Other_Undated_9-59-M-G-M_AgentPod-Builder.png",
                localPath = "/data/files/pending/3f2a1c.png"
            )
        )
        assertTrue(
            Discovery.isPurgeableImage(
                source = "discovered", status = "PENDING",
                filename = "Other_Undated_photo.jpg",
                localPath = "/data/files/pending/3f2a1c.jpg"
            )
        )
    }

    @Test
    fun purgeKeepsScansSamplesImportsSafAndLibrary() {
        // Scanner output (scan- prefix) stays.
        assertFalse(
            Discovery.isPurgeableImage(
                "legacy", "PENDING", "Receipt_2026-01-01_Shop.jpg",
                "/data/files/pending/scan-3f2a1c.jpg"
            )
        )
        // Sample receipt stays.
        assertFalse(
            Discovery.isPurgeableImage(
                "legacy", "PENDING", "Receipt_2026-01-01_Sample.png",
                "/data/files/pending/sample-3f2a1c.png"
            )
        )
        // Explicit import stays, even as a pending photo.
        assertFalse(
            Discovery.isPurgeableImage(
                "import", "PENDING", "Other_Undated_photo.jpg",
                "/data/files/pending/3f2a1c.jpg"
            )
        )
        // SAF library folder image stays.
        assertFalse(
            Discovery.isPurgeableImage(
                "saf", "PENDING", "Other_Undated_scan.jpg",
                "/data/files/pending/3f2a1c.jpg"
            )
        )
        // Accepted = the user's library; stays whatever its type.
        assertFalse(
            Discovery.isPurgeableImage(
                "legacy", "ACCEPTED", "Other_Undated_photo.png", null
            )
        )
        // Documents are never purgeable.
        assertFalse(
            Discovery.isPurgeableImage(
                "legacy", "PENDING", "Contract_2026-01-01_Agreement.pdf",
                "/data/files/pending/3f2a1c.pdf"
            )
        )
    }
}
