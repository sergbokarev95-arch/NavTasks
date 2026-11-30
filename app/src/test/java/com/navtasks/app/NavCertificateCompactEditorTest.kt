package com.navtasks.app

import java.time.LocalDate
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NavCertificateCompactEditorTest {
    @Test fun fiveYearSuggestionRespectsManualAndIndefiniteExpiry() {
        val issue = LocalDate.of(2024,2,29)
        val d = SeaCertificate(title="Test")
        val auto = certWithIssueDate(d,issue,false)
        assertEquals(LocalDate.of(2029,2,28),auto.expiry)
        assertEquals(issue.plusDays(2).plusYears(5),certWithIssueDate(auto,issue.plusDays(2),false).expiry)
        val manual = auto.copy(expiry=issue.plusYears(2))
        assertEquals(manual.expiry,certWithIssueDate(manual,issue.plusDays(1),false).expiry)
        assertNull(certWithIssueDate(d,issue,true).expiry)
    }
    @Test fun actualCalendarMonthsAndLegacyDaysBothSchedule() {
        val end = LocalDate.of(2028,3,31)
        val d = SeaCertificate(title="Test",expiry=end,reminders=listOf(7),reminderMonths=certDefaultReminderMonths)
        assertTrue(certDueOn(d,LocalDate.of(2028,2,29)))
        assertTrue(certDueOn(d,LocalDate.of(2027,12,31)))
        assertTrue(certDueOn(d,LocalDate.of(2027,9,30)))
        assertTrue(certDueOn(d,LocalDate.of(2027,3,31)))
        assertTrue(certDueOn(d,end.minusDays(7)))
        assertTrue(certDueOn(d,end))
        assertFalse(certDueOn(d.copy(expiry=null),end))
        val catalog=CertCatalog(certDefaults,listOf(d))
        assertEquals(catalog,certDecode(certEncode(catalog)))
        val old=certEncode(CertCatalog(certDefaults,listOf(d.copy(reminderMonths=emptyList())))).replace(",\"reminderMonths\":[]","")
        val decoded=certDecode(old).documents.single()
        assertTrue(decoded.reminderMonths.isEmpty())
        assertEquals(listOf(7),decoded.reminders)
    }
    @Test fun compactPickerAndSchedulerUseSharedDateCalculation() {
        val root="src/main/java/com/navtasks/app/"
        val ui=File(root+"CertificateUi.kt").readText()
        assertTrue(ui.contains("modifier = Modifier.heightIn(max = 300.dp)"))
        assertTrue(ui.contains("certWithIssueDate(d, it, indefiniteConfirmed)"))
        assertTrue(ui.contains("editor = SeaCertificate(category = \"\", reminders = emptyList(), reminderMonths = emptyList())"))
        assertTrue(File(root+"NavCertificateAlerts.kt").readText().contains("docs.flatMap(::certReminderDates)"))
    }
}
