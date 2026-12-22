package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val AiMaterialChatTextKind = "Текст контекстного диалога"
internal const val AiMaterialChatPhotoKind = "Изображение контекстного диалога"

@Composable
internal fun MaterialAiChat(
    entry: LibraryEntry,
    attachmentId: String?,
    action: MaterialAiAction?,
    store: LibraryStore,
    session: RecoveryAiChatSession,
    entries: List<LibraryEntry>,
    onOpenNote: ((String) -> Unit)? = null,
    onOpenVideoMark: ((String, String, Long) -> Unit)? = null,
    initialQuestion: String = "",
    onQuestionConsumed: () -> Unit = {},
    onBack: () -> Unit,
) {
    val jobs by store.aiJobs.records.collectAsState()
    val latestVideoJob = jobs.firstOrNull { it.input.kind == AiJobKind.VideoLocal && entry.id in it.input.materialIds && !it.state.active }?.updatedAt
    val context by produceState<MaterialAiContext?>(null, entry, attachmentId, store, latestVideoJob) {
        value = null
        value = withContext(Dispatchers.IO) { resolveMaterialAiContext(entry, store, attachmentId, audio = { MaterialAudio.Unknown }) }
    }
    val current = context
    val token = current?.let { materialConversationKey(store.projectId, entry.id, it) }
    var prepared by remember(token, action) { mutableStateOf(false) }
    var originalAttachment by remember(token, action) { mutableStateOf<RecoveryChatAttachment?>(null) }
    var error by remember(token, action) { mutableStateOf<String?>(null) }
    LaunchedEffect(token, session.pending, action) {
        if (token == null || prepared || session.pending != null && !session.isConversationScope(token)) return@LaunchedEffect
        session.selectConversationScope(token, carryDraft = false)
        val wantsPhoto = action == MaterialAiAction.Description || current.source == null
        if (session.pending == null) {
            session.attachment = if (action == MaterialAiAction.Scenes) {
                try {
                    withContext(Dispatchers.IO) {
                        videoStoryboard(requireNotNull(current.thumbnailVideo), current.mediaRevision,
                            current.source?.excerpt()?.takeIf { current.videoAnalysisSource != null ||
                                current.sourceKind == "Транскрипция видео" })
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) {
                    error = "Не удалось извлечь кадры. Проверьте исходный файл видео."
                    null
                }
            } else if (wantsPhoto && current.photo != null) {
                try {
                    withContext(Dispatchers.IO) {
                        val file = current.photo
                        check(!current.photoSha256.isNullOrBlank() && hash(file) == current.photoSha256) {
                            "Изображение изменилось или повреждено."
                        }
                        RecoveryChatAttachment.Photo(current.title, aiCenterVisionJpeg(file))
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    error = "Не удалось открыть выбранное изображение."
                    null
                }
            } else current.source?.let(RecoveryChatAttachment::Source)
        }
        if (initialQuestion.isNotBlank() && session.pending == null) {
            val previous = session.draft.text
            val text = if (previous.isBlank() || previous == initialQuestion) initialQuestion
                else recoveryAiPrefix(previous + "\n" + initialQuestion, AiQuestionLimit)
            session.draft = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
            onQuestionConsumed()
        }
        originalAttachment = session.attachment
        prepared = true
    }
    if (!prepared || current == null || token == null || error != null || !session.isConversationScope(token)) {
        Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding)) {
            HubPageHeader("Спросить AI", back = onBack, backLabel = "К материалу")
            Text(error ?: if (session.pending != null && (token == null || !session.isConversationScope(token))) "Дождитесь ответа в другом диалоге."
                else "Открываем материал…", modifier = Modifier.padding(vertical = 8.dp), color = HubPalette.Muted)
        }
        return
    }
    val photo = session.attachment is RecoveryChatAttachment.Photo
    val suggestions = current.suggestions.filter { photo || it != MaterialAiAction.Description }
    key(token, action) {
    RecoveryAiChat(session = session, entries = entries, onBack = onBack, scopeLabel = current.title,
        contextualSuggestions = suggestions, materialContext = true,
        materialSourceKind = if (session.attachment !== originalAttachment) "Приложенный источник" else if (action == MaterialAiAction.Scenes) "Кадры видео" else if (photo) "Изображение" else current.sourceKind,
        initialAction = action?.takeIf { it.prompt != null && current.options.any { option -> option.action == it } },
        materialThumbnail = current.thumbnail.takeIf { session.attachment === originalAttachment },
        materialVideo = current.thumbnailVideo.takeIf { session.attachment === originalAttachment },
        resultStore = store, onOpenResultNote = onOpenNote, onOpenVideoMark = onOpenVideoMark,
        referencesFor = { attached ->
            if (attached == null || attached !== originalAttachment) emptyList() else {
                val text = (attached as? RecoveryChatAttachment.Source)?.context?.excerpt().orEmpty()
                val savedPage = current.savedPdfPage?.let { page ->
                    current.attachmentId?.let(entry::aiPdfAttachment)?.let { entry.savedPdfPage(it, page) }
                }
                val videoAnalysis = current.videoAnalysisSource
                if (attached is RecoveryChatAttachment.Photo && attached.frameTimes.isNotEmpty()) {
                    val stills = materialChatReference(entry, current.attachmentId, attached, "")
                        .copy(videoMarks = attached.frameTimes.map { AiVideoMark(it, true) })
                    val sent = attached.evidence?.excerpt().orEmpty()
                    val confirmed = videoAnalysis?.takeIf { it.excerpt.trim() == sent }?.let { source ->
                        source.copy(videoMarks = source.videoMarks.filter { "[${playbackTime(it.timeMs)}]" in sent })
                    }
                    listOfNotNull(stills, confirmed ?: current.source?.takeIf { current.sourceKind == "Транскрипция видео" }
                        ?.let { materialChatReference(entry, current.attachmentId, RecoveryChatAttachment.Source(it), sent) })
                } else if (videoAnalysis != null && attached is RecoveryChatAttachment.Source) listOf(videoAnalysis)
                else if (savedPage != null && attached is RecoveryChatAttachment.Source) {
                    listOf(aiCenterSource(entry, AiPdfPageKind, savedPage.text, savedPage.asset, excerptStart = 0)
                        .copy(documentPage = savedPage.number))
                } else listOf(materialChatReference(entry, current.attachmentId, attached, text))
            }
        }, verifyMaterialSource = { verifyMaterialAiSource(store, entry.id, attachmentId, token, photo && current.photo != null,
            video = action == MaterialAiAction.Scenes && photo) })
    }
}

private fun materialChatReference(entry: LibraryEntry, attachmentId: String?, attached: RecoveryChatAttachment, text: String): AiCenterSource {
    val asset = entry.visualAttachments.firstOrNull { it.text("id") == attachmentId }
    val marks = if (asset?.text("mimeType")?.startsWith("video/") == true) {
        entry.availableVideoTranscript(asset.text("id"))?.cues.orEmpty().mapNotNull { cue ->
            cue.startMs?.takeIf { "[${playbackTime(it)}]" in text }?.let { AiVideoMark(it, false) }
        }.take(AiVideoMarkLimit)
    } else emptyList()
    return aiCenterSource(entry, if (attached is RecoveryChatAttachment.Photo) AiMaterialChatPhotoKind else AiMaterialChatTextKind,
        text, asset).copy(inputHash = aiCenterHash(text), videoMarks = marks)
}
