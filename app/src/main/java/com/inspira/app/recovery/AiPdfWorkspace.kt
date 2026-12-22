package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal const val AiPdfPageKind = "Страница PDF"

internal fun LibraryEntry.aiPdfAttachment(preferredId: String? = null) = attachments.firstOrNull {
    !hidesMedia(it) && it.text("mimeType") == "application/pdf" && it.text("id").isNotBlank() &&
        (preferredId == null || preferredId == it.text("id"))
}

internal fun aiPdfRasterSize(width: Int, height: Int, longest: Int): Pair<Int, Int> {
    require(width > 0 && height > 0 && longest in 1..2400) { "Некорректные размеры страницы" }
    val scale = longest.toDouble() / maxOf(width, height)
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

private inline fun <T> pdf(file: File, block: (PdfRenderer) -> T): T =
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use(block)
    }

private fun PdfRenderer.raster(index: Int, longest: Int): Bitmap = openPage(index).use { page ->
    val (width, height) = aiPdfRasterSize(page.width, page.height, longest)
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        try {
            eraseColor(Color.WHITE)
            page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        } catch (failure: Exception) {
            recycle()
            throw failure
        }
    }
}

private fun scanPdfPage(context: Context, file: File, index: Int): MediaOcrResult {
    val temporary = File.createTempFile("ai-pdf-page-", ".png", context.cacheDir)
    try {
        val image = pdf(file) { it.raster(index, 2400) }
        try { temporary.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { image.recycle() }
        return scanLocalText(context, temporary, mode = OcrMode.Document)
    } finally {
        temporary.delete()
    }
}

@Composable
internal fun AiPdfWorkspace(entry: LibraryEntry, attachmentId: String?, store: LibraryStore,
    onBack: () -> Unit, onOpenNote: (String) -> Unit, initialPage: Int = 0,
    renderer: (File, Int) -> Pair<Int, Bitmap> = ::renderPdfPreview,
    openRequest: Int = 0,
) = key(entry.id, attachmentId, openRequest) {
    val app = LocalContext.current.applicationContext
    val attachment = remember(entry, attachmentId) { entry.aiPdfAttachment(attachmentId) }
    val digest = attachment?.text("sha256").orEmpty()
    fun checkedFile(): File {
        val latest = store.find(entry.id)?.aiPdfAttachment(attachmentId)
        val file = latest?.takeIf { digest.isNotBlank() && it.text("sha256") == digest }?.let(store::localFile)
        check(file != null && hash(file) == digest) { "Файл изменился или недоступен" }
        return file
    }
    val verifiedFile by produceState<Result<File>?>(null, store, entry.id, attachmentId, digest) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { checkedFile() } }
    }
    val file = verifiedFile?.getOrNull()
    val scope = rememberCoroutineScope()
    var page by rememberSaveable(entry.id, digest) { mutableIntStateOf(initialPage.coerceAtLeast(0)) }
    var dataTab by rememberSaveable(entry.id, digest) { mutableStateOf(true) }
    var operation by remember(entry.id, digest) { mutableStateOf<Job?>(null) }
    var error by remember(entry.id, digest) { mutableStateOf<String?>(null) }
    val results = remember(entry.id, digest) { mutableStateMapOf<Int, MediaOcrResult>() }
    val saved = remember(entry.id, digest) { mutableStateMapOf<Int, String>() }
    val storedPage = attachment?.let { entry.savedPdfPage(it, page + 1) }
    val result = results[page] ?: storedPage?.let {
        MediaOcrResult(it.text, "pdf", "Сохранённое распознавание", it.grid)
    }
    val data = remember(result) { result?.let { structureAiDocument(it.text) } }
    val preview by produceState<Result<Pair<Int, Bitmap>>?>(null, file, page) {
        value = null
        if (file != null) value = withContext(Dispatchers.IO) {
            runCatching { renderer(file, page) }
        }
    }
    val image = preview?.getOrNull()
    fun perform(block: suspend () -> Unit) {
        if (operation != null) return
        error = null
        operation = scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Не удалось обработать страницу. Проверьте исходный файл." }
            finally { operation = null }
        }
    }
    BackHandler { operation?.cancel(); onBack() }
    Column(Modifier.fillMaxSize().padding(horizontal = HubDimensions.PagePadding).testTag("ai-pdf-workspace")) {
        HubPageHeader("Распознавание PDF", back = { operation?.cancel(); onBack() }, supporting = entry.readerTitle)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                verifiedFile?.isFailure == true -> Text("Файл изменился или недоступен", style = HubType.Body, color = HubPalette.Danger)
                preview?.isFailure == true -> Text("Страница недоступна. PDF может быть защищён или повреждён.",
                    style = HubType.Body, color = HubPalette.Danger)
                image == null -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else -> {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        HubIcon("back", "Предыдущая страница", { page--; error = null }, enabled = page > 0 && operation == null)
                        Text("Страница ${page + 1} из ${image.first}", style = HubType.CardTitle)
                        HubIcon("next", "Следующая страница", { page++; error = null }, enabled = page + 1 < image.first && operation == null)
                    }
                    Image(image.second.asImageBitmap(), "Оригинал страницы ${page + 1}", Modifier.fillMaxWidth().height(280.dp))
                    if (operation == null) TextButton(onClick = {
                        val index = page
                        perform {
                            val scanned = withContext(Dispatchers.IO) { scanPdfPage(app, checkedFile(), index) }
                            currentCoroutineContext().ensureActive()
                            if (scanned.text.isBlank()) error = "На странице не найден читаемый текст"
                            else {
                                withContext(Dispatchers.IO) {
                                    checkedFile()
                                    store.saveResearchPdfPage(entry.id, checkNotNull(attachment), index + 1, scanned.text, scanned.grid)
                                }
                                results[index] = scanned
                                saved.remove(index)
                                // Only the most recent pages stay in this workspace. Saved notes retain their data.
                                if (results.size > 8) results.remove(results.keys.first { it != index })
                            }
                        }
                    }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget).testTag("ai-pdf-scan")) {
                        Text(if (result == null) "Распознать страницу" else "Распознать заново")
                    } else TextButton(onClick = { operation?.cancel() }) { Text("Остановить") }
                }
            }
            error?.let { Text(it, style = HubType.Body, color = HubPalette.Danger) }
            if (result != null && data != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactChip("Данные", dataTab) { dataTab = true }
                    CompactChip("Исходный текст", !dataTab) { dataTab = false }
                }
                if (dataTab) {
                    Text(data.type, style = HubType.Section)
                    if (data.fields.isEmpty() && data.table == null && result.grid == null) Text("Структурированные поля не найдены. Проверьте исходный текст.",
                        style = HubType.Body, color = HubPalette.Muted)
                    else Text("Сверьте распознанные значения с оригиналом страницы.", style = HubType.Metadata, color = HubPalette.Muted)
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            data.fields.forEach { field ->
                                Text("${field.label} · ${field.value}", style = HubType.CardTitle)
                                Text(field.evidence, style = HubType.Metadata, color = HubPalette.Muted)
                            }
                        }
                    }
                    (result.grid?.let(::ocrGridMarkdown) ?: data.table)?.let {
                        Text("Распознанный фрагмент таблицы", style = HubType.Metadata, color = HubPalette.Muted)
                        AiResultDocument(it)
                    }
                } else {
                    if (results[page] == null && storedPage?.truncated == true) {
                        Text("Сохранённый фрагмент текста страницы", style = HubType.Metadata, color = HubPalette.Muted)
                    }
                    SelectionContainer {
                        Text(result.text, style = HubType.Body, modifier = Modifier.testTag("ai-pdf-original-text"))
                    }
                }
                TextButton(enabled = operation == null, onClick = {
                    val index = page
                    val note = saved[index]
                    if (note != null) onOpenNote(note)
                    else perform {
                        val noteId = withContext(Dispatchers.IO) {
                            checkedFile()
                            val raw = recoveryAiPrefix(result.text, AiCenterAnswerLimit)
                            val noteText = result.grid?.let { grid -> ocrGridMarkdown(grid) + "\n\n## Распознанный текст\n" + raw } ?: raw
                            val source = aiCenterSource(entry, AiPdfPageKind, result.text, attachment).copy(documentPage = index + 1)
                            store.saveAiCenterResult(AiCenterResult(AiCenterTask.Text, raw, listOf(source), result.engine), recoveryAiPrefix(noteText, AiCenterAnswerLimit))
                        }
                        saved[index] = noteId
                    }
                }, modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) {
                    Text(if (saved[page] == null) "Сохранить в заметку" else "Открыть заметку")
                }
            }
        }
    }
}

private fun renderPdfPreview(file: File, index: Int): Pair<Int, Bitmap> =
    pdf(file) { renderer -> renderer.pageCount to renderer.raster(index, 900) }
