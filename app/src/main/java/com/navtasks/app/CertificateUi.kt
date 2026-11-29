package com.navtasks.app

import android.graphics.BitmapFactory
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
    var categoriesOpen by remember { mutableStateOf(false) }
    var categoryEdit by remember { mutableStateOf<CertCategory?>(null) }
    var deleteDoc by remember { mutableStateOf<String?>(null) }
    var deleteCat by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var backupMode by remember { mutableStateOf<String?>(null) }
    var pass by remember { mutableStateOf("") }
    var passConfirm by remember { mutableStateOf("") }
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
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val password = pass.toCharArray(); pass = ""; passConfirm = ""; backupMode = null
        if (uri != null) {
            busy = true; error = false
            scope.launch {
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri, "w")!!.use { store.exportBackup(it, password) } }
                }
                password.fill('\u0000'); busy = false; error = result.isFailure
            }
        } else password.fill('\u0000')
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val password = pass.toCharArray(); pass = ""; passConfirm = ""; backupMode = null
        if (uri != null) mutate({ try {
            context.contentResolver.openInputStream(uri)!!.use { store.restoreBackup(it, password) }
        } finally { password.fill('\u0000') } })
        else password.fill('\u0000')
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
            categoriesOpen -> categoriesOpen = false
            settingsOpen -> settingsOpen = false
            selecting -> { selecting = false; selected = emptySet() }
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
                categoriesOpen -> localized("Категории", "Categories", lang)
                settingsOpen -> localized("Настройки сертификатов", "Certificate settings", lang)
                else -> localized("Мои сертификаты", "My certificates", lang)
            }, color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (unlocked && c != null && !busy && preview == null) {
                if (d != null) ReferenceLiquidGlassAction(p, "edit", localized("Изменить", "Edit", lang)) {
                    original = d; editor = d; staged = emptyList()
                    indefiniteConfirmed = d.expiry == null
                    customTitleMode = d.templateId == null
                } else if (!categoriesOpen && !settingsOpen) {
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
            ReferenceManualPanel(p) {
                Text(localized("Личные документы защищены", "Personal documents are locked", lang), color = p.text)
                if (authInProgress || autoPromptPending) {
                    Text(localized("Подтвердите личность", "Verify your identity", lang), color = p.muted, fontSize = 13.sp)
                } else {
                    NavSettingsAction(localized("Повторить", "Try again", lang), p, enabled = resumed, accent = true) { auth() }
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
                    if (d.expiry != null) Text(localized("Напоминания (дней): ", "Reminders (days): ", lang) + d.reminders.sortedDescending().joinToString(), color = p.muted)
                    if (d.notes.isNotBlank()) Text(d.notes, color = p.text)
                }
                d.attachments.forEach { a -> NavSettingsAction(a.name, p, enabled = !busy) { preview = a } }
                if (d.attachments.isNotEmpty()) NavSettingsAction(localized("Отправить документ", "Share document", lang), p, enabled = !busy, accent = true) { share(listOf(d)) }
                TextButton(onClick = { deleteDoc = d.id }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(localized("Удалить", "Delete", lang), color = p.systemRed)
                }
                Spacer(Modifier.height(24.dp))
            }
        } else if (categoriesOpen) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                items(c.categories, key = { it.id }) { cat ->
                    Row(Modifier.fillMaxWidth().personalNoteCard(p, 18.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(certCategoryName(cat, lang), color = p.text, modifier = Modifier.weight(1f))
                        ReferenceLiquidGlassAction(p, "edit", localized("Изменить", "Edit", lang)) {
                            categoryEdit = cat.copy(title = certCategoryName(cat, lang))
                        }
                        TextButton(onClick = { deleteCat = cat.id }, enabled = c.categories.size > 1 && c.documents.none { it.category == cat.id }) {
                            Text(localized("Удалить", "Delete", lang), color = p.systemRed)
                        }
                    }
                }
            }
        } else if (settingsOpen) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ReferenceManualPanel(p) {
                    NavEventSwitchRow(localized("Защита биометрией / PIN", "Biometric / device PIN lock", lang), lock, p) { if (!busy) auth(it) }
                    Text(localized("При входе автоматически проверяется личность.", "Automatically authenticate on entry.", lang), color = p.muted, fontSize = 12.sp)
                }
                ReferenceManualPanel(p) {
                    NavEventValueRow(localized("Категории", "Categories", lang), c.categories.size.toString(), p, chevron = true) { if (!busy) categoriesOpen = true }
                }
                ReferenceManualPanel(p) {
                    Text(localized("Резервная копия", "Backup", lang), color = p.text, fontWeight = FontWeight.Medium)
                    NavSettingsAction(localized("Защищённый экспорт", "Encrypted backup", lang), p, enabled = !busy) {
                        backupMode = "export"; pass = ""; passConfirm = ""
                    }
                    NavEventDivider(p)
                    NavSettingsAction(localized("Импорт архива", "Restore backup", lang), p, enabled = !busy) {
                        backupMode = "restore"; pass = ""; passConfirm = ""
                    }
                    Text(localized("Документы не входят в обмен судовых профилей. Хранятся локально.",
                        "Documents are local and excluded from vessel profile exchange.", lang), color = p.muted, fontSize = 12.sp)
                }
            }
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { selecting = !selecting; selected = emptySet() }, enabled = !busy) {
                    Text(if (selecting) localized("Отмена", "Cancel", lang) else localized("Выбрать", "Select", lang), color = p.text)
                }
            }
            if (selecting) NavSettingsAction(localized("Отправить выбранные: ", "Share selected: ", lang) + selected.size, p,
                enabled = !busy && c.documents.any { it.id in selected && it.attachments.isNotEmpty() }, accent = true) { share(c.documents.filter { it.id in selected }) }
            LazyColumn(Modifier.weight(1f).revealSearchOnSettledTopPull(listState, search) { search = true }
                .dismissSearchImeOnResultsGesture(search), state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 90.dp)) {
                if (filtered.isEmpty()) item { Text(localized("Нет документов", "No documents", lang), color = p.muted, modifier = Modifier.padding(12.dp)) }
                items(filtered, key = { it.id }) { doc ->
                    Row(Modifier.fillMaxWidth().personalNoteCard(p, NavEventLayout.cardRadius)
                        .glassClickable {
                            if (selecting) selected = if (doc.id in selected) selected - doc.id else selected + doc.id
                            else detailId = doc.id
                        }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) Checkbox(doc.id in selected, onCheckedChange = { checked ->
                            selected = if (checked) selected + doc.id else selected - doc.id
                        })
                        else NavGlassGlyph("certificate", certStatusColor(doc, day, p), Modifier.size(25.dp))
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
        editor == null && !selecting && (!settingsOpen || categoriesOpen)) {
        val add: () -> Unit = {
            if (categoriesOpen) categoryEdit = CertCategory()
            else {
                original = null; staged = emptyList()
                indefiniteConfirmed = false; customTitleMode = false
                editor = SeaCertificate(category = "")
            }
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
    categoryEdit?.let { cat ->
        NavGlassAlertDialog(p, neutralSurface = true, neutralActions = true, onDismissRequest = { categoryEdit = null },
            title = { Text(localized("Категория", "Category", lang)) },
            text = { ReferenceField(localized("Название", "Name", lang), cat.title, { categoryEdit = cat.copy(title = it.take(200)) }, p) },
            confirmButton = { TextButton(enabled = !busy && cat.title.isNotBlank(), onClick = {
                mutate({ store.saveCategory(cat.copy(title = cat.title.trim())) }) { categoryEdit = null }
            }) { Text(localized("Сохранить", "Save", lang), color = NavTodayVisualTokens.accentInk(p.dark)) } },
            dismissButton = { TextButton(onClick = { categoryEdit = null }) { Text(localized("Отмена", "Cancel", lang), color = p.muted) } })
    }
    if (deleteDoc != null || deleteCat != null) NavGlassAlertDialog(p, neutralSurface = true, neutralActions = true,
        onDismissRequest = { deleteDoc = null; deleteCat = null },
        title = { Text(localized("Удалить?", "Delete?", lang)) },
        text = { Text(localized("Действие нельзя отменить. Ранее созданные архивы не изменятся.", "This cannot be undone. Existing backups are unchanged.", lang)) },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val id = deleteDoc; val cat = deleteCat
            mutate({ if (id != null) store.delete(id) else store.deleteCategory(cat!!) }) {
                if (id != null) detailId = null
                if (cat == categoryFilter) categoryFilter = null
                deleteDoc = null; deleteCat = null
            }
        }) { Text(localized("Удалить", "Delete", lang), color = p.systemRed) } },
        dismissButton = { TextButton(onClick = { deleteDoc = null; deleteCat = null }) { Text(localized("Отмена", "Cancel", lang), color = p.muted) } })
    backupMode?.let { mode ->
        NavGlassAlertDialog(p, neutralSurface = true, neutralActions = true,
            onDismissRequest = { backupMode = null; pass = ""; passConfirm = "" },
            title = { Text(if (mode == "export") localized("Защищённый экспорт", "Encrypted backup", lang) else localized("Импорт архива", "Restore backup", lang)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(localized("Пароль от 10 символов. Восстановить забытый пароль невозможно. Импорт добавляет отсутствующие записи без замены существующих.", "Password: at least 10 characters. Lost passwords cannot be recovered. Restore adds missing records without overwriting existing ones.", lang))
                    OutlinedTextField(pass, { pass = it.take(256) }, label = { Text(localized("Пароль", "Password", lang)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    if (mode == "export") OutlinedTextField(passConfirm, { passConfirm = it.take(256) }, label = { Text(localized("Повторите пароль", "Confirm password", lang)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = { TextButton(enabled = !busy && pass.length >= 10 && (mode != "export" || pass == passConfirm), onClick = {
                backupMode = null
                if (mode == "export") export.launch("NavTasks_Certificates.navcert") else restore.launch(arrayOf("application/octet-stream", "*/*"))
            }) { Text(localized("Продолжить", "Continue", lang), color = NavTodayVisualTokens.accentInk(p.dark)) } },
            dismissButton = { TextButton(onClick = { backupMode = null; pass = ""; passConfirm = "" }) { Text(localized("Отмена", "Cancel", lang), color = p.muted) } })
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
    var categoryMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }
    val category = categories.firstOrNull { it.id == d.category }
    val duplicate = certTemplateDuplicate(d, documents) && original?.templateId != d.templateId
    val valid = category != null && !duplicate && d.title.isNotBlank() &&
        (d.expiry != null || indefiniteConfirmed) && (d.issued == null || d.expiry == null || d.issued <= d.expiry)
    ReferenceEditorSheet(p, lang, localized("Сертификат", "Certificate", lang), !busy && valid && d != original, onDismiss, onSave) {
        if (error) Text(localized("Не удалось добавить или сохранить файл.", "Could not add or save the file.", lang), color = p.systemRed)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = NavTodayVisualTokens.accentInk(p.dark))
        ReferenceManualPanel(p) {
            Box {
                NavEventValueRow(localized("Категория", "Category", lang), category?.let { certCategoryName(it, lang) }
                    ?: localized("Выбрать", "Select", lang), p, chevron = true) { if (!busy) categoryMenu = true }
                NavPopoverMenu(p, categoryMenu, { categoryMenu = false }, neutralStyle = true) {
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
                    NavPopoverMenu(p, typeMenu, { typeMenu = false }, neutralStyle = true) {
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
        if (customTitleMode) ReferenceField(localized("Название", "Title", lang), d.title, { onChange(d.copy(title = it.take(300))) }, p)
        ReferenceField(localized("Номер сертификата", "Certificate number", lang), d.number, { onChange(d.copy(number = it.take(300))) }, p)
        ReferenceField(localized("Кем выдан", "Issued by", lang), d.issuer, { onChange(d.copy(issuer = it.take(300))) }, p)
        ReferenceManualPanel(p) {
            NavEventValueRow(localized("Дата выдачи", "Issue date", lang), d.issued?.let { navDate(it, lang, true) } ?: "—", p, chevron = true) { dateMode = "issued" }
            if (d.issued != null) NavEventActionRow(localized("Очистить дату выдачи", "Clear issue date", lang), p) { onChange(d.copy(issued = null)) }
            NavEventDivider(p)
            NavEventSwitchRow(localized("Бессрочный", "No expiry", lang), d.expiry == null && indefiniteConfirmed, p) {
                onIndefinite(it)
                if (it) onChange(d.copy(expiry = null)) else dateMode = "expiry"
            }
            if (d.expiry != null || !indefiniteConfirmed) NavEventValueRow(localized("Действует до", "Expiry date", lang), d.expiry?.let { navDate(it, lang, true) } ?: localized("Указать", "Select", lang), p, chevron = true) { dateMode = "expiry" }
            if (!valid && d.issued != null && d.expiry != null && d.issued > d.expiry) Text(localized("Дата окончания раньше даты выдачи", "Expiry precedes issue date", lang), color = p.systemRed)
        }
        if (d.expiry != null) ReferenceManualPanel(p) {
            Text(localized("Напомнить заранее (дней)", "Remind before expiry (days)", lang), color = p.text, fontWeight = FontWeight.Medium)
            (listOf(180, 90, 30, 7) + d.reminders).distinct().sortedDescending().chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { n ->
                        val active = n in d.reminders
                        Box(Modifier.weight(1f).heightIn(min = 44.dp).personalNoteCard(p, 13.dp, nested = true)
                            .then(if (active) Modifier.border(1.5.dp, NavTodayVisualTokens.accentInk(p.dark), RoundedCornerShape(13.dp)) else Modifier)
                            .glassClickable { if (active || d.reminders.size < 20) onChange(d.copy(reminders = if (active) d.reminders - n else d.reminders + n)) },
                            contentAlignment = Alignment.Center) { Text(n.toString(), color = if (active) NavTodayVisualTokens.accentInk(p.dark) else p.text) }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            ReferenceField(localized("Свой интервал (1–3650 дней)", "Custom interval (1–3650 days)", lang), custom, { custom = it.filter(Char::isDigit).take(4) }, p)
            NavSettingsAction(localized("Добавить интервал", "Add interval", lang), p, enabled = (custom.toIntOrNull() ?: 0) in 1..3650 && d.reminders.size < 20) {
                custom.toIntOrNull()?.let { onChange(d.copy(reminders = (d.reminders + it).distinct())); custom = "" }
            }
            Text(localized("В день окончания также будет напоминание.", "A reminder also appears on the expiry date.", lang), color = p.muted, fontSize = 12.sp)
        }
        ReferenceManualPanel(p) {
            Text(localized("Вложения PDF / JPG / PNG", "PDF / JPG / PNG attachments", lang), color = p.text)
            d.attachments.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.name, modifier = Modifier.weight(1f), color = p.text, fontSize = 13.sp)
                    TextButton(enabled = !busy, onClick = { onChange(d.copy(attachments = d.attachments.filterNot { it.id == a.id })) }) { Text(localized("Убрать", "Remove", lang), color = p.systemRed) }
                }
            }
            NavSettingsAction(localized("Сканировать документ", "Scan document", lang), p, enabled = !busy && d.attachments.size < 50, accent = true, onClick = onScan)
            NavEventDivider(p)
            NavSettingsAction(localized("Добавить файлы", "Add files", lang), p, enabled = !busy && d.attachments.size < 50, onClick = onAdd)
        }
        ReferenceField(localized("Комментарии", "Notes", lang), d.notes, { onChange(d.copy(notes = it.take(10000))) }, p, multiline = true)
        }
    }
    dateMode?.let { mode ->
        NavDateWheelDialog(if (mode == "issued") d.issued ?: LocalDate.now() else d.expiry ?: LocalDate.now(), p, lang,
            onDismiss = { dateMode = null }, onSelected = {
                if (mode == "expiry") onIndefinite(false)
                onChange(if (mode == "issued") d.copy(issued = it) else d.copy(expiry = it)); dateMode = null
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
