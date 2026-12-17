@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ImportPanel { Entry, Quick, Review, Topic, Collections, Tags }
private enum class PreviewState { Loading, Available, Unavailable }

private data class ImportAiRequest(
    val config: RecoveryAiConfig, val evidence: String, val topics: List<String>,
    val collections: List<LibraryCollection>, val tags: List<String>,
)

@Composable
internal fun AddMaterialSheet(
    share: Intent?, linkedArticle: String?, store: LibraryStore,
    availableTopics: List<String>, availableTags: List<String>, tagAliases: TagAliases,
    collections: List<LibraryCollection>, initialCollection: String?, initialTopic: String?, initialSection: String?,
    pickedFiles: List<String>, onDismiss: () -> Unit, onCreateTopic: (String) -> Unit,
    onOpenExisting: (String) -> Unit, onFiles: () -> Unit, onBuildCarousel: () -> Unit,
    onSaved: (List<String>, String?, SaveDestination, String?) -> Unit,
    previewLoader: (android.content.Context, String) -> ImportPreview? = ::loadImportPreview,
    ownedFileGrants: Set<String> = emptySet(),
    onFilesQueued: (Set<String>) -> Unit = {},
    aiSettingsOpen: Boolean = false,
    onOpenAiSettings: () -> Unit = {},
    aiSender: (suspend (RecoveryAiConfig, String, org.json.JSONObject) -> String)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val aiSettings = remember(context) { RecoveryAiSettings(context) }
    val aiClient = remember(context) { RecoveryAiClient(context) }
    val policy = remember(context, store) { ImportPreferences(context, store.projectId).read() }
    val shareText = remember(share) { sharedPayloadText(share) }
    val sharedLinks = remember(shareText) { importLinksFromText(shareText) }
    val sharedBody = shareText.takeIf { it.isNotBlank() && sharedLinks.isEmpty() }
    val allUris = remember(share, pickedFiles) { sharedImportUris(share) + pickedFiles.map(Uri::parse) }
    var excluded by rememberSaveable(share, pickedFiles) { mutableStateOf(emptyList<String>()) }
    val uris = remember(allUris, excluded) { allUris.distinct().filterNot { it.toString() in excluded } }
    val files by produceState<List<ImportFile>?>(null, uris) {
        value = if (uris.isEmpty()) emptyList() else withContext(Dispatchers.IO) { uris.map { describeImportFile(context, it) } }
    }
    var panel by rememberSaveable(share, linkedArticle, pickedFiles) {
        mutableStateOf(if (share != null || linkedArticle != null || pickedFiles.isNotEmpty()) ImportPanel.Quick else ImportPanel.Entry)
    }
    var linkMode by rememberSaveable(share, linkedArticle, pickedFiles) {
        mutableStateOf(linkedArticle != null || sharedLinks.isNotEmpty() || share != null && allUris.isEmpty() && sharedBody == null)
    }
    var urlText by rememberSaveable(share, linkedArticle) { mutableStateOf(linkedArticle ?: sharedLinks.joinToString("\n")) }
    var collectionIds by rememberSaveable(share, initialCollection, policy.defaultCollection) {
        mutableStateOf(listOfNotNull(initialCollection ?: policy.defaultCollection))
    }
    var topic by rememberSaveable(share, initialTopic, policy.defaultTopic) {
        mutableStateOf(initialTopic ?: policy.defaultTopic?.takeIf { it == "Без темы" || it in availableTopics })
    }
    var useSuggestedTopic by rememberSaveable(share, initialTopic) { mutableStateOf(initialTopic == null) }
    var tags by rememberSaveable(share) { mutableStateOf(emptyList<String>()) }
    var tagsEdited by rememberSaveable(share) { mutableStateOf(false) }
    var manuallyEdited by rememberSaveable(share) { mutableStateOf(false) }
    var title by rememberSaveable(share) { mutableStateOf("") }
    var titleEdited by rememberSaveable(share) { mutableStateOf(false) }
    var note by rememberSaveable(share) { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var pickerParent by rememberSaveable { mutableStateOf(ImportPanel.Quick) }
    var statusDetails by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val links = remember(urlText) { importLinksFromText(urlText) }
    var localDuplicate by remember(links, uris) { mutableStateOf<String?>(null) }
    val inputError = when {
        links.size > MAX_LINKS_PER_SAVE -> "Максимум $MAX_LINKS_PER_SAVE ссылок за раз"
        urlText.isNotBlank() && links.isEmpty() -> "Введите полную ссылку с https:// или http://"
        else -> null
    }
    var preview by remember(links) { mutableStateOf<ImportPreview?>(null) }
    var previewState by remember(links) { mutableStateOf(PreviewState.Loading) }
    var duplicate by remember(links) { mutableStateOf<LibraryEntry?>(null) }
    var refreshPreview by remember(links) { mutableIntStateOf(0) }
    var aiState by remember(links) { mutableStateOf(ImportAiState.NOT_STARTED) }
    var suggestion by remember(links) { mutableStateOf<ImportSuggestion?>(null) }
    var consent by remember(links) { mutableStateOf<ImportAiRequest?>(null) }
    var request by remember(links) { mutableStateOf<ImportAiRequest?>(null) }
    var requestNumber by remember(links) { mutableIntStateOf(0) }
    var backgroundConsent by remember(links) { mutableStateOf<ImportAiApproval?>(null) }
    var backgroundApproval by remember(links) { mutableStateOf<ImportAiApproval?>(null) }
    val singleLink = links.singleOrNull()
    LaunchedEffect(singleLink, refreshPreview) {
        if (singleLink == null) return@LaunchedEffect
        previewState = PreviewState.Loading
        val existing = withContext(Dispatchers.IO) { store.findImportLink(singleLink) }
        duplicate = existing
        if (existing != null) {
            preview = withContext(Dispatchers.IO) { existing.asImportPreview(store) }
        } else if (policy.preview) {
            delay(400)
            preview = withContext(Dispatchers.IO) {
                try { previewLoader(context, singleLink) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
        }
        previewState = if (preview == null) PreviewState.Unavailable else PreviewState.Available
    }
    val destinations = remember(collections) { collections.filter { it.settings.rule == null } }
    val topicCatalog = remember(availableTopics) { availableTopics.filterNot { it == "Без темы" || it == "Входящие" }.distinct() }
    val activeCollections = collectionIds.intersect(destinations.mapTo(hashSetOf(), LibraryCollection::id))
    val config = aiSettings.config()
    val credentialReady = config.error == null && (config.provider == RecoveryAiProvider.Custom || aiSettings.hasCredential(config))
    val evidence = remember(preview, sharedBody, shareText, singleLink) {
        listOf(preview?.title.orEmpty(), preview?.description.orEmpty(), sharedBody.orEmpty().ifBlank {
            shareText.takeIf { sharedLinks.singleOrNull() == singleLink }.orEmpty().replace(singleLink.orEmpty(), "")
        }).filter(String::isNotBlank).distinct().joinToString("\n").take(2400)
    }
    val aiTopics = topicCatalog.take(100)
    val aiCollections = destinations.take(80)
    LaunchedEffect(links, requestNumber) {
        val approved = request ?: return@LaunchedEffect
        if ((!aiSettings.hasCredential(approved.config) && approved.config.provider != RecoveryAiProvider.Custom) || approved.evidence.isBlank()) {
            aiState = ImportAiState.UNAVAILABLE
            return@LaunchedEffect
        }
        aiState = ImportAiState.ANALYZING
        try {
            val result = withContext(Dispatchers.IO) {
                val key = aiSettings.credential(approved.config)
                require(key.isNotBlank() || approved.config.provider == RecoveryAiProvider.Custom)
                val payload = importAiPayload(approved.config, approved.evidence, approved.topics, approved.collections, approved.tags)
                val answer = aiSender?.invoke(approved.config, key, payload) ?: aiClient.send(approved.config, key, payload)
                parseImportSuggestion(answer, approved.topics, approved.collections)
            }
            suggestion = result
            aiState = if (result.topic == null) ImportAiState.REVIEW_REQUIRED else ImportAiState.COMPLETED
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
    val localTopic = remember(singleLink, preview, sharedBody, topicCatalog) {
        if (!policy.classifyLocally) return@remember null
        if (singleLink != null && sourceName(singleLink) == "Instagram") {
            InstagramTopicEvidence.match(listOf(preview?.description.orEmpty(), shareText), emptyList(), topicCatalog.toSet())?.topic
        } else {
            organizeLink(singleLink.orEmpty(), preview?.title.orEmpty(), preview?.description.orEmpty(),
                sharedCaption = sharedBody.orEmpty()).importTopic(topicCatalog)
        }
    }
    val selectedTopic = topic ?: suggestion?.topic?.takeIf { useSuggestedTopic && it in topicCatalog } ?: "Без темы".takeUnless { policy.classifyLocally }
    val displayedTopic = selectedTopic ?: localTopic
    val selectedTags = (if (tagsEdited) tags else suggestion?.tags.orEmpty())
        .let { alphabeticalTags(tagAliases.display(it)) }
    val topicSummary = listOfNotNull(displayedTopic?.takeUnless { it == "Без темы" },
        initialSection?.takeIf { selectedTopic == initialTopic && initialTopic != null })
        .joinToString(" · ").ifBlank { "Входящие" }
    val collectionSummary = when (activeCollections.size) {
        0 -> "Не выбраны"
        1 -> destinations.first { it.id in activeCollections }.name
        else -> "Выбрано: ${activeCollections.size}"
    }
    val sourceTitle = preview?.title?.takeIf(String::isNotBlank) ?: sharedBody?.lineSequence()?.firstOrNull()
        ?: files?.takeIf { it.size == 1 }?.firstOrNull()?.name.orEmpty()
    val displayedTitle = if (titleEdited) title else suggestion?.title ?: sourceTitle
    val topicOrigin = when {
        topic != null -> "Выбрана вручную"
        selectedTopic != null && useSuggestedTopic && suggestion?.topic == selectedTopic -> "Предложение AI"
        localTopic != null && selectedTopic == null -> "Локальные правила"
        !policy.classifyLocally -> "Автовыбор отключён"
        links.isNotEmpty() -> "Локальные правила после загрузки"
        else -> "Без автоматического предложения"
    }
    val duplicateId = localDuplicate ?: duplicate?.id?.takeIf { uris.isEmpty() }
    val addingToExistingLink = uris.isNotEmpty() && duplicate != null && singleLink?.let(::canAssociateSharedMedia) == true
    val canSave = !busy && inputError == null && (links.isNotEmpty() || uris.isNotEmpty() || sharedBody != null) &&
        (uris.isEmpty() || files != null && files.orEmpty().all { it.readable })

    fun changePanel(next: ImportPanel) {
        if (next in setOf(ImportPanel.Topic, ImportPanel.Collections, ImportPanel.Tags)) pickerParent = panel
        query = ""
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
                    title = if (links.size <= 1) (if (titleEdited) title else suggestion?.title.orEmpty()) else "",
                    note = note, tagsEdited = !policy.autoTags || tagsEdited || selectedTags.isNotEmpty(),
                    semanticTagsOnly = true,
                    classification = if (effectiveAi in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING)) ImportAiState.FAILED else effectiveAi,
                    modelTitle = !titleEdited && suggestion?.title != null,
                    knownTopics = topicCatalog.toSet(),
                    previewTitle = if (!titleEdited && singleLink != null) preview?.title.orEmpty() else "",
                    backgroundAi = backgroundApproval.takeIf { singleLink != null && uris.isEmpty() && !manuallyEdited },
                )
                val section = initialSection.takeIf { selectedTopic != null && selectedTopic == initialTopic }
                if (share == null && links.isEmpty() && uris.isNotEmpty()) {
                    val transferred = withContext(Dispatchers.IO) {
                        val persisted = context.contentResolver.persistedUriPermissions
                            .filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri }
                        if (!uris.all { it.scheme == "content" && it in persisted }) return@withContext null
                        val raw = uris.map(Uri::toString)
                        val owned = ownedFileGrants.intersect(raw.toSet())
                        val draft = ImportFileDraft(raw, owned, files.orEmpty().firstOrNull()?.name.orEmpty(),
                            "", selectedTopic, section, selectedTags, activeCollections, overrides)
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
                    val saved = if (links.isEmpty()) emptyList() else store.saveLinks(
                        links, selectedTopic, selectedTags, shareText, collectionIds = activeCollections,
                        topicSection = section, importEdits = overrides, preserveExisting = true,
                        requireNew = uris.isEmpty() && links.size == 1,
                    ).also { ids ->
                        if (overrides.backgroundAi != null) ids.mapNotNull(store::find).forEach {
                            runCatching { scheduleBackgroundImportAi(context, store.projectId, it) }
                        }
                    }
                    if (saved.isEmpty()) {
                        listOf(store.saveSharedContent(sharedBody.orEmpty(), assets, selectedTopic, selectedTags,
                            collectionIds = activeCollections, topicSection = section, importEdits = overrides,
                            preventDuplicateFiles = true)) to null
                    } else if (uris.isEmpty()) saved to null else {
                        try {
                            val existing = singleLink?.takeIf(::canAssociateSharedMedia)
                            val id = if (existing != null) saved.single().also { store.attachFiles(it, assets.objects()) }
                                else store.saveSharedContent(shareText, assets, selectedTopic, selectedTags,
                                    collectionIds = activeCollections, topicSection = section, importEdits = overrides)
                            (saved + id).distinct() to null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            saved to "Ссылки сохранены. Вложения недоступны"
                        }
                    }
                }
                val navigateCollection = activeCollections.singleOrNull()
                onSaved(result.first, result.second ?: "Сохранено · Коллекций: ${activeCollections.size}".takeIf { activeCollections.size > 1 },
                    if (navigateCollection == null) SaveDestination.Topics else SaveDestination.Collections, navigateCollection)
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

    val inPicker = panel in setOf(ImportPanel.Topic, ImportPanel.Collections, ImportPanel.Tags)
    val close: () -> Unit = {
        when {
            inPicker -> changePanel(pickerParent)
            panel == ImportPanel.Review -> changePanel(ImportPanel.Quick)
            else -> onDismiss()
        }
    }
    val analyzingAi = aiState in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING)
    if (!aiSettingsOpen) RecoverySheet(onDismiss = close, busy = busy, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().imePadding().testTag("import-form").padding(horizontal = 16.dp)) {
            RecoverySheetHeader(when (panel) {
                ImportPanel.Topic -> "Тема"
                ImportPanel.Collections -> "Коллекции"
                ImportPanel.Tags -> "Выбор тегов"
                ImportPanel.Review -> "Уточнить данные"
                else -> "Добавить материал"
            }, if (inPicker || panel == ImportPanel.Review) "Назад к материалу" else "Закрыть добавление", close, busy)
            key(panel) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (panel) {
                        ImportPanel.Entry -> {
                            ImportActionRow("clipboard", "Вставить ссылку", "Instagram, YouTube и другие сайты", primary = true, modifier = Modifier.testTag("paste-link")) {
                                val pasted = readImportClipboard(context)
                                if (pasted.isNotBlank()) urlText = pasted
                                linkMode = true
                                changePanel(ImportPanel.Quick)
                            }
                            ImportActionRow("folder", "Выбрать файлы", "С устройства", onClick = onFiles)
                            ImportActionRow("stack", "Создать карусель", "Из сохранённых материалов", onClick = onBuildCarousel)
                        }
                        ImportPanel.Topic -> {
                            ImportSearch(query, { query = it }, "Поиск или название темы")
                            if (query.isBlank()) {
                                ImportActionRow("star", "Автоматически", selected = topic == null && !useSuggestedTopic) {
                                    topic = null
                                    useSuggestedTopic = false
                                    manuallyEdited = true
                                    changePanel(pickerParent)
                                }
                                suggestion?.topic?.takeIf { it in topicCatalog }?.let { suggested ->
                                    ImportActionRow("star", "Предложение AI", suggested, selected = topic == null && useSuggestedTopic) {
                                        topic = null
                                        useSuggestedTopic = true
                                        changePanel(pickerParent)
                                    }
                                }
                                ImportActionRow("folder", "Входящие", selected = topic == "Без темы") { topic = "Без темы"; manuallyEdited = true; changePanel(pickerParent) }
                            }
                            topicCatalog.filter { it.contains(query.trim(), ignoreCase = true) }.forEach { name ->
                                ImportActionRow("folder", name, selected = selectedTopic == name) { topic = name; manuallyEdited = true; changePanel(pickerParent) }
                            }
                            val candidate = query.trim()
                            if (candidate.isNotBlank() && topicCatalog.none { it.equals(candidate, true) } && !candidate.equals("Входящие", true)) {
                                ImportActionRow("add", "Создать тему «$candidate»") {
                                    onCreateTopic(candidate)
                                    topic = candidate
                                    manuallyEdited = true
                                    changePanel(pickerParent)
                                }
                            }
                        }
                        ImportPanel.Collections -> {
                            ImportSearch(query, { query = it }, "Поиск или название коллекции")
                            val byId = collections.associateBy(LibraryCollection::id)
                            Column(Modifier.testTag("organization-collections")) {
                                destinations.filter { collectionPath(it, byId).contains(query.trim(), true) }.forEach { item ->
                                    CollectionCheck(collectionPath(item, byId), item.id in activeCollections, !busy) { checked ->
                                        collectionIds = if (checked) collectionIds + item.id else collectionIds - item.id
                                        manuallyEdited = true
                                    }
                                }
                            }
                            if (destinations.isEmpty() && query.isBlank()) Text("У вас пока нет коллекций", style = HubType.Body)
                            if (query.isNotBlank() && destinations.none { it.name.equals(query.trim(), true) }) {
                                ImportActionRow("add", "Создать коллекцию «${query.trim()}»") {
                                    val name = query.trim()
                                    busy = true
                                    scope.launch {
                                        try {
                                            val id = withContext(Dispatchers.IO) { store.createCollection(name) }
                                            collectionIds = collectionIds + id
                                            manuallyEdited = true
                                            query = ""
                                        } catch (e: CancellationException) { throw e }
                                        catch (_: Exception) { feedback = "Не удалось создать коллекцию" }
                                        finally { busy = false }
                                    }
                                }
                            }
                        }
                        ImportPanel.Tags -> {
                            TagPicker(selectedTags, { tags = it; tagsEdited = true; manuallyEdited = true }, query,
                                { query = it.take(400) }, availableTags, tagAliases, !busy, Modifier.testTag("organization-tags"))
                            val recent = remember(store, availableTags) {
                                val used = store.entries.value.sortedByDescending { it.savedAt }.asSequence().flatMap { it.tags.asSequence() }
                                tagAliases.display(used.distinct().take(10).toList())
                            }
                            fun pick(name: String) {
                                tags = applyTagInput(selectedTags, "", suggestions = availableTags, aliases = tagAliases, picked = name)
                                tagsEdited = true
                                manuallyEdited = true
                            }
                            ImportTagGroup("Рекомендованные AI", suggestion?.tags.orEmpty() - selectedTags.toSet(), ::pick)
                            ImportTagGroup("Недавно использованные", recent - selectedTags.toSet(), ::pick)
                            ImportTagGroup("Хештеги публикации", preview?.hashtags.orEmpty(), ::pick)
                        }
                        ImportPanel.Quick, ImportPanel.Review -> {
                            val review = panel == ImportPanel.Review
                            if (!review && linkMode) {
                                ImportUrlInput(urlText, enabled = !busy, invalid = inputError != null,
                                    onChange = { urlText = it; feedback = null }, onPaste = {
                                        val value = readImportClipboard(context)
                                        if (value.isBlank()) feedback = "В буфере обмена нет ссылки"
                                        else { urlText = value; feedback = null }
                                    })
                                inputError?.let { Text(it, style = HubType.Body, color = HubPalette.Danger) }
                            }
                            singleLink?.let { url ->
                                ImportPreviewCard(preview ?: ImportPreview(importSource(url),
                                    if (instagramPostIdentity(url)?.first == "reel") "Reels" else ""), url, compact = review)
                                if (!review) {
                                    val metadata = when (previewState) {
                                        PreviewState.Loading -> "Получаем предпросмотр"
                                        PreviewState.Available -> "Предпросмотр получен"
                                        PreviewState.Unavailable -> "Предпросмотр недоступен"
                                    }
                                    Column(Modifier.fillMaxWidth()) {
                                        ImportStatusLine("link", metadata) {
                                            statusDetails = if (duplicate != null) "Предпросмотр использует данные сохранённого материала."
                                            else "$metadata. Ссылку можно сохранить и без предпросмотра."
                                        }
                                        if (duplicate == null) ImportStatusLine("download", "Медиа после сохранения") {
                                            statusDetails = "Получение доступных оригиналов начнётся после сохранения ссылки."
                                        }
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            ImportStatusLine("star", importAiLabel(effectiveAi), tint = importAiTint(effectiveAi),
                                                modifier = Modifier.weight(1f)) {
                                                statusDetails = when (effectiveAi) {
                                                    ImportAiState.UNAVAILABLE -> if (credentialReady) "Для анализа недостаточно текста."
                                                        else "Можно сохранить без AI. Автоматический выбор темы по локальным правилам использует доступные данные публикации."
                                                    ImportAiState.COMPLETED -> "AI предложил тему «${suggestion?.topic}» и теги (${suggestion?.tags?.size ?: 0})."
                                                    else -> importAiLabel(effectiveAi)
                                                }
                                            }
                                            if (!credentialReady) TextButton(onClick = onOpenAiSettings, enabled = !busy,
                                                modifier = Modifier.heightIn(min = 48.dp)) { Text("Настройки AI") }
                                        }
                                    }
                                }
                            }
                            if (links.size > 1) ImportStatus("link", "Ссылок к сохранению: ${links.size}")
                            if (uris.isNotEmpty()) {
                                Text("Файлы · ${uris.size}", style = HubType.CardTitle)
                                if (files == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                files.orEmpty().firstOrNull { it.readable && it.mime.startsWith("image/") }?.let { file ->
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
                                    title = if (review) it.lineSequence().first().take(140) else "", description = it), compact = review)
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
                                                onSaved(listOf(duplicateId), "Добавлено в коллекции",
                                                    if (target == null) SaveDestination.Topics else SaveDestination.Collections, target)
                                            } catch (e: CancellationException) { throw e }
                                            catch (_: Exception) { feedback = "Не удалось обновить коллекции" }
                                            finally { busy = false }
                                        }
                                    }
                                }
                                if (singleLink != null) ImportActionRow("reset", "Обновить метаданные") {
                                    scope.launch {
                                        val enqueued = withContext(Dispatchers.IO) { store.requestImportRetry(duplicateId) }
                                        feedback = if (enqueued) "Обновление поставлено в очередь" else "Обновление уже выполняется"
                                    }
                                }
                            } else if (links.isNotEmpty() || review || uris.isNotEmpty() || sharedBody != null) {
                                if (singleLink == null && !review) {
                                    ImportStatusLine("star", importAiLabel(effectiveAi), tint = importAiTint(effectiveAi)) {
                                        statusDetails = "Можно сохранить материал без AI."
                                    }
                                    if (!credentialReady) TextButton(onClick = onOpenAiSettings, enabled = !busy) { Text("Настройки AI") }
                                }
                                if (evidence.isBlank() && credentialReady && aiState == ImportAiState.NOT_STARTED) {
                                    Text("Для AI-анализа нужен заголовок или текст публикации.", style = HubType.Metadata, color = HubPalette.Muted)
                                }
                                if (analyzingAi) TextButton(onClick = {
                                    request = null
                                    requestNumber++
                                    aiState = ImportAiState.FAILED
                                }) { Text("Остановить анализ") }
                                if (credentialReady && evidence.isNotBlank() && aiState !in setOf(ImportAiState.QUEUED, ImportAiState.ANALYZING, ImportAiState.COMPLETED)) {
                                    TextButton(onClick = {
                                        consent = ImportAiRequest(config, evidence, aiTopics.toList(), aiCollections.toList(), availableTags.take(80))
                                        backgroundApproval = null
                                    }, enabled = !busy) {
                                        Text(if (aiState == ImportAiState.FAILED) "Повторить анализ AI" else "Предложить с AI")
                                    }
                                }
                                if (credentialReady && singleLink != null && uris.isEmpty() && !manuallyEdited &&
                                    aiState == ImportAiState.NOT_STARTED) {
                                    val approval = backgroundApproval
                                    TextButton(enabled = !busy, onClick = {
                                        if (approval != null) backgroundApproval = null else {
                                            backgroundConsent = ImportAiApproval(config, aiSettings.connectionRevision(),
                                                aiTopics.toList(), aiCollections.map { it.id to it.name }, availableTags.take(80))
                                        }
                                    }) { Text(if (approval == null) "Запланировать AI после сохранения" else "Отменить запланированный AI") }
                                }
                                if (review && !addingToExistingLink) {
                                    OutlinedTextField(displayedTitle, { title = it.take(140); titleEdited = true; manuallyEdited = true },
                                        Modifier.fillMaxWidth(), label = { Text("Название материала") },
                                        shape = RoundedCornerShape(12.dp), singleLine = true, enabled = !busy)
                                }
                                if (!review && !titleEdited && !suggestion?.title.isNullOrBlank()) {
                                    Text("Предложенное название · ${suggestion?.title}", style = HubType.Metadata)
                                }
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(HubPalette.Surface)) {
                                    if (!addingToExistingLink) {
                                        ImportParameterRow("folder", "Тема", topicSummary, topicOrigin) { changePanel(ImportPanel.Topic) }
                                        HorizontalDivider(Modifier.padding(start = 44.dp), color = HubPalette.Soft)
                                    }
                                    ImportParameterRow("stack", "Коллекции", collectionSummary) { changePanel(ImportPanel.Collections) }
                                    if (!addingToExistingLink) {
                                        HorizontalDivider(Modifier.padding(start = 44.dp), color = HubPalette.Soft)
                                        ImportParameterRow("tag", "Теги", selectedTags.take(3).joinToString(", ").ifBlank { "Добавить" },
                                            selectedTags.size.takeIf { it > 3 }?.let { "Всего: $it" }) { changePanel(ImportPanel.Tags) }
                                    }
                                }
                                if (review && !addingToExistingLink) {
                                    SelectedTagChips(selectedTags, { tags = selectedTags - it; tagsEdited = true; manuallyEdited = true }, enabled = !busy)
                                    OutlinedTextField(note, { note = it.take(32_000); manuallyEdited = true }, Modifier.fillMaxWidth(),
                                        label = { Text("Личная заметка") }, shape = RoundedCornerShape(12.dp), maxLines = 6, enabled = !busy)
                                }
                                val recommend = aiCollections.filter { it.id in suggestion?.collections.orEmpty() && it.id !in activeCollections }
                                if (recommend.isNotEmpty()) TextButton(enabled = !busy, onClick = {
                                    collectionIds = collectionIds + recommend.map(LibraryCollection::id)
                                    manuallyEdited = true
                                }) { Text("Добавить в коллекции: ${recommend.joinToString { it.name }}") }
                            }
                        }
                    }
                    feedback?.let { Text(it, style = HubType.Body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
            if (panel == ImportPanel.Review) Spacer(Modifier.height(4.dp))
            when {
                inPicker -> {
                    Button(onClick = {
                        if (panel == ImportPanel.Tags && query.isNotBlank()) {
                            tags = applyTagInput(selectedTags, query, suggestions = availableTags, aliases = tagAliases)
                            tagsEdited = true
                            manuallyEdited = true
                        }
                        changePanel(pickerParent)
                    }, enabled = !busy && (panel != ImportPanel.Tags || tagInputCanSave(query)),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Готово") }
                }
                panel != ImportPanel.Entry && duplicateId == null -> {
                    Button(onClick = ::save, enabled = canSave, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else {
                            Glyph("check", MaterialTheme.colorScheme.onPrimary, 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(if (analyzingAi) "Сохранить без анализа" else "Сохранить материал", style = HubType.CardTitle)
                        }
                    }
                    if (panel == ImportPanel.Quick && (links.isNotEmpty() || uris.isNotEmpty() || sharedBody != null)) {
                        OutlinedButton(onClick = { changePanel(ImportPanel.Review) }, enabled = !busy,
                            border = BorderStroke(1.dp, HubPalette.Accent),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp)) {
                            Glyph("edit", HubPalette.Accent, 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Дополнительные параметры", style = HubType.CardTitle)
                        }
                    }
                    if (panel == ImportPanel.Review) TextButton(onClick = close, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("К быстрому сохранению") }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (!aiSettingsOpen) statusDetails?.let { message ->
        AlertDialog(onDismissRequest = { statusDetails = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { statusDetails = null }) { Text("Закрыть") } })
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
    return importLinksFromText(copied).joinToString("\n")
}

@Composable
internal fun ImportActionRow(icon: String, label: String, summary: String? = null, primary: Boolean = false,
    selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.fillMaxWidth().heightIn(min = if (primary) 60.dp else 56.dp)
        .clip(shape).background(if (primary || selected) HubPalette.Selected else HubPalette.Surface)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { if (selected) this.selected = true }
        .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (label == "Тема" && summary != null) TopicIllustration(summary.substringBefore(" · "), 24.dp)
        else Glyph(icon, HubPalette.Accent, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = HubType.CardTitle, color = HubPalette.Ink)
            summary?.let { Text(it, style = HubType.Body, color = HubPalette.Muted) }
        }
        Glyph(if (selected) "check" else "next", HubPalette.Accent, 18.dp)
    }
}

@Composable
private fun ImportSearch(query: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(query, { onChange(it.take(100)) }, Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = true, shape = RoundedCornerShape(12.dp))
}

@Composable
private fun ImportTagGroup(label: String, tags: List<String>, onPick: (String) -> Unit) {
    if (tags.isEmpty()) return
    Text(label, style = HubType.CardTitle)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            SuggestionChip(onClick = { onPick(tag) }, label = { Text(tag, maxLines = 2, overflow = TextOverflow.Ellipsis) })
        }
    }
}

@Composable
internal fun ImportPreviewCard(preview: ImportPreview, url: String = "", compact: Boolean = false) {
    val portrait = preview.kind == "Reels"
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(HubPalette.Surface).padding(if (compact) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        preview.image?.let { image ->
            val size = when {
                compact -> Modifier.width(40.dp).height(48.dp)
                portrait -> Modifier.width(54.dp).height(88.dp)
                else -> Modifier.size(84.dp)
            }
            LocalPicture(image, "", size.clip(RoundedCornerShape(8.dp)), fit = !portrait, target = 192)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (url.isNotBlank()) SourceIcon(sourceName(url), Modifier.size(18.dp), originUrl = url, monochrome = false)
                Text(listOf(preview.source, preview.kind).filter(String::isNotBlank).joinToString(" · "),
                    style = HubType.Metadata, color = HubPalette.Muted)
            }
            if (preview.title.isNotBlank()) Text(preview.title, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!compact && preview.author.isNotBlank() && preview.author != preview.title) {
                Text(preview.author, style = HubType.Metadata, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val description = preview.description.replace(Regex("""(?<!\S)#[\p{L}\p{N}_]+"""), "").trim()
                .takeUnless { it.equals(preview.title, ignoreCase = true) }.orEmpty()
            val detail = description.ifBlank { if (preview.title.isBlank()) url else "" }
            if (!compact && detail.isNotBlank()) Text(detail, style = HubType.Body,
                maxLines = if (detail == url) 1 else 2, overflow = TextOverflow.Ellipsis)
            val format = listOfNotNull(preview.durationMs?.let { "${it / 60_000}:${(it / 1000 % 60).toString().padStart(2, '0')}" },
                preview.slides.takeIf { it > 1 }?.let { "Слайдов: $it" }).joinToString(" · ")
            if (!compact && format.isNotBlank()) Text(format, style = HubType.Metadata, color = HubPalette.Muted)
        }
    }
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
private fun ImportStatusLine(icon: String, label: String, tint: Color = HubPalette.Muted,
    modifier: Modifier = Modifier, onDetails: () -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClickLabel = "Подробнее", onClick = onDetails)
        .padding(horizontal = 8.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Glyph(icon, tint, 18.dp)
        Text(label, Modifier.weight(1f), style = HubType.Metadata, color = tint)
        Glyph("next", tint, 14.dp)
    }
}

@Composable
private fun ImportParameterRow(icon: String, label: String, value: String, details: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(icon, HubPalette.Accent, 20.dp)
        Text(label, style = HubType.Body, color = HubPalette.Ink)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(value, style = HubType.Body, color = HubPalette.Accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
            details?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
        }
        Glyph("next", HubPalette.Muted, 14.dp)
    }
}

@Composable
private fun ImportUrlInput(value: String, enabled: Boolean, invalid: Boolean, onChange: (String) -> Unit, onPaste: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val horizontal = maxWidth >= 326.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.5f
        val content: @Composable (Modifier) -> Unit = { modifier ->
            OutlinedTextField(value, onChange, modifier, singleLine = true,
                enabled = enabled, label = { Text("Ссылка") }, isError = invalid,
                shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                trailingIcon = if (value.isEmpty()) null else {
                    { HubIcon("close", "Очистить ссылку", { onChange("") }, enabled = enabled) }
                })
        }
        val paste: @Composable () -> Unit = {
            TextButton(onClick = onPaste, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text("Вставить") }
        }
        if (horizontal) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            content(Modifier.weight(1f))
            paste()
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            content(Modifier.fillMaxWidth())
            paste()
        }
    }
}
