@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.selection.SelectionContainer
import org.json.JSONObject
import java.net.URI

internal fun displayText(raw: String): String =
    (if ('&' in raw) org.jsoup.parser.Parser.unescapeEntities(raw, false) else raw).replace('\u00a0',' ')
@Composable internal fun RecoveryDetail(
    entries:List<LibraryEntry>,initialId:String,store:LibraryStore,onBack:()->Unit,onEdit:(String)->Unit,onCollection:(String)->Unit,
    onDelete:(String)->Unit,onRetry:(String)->Unit,onSave:(JSONObject)->Unit,onSend:(JSONObject)->Unit,
    onAttach: ((String) -> Unit)? = null,
    onSaveLinkedArticle: ((String) -> Unit)? = null,
    mediaScope: List<LibraryEntry> = entries,
    fromCollection: Boolean = false,
    initialFullscreenPosition: Long? = null,
    onExitInitialFullscreen: (() -> Unit)? = null,
    initialFullscreenPlayback: VideoPlayback? = null,
    onReturnFullscreenPlayback: ((LibraryEntry, JSONObject, VideoPlayback) -> Unit)? = null,
    onAnalyze: ((String, String?) -> Unit)? = null,
    onContextualAi: ((String, String?, MaterialAiAction?) -> Unit)? = null,
    chat: RecoveryAiChatSession? = null,
    onMaterialQuestion: ((String, String?, String) -> Unit)? = null,
    initialMediaAttachment: String? = null,
    onOpenReference: ((String) -> Unit)? = null,
    onOpenReferenceAttachment: ((String, String) -> Unit)? = null,
    onOpenReferenceTime: ((String, String, Long) -> Unit)? = null,
    onOpenReferencePage: ((String, String, Int) -> Unit)? = null,
    referenceLibrary: List<LibraryEntry> = entries,
    foreground: Boolean = true,
    playbackAllowed: Boolean = foreground,
    relatedIndex: RelatedMaterials? = null,
    topicDisplayLabels: Map<String, String> = emptyMap(),
    fullscreenSnackbar: SnackbarHostState? = null,
    onFullscreenWindow: ((Boolean) -> Unit)? = null,
    collectionVideoSequence: Boolean = false,
) {
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    val pager=rememberPagerState(initialPage=entries.indexOfFirst{it.id==initialId}.coerceAtLeast(0),pageCount={entries.size})
    var showMedia by rememberSaveable { mutableStateOf(initialId.takeIf { initialFullscreenPosition != null }) }
    var mediaAttachment by rememberSaveable { mutableStateOf(initialFullscreenPosition?.let {
        val entry = entries.firstOrNull { it.id == initialId }
        val requested = initialMediaAttachment?.let { id ->
            entry?.visualAttachments?.firstOrNull { asset ->
                asset.text("id") == id && when {
                    asset.text("mimeType").startsWith("video/") -> store.usableVideoFile(asset) != null
                    asset.text("mimeType").startsWith("image/") -> store.localFile(asset)?.length()?.let { it > 0 } == true
                    else -> false
                }
            }
        }
        (requested ?: entry?.content?.firstOrNull { store.usableVideoFile(it) != null })?.text("id")
    }) }
    var menu by remember{mutableStateOf(false)};var confirmDelete by remember{mutableStateOf(false)};var versionEntry by remember{mutableStateOf<LibraryEntry?>(null)};var warning by remember{mutableStateOf<String?>(null)}
    var importSuggestionId by rememberSaveable { mutableStateOf<String?>(null) }
    var importDiagnosticId by rememberSaveable { mutableStateOf<String?>(null) }
    var linkedUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val suggestedEntry = entries.firstOrNull { it.id == importSuggestionId }
    val suggestion = suggestedEntry?.backgroundAiSuggestion
    if (suggestedEntry != null && suggestion != null) {
        val collections by store.collections.collectAsState()
        var selectedCollections by rememberSaveable(importSuggestionId) { mutableStateOf(emptyList<String>()) }
        var selectedTags by rememberSaveable(importSuggestionId) { mutableStateOf(emptyList<String>()) }
        AlertDialog(onDismissRequest = { importSuggestionId = null }, title = { Text("Предложение AI") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestion.title?.let { Text(it, style = HubType.CardTitle) }
                    suggestion.topic?.let { Text("Тема · $it", style = HubType.Body) }
                    if (suggestion.tags.isNotEmpty()) {
                        Text("Какие теги добавить", style = HubType.Body)
                        suggestion.tags.distinctBy(::tagKey).filter(::isImportSemanticTag).forEach { tag ->
                            HubSelectionRow(tag, tag in selectedTags, multiple = true, onClick = {
                                selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
                            })
                        }
                    }
                    collections.filter { it.settings.rule == null && it.id in suggestion.collections }.forEach { item ->
                        CollectionCheck(item.name, item.id in selectedCollections) { checked ->
                            selectedCollections = if (checked) selectedCollections + item.id else selectedCollections - item.id
                        }
                    }
                    Text("Заданные вручную название, тема и теги сохранятся.", style = HubType.Metadata, color = HubPalette.Muted)
                }
            },
            confirmButton = { TextButton(onClick = {
                importSuggestionId = null
                val selected = selectedCollections.toSet()
                val confirmed = selectedTags.toList()
                scope.launch {
                    try { withContext(Dispatchers.IO) { store.acceptBackgroundAi(suggestedEntry.id, suggestion, selected, confirmed) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { warning = "Не удалось применить предложение AI" }
                }
            }) { Text("Применить") } },
            dismissButton = { TextButton(onClick = { importSuggestionId = null }) { Text("Закрыть") } },
        )
    }
    var playbackStart by rememberSaveable { mutableLongStateOf(initialFullscreenPosition ?: 0) }
    val playbackPositions = rememberSaveable { mutableMapOf<String, Long>() }
    val resumedPlayback = rememberVideoPlaybackHistory()
    var playbackStartState by rememberSaveable { mutableStateOf(initialFullscreenPlayback) }
    var editImage by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var framingImage by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var framingRatio by rememberSaveable { mutableFloatStateOf(4f / 5f) }
    var scanImage by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var scanResult by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var returnToPhoto by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var editText by rememberSaveable { mutableStateOf<String?>(null) }
    var proofreadText by rememberSaveable { mutableStateOf<String?>(null) }
    var removeText by rememberSaveable { mutableStateOf<String?>(null) }
    var collectPhotos by rememberSaveable { mutableStateOf<String?>(null) }
    var eraseImage by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var aiDraft by rememberSaveable { mutableStateOf(ImageEdit()) }
    var photoHistory by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    var comparePhotoResult by rememberSaveable { mutableStateOf(false) }
    var operation by remember { mutableStateOf<String?>(null) }
    var frameRequest by remember(store) { mutableStateOf<VideoFrameRequest?>(null) }
    var noteFor by rememberSaveable { mutableStateOf<String?>(null) }
    var tagsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var topicFor by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceActions by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceAuthor by rememberSaveable { mutableStateOf<String?>(null) }
    var removal by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var collectEntry by rememberSaveable { mutableStateOf<String?>(null) }
    var aiImage by rememberSaveable { mutableStateOf<MediaTarget?>(null) }
    var freshScan by rememberSaveable { mutableStateOf<Pair<MediaOcrResult, ImageEdit>?>(null) }
    var freshScanSha by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingOcrRevision by rememberSaveable { mutableStateOf<String?>(null) }
    val partSaver = remember(store) {
        listSaver<Pair<String, PostPart>?, String>(
            save = { selection -> selection?.let { listOf(it.first, serializePostPart(it.second)) }.orEmpty() },
            restore = { fields -> fields.getOrNull(1)?.let { deserializePostPart(it, store) }?.let { fields[0] to it } },
        )
    }
    var pendingPart by rememberSaveable(stateSaver = partSaver) { mutableStateOf<Pair<String, PostPart>?>(null) }
    var chooseCollection by rememberSaveable { mutableStateOf(false) }
    var launchingDocument by rememberSaveable { mutableStateOf(false) }
    val editorState = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val mediaEntries = remember(entries, mediaScope) { (entries + mediaScope).distinctBy { it.id } }
    val modalOpen = menu || confirmDelete || warning != null || importSuggestionId != null || linkedUrl != null ||
        noteFor != null || tagsFor != null || topicFor != null || sourceActions != null || removal != null ||
        editImage != null || scanImage != null || framingImage != null || scanResult != null || photoHistory != null ||
        editText != null || removeText != null || proofreadText != null || collectPhotos != null ||
        collectEntry != null || pendingPart != null || frameRequest != null || versionEntry != null
    fun notify(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }
    fun notifySavedCopy(target: MediaTarget, frame: Boolean) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                if (frame) "Кадр сохранён в материале" else "Копия сохранена в материале",
                actionLabel = "Открыть копию", duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                mediaAttachment = target.attachmentId
                playbackStart = 0
                playbackStartState = null
                showMedia = target.entryId
            }
        }
    }
    val collections by store.collections.collectAsState()
    fun dismissPart() {
        (pendingPart?.second as? PostPart.Media)?.prepared?.file?.delete()
        pendingPart = null
        chooseCollection = false
        comparePhotoResult = false
        pendingOcrRevision = null
    }
    fun selectPart(entryId: String, part: PostPart, collectionOnly: Boolean = false, ocrRevision: String? = null) {
        dismissPart()
        pendingPart = entryId to part
        chooseCollection = collectionOnly
        pendingOcrRevision = ocrRevision
    }
    fun openSourceUrl(url: String) {
        val address = sourceOpeningUrl(url)
        if (address == null) {
            warning = "Ссылка на источник недоступна"
            return
        }
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }
            .onFailure { warning = "Не удалось открыть источник" }
    }
    fun shareSourceUrl(url: String) {
        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Поделиться ссылкой")) }
            .onFailure { warning = "Не удалось открыть отправку ссылки" }
    }
    fun perform(label: String, work: suspend () -> Unit, done: () -> Unit = {}) {
        if (operation != null) return
        operation = label
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warning = e.message ?: "Не удалось выполнить операцию"
            } catch (_: LinkageError) {
                warning = "Распознавание недоступно на этом устройстве"
            } finally {
                operation = null
            }
        }
    }
    fun runImageAi(entry: LibraryEntry, asset: JSONObject, label: String, model: String,
        generate: suspend () -> android.graphics.Bitmap, onSuccess: () -> Unit) {
        if (operation != null) return
        operation = label
        val draft = aiDraft.takeIf(ImageEdit::changed)
        aiJob = scope.launch {
            var prepared: PreparedImage? = null
            try {
                withContext(Dispatchers.IO) {
                    val bitmap = generate()
                    try {
                        ensureActive()
                        prepared = prepareDerivedImage(store.mediaRoot, asset, bitmap, edit = draft, model = model)
                    } finally {
                        bitmap.recycle()
                    }
                }
                ensureActive()
                val result = checkNotNull(prepared)
                onSuccess()
                selectPart(entry.id, PostPart.Media(result.asset, result))
                prepared = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warning = e.message ?: "Не удалось обработать фото"
            } finally {
                prepared?.file?.delete()
                operation = null
                aiJob = null
            }
        }
    }
    fun openImage(entry: LibraryEntry, asset: JSONObject, scan: Boolean) {
        returnToPhoto = if (showMedia == entry.id) MediaTarget(entry.id, asset.text("id")) else null
        showMedia = null
        val target = MediaTarget(entry.id, asset.text("id"))
        if (scan) scanImage = target else editImage = target
    }
    fun closeImageEditor(reopenFullscreen: Boolean = true) {
        editImage?.let { editorState.removeState("photo:${it.entryId}:${it.attachmentId}") }
        editImage = null
        if (reopenFullscreen) returnToPhoto?.let { target ->
            mediaAttachment = target.attachmentId
            playbackStart = 0
            playbackStartState = null
            showMedia = target.entryId
        }
        returnToPhoto = null
    }
    fun returnFromScan() {
        scanImage = null
        scanResult?.let { editorState.removeState("ocr:${it.entryId}:${it.attachmentId}") }
        scanResult = null
        freshScan = null
        freshScanSha = null
        returnToPhoto?.let { target ->
            mediaAttachment = target.attachmentId
            playbackStart = 0
            playbackStartState = null
            showMedia = target.entryId
        }
        returnToPhoto = null
    }
    fun savePartInNotes(id: String, part: PostPart) {
        perform("Сохранение в заметках", work = { store.savePartToNotes(id, part) }, done = {
            dismissPart()
            if (part is PostPart.Media && part.prepared != null) closeImageEditor()
            if (part is PostPart.Text && part.source != null) returnFromScan()
            notify("Сохранено в заметках")
        })
    }
    val partDocumentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val part = pendingPart?.second.takeIf { launchingDocument }
        launchingDocument = false
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && part != null && uri != null) {
            perform("Сохранение файла", work = { writePartDocument(context, store, uri, part) }, done = {
                if (part is PostPart.Media && part.prepared != null) closeImageEditor()
                if (part is PostPart.Text && part.source != null) returnFromScan()
                dismissPart()
                notify("Файл сохранён")
            })
        }
    }
    fun capture(entry: LibraryEntry, asset: JSONObject, ms: Long) {
        if (operation == null) frameRequest = videoFrameRequest(entry, asset, ms)
    }
    fun confirmMediaRemoval(entry: LibraryEntry, asset: JSONObject) {
        removal = MediaTarget(entry.id, asset.text("id"))
    }
    fun collectMedia(entry: LibraryEntry, asset: JSONObject) =
        selectPart(entry.id, PostPart.Media(asset), collectionOnly = true)
    val mediaByTopic = remember(mediaScope) { mediaScope.groupBy { it.topic } }
    val mediaAvailability = remember(mediaScope) { mutableMapOf<String, Boolean>() }
    fun adjacentFullMedia(entry: LibraryEntry, direction: Int): LibraryEntry? {
        val candidates = if (fromCollection) mediaScope else mediaByTopic[entry.topic].orEmpty()
        val index = candidates.indexOfFirst { it.id == entry.id }
        if (index < 0) return null
        return generateSequence(index + direction) { it + direction }.takeWhile { it in candidates.indices }
            .map(candidates::get).firstOrNull { candidate -> mediaAvailability.getOrPut(candidate.id) {
                galleryAssets(candidate, null).any {
                    if (collectionVideoSequence) store.usableVideoFile(it) != null
                    else store.playableLocalMedia(it) != null &&
                        (!candidate.isReel() || it.text("role") !in setOf("POSTER", "COVER"))
                }
            } }
    }
    fun switchFullMedia(next: LibraryEntry) {
        mediaAttachment = if (collectionVideoSequence) {
            galleryAssets(next, null).firstOrNull { store.usableVideoFile(it) != null }?.text("id")
        } else null
        playbackStart = 0
        playbackStartState = null
        showMedia = next.id
        entries.indexOfFirst { it.id == next.id }.takeIf { it >= 0 }?.let { pager.requestScrollToPage(it) }
    }
    val current=entries[pager.currentPage.coerceIn(entries.indices)]
    Column(Modifier.fillMaxSize().background(HubPalette.Background)) {
        val materialPage = pager.currentPage
        val goBack = { scope.launch { pager.animateScrollToPage((materialPage - 1).coerceAtLeast(0),
            animationSpec = tween(SelectionMotionMs)) }; true }
        val goNext = { scope.launch { pager.animateScrollToPage((materialPage + 1).coerceAtMost(entries.lastIndex),
            animationSpec = tween(SelectionMotionMs)) }; true }
        HubPageHeader(if (onContextualAi != null) current.format.ifBlank { "Материал" } else "Материал", Modifier.padding(horizontal = HubDimensions.ItemGap), back = onBack,
            titleSemantics = Modifier.semantics {
                this[SemanticsActions.CustomActions] = buildList {
                    if (materialPage > 0) add(CustomAccessibilityAction("Предыдущий материал", goBack))
                    if (materialPage < entries.lastIndex) add(CustomAccessibilityAction("Следующий материал", goNext))
                }
            }) {
            if (entries.size > 1 && LocalDensity.current.fontScale < 1.5f) {
                Text("${materialPage + 1}/${entries.size}", style = HubType.Metadata, color = HubPalette.Muted)
            }
            val hasPhotos = current.collectionPhotos.any { store.localFile(it) != null }
            val memberships = produceState(emptySet<String>(), current, collections) {
                value = withContext(Dispatchers.IO) {
                    if (hasPhotos) store.collectionsWithAllPhotos(current.id) else store.collectionsFor(current.id)
                }
            }.value
            if (hasPhotos) HubIcon("bookmark", "Все фото поста в коллекцию", { collectPhotos = current.id },
                selected = memberships.isNotEmpty(), accessibilityState = "Коллекций со всеми фото: ${memberships.size}")
            else HubIcon("bookmark", "В коллекцию", { onCollection(current.id) }, selected = memberships.isNotEmpty(),
                accessibilityState = if (memberships.isEmpty()) "Без коллекции" else "В коллекциях: ${memberships.size}")
            HubIcon("more","Действия с материалом",{menu=true})
        }
        BoxWithConstraints(Modifier.weight(1f)) {
        val playerViewportHeight = (maxHeight - if (onContextualAi == null) 8.dp else 56.dp).coerceAtLeast(1.dp)
        HorizontalPager(pager, modifier = Modifier.fillMaxSize().testTag("detail-material-pages"),
            beyondViewportPageCount = 1,
            flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(SelectionMotionMs), snapPositionalThreshold = .18f),
            key = { entries.getOrNull(it)?.id ?: it }) { page ->
            val e = entries.getOrNull(page) ?: return@HorizontalPager
            var playingId by rememberSaveable(e.id) { mutableStateOf<String?>(null) }
            val instagram = e.source == "Instagram"
            val pinterestCarousel = e.web?.optInt("pinterestExpectedAssets")?.let { it > 1 } == true
            val socialMediaIds = e.orderedSocialMedia.toSet()
            val socialMediaFirst = socialMediaIds.isNotEmpty() && e.content.any {
                it.text("id") in socialMediaIds && store.localFile(it) != null
            }
            val mediaFirst = instagram || pinterestCarousel || socialMediaFirst
            val hiddenIds = e.attachments.filter(e::hidesMedia).map { it.text("id") }.toSet()
            val proofreading = remember(e) { postProofreadSource(e) }
            val editedText = remember(e, proofreading) { e.postProofreading(proofreading) }
            val showsProofreading = editedText?.optBoolean("active") == true
            val readerBlocks = remember(e, proofreading, editedText) {
                editedText?.optJSONObject("changes")?.takeIf { showsProofreading }
                    ?.let(proofreading::apply) ?: e.readerBlocks
            }
            val blocks = readerBlocks.filterNot {
                it.text("attachmentId") in hiddenIds ||
                    (instagram || pinterestCarousel) && it.text("kind") in setOf("IMAGE", "VIDEO") ||
                    socialMediaFirst && it.text("attachmentId") in socialMediaIds
            }
            val visuals = e.visualAttachments
            val originalIds = e.content.map { it.text("id") }.toSet()
            val video = if (instagram) e.localInstagramVideo(store)
                else visuals.firstOrNull { store.usableVideoFile(it) != null }
            val socialMedia = supportsExternalMedia(e.url)
            val originalPhoto = visuals.firstOrNull {
                it.text("id") in originalIds && it.text("mimeType").startsWith("image/") && store.localFile(it) != null
            }
            val galleryStart = if (e.isReel() && video != null) video
            else if (mediaFirst) galleryAssets(e, null).firstOrNull {
                it.text("id") in originalIds && store.localFile(it) != null
            } else null
            val firstIsPhoto = galleryStart?.text("mimeType")?.startsWith("image/") == true
            val cover = when {
                firstIsPhoto -> galleryStart
                socialMedia && video == null -> originalPhoto ?: e.cover
                else -> e.localCover(store)
            }
            val article = e.format == "Статья"
            val inlineVideo = article && video != null && blocks.any {
                it.text("kind") in setOf("VIDEO", "EMBED") && it.text("attachmentId") == video.text("id")
            }
            val heroVideo = video.takeUnless { inlineVideo || firstIsPhoto }
            val onlineVideo = youtubeVideoId(e.url) != null || e.expectsInstagramVideo() || isDirectVideoUrl(e.url)
            val offlineMedia = socialMedia && (video != null || !onlineVideo && originalPhoto != null)
            val videoHidden = e.attachments.any { it.text("mimeType").startsWith("video/") && e.hidesMedia(it) }
            val sourcePlayback = onlineVideo && video == null && !videoHidden
            val isLoadingMedia = e.state in setOf("QUEUED", "PROCESSING")
            val youtubeSourcePlayback = e.isOfficialYouTubePlayback()
            val importIssue = remember(e, offlineMedia, youtubeSourcePlayback) {
                if (offlineMedia && youtubeSourcePlayback) null else e.presentImportIssue()
            }
            val originals by key(e, store) {
                produceState<ProjectOriginals?>(null) {
                    value = withContext(Dispatchers.IO) { e.projectOriginals(store) }
                }
            }
            val originalsMissing = originals?.reason
            val missingVideo = sourcePlayback && (e.error.isNotBlank() || e.state in setOf("FAILED", "ERROR", "CANCELLED"))
            val missingContent = e.catalogProjectReason() != null
            val needsRecovery = originalsMissing != null ||
                (e.url.isNotBlank() && e.state in setOf("FAILED", "ERROR", "PARTIAL", "CANCELLED") &&
                    !videoHidden && !youtubeSourcePlayback && (missingContent || missingVideo))
            val restoredLocally = originals?.let { it.reason == null } == true && e.state in setOf("FAILED", "ERROR", "PARTIAL", "CANCELLED")
            fun openSource(url: String = e.url) = openSourceUrl(url)
            fun openMedia(id: String?, playback: VideoPlayback? = null) {
                mediaAttachment = id
                playbackStart = playback?.positionMs ?: 0
                playbackStartState = playback
                showMedia = e.id
            }
            fun frameImage(asset: JSONObject, ratio: Float) {
                framingRatio = ratio
                framingImage = MediaTarget(e.id, asset.text("id"))
            }
            @Composable
            fun InlinePhoto(asset: JSONObject, image: java.io.File, caption: String, modifier: Modifier, ratio: Float,
                isCover: Boolean) {
                LocalPicture(image, caption, modifier.combinedClickable(
                    onClickLabel = "Открыть медиа",
                    onLongClickLabel = "Настроить ракурс изображения",
                    onLongClick = { frameImage(asset, ratio) },
                    onClick = { openMedia(asset.text("id")) },
                ), fit = true, target = 1200, framing = e.imageFraming(asset),
                    catalogCover = catalogCoverKey(e, asset).takeIf { isCover }, coverShape = RectangleShape)
            }
            @Composable
            fun ImportAiDetails() {
                importAiResultLabel(e)?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
                if (e.importAiApproval != null) TextButton(onClick = {
                    scope.launch { withContext(Dispatchers.IO) { store.cancelMaterialImportAi(context, e.id) } }
                }) { Text("Отменить AI-анализ") }
                if (e.backgroundAiSuggestion != null) TextButton(onClick = { importSuggestionId = e.id }) {
                    Text("Посмотреть предложение AI")
                }
            }
            @Composable
            fun Header() {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val rawTitle = catalogTitle(e)
                    val title = if (rawTitle.isNotBlank() && e.url.isBlank() && e.attachments.isNotEmpty()) materialAiTitle(rawTitle,
                        e.attachments.flatMap { listOf(it.text("fileName"), it.text("displayName")) }, e.readerBody,
                        if (e.aiPdfAttachment() != null) "Документ" else e.format) else rawTitle
                    if (title.isNotBlank()) Text(title, Modifier.semantics { heading() }, style = HubType.ReaderTitle)
                    if (!needsRecovery) ImportAiDetails()
                    val format = e.filterFormat()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SourceIcon(e.catalogSourceKey(), Modifier.size(16.dp), originUrl = e.url.takeIf(String::isNotBlank),
                            accessibilityLabel = e.sourceLabel())
                        Text(listOfNotNull(format, e.topic.takeUnless { it == "Без темы" }, e.topicSection).joinToString(" · "),
                            style = HubType.Metadata, color = HubPalette.Muted)
                    }
                    if (article || instagram || e.source in setOf("X", "VK", "MAX")) {
                        val author = e.web?.text("author").orEmpty()
                            .ifBlank { e.json.optJSONObject("publication")?.text("author").orEmpty() }
                            .ifBlank { e.json.optJSONObject("recoveryPreviewMetadata")?.text("author").orEmpty() }
                            .ifBlank {
                                if (instagram) splitInstagramHeading(
                                    e.json.text("recoverySourceHeading").ifBlank { e.title }
                                ).let { (name, caption) -> if (caption != null) name else "" } else ""
                            }
                        val byline = listOf(author.takeUnless { sameReaderText(it, catalogTitle(e)) }.orEmpty(),
                            e.web?.text("publishedAt").orEmpty().substringBefore('T'))
                            .filter(String::isNotBlank).joinToString(" · ")
                        if (byline.isNotBlank()) Text(byline, style = HubType.Metadata, color = HubPalette.Muted)
                    }
                }
            }
            @Composable
            fun DetailActions() {
                val actions = buildList<Triple<String, String, () -> Unit>> {
                    add(Triple("edit", "Заметка") { noteFor = e.id })
                    add(Triple("folder", "Коллекция") {
                        if (e.textPart == null && e.collectionPhotos.isEmpty()) onCollection(e.id) else collectEntry = e.id
                    })
                    val url = e.url.ifBlank { e.json.optJSONObject("recoveryPartOrigin")?.text("url").orEmpty() }
                    if (url.isNotBlank()) add(Triple("link", if (maxMessagePath(url) != null) "Открыть в MAX" else "Источник") {
                        sourceAuthor = e.authorProfileUrl(url)
                        sourceActions = url
                    })
                    add(Triple("tag", "Теги") { tagsFor = e.id })
                    add(Triple("home", "Тема") { topicFor = e.id })
                }
                val shape = RoundedCornerShape(12.dp)
                Surface(
                    Modifier.fillMaxWidth().border(1.dp, HubPalette.Border, shape),
                    shape = shape,
                    color = HubPalette.Surface,
                ) {
                    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        actions.forEach { (icon, label, action) ->
                            MediaControlIcon(icon, label, action, caption = label)
                        }
                    }
                }
            }
            val file = cover?.let(store::localFile)
            val requested = initialMediaAttachment.takeIf { e.id == initialId && initialFullscreenPosition == null }
            val requestedBlock = if (article && requested != null) blocks.indexOfFirst { it.text("attachmentId") == requested } else -1
            val heroAssets = remember(e, article, cover, heroVideo, requested, requestedBlock) {
                val candidates = if (article) listOfNotNull(cover)
                else galleryAssets(e, requested ?: galleryStart?.text("id") ?: heroVideo?.text("id"))
                    .ifEmpty { listOfNotNull(heroVideo ?: cover) }
                val playable = candidates.filter { store.playableLocalMedia(it) != null }
                if (!article && requested == null && heroVideo != null && playable.none { it.text("id") == heroVideo.text("id") }) listOf(heroVideo) + playable
                else playable
            }
            val inlineCoverIndex = if (article) blocks.indexOfFirst { block ->
                block.text("kind") == "IMAGE" && e.visualAttachments.any {
                    it.text("id") == block.text("attachmentId") && cover != null &&
                        sameReaderImage(it, cover) && store.localFile(it) != null
                }
            } else -1
            val hasInlineImage = inlineCoverIndex >= 0
            val singleHeroVideo = !article && !sourcePlayback && heroAssets.singleOrNull()?.text("mimeType")
                ?.startsWith("video/") == true
            var aiSlide by rememberSaveable(e.id, requested) { mutableStateOf(requested ?: heroAssets.firstOrNull()?.text("id")) }
            @Composable
            fun Hero() {
                if (!sourcePlayback && heroAssets.isNotEmpty()) {
                    DetailMedia(e, store, heroAssets,
                        playerEligible = foreground && pager.settledPage == page && showMedia == null,
                        playbackPositions = playbackPositions,
                        resumedPlayback = resumedPlayback,
                        onPlaybackEnd = { asset, playback -> resumedPlayback.storePlayback(videoPlaybackKey(e.id, asset), playback) },
                        onPlaybackPosition = { asset, time -> playbackPositions[videoPlaybackKey(e.id, asset)] = time.coerceAtLeast(0L) },
                        active = playbackAllowed && pager.settledPage == page && !pager.isScrollInProgress && showMedia == null &&
                            !modalOpen && operation == null,
                        playingId = playingId, onPlay = { playingId = it },
                        maxHeight = if (article) 240 else 720,
                        onFull = { asset, position -> openMedia(asset.text("id"), position) },
                        onEdit = { asset -> openImage(e, asset, scan = false) },
                        onScan = { asset -> openImage(e, asset, scan = true) },
                        onFrame = { asset, position -> capture(e, asset, position) },
                        onCollect = { collectMedia(e, it) }, onSave = onSave, onShare = onSend,
                        onRemove = { confirmMediaRemoval(e, it) }, initialAssetId = aiSlide, onFrameImage = ::frameImage,
                        animateCatalogCover = pager.settledPage == page, viewportHeight = playerViewportHeight,
                        fullWidthVideo = singleHeroVideo, onSlideSettled = { aiSlide = it }, compact = onContextualAi != null)
                    return
                }
                val corners = RoundedCornerShape(12.dp)
                val reel = e.isReel()
                val (background, selectBackground) = rememberViewerBackground(reels = reel)
                val videoFile = heroVideo?.let(store::localFile)
                val mediaBackdrop = rememberMediaBackdrop(background, image = file, video = videoFile)
                val photoRatio = rememberPhotoRatio(cover, file)
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val height = detailMediaHeight(maxWidth, if (article) 240 else 720, e, heroVideo ?: cover,
                        if (sourcePlayback || heroVideo != null) assetAspectRatio(heroVideo) else photoRatio)
                    Box(
                        Modifier.fillMaxWidth().height(height).clip(corners)
                            .background(mediaBackdrop.brush())
                            .combinedClickable(onClickLabel = if (sourcePlayback) "Смотреть в источнике" else "Открыть медиа",
                                onLongClickLabel = "Настроить ракурс изображения",
                                onLongClick = if (cover != null && file != null && cover.text("mimeType").startsWith("image/"))
                                    ({ frameImage(cover, maxWidth.value / height.value) }) else null,
                                onClick = {
                                    if (sourcePlayback) openSource()
                                    else openMedia(heroVideo?.text("id") ?: cover?.text("id"))
                                }),
                        contentAlignment = Alignment.Center,
                    ) {
                        LocalPicture(file, e.readerTitle, Modifier.fillMaxSize(), fit = true, target = 1200,
                            catalogCover = catalogCoverKey(e, cover).takeIf { pager.settledPage == page }, coverShape = corners,
                            videoFile = videoFile, framing = cover?.let(e::imageFraming), preferVideoFrame = heroVideo != null)
                        if (videoFile != null && !sourcePlayback) {
                            VideoCoverPlay { openMedia(heroVideo.text("id")) }
                        }
                    }
                }
                if (reel) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ReelsBackgroundMenu(background, selectBackground)
                }
            }
            val references = e.aiCenterReferences()
            val related = remember(relatedIndex, e, onOpenReference != null) {
                if (onOpenReference == null) emptyList() else relatedIndex?.forEntry(e).orEmpty()
            }
            val workspace = onContextualAi != null
            val hasHero = heroAssets.isNotEmpty() || file != null || heroVideo != null
            var mode by rememberSaveable(e.id, requested, requestedBlock) { mutableStateOf(
                if (workspace && (requestedBlock >= 0 || article || !hasHero && !needsRecovery)) MaterialMode.Content
                else MaterialMode.Original) }
            val originalScroll = rememberLazyListState()
            val contentScroll = rememberLazyListState()
            val intelligenceScroll = rememberLazyListState()
            val readerScroll = when (mode) {
                MaterialMode.Original -> originalScroll
                MaterialMode.Content -> contentScroll
                MaterialMode.Intelligence -> intelligenceScroll
            }
            val aiState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            var jumpRelated by remember { mutableStateOf(false) }
            LaunchedEffect(mode, jumpRelated) {
                if (mode == MaterialMode.Content && jumpRelated) {
                    val total = snapshotFlow { contentScroll.layoutInfo.totalItemsCount }.first { it > 0 }
                    contentScroll.animateScrollToItem(total - 1)
                    jumpRelated = false
                }
            }
            var acceptedJump by rememberSaveable(e.id, requested) { mutableStateOf(false) }
            if (requestedBlock >= 0 && !acceptedJump) LaunchedEffect(readerScroll, requestedBlock) {
                val trailingSections = if (references.isEmpty()) 2 else 3
                val total = snapshotFlow { readerScroll.layoutInfo.totalItemsCount }.first { it > blocks.size + trailingSections }
                readerScroll.scrollToItem(total - blocks.size - trailingSections + requestedBlock)
                acceptedJump = true
            }
            val derived = e.visualAttachments.filter { store.localFile(it) != null && it.text("role") in setOf("FRAME", "EDITED") }
            Column(Modifier.fillMaxSize()) {
            if (workspace) WorkspaceTabs(mode) { mode = it }
            key(mode) {
            val reveal = remember { androidx.compose.animation.core.Animatable(if (workspace) 0f else 1f) }
            LaunchedEffect(Unit) { if (workspace) reveal.animateTo(1f, tween(180)) }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                    alpha = .86f + .14f * reveal.value
                    translationY = 6.dp.toPx() * (1f - reveal.value)
                }.testTag("post-reader-${e.id}"),
                state = readerScroll,
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (workspace && mode != MaterialMode.Original && hasHero) item {
                    WorkspaceAnchor(e, store, heroAssets, aiSlide) { mode = MaterialMode.Original }
                }
                if (needsRecovery && mode == MaterialMode.Original) item(key = "import-recovery-${e.id}") {
                    val linkOnly = instagram && unsupportedInstagramLink(e.url)
                    Column(Modifier.fillMaxWidth().testTag("material-import-recovery")) {
                        val title = when {
                            originals?.missingVideo == true -> "Видео не загружено"
                            e.state == "CANCELLED" -> "Загрузка отменена"
                            originalsMissing != null && originals?.available == 0 -> "Оригиналы не загружены"
                            originalsMissing != null -> "Медиа загружены частично"
                            missingVideo && !missingContent -> "Видео не загружено"
                            else -> "Не удалось загрузить материал"
                        }
                        Text(title,
                            style = HubType.CardTitle, modifier = Modifier.semantics { heading() })
                        val summary = (originalsMissing ?: importIssue?.summary)?.takeUnless { it == title }
                        Text(summary ?: "Ссылка сохранена", style = HubType.Body, color = HubPalette.Muted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!linkOnly) TextButton(onClick = { onRetry(e.id) }) { Text("Повторить загрузку") }
                            TextButton(onClick = { openSource() }) {
                                Text(if (e.source in setOf("Internet", "Файлы")) "Открыть оригинал" else "Открыть в ${e.source}")
                            }
                            if (onAttach != null) TextButton(onClick = { onAttach(e.id) }) { Text("Прикрепить файл") }
                        }
                    }
                }
                if (mode == MaterialMode.Original && !article && hasHero) item {
                    if (singleHeroVideo) Box(Modifier.layout { measurable, constraints ->
                        val inset = 16.dp.roundToPx()
                        val child = measurable.measure(constraints.copy(
                            minWidth = constraints.minWidth + inset * 2,
                            maxWidth = constraints.maxWidth + inset * 2,
                        ))
                        layout(child.width - inset * 2, child.height) { child.placeRelative(-inset, 0) }
                    }) { Hero() } else Hero()
                }
                if (mode == MaterialMode.Original || !hasHero && mode == MaterialMode.Content) item { Header() }
                if (article && file != null && (mode == MaterialMode.Original && workspace || !workspace && !hasInlineImage)) item { Hero() }
                if (onContextualAi != null && mode == MaterialMode.Intelligence) item(key = "material-ai-${e.id}") {
                    aiState.SaveableStateProvider("ai-${e.id}-$aiSlide") {
                    MaterialAiPanel(e, store, aiSlide, chat = chat, openNote = onOpenReference, onAsk = { action, attachment ->
                        onContextualAi(e.id, attachment, action)
                    }, onQuestion = onMaterialQuestion?.let { ask -> { question, attachment -> ask(e.id, attachment, question) } },
                    onTime = onOpenReferenceTime, onOriginal = { openSource() }, onScan = { id ->
                        e.visualAttachments.firstOrNull { it.text("id") == id }?.let { openImage(e, it, scan = true) }
                    }, onSavedScan = { id -> scanResult = MediaTarget(e.id, id) },
                    onPdfPage = onOpenReferencePage?.let { open -> { attachment, page -> open(e.id, attachment, page) } },
                    onCollection = { onCollection(e.id) }, onRelated = if (related.isEmpty()) null else {{
                        jumpRelated = true
                        mode = MaterialMode.Content
                    }}, onWorkspace = onAnalyze?.let { open -> { attachment -> open(e.id, attachment) } },
                    sourceAlreadyOffered = false)
                    }
                }
                if (mode == MaterialMode.Intelligence) {
                    item { WorkspaceHistory(e, store, onOpenReference) }
                    return@LazyColumn
                }
                if (workspace && mode == MaterialMode.Original && hasHero && (!article || file != null) && !needsRecovery && !isLoadingMedia &&
                    e.state !in setOf("PARTIAL", "FAILED", "ERROR", "CANCELLED")) {
                    item { DetailActions() }
                    return@LazyColumn
                }
                if (workspace && mode == MaterialMode.Content) {
                    item { SlideSummary(e, store, onOpenReference) }
                    val slide = heroAssets.firstOrNull { it.text("id") == aiSlide }
                    val text = slide?.let(e::researchScanText)
                    if (!text.isNullOrBlank()) item {
                        Text("Распознанный текст", style = HubType.Section)
                        androidx.compose.foundation.text.selection.SelectionContainer { Text(text, style = HubType.Body) }
                    }

                }
                if (derived.isNotEmpty()) item(key = "derived-${e.id}") {
                    Text("Кадры и копии · ${derived.size}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(derived.asReversed(), key = { it.text("id") }) { asset ->
                            LocalPicture(store.localFile(asset), asset.text("displayName").ifBlank { "Сохранённый кадр" },
                                Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = "Открыть сохранённую копию") { openMedia(asset.text("id")) })
                        }
                    }
                }
                val instagramPartialMessage = e.url.isNotBlank() && !videoHidden &&
                    e.source == "Instagram" && e.state == "PARTIAL" && e.error.isNotBlank()
                val socialProblem = e.source in setOf("VK", "MAX") && e.error.isNotBlank() &&
                    e.state in setOf("PARTIAL", "FAILED", "ERROR")
                val showImportStatus = e.url.isNotBlank() && (e.state == "CANCELLED" || !videoHidden &&
                    (e.state in setOf("PARTIAL", "FAILED", "ERROR") ||
                        (!isLoadingMedia && onlineVideo && video == null && (e.isReel() || file == null))))
                if (restoredLocally && !needsRecovery) item {
                    Text("Медиа доступны офлайн", style = HubType.Metadata, color = HubPalette.Muted)
                }
                if (showImportStatus && !needsRecovery && !restoredLocally) {
                    item {
                        val linkOnly = instagramPartialMessage && unsupportedInstagramLink(e.url)
                        val status = when {
                                e.state == "CANCELLED" -> "Загрузка отменена"
                                !isLoadingMedia && importIssue != null -> importIssue.summary
                                offlineMedia && e.format != "Карусель" -> "Медиа доступны офлайн"
                                onlineVideo && video == null -> "Видео не загружено"
                                e.format == "Ссылка" && e.web == null && file == null -> "Только ссылка"
                                else -> "Сохранено частично"
                        }
                        if (socialProblem || instagramPartialMessage && !sourcePlayback) {
                            Column {
                                Text(status, fontSize = 13.sp, lineHeight = 19.sp, color = HubPalette.Muted)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (!linkOnly) TextButton(onClick = { onRetry(e.id) }) {
                                        Text(if (socialProblem) "Повторить загрузку" else "Повторить")
                                    }
                                    TextButton(onClick = { openSource() }) { Text("Открыть в ${e.source}") }
                                    if (onAttach != null) {
                                        TextButton(onClick = { onAttach(e.id) }) { Text("Прикрепить файл") }
                                    }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(status, Modifier.weight(1f), fontSize = 12.sp, color = HubPalette.Muted)
                                TextButton(onClick = { onRetry(e.id) }, enabled = !isLoadingMedia) {
                                    Text(if (e.isReel() && video == null) "Загрузить видео" else "Повторить")
                                }
                            }
                        }
                    }
                }
                if (isLoadingMedia) item {
                    HubLoadingState(if (e.state == "QUEUED") "Ссылка сохранена · загрузка в очереди" else "Получаем содержимое")
                }
                if (!isLoadingMedia && importIssue != null) {
                    if (!needsRecovery && !restoredLocally && !showImportStatus && (!onlineVideo || importIssue.kind != ImportIssueKind.Notice)) {
                        item { Text(importIssue.summary, fontSize = 13.sp, color = HubPalette.Muted, lineHeight = 19.sp) }
                    }
                    if (importIssue.kind != ImportIssueKind.Notice || importIssue.summary != importIssue.diagnostic.trim()) {
                        item {
                            TextButton(onClick = { importDiagnosticId = e.id }) { Text("Технические сведения") }
                        }
                    }
                }
                if (needsRecovery) item { Column { ImportAiDetails() } }
                val documents = e.attachments.filter {
                    !e.hidesMedia(it) && it.text("role") != "ICON" &&
                        !it.text("mimeType").startsWith("image/") && !it.text("mimeType").startsWith("video/")
                }
                items(documents, key = { "file-${it.text("id")}" }) { attachment ->
                    val name = attachment.text("displayName").ifBlank { attachment.text("fileName") }.ifBlank { "Файл" }
                    val local = store.playableLocalMedia(attachment)
                    if (local == null) HubScreenState("document", name, detail = "Файл недоступен на устройстве")
                    else Surface(color = HubPalette.Surface, shape = RoundedCornerShape(HubDimensions.CardRadius)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = HubDimensions.ItemGap, vertical = 4.dp)) {
                            Text(name, Modifier.padding(horizontal = 4.dp), style = HubType.CardTitle)
                            FlowRow {
                                HubIcon("link", "Открыть файл", {
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", local)
                                        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, attachment.text("mimeType"))
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                    }.onFailure { warning = "Для просмотра нужен подходящий просмотрщик. Файл можно сохранить или отправить." }
                                })
                                HubIcon("download", "Сохранить файл", { onSave(attachment) })
                                HubIcon("share", "Поделиться файлом", { onSend(attachment) })
                            }
                        }
                    }
                }
                if (!e.hasReaderBodyOverride && e.json.optJSONArray("webPublicationVersions")?.length()?.let { it > 0 } == true) {
                    item { TextButton(onClick = { versionEntry = e }) { Text("Версии текста · ${e.json.getJSONArray("webPublicationVersions").length()}") } }
                }
                if (e.note.isNotBlank()) item {
                    Surface(color = HubPalette.Soft, shape = RoundedCornerShape(12.dp),
                        onClick = { noteFor = e.id }) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("Моя заметка", fontWeight = FontWeight.SemiBold)
                            Text(e.note, Modifier.padding(top = 4.dp), fontSize = 15.sp, lineHeight = 22.sp)
                        }
                    }
                }
                val scanAssets = e.visualAttachments.filter { asset ->
                    e.researchScanText(asset) != null && store.localFile(asset) != null
                }
                if (scanAssets.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Сканы · ${scanAssets.size}", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        var scanMenu by remember { mutableStateOf(false) }
                        Box {
                            HubIcon("scan", "Открыть сохранённый скан", {
                                if (scanAssets.size == 1) scanResult = MediaTarget(e.id, scanAssets.single().text("id"))
                                else scanMenu = true
                            })
                            HubMenu(scanMenu, { scanMenu = false }, containerColor = HubPalette.Surface) {
                                scanAssets.forEachIndexed { i, asset ->
                                    DropdownMenuItem(text = { Text(asset.text("displayName").ifBlank { "Скан ${i + 1}" }) },
                                        onClick = { scanMenu = false; scanResult = MediaTarget(e.id, asset.text("id")) })
                                }
                            }
                        }
                    }
                }
                if (proofreading.runs.isNotEmpty()) item(key = "post-proofreading") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { proofreadText = e.id }) { Text("Корректура текста") }
                        if (editedText != null) {
                            CompactChip("Версия автора", !showsProofreading) {
                                if (showsProofreading) perform("Переключение версии", work = {
                                    store.selectPostProofreading(e.id, false)
                                })
                            }
                            CompactChip("Исправленная версия", showsProofreading) {
                                if (!showsProofreading) perform("Переключение версии", work = {
                                    store.selectPostProofreading(e.id, true)
                                })
                            }
                        }
                    }
                }
                val plain = !showsProofreading && blocks.none { it.readerBlockText().isNotBlank() }
                if (plain && e.readerBody.isNotBlank() && !sameReaderText(e.readerBody, catalogTitle(e))) {
                    val paragraphs = readingParagraphs(displayText(e.readerBody),
                        cleanInstagramCaption = instagram && !e.hasReaderBodyOverride)
                    item {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (paragraph in paragraphs) Text(paragraph.text,
                                    style = if (paragraph.heading) HubType.ReaderHeading else HubType.ReaderBody)
                            }
                        }
                    }
                }
                if (instagram && galleryStart != null) {
                    val currentIds = e.web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty().toSet()
                    if (currentIds.isNotEmpty()) {
                        val localExtras = e.content.filter {
                            it.text("id") !in currentIds && store.localFile(it) != null &&
                                (it.text("mimeType").startsWith("video/") || it.text("mimeType").startsWith("image/"))
                        }
                        if (localExtras.isNotEmpty()) item {
                            TextButton(onClick = { openMedia(localExtras.first().text("id")) }) {
                                Text("Другие сохранённые медиа")
                            }
                        }
                    }
                }
                if (onlineVideo && video == null && !videoHidden && blocks.none { it.text("kind") in setOf("EMBED", "VIDEO") } &&
                    (!sourcePlayback || file == null)) {
                    item { TextButton(onClick = { openSource() }) { Text("Смотреть в источнике") } }
                }
                if(blocks.isNotEmpty())items(blocks.size,key={"block-$it"}) { index ->
                    val block=blocks[index]
                    if(block.text("kind")=="IMAGE") {
                        val a=e.visualAttachments.find{it.text("id")==block.text("attachmentId")}
                        val image = a?.let(store::localFile)
                        if(a!=null && image!=null) {
                            val ratio = detailPhotoRatio(rememberPhotoRatio(a, image) ?: 1f)
                            InlinePhoto(a, image, block.text("caption"), Modifier.fillMaxWidth().aspectRatio(ratio), ratio,
                                isCover = index == inlineCoverIndex && pager.settledPage == page)
                        } else Text("Изображение недоступно офлайн",fontSize=13.sp,color=HubPalette.Muted)
                        if (block.text("caption").isNotBlank()) {
                            Text(displayText(block.text("caption")), fontSize = 12.sp, lineHeight = 17.sp, color = HubPalette.Muted)
                        }
                    } else if (block.text("kind") in setOf("VIDEO", "EMBED")) {
                        val local = e.visualAttachments.firstOrNull {
                            it.text("id") == block.text("attachmentId") &&
                                it.text("mimeType").startsWith("video/") && store.usableVideoFile(it) != null
                        }
                        val embedUrl = block.text("embedOriginUrl")
                        val sameVideo = youtubeVideoId(e.url)?.let { it == youtubeVideoId(embedUrl) } == true ||
                            instagramPostIdentity(e.url)?.let { it == instagramPostIdentity(embedUrl) } == true
                        val alreadyShown = !article && local != null && heroAssets.any { it.text("id") == local.text("id") }
                        val redundantEmbed = block.text("kind") == "EMBED" &&
                            ((sameVideo && video != null && local == null) ||
                                (sourcePlayback && file != null && local == null))
                        if (article && local?.text("mimeType")?.startsWith("video/") == true) {
                            DetailMedia(e, store, listOf(local),
                                playerEligible = foreground && pager.settledPage == page && showMedia == null,
                                playbackPositions = playbackPositions,
                                resumedPlayback = resumedPlayback,
                                onPlaybackEnd = { asset, playback -> resumedPlayback.storePlayback(videoPlaybackKey(e.id, asset), playback) },
                                onPlaybackPosition = { asset, time -> playbackPositions[videoPlaybackKey(e.id, asset)] = time.coerceAtLeast(0L) },
                                active = playbackAllowed && pager.settledPage == page && !pager.isScrollInProgress && showMedia == null &&
                                    !modalOpen && operation == null,
                                playingId = playingId, onPlay = { playingId = it },
                                maxHeight = 360,
                                onFull = { asset, position -> openMedia(asset.text("id"), position) },
                                onEdit = { asset -> openImage(e, asset, scan = false) },
                                onScan = { asset -> openImage(e, asset, scan = true) },
                                onFrame = { asset, position -> capture(e, asset, position) },
                                onCollect = { collectMedia(e, it) }, onSave = onSave, onShare = onSend,
                                onRemove = { confirmMediaRemoval(e, it) }, viewportHeight = playerViewportHeight)
                        } else if (!alreadyShown && !redundantEmbed) {
                            val source = embedUrl.ifBlank { block.text("videoOriginUrl") }.ifBlank { e.url }
                            if (local != null) TextButton(onClick = { openMedia(local.text("id")) }) {
                                Text("Воспроизвести сохранённое видео")
                            } else HubScreenState("video", "Видео не загружено",
                                action = "Смотреть в источнике".takeIf { source.isNotBlank() }, onAction = { openSource(source) })
                        }
                    }
                    else if (block.text("kind") == "LINK") {
                        val address = block.text("linkUrl")
                        if (linksFromText(address).singleOrNull() == address) TextButton(onClick = { linkedUrl = address }) {
                            Text(block.text("label").ifBlank { Uri.parse(address).host.orEmpty() })
                        }
                    } else ReaderText(block, onLink = if (instagram) null else { address ->
                        val target = Uri.parse(address)
                        val samePage = listOf(e.web?.text("resolvedUrl").orEmpty(), e.url).any {
                            it.isNotBlank() && runCatching { canonicalUrl(it) == canonicalUrl(address) }.getOrDefault(false)
                        }
                        val section = target.fragment?.takeIf { samePage }?.let { anchor ->
                            blocks.indexOfFirst { it.text("anchor") == anchor }.takeIf { it >= 0 }
                        }
                        if (section != null) {
                            val item = readerScroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "block-$index" }
                            if (item != null) scope.launch { readerScroll.scrollToItem(item.index - index + section) }
                        } else linkedUrl = address
                    })
                }
                else if (!needsRecovery && e.readerBody.isBlank() && e.visualAttachments.isEmpty() && !onlineVideo &&
                    e.web?.optJSONArray("readerBlocks")?.length() in listOf(null, 0) && e.error.isBlank()) {
                    item { HubScreenState("link", "Содержимое пока недоступно офлайн",
                        action = "Открыть источник".takeIf { e.url.isNotBlank() }, onAction = { openSource() }) }
                }
                if (references.isNotEmpty()) item(key = "ai-sources") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Источники результата AI", fontWeight = FontWeight.SemiBold)
                        Text(e.json.text("recoveryAiEngine"), color = HubPalette.Muted, fontSize = 13.sp)
                        references.forEachIndexed { index, reference ->
                            val position = reference.optInt("mediaPosition").takeIf { it > 0 }
                            val page = reference.optInt("documentPage").takeIf { it > 0 }
                            val label = "[${index + 1}] ${reference.text("title")}" +
                                (position?.let { " · Слайд $it" } ?: page?.let { " · Страница $it" } ?: "")
                            val target = remember(reference, referenceLibrary) { resolveAiCenterReferenceTarget(reference, referenceLibrary) }
                            if (target != null && onOpenReference != null) {
                                TextButton(onClick = {
                                    val attachment = target.attachmentId
                                    if (attachment != null && target.documentPage != null && onOpenReferencePage != null) {
                                        onOpenReferencePage(target.materialId, attachment, target.documentPage)
                                    } else if (attachment != null && onOpenReferenceAttachment != null) {
                                        onOpenReferenceAttachment(target.materialId, attachment)
                                    } else onOpenReference(target.materialId)
                                }) { Text(label) }
                            } else Text(label, color = HubPalette.Muted)
                            val attachment = target?.attachmentId
                            if (target != null && attachment != null && onOpenReferenceTime != null) {
                                val marks = remember(reference, target, referenceLibrary) {
                                    val asset = referenceLibrary.firstOrNull { it.id == target.materialId }
                                        ?.visualAttachments?.firstOrNull { it.text("id") == attachment }
                                    val marks = aiVideoReferenceMarks(reference, asset)
                                    if (marks.isNotEmpty() && asset != null && store.usableVideoFile(asset) != null) marks else emptyList()
                                }
                                if (marks.isNotEmpty()) VideoReferenceMarks(marks) { mark ->
                                    onOpenReferenceTime(target.materialId, attachment, mark.timeMs)
                                }
                            }
                        }
                    }
                }
                item { DetailActions() }
                item(key = "related-materials") {
                    if (related.isNotEmpty() && onOpenReference != null) {
                        RelatedMaterialsSection(related, store, topicDisplayLabels[e.topic] ?: e.topic, onOpenReference)
                    }
                }
            }
            }
            }
        }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    framingImage?.let { target ->
        val entry = entries.firstOrNull { it.id == target.entryId }
        val asset = entry?.visualAttachments?.firstOrNull { it.text("id") == target.attachmentId }
        val file = asset?.let(store::localFile)
        if (entry != null && asset != null && file != null) {
            ImageFramingSheet(entry, asset, file, store, framingRatio, { framingImage = null }, fillByDefault = false)
        } else LaunchedEffect(target) { framingImage = null }
    }
    versionEntry?.let{e->
        val versions=e.json.optJSONArray("webPublicationVersions")?.objects().orEmpty();var chosen by remember{mutableIntStateOf(0)}
        Dialog(onDismissRequest={versionEntry=null},properties=DialogProperties(usePlatformDefaultWidth=false)) {
            Surface(Modifier.fillMaxSize(),color=HubPalette.Background){Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically){Text("Текст дополнительной версии",Modifier.weight(1f),fontWeight=FontWeight.Bold);TextButton(onClick={versionEntry=null}){Text("Закрыть")}}
                LazyRow {items(versions.size){i->CompactChip("${i+1}",chosen==i){chosen=i}}}
                LazyColumn {item{Text(versions.getOrNull(chosen)?.text("readableText").orEmpty(),fontSize=16.sp,lineHeight=24.sp)}}
            }}
        }
    }
    showMedia?.let { id ->
        mediaEntries.find { it.id == id }?.let { entry ->
                val previous = remember(entry, mediaScope, fromCollection) { adjacentFullMedia(entry, -1) }
                val next = remember(entry, mediaScope, fromCollection) { adjacentFullMedia(entry, 1) }
                FullMedia(entry, store, mediaAttachment, onDismiss = {
                    showMedia = null
                    if (initialFullscreenPosition != null) onExitInitialFullscreen?.invoke()
                },
                    onFrame = { asset, time -> capture(entry, asset, time) },
                    initialMs = playbackStart, initialPlayback = playbackStartState, resumedPlayback = resumedPlayback,
                    playingAllowed = playbackAllowed && operation == null && !modalOpen,
                    onPlaybackReturn = { asset, playback ->
                        resumedPlayback.storePlayback(videoPlaybackKey(entry.id, asset), playback)
                        onReturnFullscreenPlayback?.invoke(entry, asset, playback)
                    },
                    onPlaybackPosition = { asset, time -> playbackPositions[videoPlaybackKey(entry.id, asset)] = time.coerceAtLeast(0L) },
                    onEdit = { openImage(entry, it, scan = false) }, onScan = { openImage(entry, it, scan = true) },
                    onSave = onSave, onShare = onSend, snackbar = fullscreenSnackbar, onWindow = onFullscreenWindow, onCollect = { asset ->
                        showMedia = null
                        selectPart(entry.id, PostPart.Media(asset), collectionOnly = true)
                    }, onRemove = { confirmMediaRemoval(entry, it) },
                    onPreviousMaterial = previous?.let { { switchFullMedia(it) } },
                    onNextMaterial = next?.let { { switchFullMedia(it) } })
        }
    }
    noteFor?.let { id ->
        entries.find { it.id == id }?.let { entry ->
            MaterialNoteSheet(entry, operation != null, onDismiss = { noteFor = null }) { note ->
                if (note == entry.note) noteFor = null
                else perform("Сохранение заметки", { store.edit(id) { it.put("note", note) } }) { noteFor = null }
            }
        }
    }
    tagsFor?.let { id ->
        entries.find { it.id == id }?.let { entry ->
            val aliases by store.tagAliases.collectAsState()
            val catalog by store.tagCatalog.collectAsState()
            val suggestions = remember(referenceLibrary, catalog, aliases) {
                catalog.ownTags(referenceLibrary.flatMap(LibraryEntry::manualTags), aliases)
            }
            MaterialTagSheet(entry, operation != null, onDismiss = { tagsFor = null }, suggestions, aliases) { tags ->
                if (tags == alphabeticalTags(entry.manualTags)) tagsFor = null
                else perform("Сохранение тегов", work = { store.setMaterialTags(id, tags) }, done = { tagsFor = null })
            }
        }
    }
    topicFor?.let { id ->
        entries.find { it.id == id }?.let { entry ->
            MaterialTopicSheet(entry, referenceLibrary, operation != null, onClose = { topicFor = null }) { _, organization ->
                perform("Сохранение темы", work = { store.updateMaterialMetadata(id, null, organization) },
                    done = { topicFor = null })
            }
        }
    }
    SelectedLocalMedia(mediaEntries, store, scanImage) { target, entry, asset, file ->
        val saved = entry.activeMediaOcr(asset)?.takeIf { it.mediaOcrText().isNotBlank() }
        EditImageSheet(file, operation != null, scan = true, onDismiss = ::returnFromScan,
            onOpenSaved = saved?.let { { scanImage = null; scanResult = target } },
            onRecognize = { region, mode ->
            var result: MediaOcrResult? = null
            perform("Распознавание текста", work = {
                result = if (!region.changed && mode == OcrMode.Automatic) {
                    recognizeMaterialPhoto(store, entry.id, asset.text("id"), asset.text("sha256"), useEditedText = false) {
                        scanLocalText(context, it, region, mode)
                    }
                } else store.materialOcrLock.withLock {
                    val computed = scanLocalText(context, file, region, mode)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (computed.text.isNotBlank()) {
                        store.saveMediaOcr(entry.id, asset, computed.text, region, computed.model, computed.engine, grid = computed.grid)
                    }
                    computed
                }
            }, done = {
                val found = result
                if (found == null || found.text.isBlank()) warning = "В выбранной области текст не найден" else {
                    val current = store.find(entry.id)?.activeMediaOcr(asset)
                    val useSaved = !region.changed && mode == OcrMode.Automatic &&
                        current != null && !current.has("region") && current.text("text") == found.text
                    freshScan = (found to region).takeUnless { useSaved }
                    freshScanSha = asset.text("sha256").takeUnless { useSaved }
                    scanImage = null
                    scanResult = target
                }
            })
        }, onApply = {})
    }
    val imageTarget = editImage
    if (aiImage == null && eraseImage == null && pendingPart == null && photoHistory == null && imageTarget != null) {
        editorState.SaveableStateProvider("photo:${imageTarget.entryId}:${imageTarget.attachmentId}") {
            SelectedLocalMedia(mediaEntries, store, imageTarget) { target, entry, asset, file ->
                EditImageSheet(file, operation != null, onDismiss = { closeImageEditor() },
                    onAi = { draft -> aiDraft = draft; aiImage = target },
                    onErase = { draft -> aiDraft = draft; eraseImage = target },
                    onVersions = remember(entry, asset) { photoVersions(entry, asset.text("id")) }
                        ?.takeIf { it.versions.size > 1 }?.let { { photoHistory = target } }) { edit ->
                    var result: PreparedImage? = null
                    perform("Подготовка копии", work = {
                        val edited = renderPhotoDraft(file, 4096, edit)
                        try { result = prepareDerivedImage(store.mediaRoot, asset, edited, edit = edit) }
                        finally { edited.recycle() }
                    }, done = {
                        result?.let { selectPart(entry.id, PostPart.Media(it.asset, it)) }
                    })
                }
            }
        }
    }
    photoHistory?.let { target ->
        val entry = mediaEntries.firstOrNull { it.id == target.entryId }
        val history = remember(entry, target) { entry?.let { photoVersions(it, target.attachmentId) } }
        if (entry != null && history != null) PhotoVersionSheet(history, store, operation != null, { photoHistory = null }) { selected ->
            perform("Выбор версии фото", work = {
                store.activatePhotoVersion(entry.id, history.original.text("id"), selected)
            }, done = {
                photoHistory = null
                editImage?.let { editorState.removeState("photo:${it.entryId}:${it.attachmentId}") }
                if (editImage?.attachmentId != history.original.text("id") && editImage != null) {
                    editImage = MediaTarget(entry.id, history.original.text("id"))
                }
                notify("Версия фото выбрана")
            })
        } else LaunchedEffect(target) { photoHistory = null }
    }
    SelectedLocalMedia(mediaEntries, store, aiImage) { _, entry, asset, file ->
        AiImageSheet(operation != null, onDismiss = { aiImage = null }, editedDraft = aiDraft.changed,
            onCancel = { aiJob?.cancel() }, onApply = { key, prompt, size ->
            runImageAi(entry, asset, "ИИ-редактирование", AiImageEdit.model,
                generate = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        RecoveryAiSettings(context).checkBudget(RecoveryAiProvider.OpenAi, reserve = true)
                    }
                    AiImageEdit.edit(context.cacheDir, file, key, prompt, aiDraft, size) {
                        RecoveryAiSettings(context).rules().verifyCloud(RecoveryAiProvider.OpenAi)
                    }
                }, onSuccess = { aiImage = null })
        })
    }
    SelectedLocalMedia(mediaEntries, store, eraseImage) { _, entry, asset, file ->
        AiEraseSheet(file, operation != null, onDismiss = { eraseImage = null }, draft = aiDraft, onCancel = { aiJob?.cancel() }) { key, prompt, mask ->
            runImageAi(entry, asset, "Удаление объектов с ИИ", AiImageEdit.eraseModel,
                generate = {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        RecoveryAiSettings(context).checkBudget(RecoveryAiProvider.OpenAi, reserve = true)
                    }
                    AiImageEdit.erase(context.cacheDir, file, key, prompt, mask, aiDraft) {
                        RecoveryAiSettings(context).rules().verifyCloud(RecoveryAiProvider.OpenAi)
                    }
                }, onSuccess = { eraseImage = null })
        }
    }
    frameRequest?.let { request ->
        VideoFrameCaptureSheet(request, store, onDismiss = {
            if (frameRequest == request) frameRequest = null
        }) {
            if (frameRequest != request) return@VideoFrameCaptureSheet
            frameRequest = null
            showMedia = null
            notifySavedCopy(MediaTarget(request.entryId, it.text("id")), frame = true)
        }
    }
    if (editImage == null && aiImage == null && eraseImage == null && photoHistory == null && scanImage == null && tagsFor == null && topicFor == null && scanResult == null && pendingPart == null && collectPhotos == null) operation?.let { label ->
        AlertDialog(onDismissRequest = {}, title = { Text(label) }, text = {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }, confirmButton = {})
    }
    val scanTarget = scanResult
    if (pendingPart == null && scanTarget != null) {
        editorState.SaveableStateProvider("ocr:${scanTarget.entryId}:${scanTarget.attachmentId}") {
            SelectedLocalMedia(mediaEntries, store, scanTarget) { _, entry, asset, file ->
                val versions = remember(entry, asset) { entry.ocrVersions(asset) }
                val saved = versions.firstOrNull()
                val fresh = freshScan?.takeIf { freshScanSha == asset.text("sha256") }
                if (freshScan != null && fresh == null) {
                    LaunchedEffect(asset.text("sha256")) {
                        returnFromScan()
                        warning = "Изображение изменилось. Повторите распознавание."
                    }
                }
                val displayedScan = remember { mutableStateOf(saved) }
                val original = fresh?.first?.text ?: displayedScan.value?.text("text")
                if (original != null) {
                    val revision = displayedScan.value?.ocrRevision()
                    OcrResultSheet(original, if (fresh == null) displayedScan.value?.text("editedText").orEmpty() else "",
                        operation != null, onClose = ::returnFromScan, onSave = { text ->
                            if (text == null) perform("Сохранение текста", work = { store.editMediaOcr(entry.id, asset, null, revision) },
                                done = { displayedScan.value = store.find(entry.id)?.ocrVersions(asset)?.firstOrNull() })
                            else selectPart(entry.id, PostPart.Text(text, asset), ocrRevision = revision)
                        }, fresh = fresh != null, sourceImage = file,
                        grid = fresh?.first?.grid ?: displayedScan.value?.ocrGrid(),
                        versions = if (fresh == null) versions else emptyList(),
                        stale = fresh == null && (revision != saved?.ocrRevision() || displayedScan.value?.text("sha256") != asset.text("sha256")),
                        onActivateVersion = { revision -> perform("Выбор версии", work = {
                            store.activateOcrVersion(entry.id, asset, revision)
                        }, done = { displayedScan.value = store.find(entry.id)?.ocrVersions(asset)?.firstOrNull() }) })
                }
            }
        }
    }
    importDiagnosticId?.let { id ->
        val entry = entries.firstOrNull { it.id == id }
            val issue = entry?.presentImportIssue()
        if (issue != null) {
            PostActionSheet("Технические сведения", { importDiagnosticId = null }) {
                Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(issue.summary, style = HubType.Body, color = HubPalette.Ink)
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(issue.diagnostic, style = HubType.Body, color = HubPalette.Ink)
                            Text("ID материала · $id", style = HubType.Metadata, color = HubPalette.Muted)
                        }
                    }
                }
            }
        }
    }
    sourceActions?.let { url ->
        PostActionSheet("Источник", { sourceActions = null }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 120.dp)
                .background(HubPalette.Background, RoundedCornerShape(12.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Uri.parse(url).host?.let { host -> Text(host, color = HubPalette.Muted, style = HubType.Metadata) }
                SelectionContainer { Text(url, color = HubPalette.Ink, style = HubType.Body) }
            }
            PostAction("link", if (maxMessagePath(url) != null) "Открыть в MAX" else "Открыть") { sourceActions = null; openSourceUrl(url) }
            if (vkWallPost(url) != null || publicVkVideoUrl(url) != null) {
                MediaDownloader.SEAL.intentFor(url)?.let { intent ->
                    PostAction("download", "Открыть в Seal") {
                        sourceActions = null
                        runCatching { context.startActivity(intent) }.onFailure {
                            warning = "Seal не открылся. Для доступного видео можно использовать приложение Seal или сохранить файл из VK."
                        }
                    }
                }
            }
            sourceAuthor?.let { profile ->
                PostAction("link", "Профиль автора") { sourceActions = null; openSourceUrl(profile) }
            }
            PostAction("clipboard", "Скопировать") {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Ссылка", url))
                sourceActions = null
                notify("Ссылка скопирована")
            }
            PostAction("share", "Поделиться") { sourceActions = null; shareSourceUrl(url) }
        }
    }
    collectEntry?.let { id -> entries.find { it.id == id }?.let { entry ->
        PostActionSheet("Что сохранить в коллекцию", { collectEntry = null }) {
            PostAction("folder", "Весь материал") { collectEntry = null; onCollection(id) }
            if (entry.collectionPhotos.isNotEmpty()) PostAction("image", "Все фото поста") {
                collectEntry = null
                collectPhotos = id
            }
            entry.textPart?.let { part ->
                PostAction("list", "Только текст поста") {
                    collectEntry = null
                    selectPart(id, part, collectionOnly = true)
                }
                PostAction("edit", "Текст в заметки") {
                    collectEntry = null
                    savePartInNotes(id, part)
                }
            }
        }
    } }
    collectPhotos?.let { id ->
        PartCollectionSheet("Все фото поста", collections, operation != null, { collectPhotos = null }) { target, name ->
            perform("Сохранение фотографий", work = { store.savePhotosToCollection(id, target, name) }, done = {
                collectPhotos = null
                notify("Все фото поста в коллекции")
            })
        }
    }
    pendingPart?.let { (id, part) ->
        val busy = operation != null || launchingDocument
        if (chooseCollection) {
            PartCollectionSheet(part.label, collections, busy, ::dismissPart, onNotes = { savePartInNotes(id, part) }) { target, name ->
                perform("Сохранение в коллекцию", work = { store.savePartToCollection(id, part, target, name) }, done = {
                    dismissPart()
                    notify("Сохранено в коллекции")
                    if (part is PostPart.Media && part.prepared != null) closeImageEditor()
                    if (part is PostPart.Text && part.source != null) returnFromScan()
                })
            }
        } else if (comparePhotoResult && part is PostPart.Media && part.prepared != null) {
            val source = materialPhotoSource(mediaEntries.firstOrNull { it.id == id }, part.asset)
            PhotoResultPreview(source?.let(store::localFile), part.prepared.file, part.asset, source) { comparePhotoResult = false }
        } else {
            PostActionSheet("Куда сохранить", ::dismissPart, busy = busy) {
                if (part is PostPart.Media && part.prepared != null) {
                    LocalPicture(part.prepared.file, "Сравнить фото до и после",
                        Modifier.fillMaxWidth().height(156.dp).clickable(enabled = !busy) { comparePhotoResult = true }, fit = true)
                    PostAction("compare", "Сравнить до и после") { if (!busy) comparePhotoResult = true }
                    PostAction("image", "Заменить показываемое фото") {
                        if (!busy) {
                            val target = part.asset.text("sourceAttachmentId")
                            perform("Замена фото", work = { store.replaceImage(id, target, part.prepared) }, done = {
                                dismissPart()
                                closeImageEditor()
                                notify("Фото заменено")
                            })
                        }
                    }
                }
                PostAction("folder", "В коллекцию") { if (!busy) chooseCollection = true }
                PostAction("edit", "В заметки") { if (!busy) savePartInNotes(id, part) }
                PostAction("download", "На смартфон · Проводник") {
                    if (!busy) {
                        launchingDocument = true
                        runCatching { partDocumentLauncher.launch(partDocument(part)) }.onFailure {
                            launchingDocument = false
                            warning = "Проводник недоступен"
                        }
                    }
                }
                PostAction("image", "В материалы поста") {
                    if (!busy) {
                        var savedAsset: JSONObject? = null
                        var ocrActivated = true
                        val scan = freshScan
                        val scanSha = freshScanSha
                        val revision = pendingOcrRevision
                        perform("Сохранение в материале", work = {
                            when (part) {
                                is PostPart.Media -> part.prepared?.let { savedAsset = store.addDerivedMedia(id, it.asset, it.file) }
                                is PostPart.Text -> {
                                    val asset = checkNotNull(part.source)
                                    if (scan != null) {
                                        check(scanSha == asset.text("sha256")) { "Изображение изменилось. Повторите распознавание." }
                                        ocrActivated = store.saveMediaOcr(id, asset, scan.first.text, scan.second,
                                            scan.first.model, scan.first.engine, editedText = part.body, grid = scan.first.grid)
                                    } else store.editMediaOcr(id, asset, part.body, revision)
                                }
                            }
                        }, done = {
                            dismissPart()
                            if (part is PostPart.Media) {
                                closeImageEditor(reopenFullscreen = false)
                                savedAsset?.let { notifySavedCopy(MediaTarget(id, it.text("id")), frame = false) }
                            } else {
                                returnFromScan()
                                notify(if (ocrActivated) "Сохранено в материале" else "Новый результат сохранён в версиях OCR. Выверенный текст остаётся активным.")
                            }
                        })
                    }
                }
                if (operation != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    proofreadText?.let { id -> entries.find { it.id == id }?.let { entry ->
        key(id) {
            PostProofreadingSheet(entry, store, onDismiss = { proofreadText = null }, onSaved = { message ->
                proofreadText = null
                notify(message)
            })
        }
    } }
    editText?.let { id -> entries.find { it.id == id }?.let { entry ->
        val editedAlready = entry.hasReaderBodyOverride
        val initial = remember(entry) { entry.editableReaderText }
        ReadingTextEditor(initial, operation != null, canReset = editedAlready, onDismiss = { editText = null },
            onDelete = { editText = null; removeText = id }) { newText ->
            perform("Сохранение текста", work = { store.setReaderBody(id, newText) }, done = { editText = null })
        }
    } }
    removeText?.let { id ->
        AlertDialog(onDismissRequest = { removeText = null }, containerColor = HubPalette.Surface,
            title = { Text("Удалить текст поста?") }, text = { Text("Фото и видео останутся. Исходный текст можно вернуть в редакторе.") },
            confirmButton = { TextButton(onClick = {
                removeText = null
                perform("Удаление текста", work = { store.setReaderBody(id, "") })
            }) { Text("Удалить текст", color = HubPalette.Danger) } },
            dismissButton = { TextButton(onClick = { removeText = null }) { Text("Отмена") } })
    }
    linkedUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { linkedUrl = null },
            title = { Text("Ссылка в материале") },
            text = { Text(Uri.parse(url).host.orEmpty()) },
            confirmButton = {
                if (onSaveLinkedArticle != null) TextButton(onClick = {
                    linkedUrl = null
                    onSaveLinkedArticle(url)
                }) { Text("Сохранить в библиотеку") }
            },
            dismissButton = {
                TextButton(onClick = {
                    linkedUrl = null
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { warning = "Не удалось открыть источник" }
                }) { Text("Открыть в браузере") }
            },
        )
    }
    if (menu) PostActionSheet("Действия", { menu = false }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (onContextualAi != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val favorite = if (current.favorite) "Убрать из избранного" else "В избранное"
                    listOf(Triple("favorite", favorite, {
                        menu = false
                        perform("Избранное", work = { store.edit(current.id) { it.put("favorite", !current.favorite) } })
                    }), Triple("edit", "Изменить", { menu = false; onEdit(current.id) }),
                        Triple("folder", "Коллекция", { menu = false; onCollection(current.id) })
                    ).forEach { (symbol, title, click) ->
                        Surface(onClick = { click() }, shape = RoundedCornerShape(12.dp), color = HubPalette.Selected,
                            modifier = Modifier.weight(1f).heightIn(min = 80.dp)) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                                Glyph(symbol, HubPalette.Accent, 22.dp)
                                Text(title, style = HubType.Navigation, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
            } else {
            Text("Материал", style = HubType.Navigation, color = HubPalette.Muted, modifier = Modifier.padding(8.dp))
            PostAction("favorite", if (current.favorite) "Убрать из избранного" else "В избранное") {
                menu = false
                perform("Избранное", work = { store.edit(current.id) { it.put("favorite", !current.favorite) } })
            }
            PostAction("edit", "Название, тема, теги и заметка") {
                menu = false
                onEdit(current.id)
            }
            }
            PostAction("text", "Редактировать текст поста") {
                menu = false
                editText = current.id
            }
            if (onContextualAi == null && onAnalyze != null && current.readerBody.isNotBlank()) PostAction("star", "Рабочие инструменты AI") {
                menu = false
                onAnalyze(current.id, null)
            }
            val separateCover = current.cover?.takeIf { cover -> store.localFile(cover) != null &&
                current.content.none { it.text("id") == cover.text("id") } }
            val canAttach = onAttach != null && (supportsExternalMedia(current.url) || current.source in setOf("VK", "MAX"))
            if (separateCover != null || canAttach || current.hiddenMedia.isNotEmpty())
                Text("Файлы", style = HubType.Navigation, color = HubPalette.Muted, modifier = Modifier.padding(8.dp))
            if (current.hiddenMedia.isNotEmpty()) PostAction("undo", "Вернуть убранные вложения") {
                menu = false
                perform("Восстановление вложений", work = { store.restoreHiddenMedia(current.id) })
            }
            separateCover?.let { cover ->
                PostAction("download", "Скачать обложку") {
                    menu = false
                    onSave(cover)
                }
            }
            if (canAttach) PostAction("attach", "Прикрепить скачанные файлы") {
                menu = false
                onAttach(current.id)
            }
            if (entries.size > 1) Text("Навигация · ${pager.currentPage+1} из ${entries.size}", style = HubType.Navigation, color = HubPalette.Muted, modifier = Modifier.padding(8.dp))
            if (pager.currentPage > 0) PostAction("back", "Предыдущий материал") {
                menu = false
                scope.launch { pager.animateScrollToPage(pager.currentPage - 1, animationSpec = tween(SelectionMotionMs)) }
            }
            if (pager.currentPage < entries.lastIndex) PostAction("next", "Следующий материал") {
                menu = false
                scope.launch { pager.animateScrollToPage(pager.currentPage + 1, animationSpec = tween(SelectionMotionMs)) }
            }
            HorizontalDivider(color = HubPalette.Border)
            PostAction("trash", "Удалить материал", destructive = true) {
                menu = false
                confirmDelete = true
            }
        }
    }
    removal?.let { target ->
        AlertDialog(onDismissRequest = { removal = null }, containerColor = HubPalette.Surface,
            title = { Text("Убрать вложение из карусели?") },
            text = { Text("Вложение можно вернуть через меню материала.") },
            confirmButton = { TextButton(onClick = {
                removal = null
                perform("Обновление карусели", work = { store.hideMedia(target.entryId, target.attachmentId) }, done = {
                    if (showMedia == target.entryId) {
                        val updated = store.entries.value.firstOrNull { it.id == target.entryId }
                        val visible = updated?.let { galleryAssets(it, null) }.orEmpty().filter { store.playableLocalMedia(it) != null }
                        if (visible.isEmpty()) showMedia = null
                        else if (mediaAttachment == target.attachmentId) mediaAttachment = visible.first().text("id")
                    }
                    notify("Вложение убрано")
                })
            }) { Text("Убрать", color = HubPalette.Danger) } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("Отмена") } })
    }
    if(confirmDelete)AlertDialog(onDismissRequest={confirmDelete=false},title={Text("Удалить материал?")},text={Text("Запись будет скрыта. Сразу после удаления можно нажать «Отменить».")},confirmButton={TextButton(onClick={confirmDelete=false;onDelete(current.id)}){Text("Удалить")}},dismissButton={TextButton(onClick={confirmDelete=false}){Text("Отмена")}})
    warning?.let{text->AlertDialog(onDismissRequest={warning=null},text={Text(text)},confirmButton={TextButton(onClick={warning=null}){Text("Понятно")}})}
}

@Composable
internal fun VideoReferenceMarks(marks: List<AiVideoMark>, onOpen: (AiVideoMark) -> Unit) {
    var visible by rememberSaveable(marks.size) { mutableIntStateOf(0) }
    TextButton(onClick = { visible = if (visible == 0) 12 else 0 }) {
        Text(if (visible == 0) "Таймкоды · ${marks.size}" else "Свернуть таймкоды")
    }
    marks.take(visible).forEach { mark ->
        TextButton(onClick = { onOpen(mark) }) { Text(mark.label) }
    }
    if (visible in 1 until marks.size) TextButton(onClick = { visible += 12 }) {
        Text("Ещё ${minOf(12, marks.size - visible)}")
    }
}

@Composable
private fun RelatedMaterialsSection(
    results: List<RelatedMaterial>,
    store: LibraryStore,
    topicLabel: String,
    onOpen: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("related-materials"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Связанные материалы", Modifier.semantics { heading() },
            style = HubType.Section, color = HubPalette.Ink)
        for ((entry, commonTag) in results) {
            val cover = remember(entry, store) { entry.localCover(store) }
            val picture = remember(cover, store) {
                cover?.takeIf { it.text("mimeType").startsWith("image/") }?.let(store::localFile)
                    ?.takeIf { it.length() > 0 }
            }
            val reason = commonTag?.let { "Общий тег #$it" } ?: "Тема · $topicLabel"
            val shape = RoundedCornerShape(HubDimensions.FieldRadius)
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).background(HubPalette.Surface)
                .clickable(onClickLabel = "Открыть связанный материал") { onOpen(entry.id) }
                .testTag("related-${entry.id}").padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val icon = filterChoiceIcons[entry.filterFormat()] ?: "article"
                if (picture != null) {
                    LocalPicture(picture, "", Modifier.size(52.dp, 44.dp).clip(RoundedCornerShape(8.dp))
                        .clearAndSetSemantics {}, target = 160)
                } else Box(Modifier.size(44.dp).background(HubPalette.Soft, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center) {
                    Glyph(icon, HubPalette.Accent, 20.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.readerTitle, style = HubType.CardTitle, color = HubPalette.Ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(reason, style = HubType.Metadata, color = HubPalette.Muted)
                }
                Glyph("next", HubPalette.Muted, 18.dp)
            }
        }
    }
}
@Composable
internal fun ReaderText(block: JSONObject, onLink: ((String) -> Unit)? = null) {
    val kind = block.text("kind")
    val code = kind == "CODE"
    val content = remember(block, onLink) {
        buildAnnotatedString {
            if (kind == "LIST_ITEM") append(block.text("marker").ifBlank { "•" } + " ")
            for (run in block.optJSONArray("runs")?.objects().orEmpty()) {
                val start = length
                withStyle(SpanStyle(
                    fontWeight = FontWeight.Bold.takeIf { run.optBoolean("bold") },
                    fontStyle = FontStyle.Italic.takeIf { run.optBoolean("italic") },
                    fontFamily = FontFamily.Monospace.takeIf { run.optBoolean("code") },
                )) {
                    val text = run.text("text")
                    append(if (code || run.optBoolean("code")) text else displayText(text))
                }
                val href = run.text("href")
                if ((href.startsWith("https://") || href.startsWith("http://")) && length > start) {
                    addLink(
                        LinkAnnotation.Url(href, TextLinkStyles(style = SpanStyle(
                            color = HubPalette.Accent, textDecoration = TextDecoration.Underline,
                        )), linkInteractionListener = onLink?.let { handle -> { handle(href) } }),
                        start, length,
                    )
                }
            }
        }
    }
    val surface = Modifier.fillMaxWidth().then(
        if (kind in setOf("QUOTE", "CODE", "TABLE_ROW")) {
            Modifier.background(HubPalette.Soft, RoundedCornerShape(8.dp)).padding(8.dp)
        } else Modifier,
    )
    SelectionContainer {
        if (code) {
            Box(surface.horizontalScroll(rememberScrollState())) {
                Text(content, style = HubType.Body.copy(fontFamily = FontFamily.Monospace), softWrap = false)
            }
        } else {
            Text(content, if (kind == "HEADING") surface.semantics { heading() } else surface,
                style = if (kind == "HEADING") HubType.ReaderHeading else HubType.ReaderBody)
        }
    }
}
@Composable internal fun MaterialEditor(
    e: LibraryEntry, suggestions: List<String>, aliases: TagAliases, topics: List<String>,
    saving: Boolean, error: String?,
    onDismiss: () -> Unit, onSave: (String?, String?, String?, List<String>?) -> Unit,
) {
    val initialTitle = rememberSaveable(e.id) { catalogTitle(e) }
    val initialNote = rememberSaveable(e.id) { e.note }
    val initialTopic = rememberSaveable(e.id) { e.topic }
    val initialTags = rememberSaveable(e.id) { cleanTags(e.manualTags) }
    var title by rememberSaveable(e.id) { mutableStateOf(initialTitle) }
    var note by rememberSaveable(e.id) { mutableStateOf(initialNote) }
    var topic by rememberSaveable(e.id) { mutableStateOf(initialTopic) }
    var tags by rememberSaveable(e.id) { mutableStateOf(initialTags) }
    var tagInput by rememberSaveable(e.id) { mutableStateOf("") }
    var editingTag by rememberSaveable(e.id) { mutableStateOf<String?>(null) }
    var choosingTopic by rememberSaveable(e.id) { mutableStateOf(false) }
    val finalTags = applyTagInput(tags, tagInput, editingTag, suggestions, aliases)
    RecoverySheet(onDismiss = onDismiss, busy = saving) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            RecoverySheetHeader("Редактирование", "Закрыть редактирование", onDismiss, saving)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Название") },
                    modifier = Modifier.fillMaxWidth(), enabled = !saving, maxLines = 3)
                OutlinedTextField(note, { note = it }, label = { Text("Моя заметка") }, minLines = 3, maxLines = 7,
                    modifier = Modifier.fillMaxWidth(), enabled = !saving)
                MaterialNoteActions(note, { note = it }, enabled = !saving)
                OrganizationRail("folder", "Тема", topic.takeUnless { it == "Без темы" } ?: "Входящие",
                    choosingTopic, !saving, onToggle = { choosingTopic = !choosingTopic }) {
                    TopicChoices(topics, topic, !saving, showAutomatic = false) { choice ->
                        topic = choice ?: "Без темы"
                        choosingTopic = false
                    }
                }
                TagPicker(tags, { tags = it }, tagInput, { tagInput = it.take(400) }, suggestions, aliases,
                    enabled = !saving, editing = editingTag, onEdit = { editingTag = it },
                    sources = TagSuggestionSources(legacy = e.automaticTags))
            }
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Metadata) }
            HubPrimaryButton("Сохранить", enabled = (tagInput == editingTag || tagInputCanSave(tagInput)), busy = saving,
                modifier = Modifier.padding(vertical = 8.dp), onClick = {
                    onSave(title.trim().takeIf { it != initialTitle }, note.takeIf { it != initialNote },
                        topic.takeIf { it != initialTopic }, alphabeticalTags(finalTags)
                            .takeIf { it != alphabeticalTags(initialTags) })
                })
        }
    }
}
internal val filterChoiceIcons = mapOf(
    "Фото" to "image", "Видео" to "play", "Reels" to "video", "Карусель" to "stack", "Статья" to "article",
    "Документ" to "document", "Текст" to "text", "Скан" to "scan", "Ссылка" to "link",
    "С заметкой" to "edit", "Без заметки" to "document",
    "Сначала новое" to "down", "Сначала старое" to "up", "По названию" to "sort",
)

@Composable
internal fun TagFilterSheet(
    all: List<LibraryEntry>,
    tags: List<String>,
    onDismiss: () -> Unit,
    onApply: (List<String>) -> Unit,
    tagAliases: TagAliases = TagAliases(),
    onManageTags: (() -> Unit)? = null,
    applyLabel: String = "Применить",
) {
    var draft by rememberSaveable { mutableStateOf(tagAliases.display(tags)) }
    var query by rememberSaveable { mutableStateOf("") }
    var tagTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var tagLimit by rememberSaveable(query, tagTopic) { mutableIntStateOf(80) }
    LaunchedEffect(tagAliases) { draft = tagAliases.display(draft) }
    val topicTags = remember(all, tagTopic, tagAliases) {
        alphabeticalTags(tagAliases.display(all.asSequence().filter { tagTopic == null || it.topic == tagTopic }
            .flatMap { it.tags.asSequence() }.toList()))
    }
    var showService by rememberSaveable { mutableStateOf(false) }
    val serviceKeys = remember(all) { serviceTagKeys(all) }
    val serviceCount = remember(topicTags, serviceKeys) { topicTags.count { tagKey(it) in serviceKeys } }
    val options = remember(topicTags, query, tagAliases, showService, serviceKeys) {
        val search = tagKey(query)
        topicTags.filter {
            if (search.isNotBlank()) tagAliases.matches(it, search)
            else showService || tagKey(it) !in serviceKeys
        }
    }
    val batches = remember(options, tagLimit) { options.take(tagLimit).chunked(24) }
    val selectedKeys = remember(draft) { draft.map(::tagKey).toSet() }
    RecoverySheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding().testTag("tag-filter-sheet")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RecoverySheetTitle("Теги", Modifier.weight(1f))
                if (draft.isNotEmpty()) {
                    Text("Выбрано ${draft.size}", fontSize = 12.sp, color = HubPalette.Muted)
                }
                if (onManageTags != null) HubIcon("tune", "Управление тегами", onManageTags)
                HubIcon("close", "Закрыть фильтр", onDismiss)
            }
            HubSearchField(query, { query = it.take(128) }, "Найти тег")
            val topics = remember(all) { all.map { it.topic }.distinct().sorted() }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                item { CompactChip("Все темы", tagTopic == null, "stack") { tagTopic = null } }
                items(topics) { name ->
                    CompactChip(name, tagTopic == name, "folder", dense = true) { tagTopic = name }
                }
            }
            val optionsScroll = rememberLazyListState()
            LaunchedEffect(query, tagTopic) { optionsScroll.scrollToItem(0) }
            LazyColumn(Modifier.heightIn(max = 280.dp).weight(1f, fill = false), state = optionsScroll) {
                if (draft.isNotEmpty()) item {
                    SelectedTagChips(draft, onRemove = { value ->
                        draft = draft.filterNot { tagKey(it) == tagKey(value) }
                    }, removeLabel = "Снять тег")
                }
                if (serviceCount > 0 && query.isBlank()) item {
                    CompactChip("Служебные · $serviceCount", showService, if (showService) "up" else "down") {
                        showService = !showService
                    }
                }
                items(batches) { batch ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        batch.forEach { value ->
                            val valueKey = tagKey(value)
                            val chosen = valueKey in selectedKeys
                            TagChip(value, picked = chosen, onClick = {
                                draft = if (chosen) draft.filterNot { tagKey(it) == valueKey } else draft + value
                            })
                        }
                    }
                }
                if (options.size > tagLimit) item {
                    TextButton(onClick = { tagLimit += 80 }) { Text("Показать ещё · ${options.size - tagLimit}") }
                }
                if (options.isEmpty() && (serviceCount == 0 || query.isNotBlank())) item { Text("Нет подходящих тегов", Modifier.padding(vertical = 8.dp), color = HubPalette.Muted) }
            }
            HorizontalDivider(color = HubPalette.Border)
            val large = LocalDensity.current.fontScale > 1.3f
            @Composable
            fun Secondary(modifier: Modifier, reset: Boolean) {
                TextButton(
                    onClick = {
                        if (reset) draft = emptyList()
                        else onDismiss()
                    },
                    modifier = modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text(if (reset) "Сбросить" else "Отмена") }
            }
            @Composable
            fun Apply(modifier: Modifier) {
                HubPrimaryButton(applyLabel, { onApply(draft) }, modifier)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Secondary(Modifier.weight(1f), false)
                Secondary(Modifier.weight(1f), true)
                if (!large) Apply(Modifier.weight(1f))
            }
            if (large) Apply(Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
        }
    }
}
