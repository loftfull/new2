package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MaterialAiChat(
    entry: LibraryEntry,
    attachmentId: String?,
    action: MaterialAiAction?,
    store: LibraryStore,
    session: RecoveryAiChatSession,
    entries: List<LibraryEntry>,
    onBack: () -> Unit,
) {
    val context by produceState<MaterialAiContext?>(null, entry, attachmentId, store) {
        value = null
        value = withContext(Dispatchers.IO) { resolveMaterialAiContext(entry, store, attachmentId, audio = { MaterialAudio.Unknown }) }
    }
    val current = context
    val token = current?.let { materialConversationKey(store.projectId, entry.id, it) }
    var prepared by remember(token, action) { mutableStateOf(false) }
    var error by remember(token, action) { mutableStateOf<String?>(null) }
    LaunchedEffect(token, session.pending, action) {
        if (token == null) return@LaunchedEffect
        if (prepared || current == null || session.pending != null && !session.isConversationScope(token)) return@LaunchedEffect
        session.selectConversationScope(token, carryDraft = false)
        val wantsPhoto = action == MaterialAiAction.Description || current.source == null
        if (session.pending == null) {
            session.attachment = if (wantsPhoto && current.photo != null) {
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
        action?.prompt?.let {
            if (session.pending == null && session.attachment != null && current.options.any { it.action == action }) {
                session.draft = androidx.compose.ui.text.input.TextFieldValue(it)
            }
        }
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
    val suggestions = if (photo) listOf(MaterialAiAction.Description) else current.suggestions.filter {
        it != MaterialAiAction.Description
    }
    RecoveryAiChat(session = session, entries = entries, onBack = onBack, scopeLabel = current.title,
        contextualSuggestions = suggestions, materialContext = true,
        materialSourceKind = if (photo) "Изображение" else current.sourceKind,
        verifyMaterialSource = { verifyMaterialAiSource(store, entry.id, attachmentId, token, photo && current.photo != null) })
}
