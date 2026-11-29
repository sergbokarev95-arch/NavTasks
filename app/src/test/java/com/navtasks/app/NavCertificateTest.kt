package com.navtasks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate

class NavCertificateTest {
    @Test fun expirationAndReminderDatesAreIndependentOfTasks() {
        val day = LocalDate.of(2030, 1, 1)
        val d = SeaCertificate(title = "CoC", expiry = day.plusDays(90), reminders = listOf(90, 7))
        assertEquals(CertStatus.SOON, certStatus(d, day))
        assertTrue(certDueOn(d, day))
        assertFalse(certDueOn(d, day.plusDays(1)))
        assertTrue(certDueOn(d, d.expiry!!))
        assertEquals(CertStatus.EXPIRED, certStatus(d, d.expiry.plusDays(1)))
        assertFalse(certDueOn(d.copy(expiry = null), day))
        assertEquals(CertStatus.PERMANENT, certStatus(d.copy(expiry = null), day))
    }
    @Test fun metadataRoundTripAndValidation() {
        val doc = SeaCertificate(title = "Medical", category = "medical", expiry = LocalDate.of(2030, 1, 1), number = "123", notes = "test")
        val c = CertCatalog(certDefaults, listOf(doc))
        assertEquals(c, certDecode(certEncode(c)))
        assertTrue(runCatching { certEncode(c.copy(documents = listOf(doc.copy(category = "missing")))) }.isFailure)
        assertTrue(runCatching { certEncode(c.copy(documents = listOf(doc.copy(id = "../invalid")))) }.isFailure)
        assertTrue(runCatching { certEncode(c.copy(documents = listOf(doc.copy(issued = LocalDate.of(2031, 1, 1))))) }.isFailure)
    }
    @Test fun passwordBackupAuthenticatesEveryChunkAndFinalRecord() {
        val password = "strong-test-pass".toCharArray()
        val data = ByteArray(150000) { (it % 251).toByte() }
        val encrypted = ByteArrayOutputStream()
        CertBackupCipher.encrypt(ByteArrayInputStream(data), encrypted, password)
        val bytes = encrypted.toByteArray()
        assertFalse(data.contentEquals(bytes))
        fun restore(b: ByteArray, pwd: CharArray): ByteArray {
            val out = ByteArrayOutputStream()
            CertBackupCipher.decrypt(ByteArrayInputStream(b), out, pwd)
            return out.toByteArray()
        }
        assertArrayEquals(data, restore(bytes, password))
        assertTrue(runCatching { restore(bytes, "wrong-password".toCharArray()) }.isFailure)
        val changed = bytes.copyOf()
        changed[changed.size / 2] = (changed[changed.size / 2].toInt() xor 1).toByte()
        assertTrue(runCatching { restore(changed, password) }.isFailure)
        assertTrue(runCatching { restore(bytes.copyOf(bytes.size - 1), password) }.isFailure)
        assertTrue(runCatching { restore(bytes + byteArrayOf(1), password) }.isFailure)
    }
    @Test fun storageAndAlarmsAreNotVesselProfileExchange() {
        val path = "src/main/java/com/navtasks/app/"
        val storage = File(path + "CertificateStore.kt").readText()
        val alarms = File(path + "NavCertificateAlerts.kt").readText()
        assertTrue(storage.contains("app.noBackupFilesDir"))
        assertFalse(storage.contains("ProfileStore"))
        assertFalse(alarms.contains("ProfileStore"))
        assertTrue(alarms.contains("Notification.VISIBILITY_PRIVATE"))
        assertFalse(alarms.contains("d.title"))
        assertTrue(File(path + "NavTasksUi.kt").readText().contains("today-certificates"))
        assertTrue(File(path + "ReferenceHubUi.kt").readText().contains("reference-certificates"))
        assertTrue(File(path + "CertificateSecurity.kt").readText().contains("FLAG_GRANT_READ_URI_PERMISSION"))
    }
}
