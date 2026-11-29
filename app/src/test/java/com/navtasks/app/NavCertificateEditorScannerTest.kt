package com.navtasks.app
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NavCertificateEditorScannerTest {
    @Test fun templatesHaveStableUniqueIdsAndDetectOldAndNewEntries() {
        assertEquals(certTemplates.size,certTemplates.map{it.id}.distinct().size)
        assertTrue(certTemplates.all { t -> certDefaults.any { it.id==t.category } })
        val t=certTemplates.first { it.id=="coc" }
        val legacy=SeaCertificate(title="Certificate of Competency",category="competency")
        assertTrue(certTemplateUsed(t,listOf(legacy)))
        assertFalse(certTemplateUsed(t,listOf(legacy),legacy.id))
        val renamed=legacy.copy(title="Renewed certificate",templateId=t.id)
        assertTrue(certTemplateUsed(t,listOf(renamed)))
        val round=certDecode(certEncode(CertCatalog(certDefaults,listOf(renamed))))
        assertEquals(t.id,round.documents.single().templateId)
        val old=certEncode(CertCatalog(certDefaults,listOf(legacy))).replace(",\"templateId\":\"\"","")
        assertNull(certDecode(old).documents.single().templateId)
    }
    @Test fun documentDetectionAndManualQuadAreConservative() {
        val w=120; val h=160
        val data=IntArray(w*h){ i -> if(i%w in 20..99 && i/w in 25..134) 225 else 35 }
        val quad=detectScanQuad(ScanGray(w,h,data))
        assertNotNull(quad)
        assertTrue(quad!!.valid())
        assertTrue(quad.area() in .40f.. .50f)
        assertNull(detectScanQuad(ScanGray(w,h,IntArray(w*h){150})))
        assertFalse(ScanQuad(listOf(ScanPoint(0f,0f),ScanPoint(1f,1f),ScanPoint(1f,0f),ScanPoint(0f,1f))).valid())
        val stable=ScanStability()
        assertFalse(stable.update(quad,0))
        assertFalse(stable.update(quad,200))
        assertFalse(stable.update(quad,400))
        assertTrue(stable.update(quad,700))
        assertFalse(stable.update(null,800))
    }
    @Test fun scannerUsesLocalCameraAndDoesNotBypassLockOrPublishGalleryFiles() {
        val root="src/main/java/com/navtasks/app/"
        val ui=File(root+"CertificateUi.kt").readText()
        val scan=File(root+"CertificateScanner.kt").readText()
        val store=File(root+"CertificateStore.kt").readText()
        assertTrue(ui.contains("unlocked && scannerOpen && editor != null"))
        assertTrue(ui.contains("NavLiquidGlassAddButton(p, backdrop, add)"))
        assertTrue(ui.contains("enabled = !used"))
        assertTrue(scan.contains("isFocusSuccessful"))
        assertTrue(scan.contains("setPolyToPoly"))
        assertTrue(scan.contains("ActivityResultContracts.RequestPermission"))
        assertFalse(scan.contains("MediaStore"))
        assertTrue(store.contains("app.noBackupFilesDir"))
        assertTrue(store.contains("fun importScan"))
    }
}
