package com.navtasks.app

import java.io.InputStream
import java.io.PushbackInputStream

internal enum class CertBackupFormat { PLAIN_ZIP, ENCRYPTED, UNKNOWN }

internal fun certBackupFormat(header: ByteArray): CertBackupFormat = when {
    header.size >= 8 && header.copyOfRange(0, 8).contentEquals("NAVCERT1".toByteArray(Charsets.US_ASCII)) -> CertBackupFormat.ENCRYPTED
    header.size >= 4 && header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04)) -> CertBackupFormat.PLAIN_ZIP
    else -> CertBackupFormat.UNKNOWN
}

internal fun inspectCertBackup(input: InputStream): CertBackupFormat {
    val header = ByteArray(8)
    var count = 0
    while (count < header.size) {
        val n = input.read(header, count, header.size - count)
        if (n < 0) break
        if (n == 0) break
        count += n
    }
    return certBackupFormat(header.copyOf(count))
}

internal fun openCertBackup(input: InputStream): Pair<CertBackupFormat, InputStream> {
    val stream = PushbackInputStream(input, 8)
    val header = ByteArray(8)
    var count = 0
    while (count < header.size) {
        val n = stream.read(header, count, header.size - count)
        if (n <= 0) break
        count += n
    }
    stream.unread(header, 0, count)
    return certBackupFormat(header.copyOf(count)) to stream
}
