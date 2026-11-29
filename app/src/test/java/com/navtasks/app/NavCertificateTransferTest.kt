package com.navtasks.app

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NavCertificateTransferTest {
    @Test fun detectArchivesWithoutConsumingInput() {
        val zip = byteArrayOf(0x50,0x4b,0x03,0x04,1,2,3,4,5)
        val encrypted = "NAVCERT1legacy".toByteArray()
        for ((data,expected) in listOf(zip to CertBackupFormat.PLAIN_ZIP, encrypted to CertBackupFormat.ENCRYPTED, "PDF".toByteArray() to CertBackupFormat.UNKNOWN)) {
            assertEquals(expected, inspectCertBackup(ByteArrayInputStream(data)))
            val (format,source) = openCertBackup(ByteArrayInputStream(data))
            assertEquals(expected,format)
            assertArrayEquals(data,source.readBytes())
        }
        assertEquals(CertBackupFormat.UNKNOWN, certBackupFormat(byteArrayOf()))
    }
    @Test fun normalTransferNeedsNoPasswordAndCategoryManagementIsRemoved() {
        val ui = File("src/main/java/com/navtasks/app/CertificateUi.kt").readText()
        val store = File("src/main/java/com/navtasks/app/CertificateStore.kt").readText()
        assertFalse(ui.contains("categoriesOpen"))
        assertFalse(ui.contains("categoryEdit"))
        assertTrue(ui.contains("c.categories, c.documents"))
        assertTrue(ui.contains("store.exportBackup(it)"))
        assertTrue(ui.contains("CertBackupFormat.PLAIN_ZIP -> restoreArchive(uri)"))
        assertTrue(ui.contains("CertBackupFormat.ENCRYPTED ->"))
        assertTrue(ui.contains("certShareIntent(context, store, docs, lang)"))
        assertTrue(store.contains("copyBounded(source, out, 540L * 1024 * 1024)"))
        assertTrue(store.contains("if (docs.any { it.id == d.id }) continue"))
        assertTrue(store.contains("verified(dest)"))
    }
}
