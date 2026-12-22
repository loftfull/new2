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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TopicProposal(val topic: String, val confidence: Int, val evidence: String = "", val section: String? = null)
internal data class LibrarianAssessment(
    val proposal: TopicProposal?, val summary: String, val reason: String?,
    val suggestedTitle: String, val destination: CaptureDestination?, val suggestedTags: List<String>,
    val relatedIds: List<String>,
)
internal data class LibrarianBatchProposal(val id: String, val topic: String, val expectedPayload: String, val section: String? = null)
internal data class LibrarianBatchReceipt(val appliedPayloads: Map<String, String>)
internal val LibraryEntry.canApplyLibrarianSuggestion: Boolean get() =
    !collectionOnly && !savedInNotes && topic == "Без темы" && !json.optBoolean("recoveryTopicEdited")

internal fun LibraryEntry.librarianProposal(availableTopics: Set<String> = emptySet()): TopicProposal? {
    if (collectionOnly || savedInNotes || topic != "Без темы") return null
    val scans = activeSearchScans().take(6) + researchPdfPages().take(6).map { it.text }.toList()
    if (scans.any(::railTicketFields)) {
        val travel = availableTopics.singleOrNull {
            it.equals("Путешествия", ignoreCase = true) || it.equals("Путешествия и отдых", ignoreCase = true)
        }
        if (travel != null) return TopicProposal(travel, 8)
    }
    if (source == "Instagram") {
        return InstagramTopicEvidence.match(listOf(description, sharedCaption, manualTags.filter(::isImportSemanticTag).joinToString(" ")), scans + librarianFrames(), availableTopics,
            librarianSpeech())
            ?.let { TopicProposal(it.topic, it.score) }
    }
    val content = (scans + librarianFrames() + librarianSpeech()).map { it.take(480) }.plus(readerBody).joinToString("\n")
    val result = organizeLink(url, readerTitle, description, sourceTags = manualTags.filter(::isImportSemanticTag),
        articleText = content, sharedCaption = sharedCaption)
    return result.topic?.takeIf { result.confidence >= 6 }?.let { TopicProposal(it, result.confidence) }
}

internal fun updateLibrarianExample(record: org.json.JSONObject, topic: String, section: String?) {
    val current = LibraryEntry(record)
    if (topic == "Без темы" || current.collectionOnly || current.savedInNotes) {
        record.remove("recoveryLibrarianExample")
    } else {
        record.put("recoveryLibrarianExample", org.json.JSONObject().put("topic", topic)
            .put("section", section.orEmpty()).put("at", System.currentTimeMillis()))
    }
}

private fun LibraryEntry.librarianFrames(): List<String> = localVideoLines(true)
private fun LibraryEntry.librarianSpeech(): List<String> = localVideoLines(false) +
    content.filter { it.text("mimeType").startsWith("video/") }
        .mapNotNull { availableVideoTranscript(it.text("id"))?.evidenceExcerpt() }.ifEmpty {
            listOfNotNull(availableVideoTranscript(null)?.evidenceExcerpt())
        }

private fun LibraryEntry.localVideoLines(frame: Boolean): List<String> = content.mapNotNull { asset ->
    if (!asset.text("mimeType").startsWith("video/")) return@mapNotNull null
    videoKnowledge(asset)?.fragments?.asSequence()?.filter { it.frame == frame }?.map { it.text }
        ?.distinct()?.joinToString(" ")?.take(4000)?.takeIf(String::isNotBlank)
}

private val librarianWord = Regex("""[\p{L}][\p{L}\p{M}-]{3,}""")
private val librarianFiller = setOf("который", "которые", "можно", "материал", "смотреть", "публикация", "ссылка",
    "instagram", "youtube", "telegram", "полезно", "подробнее", "сегодня", "узнайте")

private fun LibraryEntry.librarianContentTerms(): Set<String> {
    val fields = listOf(title, description, sharedCaption, aiCenterMaterialText(this)) + manualTags.filter(::isImportSemanticTag) +
        activeSearchScans().take(3) + researchPdfPages().take(3).map { it.text }.toList() + searchableVideoText().take(3)
    return fields.asSequence().flatMap { librarianWord.findAll(it.take(1400)) }
        .map { it.value.lowercase(java.util.Locale.ROOT).replace('ё', 'е') }
        .filterNot(librarianFiller::contains).distinct().take(120).toSet()
}

internal data class LibrarianExample(val id: String, val topic: String, val section: String?, val terms: Set<String>)

internal fun librarianExamples(entries: List<LibraryEntry>, topics: Set<String>): List<LibrarianExample> = entries.asSequence()
    .mapNotNull { entry ->
        val example = entry.json.optJSONObject("recoveryLibrarianExample") ?: return@mapNotNull null
        val section = example.text("section").takeIf(String::isNotBlank)
        if (entry.topic !in topics || example.text("topic") != entry.topic || section != entry.topicSection ||
            entry.savedInNotes || entry.collectionOnly || !entry.json.optBoolean("recoveryTopicEdited")) return@mapNotNull null
        entry to example.optLong("at")
    }.sortedByDescending { it.second }.take(200).mapNotNull { (entry, _) ->
        val words = entry.librarianContentTerms()
        if (words.size < 3) null else LibrarianExample(entry.id, entry.topic, entry.topicSection, words)
    }.toList()

private fun LibraryEntry.learnedLibrarianTopic(examples: List<LibrarianExample>): TopicProposal? {
    if (examples.isEmpty() || !canApplyLibrarianSuggestion) return null
    val words = librarianContentTerms()
    if (words.size < 3) return null
    val matches = examples.mapNotNull { example ->
        if (example.id == id) return@mapNotNull null
        val shared = words.count(example.terms::contains)
        val total = words.size + example.terms.size - shared
        val similarity = shared * 100 / total
        if (shared < 3 || similarity < 25) null else example to similarity
    }.sortedByDescending { it.second }
    val (best, similarity) = matches.firstOrNull() ?: return null
    if (matches.any { (other, score) -> other.topic != best.topic && score >= similarity - 8 }) return null
    val section = best.section.takeUnless {
        matches.any { (other, score) -> other.topic == best.topic && other.section != best.section && score >= similarity - 8 }
    }
    return TopicProposal(best.topic, 9 + similarity / 10, "По похожим материалам, распределённым вручную", section)
}

internal fun LibraryEntry.librarianAssessment(availableTopics: Set<String>, sections: Map<String, List<String>>,
    examples: List<LibrarianExample> = emptyList(), catalogTags: List<String> = emptyList(),
    related: RelatedMaterials? = null, collections: List<LibraryCollection> = emptyList(),
): LibrarianAssessment {
    val profile = MaterialIntelligence(this)
    val scans = profile.scans.take(6).map { it.text } + profile.pages.take(6).map { it.text }
    val speech = librarianSpeech()
    val body = readerBody.ifBlank { description }.ifBlank { sharedCaption }
    val pages = profile.pages.take(6).joinToString(" ") { it.text }
    val excerpts = listOf(body to "Текст публикации", profile.scans.take(6).joinToString(" ") { it.text } to "Распознанный текст",
        pages to "Страницы документа", speech.joinToString(" ") to "Транскрипция",
        librarianFrames().joinToString(" ") to "Кадры видео", manualTags.filter(::isImportSemanticTag).joinToString(" ") to "Теги")
    val (text, channel) = scans.firstOrNull(::railTicketFields)?.let { it to "Распознанный текст" }
        ?: excerpts.firstOrNull { it.first.isNotBlank() } ?: ("" to "Заголовок")
    val compact = text.replace(Regex("\\s+"), " ").trim().take(180)
    val learned = learnedLibrarianTopic(examples)
    val inferred = (if (canApplyLibrarianSuggestion) learned ?: librarianProposal(availableTopics) else null)?.let { proposal ->
        availableTopics.singleOrNull { it.equals(proposal.topic, ignoreCase = true) }?.let { proposal.copy(topic = it) }
    }
    val evidence = excerpts.filter { it.first.isNotBlank() }.joinToString(" · ") { it.second }.ifBlank { channel }
    val section = inferred?.let { match ->
        val sourceText = (listOf(readerTitle) + excerpts.map { it.first }).joinToString(" ")
            .lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        val ticket = scans.any(::railTicketFields)
        sections[match.topic].orEmpty().singleOrNull { name ->
            val normalized = name.trim().lowercase(java.util.Locale.ROOT)
            ticket && normalized in setOf("билет", "билеты") || normalized.length >= 4 && Regex("(?<![\\p{L}\\p{N}])${Regex.escape(normalized)}(?![\\p{L}\\p{N}])")
                .containsMatchIn(sourceText)
        }
    }
    val reason = if (inferred != null) null else when {
        needsImport -> "Анализ после загрузки"
        state in setOf("FAILED", "ERROR") && compact.isBlank() -> "Исходник недоступен"
        compact.isBlank() && visualAttachments.isNotEmpty() -> "Требуется распознавание"
        compact.isBlank() -> "Недостаточно данных"
        else -> "Нет уверенного совпадения с темами"
    }
    val learnedSection = learned?.section?.takeIf { it in sections[learned.topic].orEmpty() }
    val source = (listOf(readerTitle) + excerpts.map { it.first.take(1500) }).joinToString("\n")
    val normalized = source.lowercase().replace(Regex("""https?://\S+|[@#][\p{L}\p{N}_.-]+"""), " ")
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
    val existing = manualTags.mapTo(hashSetOf(), ::tagKey)
    val proposedTags = catalogTags.asSequence().filter(::isImportSemanticTag).distinctBy(::tagKey)
        .filter { tagKey(it) !in existing && (" " + it.lowercase() + " ") in " $normalized " }.take(5).toList()
    val destination = if (scans.any(::railTicketFields)) CaptureDestination.Notes else
        suggestCaptureDestination(source, emptyList(), topic = inferred?.topic, collections = collections)?.destination
    val titleSuggestion = materialAiTitle(title.takeUnless { it == sourceName(url) }.orEmpty(),
        content.map { it.text("displayName").ifBlank { it.text("fileName") } }, text, format)
    val proposal = inferred?.copy(evidence = learned?.evidence ?: evidence, section = learnedSection ?: section)
    val links = related?.forEntry(this).orEmpty().map { it.entry.id }
    return LibrarianAssessment(proposal, compact, reason, titleSuggestion, destination, proposedTags, links)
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
    val profileEntries by store.entries.collectAsState()
    val aliases by store.tagAliases.collectAsState()
    val hiddenTags by store.hiddenLegacyTagKeys.collectAsState()
    val collections by store.collections.collectAsState()
    val suggestions by produceState<Map<String, LibrarianAssessment>?>(null, page, profileEntries, aliases, hiddenTags, collections) {
        value = null
        value = withContext(Dispatchers.Default) {
            val topics = store.instagramTopics()
            val sections = profileEntries.asSequence().filter { it.topicSection != null }
                .groupBy(LibraryEntry::topic).mapValues { (_, materials) -> materials.mapNotNull(LibraryEntry::topicSection).distinct() }
            val examples = librarianExamples(profileEntries, topics)
            val tags = aliases.display(profileEntries.flatMap { it.manualTags }.filterNot { tagKey(it) in hiddenTags }.distinctBy(::tagKey))
            val related = RelatedMaterials(profileEntries, aliases, hiddenTags)
            page.associate { entry ->
                ensureActive()
                entry.id to entry.librarianAssessment(topics, sections, examples, tags, related, collections)
            }
        }
    }
    val group = remember(page, suggestions) {
        page.mapNotNull { entry -> suggestions?.get(entry.id)?.proposal?.let {
            LibrarianBatchProposal(entry.id, it.topic, entry.json.toString(), it.section)
        } }
    }
    val groups = remember(page, suggestions) {
        page.sortedWith(compareByDescending<LibraryEntry> { suggestions?.get(it.id)?.proposal?.confidence ?: -1 }
            .thenByDescending(LibraryEntry::savedAt)).groupBy { suggestions?.get(it.id)?.proposal?.topic }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("library-librarian")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HubIcon("back", "К AI-центру", onBack)
            RecoverySheetTitle("AI-библиотекарь", Modifier.weight(1f))
        }
        Text("Без темы · ${materialCount(unclassified.size)}", Modifier.padding(bottom = 6.dp), color = HubPalette.Muted)
        Text("Предложения учитывают темы, которые вы назначили вручную.",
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
            groups.forEach { (topic, materials) ->
                if (suggestions != null) item(key = "librarian-section:$topic") {
                    Text(topic ?: "Без предложения", Modifier.padding(start = 4.dp, top = 6.dp),
                        style = HubType.Section, color = HubPalette.Ink)
                }
                items(materials, key = LibraryEntry::id) { entry ->
                    LibrarianMaterialCard(entry, store, suggestions?.get(entry.id), busy, onOpen = { onOpen(entry.id) }, onEdit = {
                        selected = entry.id
                        chosenTopic = suggestions?.get(entry.id)?.proposal?.topic.orEmpty()
                    })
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
                            CollectionCheck("$title · ${listOfNotNull(proposal.topic, proposal.section).joinToString(" / ")}", proposal.id !in excludedBatchIds, true) { included ->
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
            val proposal = suggestions?.get(entry.id)?.proposal
            var includeSection by rememberSaveable(entry.id) { mutableStateOf(true) }
            val suggestedSection = proposal?.takeIf { chosenTopic.trim() == it.topic }?.section
            suggestedSection?.let { section ->
                HubSelectionRow("Раздел · $section", includeSection, { includeSection = !includeSection }, multiple = true, enabled = !busy)
            }
            OutlinedTextField(chosenTopic, { chosenTopic = it.take(100) }, Modifier.fillMaxWidth(),
                enabled = !busy, singleLine = true, label = { Text("Тема") })
            Button(enabled = !busy && chosenTopic.isNotBlank() && chosenTopic.trim() != "Без темы", onClick = {
                val target = chosenTopic.trim()
                busy = true
                scope.launch {
                    try {
                        val applied = withContext(Dispatchers.IO) {
                            synchronized(store) {
                                val current = store.find(entry.id) ?: return@synchronized false
                                if (!current.canApplyLibrarianSuggestion || current.json.toString() != entry.json.toString()) return@synchronized false
                                val section = suggestedSection.takeIf { includeSection }
                                val manualChange = proposal == null || target != proposal.topic || section != proposal.section
                                store.updateMaterialMetadata(entry.id, null, MaterialOrganizationEdit(target, section),
                                    learnTopicChange = manualChange)
                                true
                            }
                        }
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

@Composable
private fun LibrarianMaterialCard(
    entry: LibraryEntry, store: LibraryStore, assessment: LibrarianAssessment?, busy: Boolean, onOpen: () -> Unit, onEdit: () -> Unit,
) {
    val source = entry.catalogSourceName()
    val preview = remember(entry, store) {
        entry.localCover(store)?.takeIf { it.text("mimeType").startsWith("image/") }?.let(store::localFile)
    }
    val title = entry.readerTitle.ifBlank { source }
    val shape = RoundedCornerShape(HubDimensions.FieldRadius)
    Surface(shape = shape, color = HubPalette.Surface, modifier = Modifier.testTag("librarian-material-${entry.id}")) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (preview != null) LocalPicture(preview, "", Modifier.size(50.dp).padding(end = 5.dp), target = 100)
            else Box(Modifier.size(45.dp), contentAlignment = Alignment.Center) {
                SourceIcon(entry.catalogSourceKey(), Modifier.size(30.dp), originUrl = entry.url, monochrome = false)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = HubType.CardTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (assessment?.summary?.isNotBlank() == true && assessment.summary != title) {
                    Text(assessment.summary, style = HubType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(source, style = HubType.Metadata, color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (assessment != null) {
                    val hints = listOfNotNull(assessment.destination?.label,
                        assessment.suggestedTags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" })
                    if (hints.isNotEmpty()) Text("Предложение · " + hints.joinToString(" · "), style = HubType.Metadata,
                        color = HubPalette.Ink)
                }
                val proposal = assessment?.proposal
                if (proposal != null) {
                    Text(listOfNotNull(proposal.topic, proposal.section).joinToString(" / "), style = HubType.Metadata,
                        color = HubPalette.Accent)
                    Text(proposal.evidence, style = HubType.Metadata, color = HubPalette.Muted)
                } else assessment?.reason?.let { Text(it, style = HubType.Metadata, color = HubPalette.Muted) }
            }
            Column {
                HubIcon("next", "Открыть $title", onOpen)
                HubIcon("edit", "Выбрать тему для $title", onEdit, enabled = !busy)
            }
        }
    }
}
