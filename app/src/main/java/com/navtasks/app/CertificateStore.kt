package com.navtasks.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.*
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private fun InputStream.certReadUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(65536)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        if (n > 0) out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Global personal vault. Not a profile directory and not in Android Auto Backup. */
internal class CertificateStore(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "navtasks-certificates-v1")
    private val blobs = File(root, "documents")
    private val file = AtomicFile(File(root, "catalog.json"))
    companion object { private val lock = Any() }
    private fun ensure() { check(root.isDirectory || root.mkdirs()); check(blobs.isDirectory || blobs.mkdirs()) }
    fun read(): CertCatalog = synchronized(lock) {
        if (!file.baseFile.exists() && !File(root, "catalog.json.bak").exists()) CertCatalog(certDefaults, emptyList())
        else file.openRead().use { certDecode(it.certReadUpTo(8 * 1024 * 1024 + 1).also { b -> require(b.size <= 8 * 1024 * 1024) }.toString(Charsets.UTF_8)) }
    }
    private fun write(c: CertCatalog) {
        ensure()
        val bytes = certEncode(c).toByteArray(Charsets.UTF_8)
        require(bytes.size <= 8 * 1024 * 1024)
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch (e: Throwable) { file.failWrite(stream); throw e }
    }
    private fun blob(id: String): File { require(certValidId(id)); return File(blobs, id) }
    private fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val b = ByteArray(65536); while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun mime(f: File): String {
        val b = f.inputStream().use { it.certReadUpTo(8) }
        return when {
            b.size >= 5 && b.copyOfRange(0, 5).contentEquals("%PDF-".toByteArray()) -> "application/pdf"
            b.size >= 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() && b[2] == 0xff.toByte() -> "image/jpeg"
            b.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) -> "image/png"
            else -> throw IOException("Unsupported document")
        }
    }
    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long) {
        val b = ByteArray(65536)
        var total = 0L
        while (true) {
            val n = input.read(b)
            if (n < 0) break
            total += n
            require(total <= limit)
            output.write(b, 0, n)
        }
    }
    fun verified(a: CertAttachment): File {
        val f = blob(a.id)
        require(f.isFile && f.length() == a.bytes && hash(f) == a.sha && mime(f) == a.mime)
        return f
    }
    fun importAttachment(uri: Uri): CertAttachment = synchronized(lock) {
        ensure()
        val id = certId()
        val f = blob(id)
        try {
            val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }.orEmpty().substringAfterLast('/').substringAfterLast('\\').take(200).ifBlank { "Document" }
            app.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { copyBounded(input, it, 32L * 1024 * 1024) } }
            CertAttachment(id, name, mime(f), f.length(), hash(f))
        } catch (e: Throwable) { f.delete(); throw e }
    }
    fun importScan(bitmap: android.graphics.Bitmap, page: Int): CertAttachment = synchronized(lock) {
        ensure()
        val id = certId()
        val f = blob(id)
        try {
            f.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 94, it)) }
            require(f.length() in 1..(32L * 1024 * 1024))
            CertAttachment(id, "Scan-$page.jpg", mime(f), f.length(), hash(f))
        } catch (e: Throwable) { f.delete(); throw e }
    }
    fun discardUnreferenced(ids: Collection<String>) = synchronized(lock) {
        val used = read().documents.flatMap { it.attachments }.map { it.id }.toSet()
        ids.filterNot { it in used }.forEach { blob(it).delete() }
    }
    fun save(d: SeaCertificate): CertCatalog = synchronized(lock) {
        val before = read()
        d.attachments.forEach { verified(it) }
        val old = before.documents.firstOrNull { it.id == d.id }
        require(old?.templateId == d.templateId || !certTemplateDuplicate(d, before.documents))
        val next = before.copy(documents = before.documents.filterNot { it.id == d.id } + d)
        write(next)
        old?.attachments?.filterNot { a -> d.attachments.any { it.id == a.id } }?.forEach { blob(it.id).delete() }
        next
    }
    fun delete(id: String): CertCatalog = synchronized(lock) {
        val before = read()
        val old = before.documents.firstOrNull { it.id == id } ?: return@synchronized before
        val next = before.copy(documents = before.documents.filterNot { it.id == id })
        write(next)
        old.attachments.forEach { blob(it.id).delete() }
        next
    }
    fun saveCategory(c: CertCategory): CertCatalog = synchronized(lock) {
        val before = read()
        val next = before.copy(categories = if (before.categories.any { it.id == c.id })
            before.categories.map { if (it.id == c.id) c else it } else before.categories + c)
        write(next); next
    }
    fun deleteCategory(id: String): CertCatalog = synchronized(lock) {
        val before = read()
        require(before.documents.none { it.category == id } && before.categories.size > 1)
        val next = before.copy(categories = before.categories.filterNot { it.id == id })
        write(next); next
    }
    /** Plain crewing ZIP: only selected original scans; no catalogue or other metadata. */
    fun exportSelectedScans(output: OutputStream, docs: List<SeaCertificate>) = synchronized(lock) {
        val current = read()
        val selected = certSelectedScans(current, docs.map { it.id }.toSet())
        require(selected == docs || selected.toSet() == docs.toSet())
        val files = certScanFiles(selected)
        require(files.isNotEmpty())
        val sources = files.map { it to verified(it.attachment) }
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            for ((file, source) in sources) {
                zip.putNextEntry(ZipEntry(file.name))
                source.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
    fun exportBackup(output: OutputStream, password: CharArray? = null) = synchronized(lock) {
        ensure()
        val c = read()
        val temp = File.createTempFile("certificate-", ".zip", root)
        try {
            ZipOutputStream(BufferedOutputStream(temp.outputStream())).use { z ->
                z.putNextEntry(ZipEntry("catalog.json"))
                z.write(certEncode(c).toByteArray(Charsets.UTF_8)); z.closeEntry()
                for (a in c.documents.flatMap { it.attachments }) {
                    z.putNextEntry(ZipEntry("documents/" + a.id))
                    verified(a).inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
            temp.inputStream().use { input ->
                if (password == null) input.copyTo(output) else CertBackupCipher.encrypt(input, output, password)
            }
        } finally { temp.delete(); password?.fill('\u0000') }
    }
    /** Add copies, never replace existing records. Validate ZIP structure and every restored attachment. Legacy encrypted archives still authenticate before parsing. */
    fun restoreBackup(input: InputStream, password: CharArray? = null): CertCatalog = synchronized(lock) {
        ensure()
        val temp = File.createTempFile("certificate-", ".zip", root)
        val created = mutableListOf<String>()
        try {
            val (format, source) = openCertBackup(input)
            temp.outputStream().use { out ->
                when (format) {
                    CertBackupFormat.PLAIN_ZIP -> copyBounded(source, out, 540L * 1024 * 1024)
                    CertBackupFormat.ENCRYPTED -> CertBackupCipher.decrypt(source, out, requireNotNull(password))
                    CertBackupFormat.UNKNOWN -> error("Unknown certificate archive")
                }
            }
            ZipFile(temp).use { z ->
                val entries = z.entries().toList()
                require(entries.size <= 2001 && entries.map { it.name }.distinct().size == entries.size)
                val meta = z.getEntry("catalog.json") ?: error("Missing catalog")
                val incoming = z.getInputStream(meta).use { certDecode(it.certReadUpTo(8 * 1024 * 1024 + 1).also { b -> require(b.size <= 8 * 1024 * 1024) }.toString(Charsets.UTF_8)) }
                val expected = setOf("catalog.json") + incoming.documents.flatMap { it.attachments }.map { "documents/" + it.id }
                require(entries.map { it.name }.toSet() == expected)
                val before = read()
                val cats = before.categories.toMutableList()
                val mapping = incoming.categories.associate { c ->
                    val existing = cats.firstOrNull { it == c }
                    val mapped = existing ?: (if (cats.any { it.id == c.id })
                        c.copy(id = certId(), title = certCategoryName(c, UiLanguage.EN)) else c).also { cats.add(it) }
                    c.id to mapped.id
                }
                val docs = before.documents.toMutableList()
                for (d in incoming.documents) {
                    if (docs.any { it.id == d.id }) continue
                    val attachments = d.attachments.map { a ->
                        val entry = z.getEntry("documents/" + a.id) ?: error("Missing attachment")
                        require(entry.size == a.bytes)
                        val dest = a.copy(id = certId())
                        created.add(dest.id)
                        z.getInputStream(entry).use { source -> blob(dest.id).outputStream().use { copyBounded(source, it, a.bytes) } }
                        verified(dest)
                        dest
                    }
                    docs.add(d.copy(category = mapping.getValue(d.category), attachments = attachments))
                }
                val next = CertCatalog(cats, docs)
                write(next)
                return@synchronized next
            }
        } catch (e: Throwable) { created.forEach { blob(it).delete() }; throw e }
        finally { temp.delete(); password?.fill('\u0000') }
    }
}
