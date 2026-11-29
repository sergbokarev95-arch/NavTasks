package com.navtasks.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NavCertificateAutoUnlockTest {
    @Test fun onlyOneAutomaticPromptOnEntryOrResume() {
        assertTrue(certShouldAutoPrompt(true, false, true, true, false))
        assertFalse(certShouldAutoPrompt(false, true, true, true, false))
        assertFalse(certShouldAutoPrompt(true, true, true, true, false))
        assertFalse(certShouldAutoPrompt(true, false, false, true, false))
        assertFalse(certShouldAutoPrompt(true, false, true, false, false))
        assertFalse(certShouldAutoPrompt(true, false, true, true, true))
    }
    @Test fun systemPromptRetainsStrongBiometricsAndCredentialFallback() {
        val ui = File("src/main/java/com/navtasks/app/CertificateUi.kt").readText()
        val security = File("src/main/java/com/navtasks/app/CertificateSecurity.kt").readText()
        assertTrue(ui.contains("requireConfirmation = change != null"))
        assertTrue(ui.contains("LaunchedEffect(lock, unlocked, resumed, autoPromptPending, authInProgress)"))
        assertTrue(ui.contains("autoPromptPending = false"))
        assertTrue(ui.contains("Lifecycle.Event.ON_STOP -> if (lock && unlocked)"))
        assertTrue(ui.contains("generation == authGeneration"))
        assertTrue(security.contains(".setConfirmationRequired(requireConfirmation)"))
        assertTrue(security.contains("BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL"))
        assertFalse(security.contains("BIOMETRIC_WEAK"))
    }
}
