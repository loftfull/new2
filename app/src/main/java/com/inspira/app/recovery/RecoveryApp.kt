@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.inspira.app.recovery

import android.content.Intent
import android.content.ClipboardManager
import android.app.NotificationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

@Composable
fun RecoveryApp(pendingShare: Intent? = null, onShareHandled: () -> Unit = {}) {
    val context = LocalContext.current
    val projects = remember(context) { LibraryProjectSettings(context) }
    var activeProject by remember(projects) { mutableStateOf(projects.active()) }
    key(activeProject.id) {
        RecoveryLibrary(pendingShare, onShareHandled, activeProject, projects, onActivate = {
            projects.activate(it)
            activeProject = it
        }, onRenameActive = { activeProject = it })
    }
}

private sealed interface CatalogMotionDestination
private data object CatalogHomeScreen : CatalogMotionDestination
private data object OtherLibraryScreen : CatalogMotionDestination
private data class CatalogMaterialScreen(val id: String, val ids: List<String>) : CatalogMotionDestination

@Composable
private fun RecoveryLibrary(
    pendingShare: Intent?,
    onShareHandled: () -> Unit,
    project: LibraryProject,
    projects: LibraryProjectSettings,
    onActivate: (LibraryProject) -> Unit,
    onRenameActive: (LibraryProject) -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context, project.id) { LibraryStore.get(context, project.id) }
    val all by store.entries.collectAsState();val collections by store.collections.collectAsState();val scope=rememberCoroutineScope()
    val tagAliases by store.tagAliases.collectAsState()
    // Materials that are still waiting for the background pipeline.
    val pendingImports = remember(all) { all.count { !it.collectionOnly && it.needsImport } }
    val prefs = remember(context, project.id) {
        context.getSharedPreferences(if (project.id.isEmpty()) "catalog" else "catalog-${project.id}", 0)
    }
    val aiChatSession = rememberRecoveryAiChatSession(project.id)
    var loading by remember{mutableStateOf(true)};var message by remember{mutableStateOf<String?>(null)}
    var navLabel by rememberSaveable{mutableStateOf(RecoveryDestination.Library.label)};var selected by rememberSaveable{mutableStateOf<String?>(null)}
    // The navigation state outlives the process, so it is stored as its
    // label; the screen itself works with the typed destination.
    val nav = remember(navLabel) { RecoveryDestination.ofLabel(navLabel) ?: RecoveryDestination.Library }
    var detailIds by rememberSaveable{mutableStateOf(listOf<String>())}
    var aiBackStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var aiOriginalScope by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var initialCollectionAttachment by rememberSaveable { mutableStateOf<String?>(null) }
    var aiMaterialId by rememberSaveable { mutableStateOf<String?>(null) }
    var management by rememberSaveable { mutableStateOf<LibraryManagement?>(null) }
    var openImportQueue by rememberSaveable { mutableStateOf(false) }
    var trashReload by remember { mutableIntStateOf(0) }
    var initialFullscreenPosition by rememberSaveable { mutableStateOf<Long?>(null) }
    var initialFullscreenPlaying by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val reelsFullscreenPlayback = rememberSaveable { hashMapOf<String, VideoPlayback>() }
    var source by rememberSaveable{mutableStateOf(ALL_CATALOG_SOURCES)};var topic by rememberSaveable{mutableStateOf<String?>(null)}
    var materialFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var editingSection by rememberSaveable { mutableStateOf<String?>(null) }
    var buildingCarousel by rememberSaveable { mutableStateOf(false) }
    var organizing by remember { mutableStateOf(false) }
    var organizationError by remember { mutableStateOf<String?>(null) }
    val defaultColumns = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2
    var columns by rememberSaveable { mutableIntStateOf(prefs.getInt("columns", defaultColumns)) }
    var feedView by rememberSaveable { mutableStateOf(prefs.getBoolean("feedView", true)) }
    var query by rememberSaveable { mutableStateOf("") }
    var openCollectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionAnalysis by rememberSaveable { mutableStateOf<String?>(null) }
    var analysisIncludesChildren by rememberSaveable { mutableStateOf(true) }
    var searchOpen by rememberSaveable{mutableStateOf(false)};var addOpen by rememberSaveable{mutableStateOf(false)}
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var profiles by remember(projects) { mutableStateOf(projects.list()) }
    var editingProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var addingProfile by rememberSaveable { mutableStateOf(false) }
    val sourcePreferences = remember(context) { CatalogSourcePreferences(context) }
    var sourceDisplayMode by remember(sourcePreferences) { mutableStateOf(sourcePreferences.mode) }
    var sourceIconShape by remember(sourcePreferences) { mutableStateOf(sourcePreferences.shape) }
    var sourceAppearanceOpen by rememberSaveable { mutableStateOf(false) }
    var aiConnectionsOpen by rememberSaveable { mutableStateOf(false) }
    var processingOpen by rememberSaveable { mutableStateOf(false) }
    var recognitionOpen by rememberSaveable { mutableStateOf(false) }
    val processing = remember(context, project.id) { RecoveryProcessingSettings(context, project.id) }
    var notifyOnImport by remember(processing) { mutableStateOf(processing.notifyOnImport) }
    var unmeteredOnly by remember(processing) { mutableStateOf(processing.unmeteredOnly) }
    var ocrMode by remember(processing) { mutableStateOf(processing.ocrMode) }
    val notificationManager = remember(context) { context.getSystemService(NotificationManager::class.java) }
    var notificationsAllowed by remember { mutableStateOf(notificationManager?.areNotificationsEnabled() == true) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted || notificationManager?.areNotificationsEnabled() == true
    }
    var searchResume by rememberSaveable { mutableStateOf(false) }
    var returnToSearch by rememberSaveable { mutableStateOf(false) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var layoutOpen by rememberSaveable { mutableStateOf(false) }
    var linkedArticle by rememberSaveable { mutableStateOf<String?>(null) }
    var reelsOpen by rememberSaveable { mutableStateOf(false) }
    var reelsIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var saveRevision by rememberSaveable { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var filterTagsExpanded by rememberSaveable { mutableStateOf(false) }
    var filterDraft by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var editId by rememberSaveable{mutableStateOf<String?>(null)}
    var quickEditId by rememberSaveable { mutableStateOf<String?>(null) }
    var savingQuickEdit by remember { mutableStateOf(false) }
    var collectionItem by rememberSaveable { mutableStateOf<String?>(null) }
    var createCollection by rememberSaveable { mutableStateOf(false) }
    var collectionParent by rememberSaveable { mutableStateOf<String?>(null) }
    var draftCollectionSelection by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var draftCollectionDestinations by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var editCollectionRule by rememberSaveable { mutableStateOf<String?>(null) }
    var moveCollectionParent by rememberSaveable { mutableStateOf<String?>(null) }
    var coverActions by rememberSaveable { mutableStateOf<String?>(null) }
    var coverEditor by rememberSaveable { mutableStateOf<String?>(null) }
    var collectionMaterial by rememberSaveable { mutableStateOf<String?>(null) }
    var illustratedTopics by remember(prefs) { mutableStateOf(prefs.getBoolean("illustrated-topics", true)) }
    var topicCovers by remember(prefs) { mutableStateOf(prefs.readTopicCovers()) }
    var illustratedOverrides by remember(prefs) {
        mutableStateOf(prefs.getStringSet("illustrated-topic-overrides", emptySet()).orEmpty().toSet())
    }
    val topicPhotoPreferences = remember(context, prefs) { TopicPhotoPreferences(context, prefs) }
    var topicPhotos by remember(topicPhotoPreferences) { mutableStateOf(topicPhotoPreferences.read()) }
    var topicDesignOpen by rememberSaveable { mutableStateOf(false) }
    var savedTopics by remember(prefs) { mutableStateOf(prefs.getStringSet("named-topics", emptySet()).orEmpty().toList()) }
    var newTopicOpen by rememberSaveable { mutableStateOf(false) }
    var savingNewTopic by remember { mutableStateOf(false) }
    var newTopicError by rememberSaveable { mutableStateOf<String?>(null) }
    var topicLabels by remember(prefs) { mutableStateOf(prefs.readTopicLabels()) }
    fun storeTopicPreset(name: String, preset: TopicCoverPreset?) {
        topicCovers = if (preset == null) topicCovers - name else topicCovers + (name to preset)
        prefs.writeTopicCovers(topicCovers)
        illustratedOverrides = when {
            preset == null -> illustratedOverrides - name
            !illustratedTopics -> illustratedOverrides + name
            else -> illustratedOverrides
        }
        prefs.edit().putStringSet("illustrated-topic-overrides", illustratedOverrides).apply()
    }
    val catalogEntries = remember(all) { all.filterNot { it.collectionOnly } }
    val availableTopics = remember(catalogEntries, savedTopics) {
        (catalogEntries.map { it.topic } + savedTopics).filter { it.isNotBlank() && it != "Без темы" }.distinct().sorted()
    }
    val assignableTopics = remember(catalogEntries, savedTopics) {
        catalogTopicGroups(catalogEntries, savedTopics).map { it.first }.filterNot { it == "Без темы" }
    }
    val eligibleTopic = topic?.takeUnless { it == "Без темы" }
    val topicEntries = remember(catalogEntries, eligibleTopic) {
        if (eligibleTopic == null) emptyList() else catalogEntries.filter { it.topic == eligibleTopic }.sortedByDescending { it.savedAt }
    }
    val sections = remember(topicEntries, eligibleTopic) { eligibleTopic?.let { topicSections(topicEntries, it) }.orEmpty() }
    val activeSection = materialFilters.section?.takeIf { name ->
        eligibleTopic != null && (name == UnassignedSection || sections.any { topicSectionKey(it.name) == topicSectionKey(name) })
    }
    val materialById = remember(all) { all.associateBy(LibraryEntry::id) }
    val collectionsById = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val collectionChildren = remember(collections) { collections.groupBy { it.settings.parentId } }
    val collectionChildCounts = remember(collectionChildren) {
        collectionChildren.mapNotNull { (parent, children) -> parent?.let { it to children.size } }.toMap()
    }
    val inCatalog = nav == RecoveryDestination.Library
    val collection = openCollectionId.takeIf { nav == RecoveryDestination.Collections }
    val currentCollection = collectionsById[collection]
    val collectionEntries = remember(currentCollection, materialById) {
        currentCollection?.visibleMembers.orEmpty().mapNotNull(materialById::get)
            .sortedByDescending(LibraryEntry::savedAt)
    }
    val recentSearches = remember(prefs) { SearchHistory(prefs) }
    val normalizedQuery = query.trim()
    val searchResult = key(normalizedQuery, tagAliases) {
        produceState<Result<Set<String>>?>(null, normalizedQuery, all) {
            if (normalizedQuery.isNotBlank()) {
                value = withContext(Dispatchers.IO) { runCatching { store.search(normalizedQuery) } }
            }
        }.value
    }
    val matches = searchResult?.getOrNull()
    val filtering = normalizedQuery.isNotBlank() && searchResult == null
    val filterError = if (searchResult?.isFailure == true) {
        "Не удалось загрузить результаты"
    } else null
    val snackbar=remember{SnackbarHostState()}
    val stateHolder=rememberSaveableStateHolder()
    val coverPreview = remember { CatalogCoverPreview() }
    var catalogBottomPadding by remember { mutableStateOf(0.dp) }
    var selectedFromCatalog by rememberSaveable { mutableStateOf(false) }
    fun resetCatalog() {
        source = ALL_CATALOG_SOURCES
        topic = null
        materialFilters = MaterialFilters()
        query = ""
        favoritesOnly = false
    }
    fun openSearch() {
        stateHolder.removeState("search")
        searchResume = false
        searchOpen = true
    }
    fun openCollection(id: String?) {
        collectionAnalysis = null
        openCollectionId = id
        navLabel = RecoveryDestination.Collections.label
    }
    fun startCollection(parent: String? = null, material: String? = null,
        draft: List<String> = emptyList(), destinations: List<String> = emptyList()) {
        collectionParent = parent
        collectionMaterial = material
        draftCollectionSelection = draft
        draftCollectionDestinations = destinations
        createCollection = true
    }
    fun closeDetail() {
        selected?.let { stateHolder.removeState("detail:$it") }
        initialFullscreenPosition = null
        initialFullscreenPlaying = null
        initialCollectionAttachment = null
        val previous = aiBackStack.lastOrNull()
        if (previous != null) {
            aiBackStack = aiBackStack.dropLast(1)
            detailIds = if (aiBackStack.isEmpty()) aiOriginalScope else listOf(previous)
            selected = previous
            return
        }
        selected = null
        selectedFromCatalog = false
        aiOriginalScope = emptyList()
        if (returnToSearch) {
            returnToSearch = false
            searchResume = true
            searchOpen = true
        }
    }
    fun returnFromAi() { aiMaterialId = null }
    fun openAiMaterial(id: String) {
        val previous = aiMaterialId ?: selected
        if (previous == id) {
            aiMaterialId = null
            return
        }
        if (previous != null) {
            if (aiBackStack.isEmpty()) aiOriginalScope = (detailIds + previous).distinct()
            aiBackStack = (aiBackStack + previous).takeLast(12)
        }
        aiMaterialId = null
        initialCollectionAttachment = null
        initialFullscreenPosition = null
        initialFullscreenPlaying = null
        selectedFromCatalog = false
        detailIds = listOf(id)
        selected = id
    }
    fun task(onSuccess:()->Unit={},block:suspend()->String?) {scope.launch { try { val result=withContext(Dispatchers.IO){block()};onSuccess();if(result!=null)message=result }catch(e:CancellationException){throw e}catch(e:Exception){message=e.message?.take(250)?:"Операция не завершена"} }}
    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) {
                if (project.id.isEmpty()) store.seedDelivered() else store.refresh()
                if (project.id.isEmpty() && !prefs.getBoolean("retryMedia039", false)) {
                    store.entries.value.filter { entry ->
                        val oldPin = (pinterestPinId(entry.url) != null || Uri.parse(entry.url).host == "pin.it") &&
                            (entry.web?.optInt("pinterestExpectedAssets") ?: 0) == 0
                        entry.importState != ImportState.Cancelled && oldPin
                    }.forEach { store.requestImportRetry(it.id) }
                    prefs.edit().putBoolean("retryMedia039", true).apply()
                }
                if (!prefs.getBoolean("retryReel057", false)) {
                    val repairs = store.entries.value.filter { needsInstagramVideoRecovery(it, store) }
                        .associate { it.id to it.importRevision }
                    store.retryExistingImports(repairs)
                    prefs.edit().putBoolean("retryReel057", true).apply()
                }
                if (!prefs.getBoolean("refreshVcCovers064", false)) {
                    store.entries.value.asSequence().filter { entry ->
                        entry.source == "VC" && entry.importState in setOf(ImportState.Ready, ImportState.Partial) &&
                            entry.hiddenMedia.isEmpty() && entry.attachments.any { isVcSocialCover(it.text("originUrl")) } &&
                            entry.localCover(store) == null
                    }.forEach { store.requestImportRetry(it.id) }
                    prefs.edit().putBoolean("refreshVcCovers064", true).apply()
                }
                if (!prefs.getBoolean("recoverXPosts068", false)) {
                    val repairs = store.entries.value.asSequence().filter { entry ->
                        xPostId(entry.url) != null && entry.importState in setOf(ImportState.Ready, ImportState.Partial, ImportState.Failed, ImportState.Error) &&
                            !entry.collectionOnly && entry.hiddenMedia.isEmpty() && entry.web?.optBoolean("xImported") != true
                    }.associate { it.id to it.importRevision }
                    store.retryExistingImports(repairs)
                    prefs.edit().putBoolean("recoverXPosts068", true).apply()
                }
                store.enqueuePendingImports()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "Восстановление материалов: ${e.message}"
        } finally {
            loading = false
        }
    }
    LaunchedEffect(pendingShare) {
        if (pendingShare != null) {
            editingProfile = null
            addingProfile = false
            if (drawerState.isOpen || drawerState.targetValue == DrawerValue.Open) drawerState.close()
            addOpen = true
        }
    }
    val filterScope = remember(catalogEntries, source, topic, normalizedQuery, matches, favoritesOnly) {
        catalogEntries.filter { entry ->
            matchesCatalogSource(entry, source) &&
                (topic == null || entry.topic == topic) &&
                (normalizedQuery.isEmpty() || matches?.contains(entry.id) == true) &&
                (!favoritesOnly || entry.favorite)
        }
    }
    val visible = remember(filterScope, materialFilters, activeSection, tagAliases) {
        materialFilters.ordered(materialFilters.copy(section = activeSection).matching(filterScope, tagAliases))
    }
    var saveAsset by rememberSaveable{mutableStateOf<String?>(null)}
    val saveFile=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val a=saveAsset?.let(::JSONObject);saveAsset=null
        if(uri!=null&&a!=null)task { val file=store.localFile(a)?:error("Файл не найден");context.contentResolver.openOutputStream(uri)?.use { out->file.inputStream().use { it.copyTo(out) } }?:error("Не удалось открыть файл назначения");"Файл сохранён" }
    }
    var preparedArchive by remember { mutableStateOf<LibraryStore.ArchiveExport?>(null) }
    var preparingArchive by remember { mutableStateOf(false) }
    var showBackup by rememberSaveable { mutableStateOf(false) }
    var chooseImportProject by rememberSaveable { mutableStateOf(false) }
    var archiveTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveNewName by rememberSaveable { mutableStateOf<String?>(null) }
    var importConflict by remember { mutableStateOf<ArchiveImportReport?>(null) }
    var conflictTarget by remember { mutableStateOf<LibraryProject?>(null) }
    var stagedArchiveUri by remember { mutableStateOf<Uri?>(null) }
    var importingArchive by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val prepared = preparedArchive
        preparedArchive = null
        if (uri != null) task {
            (prepared ?: store.prepareArchiveExport()).writeTo {
                checkNotNull(context.contentResolver.openOutputStream(uri)) { "Не удалось открыть файл назначения" }
            }
            "Архив сохранён"
        }
    }
    fun prepareExport() {
        if (preparingArchive) return
        showBackup = false
        preparingArchive = true
        scope.launch {
            try {
                preparedArchive = withContext(Dispatchers.IO) { store.prepareArchiveExport() }
                val name = project.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-').ifBlank { "materials" }
                export.launch("Knowledge-Hub-$name-${System.currentTimeMillis()}.zip")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                preparedArchive = null
                message = e.message?.take(250) ?: "Не удалось подготовить архив"
            } finally {
                preparingArchive = false
            }
        }
    }
    fun importArchive(uri: Uri, target: LibraryProject, keepLocalTagRules: Boolean = false, createNew: Boolean = false) {
        if (importingArchive) return
        importingArchive = true
        scope.launch {
            try {
                val report = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error("Архив недоступен")
                    input.use {
                        if (createNew) projects.restoreNew(target, it)
                        else LibraryStore.get(context, target.id).importPortableArchive(it, keepLocalTagRules)
                    }
                }
                if (createNew) profiles = projects.list()
                stagedArchiveUri = null
                message = buildList {
                    add("«${target.name}» · добавлено ${report.visibleImported}")
                    if (report.collectionsImported > 0) add("коллекций ${report.collectionsImported}")
                    if (report.enriched > 0) add("дополнено ${report.enriched}")
                    if (report.skipped > 0) add("совпадений ${report.skipped}")
                    if (report.tagAliasesImported > 0) add("вариантов тегов ${report.tagAliasesImported}")
                }.joinToString(" · ")
            } catch (e: ArchiveMergeConflictException) {
                stagedArchiveUri = uri
                conflictTarget = target
                importConflict = e.report
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stagedArchiveUri = null
                message = e.message?.take(250) ?: "Не удалось прочитать архив"
            } finally {
                importingArchive = false
            }
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetId = archiveTargetId
        val newName = archiveNewName
        archiveTargetId = null
        archiveNewName = null
        if (uri != null) {
            val target = if (newName != null && targetId != null) LibraryProject(targetId, newName)
                else projects.list().firstOrNull { it.id == targetId }
            if (target == null) message = "Профиль недоступен. Выберите его заново."
            else importArchive(uri, target, createNew = newName != null)
        }
    }
    fun selectArchive(target: LibraryProject, createNew: Boolean = false) {
        chooseImportProject = false
        stagedArchiveUri?.let { uri ->
            importArchive(uri, target, createNew = createNew)
            return
        }
        archiveTargetId = target.id
        archiveNewName = target.name.takeIf { createNew }
        try {
            restore.launch(arrayOf("application/zip", "application/octet-stream"))
        } catch (_: android.content.ActivityNotFoundException) {
            archiveTargetId = null
            archiveNewName = null
            message = "Не удалось открыть выбор архива"
        }
    }
    var pendingFiles by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var retainedFileGrants by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    fun clearPickedFiles(keep: Set<Uri> = emptySet()) {
        retainedFileGrants.forEach { raw ->
            val uri = Uri.parse(raw)
            if (uri !in keep) runCatching {
                context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        retainedFileGrants = retainedFileGrants.filter { Uri.parse(it) in keep }
        pendingFiles = emptyList()
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            clearPickedFiles(uris.toSet())
            val alreadyPersisted = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
            retainedFileGrants += uris.filterNot { it in alreadyPersisted }.mapNotNull { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    uri.toString()
                }.getOrNull()
            }
            pendingFiles = uris.map(Uri::toString)
        }
    }
    var attachmentTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val pickAttachments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val id = attachmentTarget
        attachmentTarget = null
        if (id != null && uris.isNotEmpty()) task {
            check(store.find(id) != null) { "Материал больше недоступен" }
            store.attachFiles(id, readSharedAttachments(context, store, uris).objects())
            "Файлы доступны в материале"
        }
    }
    fun send(a:JSONObject) {runCatching { val file=store.localFile(a)?:error("Файл не найден");val uri=FileProvider.getUriForFile(context,context.packageName+".files",file);context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(a.text("mimeType")).putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Отправить файл")) }.onFailure{message="Не удалось открыть отправку файла"}}
    BackHandler(aiMaterialId == null && (selected != null || reelsOpen)) {
        if (selected != null) closeDetail() else reelsOpen = false
    }
    BackHandler(aiMaterialId == null && selected == null && !reelsOpen && management == null && collection != null && collectionAnalysis == null) {
        openCollection(currentCollection?.settings?.parentId)
    }
    BackHandler(management != null && selected == null && aiMaterialId == null) { management = null; openImportQueue = false }
    BackHandler(aiMaterialId != null, ::returnFromAi)
    fun openSettings() {
        scope.launch { drawerState.open() }
    }
    fun leaveSettings(action: () -> Unit = {}) {
        if (drawerState.targetValue == DrawerValue.Closed) return
        scope.launch { drawerState.close(); action() }
    }
    fun openSystemNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { message = "Откройте настройки уведомлений вручную" }
    }
    @Composable
    fun DetailScreen(id: String, ids: List<String>, foreground: Boolean) {
        val entries = remember(ids, materialById) { ids.mapNotNull(materialById::get) }
        if (entries.isNotEmpty()) stateHolder.SaveableStateProvider("detail:$id") {
            RecoveryDetail(
                entries, id, store, onBack = ::closeDetail,
                onEdit = { editId = it }, onCollection = { collectionItem = it },
                onAnalyze = { id -> aiMaterialId = id },
                onOpenReference = ::openAiMaterial,
                referenceLibrary = all,
                foreground = foreground,
                fromCollection = collection != null && !returnToSearch,
                initialFullscreenPosition = initialFullscreenPosition,
                initialFullscreenPlaying = initialFullscreenPlaying,
                onReturnFullscreenPlayback = if (reelsOpen && initialFullscreenPlaying != null) {
                    { entry, asset, playback -> reelsFullscreenPlayback[videoPlaybackKey(entry.id, asset)] = playback }
                } else null,
                initialMediaAttachment = initialCollectionAttachment,
                onExitInitialFullscreen = ::closeDetail,
                onDelete = { id ->
                    task(onSuccess = {
                        closeDetail()
                        scope.launch {
                            if (snackbar.showSnackbar("Материал удалён", "Отменить",
                                    duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                                task { store.setDeleted(id, false); null }
                            }
                        }
                    }) { store.setDeleted(id, true); null }
                },
                onRetry = { id -> task { store.requestImportRetry(id); null } },
                onSave = { asset ->
                    saveAsset = asset.toString()
                    saveFile.launch(asset.text("displayName").ifBlank { asset.text("fileName") })
                },
                onSend = ::send,
                onSaveLinkedArticle = { url ->
                    linkedArticle = url
                    addOpen = true
                },
                onAttach = { id ->
                    attachmentTarget = id
                    try {
                        pickAttachments.launch(arrayOf("image/*", "video/*"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        attachmentTarget = null
                        message = "Не удалось открыть выбор файлов"
                    }
                },
            )
        } else if (foreground) LaunchedEffect(id) { closeDetail() }
    }
    fun selectCatalogLayout(count: Int, feed: Boolean) {
        columns = count
        feedView = feed
        prefs.edit().putInt("columns", count).putBoolean("feedView", feed).apply()
        layoutOpen = false
    }
    fun openReels() {
        reelsIds = visible.filter { it.isReel() && (it.hiddenMedia.isEmpty() ||
            it.content.any { asset -> asset.text("mimeType").startsWith("video/") }) }.map { it.id }
        stateHolder.removeState("reels")
        reelsFullscreenPlayback.clear()
        layoutOpen = false
        reelsOpen = true
    }
    fun openCatalogFilters(page: String) {
        filterTagsExpanded = false
        filterDraft = materialFilters.copy(
            section = activeSection, formats = materialFilters.formats.filter { it in materialFormats },
            sort = if (materialFilters.oldestFirst) SortOldest else SortNewest,
        )
        sheet = page
    }
    @Composable
    fun CatalogScreen() {
        stateHolder.SaveableStateProvider("catalog") {
            val contextName = "Избранное".takeIf { favoritesOnly }
            LibraryCatalog(catalogEntries, visible, store, source, topic, columns, feedView, materialFilters,
                contextName, query, "$query|$favoritesOnly|$saveRevision", filtering, filterError,
                onAdd = { addOpen = true }, onOpenSettings = ::openSettings,
                onSource = { source = it }, onTopic = {
                    topic = if (topic == it) null else it
                    materialFilters = materialFilters.copy(section = null)
                },
                onFilters = { openCatalogFilters("Фильтры") },
                onLayoutSelect = ::selectCatalogLayout,
                savedTopics = savedTopics,
                illustratedTopics = illustratedTopics,
                projectId = project.id,
                topicCovers = topicCovers,
                illustratedOverrides = illustratedOverrides,
                topicPhotos = topicPhotos,
                onChangeTopicPhoto = { name, uri ->
                    topicPhotos = withContext(Dispatchers.IO) {
                        if (uri == null) topicPhotoPreferences.clear(name) else topicPhotoPreferences.save(name, uri)
                    }
                },
                onChooseTopicCover = ::storeTopicPreset,
                onNewTopic = { newTopicError = null; newTopicOpen = true },
                onTopicSettings = { topicDesignOpen = true },
                topicLabels = topicLabels,
                onClearContext = if (favoritesOnly) ({ favoritesOnly = false }) else null,
                pendingImports = pendingImports,
                onOpenImports = {
                    openImportQueue = true
                    management = LibraryManagement.Imports
                },
                onChooseTopicLabel = { name, label ->
                    val default = if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name
                    topicLabels = if (label.isBlank() || label == default) topicLabels - name else topicLabels + (name to label)
                    prefs.writeTopicLabels(topicLabels)
                },
                onOpen = {
                    detailIds = visible.map(LibraryEntry::id)
                    selectedFromCatalog = true
                    selected = it
                },
                topicSection = activeSection,
                onEditMaterial = { quickEditId = it },
                sourceDisplayMode = sourceDisplayMode,
                sourceIconShape = sourceIconShape,
                onSourceSettings = { sourceAppearanceOpen = true },
            )
        }
    }
    val catalogDestination = when {
        loading || aiMaterialId != null || reelsOpen || management != null || !inCatalog -> OtherLibraryScreen
        selected != null && selectedFromCatalog -> CatalogMaterialScreen(selected!!, detailIds)
        selected == null -> CatalogHomeScreen
        else -> OtherLibraryScreen
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val drawerVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open
    val overlayOpen = searchOpen || addOpen || sheet != null || layoutOpen || sourceAppearanceOpen || topicDesignOpen || newTopicOpen ||
        aiConnectionsOpen || addingProfile || editingProfile != null || showBackup || chooseImportProject ||
        importConflict != null || buildingCarousel ||
        editId != null || quickEditId != null || collectionItem != null || createCollection || editCollectionRule != null ||
        moveCollectionParent != null || coverActions != null || coverEditor != null || message != null
    val settingsSwipeEnabled = !drawerVisible && !loading && selected == null && aiMaterialId == null &&
        !reelsOpen && management == null && !overlayOpen &&
        (inCatalog || (nav == RecoveryDestination.Collections && collection == null))
    RecoveryTheme {
        ModalNavigationDrawer(drawerState = drawerState, gesturesEnabled = drawerState.isOpen, drawerContent = {
            LibrarySettingsDrawer(drawerState, project, profiles, onClose = { leaveSettings() },
                onActivate = { profile -> leaveSettings {
                    runCatching { onActivate(profile) }.onFailure { message = it.message ?: "Не удалось переключить профиль" }
                } },
                onEditProfile = { profile -> leaveSettings { editingProfile = profile.id } },
                onAddProfile = { leaveSettings { addingProfile = true } },
                onLayout = { leaveSettings { layoutOpen = true } },
                onSources = { leaveSettings { sourceAppearanceOpen = true } },
                onTopicDesign = { leaveSettings { topicDesignOpen = true } },
                onAi = { leaveSettings { aiConnectionsOpen = true } },
                onProcessing = { leaveSettings { processingOpen = true } },
                onRecognition = { leaveSettings { recognitionOpen = true } },
                onHistory = { leaveSettings { openImportQueue = false; management = LibraryManagement.Imports } },
                onBackup = { leaveSettings { showBackup = true } },
                onTrash = { leaveSettings { management = LibraryManagement.Trash } },
            )
        }) {
        Scaffold(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (drawerVisible) Modifier.semantics { hideFromAccessibility() }
            else Modifier.openSettingsFromLeftEdge(settingsSwipeEnabled,
                WindowInsets.systemGestures.getLeft(density, layoutDirection), ::openSettings)),
            contentWindowInsets=WindowInsets(0,0,0,0),containerColor=HubPalette.Background,snackbarHost={SnackbarHost(snackbar)},bottomBar={if(selected==null && !reelsOpen && aiMaterialId == null && management == null) {
            Box(Modifier.onSizeChanged { catalogBottomPadding = with(density) { it.height.toDp() } }) {
                RecoveryBottomBar(nav) { destination ->
                    when (destination) {
                        RecoveryDestination.Add -> addOpen = true
                        RecoveryDestination.Search -> openSearch()
                        else -> navLabel = destination.label
                    }
                }
            }
        }}) { inset ->
            SharedTransitionLayout(Modifier.fillMaxSize().padding(
                start = inset.calculateStartPadding(layoutDirection),
                end = inset.calculateEndPadding(layoutDirection),
                top = inset.calculateTopPadding(),
            ).statusBarsPadding()) {
                val shared = this
                val catalogTransition = updateTransition(catalogDestination, label = "Карточка и материал")
                catalogTransition.AnimatedContent(
                    transitionSpec = {
                        if ((initialState == CatalogHomeScreen && targetState is CatalogMaterialScreen) ||
                            (initialState is CatalogMaterialScreen && targetState == CatalogHomeScreen)) {
                            (fadeIn(tween(CoverMotionMs / 2, delayMillis = CoverMotionMs / 2, easing = LinearEasing))
                                togetherWith fadeOut(tween(CoverMotionMs / 2, easing = LinearEasing))).using(null)
                        } else (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    },
                    contentKey = { if (it is CatalogMaterialScreen) it.id else it },
                ) { destination ->
                    val foreground = destination == catalogDestination
                    LaunchedEffect(catalogTransition.isRunning, catalogDestination) {
                        if (!catalogTransition.isRunning && catalogDestination == CatalogHomeScreen &&
                            catalogTransition.currentState == CatalogHomeScreen && catalogTransition.targetState == CatalogHomeScreen) {
                            coverPreview.clear()
                        }
                    }
                    val padding = if (destination == CatalogHomeScreen && !foreground) catalogBottomPadding
                        else inset.calculateBottomPadding()
                    Box(Modifier.fillMaxSize().padding(bottom = padding).consumeWindowInsets(inset)
                        .then(if (foreground) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            })) {
                        if (destination != OtherLibraryScreen &&
                            (foreground || catalogDestination != OtherLibraryScreen)) {
                            val animatedMaterial = (destination as? CatalogMaterialScreen)
                                ?: (catalogTransition.targetState as? CatalogMaterialScreen)
                                ?: (catalogTransition.currentState as? CatalogMaterialScreen)
                            CompositionLocalProvider(LocalCatalogCoverMotion provides CatalogCoverMotion(
                                shared, this@AnimatedContent, animatedMaterial?.id, coverPreview)) {
                                when (destination) {
                                    CatalogHomeScreen -> CatalogScreen()
                                    is CatalogMaterialScreen -> DetailScreen(destination.id, destination.ids, foreground)
                                    OtherLibraryScreen -> Unit
                                }
                            }
                        } else if (foreground) Box(Modifier.fillMaxSize().screenEntrance(
                            if (loading) "loading" else if (aiMaterialId != null) "ai-material"
                            else if (selected != null) "detail" else management?.name ?: nav.label)) {
                            if(loading)Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally){CircularProgressIndicator();Spacer(Modifier.height(12.dp));Text("Восстановление локальной библиотеки…",fontSize=14.sp)}
                            else if (aiMaterialId != null) stateHolder.SaveableStateProvider("ai-center-material:$aiMaterialId") {
                                RecoveryAiCenter(all, store, aiChatSession, materialById[aiMaterialId], ::returnFromAi, ::openAiMaterial)
                            }
                            else if (selected != null) DetailScreen(selected!!, detailIds, foreground = true)
                            else if (reelsOpen) {
                                val entries = remember(reelsIds, materialById) { reelsIds.mapNotNull(materialById::get) }
                                stateHolder.SaveableStateProvider("reels") {
                                    ReelsViewer(entries, store, onClose = { reelsOpen = false },
                                        onDetails = { id -> detailIds = reelsIds; selected = id },
                                        resumedPlayback = reelsFullscreenPlayback,
                                        onPlaybackEnd = { id, asset, playback ->
                                            reelsFullscreenPlayback[videoPlaybackKey(id, asset)] = playback
                                        },
                                        onFullscreen = { id, asset, playback ->
                                            detailIds = reelsIds
                                            initialCollectionAttachment = asset.text("id")
                                            initialFullscreenPosition = playback.positionMs
                                            initialFullscreenPlaying = playback.playing
                                            selected = id
                                        }, onRetry = { id -> task { store.requestImportRetry(id); null } },
                                        onOpenSource = { url ->
                                            val uri = Uri.parse(url)
                                            if (uri.scheme == "https" && instagramPostIdentity(url) != null) {
                                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                                    .onFailure { message = "Не удалось открыть источник" }
                                            }
                                        }, onFrame = { entry, asset, time ->
                                            task {
                                                val file = checkNotNull(store.localFile(asset)) { "Видео недоступно" }
                                                val image = extractVideoFrame(file, time)
                                                try { storeDerivedImage(store, entry.id, asset, image, timeMs = time) }
                                                finally { image.recycle() }
                                                "Кадр сохранён в материале"
                                            }
                                        })
                                }
                            } else if (management == LibraryManagement.Imports) {
                                stateHolder.SaveableStateProvider("import-queue") {
                                    DownloadHistoryScreen(all, store, onBack = { management = null; openImportQueue = false },
                                        openQueueInitially = openImportQueue, onOpen = { id ->
                                        detailIds = listOf(id)
                                        initialCollectionAttachment = null
                                        initialFullscreenPosition = null
                                        initialFullscreenPlaying = null
                                        selected = id
                                    }, onOpenMedia = { id, attachment ->
                                        val openTopic = materialById[id]?.topic
                                        detailIds = catalogEntries.filter { it.topic == openTopic }.map(LibraryEntry::id)
                                            .ifEmpty { listOf(id) }
                                        initialCollectionAttachment = attachment
                                        initialFullscreenPosition = 0L
                                        initialFullscreenPlaying = null
                                        selected = id
                                    }, onSource = { url ->
                                        val uri = Uri.parse(url)
                                        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
                                            message = "Ссылка на источник недоступна"
                                        } else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                            .onFailure { message = "Не удалось открыть источник" }
                                    }, onCancel = { id -> task {
                                        store.cancelPendingImport(id)
                                        null
                                    } }, onRetry = { id -> task { store.requestImportRetry(id); null } })
                                }
                            } else if (management == LibraryManagement.Trash) {
                                val deleted by produceState<Result<List<DeletedMaterial>>?>(null, all, trashReload) {
                                    value = withContext(Dispatchers.IO) { runCatching { store.deletedEntries() } }
                                }
                                LibraryTrashScreen(deleted, onBack = { management = null }, onReload = { trashReload++ },
                                    onRestore = { ids -> task { store.restoreDeleted(ids); null } })
                            } else if (collection != null && collectionAnalysis == collection) {
                                val scopeEntries = remember(collectionEntries, collectionChildren, materialById, analysisIncludesChildren) {
                                    if (analysisIncludesChildren) combinedCollectionEntries(collectionEntries,
                                        collectionChildren[collection].orEmpty(), collectionChildren, materialById) else collectionEntries
                                }
                                RecoveryAiCenter(scopeEntries, store, aiChatSession, onBack = { collectionAnalysis = null },
                                    onOpenSaved = { id -> collectionAnalysis = null; openAiMaterial(id) },
                                    initialMode = AiCenterMode.Research, scopeName = currentCollection?.name)
                            } else if (collection != null) stateHolder.SaveableStateProvider("collection:$collection") {
                                var collectionFolders by rememberSaveable { mutableStateOf(false) }
                                var collectionFilter by rememberSaveable { mutableStateOf(CollectionMediaFilter.All) }
                                CollectionGallery(currentCollection?.name.orEmpty(), collectionEntries, store,
                                    loading = false, error = null, filter = collectionFilter, folders = collectionFolders,
                                    onFilter = { collectionFilter = it }, onFolders = { collectionFolders = it },
                                    onBack = { openCollection(currentCollection?.settings?.parentId) }, onOpen = { id, attachment, ids ->
                                        detailIds = ids
                                        initialCollectionAttachment = attachment
                                        selected = id
                                    }, children = collectionChildren[collection].orEmpty(), collectionsByParent = collectionChildren,
                                    materialById = materialById,
                                    childCounts = collectionChildCounts,
                                    rule = currentCollection?.settings?.rule, onOpenChild = ::openCollection,
                                    onCreateChild = { startCollection(collection) }, onCollectionActions = { coverActions = it },
                                    onAnalyze = { analysisIncludesChildren = !collectionFolders; collectionAnalysis = collection })
                            } else when(nav) {
                                RecoveryDestination.Collections -> stateHolder.SaveableStateProvider("collection-board") {
                                    CollectionBoard(collectionChildren[null].orEmpty(), all.count { it.favorite }, store,
                                        onFavorite = { resetCatalog(); favoritesOnly = true; navLabel = RecoveryDestination.Library.label },
                                        onOpen = ::openCollection, onCreate = { startCollection() }, onEdit = { coverActions = it },
                                        materialById = materialById, childCounts = collectionChildCounts, onSettings = ::openSettings)
                                }
                                RecoveryDestination.Assistant -> stateHolder.SaveableStateProvider("ai-center") {
                                    RecoveryAiCenter(all, store, aiChatSession, onOpenSaved = ::openAiMaterial)
                                }
                                else -> CatalogScreen()
                            }
                        }
                    }
                }
            }
        }
        }
        val profileToEdit = profiles.firstOrNull { it.id == editingProfile }
        if (addingProfile || profileToEdit != null) {
            ProfileNameSheet(profileToEdit, profiles, onDismiss = { addingProfile = false; editingProfile = null }) { name ->
                if (profileToEdit == null) projects.create(name)
                else projects.rename(profileToEdit.id, name).takeIf { it.id == project.id }?.let(onRenameActive)
                profiles = projects.list()
                addingProfile = false
                editingProfile = null
                openSettings()
            }
        }
        if (sourceAppearanceOpen) CatalogSourceAppearanceSheet(sourceDisplayMode, sourceIconShape,
            onClose = { sourceAppearanceOpen = false }, onShape = {
                sourcePreferences.shape = it
                sourceIconShape = it
            }, onSelect = {
                sourcePreferences.mode = it
                sourceDisplayMode = it
            })
        if (aiConnectionsOpen) RecoveryAiSettingsSheet(aiChatSession) { aiConnectionsOpen = false }
        // The system permission can change while the app is in the background.
        LaunchedEffect(processingOpen) {
            if (processingOpen) notificationsAllowed = notificationManager?.areNotificationsEnabled() == true
        }
        if (processingOpen) BackgroundProcessingSheet(
            notifyOnImport = notifyOnImport,
            unmeteredOnly = unmeteredOnly,
            notificationsAllowed = notificationsAllowed,
            pendingImports = pendingImports,
            onNotifyChange = { enabled ->
                notifyOnImport = enabled
                processing.notifyOnImport = enabled
                if (enabled && !notificationsAllowed) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermission.launch("android.permission.POST_NOTIFICATIONS")
                    } else {
                        openSystemNotificationSettings()
                    }
                }
            },
            onUnmeteredChange = { enabled ->
                unmeteredOnly = enabled
                processing.unmeteredOnly = enabled
            },
            onRequestNotifications = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermission.launch("android.permission.POST_NOTIFICATIONS")
                } else {
                    openSystemNotificationSettings()
                }
            },
            onOpenSystemNotifications = ::openSystemNotificationSettings,
            onClose = { processingOpen = false },
        )
        if (recognitionOpen) RecognitionSettingsSheet(
            mode = ocrMode,
            onModeChange = { chosen ->
                ocrMode = chosen
                processing.ocrMode = chosen
            },
            onClose = { recognitionOpen = false },
        )
        if (showBackup) PostActionSheet("Резервная копия и перенос", { showBackup = false }) {
            Text("Текущий проект · ${project.name}", color = HubPalette.Muted)
            Text("В ZIP войдут материалы, файлы, коллекции, заметки и корзина этого профиля. Ключи ИИ не включены. Архив без пароля, храните его в защищённом месте.", color = HubPalette.Muted)
            PostAction("download", "Сохранить копию проекта", ::prepareExport)
            PostAction("folder", "Восстановить или объединить из ZIP") {
                showBackup = false
                chooseImportProject = true
            }
        }
        if (chooseImportProject) LibraryProjectSheet(project, projects.list(), {
            chooseImportProject = false
            stagedArchiveUri = null
        },
            { selectArchive(it) }, onCreate = {
                selectArchive(projects.planNew(it), createNew = true)
            }, importing = true)
        importConflict?.let { report ->
            val internalConflict = report.conflicts.any { it.kind == "archive" }
            val tagConflict = report.conflicts.any { it.kind == "tagPolicy" }
            fun dismissConflict() {
                importConflict = null
                stagedArchiveUri = null
            }
            AlertDialog(onDismissRequest = ::dismissConflict, title = {
                Text(if (tagConflict) "Разные правила тегов" else "В архиве есть разные версии")
            },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (tagConflict) {
                            "В ZIP и проекте «${conflictTarget?.name.orEmpty()}» разные объединения тегов. Можно импортировать материалы с текущими правилами или открыть ZIP в новом проекте."
                        } else if (internalConflict) {
                            "ZIP содержит разные версии одного материала. Сохраните его версии в отдельных архивах из исходной библиотеки."
                        } else {
                            "В проекте «${conflictTarget?.name.orEmpty()}» обнаружены различия (${report.conflicts.size}). " +
                                "Выберите отдельный проект, чтобы открыть архив целиком."
                        })
                        report.conflicts.take(3).forEach { conflict ->
                            if (conflict.title.isNotBlank()) Text(conflict.title, fontWeight = FontWeight.Medium)
                        }
                    }
                },
                confirmButton = {
                    if (tagConflict) TextButton(onClick = {
                        val uri = stagedArchiveUri
                        val target = conflictTarget
                        importConflict = null
                        if (uri != null && target != null) importArchive(uri, target, keepLocalTagRules = true)
                    }) { Text("Оставить текущие правила") }
                    else if (internalConflict) TextButton(onClick = ::dismissConflict) { Text("Закрыть") }
                    else TextButton(onClick = { importConflict = null; chooseImportProject = true }) { Text("Выбрать проект") }
                },
                dismissButton = {
                    if (tagConflict) TextButton(onClick = { importConflict = null; chooseImportProject = true }) { Text("Выбрать проект") }
                    else if (!internalConflict) TextButton(onClick = ::dismissConflict) { Text("Закрыть") }
                })
        }
        if (importingArchive) AlertDialog(onDismissRequest = {}, title = { Text("Проверяем и объединяем архив") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
        if (preparingArchive) AlertDialog(onDismissRequest = {}, title = { Text("Проверяем материалы для экспорта") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
        if (searchOpen) stateHolder.SaveableStateProvider("search") {
            val searchTopic = topic.takeIf { inCatalog }
            val scope = remember(currentCollection, collectionEntries, collectionChildren, materialById, searchTopic, activeSection, catalogEntries) {
                val selectedCollection = currentCollection
                when {
                    selectedCollection != null -> {
                        val within = combinedCollectionEntries(collectionEntries, collectionChildren[selectedCollection.id].orEmpty(),
                            collectionChildren, materialById).mapTo(hashSetOf(), LibraryEntry::id)
                        SearchScope(selectedCollection.name, within)
                    }
                    searchTopic != null -> SearchScope(activeSection?.takeUnless { it == UnassignedSection } ?: searchTopic,
                        catalogEntries.asSequence().filter { it.topic == searchTopic && matchesTopicSection(it, activeSection) }
                            .map(LibraryEntry::id).toSet())
                    else -> null
                }
            }
            LibrarySearchSheet(query.takeIf { inCatalog }.orEmpty(), searchResume, all, store,
                onClose = { searchOpen = false },
                onApply = { value ->
                    val savedSort = materialFilters.sort
                    resetCatalog()
                    materialFilters = materialFilters.copy(sort = savedSort)
                    query = value
                    searchOpen = false
                    navLabel = RecoveryDestination.Library.label
                },
                onOpen = { entry, hits ->
                    searchOpen = false
                    returnToSearch = true
                    detailIds = searchNavigationWindow(hits, entry)
                    selected = entry.id
                },
                onImportUrl = { url ->
                    searchOpen = false
                    linkedArticle = url
                    addOpen = true
                },
                currentScope = scope,
                history = recentSearches,
            )
        }
        if (layoutOpen) CatalogLayoutSheet(columns, feedView, onClose = { layoutOpen = false },
            onReels = { openReels() }, onSelect = ::selectCatalogLayout)
        if (topicDesignOpen) TopicDesignSheet(illustratedTopics, onClose = { topicDesignOpen = false }) { illustrated ->
            illustratedTopics = illustrated
            prefs.edit().putBoolean("illustrated-topics", illustrated).apply()
            topicDesignOpen = false
        }
        if (newTopicOpen) CatalogTopicNameSheet(availableTopics, onClose = { newTopicOpen = false },
            busy = savingNewTopic, error = newTopicError) { name, cover, photo ->
            savingNewTopic = true
            newTopicError = null
            scope.launch {
                try {
                    if (photo != null) {
                        val existingTopics = savedTopics.toSet()
                        topicPhotos = withContext(Dispatchers.IO) {
                            topicPhotoPreferences.save(name, photo, namedTopics = existingTopics)
                        }
                    }
                    if (cover != null) storeTopicPreset(name, cover)
                    savedTopics = (savedTopics + name).distinct()
                    prefs.edit().putStringSet("named-topics", savedTopics.toSet()).apply()
                    topic = name
                    materialFilters = materialFilters.copy(section = null)
                    newTopicOpen = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    newTopicError = "Не удалось открыть изображение. Выберите другой файл."
                } finally {
                    savingNewTopic = false
                }
            }
        }
        if (addOpen) AddMaterialSheet(
            share = pendingShare,
            linkedArticle = linkedArticle,
            store = store,
            collections = collections,
            initialCollection = currentCollection?.takeIf { it.settings.rule == null }?.id,
            initialTopic = topic.takeIf { inCatalog && pendingShare == null && linkedArticle == null },
            initialSection = activeSection?.takeIf { inCatalog && it.isNotBlank() && pendingShare == null && linkedArticle == null },
            pickedFiles = pendingFiles,
            availableTopics = assignableTopics,
            availableTags = remember(catalogEntries, tagAliases) { alphabeticalTags(tagAliases.display(catalogEntries.flatMap { it.tags })) },
            onDismiss = {
                addOpen = false; linkedArticle = null; clearPickedFiles(); onShareHandled()
            },
            onFiles = { pickFiles.launch(arrayOf("image/*", "video/*", "application/pdf")) },
            onBuildCarousel = {
                addOpen = false
                organizationError = null
                buildingCarousel = true
            },
            onSaved = { ids, attachmentError, destination ->
                addOpen = false
                linkedArticle = null
                clearPickedFiles()
                onShareHandled()
                if (destination == SaveDestination.Collections) openCollection(null)
                else {
                    resetCatalog()
                    navLabel = RecoveryDestination.Library.label
                    saveRevision++
                }
                searchOpen = false
                returnToSearch = false
                selectedFromCatalog = false
                selected = null
                initialCollectionAttachment = null
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val location = if (destination == SaveDestination.Collections) "В коллекциях" else "В темах"
                    val confirmation = "$location · ${materialCount(ids.size)}"
                    val result = snackbar.showSnackbar(attachmentError ?: confirmation, actionLabel = "Открыть",
                        duration = SnackbarDuration.Long)
                    if (result == SnackbarResult.ActionPerformed) {
                        detailIds = ids
                        selected = ids.first()
                    }
                }
            },
        )
        fun closeFilters() {
            filterTagsExpanded = false
            sheet = null
        }
        when (sheet) {
            "Фильтры" -> {
                val count = remember(filterScope, filterDraft, tagAliases) {
                    filterDraft.matching(filterScope, tagAliases).size
                }
                MaterialFiltersSheet(
                    filterDraft,
                    scopeLabel = listOfNotNull(topic?.let { topicLabels[it] ?: if (it == "Без темы") "Входящие" else it },
                        catalogSourceLabel(source).takeIf { source != ALL_CATALOG_SOURCES },
                        "Избранное".takeIf { favoritesOnly },
                        normalizedQuery.takeIf(String::isNotBlank)?.let { "«$it»" },
                    ).joinToString(" · "),
                    count = count.takeUnless { filtering || filterError != null },
                    scopedEntries = filterScope, aliases = tagAliases,
                    tagsExpanded = filterTagsExpanded,
                    onToggleTags = { filterTagsExpanded = !filterTagsExpanded },
                    onRenameTag = { old, new ->
                        task { store.mergeTagsAsAliases(listOf(old), new); "Тег обновлён" }
                    },
                    onResetCatalog = { resetCatalog(); closeFilters() },
                    hasSections = eligibleTopic != null,
                    onChange = { filterDraft = it },
                    onOpen = { sheet = it },
                    onApply = { materialFilters = filterDraft; closeFilters() },
                    onClose = ::closeFilters,
                )
            }
            "Разделы" -> if (eligibleTopic != null) {
                TopicSectionsSheet(eligibleTopic, sections, filterDraft.section, { sheet = "Фильтры" },
                    onFilter = {
                        filterDraft = filterDraft.copy(section = it)
                        sheet = "Фильтры"
                    }, onEdit = {
                        editingSection = it
                        organizationError = null
                        sheet = "Редактор раздела"
                    })
            }
            "Редактор раздела" -> if (eligibleTopic != null) {
                TopicSectionEditor(eligibleTopic, editingSection, topicEntries, organizing, organizationError,
                    onClose = { sheet = "Разделы" }) { name, ids ->
                    if (!organizing) {
                        organizing = true
                        organizationError = null
                        scope.launch {
                            try {
                                val saved = withContext(Dispatchers.IO) { store.saveTopicSection(eligibleTopic, name, ids, editingSection) }
                                filterDraft = filterDraft.copy(section = saved.takeIf { ids.isNotEmpty() })
                                sheet = "Фильтры"
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { organizationError = e.message ?: "Не удалось сохранить раздел" }
                            finally { organizing = false }
                        }
                    }
                }
            }
            "Управление тегами" -> TagManager(catalogEntries, store) { sheet = "Фильтры" }
        }
        if (buildingCarousel) {
            PhotoCarouselSheet(all, store, eligibleTopic.takeIf { inCatalog },
                activeSection?.takeIf { inCatalog && it.isNotBlank() }, organizing, organizationError,
                onClose = { buildingCarousel = false }, onSave = { photos, title, saveTopic, saveSection ->
                    if (!organizing) {
                        organizing = true
                        organizationError = null
                        scope.launch {
                            try {
                                val id = withContext(Dispatchers.IO) { store.savePhotoCarousel(photos, title, saveTopic, saveSection) }
                                buildingCarousel = false
                                resetCatalog()
                                navLabel = RecoveryDestination.Library.label
                                topic = saveTopic
                                materialFilters = materialFilters.copy(section = saveSection)
                                val ids = store.entries.value.filter { !it.collectionOnly &&
                                    (saveTopic == null || it.topic == saveTopic) && matchesTopicSection(it, saveSection) }
                                    .sortedByDescending { it.savedAt }.map { it.id }
                                detailIds = (listOf(id) + ids).distinct()
                                selected = id
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { organizationError = e.message ?: "Не удалось сохранить карусель" }
                            finally { organizing = false }
                        }
                    }
                })
        }
        quickEditId?.let { id ->
            materialById[id]?.let { entry ->
                MaterialTopicSheet(entry, catalogEntries, savingQuickEdit, onClose = { quickEditId = null },
                    savedTopics = assignableTopics, editTitle = true) { title, organization ->
                    if (!savingQuickEdit) {
                        savingQuickEdit = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.updateMaterialMetadata(id, title, organization) }
                                quickEditId = null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = e.message?.take(250) ?: "Не удалось сохранить материал"
                            } finally {
                                savingQuickEdit = false
                            }
                        }
                    }
                }
            }
        }
        editId?.let { id ->
            all.find { it.id == id }?.let { entry ->
                MaterialEditor(entry, onDismiss = { editId = null }, onSave = { title, note, newTopic, newTags ->
                    task(onSuccess = { editId = null }) {
                        store.edit(id) { record ->
                            note?.let { record.put("note", it) }
                            title?.let { record.put("title", it).put("recoveryTitleOrigin", "user") }
                            newTopic?.let { record.put("topic", it).put("recoveryTopicEdited", true) }
                            newTags?.let { record.put("tags", JSONArray(it)).put("recoveryTagsEdited", true) }
                        }
                        null
                    }
                })
            }
        }
        collections.firstOrNull { it.id == coverActions }?.let { item ->
            val peers = collectionChildren[item.settings.parentId].orEmpty().filter { it.settings.pinned == item.settings.pinned }
            val position = peers.indexOf(item)
            PostActionSheet(item.name, { coverActions = null }) {
                PostAction("image", "Изменить обложку") { coverActions = null; coverEditor = item.id }
                PostAction("pin", if (item.settings.pinned) "Открепить" else "Закрепить") {
                    coverActions = null
                    task { store.setCollectionPinned(item.id, !item.settings.pinned); null }
                }
                if (position > 0) PostAction("up", "Выше в списке") {
                    coverActions = null
                    task { store.moveCollection(item.id, -1); null }
                }
                if (position in 0 until peers.lastIndex) PostAction("down", "Ниже в списке") {
                    coverActions = null
                    task { store.moveCollection(item.id, 1); null }
                }
                PostAction("folder", "Переместить в коллекцию") { coverActions = null; moveCollectionParent = item.id }
                PostAction("add", "Создать вложенную коллекцию") { coverActions = null; startCollection(item.id) }
                if (item.settings.rule != null) PostAction("tune", "Изменить правила") {
                    coverActions = null; editCollectionRule = item.id
                }
            }
        }
        collections.firstOrNull { it.id == coverEditor }?.let { item ->
            CollectionCoverEditor(item, store, item.visibleMembers.mapNotNull(materialById::get)) { coverEditor = null }
        }
        if (createCollection) {
            CollectionForm(store, all, collections, collectionParent, collectionMaterial, editing = null,
                selectedCollections = draftCollectionSelection.toSet(), shownCollections = draftCollectionDestinations.toSet()) {
                createCollection = false
                collectionMaterial = null
                collectionParent = null
            }
        }
        collectionsById[editCollectionRule]?.let { item ->
            CollectionForm(store, all, collections, item.settings.parentId, null, item) { editCollectionRule = null }
        }
        collectionsById[moveCollectionParent]?.let { item ->
            fun move(parent: String?) {
                moveCollectionParent = null
                task { store.setCollectionParent(item.id, parent); null }
            }
            val unavailable = buildSet {
                val pending = ArrayDeque(listOf(item.id))
                while (pending.isNotEmpty()) {
                    val id = pending.removeFirst()
                    if (add(id)) collectionChildren[id].orEmpty().forEach { pending.add(it.id) }
                }
            }
            PostActionSheet("Куда переместить", { moveCollectionParent = null }) {
                if (item.settings.parentId != null) PostAction("folder", "Мои коллекции") { move(null) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(collections.filter { it.id !in unavailable && it.id != item.settings.parentId }, key = { it.id }) { parent ->
                        PostAction("folder", collectionPath(parent, collectionsById)) { move(parent.id) }
                    }
                }
            }
        }
        collectionItem?.let { id ->
            var chosen by rememberSaveable(id) { mutableStateOf<List<String>?>(null) }
            var updating by remember(id) { mutableStateOf(false) }
            val destinations = collections.filter { it.settings.rule == null }
            LaunchedEffect(id) {
                if (chosen == null) chosen = withContext(Dispatchers.IO) { store.collectionsFor(id).toList() }
            }
            PostActionSheet("В коллекцию", { collectionItem = null }, busy = updating) {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(destinations, key = { it.id }) { entry ->
                        CollectionCheck(collectionPath(entry, collectionsById), entry.id in chosen.orEmpty(),
                            chosen != null && !updating) { checked ->
                            val current = chosen.orEmpty()
                            chosen = if (checked) current + entry.id else current - entry.id
                        }
                    }
                }
                if (destinations.isNotEmpty()) PostAction("check", "Сохранить выбор") {
                    if (chosen != null && !updating) {
                        updating = true
                        scope.launch {
                            try {
                                val shown = destinations.mapTo(hashSetOf(), LibraryCollection::id)
                                withContext(Dispatchers.IO) { store.setMaterialCollections(id, chosen.orEmpty().toSet().intersect(shown), shown) }
                                collectionItem = null
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { message = "Не удалось обновить коллекции" }
                            finally { updating = false }
                        }
                    }
                }
                PostAction("add", "Новая коллекция") {
                    if (!updating) {
                        collectionItem = null
                        val readyDestinations = if (chosen == null) emptyList() else destinations.map(LibraryCollection::id)
                        startCollection(collection, id, chosen.orEmpty(), readyDestinations)
                    }
                }
            }
        }
        message?.let{text->AlertDialog(onDismissRequest={message=null},title={Text("Результат операции")},text={Text(text)},confirmButton={TextButton(onClick={message=null}){Text("Понятно")}})}
    }
}

internal fun sharedPayloadText(intent: Intent?): String {
    if (intent == null) return ""
    return buildList {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(::add)
        intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.let { html ->
            val document = org.jsoup.Jsoup.parseBodyFragment(html)
            add(document.text())
            addAll(document.select("a[href]").eachAttr("href"))
        }
        intent.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString()?.let(::add)
        intent.data?.takeIf { it.scheme in setOf("https", "http") }?.toString()?.let(::add)
        intent.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) {
                clip.getItemAt(index).text?.toString()?.let(::add)
                clip.getItemAt(index).uri?.takeIf { it.scheme in setOf("https", "http") }?.toString()?.let(::add)
            }
        }
    }.filter { it.isNotBlank() }.distinct().joinToString("\n")
}

@Composable private fun AddMaterialSheet(
    share: Intent?,
    linkedArticle: String?,
    store: LibraryStore,
    availableTopics: List<String>,
    availableTags: List<String>,
    collections: List<LibraryCollection>,
    initialCollection: String?,
    initialTopic: String?,
    initialSection: String?,
    pickedFiles: List<String>,
    onDismiss: () -> Unit,
    onFiles: () -> Unit,
    onBuildCarousel: () -> Unit,
    onSaved: (List<String>, String?, SaveDestination) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sharedText = remember(share) { sharedPayloadText(share) }
    val sharedLinks = remember(sharedText) { importLinksFromText(sharedText) }
    var value by rememberSaveable(share, linkedArticle) { mutableStateOf(linkedArticle ?: sharedLinks.joinToString("\n")) }
    var linkFormOpen by rememberSaveable(share, linkedArticle) { mutableStateOf(share != null || linkedArticle != null) }
    val formOpen = linkFormOpen || pickedFiles.isNotEmpty()
    var destination by rememberSaveable(share) { mutableStateOf(SaveDestination.Topics) }
    var collectionIds by rememberSaveable(initialCollection, share) { mutableStateOf(listOfNotNull(initialCollection)) }
    var collectionName by rememberSaveable(share) { mutableStateOf("") }
    var newCollection by rememberSaveable(share) { mutableStateOf(false) }
    var railRoute by rememberSaveable(share) { mutableStateOf<String?>(null) }
    // The rail outlives the process, so it is stored as the route of its
    // section; the sheet itself works with the typed section.
    val rail = remember(railRoute) { OrganizationSection.ofRoute(railRoute) }
    var topic by rememberSaveable(share, initialTopic) { mutableStateOf(initialTopic) }
    var tags by rememberSaveable(share) { mutableStateOf(emptyList<String>()) }
    var newTag by rememberSaveable(share) { mutableStateOf(false) }
    var tagText by rememberSaveable(share) { mutableStateOf("") }
    var saving by remember(share) { mutableStateOf(false) }
    var saveError by remember(share) { mutableStateOf<String?>(null) }
    val links = remember(value) { importLinksFromText(value) }
    val inputError = when {
        links.size > MAX_LINKS_PER_SAVE -> "Максимум $MAX_LINKS_PER_SAVE ссылок за раз"
        value.isNotBlank() && links.isEmpty() -> "Вставьте полную ссылку с https:// или http://"
        else -> null
    }
    val uris = remember(share, pickedFiles) {
        (if (share == null) emptyList() else buildList {
            when (share.action) {
                Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(share, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
                Intent.ACTION_SEND_MULTIPLE -> addAll(
                    IntentCompat.getParcelableArrayListExtra(share, Intent.EXTRA_STREAM, Uri::class.java).orEmpty(),
                )
            }
            share.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(::add)
            }
        }).plus(pickedFiles.map(Uri::parse)).filter { it.scheme in setOf("content", "file") }.distinct()
    }
    val sharedBody = sharedText.takeIf { it.isNotBlank() && sharedLinks.isEmpty() }
    val draftTopic = remember(links, sharedText, sharedLinks) {
        when (links.size) {
            0 -> sharedBody?.let { organizeLink("", sharedCaption = it).topic }
            1 -> organizeLink(links.single(), sharedCaption = sharedText.takeIf { sharedLinks.size == 1 &&
                canonicalUrl(sharedLinks.single()) == canonicalUrl(links.single()) }.orEmpty()).topic
            else -> null
        }
    }
    RecoverySheet(onDismiss = onDismiss, busy = saving, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecoverySheetHeader("Добавить материал", "Закрыть добавление", onDismiss, saving)
            if (!formOpen) {
                Button(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("paste-link"),
                    onClick = {
                        val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
                        val copied = buildList {
                            if (clip != null) for (index in 0 until clip.itemCount) {
                                val item = clip.getItemAt(index)
                                item.text?.toString()?.let(::add)
                                item.uri?.toString()?.let(::add)
                            }
                        }.joinToString("\n")
                        value = importLinksFromText(copied).joinToString("\n")
                        linkFormOpen = true
                    },
                ) {
                    Glyph("clipboard", androidx.compose.material3.MaterialTheme.colorScheme.onPrimary, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Вставить ссылку")
                }
                OutlinedButton(enabled = !saving, onClick = onFiles, modifier = Modifier.fillMaxWidth()) {
                    Text("Выбрать файлы на устройстве")
                }
                OutlinedButton(enabled = !saving, onClick = onBuildCarousel, modifier = Modifier.fillMaxWidth()) {
                    Text("Собрать карусель из библиотеки")
                }
                return@Column
            }
            if (linkFormOpen && (share == null || sharedLinks.isNotEmpty() || uris.isEmpty() && sharedBody == null)) OutlinedTextField(value, { value = it; saveError = null }, label = { Text("Ссылка") },
                placeholder = { Text("Введите одну или несколько ссылок") },
                modifier = Modifier.fillMaxWidth(), enabled = !saving, maxLines = 4,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), isError = inputError != null)
            if (uris.isNotEmpty()) Text("Передано файлов: ${uris.size}", color = HubPalette.Muted)
            sharedBody?.let { Text(it, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            if (links.isNotEmpty()) {
                val sourceLabel = if (links.size == 1) Uri.parse(links.single()).host.orEmpty().removePrefix("www.")
                    else "Найдено ссылок: ${links.size}"
                Text(sourceLabel, fontSize = 13.sp, color = HubPalette.Muted)
            }
            Text("Сохранить в", fontWeight = FontWeight.SemiBold)
            SaveDestinationSelector(destination, !saving) { choice ->
                destination = choice
                if (choice == SaveDestination.Topics && rail == OrganizationSection.Collection) railRoute = null
            }
            val destinations = collections.filter { it.settings.rule == null }
            val byId = collections.associateBy(LibraryCollection::id)
            val generalTarget = remember(collections) { generalCollectionTarget(collections) }
            val activeCollections = collectionIds.intersect(destinations.mapTo(hashSetOf(), LibraryCollection::id))
            val targetCount = activeCollections.size + if (newCollection) 1 else 0
            val targetLabel = when (targetCount) {
                0 -> generalTarget.first
                1 -> if (newCollection) collectionName.ifBlank { "Новая коллекция" }
                    else activeCollections.firstNotNullOf { byId[it]?.name }
                else -> "Выбрано коллекций · $targetCount"
            }
            val automatic = draftTopic?.let { "Автоматически · $it" } ?: "Автоматически"
            fun toggle(section: OrganizationSection) { railRoute = if (rail == section) null else section.route }
            val inheritedSection = initialSection.takeIf { topic == initialTopic }
            val topicSummary = listOfNotNull(topic, inheritedSection).joinToString(" · ").ifBlank { automatic }
            OrganizationRail("folder", "Выбрать тему", topicSummary, rail == OrganizationSection.Topic, !saving, { toggle(OrganizationSection.Topic) }) {
                TopicChoices(availableTopics, topic, !saving) { topic = it }
            }
            if (destination == SaveDestination.Collections) {
                OrganizationRail("folder", "Выбрать коллекцию", targetLabel, rail == OrganizationSection.Collection, !saving, { toggle(OrganizationSection.Collection) }) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().testTag("organization-collections")) {
                        item { CompactChip("Новая коллекция", newCollection) { if (!saving) newCollection = !newCollection } }
                        item { CompactChip(generalTarget.first, targetCount == 0 ||
                                (targetCount == 1 && generalTarget.second?.id in activeCollections)) {
                            if (!saving) { collectionIds = emptyList(); newCollection = false }
                        } }
                        items(destinations.filterNot { it.id == generalTarget.second?.id }, key = LibraryCollection::id) { item ->
                            CompactChip(collectionPath(item, byId), item.id in activeCollections) {
                                if (!saving) collectionIds = if (item.id in activeCollections) collectionIds - item.id else collectionIds + item.id
                            }
                        }
                    }
                    if (newCollection) OutlinedTextField(collectionName, { collectionName = it.take(120) },
                        Modifier.fillMaxWidth(), label = { Text("Название коллекции") }, singleLine = true, enabled = !saving)
                }
            }
            OrganizationRail("tag", "Выбрать тег", tags.joinToString(", ").ifBlank { "Автоматически" }, rail == OrganizationSection.Tags, !saving, { toggle(OrganizationSection.Tags) }) {
                val options = remember(tags, availableTags) { alphabeticalTags(tags + availableTags) }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth().testTag("organization-tags")) {
                    item { CompactChip("Новый тег", newTag, "add") { if (!saving) newTag = !newTag } }
                    items(options) { tag ->
                        val marked = tags.any { it.equals(tag, ignoreCase = true) }
                        CompactChip(tag, marked, dense = true) {
                            if (!saving) tags = if (marked) tags.filterNot { it.equals(tag, ignoreCase = true) } else cleanTags(tags + tag)
                        }
                    }
                }
                if (newTag) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(tagText, { tagText = it.take(80) }, Modifier.weight(1f), label = { Text("Название тега") },
                        enabled = !saving, singleLine = true)
                    TextButton(enabled = !saving && cleanTags(listOf(tagText)).isNotEmpty(), onClick = {
                        tags = cleanTags(tags + tagText); tagText = ""; newTag = false
                    }) { Text("Добавить тег") }
                }
            }
            val organization = SaveOrganization(destination, topic, cleanTags(tags + if (newTag) listOf(tagText) else emptyList()),
                if (destination == SaveDestination.Collections) activeCollections else emptySet(),
                collectionName.trim().takeIf { newCollection && destination == SaveDestination.Collections })
            (inputError ?: saveError)?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
            Button(enabled = !saving && inputError == null && (links.isNotEmpty() || uris.isNotEmpty() || sharedBody != null) &&
                (organization.newCollection == null || organization.newCollection.isNotBlank()),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                    saving = true
                    saveError = null
                    scope.launch {
                        val selectedTopic = organization.topic
                        val selectedTags = organization.tags
                        val (ids, attachmentError) = try {
                            withContext(Dispatchers.IO) {
                                val newName = organization.newCollection
                                val saved = if (links.isEmpty()) emptyList() else
                                    store.saveLinks(links, selectedTopic, selectedTags, sharedText,
                                        newCollectionName = newName, retryIncomplete = true, collectionIds = organization.collections,
                                        generalCollection = organization.generalCollection, topicSection = inheritedSection)
                                if (saved.isEmpty()) {
                                    val attachments = readSharedAttachments(context, store, uris, share?.type)
                                    listOf(store.saveSharedContent(sharedBody.orEmpty(), attachments, selectedTopic,
                                        selectedTags, newCollectionName = newName, collectionIds = organization.collections,
                                        generalCollection = organization.generalCollection, topicSection = inheritedSection)) to null
                                } else if (uris.isEmpty()) saved to null else {
                                    try {
                                        val attachments = readSharedAttachments(context, store, uris, share?.type)
                                        val origin = links.singleOrNull()?.takeIf(::canAssociateSharedMedia)
                                        val id = if (origin != null) {
                                            saved.single().also { store.attachFiles(it, attachments.objects()) }
                                        } else {
                                            store.saveSharedContent(sharedText, attachments, selectedTopic, selectedTags,
                                                newCollectionName = newName, collectionIds = organization.collections,
                                                generalCollection = organization.generalCollection, topicSection = inheritedSection)
                                        }
                                        (saved + id).distinct() to null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        saved to "Ссылки сохранены. Вложения недоступны"
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            saveError = e.message ?: "Сохранить не удалось"
                            return@launch
                        } finally {
                            saving = false
                        }
                        onSaved(ids, attachmentError, organization.destination)
                    }
                }) {
                if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text("Сохранить")
            }
        }
    }
}
internal fun readSharedAttachments(
    context: android.content.Context,
    store: LibraryStore,
    uris: List<Uri>,
    mimeHint: String? = null,
): JSONArray {
    require(uris.size<=40){"Можно добавить до 40 файлов за раз"}
    val arrays=JSONArray()
    for(uri in uris) {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.substringAfterLast('/')?.substringAfterLast('\\')?.take(160).orEmpty()
        val extension = displayName.substringAfterLast('.', "").lowercase()
        val types = MimeTypeMap.getSingleton()
        val mime = sequenceOf(resolver.getType(uri), types.getMimeTypeFromExtension(extension), mimeHint)
            .filterNotNull().firstOrNull {
                !it.endsWith("/*") && (it.startsWith("image/") || it.startsWith("video/") || it == "application/pdf")
            } ?: error("Формат файла не поддерживается")
        val tmp = File(store.mediaRoot, ".incoming-${UUID.randomUUID()}")
        try {
            resolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(tmp).use { out ->
                    copyBounded(input, out, 64L * 1024 * 1024)
                    out.fd.sync()
                }
            } ?: error("Нет доступа к файлу")
            require(tmp.length() > 0) { "Файл пуст" }
            val sha = hash(tmp)
            val suffix = types.getExtensionFromMimeType(mime) ?: "bin"
            val attachment = JSONObject().put("id", UUID.randomUUID().toString()).put("fileName", "$sha.$suffix")
                .put("displayName", displayName)
                .put("mimeType", mime).put("sha256", sha).put("byteSize", tmp.length()).put("role", "CONTENT")
            if(mime.startsWith("image/")) {
                val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true};android.graphics.BitmapFactory.decodeFile(tmp.path,bounds)
                require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=100_000_000L){"Изображение повреждено или слишком велико"}
                attachment.put("width",bounds.outWidth).put("height",bounds.outHeight)
            }
            if(mime=="application/pdf")require(tmp.inputStream().use{input->val bytes=ByteArray(5);input.read(bytes)==5&&String(bytes,Charsets.US_ASCII)=="%PDF-"}){"Файл не является PDF"}
            if(mime.startsWith("video/")) {
                val retriever=android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(tmp.path)
                    val w=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                    val h=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                    val rotation=retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?:0
                    if(w!=null&&h!=null)attachment.put("width",if(rotation in setOf(90,270))h else w).put("height",if(rotation in setOf(90,270))w else h)
                    retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let{attachment.put("durationMs",it)}
                }catch(_:RuntimeException){ /* Original bytes remain available for the platform player. */ }finally{retriever.release()}
            }
            val target = File(store.mediaRoot, sha)
            if (target.exists()) require(hash(target) == sha) { "Сохранённый файл повреждён" }
            else require(tmp.renameTo(target)) { "Не удалось переместить файл в библиотеку" }
            arrays.put(attachment)
        }finally{tmp.delete()}
    }
    return arrays
}
