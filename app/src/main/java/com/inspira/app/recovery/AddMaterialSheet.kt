@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ImportPanel { Entry, Form, Topic, Section, Collections, Notes, Tags, Description }
private enum class PreviewState { Loading, Available, Unavailable }

private data class ImportAiRequest(
    val config: RecoveryAiConfig, val evidence: String, val topics: List<String>,
    val collections: List<LibraryCollection>, val tags: List<String>, val connectionRevision: String,
)

private val importSuggestionSaver = listSaver<ImportSuggestion?, Any>(
    save = { suggestion ->
        if (suggestion == null) emptyList() else listOf(
            suggestion.title.orEmpty(), suggestion.topic.orEmpty(), ArrayList(suggestion.collections),
            ArrayList(suggestion.tags), suggestion.destination?.name.orEmpty(),
        )
    },
    restore = { values ->
        @Suppress("UNCHECKED_CAST")
        ImportSuggestion(
            title = (values[0] as String).takeIf(String::isNotBlank),
            topic = (values[1] as String).takeIf(String::isNotBlank),
            collections = (values[2] as List<String>).toSet(),
            tags = values[3] as List<String>,
            destination = CaptureDestination.entries.firstOrNull { it.name == values[4] },
        )
    },
)

private fun ImportSuggestion.reviewState(): ImportAiState =
    if (topic == null) ImportAiState.REVIEW_REQUIRED else ImportAiState.COMPLETED

@Composable
internal fun AddMaterialSheet(
    share: Intent?, linkedArticle: String?, store: LibraryStore,
    availableTopics: List<String>, tagAliases: TagAliases,
    collections: List<LibraryCollection>, initialCollection: String?, initialTopic: String?, initialSection: String?,
    pickedFiles: List<String>, onDismiss: () -> Unit, onCreateTopic: (String) -> Unit,
    onOpenExisting: (String) -> Unit, onFiles: () -> Unit, onBuildCarousel: () -> Unit,
    onSaved: (List<String>, String?, CaptureDestination, String?) -> Unit,
    previewLoader: (android.content.Context, String) -> ImportPreview? = ::loadImportPreview,
    ownedFileGrants: Set<String> = emptySet(),
    onFilesQueued: (Set<String>) -> Unit = {},
    aiSettingsOpen: Boolean = false,
    onOpenAiSettings: () -> Unit = {},
    aiSender: (suspend (RecoveryAiConfig, String, org.json.JSONObject) -> String)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val aiSettings = remember(context) { RecoveryAiSettings(context) }
    val aiClient = remember(context) { RecoveryAiClient(context) }
    val importPreferences = remember(context, store) { ImportPreferences(context, store.projectId) }
    val policy = remember(importPreferences) { importPreferences.read() }
    val shareText = remember(share) { sharedPayloadText(share) }
    val sharedLinks = remember(shareText) { linksFromText(shareText) }
    val sharedBody = shareText.takeIf { it.isNotBlank() && sharedLinks.isEmpty() }
    val allUris = remember(share, pickedFiles) { sharedImportUris(share) + pickedFiles.map(Uri::parse) }
    var excluded by rememberSaveable(share, pickedFiles) { mutableStateOf(emptyList<String>()) }
    val uris = remember(allUris, excluded) { allUris.distinct().filterNot { it.toString() in excluded } }
    val files by produceState<List<ImportFile>?>(null, uris) {
        value = if (uris.isEmpty()) emptyList() else withContext(Dispatchers.IO) { uris.map { describeImportFile(context, it) } }
    }
    var panel by rememberSaveable(share, linkedArticle, pickedFiles) {
        mutableStateOf(if (share != null || linkedArticle != null || pickedFiles.isNotEmpty()) ImportPanel.Form else ImportPanel.Entry)
    }
    var linkMode by rememberSaveable(share, linkedArticle, pickedFiles) {
        mutableStateOf(linkedArticle != null || sharedLinks.isNotEmpty() || share != null && allUris.isEmpty() && sharedBody == null)
    }
    var urlText by rememberSaveable(share, linkedArticle) { mutableStateOf(linkedArticle ?: sharedLinks.joinToString("\n")) }
    var collectionIds by rememberSaveable(share, initialCollection, policy.defaultCollection) {
        mutableStateOf(listOfNotNull(initialCollection ?: policy.defaultCollection))
    }
    var collectionsEdited by rememberSaveable { mutableStateOf(false) }
    val defaultTopic = policy.defaultTopic?.takeIf { it == "Без темы" || it in availableTopics }
    var topic by rememberSaveable(share, initialTopic, defaultTopic) {
        mutableStateOf(initialTopic ?: defaultTopic)
    }
    var useSuggestedTopic by rememberSaveable(share, initialTopic) { mutableStateOf(initialTopic == null && topic == null) }
    var tags by rememberSaveable(share) { mutableStateOf(emptyList<String>()) }
    var pickerTags by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var titleExpanded by rememberSaveable { mutableStateOf(false) }
    var manuallyEdited by rememberSaveable(share) { mutableStateOf(false) }
    var title by rememberSaveable(share) { mutableStateOf("") }
    var titleEdited by rememberSaveable(share) { mutableStateOf(false) }
    var note by rememberSaveable(share) { mutableStateOf("") }
    var manualDestination by rememberSaveable(share, initialCollection, initialTopic) {
        mutableStateOf(if (initialCollection != null) CaptureDestination.Collections else null)
    }
    var alsoLibrary by rememberSaveable(share, initialCollection) { mutableStateOf(initialCollection != null) }
    var alsoNotes by rememberSaveable(share) { mutableStateOf(false) }
    var alsoCollections by rememberSaveable(share, initialCollection, policy.defaultCollection) {
        mutableStateOf(initialCollection == null && collections.any { it.id == policy.defaultCollection && it.settings.rule == null })
    }
    var noteId by rememberSaveable(share) { mutableStateOf<String?>(null) }
    var noteTargetEdited by rememberSaveable { mutableStateOf(false) }
    var pickerNoteId by rememberSaveable(share) { mutableStateOf<String?>(null) }
    var noteBody by rememberSaveable(share) { mutableStateOf(sharedBody.orEmpty().take(32_000)) }
    var noteFolder by rememberSaveable(share) { mutableStateOf("") }
    var notePinned by rememberSaveable(share) { mutableStateOf(false) }
    var pickerNoteBody by rememberSaveable(share) { mutableStateOf("") }
    var pickerNoteFolder by rememberSaveable(share) { mutableStateOf("") }
    var pickerNotePinned by rememberSaveable(share) { mutableStateOf(false) }
    val noteFolders by store.noteFolders.collectAsState()
    var section by rememberSaveable(share, initialTopic, initialSection) { mutableStateOf(initialSection) }
    var sectionTopic by rememberSaveable(share, initialTopic) { mutableStateOf(initialTopic) }
    var sectionEdited by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf<ImportPanel?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val links = remember(urlText) { importLinksFromText(urlText) }
    var lastLinkIdentity by rememberSaveable(share, linkedArticle) { mutableStateOf(links.map(::canonicalUrl)) }
    var rejectedHashtags by rememberSaveable(share, linkedArticle) { mutableStateOf(emptyList<String>()) }
    var pickerRejectedHashtags by rememberSaveable(share, linkedArticle) { mutableStateOf(emptyList<String>()) }
    var localDuplicate by remember(links, uris) { mutableStateOf<String?>(null) }
    val inputError = when {
        links.size > MAX_LINKS_PER_SAVE -> "Максимум $MAX_LINKS_PER_SAVE ссылок за раз"
        urlText.isNotBlank() && links.isEmpty() -> "Введите полную ссылку с https:// или http://"
        else -> null
    }
    var preview by remember(urlText) { mutableStateOf<ImportPreview?>(null) }
    var previewState by remember(urlText) { mutableStateOf(PreviewState.Loading) }
    var duplicate by remember(urlText) { mutableStateOf<LibraryEntry?>(null) }
    var suggestion by rememberSaveable(urlText, stateSaver = importSuggestionSaver) { mutableStateOf<ImportSuggestion?>(null) }
    var aiState by remember(urlText) { mutableStateOf(suggestion?.reviewState() ?: ImportAiState.NOT_STARTED) }
    var consent by remember(urlText) { mutableStateOf<ImportAiRequest?>(null) }
    var request by remember(urlText) { mutableStateOf<ImportAiRequest?>(null) }
    var requestNumber by remember(urlText) { mutableIntStateOf(0) }
    var backgroundConsent by remember(urlText) { mutableStateOf<ImportAiApproval?>(null) }
    var backgroundApproval by remember(urlText) { mutableStateOf<ImportAiApproval?>(null) }
    val singleLink = links.singleOrNull()
    LaunchedEffect(urlText, singleLink) {
        if (singleLink == null) return@LaunchedEffect
        previewState = PreviewState.Loading
        val existing = withContext(Dispatchers.IO) { store.findImportLink(singleLink) }
        duplicate = existing
        if (existing != null) {
            preview = withContext(Dispatchers.IO) { existing.availableImportPreview(store) }
        } else if (policy.preview) {
            delay(400)
            preview = withContext(Dispatchers.IO) {
                try { previewLoader(context, singleLink) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
        }
        previewState = if (preview == null) PreviewState.Unavailable else PreviewState.Available
    }
    val entries by store.entries.collectAsState()
    val entriesById = remember(entries) { entries.associateBy { it.id } }
    val noteChoices = remember(entries) {
        entries.filter { it.savedInNotes && it.json.optBoolean("recoverySharedContent") &&
            it.catalogProjectReason() != "Пустая заметка" }.sortedByDescending(LibraryEntry::savedAt)
    }
    val topicCounts = remember(entries) { entries.groupingBy { it.topic }.eachCount() }
    val destinations = remember(collections) { collections.filter { it.settings.rule == null } }
    val topicCatalog = remember(availableTopics) { availableTopics.filterNot { it == "Без темы" || it == "Входящие" }.distinct() }
    val chosenCollections = collectionIds.intersect(destinations.mapTo(hashSetOf(), LibraryCollection::id))
    val config = aiSettings.config()
    val credentialReady = config.error == null && (config.provider == RecoveryAiProvider.Custom || aiSettings.hasCredential(config))
    val sharedCaption = remember(shareText, links) {
        if (links.isEmpty()) sharedBody.orEmpty()
        else if (importLinksFromText(shareText) == links) {
            linksFromText(shareText).fold(shareText) { text, link -> text.replace(link, "") }.trim()
        } else ""
    }
    val evidence = remember(preview, sharedCaption) {
        listOf(preview?.title.orEmpty(), preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty() },
            sharedCaption).filter(String::isNotBlank).distinct().joinToString("\n").take(2400)
    }
    val tagCatalog by store.tagCatalog.collectAsState()
    val existingTags = remember(entries, tagAliases, tagCatalog) { tagCatalog.ownTags(entries.flatMap(LibraryEntry::manualTags), tagAliases) }
    val aiTopics = topicCatalog.take(100)
    val aiCollections = destinations.take(80)
    LaunchedEffect(urlText, requestNumber) {
        val approved = request ?: return@LaunchedEffect
        if ((!aiSettings.hasCredential(approved.config) && approved.config.provider != RecoveryAiProvider.Custom) || approved.evidence.isBlank()) {
            aiState = ImportAiState.UNAVAILABLE
            return@LaunchedEffect
        }
        aiState = ImportAiState.ANALYZING
        try {
            val result = withContext(Dispatchers.IO) {
                val route = AiModelRoute(approved.config, approved.connectionRevision)
                val answer = RecoveryAiOrchestrator(aiSettings, aiClient).execute(route, { target ->
                    importAiPayload(target, approved.evidence, approved.topics, approved.collections, approved.tags)
                }, send = aiSender).text
                parseImportSuggestion(answer, approved.topics, approved.collections)
            }
            suggestion = result
            aiState = result.reviewState()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            aiState = ImportAiState.FAILED
        }
    }
    val effectiveAi = when {
        aiState == ImportAiState.ANALYZING || aiState == ImportAiState.QUEUED -> aiState
        !credentialReady && aiState == ImportAiState.NOT_STARTED -> ImportAiState.UNAVAILABLE
        else -> aiState
    }
    val localTopic = remember(singleLink, preview, sharedCaption, topicCatalog) {
        if (!policy.classifyLocally) return@remember null
        if (singleLink != null && sourceName(singleLink) == "Instagram") {
            InstagramTopicEvidence.match(listOf(preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty() }, sharedCaption),
                emptyList(), topicCatalog.toSet())?.topic
        } else {
            organizeLink(singleLink.orEmpty(), preview?.title.orEmpty(), preview?.description.orEmpty(),
                sharedCaption = sharedCaption).importTopic(topicCatalog)
        }
    }
    val selectedTopic = topic ?: suggestion?.topic?.takeIf { useSuggestedTopic && it in topicCatalog } ?: "Без темы".takeUnless { policy.classifyLocally }
    val displayedTopic = selectedTopic ?: localTopic
    val suggestedSections = remember(entries, displayedTopic) {
        displayedTopic?.let { topicSections(entries, it).map(TopicSection::name) }.orEmpty()
    }
    val placementSuggestion = remember(evidence, files, note, links, displayedTopic,
        suggestedSections, destinations, noteChoices, policy.classifyLocally) {
        if (!policy.classifyLocally || links.size > 1) null else suggestCaptureDestination(
            evidence, files.orEmpty(), note,
            topic = displayedTopic, sections = suggestedSections, collections = destinations, notes = noteChoices,
        )
    }
    val hasTopicContext = initialTopic != null || defaultTopic != null || topic != null
    val suggestedDestination = placementSuggestion?.destination?.takeUnless {
        it == CaptureDestination.Collections && placementSuggestion.collectionId == null && chosenCollections.isEmpty()
    }
    val aiCollectionIds = suggestion?.collections.orEmpty().toSet().intersect(destinations.map { it.id }.toSet())
    val aiDestination = suggestion?.destination?.takeIf {
        suggestedDestination == null && manualDestination == null && !hasTopicContext &&
            (it != CaptureDestination.Collections || aiCollectionIds.isNotEmpty())
    }
    val destination = manualDestination ?: CaptureDestination.Library.takeIf { hasTopicContext }
        ?: suggestedDestination ?: aiDestination ?: CaptureDestination.Library
    val duplicateId = localDuplicate ?: duplicate?.id?.takeIf { uris.isEmpty() }
    val inCollections = destination == CaptureDestination.Collections || alsoCollections || duplicateId != null
    val activeCollections = if (!inCollections) emptySet() else chosenCollections.ifEmpty {
        if (!collectionsEdited && destination == CaptureDestination.Collections)
            setOfNotNull(placementSuggestion?.collectionId).ifEmpty { aiCollectionIds.takeIf {
                suggestion?.destination == CaptureDestination.Collections
            }.orEmpty() }
        else emptySet()
    }
    val selectedNoteId = if (noteTargetEdited) noteId else placementSuggestion?.noteId
    val noteUnavailable = selectedNoteId != null && noteChoices.none { it.id == selectedNoteId }
    val noteSummary = if (noteUnavailable) "Запись недоступна · выберите другую"
        else entriesById[selectedNoteId]?.title?.ifBlank { "Заметка без названия" } ?: "Новая заметка"
    val inNotes = destination == CaptureDestination.Notes || alsoNotes
    val placement = CapturePlacement(destination == CaptureDestination.Library || alsoLibrary,
        inNotes, selectedNoteId.takeIf { inNotes },
        CaptureNoteDraft(noteBody, noteFolder, notePinned).takeIf { inNotes && selectedNoteId == null })
    val rejected = if (panel == ImportPanel.Tags) pickerRejectedHashtags else rejectedHashtags
    val rejectedKeys = remember(rejected, tagAliases) {
        rejected.mapTo(hashSetOf()) { tagKey(tagAliases.canonical(it)) } + rejected
    }
    val aiTags = tagAliases.display(suggestion?.tags.orEmpty()).filter(::isImportSemanticTag)
        .filterNot { tagKey(it) in rejectedKeys }.take(5)
    val selectedTags = alphabeticalTags(tagAliases.display(tags))
    val originalHashtags = (preview?.hashtags.orEmpty() + importSourceHashtags(sharedCaption)).distinctBy(::tagKey)
    val effectiveSection = if (sectionEdited || initialSection != null) section.takeIf { sectionTopic == displayedTopic }
        else placementSuggestion?.takeIf { it.topic == displayedTopic }?.section
    val contextualTags = remember(entries, displayedTopic, effectiveSection, tagAliases, existingTags) {
        val knownKeys = existingTags.mapTo(hashSetOf(), ::tagKey)
        val sectionKey = effectiveSection?.let(::topicSectionKey)
        val scoped = entries.asSequence().filter { it.topic == displayedTopic &&
            (sectionKey == null || it.topicSection?.let(::topicSectionKey) == sectionKey) }
            .flatMap { it.manualTags.asSequence() }.toList()
        tagAliases.display(scoped).filter { tagKey(it) in knownKeys }
    }
    val localTags = remember(singleLink, preview, sharedCaption, policy.classifyLocally, policy.autoTags, tagAliases, existingTags, contextualTags, rejectedKeys) {
        if (!policy.classifyLocally || !policy.autoTags) emptyList()
        else tagAliases.display(importLocalTagSuggestions(singleLink.orEmpty(), preview?.title.orEmpty(),
            preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty() }, sharedCaption,
            catalog = (contextualTags + existingTags).distinctBy(::tagKey))).filterNot { tagKey(it) in rejectedKeys }.take(5)
    }
    val topicSummary = displayedTopic?.takeUnless { it == "Без темы" } ?: "Входящие"
    val collectionSummary = when (activeCollections.size) {
        0 -> if (destinations.isEmpty()) "Создать коллекцию" else "Выбрать коллекции"
        1 -> destinations.first { it.id in activeCollections }.name
        else -> "Выбрано: ${activeCollections.size}"
    }
    val sourceTitle = preview?.distinctImportTitle()?.takeIf(String::isNotBlank)
        ?: files?.takeIf { it.size == 1 }?.firstOrNull()?.name.orEmpty()
    val proposedTitle = suggestion?.title?.let {
        importPreviewTitle(it, preview?.author.orEmpty(),
            preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty().ifBlank { sharedCaption } },
            preview?.source.orEmpty())
    }.orEmpty()
    val displayedTitle = if (titleEdited) title else proposedTitle.ifBlank { sourceTitle }
    val addingToExistingLink = uris.isNotEmpty() && duplicate != null && singleLink?.let(::canAssociateSharedMedia) == true
    val standaloneNote = inNotes && !placement.inLibrary && !inCollections && selectedNoteId == null &&
        links.isEmpty() && uris.isEmpty() && sharedBody != null
    val canSave = !busy && (!inCollections || activeCollections.isNotEmpty()) && (!inNotes || !noteUnavailable) &&
        (!standaloneNote || noteBody.isNotBlank()) && inputError == null &&
        (links.isNotEmpty() || uris.isNotEmpty() || sharedBody != null) &&
        (uris.isEmpty() || files != null && files.orEmpty().all { it.readable })

    fun changeLink(next: String) {
        if (next != urlText) {
            val nextIdentity = importLinksFromText(next).map(::canonicalUrl)
            if (nextIdentity.isNotEmpty()) {
                if (lastLinkIdentity.isNotEmpty() && nextIdentity != lastLinkIdentity) {
                    title = ""
                    titleEdited = false
                    tags = emptyList()
                    rejectedHashtags = emptyList()
                }
                lastLinkIdentity = nextIdentity
            }
            urlText = next
        }
        feedback = null
    }

    val formScroll = key(share, linkedArticle, pickedFiles) { rememberScrollState() }
    var showingAlso by rememberSaveable(share, linkedArticle, pickedFiles) { mutableStateOf(false) }

    fun changePanel(next: ImportPanel) {
        if (next != panel) focus.clearFocus()
        if (next == ImportPanel.Topic && destination != CaptureDestination.Library) manualDestination = destination
        if (next == ImportPanel.Tags) {
            pickerTags = selectedTags
            pickerRejectedHashtags = rejectedHashtags
        }
        if (next == ImportPanel.Notes) {
            pickerNoteId = selectedNoteId
            pickerNoteBody = noteBody
            pickerNoteFolder = noteFolder
            pickerNotePinned = notePinned
        }
        query = ""
        creating = null
        panel = next
    }

    fun save() {
        if (!canSave || duplicateId != null) return
        busy = true
        feedback = null
        val cancelAnalysis = effectiveAi == ImportAiState.QUEUED || effectiveAi == ImportAiState.ANALYZING
        if (cancelAnalysis) {
            request = null
            requestNumber++
            aiState = ImportAiState.FAILED
        }
        scope.launch {
            try {
                val overrides = ImportEdits(
                    title = if (links.size <= 1) (if (titleEdited) title else proposedTitle) else "",
                    note = note, tagsEdited = true,
                    semanticTagsOnly = true,
                    classification = when {
                        manuallyEdited -> ImportAiState.MANUALLY_CORRECTED
                        cancelAnalysis -> ImportAiState.FAILED
                        else -> effectiveAi
                    },
                    modelTitle = !titleEdited && proposedTitle.isNotBlank(),
                    titleEdited = titleEdited && links.size <= 1,
                    knownTopics = topicCatalog.toSet(),
                    previewTitle = if (!titleEdited && singleLink != null) preview?.distinctImportTitle().orEmpty() else "",
                    originalInputUrl = linksFromText(urlText).singleOrNull().orEmpty(),
                    sourcePreview = preview.takeIf { singleLink != null },
                    backgroundAi = backgroundApproval.takeIf { singleLink != null && uris.isEmpty() && !manuallyEdited && placement.inLibrary },
                    capturePlacement = placement,
                )
                val savedTopic = if (placement.inLibrary) selectedTopic else "Без темы"
                val savedSection = effectiveSection.takeIf { placement.inLibrary }
                if (standaloneNote) {
                    val id = withContext(Dispatchers.IO) {
                        store.saveSharedContent(noteBody, org.json.JSONArray(), tags = selectedTags,
                            saveInNotes = true, importEdits = overrides.copy(capturePlacement = CapturePlacement(inLibrary = false)),
                            configureNote = { it.applyNoteOrganization(noteFolder.takeIf { folder -> folder in noteFolders }.orEmpty(), notePinned, null) })
                    }
                    onSaved(listOf(id), "Заметка сохранена", CaptureDestination.Notes, null)
                    return@launch
                }
                if (share == null && links.isEmpty() && uris.isNotEmpty()) {
                    val transferred = withContext(Dispatchers.IO) {
                        val persisted = context.contentResolver.persistedUriPermissions
                            .filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri }
                        if (!uris.all { it.scheme == "content" && it in persisted }) return@withContext null
                        val raw = uris.map(Uri::toString)
                        val owned = ownedFileGrants.intersect(raw.toSet())
                        val draft = ImportFileDraft(raw, owned, files.orEmpty().firstOrNull()?.name.orEmpty(),
                            "", savedTopic, savedSection, selectedTags, activeCollections, overrides)
                        val job = queueFileImport(store, draft)
                        runCatching { scheduleFileImport(context, store.projectId, job) }
                        owned
                    }
                    if (transferred != null) {
                        onFilesQueued(transferred)
                        return@launch
                    }
                }
                val result = withContext(Dispatchers.IO) {
                    val assets = readSharedAttachments(context, store, uris, share?.type)
                    val separateFiles = uris.isNotEmpty() && links.isNotEmpty() && singleLink?.let(::canAssociateSharedMedia) != true
                    val linkEdits = if (separateFiles && placement.inNotes) overrides.copy(
                        capturePlacement = placement.copy(inNotes = false, noteId = null, newNote = null),
                    ) else overrides
                    val saved = if (links.isEmpty()) emptyList() else store.saveLinks(
                        links, savedTopic, selectedTags, shareText, collectionIds = activeCollections,
                        topicSection = savedSection, importEdits = linkEdits, preserveExisting = true,
                        requireNew = uris.isEmpty() && links.size == 1, allowExistingOnly = uris.isNotEmpty(),
                    ).also { ids ->
                        if (overrides.backgroundAi != null) ids.mapNotNull(store::find).forEach {
                            runCatching { scheduleBackgroundImportAi(context, store.projectId, it) }
                        }
                    }
                    if (saved.isEmpty()) {
                        listOf(store.saveSharedContent(sharedBody.orEmpty(), assets, savedTopic, selectedTags,
                            collectionIds = activeCollections, topicSection = savedSection, importEdits = overrides,
                                preventDuplicateFiles = true)) to null
                    } else if (uris.isEmpty()) saved to null else {
                        try {
                            val existing = singleLink?.takeIf(::canAssociateSharedMedia)
                            val id = if (existing != null) saved.single().also { store.attachFiles(it, assets.objects()) }
                                else store.saveSharedContent(sharedCaption, assets, savedTopic, selectedTags,
                                    collectionIds = activeCollections, topicSection = savedSection, importEdits = linkEdits)
                            (saved + id).distinct() to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            saved to "Ссылки сохранены. Вложения недоступны"
                        }
                    }.let { result ->
                        if (separateFiles && placement.inNotes) {
                            try {
                                store.addImportNote(result.first, placement.noteId, placement.newNote)
                                result
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { result.first to "Материалы сохранены. Не удалось прикрепить их к заметке" }
                        } else result
                    }
                }
                val navigateCollection = activeCollections.singleOrNull()
                onSaved(result.first, result.second ?: "Сохранено · Коллекций: ${activeCollections.size}".takeIf { activeCollections.size > 1 },
                    destination, navigateCollection)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DuplicateImportException) {
                localDuplicate = e.materialId
            } catch (e: Exception) {
                feedback = e.message ?: "Сохранить не удалось"
            } finally {
                busy = false
            }
        }
    }

    fun createImportDestination(name: String, kind: ImportPanel) {
        creating = null
        if (kind == ImportPanel.Topic) {
            onCreateTopic(name)
            topic = name
            manuallyEdited = true
            query = ""
        } else {
            busy = true
            scope.launch {
                try {
                    val id = withContext(Dispatchers.IO) { store.createCollection(name) }
                    collectionIds = (activeCollections + id).toList()
                    collectionsEdited = true
                    manuallyEdited = true
                    changePanel(ImportPanel.Form)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { feedback = "Не удалось создать коллекцию" }
                finally { busy = false }
            }
        }
    }

    val inPicker = panel != ImportPanel.Entry && panel != ImportPanel.Form
    val description = preview?.let { it.originalCaption.ifBlank { it.description } } ?: sharedBody.orEmpty()
    val close: () -> Unit = { if (inPicker) changePanel(ImportPanel.Form) else onDismiss() }
    val analyzingAi = aiState in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING)
    if (!aiSettingsOpen) KnowledgeBottomSheet(close, busy, panel, Modifier.testTag("import-form")) {
            RecoverySheetHeader(when (panel) {
                ImportPanel.Topic -> "Тема"
                ImportPanel.Section -> "Подраздел"
                ImportPanel.Collections -> "Коллекции"
                ImportPanel.Notes -> "Заметки"
                ImportPanel.Tags -> "Теги материала"
                ImportPanel.Description -> "Описание публикации"
                else -> "Добавить материал"
            }, if (inPicker) "Назад к материалу" else "Закрыть добавление", close, busy)
            val searchLabel = when (panel) {
                ImportPanel.Topic -> "Поиск темы"
                ImportPanel.Collections -> "Поиск коллекции".takeIf { destinations.size >= 6 }
                ImportPanel.Section -> "Поиск подраздела".takeIf { suggestedSections.size >= 6 }
                ImportPanel.Notes -> "Поиск заметки".takeIf { noteChoices.size >= 6 }
                else -> null
            }
            if (searchLabel != null) {
                HubSearchField(query, { query = it.take(100) },
                    searchLabel, Modifier.fillMaxWidth())
            }
            Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                val scroll = if (panel == ImportPanel.Form) formScroll else key(panel) { rememberScrollState() }
                Column(Modifier.fillMaxWidth().captureFade(panel, ScreenMotionMs).verticalScroll(scroll)
                    .testTag("import-panel-scroll").padding(vertical = if (panel == ImportPanel.Form) 4.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (panel == ImportPanel.Form) 6.dp else 8.dp)) {
                    when (panel) {
                        ImportPanel.Entry -> {
                            ImportActionRow("clipboard", "Вставить ссылку", "Instagram, YouTube и другие сайты", primary = true, modifier = Modifier.testTag("paste-link")) {
                                val pasted = readImportClipboard(context)
                                if (pasted.isNotBlank()) changeLink(pasted)
                                linkMode = true
                                changePanel(ImportPanel.Form)
                            }
                            ImportActionRow("folder", "Выбрать файлы", "С устройства", onClick = onFiles)
                            ImportActionRow("stack", "Создать карусель", "Из сохранённых материалов", onClick = onBuildCarousel)
                        }
                        ImportPanel.Topic -> {
                            TextButton(onClick = { creating = ImportPanel.Topic }, enabled = !busy) {
                                Glyph("add", HubPalette.Accent, 20.dp)
                                Spacer(Modifier.width(HubDimensions.ItemGap))
                                Text("Создать тему")
                            }
                            if (creating == ImportPanel.Topic) ImportDestinationName(topicCatalog + listOf("Входящие", "Без темы"),
                                onCancel = { creating = null }, onCreate = { createImportDestination(it, ImportPanel.Topic) })
                            if (query.isBlank()) {
                                if (policy.classifyLocally) HubSelectionRow("Автоматически", topic == null && (suggestion?.topic == null || !useSuggestedTopic),
                                    onClick = {
                                        topic = null
                                        useSuggestedTopic = false
                                        manuallyEdited = true
                                    }, supporting = localTopic ?: "При недостатке данных — Входящие",
                                    leading = { Glyph("star", HubPalette.Accent, 24.dp) })
                                suggestion?.topic?.takeIf { it in topicCatalog }?.let { suggested ->
                                    HubSelectionRow("Предложение AI", topic == null && useSuggestedTopic,
                                        onClick = { topic = null; useSuggestedTopic = true; manuallyEdited = true },
                                        supporting = suggested, leading = { TopicIllustration(suggested, 24.dp) })
                                }
                                HubTopicRow("Без темы", selectedTopic == "Без темы",
                                    onClick = { topic = "Без темы"; manuallyEdited = true })
                            }
                            val matching = topicCatalog.filter { it.contains(query.trim(), ignoreCase = true) }
                            val frequent = if (query.isBlank()) matching.filter { (topicCounts[it] ?: 0) > 0 }
                                .sortedByDescending { topicCounts[it] }.take(4) else emptyList()
                            val remaining = matching - frequent.toSet()
                            listOf("Часто используемые" to frequent, (if (frequent.isEmpty()) "Все темы" else "Остальные темы") to remaining).forEach { (label, names) ->
                                if (names.isNotEmpty()) {
                                    Text(label, style = HubType.CardTitle)
                                    names.forEach { name ->
                                        HubSelectionRow(name, topic == name, onClick = { topic = name; manuallyEdited = true },
                                            supporting = topicCounts[name]?.let { "$it материалов" }, leading = { TopicIllustration(name, 24.dp) })
                                    }
                                }
                            }
                            if (query.isNotBlank() && matching.isEmpty()) Text("Темы не найдены", style = HubType.Body)
                        }
                        ImportPanel.Collections -> {
                            TextButton(onClick = { creating = ImportPanel.Collections }, enabled = !busy) {
                                Glyph("add", HubPalette.Accent, 20.dp)
                                Spacer(Modifier.width(HubDimensions.ItemGap))
                                Text("Создать коллекцию")
                            }
                            if (creating == ImportPanel.Collections) ImportDestinationName(destinations.map { it.name },
                                onCancel = { creating = null }, onCreate = { createImportDestination(it, ImportPanel.Collections) })
                            if (activeCollections.isNotEmpty()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Выбрано: ${activeCollections.size}", Modifier.weight(1f), style = HubType.Metadata, color = HubPalette.Muted)
                                if (activeCollections.isNotEmpty()) TextButton(onClick = {
                                    collectionIds = emptyList()
                                    collectionsEdited = true
                                    manuallyEdited = true
                                }, enabled = !busy) { Text("Снять все") }
                            }
                            val byId = remember(collections) { collections.associateBy(LibraryCollection::id) }
                            val matching = destinations.filter { collectionPath(it, byId).contains(query.trim(), true) }
                            Column(Modifier.testTag("organization-collections"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                matching.forEach { item ->
                                    HubCollectionRow(item, collectionPath(item, byId), entriesById, store,
                                        item.id in activeCollections, onClick = {
                                            collectionIds = if (item.id in activeCollections) (activeCollections - item.id).toList()
                                                else (activeCollections + item.id).toList()
                                            collectionsEdited = true
                                            manuallyEdited = true
                                        }, enabled = !busy)
                                }
                            }
                            if (matching.isEmpty()) Text(if (query.isBlank()) "У вас пока нет коллекций" else "Коллекции не найдены", style = HubType.Body)
                        }
                        ImportPanel.Section -> {
                            displayedTopic?.takeUnless { it == "Без темы" }?.let { name ->
                                Text(name, style = HubType.Metadata, color = HubPalette.Muted)
                                fun selectSection(choice: String?) {
                                    manualDestination = destination
                                    topic = name
                                    sectionTopic = name
                                    section = choice
                                    sectionEdited = true
                                    manuallyEdited = true
                                }
                                HubSelectionRow("Без подраздела", effectiveSection == null,
                                    onClick = { selectSection(null) }, enabled = !busy)
                                val sectionOptions = (listOfNotNull(effectiveSection) + suggestedSections)
                                    .distinctBy(::topicSectionKey)
                                sectionOptions.filter { it.contains(query.trim(), true) }.forEach { item ->
                                    HubSelectionRow(item, topicSectionKey(item) == effectiveSection?.let(::topicSectionKey),
                                        onClick = { selectSection(item) }, enabled = !busy)
                                }
                                if (creating == ImportPanel.Section) ImportDestinationName(sectionOptions,
                                    onCancel = { creating = null }, onCreate = {
                                        selectSection(cleanTopicSectionName(it))
                                        creating = null
                                    })
                                else TextButton(onClick = { creating = ImportPanel.Section }, enabled = !busy) {
                                    Text("Создать подраздел")
                                }
                            }
                        }
                        ImportPanel.Description -> Text(description, style = HubType.Body)
                        ImportPanel.Notes -> {
                            HubSelectionRow("Новая заметка", pickerNoteId == null, onClick = { pickerNoteId = null })
                            val matching = noteChoices.filter { it.id != duplicateId && it.title.contains(query.trim(), true) }
                            matching.forEach { existing ->
                                HubSelectionRow(existing.title.ifBlank { "Заметка без названия" }, pickerNoteId == existing.id,
                                    onClick = { pickerNoteId = existing.id }, leading = { Glyph("edit", HubPalette.Accent, 22.dp) })
                            }
                            if (query.isNotBlank() && matching.isEmpty()) Text("Заметки не найдены", style = HubType.Body)
                            if (pickerNoteId == null) {
                                OutlinedTextField(pickerNoteBody, { pickerNoteBody = it.take(32_000) },
                                    Modifier.fillMaxWidth().testTag("capture-note-body"), label = { Text("Текст заметки") },
                                    minLines = 2, maxLines = 5, enabled = !busy)
                                if (noteFolders.isNotEmpty()) {
                                    Text("Папка заметки", style = HubType.CardTitle)
                                    HubSelectionRow("Без папки", pickerNoteFolder.isBlank(),
                                        onClick = { pickerNoteFolder = "" }, enabled = !busy)
                                    noteFolders.forEach { folder ->
                                        HubSelectionRow(folder, pickerNoteFolder == folder,
                                            onClick = { pickerNoteFolder = folder }, enabled = !busy)
                                    }
                                }
                                HubSelectionRow("Закрепить заметку", pickerNotePinned,
                                    onClick = { pickerNotePinned = !pickerNotePinned }, multiple = true, enabled = !busy)
                            }
                        }
                        ImportPanel.Tags -> {
                            val recent = remember(entries, tagAliases, displayedTopic, localTags, aiTags) {
                                val related = (localTags + aiTags).mapTo(hashSetOf(), ::tagKey)
                                val used = entries.sortedByDescending { it.savedAt }.asSequence()
                                    .flatMap { entry -> entry.manualTags.asSequence().filter {
                                        (displayedTopic != null && displayedTopic != "Без темы" && displayedTopic == entry.topic) ||
                                            tagKey(it) in related
                                    } }
                                tagAliases.display(used.distinct().take(10).toList())
                            }
                            TagPicker(pickerTags, { pickerTags = it }, query,
                                { query = it.take(400) }, existingTags, tagAliases, !busy, Modifier.testTag("organization-tags"),
                                sources = TagSuggestionSources(ai = aiTags, local = localTags,
                                    recent = recent, hashtags = originalHashtags.filter { hashtag ->
                                        matchingHashtagTag(hashtag, existingTags, tagAliases) != null ||
                                            isImportSemanticTag(hashtag.removePrefix("#"))
                                    }, contextual = contextualTags),
                                dismissedHashtags = pickerRejectedHashtags.toSet(),
                                onDismissHashtag = { key -> pickerRejectedHashtags += key }, captureMode = true)
                        }
                        ImportPanel.Form -> {
                            if (linkMode) {
                                LinkInput(urlText, enabled = !busy, invalid = inputError != null,
                                    onChange = ::changeLink, onPaste = {
                                        val value = readImportClipboard(context)
                                        if (value.isBlank()) feedback = "В буфере обмена нет ссылки"
                                        else changeLink(value)
                                    }, onCopy = {
                                        runCatching {
                                            requireNotNull(context.getSystemService(ClipboardManager::class.java))
                                                .setPrimaryClip(ClipData.newPlainText("Ссылка", urlText))
                                        }.onFailure { feedback = "Не удалось скопировать ссылку" }
                                    })
                                inputError?.let { Text(it, style = HubType.Body, color = HubPalette.Danger) }
                            }
                            singleLink?.let { url ->
                                val original = linksFromText(urlText).singleOrNull() ?: url
                                val metadata = preview ?: ImportPreview(importSource(url),
                                    if (instagramPostIdentity(url)?.first == "reel") "Reels" else "")
                                ImportPreviewCard(metadata, original,
                                    displayTitle = displayedTitle,
                                    suggestedTitle = !titleEdited && proposedTitle.isNotBlank(),
                                    modifier = if (preview != null) Modifier.captureFade(previewState) else Modifier,
                                    onDescription = { changePanel(ImportPanel.Description) },
                                    onEditTitle = if (!addingToExistingLink && duplicateId == null) {
                                        { titleExpanded = !titleExpanded }
                                    } else null,
                                    onOpenOriginal = {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(original))) }
                                            .onFailure { feedback = "Не удалось открыть оригинал" }
                                    })
                                if (titleExpanded && !addingToExistingLink && duplicateId == null) {
                                    CaptureTitleField(displayedTitle, !busy) {
                                        title = it; titleEdited = true; manuallyEdited = true
                                    }
                                }
                                when (previewState) {
                                    PreviewState.Loading -> if (policy.preview) Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Text("Получаем сведения о публикации",
                                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.Metadata)
                                    }
                                    PreviewState.Unavailable -> if (policy.preview) Text(
                                        "Сведения о публикации недоступны. Ссылку можно сохранить.",
                                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.Metadata, color = HubPalette.Muted)
                                    PreviewState.Available -> Unit
                                }
                            }
                            if (links.size > 1) {
                                Text("Ссылок к сохранению: ${links.size}", style = HubType.CardTitle)
                                Text("Тема, теги и заметка применятся к новым материалам.",
                                    style = HubType.Metadata, color = HubPalette.Muted)
                            }
                            if (uris.isNotEmpty()) {
                                Text("Файлы · ${uris.size}", style = HubType.CardTitle)
                                if (files == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                files.orEmpty().firstOrNull { it.readable && it.mime.startsWith("image/") }?.let { file ->
                                    if (file.uri.scheme == "file") {
                                        LocalPicture(file.uri.path?.let({ java.io.File(it) }), "Предпросмотр ${file.name}",
                                            Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(HubDimensions.FieldRadius)),
                                            fit = true, target = 400)
                                    } else {
                                        val request = remember(context, file.uri) {
                                            coil3.request.ImageRequest.Builder(context).data(file.uri).size(400, 400).build()
                                        }
                                        val painter = coil3.compose.rememberAsyncImagePainter(request)
                                        val state by painter.state.collectAsState()
                                        if (state is coil3.compose.AsyncImagePainter.State.Success) {
                                            androidx.compose.foundation.Image(
                                                painter = painter, contentDescription = "Предпросмотр ${file.name}",
                                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                                modifier = Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(10.dp)),
                                            )
                                        } else {
                                            ImportStatus("image", if (state is coil3.compose.AsyncImagePainter.State.Error)
                                                "Предпросмотр недоступен" else "Загружается предпросмотр файла")
                                        }
                                    }
                                }
                                files.orEmpty().forEach { file ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(file.name, style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text(if (file.readable) listOfNotNull(file.mime.takeIf(String::isNotBlank),
                                                file.bytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) }).joinToString(" · ")
                                            else "Нет доступа", style = HubType.Metadata, color = if (file.readable) HubPalette.Muted else HubPalette.Danger)
                                        }
                                        HubIcon("close", "Убрать ${file.name}", {
                                            excluded = excluded + file.uri.toString()
                                            localDuplicate = null
                                        }, enabled = !busy)
                                    }
                                }
                            }
                            sharedBody?.let {
                                ImportPreviewCard(ImportPreview("Общий доступ Android", "Текст",
                                    description = it), displayTitle = displayedTitle,
                                    onDescription = { changePanel(ImportPanel.Description) })
                            }
                            if (addingToExistingLink) ImportStatus("attach", "Файлы будут добавлены к сохранённому материалу. Его название, тема, теги и заметка сохранятся.")
                            if (duplicateId != null) {
                                ImportStatus("info", "Материал уже в библиотеке")
                                ImportActionRow("folder", "Открыть материал") { onOpenExisting(duplicateId) }
                                ImportActionRow("folder", if (activeCollections.isEmpty()) "Выбрать коллекции" else "Добавить в выбранные коллекции") {
                                    if (activeCollections.isEmpty()) changePanel(ImportPanel.Collections)
                                    else {
                                        busy = true
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) { store.addImportCollections(duplicateId, activeCollections) }
                                                val target = activeCollections.singleOrNull()
                                                onSaved(listOf(duplicateId), "Добавлено в коллекции", CaptureDestination.Collections, target)
                                            } catch (e: CancellationException) { throw e }
                                            catch (_: Exception) { feedback = "Не удалось обновить коллекции" }
                                            finally { busy = false }
                                        }
                                    }
                                }
                                ImportActionRow("edit", "Добавить в заметки") { changePanel(ImportPanel.Notes) }
                                if (singleLink != null) ImportActionRow("reset", "Обновить метаданные") {
                                    scope.launch {
                                        val enqueued = withContext(Dispatchers.IO) { store.requestImportRetry(duplicateId) }
                                        feedback = if (enqueued) "Обновление поставлено в очередь" else "Обновление уже выполняется"
                                    }
                                }
                            } else if (links.isNotEmpty() || uris.isNotEmpty() || sharedBody != null) {
                                val status = when {
                                    manuallyEdited && effectiveAi == ImportAiState.NOT_STARTED -> ImportAiState.MANUALLY_CORRECTED
                                    else -> effectiveAi
                                }
                                val result = listOfNotNull(suggestion?.topic?.takeIf { placement.inLibrary },
                                    aiTags.size.takeIf { it > 0 }?.let { "Теги: $it" }).joinToString(" · ")
                                val statusLabel = when (status) {
                                    ImportAiState.COMPLETED -> result.ifBlank { "AI-анализ завершён" }
                                    ImportAiState.REVIEW_REQUIRED -> listOf("Требуется проверка", result).filter(String::isNotBlank).joinToString(" · ")
                                    ImportAiState.NOT_STARTED -> if (localTopic != null || placementSuggestion != null && manualDestination == null) "Подобрано по локальным правилам" else null
                                    ImportAiState.UNAVAILABLE -> if (localTopic != null || placementSuggestion != null && manualDestination == null) "Подобрано локально · AI недоступен" else "AI недоступен"
                                    else -> importAiLabel(status)
                                }
                                statusLabel?.let { ImportAiStatus(status, it, onOpenAiSettings.takeIf { !credentialReady }, !busy) }
                                if (analyzingAi) TextButton(onClick = {
                                    request = null
                                    requestNumber++
                                    aiState = ImportAiState.FAILED
                                }) { Text("Остановить анализ") }
                                if (credentialReady && evidence.isNotBlank() && aiState !in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING, ImportAiState.COMPLETED)) {
                                    TextButton(onClick = {
                                        consent = ImportAiRequest(config, evidence, aiTopics.toList(), aiCollections.toList(), existingTags.take(80),
                                            aiSettings.connectionRevision())
                                        backgroundApproval = null
                                    }, enabled = !busy) {
                                        Text(if (aiState == ImportAiState.FAILED) "Повторить анализ AI" else "Предложить с AI")
                                    }
                                }
                                if (credentialReady && singleLink != null && uris.isEmpty() && !manuallyEdited && placement.inLibrary &&
                                    aiState == ImportAiState.NOT_STARTED) {
                                    val approval = backgroundApproval
                                    TextButton(enabled = !busy, onClick = {
                                        if (approval != null) backgroundApproval = null else {
                                            backgroundConsent = ImportAiApproval(config, aiSettings.connectionRevision(),
                                                aiTopics.toList(), aiCollections.map { it.id to it.name }, existingTags.take(80))
                                        }
                                    }) { Text(if (approval == null) "Запланировать AI после сохранения" else "Отменить запланированный AI") }
                                }
                                Text("Куда сохранить", Modifier.semantics { heading() }, style = HubType.Section)
                                CaptureDestinationSelector(destination, enabled = !busy) {
                                    manualDestination = it
                                    manuallyEdited = true
                                }
                                if (manualDestination == null && !hasTopicContext && suggestedDestination != null) placementSuggestion?.let {
                                    Text(it.reason, style = HubType.Metadata, color = HubPalette.Muted)
                                }
                                if (aiDestination != null) Text("Направление предложено AI", style = HubType.Metadata, color = HubPalette.Muted)
                                Column(Modifier.fillMaxWidth().captureHeightMotion()
                                    .clip(RoundedCornerShape(HubDimensions.CardRadius)).background(HubPalette.Surface)) {
                                    if (!addingToExistingLink && placement.inLibrary) {
                                        ImportParameterRow("folder", "Основная тема", topicSummary) { changePanel(ImportPanel.Topic) }
                                        if (displayedTopic != null && displayedTopic != "Без темы") {
                                            HorizontalDivider(Modifier.padding(start = 44.dp), color = HubPalette.Soft)
                                            ImportParameterRow("folder", "Подраздел", effectiveSection ?: "Без подраздела") { changePanel(ImportPanel.Section) }
                                        }
                                    }
                                    if (destination == CaptureDestination.Notes) {
                                        ImportParameterRow("edit", "Запись", noteSummary) {
                                            changePanel(ImportPanel.Notes)
                                        }
                                    }
                                    if (destination == CaptureDestination.Collections) {
                                        ImportParameterRow("stack", "Коллекции", collectionSummary, modifier = Modifier.testTag("capture-collections")) { changePanel(ImportPanel.Collections) }
                                    }
                                }
                                Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
                                    .clickable(enabled = !busy, role = Role.Button) { showingAlso = !showingAlso }
                                    .semantics { stateDescription = if (showingAlso) "Развёрнуто" else "Свёрнуто" }
                                    .testTag("import-also-save")
                                    .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Также сохранить в", Modifier.weight(1f), style = HubType.Body)
                                    Glyph(if (showingAlso) "up" else "down", HubPalette.Accent, 20.dp)
                                }
                                Column(Modifier.fillMaxWidth().captureHeightMotion()) {
                                    if (showingAlso) {
                                        if (destination != CaptureDestination.Library) HubSelectionRow("В библиотеку", alsoLibrary,
                                            onClick = { alsoLibrary = !alsoLibrary; manuallyEdited = true }, multiple = true, enabled = !busy)
                                        if (destination != CaptureDestination.Collections) HubSelectionRow("В коллекции", alsoCollections,
                                            onClick = { alsoCollections = !alsoCollections; manuallyEdited = true }, multiple = true, enabled = !busy)
                                        if (destination != CaptureDestination.Collections && alsoCollections) {
                                            ImportParameterRow("stack", "Коллекции", collectionSummary,
                                                modifier = Modifier.testTag("capture-collections")) { changePanel(ImportPanel.Collections) }
                                        }
                                        if (destination != CaptureDestination.Notes) HubSelectionRow("В заметки", alsoNotes,
                                            onClick = { alsoNotes = !alsoNotes; manuallyEdited = true }, multiple = true, enabled = !busy)
                                        if (destination != CaptureDestination.Notes && alsoNotes) {
                                            ImportParameterRow("edit", "Запись", noteSummary) {
                                                changePanel(ImportPanel.Notes)
                                            }
                                        }
                                    }
                                }
                                if (!addingToExistingLink) {
                                    val sourceTags = originalHashtags.filter { isImportSemanticTag(it) && tagKey(it) !in rejectedHashtags }
                                        .map { matchingHashtagTag(it, existingTags, tagAliases) ?: it.removePrefix("#") }
                                    val candidates = (localTags + aiTags + sourceTags)
                                        .distinctBy(::tagKey).filterNot { candidate -> selectedTags.any { tagKey(it) == tagKey(candidate) } }
                                    ImportTagSummary(selectedTags, candidates, !busy, onRemove = {
                                        tags = selectedTags - it
                                        manuallyEdited = true
                                    }, onAccept = {
                                        tags = selectedTags + it
                                        manuallyEdited = true
                                    }, onAcceptAll = {
                                        tags = cleanTags(selectedTags + candidates)
                                        manuallyEdited = true
                                    }, onOpen = { changePanel(ImportPanel.Tags) })
                                    OutlinedTextField(note, { note = it.take(32_000) }, Modifier.fillMaxWidth().testTag("import-note"),
                                        label = { Text("Комментарий к материалу") },
                                        shape = RoundedCornerShape(HubDimensions.FieldRadius), minLines = 1, maxLines = 5, enabled = !busy)
                                    if (note.isNotBlank()) MaterialNoteActions(note, { note = it.take(32_000) }, enabled = !busy)
                                    if (singleLink == null && links.size <= 1) {
                                        TextButton(onClick = { titleExpanded = !titleExpanded }, enabled = !busy) {
                                            Text("Название материала")
                                        }
                                        if (titleExpanded) CaptureTitleField(displayedTitle, !busy) {
                                            title = it; titleEdited = true; manuallyEdited = true
                                        }
                                    }
                                }
                                val recommend = aiCollections.filter { it.id in suggestion?.collections.orEmpty() && it.id !in activeCollections }
                                if (recommend.isNotEmpty()) TextButton(enabled = !busy, onClick = {
                                    collectionIds = (activeCollections + recommend.map(LibraryCollection::id)).toList()
                                    alsoCollections = true
                                    collectionsEdited = true
                                    manuallyEdited = true
                                }) { Text("Добавить в коллекции: ${recommend.joinToString { it.name }}") }
                            }
                        }
                    }
                    feedback?.let { Text(it, style = HubType.Body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
            when {
                inPicker -> {
                    HubPrimaryButton(if (panel == ImportPanel.Description) "К материалу" else "Готово", onClick = {
                        if (panel == ImportPanel.Notes) {
                            val draft = CaptureNoteDraft(pickerNoteBody, pickerNoteFolder, pickerNotePinned)
                                .takeIf { pickerNoteId == null }
                            if (duplicateId != null) {
                                busy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { store.addImportNote(duplicateId, pickerNoteId, draft) }
                                        onSaved(listOf(duplicateId), "Добавлено в заметки", CaptureDestination.Notes, null)
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { feedback = "Не удалось прикрепить материал к заметке" }
                                    finally { busy = false }
                                }
                                return@HubPrimaryButton
                            }
                            noteId = pickerNoteId
                            noteBody = pickerNoteBody
                            noteFolder = pickerNoteFolder
                            notePinned = pickerNotePinned
                            noteTargetEdited = true
                            manuallyEdited = true
                        }
                        if (panel == ImportPanel.Tags) {
                            rejectedHashtags = pickerRejectedHashtags
                            if (pickerTags != selectedTags) {
                                tags = pickerTags
                                manuallyEdited = true
                            }
                        }
                        changePanel(ImportPanel.Form)
                    }, enabled = !busy && (panel != ImportPanel.Notes ||
                        pickerNoteId == null || noteChoices.any { it.id == pickerNoteId && it.id != duplicateId }))
                }
                panel != ImportPanel.Entry && duplicateId == null -> {
                    HubPrimaryButton("Сохранить", onClick = ::save, enabled = canSave, busy = busy, glyph = "check")
                }
            }
            Spacer(Modifier.height(8.dp))
    }
    backgroundConsent?.let { proposed ->
        AlertDialog(onDismissRequest = { backgroundConsent = null }, title = { Text("Разрешить анализ после сохранения?") },
            text = {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${proposed.config.provider.label} · ${proposed.config.model}")
                    proposed.config.endpoint?.let { Text(it.toString(), style = HubType.Metadata) }
                    Text("После получения публикации будет отправлен один запрос с её заголовком и текстом, до 2400 символов. Личные заметки и файлы останутся на устройстве. Провайдер может списать средства по вашему тарифу.")
                    Text("Темы: ${proposed.topics.joinToString()}", style = HubType.Metadata)
                    Text("Коллекции: ${proposed.collections.joinToString { it.second }}", style = HubType.Metadata)
                    Text("Теги: ${proposed.tags.joinToString()}", style = HubType.Metadata)
                }
            },
            confirmButton = { TextButton(onClick = { backgroundApproval = proposed; backgroundConsent = null }) { Text("Разрешить один запрос") } },
            dismissButton = { TextButton(onClick = { backgroundConsent = null }) { Text("Отмена") } },
        )
    }
    consent?.let { proposed ->
        AlertDialog(onDismissRequest = { consent = null },
            title = { Text("Передать данные модели?") },
            text = {
                Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${proposed.config.provider.label} · ${proposed.config.model}")
                    proposed.config.endpoint?.let { Text(it.toString(), style = HubType.Metadata) }
                    Text("Будут отправлены фрагмент ниже и названия тем, коллекций и тегов. Провайдер может списать средства по вашему тарифу.")
                    Text(proposed.evidence, style = HubType.Metadata)
                    Text("Темы: ${proposed.topics.joinToString()}", style = HubType.Metadata)
                    Text("Коллекции: ${proposed.collections.joinToString { it.name }}", style = HubType.Metadata)
                    Text("Теги: ${proposed.tags.joinToString()}", style = HubType.Metadata)
                }
            },
            confirmButton = { TextButton(onClick = {
                consent = null
                request = proposed
                aiState = ImportAiState.QUEUED
                requestNumber++
            }) { Text("Разрешить запрос") } },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun CaptureTitleField(title: String, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(title, { onChange(it.take(140)) }, Modifier.fillMaxWidth().testTag("import-title"),
        label = { Text("Название материала") }, shape = RoundedCornerShape(HubDimensions.FieldRadius),
        singleLine = true, enabled = enabled)
}

private fun sharedImportUris(share: Intent?): List<Uri> = if (share == null) emptyList() else buildList {
    when (share.action) {
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(share, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
        Intent.ACTION_SEND_MULTIPLE -> addAll(IntentCompat.getParcelableArrayListExtra(share, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
    }
    share.clipData?.let { clip ->
        for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(::add)
    }
}.filter { it.scheme in setOf("content", "file") }

private fun readImportClipboard(context: android.content.Context): String {
    val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
    val copied = buildList {
        if (clip != null) for (index in 0 until clip.itemCount) {
            val item = clip.getItemAt(index)
            item.text?.toString()?.let(::add)
            item.uri?.toString()?.let(::add)
        }
    }.joinToString("\n")
    return linksFromText(copied).joinToString("\n")
}

@Composable
internal fun ImportActionRow(icon: String, label: String, summary: String? = null, primary: Boolean = false,
    selected: Boolean = false, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().heightIn(min = if (primary) 60.dp else 56.dp)
        .clip(shape).background(if (primary || selected) HubPalette.Selected else HubPalette.Surface)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { if (selected) this.selected = true }
        .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (label == "Тема" && summary != null) TopicIllustration(summary.substringBefore(" · "), 24.dp)
        else Glyph(icon, HubPalette.Accent, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = HubType.CardTitle, color = if (enabled) HubPalette.Ink else HubPalette.Muted)
            summary?.let { Text(it, style = HubType.Body, color = HubPalette.Muted) }
        }
        Glyph(if (selected) "check" else "next", HubPalette.Accent, 18.dp)
    }
}

@Composable
private fun ImportDestinationName(names: List<String>, onCancel: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val clean = name.trim()
    val exists = names.any { it.equals(clean, true) }
    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Название") },
        singleLine = true, shape = RoundedCornerShape(HubDimensions.FieldRadius), isError = exists,
        supportingText = if (exists) ({ Text("Такое название уже есть") }) else null)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onCancel) { Text("Отмена") }
        TextButton(onClick = { onCreate(clean) }, enabled = clean.isNotBlank() && !exists) { Text("Создать") }
    }
}

@Composable
internal fun ImportPreviewCard(
    preview: ImportPreview,
    url: String = "",
    displayTitle: String = preview.distinctImportTitle(),
    onOpenOriginal: (() -> Unit)? = null,
    onDescription: (() -> Unit)? = null,
    onEditTitle: (() -> Unit)? = null,
    suggestedTitle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val description = preview.originalCaption.ifBlank { preview.description }
        .takeUnless { it.equals(displayTitle, ignoreCase = true) }.orEmpty()
    var expanded by rememberSaveable(url, description) { mutableStateOf(false) }
    var canExpand by remember(url, description) { mutableStateOf(false) }
    val images = preview.imageCount?.takeIf { it > 0 }
    val videos = preview.videoCount?.takeIf { it > 0 }
    val multiple = preview.slides > 1 || (images ?: 0) + (videos ?: 0) > 1
    val details = listOfNotNull(
        preview.durationMs?.takeIf { it > 0 }?.let {
            val seconds = it / 1_000
            val minutes = seconds / 60
            val tail = (seconds % 60).toString().padStart(2, '0')
            if (minutes >= 60) "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail" else "$minutes:$tail"
        },
        preview.publishedAt.takeIf(String::isNotBlank)?.let(::displayImportDate),
        images?.takeIf { multiple }?.let { "$it фото" },
        videos?.takeIf { multiple }?.let { "$it видео" },
        preview.slides.takeIf { it > 1 && images == null && videos == null }?.let { "Слайдов: $it" },
    )
    Column(modifier.fillMaxWidth()
        .clip(RoundedCornerShape(HubDimensions.CardRadius)).background(HubPalette.Surface)
        .padding(horizontal = 10.dp, vertical = 8.dp).testTag("import-preview"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            val thumb = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
            val image = preview.image
            if (image != null) LocalPicture(image, "Обложка публикации", thumb, fit = true, target = 160)
            else Box(thumb.background(HubPalette.Soft).testTag("import-preview-placeholder"), contentAlignment = Alignment.Center) {
                val icon = when (preview.kind) {
                    "Видео", "Reels", "Shorts" -> "play"
                    "Фото" -> "image"
                    "Карусель" -> "stack"
                    "Статья", "Документ", "Скан", "Текст" -> "document"
                    else -> "link"
                }
                Glyph(icon, HubPalette.Muted, 23.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (url.isNotBlank()) SourceIcon(sourceName(url), Modifier.size(18.dp), originUrl = url, monochrome = false)
                    Text(listOf(preview.source, preview.kind).filter(String::isNotBlank).joinToString(" · "),
                        style = HubType.Metadata, color = HubPalette.Muted)
                }
                if (suggestedTitle) Text("Предложенное название", style = HubType.Metadata, color = HubPalette.Muted)
                if (displayTitle.isNotBlank()) Text(displayTitle, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (preview.author.isNotBlank() && !preview.author.equals(displayTitle, true)) {
                    Text(preview.author, style = HubType.Metadata, color = HubPalette.Muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (details.isNotEmpty()) Text(details.joinToString(" · "), style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (onEditTitle != null) HubIcon("edit", "Название материала", onEditTitle, color = HubPalette.Accent)
        }
        if (description.isNotBlank()) {
            Text(description, Modifier.fillMaxWidth().testTag("import-preview-description"),
                style = HubType.Body, maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) canExpand = it.hasVisualOverflow })
        }
        if (canExpand || expanded || onOpenOriginal != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canExpand || expanded) TextButton(onClick = { if (onDescription != null) onDescription() else expanded = !expanded },
                    modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)
                        .semantics { contentDescription = if (expanded) "Свернуть описание" else "Полное описание" }) {
                    Text(if (expanded) "Свернуть" else "Подробнее")
                }
                if (onOpenOriginal != null) TextButton(onClick = onOpenOriginal,
                    modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)
                        .semantics { contentDescription = "Открыть оригинал" }) { Text("Оригинал") }
            }
        }
    }
}

private fun ImportPreview.distinctImportTitle(): String =
    importPreviewTitle(title, author, originalCaption.ifBlank { description }, source)

private fun displayImportDate(value: String): String {
    val parsed = runCatching { java.time.LocalDate.parse(value.take(10)) }.getOrNull()
        ?: value.toLongOrNull()?.let { timestamp ->
            runCatching {
                val instant = if (timestamp >= 100_000_000_000) java.time.Instant.ofEpochMilli(timestamp)
                    else java.time.Instant.ofEpochSecond(timestamp)
                instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            }.getOrNull()
        }
    return parsed?.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("ru"))) ?: value
}

@Composable
internal fun ImportStatus(icon: String, message: String, tint: Color = HubPalette.Muted, surface: Color = HubPalette.Soft) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(surface).padding(10.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Glyph(icon, tint, 20.dp)
        Text(message, style = HubType.Body, color = tint)
    }
}

private fun importAiLabel(state: ImportAiState) = when (state) {
    ImportAiState.NOT_STARTED -> "AI ещё не запускался"
    ImportAiState.QUEUED -> "AI в очереди"
    ImportAiState.ANALYZING -> "AI анализирует публикацию"
    ImportAiState.COMPLETED -> "AI предложил тему и теги"
    ImportAiState.REVIEW_REQUIRED -> "Нужно уточнить тему"
    ImportAiState.UNAVAILABLE -> "AI недоступен"
    ImportAiState.FAILED -> "Ошибка AI-анализа"
    ImportAiState.MANUALLY_CORRECTED -> "Параметры заданы вручную"
}

private fun importAiTint(state: ImportAiState) = when (state) {
    ImportAiState.COMPLETED -> HubPalette.Success
    ImportAiState.REVIEW_REQUIRED -> Color(0xFF885406)
    ImportAiState.FAILED -> HubPalette.Danger
    else -> HubPalette.Muted
}

@Composable
private fun ImportAiStatus(state: ImportAiState, label: String, onSettings: (() -> Unit)?, enabled: Boolean) {
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val tint = importAiTint(state)
        Glyph("star", tint, 16.dp)
        Text(label, Modifier.weight(1f), color = tint, style = HubType.Metadata)
        if (onSettings != null) TextButton(onClick = onSettings, enabled = enabled,
            modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Настроить", style = HubType.Metadata) }
    }
}

@Composable
private fun ImportParameterRow(icon: String, label: String, value: String, details: String? = null,
    modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(icon, HubPalette.Accent, 20.dp)
        val density = androidx.compose.ui.platform.LocalDensity.current
        if (density.fontScale >= 1.3f) {
            Column(Modifier.weight(1f)) {
                Text(label, style = HubType.Body, color = HubPalette.Ink)
                Text(value, style = HubType.Body, color = HubPalette.Accent)
                details?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
            }
        } else {
            Text(label, style = HubType.Body, color = HubPalette.Ink)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(value, style = HubType.Body, color = HubPalette.Accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                details?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
            }
        }
        Glyph("next", HubPalette.Muted, 14.dp)
    }
}

@Composable
internal fun LinkInput(
    value: String, enabled: Boolean, invalid: Boolean, onChange: (String) -> Unit, onPaste: () -> Unit, onCopy: () -> Unit,
) {
    OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth().testTag("import-url"), enabled = enabled,
            label = { Text("Ссылка") }, placeholder = { Text("Введите ссылку") },
            trailingIcon = {
                if (value.isEmpty()) TextButton(onClick = onPaste, enabled = enabled,
                    modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text("Вставить") }
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    HubIcon("copy", "Копировать", onCopy, enabled = enabled, color = HubPalette.Accent)
                    HubIcon("close", "Очистить ссылку", { onChange("") }, enabled = enabled)
                }
            },
            textStyle = HubType.Body.copy(fontSize = 14.sp), isError = invalid,
            minLines = 1, maxLines = 6, shape = RoundedCornerShape(HubDimensions.FieldRadius),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
}

@Composable
private fun CaptureDestinationSelector(selected: CaptureDestination, enabled: Boolean, onSelect: (CaptureDestination) -> Unit) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val gap = 4.dp
    val shape = RoundedCornerShape(HubDimensions.FieldRadius)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("capture-destinations")) {
        val options = CaptureDestination.entries
        val cell = ((maxWidth - gap * (options.size - 1)) / options.size)
            .coerceAtLeast(if (largeText) 142.dp else 0.dp)
        val width = cell * options.size + gap * (options.size - 1)
        val slide by animateDpAsState((cell + gap) * options.indexOf(selected), tween(ScreenMotionMs),
            label = "Capture destination")
        val rail = Modifier.fillMaxWidth()
        Box(if (largeText) rail.horizontalScroll(rememberScrollState()) else rail) {
            Box(Modifier.width(width)) {
                Box(Modifier.matchParentSize().background(HubPalette.Selected, shape))
                Box(Modifier.matchParentSize()) {
                    Box(Modifier.offset(x = slide).width(cell).fillMaxHeight().background(HubPalette.Accent, shape))
                }
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (option in options) {
                        val active = option == selected
                        val tint by animateColorAsState(if (active) Color.White else HubPalette.Ink,
                            tween(SelectionMotionMs), label = "Capture destination icon")
                        Box(Modifier.width(cell).heightIn(min = HubDimensions.TouchTarget).clip(shape)
                            .selectable(active, enabled, Role.RadioButton) { onSelect(option) }
                            .testTag("capture-destination-${option.name}").padding(horizontal = 4.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Glyph(when (option) {
                                    CaptureDestination.Library -> "library"
                                    CaptureDestination.Collections -> "stack"
                                    CaptureDestination.Notes -> "edit"
                                }, tint, 18.dp)
                                Text(option.label, style = HubType.Metadata, color = tint)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportTagSummary(
    selected: List<String>, candidates: List<String>, enabled: Boolean,
    onRemove: (String) -> Unit, onAccept: (String) -> Unit, onAcceptAll: () -> Unit, onOpen: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Теги", Modifier.weight(1f).semantics { heading() }, style = HubType.Section)
            TextButton(onClick = onOpen, enabled = enabled,
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("import-tags-action")) {
                Glyph("add", HubPalette.Accent, 18.dp)
                Spacer(Modifier.width(4.dp))
                Text(if (candidates.size > 3 || selected.size > 4) "Все теги" else "Добавить")
            }
        }
        if (selected.isNotEmpty()) Text("Будут сохранены · ${selected.size}", style = HubType.Metadata, color = HubPalette.Muted)
        if (selected.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(selected, key = ::tagKey) { label ->
                TagChip(label, modifier = Modifier.captureFade(label), picked = true, enabled = enabled,
                    onRemove = { onRemove(label) })
            }
        }
        if (candidates.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Предложения", Modifier.weight(1f), style = HubType.Metadata, color = HubPalette.Muted)
                if (candidates.size > 1) TextButton(onClick = onAcceptAll, enabled = enabled) { Text("Принять все") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                candidates.take(3).forEach { label ->
                    TagChip(label, enabled = enabled, onClick = { onAccept(label) })
                }
            }
        }
    }
}
