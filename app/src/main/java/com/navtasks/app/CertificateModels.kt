package com.navtasks.app

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun certId() = UUID.randomUUID().toString()
internal data class CertCategory(val id: String = certId(), val title: String = "")
internal data class CertAttachment(val id: String, val name: String, val mime: String, val bytes: Long, val sha: String)
internal data class SeaCertificate(
    val id: String = certId(), val title: String = "", val category: String = "other",
    val number: String = "", val issuer: String = "", val issued: LocalDate? = null,
    val expiry: LocalDate? = null, val reminders: List<Int> = listOf(180, 90, 30, 7),
    val notes: String = "", val attachments: List<CertAttachment> = emptyList(),
    val templateId: String? = null,
    val reminderMonths: List<Int> = emptyList(),
)
internal data class CertCatalog(val categories: List<CertCategory>, val documents: List<SeaCertificate>)
internal val certDefaults = listOf("identity", "competency", "stcw", "tanker", "medical", "flag", "other").map { CertCategory(it) }
internal fun certCategoryName(c: CertCategory, lang: UiLanguage): String = c.title.ifBlank {
    when (c.id) {
        "identity" -> localized("Паспорта и удостоверения", "Passports and IDs", lang)
        "competency" -> localized("Дипломы и подтверждения", "Competency and endorsements", lang)
        "stcw" -> "STCW"
        "tanker" -> localized("Танкерные сертификаты", "Tanker certificates", lang)
        "medical" -> localized("Медицинские документы", "Medical documents", lang)
        "flag" -> localized("Визы и документы флага", "Visas and flag documents", lang)
        else -> localized("Прочие документы", "Other documents", lang)
    }
}
internal enum class CertStatus { PERMANENT, VALID, SOON, EXPIRED }
internal fun certStatus(d: SeaCertificate, day: LocalDate): CertStatus {
    val expiry = d.expiry ?: return CertStatus.PERMANENT
    return when {
        expiry < day -> CertStatus.EXPIRED
        ChronoUnit.DAYS.between(day, expiry) <= 90 -> CertStatus.SOON
        else -> CertStatus.VALID
    }
}
internal val certDefaultReminderMonths = listOf(1, 3, 6, 12)
internal fun certReminderDates(d: SeaCertificate): List<LocalDate> {
    val expiry = d.expiry ?: return emptyList()
    return (listOf(expiry) + d.reminders.map { expiry.minusDays(it.toLong()) } +
        d.reminderMonths.map { expiry.minusMonths(it.toLong()) }).distinct().sorted()
}
internal fun certDueOn(d: SeaCertificate, day: LocalDate): Boolean = day in certReminderDates(d)

/** Suggest five years only for an unset expiry or the previous automatic suggestion.
 * Never overwrite an independently set expiry or explicitly indefinite certificate. */
internal fun certWithIssueDate(d: SeaCertificate, issue: LocalDate, indefinite: Boolean): SeaCertificate {
    val followsIssue = d.expiry == null || d.issued?.plusYears(5) == d.expiry
    val expiry = if (!indefinite && followsIssue) issue.plusYears(5).takeIf { it.year <= 2200 } else d.expiry
    return d.copy(issued = issue, expiry = expiry)
}
internal fun certReminderMonthLabel(months: Int, lang: UiLanguage): String = when (months) {
    1 -> localized("1 месяц", "1 month", lang)
    3 -> localized("3 месяца", "3 months", lang)
    6 -> localized("Полгода", "6 months", lang)
    12 -> localized("1 год", "1 year", lang)
    else -> localized("$months мес.", "$months mo.", lang)
}
internal fun certValidId(id: String) = id.length in 1..64 && id.all { it.isLetterOrDigit() && it.code < 128 || it == '-' }
internal fun validateCertCatalog(c: CertCatalog) {
    require(c.categories.size in 1..200 && c.documents.size <= 2000)
    require(c.categories.map { it.id }.distinct().size == c.categories.size)
    require(c.documents.map { it.id }.distinct().size == c.documents.size)
    require(c.categories.all { certValidId(it.id) && it.title.length <= 200 && (it.title.isNotBlank() || certDefaults.any { d -> d.id == it.id }) })
    val cats = c.categories.map { it.id }.toSet()
    val files = c.documents.flatMap { it.attachments }
    require(files.size <= 2000 && files.sumOf { it.bytes } <= 512L * 1024 * 1024)
    require(files.map { it.id }.distinct().size == files.size)
    for (d in c.documents) {
        require(certValidId(d.id) && d.title.isNotBlank() && d.title.length <= 300 && d.category in cats)
        require(d.number.length <= 300 && d.issuer.length <= 300 && d.notes.length <= 10000)
        require(d.templateId == null || certValidId(d.templateId))
        require(d.issued == null || d.expiry == null || d.issued <= d.expiry)
        require(listOfNotNull(d.issued, d.expiry).all { it.year in 1900..2200 })
        require(d.reminders.size <= 20 && d.reminders.distinct().size == d.reminders.size && d.reminders.all { it in 1..3650 })
        require(d.reminderMonths.size <= 12 && d.reminderMonths.distinct().size == d.reminderMonths.size && d.reminderMonths.all { it in certDefaultReminderMonths })
        require(d.attachments.size <= 50)
    }
    for (a in files) {
        require(certValidId(a.id) && a.name.isNotBlank() && a.name.length <= 200)
        require(a.mime in listOf("application/pdf", "image/jpeg", "image/png"))
        require(a.bytes in 1..(32L * 1024 * 1024))
        require(a.sha.matches(Regex("[0-9a-f]{64}")))
    }
}
internal fun certEncode(c: CertCatalog): String {
    validateCertCatalog(c)
    return JSONObject().put("schema", 1)
        .put("categories", JSONArray(c.categories.map { JSONObject().put("id", it.id).put("title", it.title) }))
        .put("documents", JSONArray(c.documents.map { d ->
            JSONObject().put("id", d.id).put("title", d.title).put("category", d.category)
                .put("number", d.number).put("issuer", d.issuer).put("issued", d.issued?.toString() ?: "")
                .put("expiry", d.expiry?.toString() ?: "").put("reminders", JSONArray(d.reminders))
                .put("notes", d.notes).put("templateId", d.templateId ?: "").put("reminderMonths", JSONArray(d.reminderMonths)).put("attachments", JSONArray(d.attachments.map { a ->
                    JSONObject().put("id", a.id).put("name", a.name).put("mime", a.mime).put("bytes", a.bytes).put("sha", a.sha)
                }))
        })).toString()
}
internal fun certDecode(raw: String): CertCatalog {
    val j = JSONObject(raw)
    require(j.getInt("schema") == 1)
    val cats = j.getJSONArray("categories")
    val docs = j.getJSONArray("documents")
    require(cats.length() <= 200 && docs.length() <= 2000)
    val c = CertCatalog(List(cats.length()) { i ->
        cats.getJSONObject(i).let { CertCategory(it.getString("id"), it.getString("title")) }
    }, List(docs.length()) { i ->
        val d = docs.getJSONObject(i)
        val rem = d.getJSONArray("reminders")
        val att = d.getJSONArray("attachments")
        val months = d.optJSONArray("reminderMonths") ?: JSONArray()
        require(months.length() <= 12)
        require(rem.length() <= 20 && att.length() <= 50)
        SeaCertificate(d.getString("id"), d.getString("title"), d.getString("category"),
            d.getString("number"), d.getString("issuer"),
            d.getString("issued").takeIf { it.isNotBlank() }?.let(LocalDate::parse),
            d.getString("expiry").takeIf { it.isNotBlank() }?.let(LocalDate::parse),
            List(rem.length()) { rem.getInt(it) }, d.getString("notes"),
            List(att.length()) { k -> att.getJSONObject(k).let {
                CertAttachment(it.getString("id"), it.getString("name"), it.getString("mime"), it.getLong("bytes"), it.getString("sha"))
            } }, d.optString("templateId", "").takeIf { it.isNotBlank() }, List(months.length()) { months.getInt(it) })
    })
    validateCertCatalog(c)
    return c
}
