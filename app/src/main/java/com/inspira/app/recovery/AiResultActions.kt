package com.inspira.app.recovery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

internal fun copyAiResult(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Результат AI", text))
}

internal fun shareAiResult(context: Context, text: String): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(intent, "Поделиться результатом"))
}.isSuccess

internal fun openAiResultLink(context: Context, url: String): Boolean {
    val safe = aiResultLink(url) ?: return false
    return runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe))) }.isSuccess
}

@Composable
internal fun AiResultDetails(engine: String?) {
    if (engine == null) return
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
        Text(if (expanded) "Скрыть сведения" else "Сведения о результате", style = HubType.Metadata)
    }
    if (expanded) Text(engine, style = HubType.Metadata, color = HubPalette.Muted)
}

internal fun LibraryStore.saveContextualAiTurn(turn: RecoveryAiTurn): String = synchronized(this) {
    val references = turn.references
    require(references.isNotEmpty() && references.all { reference ->
        val entry = find(reference.id)
        entry != null && when (reference.kind) {
            AiMaterialChatTextKind -> aiCenterHash(
                resolveMaterialAiContext(entry, this, reference.attachmentId.ifBlank { null }, useVideoAnalysis = false,
                    audio = { MaterialAudio.Unknown })
                    .source?.excerpt().orEmpty(),
            ) == reference.inputHash
            AiVideoAnalysisTextKind -> verifiedPreparedVideoExcerpt(entry, reference.reference()) != null
            AiMaterialChatPhotoKind -> referencedAiAsset(entry, reference.attachmentId, reference.sha256)?.let { asset ->
                localFile(asset)?.let { runCatching { hash(it) }.getOrNull() == reference.sha256 }
            } == true
            else -> currentAiReferenceExcerpt(reference.reference(), entry) != null
        }
    }) { "Источник результата недоступен" }
    val result = AiCenterResult(AiCenterTask.Note, turn.answer, references, turn.requestedModel ?: "AI-диалог")
    entries.value.firstOrNull { it.json.text("recoveryAiChatTurn") == turn.id }?.id
        ?: saveAiCenterResult(result, turn.answer, chatTurnId = turn.id)
}

internal fun LibraryStore.linkAiAnswerToNote(resultId: String, noteId: String) = synchronized(this) {
    check(isSavedAiAnswer(resultId) && resultId != noteId) { "Результат недоступен" }
    check(find(noteId)?.authoredNote == true) { "Заметка недоступна" }
    addImportNote(resultId, noteId)
}

internal fun LibraryStore.linkAiAnswerToCollection(resultId: String, collectionId: String) = synchronized(this) {
    check(isSavedAiAnswer(resultId)) { "Результат недоступен" }
    check(collections.value.any { it.id == collectionId && it.settings.rule == null }) { "Коллекция недоступна" }
    addImportCollections(resultId, setOf(collectionId))
}

private fun LibraryStore.isSavedAiAnswer(id: String) = find(id)?.json?.text("recoveryAiChatTurn")?.isNotBlank() == true
