package com.navtasks.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class NavCertificateScreenshotPolicyTest {
    @Test fun onlyNumberedBetasAllowScreenshots() {
        assertTrue(certScreenshotsAllowed("1.3.0-beta.4"))
        assertTrue(certScreenshotsAllowed("1.3.0-beta.99"))
        for (version in listOf(null, "", "1.3.0", "1.3.0-recovery", "1.3.0-rc.1", "1.3.0-beta", "1.3.0-beta.4-extra")) {
            assertFalse("version=$version", certScreenshotsAllowed(version))
        }
    }

    @Test fun screenOnlyClearsItsOwnSecureFlag() {
        val ui = File("src/main/java/com/navtasks/app/CertificateUi.kt").readText()
        assertTrue(ui.contains("!certScreenshotsAllowed(context) && !wasSecure && window != null"))
        assertTrue(ui.contains("if (addedSecure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)"))
        assertTrue(ui.contains("if (addedSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)"))
        assertTrue(ui.contains("certShouldAutoPrompt(lock, unlocked, resumed, autoPromptPending, authInProgress)"))
    }
}
