package com.navtasks.app

import android.graphics.BitmapFactory
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

@Composable
private fun certStatusText(d: SeaCertificate, day: LocalDate, lang: UiLanguage): String = when (certStatus(d, day)) {
    CertStatus.PERMANENT -> localized("Бессрочный", "No expiry", lang)
    CertStatus.VALID -> localized("Действителен", "Valid", lang)
    CertStatus.SOON -> localized("Истекает", "Expiring", lang)
    CertStatus.EXPIRED -> localized("Просрочен", "Expired", lang)
}
private fun certStatusColor(d: SeaCertificate, day: LocalDate, p: NavPalette) = when (certStatus(d, day)) {
    CertStatus.PERMANENT -> p.muted
    CertStatus.VALID -> p.successText
    CertStatus.SOON -> p.warningText
    CertStatus.EXPIRED -> p.systemRed
}

@Composable
internal fun CertificateTodayCard(count: Int, p: NavPalette, lang: UiLanguage, onOpen: () -> Unit) {
    if (count > 0) Row(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
        .glassClickable(onOpen).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        NavGlassGlyph("certificate", p.warningText, Modifier.size(25.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(localized("Мои сертификаты", "My certificates", lang), color = p.text, fontWeight = FontWeight.Medium)
            Text(localized("Проверьте сроки документов: ", "Check document expiry: ", lang) + count,
                color = p.warningText, fontSize = 13.sp)
        }
        NavGlassGlyph("chevron-right", p.muted, Modifier.size(18.dp))
    }
}

@Composable
internal fun CertificateScreen(p: NavPalette, lang: UiLanguage, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { CertificateStore(context) }
    val scope = rememberCoroutineScope()
    var lock by remember { mutableStateOf(certLockEnabled(context)) }
    var unlocked by remember { mutableStateOf(!lock) }
    var signal by remember { mutableStateOf<CancellationSignal?>(null) }
    var authInProgress by remember { mutableStateOf(false) }
    var authGeneration by remember { mutableIntStateOf(0) }
    var autoPromptPending by remember { mutableStateOf(lock) }
    var resumed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<CertCatalog?>(null) }
    var editor by remember { mutableStateOf<SeaCertificate?>(null) }
    var original by remember { mutableStateOf<SeaCertificate?>(null) }
    var settingsOpen by remember { mutableStateOf(false) }
    var scannerOpen by remember { mutableStateOf(false) }
    var indefiniteConfirmed by remember { mutableStateOf(false) }
    var customTitleMode by remember { mutableStateOf(false) }
    var staged by remember { mutableStateOf(emptyList<String>()) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<CertAttachment?>(null) }
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var deleteDoc by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var pendingScanExport by remember { mutableStateOf(emptyList<SeaCertificate>()) }
    var scanExportSaved by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf<String?>(null) }
    var pass by remember { mutableStateOf("") }
    var legacyRestoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val activity = certActivity(context)
    DisposableEffect(activity) {
        val window = activity?.window
        val wasSecure = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE) != 0
        val addedSecure = !certScreenshotsAllowed(context) && !wasSecure && window != null
        if (addedSecure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val lifecycle = (activity as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> resumed = false
                Lifecycle.Event.ON_STOP -> if (lock && unlocked) {
                    unlocked = false
                    preview = null
                    autoPromptPending = true
                }
                else -> Unit
            }
        }
        resumed = lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            // Invalidate callbacks before cancellation: a departed vault never unlocks.
            authGeneration++
            signal?.cancel()
            if (addedSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
    LaunchedEffect(unlocked) {
        if (unlocked) {
            val result = withContext(Dispatchers.IO) { runCatching { store.read() } }
            catalog = result.getOrNull(); error = result.isFailure
        }
    }
    fun auth(change: Boolean? = null) {
        if (authInProgress || !resumed) return
        autoPromptPending = false
        authInProgress = true
        error = false
        val generation = ++authGeneration
        signal = certAuthenticate(context, lang, requireConfirmation = change != null) { ok ->
            if (generation == authGeneration) {
                signal = null
                authInProgress = false
                if (ok) {
                    if (change != null) {
                        runCatching { certSetLock(context, change) }.onSuccess { lock = change }.onFailure { error = true }
                    }
                    unlocked = true
                    autoPromptPending = false
                }
                // Cancel or terminal failure keeps the vault locked. Only a
                // deliberate retry or a new entry may launch another prompt.
            }
        }
    }
    LaunchedEffect(lock, unlocked, resumed, autoPromptPending, authInProgress) {
        if (certShouldAutoPrompt(lock, unlocked, resumed, autoPromptPending, authInProgress)) auth()
    }
    fun mutate(action: () -> CertCatalog, done: () -> Unit = {}) {
        if (busy) return
        busy = true; error = false
        scope.launch {
            val result = withContext(NonCancellable + Dispatchers.IO) { runCatching { action().also { runCatching { NavCertificateAlerts.reschedule(context) } } } }
            busy = false
            result.onSuccess { catalog = it; done() }.onFailure { error = true }
        }
    }
    fun cancelEditor() {
        if (busy) return
        val ids = staged
        editor = null; original = null; staged = emptyList(); scannerOpen = false
        scope.launch(Dispatchers.IO) { runCatching { store.discardUnreferenced(ids) } }
    }
    fun share(docs: List<SeaCertificate>) {
        if (busy) return
        busy = true; error = false
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { certShareIntent(context, store, docs, lang) } }
            busy = false
            result.onSuccess { runCatching { context.startActivity(it) }.onFailure { error = true } }.onFailure { error = true }
        }
    }
    val addFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && editor != null && !busy) {
            busy = true; error = false
            scope.launch {
                val added = withContext(NonCancellable + Dispatchers.IO) {
                    val result = mutableListOf<CertAttachment>()
                    try {
                        require(uris.size + (editor?.attachments?.size ?: 0) <= 50)
                        uris.forEach { result.add(store.importAttachment(it)) }
                        Result.success(result.toList())
                    } catch (e: Throwable) {
                        runCatching { store.discardUnreferenced(result.map { it.id }) }
                        Result.failure(e)
                    }
                }
                busy = false
                added.onSuccess { files ->
                    staged = staged + files.map { it.id }
                    editor = editor?.copy(attachments = editor!!.attachments + files)
                }.onFailure { error = true }
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        backupMode = null
        if (uri != null) {
            busy = true; error = false
            scope.launch {
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri, "w")!!.use { store.exportBackup(it) } }
                }
                busy = false; error = result.isFailure
            }
        }
    }
    val exportScans = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val docs = pendingScanExport
        pendingScanExport = emptyList()
        if (uri != null && docs.isNotEmpty()) {
            busy = true; error = false; scanExportSaved = false
            scope.launch {
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri, "w")!!.use { store.exportSelectedScans(it, docs) } }
                }
                busy = false; error = result.isFailure; scanExportSaved = result.isSuccess
            }
        }
    }
    fun restoreArchive(uri: android.net.Uri, password: CharArray? = null) {
        mutate({ try {
            context.contentResolver.openInputStream(uri)!!.use { store.restoreBackup(it, password) }
        } finally { password?.fill('\u0000') } })
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true; error = false
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openInputStream(uri)!!.use { inspectCertBackup(it) } }
                }
                busy = false
                result.onSuccess { format ->
                    when (format) {
                        CertBackupFormat.PLAIN_ZIP -> restoreArchive(uri)
                        CertBackupFormat.ENCRYPTED -> { legacyRestoreUri = uri; pass = ""; backupMode = "legacy" }
                        CertBackupFormat.UNKNOWN -> error = true
                    }
                }.onFailure { error = true }
            }
        }
    }
    val c = catalog
    val d = c?.documents?.firstOrNull { it.id == detailId }
    val day = LocalDate.now()
    if (unlocked && scannerOpen && editor != null) {
        CertificateScanner(p, lang, onClose = { scannerOpen = false }, onScanned = { bitmap ->
            scannerOpen = false
            if (!busy && editor != null && editor!!.attachments.size < 50) {
                busy = true; error = false
                scope.launch {
                    val result = withContext(NonCancellable + Dispatchers.IO) {
                        try { runCatching { store.importScan(bitmap, editor!!.attachments.size + 1) } }
                        finally { bitmap.recycle() }
                    }
                    busy = false
                    result.onSuccess { file ->
                        staged = staged + file.id
                        editor = editor?.copy(attachments = editor!!.attachments + file)
                    }.onFailure { error = true }
                }
            } else bitmap.recycle()
        })
        return
    }
    fun navigateBack() {
        if (busy) return
        when {
            !unlocked -> onBack()
            editor != null -> cancelEditor()
            preview != null -> preview = null
            detailId != null -> detailId = null
            settingsOpen -> settingsOpen = false
            selecting -> { selecting = false; settingsOpen = true; selected = emptySet(); scanExportSaved = false }
            search -> { search = false; query = "" }
            else -> onBack()
        }
    }
    BackHandler { navigateBack() }
    val backdrop = if (android.os.Build.VERSION.SDK_INT >= 33) rememberLayerBackdrop() else null
    val hazeState = remember { HazeState() }
    Box(Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
    NavGlassBackdrop(p)
    Column(Modifier.fillMaxSize().hazeSource(hazeState).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReferenceLiquidGlassAction(p, "back", localized("Назад", "Back", lang)) { navigateBack() }
            Text(when {
                preview != null -> localized("Документ", "Document", lang)
                d != null -> localized("Сертификат", "Certificate", lang)
                settingsOpen -> localized("Настройки сертификатов", "Certificate settings", lang)
                selecting -> localized("Экспорт сканов", "Export scans", lang)
                else -> localized("Мои сертификаты", "My certificates", lang)
            }, color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (unlocked && c != null && !busy && preview == null) {
                if (d != null) ReferenceLiquidGlassAction(p, "edit", localized("Изменить", "Edit", lang)) {
                    original = d; editor = d; staged = emptyList()
                    indefiniteConfirmed = d.expiry == null
                    customTitleMode = d.templateId == null
                } else if (!settingsOpen && !selecting) {
                    ReferenceLiquidGlassAction(p, "search", localized("Поиск", "Search", lang)) { search = !search; if (!search) query = "" }
                    ReferenceLiquidGlassAction(p, "settings", localized("Настройки сертификатов", "Certificate settings", lang)) {
                        settingsOpen = true; selecting = false; selected = emptySet()
                    }
                }
            }
        }
        if (error) Text(localized("Не удалось выполнить действие. Проверьте файл, пароль или настройки защиты. Данные не сброшены.",
            "Could not complete the action. Check the file, password or security settings. Data was not reset.", lang),
            color = p.systemRed, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NavTodayVisualTokens.accentInk(p.dark))
        if (!unlocked) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (!authInProgress && !autoPromptPending) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(localized("Личные документы защищены", "Personal documents are locked", lang),
                            color = p.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                        NavSettingsAction(localized("Повторить", "Try again", lang), p, enabled = resumed, accent = true) { auth() }
                    }
                }
            }
        } else if (c == null) {
            if (!error) CircularProgressIndicator(color = NavTodayVisualTokens.accentInk(p.dark))
        } else if (preview != null) {
            CertificatePreview(preview!!, store, p, lang)
        } else if (d != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ReferenceManualPanel(p) {
                    Text(d.title, color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    Text(certStatusText(d, day, lang), color = certStatusColor(d, day, p))
                    Text(c.categories.firstOrNull { it.id == d.category }?.let { certCategoryName(it, lang) }.orEmpty(), color = p.muted)
                    if (d.number.isNotBlank()) Text(localized("Номер: ", "Number: ", lang) + d.number, color = p.text)
                    if (d.issuer.isNotBlank()) Text(localized("Кем выдан: ", "Issued by: ", lang) + d.issuer, color = p.text)
                    d.issued?.let { Text(localized("Выдан: ", "Issued: ", lang) + navDate(it, lang, true), color = p.text) }
                    Text(localized("Действует до: ", "Expiry: ", lang) + (d.expiry?.let { navDate(it, lang, true) }
                        ?: localized("Бессрочный", "No expiry", lang)), color = p.text)
                    if (d.expiry != null) Text(localized("Напоминания: ", "Reminders: ", lang) +
                        (d.reminderMonths.sortedDescending().map { certReminderMonthLabel(it, lang) } +
                            d.reminders.sortedDescending().map { localized("$it дн.", "$it d", lang) }).joinToString().ifBlank { localized("В день окончания", "On expiry date", lang) }, color = p.muted)
                    if (d.notes.isNotBlank()) Text(d.notes, color = p.text)
                }
                d.attachments.forEach { a -> NavSettingsAction(a.name, p, enabled = !busy) { preview = a } }
                if (d.attachments.isNotEmpty()) NavSettingsAction(localized("Отправить документ", "Share document", lang), p, enabled = !busy, accent = true) { share(listOf(d)) }
                TextButton(onClick = { deleteDoc = d.id }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(localized("Удалить", "Delete", lang), color = p.systemRed)
                }
                Spacer(Modifier.height(24.dp))
            }
        } else if (settingsOpen) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ReferenceManualPanel(p) {
                    NavEventSwitchRow(localized("Защита биометрией / PIN", "Biometric / device PIN lock", lang), lock, p) { if (!busy) auth(it) }
                    Text(localized("При входе автоматически проверяется личность.", "Automatically authenticate on entry.", lang), color = p.muted, fontSize = 12.sp)
                }
                ReferenceManualPanel(p) {
                    NavSettingsAction(localized("Экспорт сканов", "Export scans", lang), p,
                        enabled = !busy && c.documents.any { it.attachments.isNotEmpty() }) {
                        settingsOpen = false; selecting = true; selected = emptySet(); scanExportSaved = false
                    }
                    Text(localized("Выбор документов для отправки в крюинг или сохранения ZIP.", "Select documents to share with crewing or save as ZIP.", lang),
                        color = p.muted, fontSize = 12.sp)
                }
                ReferenceManualPanel(p) {
                    Text(localized("Резервная копия", "Backup", lang), color = p.text, fontWeight = FontWeight.Medium)
                    NavSettingsAction(localized("Экспорт архива", "Export backup", lang), p, enabled = !busy) {
                        backupMode = "export"
                    }
                    NavEventDivider(p)
                    NavSettingsAction(localized("Импорт архива", "Restore backup", lang), p, enabled = !busy) {
                        restore.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    }
                    Text(localized("Перенос всех сертификатов и вложений на другое устройство. Архив не защищён паролем.",
                        "Transfer all certificates and attachments to another device. The archive is not password protected.", lang), color = p.muted, fontSize = 12.sp)
                }
            }
        } else if (selecting) {
            val docs = certSelectedScans(c, selected)
            CertificateScanSelection(c, selected, p, lang, busy,
                onChange = { selected = it; scanExportSaved = false },
                modifier = Modifier.weight(1f))
            if (scanExportSaved) Text(localized("Архив сканов сохранён", "Scan archive saved", lang), color = p.successText, fontSize = 13.sp)
            ReferenceManualPanel(p) {
                Text(localized("Документов: ", "Documents: ", lang) + docs.size +
                    localized("  ·  Файлов: ", "  ·  Files: ", lang) + docs.sumOf { it.attachments.size }, color = p.muted, fontSize = 13.sp)
                NavSettingsAction(localized("Отправить сканы", "Share scans", lang), p,
                    enabled = !busy && docs.isNotEmpty(), accent = true) { share(docs) }
                NavSettingsAction(localized("Сохранить ZIP со сканами", "Save scans as ZIP", lang), p,
                    enabled = !busy && docs.isNotEmpty()) {
                    pendingScanExport = docs
                    exportScans.launch("NavTasks_Scans.zip")
                }
                Text(localized("Только PDF и изображения. Без карточек NavTasks и паролей.",
                    "PDFs and images only. No NavTasks records or passwords.", lang), color = p.muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
        } else {
            val listState = rememberLazyListState()
            val filtered = c.documents.filter { doc ->
                (categoryFilter == null || doc.category == categoryFilter) &&
                    (query.isBlank() || listOf(doc.title, doc.number, doc.issuer, doc.notes,
                        c.categories.firstOrNull { it.id == doc.category }?.let { certCategoryName(it, lang) }.orEmpty())
                        .any { it.contains(query.trim(), ignoreCase = true) })
            }.sortedWith(compareBy<SeaCertificate> { it.expiry ?: LocalDate.MAX }.thenBy { it.title.lowercase() })
            NavAnimatedSearchField(search, query, { query = it }, { search = false; query = "" }, p, lang,
                localized("Поиск сертификатов", "Search certificates", lang), neutralStyle = true, highContrastField = true)
            ReferenceManualPanel(p) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text(c.documents.size.toString(), color = p.text, fontSize = 23.sp); Text(localized("Документов", "Documents", lang), color = p.muted, fontSize = 12.sp) }
                    Column { Text(c.documents.count { certStatus(it, day) == CertStatus.SOON }.toString(), color = p.warningText, fontSize = 23.sp); Text(localized("Истекают", "Expiring", lang), color = p.muted, fontSize = 12.sp) }
                    Column { Text(c.documents.count { certStatus(it, day) == CertStatus.EXPIRED }.toString(), color = p.systemRed, fontSize = 23.sp); Text(localized("Просрочены", "Expired", lang), color = p.muted, fontSize = 12.sp) }
                }
                NavEventDivider(p)
                Box {
                    NavEventValueRow(localized("Категория", "Category", lang),
                        c.categories.firstOrNull { it.id == categoryFilter }?.let { certCategoryName(it, lang) } ?: localized("Все", "All", lang),
                        p, chevron = true) { menu = true }
                    NavPopoverMenu(p, menu, { menu = false }, neutralStyle = true) {
                        NavPopoverAction(localized("Все", "All", lang), p) { categoryFilter = null; menu = false }
                        c.categories.forEach { cat -> NavPopoverAction(certCategoryName(cat, lang), p) { categoryFilter = cat.id; menu = false } }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f).revealSearchOnSettledTopPull(listState, search) { search = true }
                .dismissSearchImeOnResultsGesture(search), state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                if (filtered.isEmpty()) item { Text(localized("Нет документов", "No documents", lang), color = p.muted, modifier = Modifier.padding(12.dp)) }
                items(filtered, key = { it.id }) { doc ->
                    Row(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
                        .glassClickable { detailId = doc.id }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        NavGlassGlyph("certificate", certStatusColor(doc, day, p), Modifier.size(25.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(doc.title, color = p.text, fontWeight = FontWeight.Medium)
                            Text(doc.expiry?.let { navDate(it, lang, true) } ?: localized("Без срока действия", "No expiry date", lang), color = p.muted, fontSize = 12.sp)
                            Text(certStatusText(doc, day, lang), color = certStatusColor(doc, day, p), fontSize = 12.sp)
                        }
                        NavGlassGlyph("chevron-right", p.muted, Modifier.size(17.dp))
                    }
                }
            }
        }
    }
    } // Capture original page, never the floating action itself.
    if (unlocked && c != null && !busy && d == null && preview == null &&
        editor == null && !selecting && !settingsOpen) {
        val add: () -> Unit = {
            original = null; staged = emptyList()
            indefiniteConfirmed = false; customTitleMode = false
            editor = SeaCertificate(category = "", reminders = emptyList(), reminderMonths = emptyList())
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 19.dp, bottom = 16.dp)) {
            if (backdrop != null) NavLiquidGlassAddButton(p, backdrop, add)
            else NavGlassAddButton(p, hazeState, add)
        }
    }
    }
    if (!unlocked) return
    if (c != null && editor != null) {
        val draft = editor!!
        CertificateEditor(draft, original, c.categories, c.documents, p, lang, busy, error,
            indefiniteConfirmed = indefiniteConfirmed, onIndefinite = { indefiniteConfirmed = it },
            customTitleMode = customTitleMode, onCustomTitle = { customTitleMode = it },
            onChange = { editor = it }, onDismiss = { cancelEditor() },
            onAdd = { addFiles.launch(arrayOf("application/pdf", "image/jpeg", "image/png")) },
            onScan = { scannerOpen = true },
            onSave = {
                val unused = staged.filterNot { id -> draft.attachments.any { it.id == id } }
                mutate({ store.save(draft).also { runCatching { store.discardUnreferenced(unused) } } }) {
                    detailId = draft.id; editor = null; original = null; staged = emptyList()
                }
            })
    }
    if (deleteDoc != null) NavGlassAlertDialog(p, neutralSurface = true, neutralActions = true,
        onDismissRequest = { deleteDoc = null },
        title = { Text(localized("Удалить?", "Delete?", lang)) },
        text = { Text(localized("Действие нельзя отменить. Ранее созданные архивы не изменятся.", "This cannot be undone. Existing backups are unchanged.", lang)) },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val id = deleteDoc
            if (id != null) mutate({ store.delete(id) }) {
                detailId = null
                deleteDoc = null
            }
        }) { Text(localized("Удалить", "Delete", lang), color = p.systemRed) } },
        dismissButton = { TextButton(onClick = { deleteDoc = null }) { Text(localized("Отмена", "Cancel", lang), color = p.muted) } })
    backupMode?.let { mode ->
        val legacy = mode == "legacy"
        fun dismissBackup() { backupMode = null; legacyRestoreUri = null; pass = "" }
        NavGlassAlertDialog(p, neutralSurface = true, neutralActions = true,
            onDismissRequest = { dismissBackup() },
            title = { Text(if (legacy) localized("Старый защищённый архив", "Legacy encrypted backup", lang) else localized("Экспорт архива", "Export backup", lang)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (legacy) {
                        Text(localized("Этот файл был зашифрован в предыдущей версии. Введите пароль, заданный при его создании.", "This file was encrypted in an earlier version. Enter its original password.", lang))
                        OutlinedTextField(pass, { pass = it.take(256) }, label = { Text(localized("Пароль архива", "Archive password", lang)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    } else {
                        Text(localized("Архив содержит все личные документы и не защищён паролем. Храните его в безопасном месте. Для крюинга используйте «Экспорт сканов».", "The archive contains all personal documents and is not password protected. Keep it somewhere safe. To send documents to crewing, use Export scans.", lang))
                    }
                }
            },
            confirmButton = { TextButton(enabled = !busy && (!legacy || (pass.length >= 10 && legacyRestoreUri != null)), onClick = {
                if (legacy) {
                    val uri = legacyRestoreUri
                    val password = pass.toCharArray()
                    dismissBackup()
                    if (uri != null) restoreArchive(uri, password) else password.fill('\u0000')
                } else {
                    dismissBackup()
                    export.launch("NavTasks_Certificates.zip")
                }
            }) { Text(if (legacy) localized("Импорт", "Import", lang) else localized("Экспорт", "Export", lang), color = NavTodayVisualTokens.accentInk(p.dark)) } },
            dismissButton = { TextButton(onClick = { dismissBackup() }) { Text(localized("Отмена", "Cancel", lang), color = p.muted) } })
    }
}


@Composable
private fun CertificateScanSelection(c: CertCatalog, selected: Set<String>, p: NavPalette, lang: UiLanguage,
    busy: Boolean, onChange: (Set<String>) -> Unit, modifier: Modifier = Modifier) {
    val groups = certScanGroups(c)
    val all = groups.flatMap { it.ids }.toSet()
    val colors = CheckboxDefaults.colors(checkedColor = NavTodayVisualTokens.accentInk(p.dark), uncheckedColor = p.muted)
    fun state(ids: Set<String>) = when {
        ids.isNotEmpty() && selected.containsAll(ids) -> ToggleableState.On
        ids.any { it in selected } -> ToggleableState.Indeterminate
        else -> ToggleableState.Off
    }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp)) {
        item(key = "all-scans") {
            Row(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
                .glassClickable { if (!busy) onChange(certToggleScanGroup(selected, all)) }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TriStateCheckbox(state(all), onClick = null, enabled = !busy, colors = colors)
                Spacer(Modifier.width(10.dp))
                Text(localized("Все категории", "All categories", lang), color = p.text,
                    modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Text("${selected.intersect(all).size}/${all.size}", color = p.muted, fontSize = 12.sp)
            }
        }
        groups.forEach { group ->
            item(key = "category-" + group.category.id) {
                Row(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
                    .glassClickable { if (!busy) onChange(certToggleScanGroup(selected, group.ids)) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TriStateCheckbox(state(group.ids), onClick = null, enabled = !busy, colors = colors)
                    Spacer(Modifier.width(10.dp))
                    Text(certCategoryName(group.category, lang), color = p.text,
                        modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text("${selected.intersect(group.ids).size}/${group.ids.size}", color = p.muted, fontSize = 12.sp)
                }
            }
            items(group.documents, key = { "scan-" + it.id }) { doc ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp).personalNoteCard(p, NavEventLayout.cardRadius)
                    .glassClickable { if (!busy) onChange(certToggleScanGroup(selected, setOf(doc.id))) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(doc.id in selected, onCheckedChange = null, enabled = !busy, colors = colors)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(doc.title, color = p.text)
                        Text(localized("Файлов: ", "Files: ", lang) + doc.attachments.size, color = p.muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CertificateCompactPanel(p: NavPalette, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
        .padding(horizontal = NavEventLayout.cardInset, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

@Composable
private fun CertificateCompactField(label: String, value: String, onChange: (String) -> Unit, p: NavPalette,
    multiline: Boolean = false, numeric: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = p.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        BasicTextField(value, onChange, singleLine = !multiline, minLines = if (multiline) 2 else 1,
            maxLines = if (multiline) 6 else 1,
            keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else NavSentenceKeyboard,
            textStyle = TextStyle(color = p.text, fontSize = 15.sp, lineHeight = 20.sp),
            cursorBrush = SolidColor(NavTodayVisualTokens.accentInk(p.dark)),
            modifier = Modifier.fillMaxWidth().personalNoteCard(p, 12.dp, nested = true),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = if (multiline) 60.dp else 36.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = if (multiline) Alignment.TopStart else Alignment.CenterStart) { inner() }
            })
    }
}

@Composable
private fun CertificateReminderChip(label: String, active: Boolean, p: NavPalette, modifier: Modifier, onClick: () -> Unit) {
    val accent = NavTodayVisualTokens.accentInk(p.dark)
    Box(modifier.heightIn(min = 40.dp).personalNoteCard(p, 13.dp, nested = true)
        .then(if (active) Modifier.border(1.5.dp, accent, RoundedCornerShape(13.dp)) else Modifier)
        .glassClickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (active) accent else p.text, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CertificateEditor(d: SeaCertificate, original: SeaCertificate?, categories: List<CertCategory>,
    documents: List<SeaCertificate>, p: NavPalette, lang: UiLanguage, busy: Boolean, error: Boolean,
    indefiniteConfirmed: Boolean, onIndefinite: (Boolean) -> Unit,
    customTitleMode: Boolean, onCustomTitle: (Boolean) -> Unit, onChange: (SeaCertificate) -> Unit,
    onDismiss: () -> Unit, onAdd: () -> Unit, onScan: () -> Unit, onSave: () -> Unit) {
    var dateMode by remember { mutableStateOf<String?>(null) }
    var custom by remember { mutableStateOf("") }
    var customOpen by remember { mutableStateOf(false) }
    var categoryMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }
    val category = categories.firstOrNull { it.id == d.category }
    val duplicate = certTemplateDuplicate(d, documents) && original?.templateId != d.templateId
    val valid = category != null && !duplicate && d.title.isNotBlank() &&
        (d.expiry != null || indefiniteConfirmed) && (d.issued == null || d.expiry == null || d.issued <= d.expiry)
    ReferenceEditorSheet(p, lang, localized("Сертификат", "Certificate", lang), !busy && valid && d != original, onDismiss, onSave) {
        if (error) Text(localized("Не удалось добавить или сохранить файл.", "Could not add or save the file.", lang), color = p.systemRed)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NavTodayVisualTokens.accentInk(p.dark))
        CertificateCompactPanel(p) {
            Box {
                NavEventValueRow(localized("Категория", "Category", lang), category?.let { certCategoryName(it, lang) }
                    ?: localized("Выбрать", "Select", lang), p, chevron = true) { if (!busy) categoryMenu = true }
                NavPopoverMenu(p, categoryMenu, { categoryMenu = false }, modifier = Modifier.heightIn(max = 300.dp), neutralStyle = true) {
                    categories.forEach { cat ->
                        NavPopoverAction(certCategoryName(cat, lang), p, selected = cat.id == d.category) {
                            if (cat.id != d.category) {
                                if (original == null) {
                                    onChange(d.copy(category = cat.id, title = "", templateId = null))
                                    onCustomTitle(false)
                                } else {
                                    onChange(d.copy(category = cat.id, templateId = null))
                                    onCustomTitle(true)
                                }
                            }
                            categoryMenu = false
                        }
                    }
                }
            }
            if (category != null) {
                NavEventDivider(p)
                Box {
                    NavEventValueRow(localized("Документ", "Document", lang),
                        certTemplates.firstOrNull { it.id == d.templateId }?.label(lang)
                            ?: if (customTitleMode) localized("Свой документ", "Custom document", lang) else localized("Выбрать", "Select", lang),
                        p, chevron = true) { if (!busy) typeMenu = true }
                    NavPopoverMenu(p, typeMenu, { typeMenu = false }, modifier = Modifier.heightIn(max = 300.dp), neutralStyle = true) {
                        certTemplates.filter { it.category == category.id }.forEach { template ->
                            val used = certTemplateUsed(template, documents, d.id)
                            NavPopoverAction(template.label(lang) + if (used) localized(" · Добавлен", " · Added", lang) else "",
                                p, selected = d.templateId == template.id, enabled = !used) {
                                onChange(d.copy(title = template.label(lang), templateId = template.id))
                                onCustomTitle(false); typeMenu = false
                            }
                        }
                        NavPopoverDivider(p)
                        NavPopoverAction(localized("Свой документ", "Custom document", lang), p, selected = customTitleMode) {
                            onChange(d.copy(title = if (d.templateId != null) "" else d.title, templateId = null))
                            onCustomTitle(true); typeMenu = false
                        }
                    }
                }
            }
        }
        if (duplicate) Text(localized("Этот документ уже добавлен.", "This document has already been added.", lang), color = p.systemRed)
        if (category != null && (customTitleMode || d.templateId != null)) {
        CertificateCompactPanel(p) {
            if (customTitleMode) {
                CertificateCompactField(localized("Название", "Title", lang), d.title, { onChange(d.copy(title = it.take(300))) }, p)
                NavEventDivider(p)
            }
            CertificateCompactField(localized("Номер сертификата", "Certificate number", lang), d.number, { onChange(d.copy(number = it.take(300))) }, p)
            NavEventDivider(p)
            CertificateCompactField(localized("Кем выдан", "Issued by", lang), d.issuer, { onChange(d.copy(issuer = it.take(300))) }, p)
        }
        CertificateCompactPanel(p) {
            NavEventValueRow(localized("Дата выдачи", "Issue date", lang), d.issued?.let { navDate(it, lang, true) } ?: "—", p, chevron = true) { dateMode = "issued" }
            if (d.issued != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(localized("Очистить", "Clear", lang), color = NavTodayVisualTokens.accentInk(p.dark), fontSize = 12.sp,
                    modifier = Modifier.glassClickable { onChange(d.copy(issued = null)) }.padding(horizontal = 8.dp, vertical = 5.dp))
            }
            NavEventDivider(p)
            NavEventSwitchRow(localized("Бессрочный", "No expiry", lang), d.expiry == null && indefiniteConfirmed, p) {
                onIndefinite(it)
                if (it) onChange(d.copy(expiry = null)) else if (d.issued != null && d.issued.plusYears(5).year <= 2200) onChange(d.copy(expiry = d.issued.plusYears(5))) else dateMode = "expiry"
            }
            if (d.expiry != null || !indefiniteConfirmed) NavEventValueRow(localized("Действует до", "Expiry date", lang), d.expiry?.let { navDate(it, lang, true) } ?: localized("Указать", "Select", lang), p, chevron = true) { dateMode = "expiry" }
            if (!valid && d.issued != null && d.expiry != null && d.issued > d.expiry) Text(localized("Дата окончания раньше даты выдачи", "Expiry precedes issue date", lang), color = p.systemRed)
        }
        if (d.expiry != null) CertificateCompactPanel(p) {
            Text(localized("Напомнить заранее", "Remind before expiry", lang), color = p.text, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            certDefaultReminderMonths.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { n ->
                        val active = n in d.reminderMonths
                        CertificateReminderChip(certReminderMonthLabel(n, lang), active, p, Modifier.weight(1f)) {
                            onChange(d.copy(reminderMonths = if (active) d.reminderMonths - n else d.reminderMonths + n))
                        }
                    }
                }
            }
            if (d.reminders.isNotEmpty()) {
                Text(localized("Свои интервалы (дни)", "Custom intervals (days)", lang), color = p.muted, fontSize = 12.sp)
                d.reminders.sortedDescending().chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { n ->
                            CertificateReminderChip(localized("$n дн. ×", "$n d ×", lang), true, p, Modifier.weight(1f)) {
                                onChange(d.copy(reminders = d.reminders - n))
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            NavEventDivider(p)
            NavEventValueRow(localized("Свой интервал", "Custom interval", lang), "", p, chevron = true, expanded = customOpen) { customOpen = !customOpen }
            if (customOpen) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        CertificateCompactField(localized("Дней (1–3650)", "Days (1–3650)", lang), custom,
                            { custom = it.filter(Char::isDigit).take(4) }, p, numeric = true)
                    }
                    TextButton(enabled = (custom.toIntOrNull() ?: 0) in 1..3650 && d.reminders.size < 20, onClick = {
                        custom.toIntOrNull()?.let { onChange(d.copy(reminders = (d.reminders + it).distinct())); custom = ""; customOpen = false }
                    }) { Text(localized("Добавить", "Add", lang), color = NavTodayVisualTokens.accentInk(p.dark)) }
                }
            }
            Text(localized("В день окончания также будет напоминание.", "A reminder also appears on the expiry date.", lang), color = p.muted, fontSize = 12.sp)
        }
        CertificateCompactPanel(p) {
            Text(localized("Вложения PDF / JPG / PNG", "PDF / JPG / PNG attachments", lang), color = p.text)
            d.attachments.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name, modifier = Modifier.weight(1f), color = p.text, fontSize = 13.sp)
                    TextButton(enabled = !busy, onClick = { onChange(d.copy(attachments = d.attachments.filterNot { it.id == a.id })) }) { Text(localized("Убрать", "Remove", lang), color = p.systemRed) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CertificateReminderChip(localized("Сканировать", "Scan", lang), false, p, Modifier.weight(1f)) { if (!busy && d.attachments.size < 50) onScan() }
                CertificateReminderChip(localized("Добавить файлы", "Add files", lang), false, p, Modifier.weight(1f)) { if (!busy && d.attachments.size < 50) onAdd() }
            }
        }
        CertificateCompactPanel(p) {
            CertificateCompactField(localized("Комментарии", "Notes", lang), d.notes, { onChange(d.copy(notes = it.take(10000))) }, p, multiline = true)
        }
        }
    }
    dateMode?.let { mode ->
        NavDateWheelDialog(if (mode == "issued") d.issued ?: LocalDate.now() else d.expiry ?: d.issued?.plusYears(5) ?: LocalDate.now(), p, lang,
            onDismiss = { dateMode = null }, onSelected = {
                if (mode == "expiry") onIndefinite(false)
                onChange(if (mode == "issued") certWithIssueDate(d, it, indefiniteConfirmed) else d.copy(expiry = it)); dateMode = null
            })
    }
}
@Composable
private fun CertificatePreview(a: CertAttachment, store: CertificateStore, p: NavPalette, lang: UiLanguage) {
    val file by produceState<java.io.File?>(null, a.id) { value = withContext(Dispatchers.IO) { runCatching { store.verified(a) }.getOrNull() } }
    val current = file
    if (current == null) {
        Text(localized("Загрузка / проверка документа…", "Loading / verifying document…", lang), color = p.muted)
    } else if (a.mime == "application/pdf") ReferencePdfReader(current, p, lang)
    else {
        val bitmap by produceState<android.graphics.Bitmap?>(null, current) {
            value = withContext(Dispatchers.IO) { runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(current.path, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
                BitmapFactory.decodeFile(current.path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull() }
        }
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = a.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}
