package com.inspira.app.recovery

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject

internal enum class MaterialMode(val title: String) {
    Original("Оригинал"), Content("Содержание"), Intelligence("Knowledge AI")
}

@Composable
internal fun WorkspaceTabs(mode: MaterialMode, change: (MaterialMode) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
        MaterialMode.entries.forEach { tab ->
            val active = tab == mode
            val tint by animateColorAsState(if (active) HubPalette.Accent else HubPalette.Muted, tween(180))
            Column(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .semantics { selected = active }.clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, role = Role.Tab) { change(tab) }
                .padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(tab.title, style = HubType.Navigation, fontSize = 13.sp, color = tint, softWrap = false)
                Spacer(Modifier.padding(top = 4.dp).size(24.dp, 3.dp)
                    .background(if (active) tint else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
internal fun WorkspaceAnchor(entry: LibraryEntry, store: LibraryStore, assets: List<JSONObject>,
    selected: String?, original: () -> Unit) {
    val position = assets.indexOfFirst { it.text("id") == selected }
    val asset = assets.getOrNull(position) ?: assets.firstOrNull()
    val video = asset?.text("mimeType")?.startsWith("video/") == true
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "К оригиналу", onClick = original)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (asset != null) {
            val file = store.localFile(asset)
            LocalPicture(file.takeUnless { video }, entry.format, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)),
                fit = true, target = 140, videoFile = file.takeIf { video }, preferVideoFrame = video)
        }
        Column(Modifier.weight(1f)) {
            Text(entry.readerTitle.ifBlank { entry.format }, style = HubType.CardTitle, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val slide = if (position >= 0 && assets.size > 1) " · Слайд ${position+1} из ${assets.size}" else ""
            Text(entry.source + slide, style = HubType.Metadata, color = HubPalette.Muted)
        }
    }
}

internal fun workspaceHistory(entry: LibraryEntry, jobs: List<AiJobRecord>) = jobs.asSequence()
    .filter { it.input.materialIds == listOf(entry.id) && !it.result?.text.isNullOrBlank() }
    .filter { job -> job.input.references.isNotEmpty() && (job.input.references + job.result!!.sources.map { it.reference() })
        .all { it.text("materialId") == entry.id && resolveAiCenterReference(it, listOf(entry)) == entry.id } }
    .sortedByDescending { it.updatedAt }.take(10).toList()

@Composable
internal fun WorkspaceHistory(entry: LibraryEntry, store: LibraryStore, open: ((String) -> Unit)?) {
    val records by store.aiJobs.records.collectAsState()
    val entries by store.entries.collectAsState()
    val history by produceState(emptyList<AiJobRecord>(), entry, records) {
        value = withContext(Dispatchers.Default) { workspaceHistory(entry, records) }
    }
    val linked by produceState(emptyList<LibraryEntry>(), entry, entries) {
        value = withContext(Dispatchers.Default) { entries.filter { note -> note.id != entry.id && note.aiCenterReferences().any {
            it.text("materialId") == entry.id && resolveAiCenterReference(it, listOf(entry)) == entry.id
        } } }
    }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (history.isNotEmpty()) Text("Результаты", style = HubType.Section)
        history.forEach { job -> key(job.id) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
                Column(Modifier.fillMaxWidth().animateContentSize(tween(180)).padding(horizontal = 12.dp)) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(job.input.task.label, Modifier.weight(1f))
                        Text(if (expanded) "Свернуть" else "Открыть")
                    }
                    if (expanded) {
                        AiResultDocument(job.result!!.text)
                        val note = job.noteId?.takeIf { id -> entries.any { it.id == id } }
                        if (note != null && open != null) TextButton(onClick = { open(note) }) { Text("Открыть заметку") }
                        else if (note == null) TextButton(enabled = saving == null, onClick = {
                            saving = job.id
                            failure = false
                            scope.launch {
                                try { store.aiJobs.saveResultNote(job.id) }
                                catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { failure = true }
                                finally { saving = null }
                            }
                        }) { Text("Сохранить в заметки") }
                    }
                }
            }
        } }
        if (failure) Text("Не удалось создать заметку", color = HubPalette.Danger)
        if (open != null && linked.isNotEmpty()) {
            Text("Связанные заметки", style = HubType.Section)
            linked.forEach { note -> TextButton(onClick = { open(note.id) }) { Text(note.readerTitle) } }
        }
    }
}

private val metricName = Regex("""(?:выручк[аи]|(?:чистая |валовая |операционная )?прибыль|(?:чистая |валовая )?маржа|рентабельность|себестоимость|денежный поток|EBITDA|ROI|ROE|ROA|CAC|LTV)(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
private val metricValue = Regex("""^\s*[:=—]?\s*([+−-]?\d+(?:[ \u00a0]\d{3})*(?:[,.]\d+)?(?:\s*(?:тыс\.?|млн|млрд))?(?:\s*(?:%|₽|руб\.?|€|USD|EUR|RUB|[$]))?)(?=\s|[.,;)]|$)""", RegexOption.IGNORE_CASE)

internal data class SlideMetric(val slide: Int, val label: String, val value: String)
internal fun slideMetrics(slide: Int, text: String): List<SlideMetric> =
    text.take(12000).lineSequence().flatMap { line ->
        metricName.findAll(line).mapNotNull { hit ->
            if (hit.range.first > 0 && line[hit.range.first - 1].isLetterOrDigit()) return@mapNotNull null
            val tail = line.substring(hit.range.last + 1).trim()
            val value = if (tail.startsWith("=") && tail.length in 3..180)
                tail else metricValue.find(tail)?.groupValues?.get(1) ?: return@mapNotNull null
            SlideMetric(slide, hit.value, value)
        }
    }.distinct().take(24).toList()

internal fun materialMetrics(entry: LibraryEntry): AiCenterResult? {
    val gallery = galleryAssets(entry, null)
    val pictures = gallery.withIndex().filter { (_, asset) ->
        asset.text("mimeType").startsWith("image/") && asset.text("role") !in setOf("COVER", "POSTER", "ICON")
    }.take(AiCarouselReferenceLimit)
    val scans = pictures.mapNotNull { (i, asset) ->
        entry.researchScanText(asset)?.let { text ->
            aiCenterSource(entry, AiResearchScanKind, text, asset).copy(mediaPosition = i + 1)
        }
    }
    val pairs = scans.mapNotNull { source ->
        val rows = slideMetrics(requireNotNull(source.mediaPosition), source.excerpt)
        if (rows.isEmpty()) null else source to rows
    }
    if (pairs.sumOf { it.second.size } < 2) return null
    val text = buildString {
        appendLine("### Показатели · распознано ${scans.size} из ${pictures.size}")
        appendLine()
        appendLine("| Показатель | Значение | Слайд |")
        appendLine("| --- | --- | --- |")
        for ((_, rows) in pairs) for (row in rows) {
            val safe = row.value.replace(Regex("""[|\[\]<>*_]""")) { "\\" + it.value }
            appendLine("| ${row.label} | $safe | ${row.slide} |")
        }
    }
    return AiCenterResult(AiCenterTask.Table, text, pairs.map { it.first }, "По распознанным слайдам")
}

@Composable
internal fun SlideSummary(entry: LibraryEntry, store: LibraryStore, open: ((String) -> Unit)?) {
    val result by key(entry) {
        produceState<AiCenterResult?>(null, entry) {
            value = withContext(Dispatchers.Default) { materialMetrics(entry) }
        }
    }
    val data = result ?: return
    val app = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val notes by store.entries.collectAsState()
    val token = remember(data) { aiCenterHash(data.text + data.sources.joinToString { it.inputHash + it.attachmentId }) }
    val saved = notes.firstOrNull { it.json.text("recoverySlideSummary") == token &&
        it.aiCenterReferences().firstOrNull()?.text("materialId") == entry.id }
    var busy by remember { mutableStateOf(false) }
    var error by remember(data) { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(12.dp), color = HubPalette.Surface) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            AiResultDocument(data.text)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    app.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Показатели", data.text))
                }) { Text("Копировать") }
                TextButton(onClick = {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, data.text)
                    }
                    runCatching { app.startActivity(android.content.Intent.createChooser(intent, "Экспорт")) }
                        .onFailure { error = true }
                }) { Text("Экспорт") }
                TextButton(enabled = !busy && (saved == null || open != null), onClick = {
                    if (saved != null) open?.invoke(saved.id)
                    else {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    synchronized(store) {
                                        check(materialMetrics(checkNotNull(store.find(entry.id))) == data)
                                        store.saveAiCenterResult(data, data.text, slideSummary = token)
                                    }
                                }
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { error = true }
                            finally { busy = false }
                        }
                    }
                }) { Text(if (saved == null) "В заметки" else "К заметке") }
            }
            if (error) Text("Действие не выполнено. Проверьте исходные данные.", color = HubPalette.Danger)
        }
    }
}
