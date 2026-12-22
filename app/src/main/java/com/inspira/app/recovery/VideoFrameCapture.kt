package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class VideoFrameRequest(
    val entryId: String,
    val attachmentId: String,
    val sha256: String,
    val timeMs: Long,
    val openingId: UUID = UUID.randomUUID(),
)

internal fun videoFrameRequest(entry: LibraryEntry, asset: JSONObject, timeMs: Long) =
    VideoFrameRequest(entry.id, asset.text("id"), asset.text("sha256"), timeMs.coerceAtLeast(0L))

private fun LibraryStore.frameSource(request: VideoFrameRequest): JSONObject =
    checkNotNull(find(request.entryId)?.visualAttachments?.firstOrNull {
        it.text("id") == request.attachmentId && it.text("sha256") == request.sha256 &&
            it.text("mimeType").startsWith("video/")
    }) { "Видео изменилось или недоступно" }

private fun LibraryStore.frameVideo(source: JSONObject): File =
    checkNotNull(usableVideoFile(source, verifySha256 = true)) { "Файл видео недоступен или повреждён" }

internal fun LibraryStore.previewVideoFrame(
    request: VideoFrameRequest,
    decoder: (File, Long) -> Bitmap = ::extractVideoFrame,
): Bitmap = decoder(frameVideo(frameSource(request)), request.timeMs)

internal fun LibraryStore.saveVideoFrame(request: VideoFrameRequest, bitmap: Bitmap,
    checkCancelled: () -> Unit = {}): JSONObject {
    val source = frameSource(request)
    val prepared = prepareDerivedImage(mediaRoot, source, bitmap, timeMs = request.timeMs)
    try {
        // A retry or removal may have replaced the active attachment during PNG encoding.
        checkCancelled()
        frameVideo(source)
        return synchronized(this) {
            checkCancelled()
            frameSource(request)
            checkNotNull(usableVideoFile(source)) { "Файл видео недоступен" }
            addDerivedMedia(request.entryId, prepared.asset, prepared.file)
        }
    } finally {
        prepared.file.delete()
    }
}

private val framePreviewDecoder = Mutex()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoFrameCaptureSheet(
    request: VideoFrameRequest,
    store: LibraryStore,
    onDismiss: () -> Unit,
    decode: (File, Long) -> Bitmap = ::extractVideoFrame,
    onSaved: (JSONObject) -> Unit,
) = key(request.openingId) {
    var frame by remember(request, store) { mutableStateOf<Bitmap?>(null) }
    var error by remember(request, store) { mutableStateOf<String?>(null) }
    var saving by remember(request, store) { mutableStateOf(false) }
    var previewAttempt by remember { mutableIntStateOf(0) }
    // Tie the job to the visible dialog. Its window can be recreated independently
    // of the host composition when a preview is cancelled and immediately reopened.
    PostActionSheet("Кадр видео · ${playbackTime(request.timeMs)}", onDismiss, busy = saving) {
        LaunchedEffect(request, store, previewAttempt) {
            var decoded: Bitmap? = null
            try {
                frame = withContext(Dispatchers.IO) {
                    // Native frame extraction may finish after the sheet has been dismissed.
                    framePreviewDecoder.withLock {
                        currentCoroutineContext().ensureActive()
                        store.previewVideoFrame(request, decode).also { decoded = it }
                    }
                }
                decoded = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Не удалось получить кадр"
            } finally {
                decoded?.recycle()
            }
        }
        if (saving) LaunchedEffect(request, store) {
            val bitmap = checkNotNull(frame)
            try {
                val saved = withContext(Dispatchers.IO) {
                    val operation = currentCoroutineContext()
                    store.saveVideoFrame(request, bitmap) { operation.ensureActive() }
                }
                onSaved(saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Не удалось сохранить кадр"
            } finally {
                saving = false
            }
        }
        val bitmap = frame
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (bitmap == null && error == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Получаем кадр…", color = HubPalette.Muted)
            }
            if (bitmap != null) {
                val picture = remember(bitmap) { bitmap.asImageBitmap() }
                Image(picture, "Предпросмотр кадра видео",
                    Modifier.fillMaxWidth().height(240.dp).background(HubPalette.Soft).testTag("video-frame-preview"),
                    contentScale = ContentScale.Fit)
            }
            error?.let { Text(it, color = HubPalette.Danger, fontSize = 13.sp) }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Отмена") }
            if (bitmap != null) Button(onClick = { error = null; saving = true }, enabled = !saving) {
                Text(if (saving) "Сохраняем…" else "Сохранить кадр")
            } else if (error != null) Button(onClick = {
                error = null
                previewAttempt++
            }) { Text("Повторить") }
        }
    }
}
