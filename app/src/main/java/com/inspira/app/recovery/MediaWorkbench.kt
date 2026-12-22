@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

internal data class MediaTarget(val entryId: String, val attachmentId: String) : java.io.Serializable

@Composable internal fun SelectedLocalMedia(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    target: MediaTarget?,
    content: @Composable (MediaTarget, LibraryEntry, JSONObject, File) -> Unit,
) {
    if (target == null) return
    val entry = entries.firstOrNull { it.id == target.entryId } ?: return
    val asset = entry.visualAttachments.firstOrNull { it.text("id") == target.attachmentId }
        ?: entry.attachments.firstOrNull { it.text("id") == target.attachmentId } ?: return
    val file = store.localFile(asset) ?: return
    content(target, entry, asset, file)
}

@Composable internal fun DetailMedia(
    entry: LibraryEntry,
    store: LibraryStore,
    assets: List<JSONObject>,
    active: Boolean,
    playingId: String?,
    onPlay: (String) -> Unit,
    maxHeight: Int,
    onFull: (JSONObject, VideoPlayback?) -> Unit,
    onEdit: (JSONObject) -> Unit,
    onScan: (JSONObject) -> Unit,
    onFrame: (JSONObject, Long) -> Unit,
    onCollect: ((JSONObject) -> Unit)? = null,
    onSave: ((JSONObject) -> Unit)? = null,
    onShare: ((JSONObject) -> Unit)? = null,
    onRemove: ((JSONObject) -> Unit)? = null,
    initialAssetId: String? = null,
    onFrameImage: ((JSONObject, Float) -> Unit)? = null,
    playerEligible: Boolean = active,
    playbackPositions: Map<String, Long>? = null,
    onPlaybackPosition: ((JSONObject, Long) -> Unit)? = null,
    resumedPlayback: Map<String, VideoPlayback> = emptyMap(),
    onPlaybackEnd: ((JSONObject, VideoPlayback) -> Unit)? = null,
    animateCatalogCover: Boolean = false,
    viewportHeight: Dp? = null,
    fullWidthVideo: Boolean = false,
    onSlideSettled: ((String) -> Unit)? = null,
    compact: Boolean = false,
) {
    if (assets.isEmpty()) return
    val initialPage = assets.indexOfFirst { it.text("id") == initialAssetId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = initialPage, pageCount = { assets.size })
    val scope = rememberCoroutineScope()
    val selectedIndex = pager.currentPage.coerceIn(assets.indices)
    val current = assets[selectedIndex]
    val settledIndex = pager.settledPage.coerceIn(assets.indices)
    val settledAssetId = assets[settledIndex].text("id")
    LaunchedEffect(settledAssetId) { onSlideSettled?.invoke(settledAssetId) }
    var videoZoom by remember(settledAssetId) { mutableFloatStateOf(1f) }
    var videoPositions by rememberSaveable(entry.id) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    val settledVideoKey = videoPlaybackKey(entry.id, assets[settledIndex])
    var videoChrome by remember(settledVideoKey, playerEligible) {
        mutableStateOf(playerEligible && resumedPlayback[settledVideoKey]?.playing == false)
    }
    val reel = entry.isReel()
    val (background, selectBackground) = rememberViewerBackground(reels = reel)
    val image = current.text("mimeType").startsWith("image/")
    val stills = remember(assets) { assets.filter { it.text("mimeType").startsWith("image/") } }
    val portrait by produceState(stills.firstOrNull { (assetAspectRatio(it) ?: 1f) < 1f }, stills, store) {
        value = withContext(Dispatchers.IO) {
            stills.firstOrNull { (orientedPhotoRatio(it, store.localFile(it)) ?: 1f) < 1f }
        }
    }
    val representative = portrait ?: assets.first()
    val imageRatio = if (portrait != null) 4f / 5f else rememberPhotoRatio(representative, store.localFile(representative))
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val mainVideo = assets.singleOrNull()?.takeIf { fullWidthVideo && it.text("mimeType").startsWith("video/") }
            val videoRatio = mainVideo?.let { rememberVideoDisplayRatio(it, store.playableLocalMedia(it)) }
            val naturalHeight = videoRatio?.let { (maxWidth / it).coerceAtMost(maxHeight.dp) } ?: detailMediaHeight(maxWidth, maxHeight, entry, representative, imageRatio)
            val videoViewport = viewportHeight ?: this.maxHeight.takeIf { it.value.isFinite() }
            val height = if (representative.text("mimeType").startsWith("video/") && videoViewport != null) {
                minOf(naturalHeight, videoViewport)
            } else naturalHeight
            val frameRatio = maxWidth.value / height.value
            HorizontalPager(pager, Modifier.fillMaxWidth()
                .heightIn(min = height).clip(RoundedCornerShape(14.dp))
                .background(background.bottom).testTag("inline-media-${entry.id}")
                .semantics {
                    if (assets.size > 1) this[SemanticsActions.CustomActions] = buildList {
                        if (pager.currentPage > 0) add(CustomAccessibilityAction("Предыдущий слайд") {
                            scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }; true
                        })
                        if (pager.currentPage < assets.lastIndex) add(CustomAccessibilityAction("Следующий слайд") {
                            scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }; true
                        })
                    }
                }, verticalAlignment = Alignment.Top, userScrollEnabled = videoZoom <= 1.01f,
                key = { assets.getOrNull(it)?.text("id") ?: it }) { index ->
                val asset = assets.getOrNull(index) ?: return@HorizontalPager
                val id = asset.text("id")
                val video = asset.text("mimeType").startsWith("video/")
                val file = store.playableLocalMedia(asset)
                val poster = entry.cover?.takeIf { video && assets.size == 1 }
                val posterFile = poster?.let(store::localFile)
                val mediaBackdrop = rememberMediaBackdrop(background, image = if (video) posterFile else file,
                    video = file.takeIf { video })
                Box(Modifier.fillMaxWidth().background(mediaBackdrop.brush()), contentAlignment = Alignment.TopCenter) {
                    if (video && file != null && index == pager.settledPage && playerEligible) {
                        key(id, asset.text("sha256")) {
                            val positionKey = videoPlaybackKey(entry.id, asset)
                            val resume = resumedPlayback[positionKey]
                            MediaPlayer(file, Modifier.fillMaxWidth(), playingAllowed = active && !pager.isScrollInProgress,
                                inlinePictureHeight = minOf(height, videoViewport ?: height),
                                inlineViewportHeight = videoViewport,
                                fillInlineFrame = mainVideo != null,
                                onZoom = { videoZoom = it },
                                initialMs = (playbackPositions ?: videoPositions)[positionKey] ?: 0L,
                                onPosition = {
                                    videoPositions = recordVideoPosition(videoPositions, entry.id, asset, it)
                                    onPlaybackPosition?.invoke(asset, it)
                                },
                                chromeVisible = videoChrome, onToggleChrome = { videoChrome = !videoChrome },
                                onFull = { onFull(asset, it) }, onFrame = { onFrame(asset, it) },
                                onSaveVideo = onSave?.let { save -> { save(asset) } },
                                onShareVideo = onShare?.let { share -> { share(asset) } },
                                onCollectVideo = onCollect?.let { collect -> { collect(asset) } },
                                backdrop = mediaBackdrop.bottom,
                                autoPlay = id == playingId, resume = resume,
                                onPlaybackEnd = { onPlaybackEnd?.invoke(asset, it) },
                                poster = posterFile, posterFraming = poster?.let(entry::imageFraming), description = entry.readerTitle,
                                videoBackground = background, onBackground = selectBackground,
                                expectedAspect = videoRatio ?: assetAspectRatio(asset),
                                onAdjustCover = if (poster != null && posterFile != null && onFrameImage != null) {
                                    { onFrameImage(poster, frameRatio) }
                                } else null,
                                onRemove = onRemove?.let { remove -> { remove(asset) } },
                                showCoverPlay = true)
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().height(height)
                            .combinedClickable(onClickLabel = if (video) "Воспроизвести видео" else "Открыть медиа",
                                onLongClickLabel = "Настроить ракурс изображения",
                                onLongClick = when {
                                    onFrameImage == null -> null
                                    !video && file != null -> ({ onFrameImage(asset, frameRatio) })
                                    poster != null && posterFile != null -> ({ onFrameImage(poster, frameRatio) })
                                    else -> null
                                },
                                onClick = { if (video) onPlay(id) else onFull(asset, null) }), contentAlignment = Alignment.Center) {
                            LocalPicture(if (video) posterFile else file, entry.readerTitle,
                                Modifier.fillMaxSize(), fit = mainVideo == null, target = 1440, videoFile = file.takeIf { video },
                                preferVideoFrame = video,
                                catalogCover = catalogCoverKey(entry, asset).takeIf {
                                    animateCatalogCover && index == 0 && pager.settledPage == 0
                                }, coverShape = RoundedCornerShape(14.dp),
                                framing = (if (video) poster else asset)?.let(entry::imageFraming))
                            if (!video && assets.size > 1) MediaCornerBadge("stack", "Карусель", assets.size.toString(),
                                "Вложений: ${assets.size}", Modifier.align(Alignment.BottomEnd).padding(8.dp))
                        }
                    }
                }
            }
        }
        if (assets.size > 1) {
            val strip = rememberLazyListState()
            LaunchedEffect(settledIndex) {
                if (strip.layoutInfo.visibleItemsInfo.none { it.index == settledIndex && it.offset >= 0 &&
                    it.offset + it.size <= strip.layoutInfo.viewportEndOffset }) strip.animateScrollToItem(settledIndex)
            }
            LazyRow(Modifier.padding(top = 8.dp), state = strip, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(assets.size, key = { assets[it].text("id") }) { index ->
                    val asset = assets[index]
                    val file = store.localFile(asset)
                    val movie = asset.text("mimeType").startsWith("video/")
                    val shape = RoundedCornerShape(8.dp)
                    LocalPicture(file.takeUnless { movie }, "Слайд ${index+1} из ${assets.size}",
                        Modifier.size(52.dp).clip(shape)
                            .border(2.dp, if (index == selectedIndex) HubPalette.Accent else Color.Transparent, shape)
                            .clickable { scope.launch { pager.animateScrollToPage(index, animationSpec = androidx.compose.animation.core.tween(210)) } }
                            .padding(3.dp).clip(shape), fit = true, target = 128, videoFile = file.takeIf { movie }, preferVideoFrame = movie)
                }
            }
        }
        if (image) {
            CarouselPhotoOriginLabel(current)
            if (assets.size > 1) Text("${selectedIndex + 1} / ${assets.size}", Modifier.testTag("inline-media-counter"),
                fontSize = 12.sp, color = HubPalette.Muted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                HubIcon("crop", "Обрезать и редактировать фото", { onEdit(current) })
                HubIcon("scan", "Распознать текст на фото", { onScan(current) })
                if (!compact) onCollect?.let { HubIcon("folder", "Только это фото в коллекцию", { it(current) }) }
                onSave?.let { HubIcon("download", "Скачать фото", { it(current) }) }
                onShare?.let { HubIcon("share", "Поделиться фото", { it(current) }) }
                onRemove?.let { remove ->
                    Box {
                        var menu by remember(current) { mutableStateOf(false) }
                        HubIcon("more", "Действия со слайдом", { menu = true })
                        HubMenu(menu, { menu = false }) {
                            if (compact) onCollect?.let { collect ->
                                HubMenuAction("Только это фото в коллекцию") { menu = false; collect(current) }
                            }
                            HubMenuAction("Убрать из карусели", destructive = true) { menu = false; remove(current) }
                        }
                    }
                }
            }
        } else if (assets.size > 1) {
            Text("${selectedIndex + 1} / ${assets.size}", Modifier.testTag("inline-media-counter"),
                fontSize = 12.sp, color = HubPalette.Muted)
        }
    }
}

@Composable internal fun EditImageSheet(
    file: File,
    saving: Boolean,
    scan: Boolean = false,
    onDismiss: () -> Unit,
    onRecognize: ((ImageEdit, OcrMode) -> Unit)? = null,
    onOpenSaved: (() -> Unit)? = null,
    onAi: ((ImageEdit) -> Unit)? = null,
    onErase: ((ImageEdit) -> Unit)? = null,
    onVersions: (() -> Unit)? = null,
    onApply: (ImageEdit) -> Unit,
) {
    var edit by rememberSaveable(file.path) { mutableStateOf(ImageEdit()) }
    var committed by rememberSaveable(file.path) { mutableStateOf(ImageEdit()) }
    var undo by rememberSaveable(file.path) { mutableStateOf(arrayListOf<ImageEdit>()) }
    var redo by rememberSaveable(file.path) { mutableStateOf(arrayListOf<ImageEdit>()) }
    var aiTools by rememberSaveable(file.path) { mutableStateOf(false) }
    var crop by rememberSaveable(file.path) { mutableStateOf(true) }
    var adjustments by rememberSaveable(file.path) { mutableStateOf(false) }
    var document by rememberSaveable(file.path) { mutableStateOf(false) }
    var documentPreview by rememberSaveable(file.path) { mutableStateOf(false) }
    var modeIndex by rememberSaveable(file.path) { mutableIntStateOf(0) }
    var automaticScan by rememberSaveable(file.path) { mutableStateOf(ImageEdit()) }
    var documentScan by rememberSaveable(file.path) { mutableStateOf(ImageEdit(documentStyle = DocumentStyle.Color)) }
    var compare by rememberSaveable(file.path) { mutableStateOf(false) }
    fun finishEdit() {
        if (edit == committed) return
        if (!scan) {
            undo = ArrayList((undo + committed).takeLast(24))
            redo = arrayListOf()
        }
        committed = edit
    }
    fun previewEdit(next: ImageEdit) {
        compare = false
        edit = next
    }
    fun applyEdit(next: ImageEdit) {
        previewEdit(next)
        finishEdit()
    }
    val source by produceState<Result<Bitmap>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { decodeMediaImage(file, 1200) } }
    }
    val preview = source?.getOrNull()
    val displayedEdit = if (compare) ImageEdit() else edit
    val isDocument = if (scan) OcrMode.entries[modeIndex] == OcrMode.Document else document
    val documentFrame = edit.documentFrame ?: DocumentFrame.fromCrop(edit)
    val showDocumentFrame = isDocument && !documentPreview && !compare
    val documentEdit = if (showDocumentFrame) ImageEdit() else displayedEdit
    val preparedDocument by key(preview, documentEdit.documentFrame, documentEdit.documentStyle) {
        produceState<Result<Bitmap>?>(null) {
            val sourceBitmap = preview ?: return@produceState
            if (documentEdit.documentFrame == null && documentEdit.documentStyle == DocumentStyle.Original) {
                value = Result.success(sourceBitmap)
                return@produceState
            }
            delay(70)
            var output: Bitmap? = null
            try {
                withContext(Dispatchers.Default) { output = documentEdit.documentBase(sourceBitmap) { ensureActive() } }
                value = Result.success(checkNotNull(output))
                output = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                value = Result.failure(failure)
            } finally {
                output?.takeIf { it !== sourceBitmap }?.recycle()
            }
        }
    }
    val documentBase = preparedDocument?.getOrNull()
    val tones = displayedEdit.adjustmentsOnly()
    var adjusted by remember(documentBase) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(documentBase, tones) {
        val sourceBitmap = documentBase
        if (sourceBitmap == null || showDocumentFrame || !tones.hasDetailAdjustments) {
            adjusted = null
            return@LaunchedEffect
        }
        delay(40)
        var rendered: Bitmap? = null
        try {
            withContext(Dispatchers.Default) { rendered = tones.apply(sourceBitmap) { ensureActive() } }
            adjusted = checkNotNull(rendered)
            rendered = null
        } finally {
            rendered?.recycle()
        }
    }
    RecoverySheet(onDismiss = onDismiss, busy = saving) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecoverySheetTitle(if (scan) "Область распознавания" else "Редактировать фото", Modifier.weight(1f))
                if (!scan && (onAi != null || onErase != null)) HubIcon("star", "Инструменты ИИ", {
                    aiTools = !aiTools
                    if (aiTools) { adjustments = false; document = false }
                }, selected = aiTools, enabled = !saving)
                if (onVersions != null && !scan) HubIcon("compare", "Версии фото", onVersions, enabled = !saving)
                HubIcon("close", if (scan) "Закрыть сканер" else "Закрыть редактор", onDismiss, enabled = !saving)
            }
            if (preview != null) {
                val hint = when {
                    showDocumentFrame -> "Совместите четыре угла рамки с краями страницы"
                    isDocument -> null
                    scan -> "Выделите текст рамкой или оставьте всё фото"
                    crop && !adjustments && !aiTools -> "Измените рамку по углам или сторонам"
                    else -> null
                }
                if (hint != null) Text(hint, Modifier.padding(bottom = 6.dp), fontSize = 13.sp, color = HubPalette.Muted)
                Box(Modifier.fillMaxWidth().heightIn(max = 440.dp).weight(1f)
                    .clip(RoundedCornerShape(10.dp)).background(HubPalette.Background).padding(6.dp)) {
                    if (showDocumentFrame) DocumentFrameEditor(preview, documentFrame, enabled = !saving,
                        onChangeFinished = ::finishEdit, onChange = { previewEdit(edit.withDocumentFrame(it)) })
                    else documentBase?.let { rectified ->
                        ImageCropFrame(rectified, displayedEdit,
                            enabled = !isDocument && !saving && !compare && (scan || crop && !adjustments && !aiTools),
                            adjustedPhoto = adjusted.takeIf { tones.hasDetailAdjustments },
                            onChangeFinished = ::finishEdit, onChange = ::previewEdit)
                    } ?: if (preparedDocument?.isFailure == true) {
                        Text("Не удалось подготовить документ. Измените углы рамки.",
                            Modifier.align(Alignment.Center).padding(12.dp), color = HubPalette.Muted)
                    } else CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                if (isDocument) {
                    DocumentCorrectionOptions(edit, enabled = !saving) {
                        documentPreview = true
                        applyEdit(it)
                    }
                    TextButton(onClick = { documentPreview = !documentPreview }, enabled = !saving) {
                        Text(if (documentPreview) "Изменить углы" else "Предпросмотр документа")
                    }
                }
                if (!scan) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("photo-editor-toolbar"),
                        verticalAlignment = Alignment.CenterVertically) {
                        MediaControlIcon("crop", "Рамка обрезки", {
                            crop = !crop || adjustments || aiTools || document
                            adjustments = false
                            aiTools = false
                            document = false
                        }, selected = crop && !adjustments && !aiTools && !document, enabled = !saving, caption = "Обрезка")
                        MediaControlIcon("scan", "Выровнять документ", {
                            document = !document
                            documentPreview = false
                            aiTools = false
                            adjustments = false
                            compare = false
                        }, selected = document, enabled = !saving, caption = "Документ")
                        MediaControlIcon("rotate", "Повернуть на 90 градусов", { applyEdit(edit.copy(turns = (edit.turns + 1) % 4)) },
                            enabled = !saving, caption = "Поворот")
                        MediaControlIcon("mirror", "Отразить по горизонтали", { applyEdit(edit.copy(mirror = !edit.mirror)) },
                            selected = edit.mirror, enabled = !saving, caption = "Отразить")
                        MediaControlIcon("tune", "Яркость, контраст и цвет", {
                            adjustments = !adjustments
                            if (adjustments) { aiTools = false; document = false }
                        }, selected = adjustments, enabled = !saving, caption = "Коррекция")
                        MediaControlIcon("compare", "Показать оригинал", { compare = !compare }, selected = compare,
                            enabled = edit.changed && !saving, caption = "До / После")
                        MediaControlIcon("undo", "Отменить последнюю правку", {
                            undo.lastOrNull()?.let {
                                redo = ArrayList((redo + committed).takeLast(24))
                                undo = ArrayList(undo.dropLast(1))
                                previewEdit(it)
                                committed = it
                            }
                        }, enabled = undo.isNotEmpty() && !saving, caption = "Отменить")
                        MediaControlIcon("redo", "Повторить правку", {
                            redo.lastOrNull()?.let {
                                undo = ArrayList((undo + committed).takeLast(24))
                                redo = ArrayList(redo.dropLast(1))
                                previewEdit(it)
                                committed = it
                            }
                        }, enabled = redo.isNotEmpty() && !saving, caption = "Повторить")
                    }
                    if (crop && !adjustments && !aiTools && !document) {
                        val proportions = listOf("Свободно" to null, "1:1" to 1f, "4:3" to 4f / 3f, "4:5" to .8f,
                            "3:4" to .75f, "9:16" to 9f / 16f, "16:9" to 16f / 9f)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for ((label, ratio) in proportions) CompactChip(label, dense = true) {
                                if (!saving) {
                                    val base = documentBase ?: preview
                                    val reset = edit.copy(left = 0f, top = 0f, right = 1f, bottom = 1f)
                                    applyEdit(if (ratio == null) reset else reset.cropToRatio(ratio, base.width, base.height))
                                }
                            }
                        }
                    }
                    AnimatedVisibility(aiTools) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 188.dp).verticalScroll(rememberScrollState())) {
                            if (onAi != null) PostAction("star", "Редактировать с ИИ") { if (!saving) onAi(edit) }
                            if (onErase != null) PostAction("erase", "Удалить объект с ИИ") { if (!saving) onErase(edit) }
                            PostAction("article", "Улучшить читаемость офлайн") {
                                if (!saving) {
                                    document = true
                                    documentPreview = true
                                    aiTools = false
                                    applyEdit(edit.copy(documentStyle = DocumentStyle.Grayscale))
                                }
                            }
                        }
                    }
                    AnimatedVisibility(adjustments) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 188.dp).verticalScroll(rememberScrollState())) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (filter in PhotoFilter.entries) CompactChip(filter.label, edit.filter == filter) {
                                    if (!saving) applyEdit(edit.copy(filter = filter))
                                }
                                CompactChip("Негатив", edit.inverted) { if (!saving) applyEdit(edit.copy(inverted = !edit.inverted)) }
                            }
                            Adjustment("Яркость", edit.brightness, -.4f.. .4f, !saving, ::finishEdit) { previewEdit(edit.copy(brightness = it)) }
                            Adjustment("Экспозиция", edit.exposure, -1f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(exposure = it)) }
                            Adjustment("Контраст", edit.contrast, .55f..1.55f, !saving, ::finishEdit) { previewEdit(edit.copy(contrast = it)) }
                            Adjustment("Тени", edit.shadows, -1f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(shadows = it)) }
                            Adjustment("Светлые тона", edit.highlights, -1f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(highlights = it)) }
                            Adjustment("Резкость", edit.sharpness, 0f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(sharpness = it)) }
                            Adjustment("Насыщенность", edit.saturation, 0f..1.6f, !saving, ::finishEdit) { previewEdit(edit.copy(saturation = it)) }
                            Adjustment("Температура", edit.warmth, -1f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(warmth = it)) }
                            Adjustment("Оттенок", edit.tint, -1f..1f, !saving, ::finishEdit) { previewEdit(edit.copy(tint = it)) }
                            Adjustment("Выцветание", edit.fade, 0f..0.7f, !saving, ::finishEdit) { previewEdit(edit.copy(fade = it)) }
                        }
                    }
                    if (adjustments) TextButton(onClick = { applyEdit(ImageEdit()) },
                        enabled = !saving && edit.changed) { Text("Сбросить правки") }
                }
            } else if (source?.isFailure == true) Text("Не удалось открыть изображение")
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            if (scan && preview != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OcrMode.entries.forEachIndexed { index, mode ->
                        CompactChip(mode.label, index == modeIndex) {
                            if (!saving && modeIndex != index) {
                                if (OcrMode.entries[modeIndex] == OcrMode.Document) documentScan = edit else automaticScan = edit
                                modeIndex = index
                                documentPreview = false
                                previewEdit(if (mode == OcrMode.Document) documentScan else automaticScan)
                                finishEdit()
                            }
                        }
                    }
                    if (onOpenSaved != null) TextButton(onClick = onOpenSaved, enabled = !saving) { Text("Сохранённый текст") }
                }
            }
            Button(enabled = !saving && preview != null && (scan || edit.changed), onClick = {
                if (scan && onRecognize != null) onRecognize(edit, OcrMode.entries[modeIndex]) else onApply(edit)
            },
                colors = ButtonDefaults.buttonColors(containerColor = HubPalette.Accent, contentColor = HubPalette.Surface),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(when {
                    saving && scan -> "Распознаётся…"
                    saving -> "Сохраняется…"
                    scan -> "Распознать текст"
                    else -> "Сохранить изменения"
                })
            }
        }
    }
}

@Composable private fun Adjustment(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    enabled: Boolean, onChangeFinished: () -> Unit, onChange: (Float) -> Unit) {
    val neutral = if (label in setOf("Контраст", "Насыщенность")) 1f else 0f
    val amount = ((value - neutral) * 100).roundToInt()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(.9f), fontSize = 13.sp, color = HubPalette.Ink)
        MediaSlider(value, onChange, range, enabled, onChangeFinished,
            Modifier.weight(1.5f).semantics { contentDescription = label }, neutral)
        Text(if (amount > 0) "+$amount" else amount.toString(), Modifier.widthIn(min = 34.dp),
            fontSize = 12.sp, color = HubPalette.Muted)
    }
}

@Composable internal fun ReadingTextEditor(
    initial: String,
    saving: Boolean,
    canReset: Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var value by rememberSaveable(initial) { mutableStateOf(initial) }
    RecoverySheet(onDismiss = onDismiss, busy = saving, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding().navigationBarsPadding()) {
            RecoverySheetHeader("Текст поста", "Закрыть редактирование текста", onDismiss, saving)
            Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                OutlinedTextField(value, { value = it.take(100_000) }, Modifier.fillMaxWidth(),
                    label = { Text("Текст") }, minLines = 3, maxLines = 10, enabled = !saving)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(value) }, enabled = !saving && value.isNotBlank()) { Text("Сохранить") }
                if (canReset) TextButton(onClick = { onSave(null) }, enabled = !saving) { Text("Вернуть оригинал") }
                if (initial.isNotBlank()) TextButton(onClick = onDelete, enabled = !saving) { Text("Удалить весь текст", color = HubPalette.Danger) }
            }
        }
    }
}

@Composable internal fun OcrResultSheet(
    original: String,
    saved: String,
    saving: Boolean,
    onClose: () -> Unit,
    onSave: (String?) -> Unit,
    fresh: Boolean = false,
    sourceImage: File? = null,
    grid: List<List<String>>? = null,
    versions: List<JSONObject> = emptyList(),
    stale: Boolean = false,
    onActivateVersion: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val displayed = saved.ifBlank { original }
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(displayed) { mutableStateOf(displayed) }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var beforeCheck by rememberSaveable { mutableStateOf<String?>(null) }
    var showOriginal by rememberSaveable(displayed, original) { mutableStateOf(false) }
    val document = remember(displayed) { structureAiDocument(displayed) }
    val documentFields = document.fields.takeIf { it.size >= 2 }.orEmpty()
    val sourceGrid = grid.takeIf { saved.isBlank() || saved == original }
    val structured = documentFields.isNotEmpty() || sourceGrid != null || document.table != null
    var showDocument by rememberSaveable(displayed, original, sourceGrid) { mutableStateOf(structured) }
    var compareWithPhoto by rememberSaveable { mutableStateOf(false) }
    var reviewRevision by rememberSaveable { mutableStateOf<String?>(null) }
    val review = versions.drop(1).firstOrNull { it.ocrRevision() == reviewRevision }
    val current = if (editing) draft else if (showOriginal) original else displayed
    val uncertainUnits = remember(current) { ambiguousOcrUnits(current) }
    val locked = saving || checking
    fun checkText() {
        val input = current
        if (input.isBlank() || locked) return
        checking = true
        scope.launch {
            try {
                val revised = withContext(Dispatchers.IO) {
                    OcrProofreader.load(context).revise(input, ProofreadingOptions(letterCase = true))
                }
                if (revised != input) {
                    beforeCheck = input
                    draft = revised
                    editing = true
                    feedback = "Правки добавлены в черновик"
                } else feedback = "Автопроверка не нашла правок"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                feedback = "Автопроверка недоступна"
            } finally {
                checking = false
            }
        }
    }
    LaunchedEffect(saved, saving) {
        if (editing && !saving && saved.isNotBlank() && saved == draft.trim()) {
            editing = false
            beforeCheck = null
            feedback = null
        }
    }
    RecoverySheet(onDismiss = onClose, busy = locked) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            RecoverySheetHeader(if (editing) "Редактировать текст" else "Распознанный текст",
                "Закрыть распознанный текст", onClose, locked)
            if (stale) Text("Активная версия изменилась. Можно скопировать этот черновик и открыть актуальную версию заново.",
                color = HubPalette.Danger, fontSize = 13.sp)
            val hasTextVersions = !editing && saved.isNotBlank() && original.isNotBlank() && saved != original
            if (sourceImage != null || hasTextVersions || structured) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (sourceImage != null) CompactChip("Сверить с фото", selected = compareWithPhoto, icon = "image", dense = true) {
                    compareWithPhoto = !compareWithPhoto
                }
                if (!editing && structured) {
                    CompactChip(if (documentFields.isNotEmpty()) "Документ" else "Таблица", selected = showDocument) { showDocument = true; showOriginal = false }
                    CompactChip("Текст", selected = !showDocument && !showOriginal) { showDocument = false; showOriginal = false }
                }
                if (hasTextVersions) {
                    if (!structured) CompactChip("Сохранённый текст", selected = !showOriginal) { showOriginal = false }
                    CompactChip("Исходный OCR", selected = showOriginal) { showDocument = false; showOriginal = true }
                }
            }
            if (!editing && versions.size > 1) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }, enabled = !locked) { Text("Версии OCR · ${versions.size}") }
                    HubMenu(open, { open = false }) {
                        versions.drop(1).asReversed().forEachIndexed { index, version ->
                            DropdownMenuItem(text = {
                                Column {
                                    val label = if (version.text("editedText").isNotBlank()) "Выверенный текст" else "Исходный OCR"
                                    Text("$label · ${index + 1}")
                                    Text(version.text("editedText").ifBlank { version.text("text") }, maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = HubPalette.Muted)
                                }
                            }, onClick = { open = false; reviewRevision = version.ocrRevision() })
                        }
                    }
                }
            }
            if (compareWithPhoto && sourceImage != null) {
                val request = remember(context, sourceImage) { localPictureRequest(context, sourceImage, 1600) }
                val zoom = rememberZoomableImageState(rememberZoomableState(ZoomSpec(maxZoomFactor = 5f)))
                ZoomableAsyncImage(request, "Фото для проверки распознавания",
                    Modifier.fillMaxWidth().heightIn(max = 176.dp).aspectRatio(1.7f)
                        .clip(RoundedCornerShape(12.dp)).background(HubPalette.Soft),
                    state = zoom)
            }
            if (editing) {
                OutlinedTextField(draft, { draft = it.take(100_000) },
                    Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 100.dp, max = 420.dp),
                    enabled = !locked, label = { Text("Текст") }, textStyle = MaterialTheme.typography.bodyLarge)
            } else {
                Column(Modifier.weight(1f, fill = false).heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        if (showDocument && structured) Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AiDocumentFields(document, documentFields)
                            (sourceGrid?.let(::ocrGridMarkdown) ?: document.table)?.let { table ->
                                Text("Распознанный фрагмент таблицы", style = HubType.Metadata, color = HubPalette.Muted)
                                AiResultDocument(table)
                            }
                        } else Text(current, fontSize = 16.sp, lineHeight = 24.sp, color = HubPalette.Ink)
                    }
                }
            }
            if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (uncertainUnits.isNotEmpty()) Surface(shape = RoundedCornerShape(10.dp), color = HubPalette.Soft) {
                Text("Сверьте с фото числа и единицы: ${uncertainUnits.joinToString(", ")}",
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 12.sp, color = HubPalette.Ink)
            }
            feedback?.let { Text(it, color = HubPalette.Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp)) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                HubIcon("star", "Автопроверка", ::checkText, enabled = !locked && current.isNotBlank())
                HubIcon("copy", "Копировать", {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("Распознанный текст", current))
                    feedback = "Текст скопирован"
                }, enabled = !locked && current.isNotBlank())
                HubIcon("share", "Поделиться", {
                    runCatching {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, current), "Поделиться заметкой"))
                    }.onFailure { feedback = "Не удалось открыть отправку заметки" }
                }, enabled = !locked && current.isNotBlank())
                if (editing) {
                    HubIcon("undo", "Отменить автоправку", {
                        beforeCheck?.let { draft = it }
                        beforeCheck = null
                        feedback = null
                    }, enabled = !locked && beforeCheck != null)
                } else {
                    HubIcon("edit", "Изменить", { draft = current; editing = true }, enabled = !locked)
                }
                HubIcon("download", "Сохранить", { onSave(current.trim()) },
                    enabled = !locked && !stale && current.isNotBlank() && (!showOriginal || editing))
                if (saved.isNotBlank() && !fresh && !stale) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        HubIcon("more", "Другие действия с текстом", { menu = true }, enabled = !locked)
                        HubMenu(menu, { menu = false }, containerColor = HubPalette.Surface) {
                            DropdownMenuItem(text = { Text("Сбросить правки") }, onClick = { menu = false; onSave(null) })
                        }
                    }
                }
            }
        }
    }
    if (review != null) AlertDialog(onDismissRequest = { reviewRevision = null }, title = { Text("Версия распознавания") },
        text = { SelectionContainer { Text(review.text("editedText").ifBlank { review.text("text") },
            Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(onClick = {
            reviewRevision = null
            onActivateVersion(review.ocrRevision())
        }, enabled = !locked) { Text("Сделать активной") } },
        dismissButton = { TextButton(onClick = { reviewRevision = null }) { Text("Закрыть") } })
}

/** Preserved source attribution for combined-carousels; navigation requires an explicit tap. */
@Composable
internal fun CarouselPhotoOriginLabel(asset: JSONObject, modifier: Modifier = Modifier) {
    val origin = carouselPhotoOrigin(asset) ?: return
    val context = LocalContext.current
    var unavailable by remember(origin) { mutableStateOf(false) }
    val uri = runCatching { java.net.URI(origin.url) }.getOrNull()
    val address = origin.url.takeIf { uri != null && uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null }
    val title = origin.title.ifBlank { uri?.host.orEmpty().ifBlank { "Локальный материал" } }
    Column(modifier) {
        if (address != null) TextButton(onClick = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address))) }
                .onFailure { unavailable = true }
        }, modifier = Modifier.testTag("carousel-photo-origin-${asset.text("id")}"), contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text("Источник · $title", fontSize = 12.sp, color = HubPalette.Muted,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        } else Text("Источник · $title", Modifier.padding(4.dp).testTag("carousel-photo-origin-${asset.text("id")}"),
            fontSize = 12.sp, color = HubPalette.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (unavailable) Text("Не удалось открыть источник", fontSize = 12.sp, color = HubPalette.Muted)
    }
}
