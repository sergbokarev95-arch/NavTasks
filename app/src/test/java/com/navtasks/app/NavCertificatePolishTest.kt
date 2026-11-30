package com.navtasks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class NavCertificatePolishTest {
    @Test fun newRecordsOnlyRemindAtExpiryUntilUserSelectsLead() {
        val expiry = LocalDate.of(2031,12,1)
        val d = SeaCertificate(title="Test", expiry=expiry, reminders=emptyList(), reminderMonths=emptyList())
        assertEquals(listOf(expiry), certReminderDates(d))
        assertEquals(listOf(expiry.minusMonths(3),expiry), certReminderDates(d.copy(reminderMonths=listOf(3))))
    }
    @Test fun exportIsInSettingsAndReturnsThere() {
        val ui = File("src/main/java/com/navtasks/app/CertificateUi.kt").readText()
        val settings = ui.substringAfter("} else if (settingsOpen) {").substringBefore("} else if (selecting) {")
        assertTrue(settings.contains("NavSettingsAction(localized(\"Экспорт сканов\""))
        assertTrue(settings.contains("settingsOpen = false; selecting = true"))
        assertTrue(ui.contains("selecting -> { selecting = false; settingsOpen = true"))
        assertFalse(ui.contains("TextButton(onClick = { selecting = true;"))
    }
    @Test fun pendingAuthenticationDoesNotShowPanelAndScanIsNeutral() {
        val ui = File("src/main/java/com/navtasks/app/CertificateUi.kt").readText()
        assertTrue(ui.contains("if (!authInProgress && !autoPromptPending)"))
        assertTrue(ui.contains("CertificateReminderChip(localized(\"Сканировать\", \"Scan\", lang), false"))
        assertTrue(ui.contains("val active = n in d.reminderMonths"))
    }
}
