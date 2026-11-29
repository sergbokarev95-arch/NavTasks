package com.navtasks.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NavCertificateScanExportTest {
    private val a = CertAttachment("a", "Scan-1.jpg", "image/jpeg", 100, "a".repeat(64))
    private val b = a.copy(id = "b", mime = "application/pdf")
    private val c = a.copy(id = "c")
    private val d1 = SeaCertificate(id = "d1", title = "Passport", category = "identity", attachments = listOf(a,b))
    private val d2 = SeaCertificate(id = "d2", title = "Passport", category = "identity", attachments = listOf(c))
    private val d3 = SeaCertificate(id = "d3", title = "Medical", category = "medical")
    private val d4 = SeaCertificate(id = "d4", title = "../Medical", category = "medical", attachments = listOf(a.copy(id = "e")))
    private val catalog = CertCatalog(certDefaults, listOf(d1,d2,d3,d4))
    @Test fun categoryAndAllSelectionExcludeMissingScans() {
        val groups = certScanGroups(catalog)
        assertEquals(listOf("identity","medical"), groups.map { it.category.id })
        val ids = groups.first().ids
        val selected = certToggleScanGroup(setOf("d1"),ids)
        assertEquals(setOf("d1","d2"), selected)
        assertEquals(emptySet<String>(), certToggleScanGroup(selected,ids))
        val all = groups.flatMap { it.ids }.toSet()
        assertEquals(setOf("d1","d2","d4"), all)
        assertEquals(listOf(d1,d4),certSelectedScans(catalog,setOf("d1","d3","d4")))
    }
    @Test fun exportedNamesAreFlatUniqueAndOriginalTypesPreserved() {
        val files = certScanFiles(listOf(d1,d2,d4,d2.copy(id="d5")))
        assertEquals(5,files.size)
        assertEquals(5,files.map { it.name.lowercase() }.distinct().size)
        assertTrue(files.all { '/' !in it.name && '\\' !in it.name && !it.name.startsWith(".") })
        assertEquals(listOf(a,b,c),files.take(3).map { it.attachment })
        assertTrue(files[1].name.endsWith(".pdf"))
        assertTrue(files[0].name.endsWith(".jpg"))
    }
    @Test fun scansZipDoesNotContainCatalogAndBackupStaysSeparate() {
        val root = "src/main/java/com/navtasks/app/"
        val store = File(root+"CertificateStore.kt").readText()
        val method = store.substringAfter("fun exportSelectedScans(").substringBefore("fun exportBackup(")
        assertTrue(method.contains("ZipEntry(file.name)"))
        assertTrue(method.contains("verified(it.attachment)"))
        assertFalse(method.contains("catalog.json"))
        assertFalse(method.contains("certEncode"))
        val ui = File(root+"CertificateUi.kt").readText()
        assertTrue(ui.contains("CertificateScanSelection(c, selected"))
        assertTrue(ui.contains("store.exportSelectedScans(it, docs)"))
        assertTrue(ui.contains("store.exportBackup(it)"))
    }
}
