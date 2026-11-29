package com.navtasks.app

/** Suggestions, not a statutory qualification checklist. IDs remain independent of language. */
internal data class CertTemplate(val id: String, val category: String, val ru: String, val en: String, val aliases: List<String> = emptyList()) {
    fun label(lang: UiLanguage) = localized(ru, en, lang)
}
internal val certTemplates = listOf(
    CertTemplate("passport", "identity", "Заграничный паспорт", "International passport", listOf("Passport", "Загранпаспорт")),
    CertTemplate("national-id", "identity", "Внутренний паспорт / ID", "National passport / ID"),
    CertTemplate("seaman-book", "identity", "Мореходная книжка", "Seaman's book", listOf("Seaman book", "Discharge book", "Послужная книжка моряка")),
    CertTemplate("sid", "identity", "Удостоверение личности моряка (УЛМ)", "Seafarer's Identity Document (SID)", listOf("SID", "УЛМ")),
    CertTemplate("coc", "competency", "Рабочий диплом (CoC)", "Certificate of Competency (CoC)", listOf("Certificate of Competency", "CoC", "Рабочий диплом")),
    CertTemplate("coc-endorsement", "competency", "Подтверждение к диплому", "Certificate of Competency endorsement"),
    CertTemplate("gmdss", "competency", "Диплом оператора ГМССБ", "GMDSS operator certificate", listOf("GMDSS", "GOC", "ROC")),
    CertTemplate("basic-safety", "stcw", "Начальная подготовка по безопасности (BST)", "Basic Safety Training (BST)", listOf("Basic Safety Training", "BST", "НБЖС")),
    CertTemplate("survival", "stcw", "Спасательные шлюпки и плоты (PSCRB)", "Proficiency in Survival Craft and Rescue Boats (PSCRB)", listOf("PSCRB")),
    CertTemplate("advanced-fire", "stcw", "Борьба с пожаром по расширенной программе", "Advanced Fire Fighting (AFF)", listOf("Advanced Fire Fighting", "AFF")),
    CertTemplate("medical-first-aid", "stcw", "Первая медицинская помощь", "Medical First Aid", listOf("MFA")),
    CertTemplate("medical-care", "stcw", "Медицинский уход", "Medical Care", listOf("MC")),
    CertTemplate("security-awareness", "stcw", "Подготовка по охране (Security Awareness)", "Security Awareness"),
    CertTemplate("security-duties", "stcw", "Назначенные обязанности по охране (DSD)", "Designated Security Duties (DSD)", listOf("DSD")),
    CertTemplate("sso", "stcw", "Офицер по охране судна (SSO)", "Ship Security Officer (SSO)", listOf("SSO")),
    CertTemplate("ecdis", "stcw", "ЭКНИС (ECDIS)", "ECDIS generic training", listOf("ECDIS", "ЭКНИС")),
    CertTemplate("radar-arpa", "stcw", "РЛС / САРП", "Radar and ARPA training", listOf("ARPA", "Radar / ARPA")),
    CertTemplate("brm", "stcw", "Управление ресурсами мостика (BRM)", "Bridge Resource Management (BRM)", listOf("BRM", "Bridge Resource Management")),
    CertTemplate("erm", "stcw", "Управление ресурсами машинного отделения (ERM)", "Engine Room Resource Management (ERM)", listOf("ERM")),
    CertTemplate("leadership", "stcw", "Лидерство и управление командой", "Leadership and managerial skills"),
    CertTemplate("fast-rescue", "stcw", "Скоростные спасательные шлюпки", "Fast Rescue Boats (FRB)", listOf("FRB")),
    CertTemplate("tanker-basic", "tanker", "Начальная подготовка для нефтяных и химических танкеров", "Basic Training for Oil and Chemical Tanker Cargo Operations", listOf("Basic Oil and Chemical Tanker Training")),
    CertTemplate("oil-advanced", "tanker", "Расширенная подготовка — нефтяные танкеры", "Advanced Training for Oil Tanker Cargo Operations", listOf("Advanced Oil Tanker Training", "Advanced Oil Tanker", "Oil Tanker Advanced")),
    CertTemplate("chemical-advanced", "tanker", "Расширенная подготовка — химические танкеры", "Advanced Training for Chemical Tanker Cargo Operations", listOf("Advanced Chemical Tanker Training")),
    CertTemplate("gas-basic", "tanker", "Начальная подготовка — газовозы", "Basic Training for Liquefied Gas Tanker Cargo Operations", listOf("Basic Gas Tanker Training")),
    CertTemplate("gas-advanced", "tanker", "Расширенная подготовка — газовозы", "Advanced Training for Liquefied Gas Tanker Cargo Operations", listOf("Advanced Gas Tanker Training")),
    CertTemplate("medical", "medical", "Медицинское свидетельство моряка", "Seafarer medical certificate", listOf("Medical Certificate", "Медкомиссия", "ENG1")),
    CertTemplate("vaccines", "medical", "Международный сертификат вакцинации", "International vaccination certificate", listOf("Yellow fever certificate", "Yellow fever")),
    CertTemplate("drug-alcohol", "medical", "Тест на наркотики и алкоголь", "Drug and alcohol test"),
    CertTemplate("flag-endorsement", "flag", "Подтверждение государства флага", "Flag State endorsement"),
    CertTemplate("flag-seaman-book", "flag", "Мореходная книжка государства флага", "Flag State seaman's book"),
    CertTemplate("us-visa", "flag", "Виза США C1/D", "US C1/D visa", listOf("C1/D", "C1D")),
    CertTemplate("schengen", "flag", "Шенгенская виза", "Schengen visa"),
    CertTemplate("other-visa", "flag", "Другая виза", "Other visa"),
    CertTemplate("ship-type-training", "other", "Подготовка по типу оборудования", "Equipment-specific training"),
    CertTemplate("employment", "other", "Трудовой договор", "Seafarer employment agreement (SEA)"),
    CertTemplate("sea-service", "other", "Справка о плавательном стаже", "Sea service record"),
    CertTemplate("english", "other", "Сертификат морского английского", "Maritime English certificate", listOf("Marlins")),
)
private fun certNormalized(s: String) = s.trim().lowercase(java.util.Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
internal fun certTemplateUsed(t: CertTemplate, docs: List<SeaCertificate>, except: String? = null): Boolean {
    val names = (listOf(t.ru, t.en) + t.aliases).map(::certNormalized).toSet()
    return docs.any { it.id != except && (it.templateId == t.id ||
        (it.templateId == null && it.category == t.category && certNormalized(it.title) in names)) }
}
internal fun certTemplateDuplicate(d: SeaCertificate, docs: List<SeaCertificate>): Boolean =
    certTemplates.firstOrNull { it.id == d.templateId }?.let { certTemplateUsed(it, docs, d.id) } ?: false
