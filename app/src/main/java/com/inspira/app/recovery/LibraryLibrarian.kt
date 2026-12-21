package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TopicProposal(val topic: String, val confidence: Int)
internal data class LibrarianBatchProposal(val id: String, val topic: String, val expectedPayload: String)
internal data class LibrarianBatchReceipt(val appliedPayloads: Map<String, String>)
internal val LibraryEntry.canApplyLibrarianSuggestion: Boolean get() =
    !collectionOnly && !savedInNotes && topic == "Без темы" && !json.optBoolean("recoveryTopicEdited")

internal fun LibraryEntry.librarianProposal(availableTopics: Set<String> = emptySet()): TopicProposal? {
    if (collectionOnly || topic != "Без темы") return null
    if (source == "Instagram") {
        return InstagramTopicEvidence.match(listOf(description, sharedCaption), activeSearchScans().take(4), availableTopics,
            boundTopicSpeech())
            ?.let { TopicProposal(it.topic, it.score) }
    }
    val result = organizeLink(url, readerTitle, description, sourceTags = tags,
        articleText = readerBody.ifBlank { activeSearchScans().firstOrNull().orEmpty() }, sharedCaption = sharedCaption)
    return result.topic?.takeIf { result.confidence >= 6 }?.let { TopicProposal(it, result.confidence) }
}

@Composable
internal fun LibraryLibrarian(entries: List<LibraryEntry>, store: LibraryStore, onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var limit by rememberSaveable { mutableIntStateOf(40) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenTopic by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmBatch by remember { mutableStateOf<List<LibrarianBatchProposal>?>(null) }
    var excludedBatchIds by remember { mutableStateOf(setOf<String>()) }
    var lastBatch by remember { mutableStateOf<LibrarianBatchReceipt?>(null) }
    val unclassified = remember(entries) { entries.filter(LibraryEntry::canApplyLibrarianSuggestion) }
    val page = remember(unclassified, limit) { unclassified.take(limit) }
    val suggestions by produceState<Map<String, TopicProposal?>?>(null, page) {
        value = null
        value = withContext(Dispatchers.Default) {
            val topics = store.instagramTopics()
            page.associate { entry -> ensureActive(); entry.id to entry.librarianProposal(topics) }
        }
    }
    val group = remember(page, suggestions) {
        page.mapNotNull { entry -> suggestions?.get(entry.id)?.let {
            LibrarianBatchProposal(entry.id, it.topic, entry.json.toString())
        } }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("library-librarian")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HubIcon("back", "К AI-центру", onBack)
            RecoverySheetTitle("AI-библиотекарь", Modifier.weight(1f))
        }
        Text("Без темы · ${materialCount(unclassified.size)}", Modifier.padding(bottom = 6.dp), color = HubPalette.Muted)
        Text("Предложения на устройстве. Выберите тему и подтвердите сохранение.",
            Modifier.padding(bottom = 8.dp), color = HubPalette.Muted, fontSize = 13.sp)
        feedback?.let { Text(it, Modifier.padding(bottom = 6.dp), color = HubPalette.Accent, fontSize = 13.sp) }
        if (group.isNotEmpty()) HubPrimaryButton("Применить предложения · ${group.size}",
            onClick = { excludedBatchIds = emptySet(); confirmBatch = group }, enabled = !busy, modifier = Modifier.testTag("librarian-apply-batch"))
        lastBatch?.let { receipt ->
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val count = withContext(Dispatchers.IO) { store.undoLibrarianBatch(receipt) }
                        lastBatch = null
                        feedback = "Отменено · ${materialCount(count)}"
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { feedback = "Не удалось отменить изменения" }
                    finally { busy = false }
                }
            }) { Text("Отменить последнее применение") }
        }
        if (suggestions == null && page.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (unclassified.isEmpty()) Text("Все материалы распределены по темам", Modifier.padding(vertical = 16.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(page, key = LibraryEntry::id) { entry ->
                val proposal = suggestions?.get(entry.id)
                Surface(shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.readerTitle, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (proposal != null) Text(proposal.topic, color = HubPalette.Accent, fontSize = 13.sp)
                        }
                        HubIcon("next", "Открыть ${entry.readerTitle}", { onOpen(entry.id) })
                        HubIcon("edit", "Выбрать тему для ${entry.readerTitle}", {
                            selected = entry.id
                            chosenTopic = proposal?.topic.orEmpty()
                        }, enabled = !busy)
                    }
                }
            }
            if (page.size < unclassified.size) item {
                TextButton(onClick = { limit += 40 }, enabled = !busy) { Text("Показать ещё") }
            }
        }
    }
    confirmBatch?.let { pending ->
        val selectedProposals = pending.filterNot { it.id in excludedBatchIds }
        AlertDialog(onDismissRequest = { confirmBatch = null }, title = { Text("Применить темы?") },
            text = {
                Column(Modifier.heightIn(max = 240.dp)) {
                    Text("Выбрано ${selectedProposals.size} из ${pending.size}", style = HubType.Metadata, color = HubPalette.Muted)
                    LazyColumn {
                        items(pending, key = LibrarianBatchProposal::id) { proposal ->
                            val title = unclassified.firstOrNull { it.id == proposal.id }?.readerTitle.orEmpty()
                            CollectionCheck("$title · ${proposal.topic}", proposal.id !in excludedBatchIds, true) { included ->
                                excludedBatchIds = if (included) excludedBatchIds - proposal.id else excludedBatchIds + proposal.id
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                confirmBatch = null
                busy = true
                scope.launch {
                    try {
                        val receipt = withContext(Dispatchers.IO) { store.applyLibrarianBatch(selectedProposals) }
                        val count = receipt.appliedPayloads.size
                        if (count > 0) lastBatch = receipt
                        feedback = if (count == selectedProposals.size) "Темы назначены · ${materialCount(count)}"
                            else "Темы назначены · ${materialCount(count)}. Пропущено ${selectedProposals.size - count} изменённых материалов."
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { feedback = "Не удалось применить предложения" }
                    finally { busy = false }
                }
            }, enabled = selectedProposals.isNotEmpty()) { Text("Применить") } },
            dismissButton = { TextButton(onClick = { confirmBatch = null }) { Text("Отмена") } })
    }
    val entry = unclassified.find { it.id == selected }
    if (selected != null && entry != null) RecoverySheet(onDismiss = { selected = null }, busy = busy) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
            RecoverySheetHeader("Подтвердить тему", "Закрыть выбор темы", { selected = null }, busy)
            Text(entry.readerTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            OutlinedTextField(chosenTopic, { chosenTopic = it.take(100) }, Modifier.fillMaxWidth(),
                enabled = !busy, singleLine = true, label = { Text("Тема") })
            Button(enabled = !busy && chosenTopic.isNotBlank() && chosenTopic.trim() != "Без темы", onClick = {
                val target = chosenTopic.trim()
                busy = true
                scope.launch {
                    try {
                        val applied = withContext(Dispatchers.IO) { store.applyLibrarianTopic(entry.id, target) }
                        feedback = if (applied) "Тема сохранена · $target" else "Материал уже изменён"
                        selected = null
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { feedback = "Не удалось сохранить тему"; selected = null }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Сохранить тему") }
        }
    }
}
