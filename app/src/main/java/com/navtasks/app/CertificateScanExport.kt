package com.navtasks.app

internal data class CertScanGroup(val category: CertCategory, val documents: List<SeaCertificate>) {
    val ids: Set<String> get() = documents.map { it.id }.toSet()
}
internal fun certScanGroups(c: CertCatalog): List<CertScanGroup> =
    c.categories.map { cat ->
        CertScanGroup(cat, c.documents.filter { it.category == cat.id && it.attachments.isNotEmpty() }
            .sortedBy { it.title.lowercase(java.util.Locale.ROOT) })
    }.filter { it.documents.isNotEmpty() }

internal fun certToggleScanGroup(selected: Set<String>, ids: Set<String>): Set<String> =
    if (selected.containsAll(ids)) selected - ids else selected + ids

internal fun certSelectedScans(c: CertCatalog, selected: Set<String>): List<SeaCertificate> =
    certScanGroups(c).flatMap { it.documents }.filter { it.id in selected }

internal data class CertScanFile(val name: String, val attachment: CertAttachment)

/** Friendly, unique, flat filenames; only original scan bytes, never catalogue fields. */
internal fun certScanFiles(docs: List<SeaCertificate>): List<CertScanFile> {
    val used = mutableSetOf<String>()
    val result = mutableListOf<CertScanFile>()
    for (doc in docs.distinctBy { it.id }) {
        val title = doc.title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_")
            .trim('.', ' ').take(110).trimEnd('.', ' ').ifBlank { "Document" }
        doc.attachments.forEachIndexed { index, a ->
            val extension = when (a.mime) {
                "application/pdf" -> ".pdf"
                "image/png" -> ".png"
                "image/jpeg" -> ".jpg"
                else -> error("Unsupported attachment")
            }
            val stem = title + if (doc.attachments.size > 1) " - " + (index + 1) else ""
            var name = stem + extension
            var n = 2
            while (!used.add(name.lowercase(java.util.Locale.ROOT))) {
                name = "$stem ($n)$extension"
                n++
            }
            result.add(CertScanFile(name, a))
        }
    }
    return result
}
