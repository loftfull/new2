@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.inspira.app.recovery

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.Serializable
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
private data class CatalogMaterialScreen(val id: String, val ids: List<String>, val readerKey: String) : CatalogMotionDestination

private data class ReaderReturn(
    val initialId: String,
    val ids: List<String>,
    val token: String?,
    val attachment: String?,
    val fromCatalog: Boolean,
) : Serializable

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
    LaunchedEffect(store) { store.aiJobs.restoreLocalJobs(context.applicationContext) }
    val fileJobs by store.fileJobs.collectAsState()
    val pendingImportCount = remember(all, fileJobs) {
        all.pendingPublicationImports().size + fileJobs.count(ImportFileJob::pending)
    }
    val tagAliases by store.tagAliases.collectAsState()
    val hiddenLegacyTags by store.hiddenLegacyTagKeys.collectAsState()
    val tagCatalog by store.tagCatalog.collectAsState()
    val relatedIndex by produceState<RelatedMaterials?>(null, all, tagAliases, hiddenLegacyTags) {
        value = withContext(Dispatchers.Default) { RelatedMaterials(all, tagAliases, hiddenLegacyTags) }
    }
    val prefs = remember(context, project.id) { topicCatalogPreferences(context, project.id) }
    val aiChatSession = rememberRecoveryAiChatSession(project.id)
    var loading by remember{mutableStateOf(true)}
    var nav by rememberSaveable{mutableStateOf("Библиотека")};var selected by rememberSaveable{mutableStateOf<String?>(null)}
    var detailIds by rememberSaveable{mutableStateOf(listOf<String>())}
    var readerHistory by rememberSaveable { mutableStateOf(arrayListOf<ReaderReturn>()) }
    var readerToken by rememberSaveable { mutableStateOf<String?>(null) }
    var initialCollectionAttachment by rememberSaveable { mutableStateOf<String?>(null) }
    var aiMaterialId by rememberSaveable { mutableStateOf<String?>(null) }
    var aiMaterialAttachment by rememberSaveable { mutableStateOf<String?>(null) }
    var aiMaterialPage by rememberSaveable { mutableIntStateOf(0) }
    var aiPdfOpenRequest by rememberSaveable { mutableIntStateOf(0) }
    var materialQuestion by remember { mutableStateOf("") }
    var aiMaterialAction by rememberSaveable { mutableStateOf<MaterialAiAction?>(null) }
    var contextualAi by rememberSaveable { mutableStateOf(false) }
    var management by rememberSaveable { mutableStateOf<LibraryManagement?>(null) }
    var trashReload by remember { mutableIntStateOf(0) }
    var initialFullscreenPosition by rememberSaveable { mutableStateOf<Long?>(null) }
    var initialFullscreenPlayback by rememberSaveable { mutableStateOf<VideoPlayback?>(null) }
    var collectionVideoSequence by rememberSaveable { mutableStateOf(false) }
    val reelsFullscreenPlayback = rememberVideoPlaybackHistory()
    var selectedSource by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedSources = listOfNotNull(selectedSource)
    var topic by rememberSaveable{mutableStateOf<String?>(null)}
    var materialFilters by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var searchTagScope by rememberSaveable { mutableStateOf<String?>(null) }
    val filterDate = rememberFilterDate()
    var editingSection by rememberSaveable { mutableStateOf<String?>(null) }
    var buildingCarousel by rememberSaveable { mutableStateOf(false) }
    var noteEditorId by rememberSaveable { mutableStateOf<String?>(null) }
    var newNoteFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var quickNoteFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val noteEditorOpen = noteEditorId != null || newNoteFolder != null
    var organizing by remember { mutableStateOf(false) }
    var organizationError by remember { mutableStateOf<String?>(null) }
    val savedLayout = remember(prefs) { CatalogLayout.selected(prefs.getInt("columns", AutomaticCatalogColumns), prefs.getBoolean("feedView", false)) }
    var catalogLayout by rememberSaveable { mutableStateOf(savedLayout) }
    var regularLayout by rememberSaveable {
        mutableStateOf(CatalogLayout.entries.firstOrNull {
            it != CatalogLayout.Project && it.name == prefs.getString("regular-catalog-layout", null)
        } ?: savedLayout.takeUnless { it == CatalogLayout.Project } ?: CatalogLayout.Automatic)
    }
    var regularSelection by rememberSaveable { mutableStateOf<CatalogFiltersSnapshot?>(null) }
    var projectSelection by rememberSaveable { mutableStateOf<CatalogFiltersSnapshot?>(null) }
    val columns = catalogLayout.columns
    val feedView = catalogLayout == CatalogLayout.Feed
    val projectView = catalogLayout == CatalogLayout.Project
    var query by rememberSaveable { mutableStateOf("") }
    var openCollectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var recentCollectionsOpen by rememberSaveable { mutableStateOf(false) }
    var recentCollectionRoot by rememberSaveable { mutableStateOf<String?>(null) }
    var recentCollections by remember { mutableStateOf(prefs.getString("recent-collection-ids", "").orEmpty().lines().filter(String::isNotBlank)) }
    var notesSelectionReset by rememberSaveable { mutableIntStateOf(0) }
    var collectionAnalysis by rememberSaveable { mutableStateOf<String?>(null) }
    var analysisIncludesChildren by rememberSaveable { mutableStateOf(true) }
    var searchOpen by rememberSaveable{mutableStateOf(false)};var addOpen by rememberSaveable{mutableStateOf(false)}
    var showingSharedDraft by rememberSaveable { mutableStateOf(false) }
    val activeShare = pendingShare.takeIf { showingSharedDraft }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var profiles by remember(projects) { mutableStateOf(projects.list()) }
    var editingProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var addingProfile by rememberSaveable { mutableStateOf(false) }
    val sourcePreferences = remember(context, project.id) { CatalogSourcePreferences(context, project.id) }
    var sourceDisplayMode by remember(sourcePreferences) { mutableStateOf(sourcePreferences.mode) }
    var sourceIconShape by remember(sourcePreferences) { mutableStateOf(sourcePreferences.shape) }
    var sourceAppearanceOpen by rememberSaveable { mutableStateOf(false) }
    var aiConnectionsOpen by rememberSaveable { mutableStateOf(false) }
    var searchResume by rememberSaveable { mutableStateOf(false) }
    var searchInitialCategory by rememberSaveable { mutableStateOf(SearchCategory.All.name) }
    var returnToSearch by rememberSaveable { mutableStateOf(false) }
    var searchCatalogReturn by rememberSaveable { mutableStateOf<SearchCatalogReturn?>(null) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var layoutOpen by rememberSaveable { mutableStateOf(false) }
    var linkedArticle by rememberSaveable { mutableStateOf<String?>(null) }
    var reelsOpen by rememberSaveable { mutableStateOf(false) }
    var reelsIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var saveRevision by rememberSaveable { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var filterDraft by rememberSaveable { mutableStateOf(MaterialFilters()) }
    var editId by rememberSaveable{mutableStateOf<String?>(null)}
    var quickEditId by rememberSaveable { mutableStateOf<String?>(null) }
    var savingQuickEdit by remember { mutableStateOf(false) }
    var shareError by rememberSaveable { mutableStateOf(false) }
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
    val topicAppearanceRevision by store.topicAppearanceRevision.collectAsState()
    LaunchedEffect(topicAppearanceRevision) {
        if (topicAppearanceRevision > 0) {
            illustratedTopics = prefs.getBoolean("illustrated-topics", true)
            topicCovers = prefs.readTopicCovers()
            illustratedOverrides = prefs.getStringSet("illustrated-topic-overrides", emptySet()).orEmpty().toSet()
            topicPhotos = topicPhotoPreferences.read()
            savedTopics = prefs.getStringSet("named-topics", emptySet()).orEmpty().toList()
            topicLabels = prefs.readTopicLabels()
        }
    }
    fun storeTopicPreset(name: String, preset: TopicCoverPreset?) = synchronized(topicAppearanceLock) {
        val savedCovers = prefs.readTopicCovers()
        topicCovers = if (preset == null) savedCovers - name else savedCovers + (name to preset)
        val overrides = prefs.getStringSet("illustrated-topic-overrides", emptySet()).orEmpty()
        illustratedOverrides = when {
            preset == null -> overrides - name
            !prefs.getBoolean("illustrated-topics", true) -> overrides + name
            else -> overrides.toSet()
        }
        prefs.edit().putString("topic-covers", JSONObject(topicCovers.mapValues { it.value.name }).toString())
            .putStringSet("illustrated-topic-overrides", illustratedOverrides).apply()
    }
    val notesLinks = remember(all) { all.filter(LibraryEntry::isNotesLink) }
    val (projectReasons, projectScopeReady) = key(store) {
        val known = remember(all) { all.mapNotNull { entry -> entry.catalogProjectReason()?.let { entry.id to it } }.toMap() }
        val issues by produceState(emptyMap<String, CatalogCoverCheck>(), all) {
            val previous = value
            value = withContext(Dispatchers.IO) {
                val context = kotlinx.coroutines.currentCoroutineContext()
                all.asSequence().filterNot { it.id in known }.associate { entry ->
                    context.ensureActive()
                    // Store updates publish a new snapshot only for changed records.
                    entry.id to (previous[entry.id]?.takeIf { it.entry === entry }
                        ?: CatalogCoverCheck(entry, entry.catalogCoverIssue(store)))
                }
            }
        }
        remember(all, known, issues) {
            val complete = all.all { entry -> entry.id in known || issues[entry.id]?.entry === entry }
            val reasons = buildMap {
                putAll(known)
                all.forEach { entry ->
                    issues[entry.id]?.takeIf { it.entry === entry }?.reason?.let { put(entry.id, it) }
                }
            }
            reasons to complete
        }
    }
    val catalogEntries = remember(all, projectReasons, collections) {
        catalogCaptureEntries(all, collections, projectReasons.keys)
    }
    val availableTopics = remember(catalogEntries, savedTopics) {
        (catalogEntries.map { it.topic } + savedTopics).filter { it.isNotBlank() && it != "Без темы" }.distinct().sorted()
    }
    val assignableTopics = remember(catalogEntries, savedTopics) {
        catalogTopicGroups(catalogEntries, savedTopics).map { it.first }.filterNot { it == "Без темы" }
    }
    val displayedEntries = remember(projectView, all, projectReasons, favoritesOnly, catalogEntries) {
        when {
            projectView -> all.filter { it.id in projectReasons }
            favoritesOnly -> all
            else -> catalogEntries
        }
    }
    val eligibleTopic = topic?.takeUnless { it == "Без темы" }
    val topicEntries = remember(displayedEntries, eligibleTopic) {
        if (eligibleTopic == null) emptyList() else displayedEntries.filter { it.topic == eligibleTopic }.sortedByDescending { it.savedAt }
    }
    val sections = remember(topicEntries, eligibleTopic) { eligibleTopic?.let { topicSections(topicEntries, it) }.orEmpty() }
    val activeSection = materialFilters.section.takeIf { eligibleTopic != null }
    val materialById = remember(all) { all.associateBy(LibraryEntry::id) }
    val collectionsById = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val collectionChildren = remember(collections) { collections.groupBy { it.settings.parentId } }
    val collectionChildCounts = remember(collectionChildren) {
        collectionChildren.mapNotNull { (parent, children) -> parent?.let { it to children.size } }.toMap()
    }
    val inCatalog = nav == "Библиотека"
    val collection = openCollectionId.takeIf { nav == "Коллекции" }
    val currentCollection = collectionsById[collection]
    val collectionEntries = remember(currentCollection, materialById) {
        currentCollection?.visibleMembers.orEmpty().mapNotNull(materialById::get)
            .sortedByDescending(LibraryEntry::savedAt)
    }
    val recentSearches = remember(prefs) { SearchHistory(prefs) }
    val normalizedQuery = query.trim()
    val searchResult = if (normalizedQuery.isBlank()) null else key(normalizedQuery, tagAliases, all) {
        produceState<Result<Set<String>>?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    Result.success(store.search(normalizedQuery))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        }.value
    }
    val matches = searchResult?.getOrNull()
    val filtering = normalizedQuery.isNotBlank() && searchResult == null
    val filterError = if (searchResult?.isFailure == true) {
        "Не удалось загрузить результаты"
    } else null
    val snackbar=remember{SnackbarHostState()}
    fun postNotice(text: String) {
        scope.launch { snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long) }
    }
    val stateHolder=rememberSaveableStateHolder()
    val catalogGrid = rememberLazyGridState()
    val searchCatalogGrid = rememberLazyGridState()
    val activeCatalogGrid = if (searchCatalogReturn == null) catalogGrid else searchCatalogGrid
    var catalogReturnPosition by rememberSaveable { mutableStateOf<CatalogScrollPosition?>(null) }
    fun rememberCatalogPosition() {
        val index = activeCatalogGrid.firstVisibleItemIndex
        val item = activeCatalogGrid.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        catalogReturnPosition = CatalogScrollPosition(item?.key as? String, index, activeCatalogGrid.firstVisibleItemScrollOffset)
    }
    val coverPreview = remember { CatalogCoverPreview() }
    var catalogBottomPadding by remember { mutableStateOf(0.dp) }
    var selectedFromCatalog by rememberSaveable { mutableStateOf(false) }
    fun catalogSelection() = CatalogFiltersSnapshot(selectedSources, topic, materialFilters, query, favoritesOnly, searchTagScope)
    fun applyCatalogSelection(selection: CatalogFiltersSnapshot) {
        selectedSource = selection.sources.lastOrNull()
        topic = selection.topic
        materialFilters = selection.filters
        query = selection.query
        favoritesOnly = selection.favoritesOnly
        searchTagScope = selection.searchTag
    }
    fun resetCatalog() {
        catalogReturnPosition = null
        applyCatalogSelection(CatalogFiltersSnapshot(emptyList(), null, MaterialFilters(), "", false))
    }
    fun showSearchInCatalog(returnToResults: Boolean = true, configure: () -> Unit) {
        catalogReturnPosition = null
        if (returnToResults || projectView || nav != "Библиотека") {
            stateHolder.removeState("catalog-from-search")
            searchCatalogGrid.requestScrollToItem(0)
            searchCatalogReturn = SearchCatalogReturn(nav, catalogLayout, catalogSelection())
        }
        val sort = materialFilters.sort
        resetCatalog()
        if (projectView) catalogLayout = regularLayout
        materialFilters = MaterialFilters(sort = sort)
        configure()
        searchOpen = false
        nav = "Библиотека"
    }
    fun openSearchDestination(destination: SearchDestination) = showSearchInCatalog {
        when (destination.kind) {
            SearchDestinationKind.Topic -> topic = destination.key
            SearchDestinationKind.Tag -> searchTagScope = destination.key
        }
    }
    fun restoreCatalogBeforeSearch() {
        val previous = searchCatalogReturn ?: return
        catalogReturnPosition = null
        searchCatalogReturn = null
        catalogLayout = previous.layout
        applyCatalogSelection(previous.selection)
        nav = previous.navigation
    }
    fun returnFromSearchCatalog() {
        restoreCatalogBeforeSearch()
        searchResume = true
        searchOpen = true
    }
    fun openSearch(category: SearchCategory = SearchCategory.All) {
        if (searchCatalogReturn != null) {
            returnFromSearchCatalog()
            if (category == SearchCategory.All) return
        }
        stateHolder.removeState("search")
        searchInitialCategory = category.name
        searchResume = false
        searchOpen = true
    }
    fun openCollection(id: String?, recordVisit: Boolean = true) {
        collectionAnalysis = null
        openCollectionId = id
        nav = "Коллекции"
        if (recordVisit && id != null && id in collectionsById) {
            recentCollections = (listOf(id) + recentCollections.filterNot { it == id }).take(20)
            prefs.edit().putString("recent-collection-ids", recentCollections.joinToString("\n")).apply()
        }
    }
    fun closeCollection() {
        if (collection == recentCollectionRoot) {
            recentCollectionRoot = null
            openCollection(null, recordVisit = false)
        } else openCollection(currentCollection?.settings?.parentId, recordVisit = false)
    }
    fun startCollection(parent: String? = null, material: String? = null,
        draft: List<String> = emptyList(), destinations: List<String> = emptyList()) {
        collectionParent = parent
        collectionMaterial = material
        draftCollectionSelection = draft
        draftCollectionDestinations = destinations
        createCollection = true
    }
    fun readerKey(id: String, token: String?) = "detail:${token ?: id}"
    fun clearReaderHistory() {
        collectionVideoSequence = false
        selected?.let { stateHolder.removeState(readerKey(it, readerToken)) }
        readerHistory.forEach { stateHolder.removeState(readerKey(it.initialId, it.token)) }
        readerHistory = arrayListOf()
        readerToken = null
    }
    fun closeDetail() {
        collectionVideoSequence = false
        selected?.let { stateHolder.removeState(readerKey(it, readerToken)) }
        initialFullscreenPosition = null
        initialFullscreenPlayback = null
        initialCollectionAttachment = null
        val previous = readerHistory.lastOrNull { it.initialId in materialById || it.ids.any(materialById::containsKey) }
        if (previous != null) {
            readerHistory.drop(readerHistory.indexOf(previous) + 1).forEach {
                stateHolder.removeState(readerKey(it.initialId, it.token))
            }
            readerHistory = ArrayList(readerHistory.takeWhile { it != previous })
            detailIds = previous.ids
            readerToken = previous.token
            initialCollectionAttachment = previous.attachment
            selectedFromCatalog = previous.fromCatalog
            selected = previous.initialId
            return
        }
        clearReaderHistory()
        selected = null
        selectedFromCatalog = false
        if (returnToSearch) {
            returnToSearch = false
            searchResume = true
            searchOpen = true
        }
    }
    fun returnFromAi() {
        aiMaterialId = null
        aiMaterialAttachment = null
        aiMaterialPage = 0
        materialQuestion = ""
        aiMaterialAction = null
        contextualAi = false
    }
    fun openReferencedMaterial(id: String, attachment: String?, timeMs: Long? = null) {
        if (aiMaterialId == id && attachment == null) {
            returnFromAi()
            return
        }
        val target = materialById[id] ?: return
        if (timeMs != null && target.visualAttachments.none {
            it.text("id") == attachment && store.usableVideoFile(it) != null
        }) {
            postNotice("Исходное видео недоступно")
            return
        }
        collectionVideoSequence = false
        val previous = selected
        if (previous != null) {
            if (readerHistory.size == 12) {
                val oldest = readerHistory.first()
                stateHolder.removeState(readerKey(oldest.initialId, oldest.token))
            }
            readerHistory = ArrayList(readerHistory.takeLast(11) +
                ReaderReturn(previous, detailIds, readerToken, initialCollectionAttachment, selectedFromCatalog))
        }
        returnFromAi()
        readerToken = UUID.randomUUID().toString()
        initialCollectionAttachment = attachment
        initialFullscreenPosition = timeMs
        initialFullscreenPlayback = timeMs?.let { VideoPlayback(positionMs = it, playing = false) }
        selectedFromCatalog = false
        detailIds = listOf(id)
        selected = id
    }
    fun openReferencedMaterial(id: String) = openReferencedMaterial(id, null)
    fun openReferencedPage(material: String, attachment: String, page: Int) {
        aiPdfOpenRequest++
        aiMaterialPage = (page - 1).coerceAtLeast(0)
        aiMaterialAttachment = attachment
        aiMaterialAction = MaterialAiAction.DocumentText
        contextualAi = true
        aiMaterialId = material
    }
    fun task(onSuccess: () -> Unit = {}, block: suspend () -> String?) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { block() }
                onSuccess()
                if (result != null) postNotice(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postNotice(e.message?.take(250) ?: "Операция не завершена")
            }
        }
    }
    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) {
                if (project.id.isEmpty()) store.seedDelivered() else store.refresh()
                store.ensureStarterCollections()
                if (project.id.isEmpty() && !prefs.getBoolean("retryMedia039", false)) {
                    store.entries.value.filter { entry ->
                        val oldPin = (pinterestPinId(entry.url) != null || Uri.parse(entry.url).host == "pin.it") &&
                            (entry.web?.optInt("pinterestExpectedAssets") ?: 0) == 0
                        entry.state != "CANCELLED" && oldPin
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
                        entry.source == "VC" && entry.state in setOf("READY", "PARTIAL") &&
                            entry.hiddenMedia.isEmpty() && entry.attachments.any { isVcSocialCover(it.text("originUrl")) } &&
                            entry.localCover(store) == null
                    }.forEach { store.requestImportRetry(it.id) }
                    prefs.edit().putBoolean("refreshVcCovers064", true).apply()
                }
                if (!prefs.getBoolean("recoverXPosts068", false)) {
                    val repairs = store.entries.value.asSequence().filter { entry ->
                        xPostId(entry.url) != null && entry.state in setOf("READY", "PARTIAL", "FAILED", "ERROR") &&
                            !entry.collectionOnly && entry.hiddenMedia.isEmpty() && entry.web?.optBoolean("xImported") != true
                    }.associate { it.id to it.importRevision }
                    store.retryExistingImports(repairs)
                    prefs.edit().putBoolean("recoverXPosts068", true).apply()
                }
                store.enqueuePendingImports()
                recoverFileImports(context, projects.list())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            postNotice(e.message?.take(250) ?: "Не удалось восстановить материалы")
        } finally {
            loading = false
        }
    }
    val filterScope = remember(displayedEntries, selectedSources, topic, normalizedQuery, matches, favoritesOnly, searchTagScope, tagAliases) {
        val tagScope = searchTagScope?.let { tagKey(tagAliases.canonical(it)) }
        displayedEntries.filter { entry ->
            matchesSelectedCatalogSources(entry, selectedSources) &&
                (topic == null || entry.topic == topic) &&
                (normalizedQuery.isEmpty() || matches?.contains(entry.id) == true) &&
                (!favoritesOnly || entry.favorite) &&
                (tagScope == null || entry.tags.any { tagKey(tagAliases.canonical(it)) == tagScope })
        }
    }
    val queryEngine = rememberFilterQueryEngine(filterScope, tagAliases)
    val activeFilters = materialFilters.copy(section = activeSection)
    val orderedResults = rememberOrderedFilterResults(queryEngine, activeFilters, filterDate)
    val visible = orderedResults.orEmpty()
    val catalogFiltering = filtering || orderedResults == null
    var fullscreenMediaWindows by remember { mutableIntStateOf(0) }
    var mediaFileError by rememberSaveable { mutableStateOf<String?>(null) }
    var saveAsset by rememberSaveable { mutableStateOf<String?>(null) }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val asset = saveAsset?.let(::JSONObject)
        saveAsset = null
        if (uri != null && asset != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val file = store.localFile(asset) ?: error("Файл не найден")
                    val output = context.contentResolver.openOutputStream(uri) ?: error("Не удалось открыть файл назначения")
                    output.use { out -> file.inputStream().use { it.copyTo(out) } }
                }
                postNotice("Файл сохранён")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mediaFileError = failure.message?.take(250) ?: "Попробуйте сохранить файл ещё раз."
            }
        }
    }
    var preparedArchive by remember { mutableStateOf<LibraryStore.ArchiveExport?>(null) }
    val archiveWork = rememberArchiveWork(project.id)
    val resolver = context.applicationContext.contentResolver
    var choosingArchiveDestination by rememberSaveable { mutableStateOf(false) }
    var chooseImportProject by rememberSaveable { mutableStateOf(false) }
    var archiveTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveNewName by rememberSaveable { mutableStateOf<String?>(null) }
    val importConflict = archiveWork.conflict
    var stagedArchiveUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val archivePickerOpen = choosingArchiveDestination || archiveTargetId != null
    val archiveBusy = archiveWork.operation != null || archiveWork.completion != null || archivePickerOpen
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val prepared = preparedArchive
        preparedArchive = null
        choosingArchiveDestination = false
        if (uri != null) archiveWork.start(ArchiveOperation.Writing, "Не удалось сохранить архив") {
            (prepared ?: store.prepareArchiveExport()).writeTo {
                checkNotNull(resolver.openOutputStream(uri)) { "Не удалось открыть файл назначения" }
            }
            ArchiveCompletion.Written
        }
    }
    fun chooseArchiveDestination() {
        choosingArchiveDestination = true
        val name = project.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-').ifBlank { "materials" }
        try {
            export.launch("Knowledge-Hub-$name-${System.currentTimeMillis()}.zip")
        } catch (_: android.content.ActivityNotFoundException) {
            preparedArchive = null
            choosingArchiveDestination = false
            postNotice("Не удалось открыть выбор файла назначения")
        }
    }
    fun prepareExport() {
        if (archiveBusy) return
        archiveWork.start(ArchiveOperation.Preparing, "Не удалось подготовить архив") {
            ArchiveCompletion.Prepared(store.prepareArchiveExport())
        }
    }
    fun importArchive(uri: Uri, target: LibraryProject, keepLocalTagRules: Boolean = false, createNew: Boolean = false) {
        val app = context.applicationContext
        archiveWork.start(ArchiveOperation.Restoring, "Не удалось прочитать архив") {
            try {
                val input = resolver.openInputStream(uri) ?: error("Архив недоступен")
                val report = input.use {
                    if (createNew) projects.restoreNew(target, it)
                    else LibraryStore.get(app, target.id).importPortableArchive(it, keepLocalTagRules)
                }
                ArchiveCompletion.Restored(target, report, createNew)
            } catch (conflict: ArchiveMergeConflictException) {
                ArchiveCompletion.Conflict(uri, target, conflict.report)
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
            if (target == null) postNotice("Профиль недоступен. Выберите его заново.")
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
            postNotice("Не удалось открыть выбор архива")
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
    fun markFilesQueued(transferred: Set<String>) {
        retainedFileGrants = retainedFileGrants.filterNot { it in transferred }
        clearPickedFiles()
        addOpen = false
        linkedArticle = null
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val queueAvailable = selected == null && !reelsOpen && aiMaterialId == null
            val result = snackbar.showSnackbar("Файлы добавлены в очередь", actionLabel = "Очередь".takeIf { queueAvailable },
                withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed && selected == null && !reelsOpen && aiMaterialId == null) {
                management = LibraryManagement.ImportQueue
            }
        }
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
    fun attachToMaterial(id: String) {
        attachmentTarget = id
        try {
            pickAttachments.launch(arrayOf("image/*", "video/*", "application/pdf"))
        } catch (_: android.content.ActivityNotFoundException) {
            attachmentTarget = null
            postNotice("Не удалось открыть выбор файлов")
        }
    }
    fun openOriginalSource(raw: String) {
        val url = sourceOpeningUrl(raw)
        if (url == null) postNotice("Ссылка на источник недоступна")
        else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { postNotice("Не удалось открыть источник") }
    }
    fun saveMediaFile(asset: JSONObject) {
        saveAsset = asset.toString()
        try {
            saveFile.launch(asset.text("displayName").ifBlank { asset.text("fileName") })
        } catch (_: android.content.ActivityNotFoundException) {
            saveAsset = null
            mediaFileError = "Не удалось открыть выбор файла назначения"
        }
    }
    fun send(asset: JSONObject) {
        runCatching {
            val file = store.localFile(asset) ?: error("Файл не найден")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
            val sendIntent = Intent(Intent.ACTION_SEND).setType(asset.text("mimeType"))
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(sendIntent, "Поделиться файлом"))
        }.onFailure { shareError = true }
    }
    BackHandler(aiMaterialId == null && (selected != null || reelsOpen)) {
        if (selected != null) closeDetail() else reelsOpen = false
    }
    BackHandler(aiMaterialId == null && selected == null && !reelsOpen && management == null && collection != null && collectionAnalysis == null) {
        closeCollection()
    }
    BackHandler(searchCatalogReturn != null && inCatalog && selected == null && !reelsOpen &&
        aiMaterialId == null && management == null && !searchOpen, ::returnFromSearchCatalog)
    BackHandler(management != null && selected == null && aiMaterialId == null) { management = null }
    BackHandler(aiMaterialId != null, ::returnFromAi)
    fun openSettings() {
        scope.launch { drawerState.open() }
    }
    fun leaveSettings(action: () -> Unit = {}) {
        if (drawerState.targetValue == DrawerValue.Closed) return
        scope.launch { drawerState.close(); action() }
    }
    @Composable
    fun DetailScreen(id: String, ids: List<String>, key: String, foreground: Boolean, playbackAllowed: Boolean = foreground) {
        val entries = remember(ids, materialById) { ids.mapNotNull(materialById::get) }
        if (entries.isNotEmpty()) stateHolder.SaveableStateProvider(key) {
            RecoveryDetail(
                entries, id, store, onBack = ::closeDetail, chat = aiChatSession,
                onEdit = { editId = it }, onCollection = { collectionItem = it },
                onAnalyze = { id, attachment -> returnFromAi(); aiMaterialId = id; aiMaterialAttachment = attachment },
                onMaterialQuestion = { id, attachment, question ->
                    returnFromAi()
                    materialQuestion = question
                    aiMaterialAttachment = attachment
                    contextualAi = true
                    aiMaterialId = id
                },
                onContextualAi = { id, attachment, action ->
                    materialQuestion = ""
                    if (action == MaterialAiAction.DocumentText) aiPdfOpenRequest++
                    aiMaterialPage = 0
                    aiMaterialAttachment = attachment
                    aiMaterialAction = action
                    contextualAi = true
                    aiMaterialId = id
                },
                onOpenReference = ::openReferencedMaterial,
                onOpenReferenceAttachment = { material, attachment -> openReferencedMaterial(material, attachment) },
                onOpenReferenceTime = { material, attachment, time -> openReferencedMaterial(material, attachment, time) },
                onOpenReferencePage = ::openReferencedPage,
                referenceLibrary = all,
                relatedIndex = relatedIndex,
                topicDisplayLabels = topicLabels,
                foreground = foreground, playbackAllowed = playbackAllowed,
                fromCollection = collection != null && !returnToSearch && readerHistory.isEmpty(),
                initialFullscreenPosition = initialFullscreenPosition,
                collectionVideoSequence = collectionVideoSequence,
                initialFullscreenPlayback = initialFullscreenPlayback,
                onReturnFullscreenPlayback = if (reelsOpen && initialFullscreenPlayback != null) {
                    { entry, asset, playback -> reelsFullscreenPlayback.storePlayback(videoPlaybackKey(entry.id, asset), playback) }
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
                onSave = ::saveMediaFile,
                fullscreenSnackbar = snackbar,
                onFullscreenWindow = { open -> fullscreenMediaWindows += if (open) 1 else -1 },
                onSend = ::send,
                onSaveLinkedArticle = { url ->
                    linkedArticle = url
                    addOpen = true
                },
                onAttach = ::attachToMaterial,
            )
        } else if (foreground) LaunchedEffect(id) { closeDetail() }
    }
    fun selectCatalogLayout(count: Int, feed: Boolean) {
        val layout = CatalogLayout.selected(count, feed)
        if (layout != catalogLayout) catalogReturnPosition = null
        val searchOrigin = searchCatalogReturn
        if (searchOrigin != null && layout == CatalogLayout.Project) {
            restoreCatalogBeforeSearch()
            nav = "Библиотека"
        }
        if (layout != CatalogLayout.Project) regularLayout = layout
        val persistedLayout = if (searchOrigin != null && layout != CatalogLayout.Project) {
            if (searchOrigin.layout == CatalogLayout.Project) CatalogLayout.Project
            else {
                searchCatalogReturn = searchOrigin.copy(layout = layout)
                layout
            }
        } else {
            if (layout == CatalogLayout.Project && catalogLayout != CatalogLayout.Project) {
                regularSelection = catalogSelection()
                projectSelection?.let(::applyCatalogSelection) ?: resetCatalog()
            } else if (layout != CatalogLayout.Project && catalogLayout == CatalogLayout.Project) {
                projectSelection = catalogSelection()
                regularSelection?.let(::applyCatalogSelection) ?: resetCatalog()
                regularSelection = null
            }
            layout
        }
        prefs.edit().putInt("columns", persistedLayout.columns).putBoolean("feedView", persistedLayout == CatalogLayout.Feed)
            .putString("regular-catalog-layout", regularLayout.name).apply()
        catalogLayout = layout
        layoutOpen = false
    }
    fun openReels() {
        reelsIds = (if (CatalogLayout.selected(columns, feedView) == CatalogLayout.Project) catalogEntries else visible).filter { it.isReel() && (it.hiddenMedia.isEmpty() ||
            it.content.any { asset -> asset.text("mimeType").startsWith("video/") }) }.map { it.id }
        stateHolder.removeState("reels")
        reelsFullscreenPlayback.clear()
        layoutOpen = false
        reelsOpen = true
    }
    fun openCatalogFilters() {
        stateHolder.removeState("material-filters")
        filterDraft = activeFilters.normalized(tagAliases)
        sheet = "Фильтры"
    }
    @Composable
    fun CatalogScreen(restoreViewport: Boolean = true) {
        stateHolder.SaveableStateProvider(if (searchCatalogReturn == null) "catalog" else "catalog-from-search") {
            val contextName = "Избранное".takeIf { favoritesOnly }
            LibraryCatalog(if (projectView) displayedEntries else catalogEntries, visible, store, selectedSources, topic, columns, feedView, materialFilters,
                contextName, searchTagScope?.let { "#$it" } ?: query, "$query|$searchTagScope|$favoritesOnly|$saveRevision", catalogFiltering, filterError,
                onAdd = { addOpen = true }, onOpenSettings = ::openSettings,
                onSearch = { openSearch() },
                onSource = { selectedSource = toggleCatalogSource(selectedSources, it).firstOrNull() }, onTopic = {
                    topic = if (topic == it) null else it
                    materialFilters = materialFilters.copy(section = null)
                },
                onFilters = ::openCatalogFilters,
                onLayoutSelect = ::selectCatalogLayout,
                onChooseLayout = { layoutOpen = true },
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
                topicAppearanceRevision = topicAppearanceRevision,
                onChooseTopicLabel = { name, label ->
                    synchronized(topicAppearanceLock) {
                        val default = if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name
                        val savedLabels = prefs.readTopicLabels()
                        topicLabels = if (label.isBlank() || label == default) savedLabels - name else savedLabels + (name to label)
                        prefs.writeTopicLabels(topicLabels)
                    }
                },
                onOpen = {},
                onOpenOrdered = { id, attachment, ids ->
                    rememberCatalogPosition()
                    detailIds = ids
                    initialCollectionAttachment = attachment
                    selectedFromCatalog = true
                    selected = id
                },
                topicSection = activeSection,
                onEditMaterial = { id ->
                    if (materialById[id]?.savedInNotes == true) {
                        noteEditorId = id
                    } else quickEditId = id
                },
                projectReasons = projectReasons,
                onRetryProject = { id -> task { store.requestImportRetry(id); null } },
                onOpenProjectSource = ::openOriginalSource, onAttachProject = ::attachToMaterial,
                sourceEntries = all,
                sourceDisplayMode = sourceDisplayMode,
                sourceIconShape = sourceIconShape,
                onSourceSettings = { sourceAppearanceOpen = true },
                onBrowseTags = { openSearch(SearchCategory.Tags) },
                onBackToSearch = if (searchCatalogReturn != null) ::returnFromSearchCatalog else null,
                grid = activeCatalogGrid,
                restorePosition = catalogReturnPosition.takeIf { restoreViewport && selected == null && inCatalog },
                onPositionRestored = { catalogReturnPosition = null },
            )
        }
    }
    val catalogDestination = when {
        loading || aiMaterialId != null || reelsOpen || management != null || !inCatalog || noteEditorOpen -> OtherLibraryScreen
        selected != null && selectedFromCatalog -> CatalogMaterialScreen(selected!!, detailIds, readerKey(selected!!, readerToken))
        selected == null -> CatalogHomeScreen
        else -> OtherLibraryScreen
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val drawerVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open
    var importSettingsOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selected, reelsOpen, aiMaterialId) {
        if (selected != null || reelsOpen || aiMaterialId != null) {
            snackbar.currentSnackbarData?.takeIf { it.visuals.actionLabel == "Очередь" }?.dismiss()
        }
    }
    val showBottomNavigation = selected == null && !reelsOpen && aiMaterialId == null && management == null && !noteEditorOpen
    val formOpen = importSettingsOpen || searchOpen || addOpen || sheet != null || layoutOpen || sourceAppearanceOpen || topicDesignOpen || newTopicOpen ||
        aiConnectionsOpen || addingProfile || editingProfile != null || chooseImportProject ||
        buildingCarousel ||
        editId != null || quickEditId != null || collectionItem != null || createCollection || editCollectionRule != null ||
        moveCollectionParent != null || coverActions != null || coverEditor != null || noteEditorOpen || quickNoteFolder != null
    val overlayOpen = formOpen || importConflict != null
    val archiveResult = archiveWork.completion
    LaunchedEffect(archiveResult) {
        if (archiveResult == null) return@LaunchedEffect
        archiveWork.acknowledge(archiveResult)
        when (archiveResult) {
            is ArchiveCompletion.Prepared -> {
                if (management == LibraryManagement.Backup && !drawerVisible && !overlayOpen && pendingShare == null) {
                    preparedArchive = archiveResult.archive
                    chooseArchiveDestination()
                } else {
                    postNotice("Проверка ZIP завершена. Откройте резервное копирование, чтобы сохранить копию.")
                }
            }
            ArchiveCompletion.Written -> postNotice("Архив сохранён")
            is ArchiveCompletion.Restored -> {
                if (archiveResult.created) profiles = projects.list()
                stagedArchiveUri = null
                val report = archiveResult.report
                postNotice(buildList {
                    add("«${archiveResult.target.name}» · добавлено ${report.visibleImported}")
                    if (report.collectionsImported > 0) add("коллекций ${report.collectionsImported}")
                    if (report.enriched > 0) add("дополнено ${report.enriched}")
                    if (report.skipped > 0) add("совпадений ${report.skipped}")
                    if (report.tagAliasesImported > 0) add("вариантов тегов ${report.tagAliasesImported}")
                    if (report.topicAppearanceImported) add("оформление тем восстановлено")
                    if (report.topicAppearancePending) add("оформление тем будет применено при открытии профиля")
                }.joinToString(" · "))
            }
            is ArchiveCompletion.Conflict -> archiveWork.showConflict(archiveResult)
            is ArchiveCompletion.Failure -> {
                preparedArchive = null
                stagedArchiveUri = null
                postNotice(archiveResult.message)
            }
        }
    }
    LaunchedEffect(pendingShare, overlayOpen, drawerVisible, archivePickerOpen, archiveWork.operation, archiveResult) {
        if (pendingShare != null && !overlayOpen && !archivePickerOpen &&
            archiveWork.operation != ArchiveOperation.Preparing && archiveResult == null) {
            if (drawerVisible) drawerState.close()
            else {
                showingSharedDraft = true
                addOpen = true
            }
        }
    }
    val settingsSwipeEnabled = !drawerVisible && !loading && selected == null && aiMaterialId == null &&
        !reelsOpen && management == null && !overlayOpen &&
        (inCatalog || (nav == "Коллекции" && collection == null))
    RecoveryTheme {
        ModalNavigationDrawer(drawerState = drawerState, gesturesEnabled = drawerState.isOpen, drawerContent = {
            LibrarySettingsDrawer(drawerState, project, profiles, onClose = { leaveSettings() },
                onActivate = { profile -> leaveSettings {
                    if (archiveWork.operation != null || archiveWork.completion != null || choosingArchiveDestination || archiveTargetId != null) {
                        postNotice("Дождитесь завершения операции с ZIP")
                    } else {
                        runCatching { onActivate(profile) }
                            .onSuccess { aiChatSession.cancel() }
                            .onFailure { postNotice(it.message ?: "Не удалось переключить профиль") }
                    }
                } },
                onEditProfile = { profile -> leaveSettings { editingProfile = profile.id } },
                onAddProfile = { leaveSettings { addingProfile = true } },
                onLayout = { leaveSettings { layoutOpen = true } },
                onSources = { leaveSettings { sourceAppearanceOpen = true } },
                onTopicDesign = { leaveSettings { topicDesignOpen = true } },
                onAi = { leaveSettings { aiConnectionsOpen = true } },
                onHistory = { leaveSettings { management = LibraryManagement.Imports } },
                onImportSettings = { leaveSettings { importSettingsOpen = true } },
                onBackup = { leaveSettings { management = LibraryManagement.Backup } },
                onTrash = { leaveSettings { management = LibraryManagement.Trash } },
                onTags = { leaveSettings { sheet = "Управление тегами" } },
            )
        }) {
        Scaffold(modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (drawerVisible) Modifier.semantics { hideFromAccessibility() }
            else Modifier.openSettingsFromLeftEdge(settingsSwipeEnabled,
                WindowInsets.systemGestures.getLeft(density, layoutDirection), ::openSettings)),
            contentWindowInsets=WindowInsets(0,0,0,0), containerColor=HubPalette.Background,
            snackbarHost = {
                if (fullscreenMediaWindows == 0) {
                    SnackbarHost(snackbar, if (showBottomNavigation) Modifier else Modifier.navigationBarsPadding())
                }
            }, bottomBar = { if (showBottomNavigation) {
            Column(Modifier.onSizeChanged { catalogBottomPadding = with(density) { it.height.toDp() } }) {
                if (pendingImportCount > 0) {
                    TextButton(onClick = { management = LibraryManagement.ImportQueue },
                        modifier = Modifier.align(Alignment.End).padding(horizontal = HubDimensions.ItemGap)
                            .heightIn(min = HubDimensions.TouchTarget).testTag("active-import-queue")) {
                        Glyph("download", HubPalette.Accent, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Загрузки · $pendingImportCount", style = HubType.Metadata)
                    }
                }
                RecoveryBottomBar(nav) { label ->
                    when (label) {
                        "Добавить" -> addOpen = true
                        else -> {
                            if (inCatalog && label != "Библиотека" && searchCatalogReturn == null) rememberCatalogPosition()
                            if (label != "Библиотека") restoreCatalogBeforeSearch()
                            nav = label
                        }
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
                            (fadeIn(tween(CoverMotionMs, easing = LinearEasing))
                                togetherWith fadeOut(tween(CoverMotionMs, easing = LinearEasing))).using(null)
                        } else (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    },
                    contentKey = { if (it is CatalogMaterialScreen) it.readerKey else it },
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
                                    CatalogHomeScreen -> CatalogScreen(restoreViewport = !catalogTransition.isRunning)
                                    is CatalogMaterialScreen -> DetailScreen(destination.id, destination.ids, destination.readerKey, foreground,
                                        foreground && !overlayOpen && !drawerVisible)
                                    OtherLibraryScreen -> Unit
                                }
                            }
                        } else if (foreground) Box(Modifier.fillMaxSize().screenEntrance(when {
                            loading -> "loading"
                            noteEditorOpen -> "note-editor:${noteEditorId ?: newNoteFolder}"
                            aiMaterialId != null -> "ai-material:$aiMaterialId:$aiMaterialAttachment:$aiMaterialAction"
                            selected != null -> "detail:$selected"
                            reelsOpen -> "reels"
                            management != null -> management?.name.orEmpty()
                            collectionAnalysis != null -> "collection-analysis:$collectionAnalysis"
                            collection != null -> "collection:$collection"
                            else -> nav
                        })) {
                            if(loading)Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally){CircularProgressIndicator();Spacer(Modifier.height(12.dp));Text("Восстановление локальной библиотеки…",fontSize=14.sp)}
                            else if (noteEditorOpen) key(noteEditorId, newNoteFolder) {
                                val current = materialById[noteEditorId]
                                val initial = remember { current }
                                val entry = current ?: initial
                                fun closeNoteEditor() { noteEditorId = null; newNoteFolder = null }
                                if (noteEditorId == null || entry != null) NoteEditor(store, entry,
                                    initialFolder = newNoteFolder.orEmpty(), fullscreen = true,
                                    onOpenMaterial = { id -> closeNoteEditor(); openReferencedMaterial(id) },
                                    onClose = ::closeNoteEditor)
                                else {
                                    BackHandler(onBack = ::closeNoteEditor)
                                    Column {
                                        HubPageHeader("Заметка", back = ::closeNoteEditor)
                                        HubScreenState("edit", "Заметка недоступна", Modifier.padding(HubDimensions.PagePadding))
                                    }
                                }
                            }
                            else if (aiMaterialId != null) stateHolder.SaveableStateProvider("ai-center-material:$aiMaterialId") {
                                val material = materialById[aiMaterialId]
                                val action = aiMaterialAction
                                val mode = when (action) {
                                    MaterialAiAction.Frames, MaterialAiAction.Speech, MaterialAiAction.AnalyzeVideo -> AiCenterMode.Video
                                    MaterialAiAction.Slides -> AiCenterMode.Recognition
                                    else -> null
                                }
                                if (material == null) Column {
                                    HubPageHeader("AI", back = ::returnFromAi)
                                    HubScreenState("info", "Материал недоступен")
                                }
                                else if (contextualAi && action == MaterialAiAction.DocumentText) {
                                    AiPdfWorkspace(material, aiMaterialAttachment, store, ::returnFromAi,
                                        onOpenNote = { id -> openReferencedMaterial(id) }, initialPage = aiMaterialPage,
                                        openRequest = aiPdfOpenRequest)
                                }
                                else if (contextualAi && mode == null) {
                                    MaterialAiChat(material, aiMaterialAttachment, action, store, aiChatSession, all,
                                        initialQuestion = materialQuestion, onQuestionConsumed = { materialQuestion = "" },
                                        onOpenNote = { id -> openReferencedMaterial(id) }, onOpenVideoMark = ::openReferencedMaterial,
                                        onBack = ::returnFromAi)
                                } else key(aiMaterialAttachment, action) {
                                    RecoveryAiCenter(all, store, aiChatSession, material, ::returnFromAi,
                                        ::openReferencedMaterial, initialMode = mode, onOpenVideoMark = ::openReferencedMaterial,
                                        onOpenCitation = ::openReferencedMaterial, onOpenPage = ::openReferencedPage, initialMaterialAttachment = aiMaterialAttachment,
                                        initialMaterialAction = action)
                                }
                            }
                            else if (selected != null) DetailScreen(selected!!, detailIds, readerKey(selected!!, readerToken),
                                foreground = true, playbackAllowed = !overlayOpen && !drawerVisible)
                            else if (reelsOpen) {
                                val entries = remember(reelsIds, materialById) { reelsIds.mapNotNull(materialById::get) }
                                var frameRequest by remember(store) { mutableStateOf<VideoFrameRequest?>(null) }
                                stateHolder.SaveableStateProvider("reels") {
                                    ReelsViewer(entries, store, onClose = { reelsOpen = false },
                                        onDetails = { id -> detailIds = reelsIds; selected = id },
                                        onSave = ::saveMediaFile, onShare = ::send,
                                        resumedPlayback = reelsFullscreenPlayback,
                                        playingAllowed = !overlayOpen && !drawerVisible && frameRequest == null,
                                        onPlaybackEnd = { id, asset, playback ->
                                            reelsFullscreenPlayback.storePlayback(videoPlaybackKey(id, asset), playback)
                                        },
                                        onFullscreen = { id, asset, playback ->
                                            detailIds = reelsIds
                                            initialCollectionAttachment = asset.text("id")
                                            initialFullscreenPosition = playback.positionMs
                                            initialFullscreenPlayback = playback
                                            selected = id
                                        }, onRetry = { id -> task { store.requestImportRetry(id); null } },
                                        onOpenSource = ::openOriginalSource, onFrame = { entry, asset, time ->
                                            frameRequest = videoFrameRequest(entry, asset, time)
                                        })
                                }
                                frameRequest?.let { request ->
                                    VideoFrameCaptureSheet(request, store, onDismiss = {
                                        if (frameRequest == request) frameRequest = null
                                    }) {
                                        if (frameRequest != request) return@VideoFrameCaptureSheet
                                        frameRequest = null
                                        postNotice("Кадр сохранён в материале")
                                    }
                                }
                            } else if (management == LibraryManagement.Imports || management == LibraryManagement.ImportQueue) {
                                stateHolder.SaveableStateProvider("import-queue") {
                                    DownloadHistoryScreen(all, store, onBack = { management = null }, onOpen = { id ->
                                        detailIds = listOf(id)
                                        initialCollectionAttachment = null
                                        initialFullscreenPosition = null
                                        initialFullscreenPlayback = null
                                        selected = id
                                    }, onOpenMedia = { id, attachment ->
                                        val openTopic = materialById[id]?.topic
                                        detailIds = catalogEntries.filter { it.topic == openTopic }.map(LibraryEntry::id)
                                            .ifEmpty { listOf(id) }
                                        initialCollectionAttachment = attachment
                                        initialFullscreenPosition = 0L
                                        initialFullscreenPlayback = null
                                        selected = id
                                    }, onSource = { url ->
                                        val uri = Uri.parse(url)
                                        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
                                            postNotice("Ссылка на источник недоступна")
                                        } else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                            .onFailure { postNotice("Не удалось открыть источник") }
                                    }, onCancel = { id -> task {
                                        store.cancelPendingImport(id)
                                        null
                                    } }, onRetry = { id -> task { store.requestImportRetry(id); null } },
                                        queue = management == LibraryManagement.ImportQueue, onQueueChange = {
                                            management = if (it) LibraryManagement.ImportQueue else LibraryManagement.Imports
                                        })
                                }
                            } else if (management == LibraryManagement.Backup) {
                                LibraryBackupScreen(project, archiveWork.operation, archiveBusy,
                                    onBack = { management = null }, onExport = ::prepareExport,
                                    onImport = { stagedArchiveUri = null; chooseImportProject = true },
                                    onRestoreVersion = { uri -> stagedArchiveUri = uri; chooseImportProject = true })
                            } else if (management == LibraryManagement.Trash) {
                                val deleted by produceState<Result<List<DeletedMaterial>>?>(null, all, trashReload) {
                                    value = withContext(Dispatchers.IO) { runCatching { store.deletedEntries() } }
                                }
                                LibraryTrashScreen(deleted, onBack = { management = null }, onReload = { trashReload++ },
                                    onRestore = store::restoreDeleted)
                            } else if (collection != null && collectionAnalysis == collection) {
                                val scopeEntries = remember(collectionEntries, collectionChildren, materialById, analysisIncludesChildren) {
                                    if (analysisIncludesChildren) combinedCollectionEntries(collectionEntries,
                                        collectionChildren[collection].orEmpty(), collectionChildren, materialById) else collectionEntries
                                }
                                RecoveryAiCenter(scopeEntries, store, aiChatSession, onBack = { collectionAnalysis = null },
                                    onOpenSaved = { id -> collectionAnalysis = null; openReferencedMaterial(id) },
                                    onOpenVideoMark = { id, attachment, time ->
                                        collectionAnalysis = null
                                        openReferencedMaterial(id, attachment, time)
                                    },
                                    onOpenCitation = { id, attachment, time ->
                                        collectionAnalysis = null
                                        openReferencedMaterial(id, attachment, time)
                                    },
                                    onOpenPage = ::openReferencedPage,
                                    initialMode = AiCenterMode.Research, scopeName = currentCollection?.name, collectionId = collection)
                            } else if (collection != null) stateHolder.SaveableStateProvider("collection:$collection") {
                                var collectionFolders by rememberSaveable { mutableStateOf(false) }
                                var collectionFilter by rememberSaveable { mutableStateOf(CollectionMediaFilter.All) }
                                val manualCollection = currentCollection?.takeIf { it.settings.rule == null }
                                CollectionGallery(currentCollection?.name.orEmpty(), collectionEntries, store,
                                    loading = false, error = null, filter = collectionFilter, folders = collectionFolders,
                                    onFilter = { collectionFilter = it }, onFolders = { collectionFolders = it },
                                    onBack = ::closeCollection, onOpen = { id, attachment, ids ->
                                        detailIds = ids
                                        initialCollectionAttachment = attachment
                                        selected = id
                                    }, children = collectionChildren[collection].orEmpty(), collectionsByParent = collectionChildren,
                                    materialById = materialById,
                                    childCounts = collectionChildCounts,
                                    rule = currentCollection?.settings?.rule, onOpenChild = { child -> openCollection(child) },
                                    onCreateChild = { startCollection(collection) }, onCollectionActions = { coverActions = it },
                                    onAnalyze = { analysisIncludesChildren = !collectionFolders; collectionAnalysis = collection }, tagAliases = tagAliases,
                                    manualOrder = manualCollection?.settings?.materialOrder.orEmpty(),
                                    onMoveMember = manualCollection?.let { item -> { id, direction ->
                                        task { store.moveCollectionMaterial(item.id, id, direction); null }
                                    } },
                                    onRemoveMembers = manualCollection?.let { item -> { ids ->
                                        task { store.removeCollectionMembers(item.id, ids); "Материалы убраны из коллекции" }
                                    } },
                                    onWatchVideos = { id, attachment, ids ->
                                        detailIds = ids
                                        initialCollectionAttachment = attachment
                                        initialFullscreenPosition = 0
                                        collectionVideoSequence = true
                                        selected = id
                                    })
                            } else when(nav) {
                                "Коллекции" -> stateHolder.SaveableStateProvider("collection-board") {
                                    CollectionBoard(collectionChildren[null].orEmpty(), all.count { it.favorite }, store,
                                        onFavorite = {
                                            if (projectView) selectCatalogLayout(regularLayout.columns, regularLayout == CatalogLayout.Feed)
                                            resetCatalog()
                                            favoritesOnly = true
                                            nav = "Библиотека"
                                        },
                                        onOpen = { id -> recentCollectionRoot = id.takeIf { recentCollectionsOpen }; openCollection(id) },
                                        onCreate = { startCollection() }, onEdit = { coverActions = it },
                                        materialById = materialById, childCounts = collectionChildCounts, onSettings = ::openSettings,
                                        onSearch = { openSearch() }, searchableCollections = collections,
                                        recent = recentCollections.mapNotNull(collectionsById::get), showingRecent = recentCollectionsOpen,
                                        onRecent = { recentCollectionsOpen = it })
                                }
                                "AI" -> stateHolder.SaveableStateProvider("ai-center") {
                                    RecoveryAiCenter(all, store, aiChatSession, onOpenSaved = ::openReferencedMaterial,
                                        onSearch = { openSearch() }, onImportSettings = { importSettingsOpen = true },
                                        onOpenVideoMark = ::openReferencedMaterial, onOpenCitation = ::openReferencedMaterial,
                                        onOpenPage = ::openReferencedPage)
                                }
                                "Заметки" -> stateHolder.SaveableStateProvider("notes") {
                                    RecoveryNotes(all, notesLinks, store, onSearch = { openSearch() }, onOpen = { id, attachment ->
                                        openReferencedMaterial(id)
                                        initialCollectionAttachment = attachment
                                    }, onEdit = { noteEditorId = it }, onCompose = { quickNoteFolder = it },
                                        resetSelection = notesSelectionReset)
                                }
                                else -> CatalogScreen()
                            }
                        }
                    }
                }
            }
        }
        }
        quickNoteFolder?.let { folder ->
            NoteEditor(store, initialFolder = folder, fullscreen = false,
                onExpand = { newNoteFolder = folder; quickNoteFolder = null }, onClose = { quickNoteFolder = null })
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
        if (importSettingsOpen) ImportSettingsSheet(project.id, assignableTopics, collections) { importSettingsOpen = false }
        if (aiConnectionsOpen) RecoveryAiSettingsSheet(aiChatSession) { aiConnectionsOpen = false }
        if (chooseImportProject) LibraryProjectSheet(project, projects.list(), {
            chooseImportProject = false
            stagedArchiveUri = null
        },
            { selectArchive(it) }, onCreate = {
                selectArchive(projects.planNew(it), createNew = true)
            }, importing = true)
        importConflict?.takeUnless { formOpen || drawerVisible || fullscreenMediaWindows > 0 }?.let { conflict ->
            val report = conflict.report
            val internalConflict = report.conflicts.any { it.kind == "archive" }
            val tagConflict = report.conflicts.any { it.kind == "tagPolicy" }
            fun dismissConflict() {
                archiveWork.dismissConflict()
                stagedArchiveUri = null
            }
            fun chooseAnotherProject() {
                stagedArchiveUri = conflict.uri
                archiveWork.dismissConflict()
                chooseImportProject = true
            }
            AlertDialog(onDismissRequest = ::dismissConflict, title = {
                Text(if (tagConflict) "Разные правила тегов" else "В архиве есть разные версии")
            },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (tagConflict) {
                            "В ZIP и проекте «${conflict.target.name}» разные объединения тегов. Можно импортировать материалы с текущими правилами или открыть ZIP в новом проекте."
                        } else if (internalConflict) {
                            "ZIP содержит разные версии одного материала. Сохраните его версии в отдельных архивах из исходной библиотеки."
                        } else {
                            "В проекте «${conflict.target.name}» обнаружены различия (${report.conflicts.size}). " +
                                "Выберите отдельный проект, чтобы открыть архив целиком."
                        })
                        report.conflicts.take(3).forEach { conflict ->
                            if (conflict.title.isNotBlank()) Text(conflict.title, fontWeight = FontWeight.Medium)
                        }
                    }
                },
                confirmButton = {
                    if (tagConflict) TextButton(onClick = {
                        dismissConflict()
                        importArchive(conflict.uri, conflict.target, keepLocalTagRules = true)
                    }) { Text("Оставить текущие правила") }
                    else if (internalConflict) TextButton(onClick = ::dismissConflict) { Text("Закрыть") }
                    else TextButton(onClick = ::chooseAnotherProject) { Text("Выбрать проект") }
                },
                dismissButton = {
                    if (tagConflict) TextButton(onClick = ::chooseAnotherProject) { Text("Выбрать проект") }
                    else if (!internalConflict) TextButton(onClick = ::dismissConflict) { Text("Закрыть") }
                })
        }
        if (searchOpen) stateHolder.SaveableStateProvider("search") {
            val searchTopic = topic.takeIf { inCatalog }
            val scope = remember(currentCollection, collectionEntries, collectionChildren, materialById, searchTopic, activeSection, displayedEntries, projectView, inCatalog) {
                val selectedCollection = currentCollection
                when {
                    selectedCollection != null -> {
                        val within = combinedCollectionEntries(collectionEntries, collectionChildren[selectedCollection.id].orEmpty(),
                            collectionChildren, materialById).mapTo(hashSetOf(), LibraryEntry::id)
                        SearchScope(selectedCollection.name, within)
                    }
                    searchTopic != null || projectView && inCatalog -> SearchScope(
                        activeSection?.takeUnless { it == UnassignedSection } ?: searchTopic ?: "Проект",
                        displayedEntries.asSequence().filter { (searchTopic == null || it.topic == searchTopic) && matchesTopicSection(it, activeSection) }
                            .map(LibraryEntry::id).toSet())
                    else -> null
                }
            }
            LibrarySearchSheet(query.takeIf { inCatalog && searchInitialCategory == SearchCategory.All.name }.orEmpty(),
                searchResume, all, store,
                onClose = { searchOpen = false },
                onApply = { value -> showSearchInCatalog(returnToResults = false) { query = value } },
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
                savedTopics = savedTopics,
                topicLabels = topicLabels,
                onOpenDestination = ::openSearchDestination,
                initialCategory = SearchCategory.valueOf(searchInitialCategory),
                catalogEntries = catalogEntries,
            )
        }
        if (layoutOpen) CatalogLayoutSheet(columns, feedView, onClose = { layoutOpen = false },
            onReels = { openReels() }, onSelect = ::selectCatalogLayout)
        if (topicDesignOpen) TopicDesignSheet(illustratedTopics, onClose = { topicDesignOpen = false }) { illustrated ->
            illustratedTopics = illustrated
            synchronized(topicAppearanceLock) { prefs.edit().putBoolean("illustrated-topics", illustrated).apply() }
            topicDesignOpen = false
        }
        if (newTopicOpen) CatalogTopicNameSheet(availableTopics, onClose = { newTopicOpen = false },
            busy = savingNewTopic, error = newTopicError) { name, cover, photo ->
            savingNewTopic = true
            newTopicError = null
            scope.launch {
                try {
                    if (photo != null) {
                        topicPhotos = withContext(Dispatchers.IO) {
                            topicPhotoPreferences.save(name, photo)
                        }
                    }
                    if (cover != null) storeTopicPreset(name, cover)
                    synchronized(topicAppearanceLock) {
                        val names = prefs.getStringSet("named-topics", emptySet()).orEmpty() + name
                        prefs.edit().putStringSet("named-topics", names).apply()
                        savedTopics = names.toList()
                    }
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
            share = activeShare,
            linkedArticle = linkedArticle,
            store = store,
            collections = collections,
            initialCollection = currentCollection?.takeIf { it.settings.rule == null && !showingSharedDraft }?.id,
            initialTopic = topic.takeIf { inCatalog && !showingSharedDraft && linkedArticle == null },
            initialSection = activeSection?.takeIf { inCatalog && it.isNotBlank() && !showingSharedDraft && linkedArticle == null },
            pickedFiles = pendingFiles,
            ownedFileGrants = retainedFileGrants.toSet(),
            onFilesQueued = ::markFilesQueued,
            aiSettingsOpen = aiConnectionsOpen,
            onOpenAiSettings = {
                aiChatSession.reloadSettings()
                aiConnectionsOpen = true
            },
            availableTopics = assignableTopics,
            tagAliases = tagAliases,
            onDismiss = {
                addOpen = false
                linkedArticle = null
                clearPickedFiles()
                if (showingSharedDraft) onShareHandled()
                showingSharedDraft = false
            },
            onCreateTopic = { name ->
                synchronized(topicAppearanceLock) {
                    val names = prefs.getStringSet("named-topics", emptySet()).orEmpty() + name
                    prefs.edit().putStringSet("named-topics", names).apply()
                    savedTopics = names.toList()
                }
            },
            onOpenExisting = { id ->
                addOpen = false
                linkedArticle = null
                clearPickedFiles()
                if (showingSharedDraft) onShareHandled()
                showingSharedDraft = false
                clearReaderHistory()
                selectedFromCatalog = false
                initialCollectionAttachment = null
                initialFullscreenPosition = null
                initialFullscreenPlayback = null
                detailIds = listOf(id)
                selected = id
            },
            onFiles = { pickFiles.launch(arrayOf("image/*", "video/*", "application/pdf")) },
            onBuildCarousel = {
                addOpen = false
                linkedArticle = null
                clearPickedFiles()
                organizationError = null
                buildingCarousel = true
            },
            onSaved = { ids, attachmentError, destination, collectionId ->
                addOpen = false
                linkedArticle = null
                clearPickedFiles()
                if (showingSharedDraft) onShareHandled()
                showingSharedDraft = false
                restoreCatalogBeforeSearch()
                if (destination == CaptureDestination.Collections) {
                    recentCollectionsOpen = false
                    recentCollectionRoot = null
                    openCollection(collectionId)
                }
                else if (destination == CaptureDestination.Notes) {
                    notesSelectionReset++
                    nav = "Заметки"
                }
                else {
                    if (catalogLayout == CatalogLayout.Project) {
                        selectCatalogLayout(regularLayout.columns, regularLayout == CatalogLayout.Feed)
                    }
                    resetCatalog()
                    nav = "Библиотека"
                    saveRevision++
                }
                searchOpen = false
                searchCatalogReturn = null
                returnToSearch = false
                selectedFromCatalog = false
                clearReaderHistory()
                selected = null
                initialCollectionAttachment = null
                initialFullscreenPosition = null
                initialFullscreenPlayback = null
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val location = when (destination) {
                        CaptureDestination.Collections -> "В коллекциях"
                        CaptureDestination.Notes -> "В заметках"
                        CaptureDestination.Library -> "Сохранено"
                    }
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
        when (sheet) {
            "Фильтры" -> stateHolder.SaveableStateProvider("material-filters") {
                val filters = filterDraft.normalized(tagAliases)
                val awaitingProjectClassification = !projectScopeReady && (projectView || !favoritesOnly)
                val evaluation = rememberFilterEvaluation(
                    queryEngine.takeUnless { filtering || filterError != null || awaitingProjectClassification }, filters, filterDate,
                )
                MaterialFiltersSheet(
                    filters, evaluation, tagAliases,
                    onChange = { filterDraft = it },
                    onApply = { materialFilters = filters; sheet = null },
                    onClose = { sheet = null },
                    sectionLabel = filters.section?.ifBlank { "Без раздела" },
                    onOpenSections = { sheet = "Разделы" }.takeIf { eligibleTopic != null },
                    scopeLabel = listOfNotNull("Проект".takeIf { projectView }, topic?.let { topicLabels[it] ?: if (it == "Без темы") "Входящие" else it },
                        selectedSource?.let(::catalogSourceLabel),
                        "Избранное".takeIf { favoritesOnly }, searchTagScope?.let { "#$it" },
                        normalizedQuery.takeIf(String::isNotBlank)?.let { "«$it»" },
                    ).joinToString(" · "),
                    today = filterDate.today, error = filterError,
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
            "Управление тегами" -> TagManager(catalogEntries, store) { sheet = null }
        }
        if (buildingCarousel) {
            PhotoCarouselSheet(all, store, eligibleTopic.takeIf { inCatalog },
                activeSection?.takeIf { inCatalog && it.isNotBlank() }, organizing, organizationError,
                collections, assignableTopics, tagAliases, currentCollection?.takeIf { it.settings.rule == null }?.id,
                onClose = { buildingCarousel = false }, onSave = { photos, title, saveTopic, saveSection, carouselOrganization ->
                    if (!organizing) {
                        organizing = true
                        organizationError = null
                        scope.launch {
                            try {
                                val id = withContext(Dispatchers.IO) { store.savePhotoCarousel(photos, title, saveTopic, saveSection, carouselOrganization) }
                                buildingCarousel = false
                                restoreCatalogBeforeSearch()
                                if (catalogLayout == CatalogLayout.Project) {
                                    selectCatalogLayout(regularLayout.columns, regularLayout == CatalogLayout.Feed)
                                }
                                resetCatalog()
                                nav = "Библиотека"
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
                var quickEditError by rememberSaveable(id) { mutableStateOf<String?>(null) }
                MaterialTopicSheet(entry, catalogEntries, savingQuickEdit, onClose = { quickEditId = null },
                    savedTopics = assignableTopics, editTitle = true, error = quickEditError) { title, organization ->
                    if (!savingQuickEdit) {
                        savingQuickEdit = true
                        quickEditError = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.updateMaterialMetadata(id, title, organization) }
                                quickEditId = null
                                postNotice("Материал обновлён")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                quickEditError = e.message?.take(250) ?: "Попробуйте сохранить изменения ещё раз."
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
                var saving by remember(id) { mutableStateOf(false) }
                var error by rememberSaveable(id) { mutableStateOf<String?>(null) }
                MaterialEditor(entry,
                    suggestions = remember(catalogEntries, tagCatalog, tagAliases) { tagCatalog.ownTags(catalogEntries.flatMap(LibraryEntry::manualTags), tagAliases) }, aliases = tagAliases,
                    topics = assignableTopics, saving = saving, error = error,
                    onDismiss = { editId = null }, onSave = { title, note, newTopic, newTags ->
                    if (!saving) {
                        if (title == null && note == null && newTopic == null && newTags == null) {
                            editId = null
                            return@MaterialEditor
                        }
                        saving = true
                        error = null
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    store.edit(id, requirePresent = true) { record ->
                                        note?.let { record.put("note", it) }
                                        title?.let {
                                            if (entry.source == "Instagram" && record.text("recoveryTitleOrigin") != "user") {
                                                record.put("recoverySourceHeading", entry.title)
                                            }
                                            record.put("title", it).put("recoveryTitleOrigin", "user")
                                        }
                                        newTopic?.let { record.put("topic", it).put("recoveryTopicEdited", true) }
                                        newTags?.let { record.put("tags", JSONArray(it)).put("recoveryTagsEdited", true) }
                                    }
                                }
                                editId = null
                                postNotice("Материал обновлён")
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message?.take(250) ?: "Не удалось сохранить материал"
                            } finally {
                                saving = false
                            }
                        }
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
            var query by rememberSaveable(id) { mutableStateOf("") }
            var updateError by rememberSaveable(id) { mutableStateOf<String?>(null) }
            val destinations = collections.filter { it.settings.rule == null }
            LaunchedEffect(id) {
                if (chosen == null) chosen = withContext(Dispatchers.IO) { store.collectionsFor(id).toList() }
            }
            PostActionSheet("В коллекцию", { collectionItem = null }, busy = updating) {
                HubSearchField(query, { query = it.take(100) }, "Поиск коллекции", enabled = !updating)
                Text("Выбрано: ${chosen.orEmpty().size}", style = HubType.Metadata, color = HubPalette.Muted)
                val matching = destinations.filter { collectionPath(it, collectionsById).contains(query.trim(), true) }
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(matching, key = { it.id }) { entry ->
                        HubCollectionRow(entry, collectionPath(entry, collectionsById), materialById, store,
                            entry.id in chosen.orEmpty(), onClick = {
                                val current = chosen.orEmpty()
                                chosen = if (entry.id in current) current - entry.id else current + entry.id
                            }, enabled = chosen != null && !updating)
                    }
                }
                if (matching.isEmpty()) Text(if (query.isBlank()) "У вас пока нет коллекций" else "Коллекции не найдены",
                    style = HubType.Body)
                updateError?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = HubType.Body, color = MaterialTheme.colorScheme.error)
                }
                if (destinations.isNotEmpty()) HubPrimaryButton("Сохранить выбор", enabled = chosen != null, busy = updating, onClick = {
                    if (chosen != null && !updating) {
                        updateError = null
                        updating = true
                        scope.launch {
                            try {
                                val shown = destinations.mapTo(hashSetOf(), LibraryCollection::id)
                                withContext(Dispatchers.IO) { store.setMaterialCollections(id, chosen.orEmpty().toSet().intersect(shown), shown) }
                                collectionItem = null
                                postNotice("Коллекции обновлены")
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { updateError = "Не удалось обновить коллекции. Попробуйте ещё раз." }
                            finally { updating = false }
                        }
                    }
                })
                PostAction("add", "Новая коллекция") {
                    if (!updating) {
                        collectionItem = null
                        val readyDestinations = if (chosen == null) emptyList() else destinations.map(LibraryCollection::id)
                        startCollection(collection, id, chosen.orEmpty(), readyDestinations)
                    }
                }
            }
        }
        mediaFileError?.let { error ->
            AlertDialog(onDismissRequest = { mediaFileError = null }, title = { Text("Не удалось сохранить файл") },
                text = { Text(error) },
                confirmButton = { TextButton(onClick = { mediaFileError = null }) { Text("Закрыть") } })
        }
        if (shareError) {
            AlertDialog(onDismissRequest = { shareError = false },
                title = { Text("Не удалось открыть меню «Поделиться»") },
                confirmButton = { TextButton(onClick = { shareError = false }) { Text("Закрыть") } })
        }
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

internal fun readSharedAttachments(
    context: android.content.Context,
    store: LibraryStore,
    uris: List<Uri>,
    mimeHint: String? = null,
    stagingDirectory: File? = null,
    checkActive: () -> Unit = {},
    fileCopied: (Int) -> Unit = {},
    imageOnly: Boolean = false,
    draftMediaRoot: File? = null,
): JSONArray {
    require(uris.size<=40){"Можно добавить до 40 файлов за раз"}
    val arrays=JSONArray()
    for ((index, uri) in uris.withIndex()) {
        checkActive()
        val checkpoint = stagingDirectory?.resolve("$index.json")?.let(::androidAtomicFile)
        val prior = checkpoint?.let { runCatching { JSONObject(it.readFully().decodeToString()) }.getOrNull() }
        if (prior != null && store.localFile(prior)?.let { it.length() == prior.optLong("byteSize") } == true) {
            arrays.put(prior)
            fileCopied(index + 1)
            continue
        }
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.substringAfterLast('/')?.substringAfterLast('\\')?.take(160)
            ?: uri.lastPathSegment?.takeIf { uri.scheme == "file" }?.take(160).orEmpty()
        val extension = displayName.substringAfterLast('.', "").lowercase()
        val types = MimeTypeMap.getSingleton()
        val mime = sequenceOf(resolver.getType(uri), types.getMimeTypeFromExtension(extension), mimeHint)
            .filterNotNull().firstOrNull {
                !it.endsWith("/*") && (it.startsWith("image/") || it.startsWith("video/") || it == "application/pdf")
            } ?: throw IllegalArgumentException("Формат файла не поддерживается")
        require(!imageOnly || mime.startsWith("image/")) { "В заметку можно добавить только изображения" }
        val targetRoot = draftMediaRoot ?: store.mediaRoot
        val tmp = if (stagingDirectory == null) File(targetRoot, ".incoming-${UUID.randomUUID()}")
            else stagingDirectory.resolve("$index.part")
        try {
            resolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(tmp).use { out ->
                    copyBounded(input, out, 64L * 1024 * 1024, checkActive)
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
            checkActive()
            installVerifiedMediaDownload(tmp, targetRoot)
            if (checkpoint != null) {
                val output = checkpoint.startWrite()
                try {
                    output.write(attachment.toString().toByteArray())
                    checkpoint.finishWrite(output)
                } catch (failure: Exception) {
                    checkpoint.failWrite(output)
                    throw failure
                }
            }
            arrays.put(attachment)
            fileCopied(index + 1)
        }finally{tmp.delete()}
    }
    return arrays
}

private fun androidAtomicFile(file: File) = android.util.AtomicFile(file)
