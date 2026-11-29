package com.navtasks.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.ClipData
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.File

internal fun certActivity(context: Context): Activity? {
    var current = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
/** Temporary QA exception only for explicitly versioned beta APKs.
 * Stable, recovery, unknown versions and lookup failures keep protection. */
internal fun certScreenshotsAllowed(versionName: String?): Boolean =
    versionName != null && Regex("""\d+\.\d+\.\d+-beta\.\d+""").matches(versionName)

internal fun certScreenshotsAllowed(context: Context): Boolean =
    runCatching {
        @Suppress("DEPRECATION")
        certScreenshotsAllowed(context.packageManager.getPackageInfo(context.packageName, 0).versionName)
    }.getOrDefault(false)

internal fun certLockEnabled(c: Context): Boolean =
    c.getSharedPreferences("navtasks-certificate-lock", Context.MODE_PRIVATE).getBoolean("enabled", false)
internal fun certSetLock(c: Context, enabled: Boolean) {
    check(c.getSharedPreferences("navtasks-certificate-lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).commit())
}
internal fun certAuthenticate(context: Context, lang: UiLanguage,
    requireConfirmation: Boolean, result: (Boolean) -> Unit): CancellationSignal? {
    val activity = certActivity(context) ?: run { result(false); return null }
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    if (activity.getSystemService(BiometricManager::class.java).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
        result(false); return null
    }
    val signal = CancellationSignal()
    try {
        BiometricPrompt.Builder(activity)
            .setTitle(localized("Мои сертификаты", "My certificates", lang))
            .setSubtitle(localized("Подтвердите личность", "Verify your identity", lang))
            .setAllowedAuthenticators(authenticators)
            .setConfirmationRequired(requireConfirmation).build()
            .authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { result(true) }
                override fun onAuthenticationError(code: Int, message: CharSequence) { result(false) }
            })
    } catch (_: Exception) { result(false); return null }
    return signal
}

/** Consume exactly one automatic request per entry or genuine background lock. */
internal fun certShouldAutoPrompt(lock: Boolean, unlocked: Boolean, resumed: Boolean,
    pending: Boolean, inProgress: Boolean): Boolean =
    lock && !unlocked && resumed && pending && !inProgress

/** Dedicated provider: only copies of explicitly selected attachments, read-only grants. */
class CertificateShareProvider : FileProvider(R.xml.navtasks_certificate_share_paths) {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only certificate")
        return super.openFile(uri, mode) ?: throw java.io.FileNotFoundException()
    }
}
internal fun certShareIntent(context: Context, store: CertificateStore, docs: List<SeaCertificate>, lang: UiLanguage): Intent {
    val attachments = docs.flatMap { it.attachments }
    require(attachments.isNotEmpty())
    val cache = File(context.cacheDir, "certificate-share")
    cache.mkdirs()
    cache.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }?.forEach { it.deleteRecursively() }
    val session = File(cache, certId()).apply { check(mkdirs()) }
    try {
        val uris = ArrayList<Uri>()
        for (a in attachments) {
            val dir = File(session, a.id).apply { check(mkdirs()) }
            val extension = when (a.mime) { "application/pdf" -> ".pdf"; "image/png" -> ".png"; else -> ".jpg" }
            val name = a.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim('.',' ').take(150).ifBlank { "Document" }
            val target = File(dir, if (name.endsWith(extension, true)) name else name + extension)
            store.verified(a).copyTo(target, overwrite = false)
            uris.add(FileProvider.getUriForFile(context, context.packageName + ".certificate.fileprovider", target))
        }
        val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = attachments.map { it.mime }.distinct().singleOrNull() ?: "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newUri(context.contentResolver, "Certificate", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, localized("Отправить документы", "Share documents", lang))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: Throwable) { session.deleteRecursively(); throw e }
}
