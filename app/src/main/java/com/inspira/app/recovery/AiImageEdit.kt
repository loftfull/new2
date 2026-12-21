@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.roundToInt
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import org.json.JSONObject

internal object AiImageEdit {
    const val model = "gpt-image-2"
    const val eraseModel = "gpt-image-2.5-sunburst"
    private val client = OkHttpClient.Builder().callTimeout(180, TimeUnit.SECONDS)
        .readTimeout(170, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()

    suspend fun edit(cache: File, source: File, key: String, prompt: String, draft: ImageEdit = ImageEdit(),
        output: AiPhotoSize = AiPhotoSize.Automatic, verify: () -> Unit = {}): Bitmap {
        require(key.isNotBlank()) { "Укажите ключ OpenAI API" }
        require(prompt.isNotBlank()) { "Добавьте инструкцию" }
        val operation = currentCoroutineContext()
        operation.ensureActive()
        val file = File.createTempFile("ai-input-", ".jpg", cache)
        try {
            val bitmap = renderPhotoDraft(source, 1536, draft) { operation.ensureActive() }
            try {
                file.outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) { "Не удалось подготовить изображение" }
                }
            } finally { bitmap.recycle() }
            return requestEdit(file, "image/jpeg", key, prompt, size = output.parameter, verify = verify)
        } finally { file.delete() }
    }

    suspend fun erase(cache: File, source: File, key: String, prompt: String, mask: ImageEraseMask,
        draft: ImageEdit = ImageEdit(), verify: () -> Unit = {}): Bitmap {
        require(mask.hasSelection) { "Сначала выделите область удаления" }
        require(key.isNotBlank()) { "Укажите ключ OpenAI API" }
        require(prompt.length <= 4000)
        val operation = currentCoroutineContext()
        operation.ensureActive()
        val original = renderPhotoDraft(source, 1536, draft) { operation.ensureActive() }
        var imageFile: File? = null
        var maskFile: File? = null
        var selection: Bitmap? = null
        var generated: Bitmap? = null
        var square: SquareEraseInput? = null
        try {
            val raster = renderEraseMask(mask.snapshot(), original.width, original.height)
            selection = raster
            require(hasEditableMaskPixels(raster)) { "Выделение слишком мало. Увеличьте кисть." }
            val apiInput = prepareSquareEraseInput(original, raster)
            square = apiInput
            val input = File.createTempFile("ai-erase-input-", ".png", cache)
            imageFile = input
            val maskInput = File.createTempFile("ai-erase-mask-", ".png", cache)
            maskFile = maskInput
            input.outputStream().use {
                check(apiInput.image.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Не удалось подготовить изображение" }
            }
            maskInput.outputStream().use {
                check(apiInput.mask.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Не удалось подготовить выделение" }
            }
            val instruction = "Remove only the object or area marked by the transparent mask. Reconstruct the background naturally. " +
                "Keep the exact square framing, perspective and unmasked content unchanged. The padded borders must stay unchanged. Do not add text or new objects." +
                prompt.trim().takeIf { it.isNotEmpty() }?.let { " Additional instruction: $it" }.orEmpty()
            val edited = requestEdit(input, "image/png", key, instruction, maskInput, eraseModel, "1024x1024", 4_200_000, verify)
            generated = edited
            val restored = restoreSquareEraseResult(edited, apiInput)
            try {
                currentCoroutineContext().ensureActive()
                return compositeEraseResult(original, restored, raster).discardIfCancelled()
            }
            finally { restored.recycle() }
        } finally {
            generated?.recycle(); square?.recycle(); selection?.recycle(); original.recycle()
            imageFile?.delete(); maskFile?.delete()
        }
    }

    internal fun editBody(image: File, mimeType: String, prompt: String, mask: File? = null,
        requestModel: String = model, size: String? = null): MultipartBody {
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", requestModel).addFormDataPart("prompt", prompt)
            .addFormDataPart("quality", "low").addFormDataPart("n", "1")
            .addFormDataPart(if (mask == null) "image" else "image[]", if (mimeType == "image/png") "image.png" else "image.jpg", image.asRequestBody(mimeType.toMediaType()))
        mask?.let { builder.addFormDataPart("mask", "mask.png", it.asRequestBody("image/png".toMediaType())) }
        size?.let { builder.addFormDataPart("size", it).addFormDataPart("output_format", "png") }
        return builder.build()
    }

    private suspend fun requestEdit(image: File, mimeType: String, key: String, prompt: String, mask: File? = null,
        requestModel: String = model, size: String? = null, maxPixels: Long = 20_000_000, verify: () -> Unit): Bitmap {
        currentCoroutineContext().ensureActive()
        val body = editBody(image, mimeType, prompt, mask, requestModel, size)
        val request = Request.Builder().url("https://api.openai.com/v1/images/edits")
            .header("Authorization", "Bearer $key").post(body.singleUse()).build()
        verify()
        val encoded = client.newCall(request).awaitAiImagePayload()
        currentCoroutineContext().ensureActive()
        verify()
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= maxPixels) {
            "Неподдерживаемый размер изображения"
        }
        currentCoroutineContext().ensureActive()
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
            "Не удалось открыть результат OpenAI"
        }.discardIfCancelled()
    }
}

private suspend fun Bitmap.discardIfCancelled(): Bitmap {
    try {
        currentCoroutineContext().ensureActive()
        return this
    } catch (cancelled: CancellationException) {
        recycle()
        throw cancelled
    }
}

/** Keep the HTTP call attached to the coroutine until the whole response body is consumed. */
internal suspend fun Call.awaitAiImagePayload(): String = suspendCancellableCoroutine { result ->
    result.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            val message = when (e) {
                is InterruptedIOException -> "OpenAI не ответил вовремя"
                is SSLException -> "Не удалось проверить сертификат OpenAI"
                else -> "Не удалось связаться с OpenAI. Проверьте подключение."
            }
            result.resumeWithException(IOException(message, e))
        }

        override fun onResponse(call: Call, response: Response) {
            val payload = try {
                Result.success(response.use {
                    if (!result.isActive) throw CancellationException()
                    readAiImagePayload(it)
                })
            } catch (failure: IOException) {
                Result.failure(IOException("Ответ OpenAI прервался. Повторите запрос.", failure))
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            result.resumeWith(payload)
        }
    })
}

private fun readAiImagePayload(response: Response): String {
    check(response.isSuccessful) {
        when (response.code) {
            401, 403 -> "Проверьте ключ и доступ к модели OpenAI"
            429 -> "OpenAI ограничил запрос. Проверьте лимиты и баланс"
            else -> "OpenAI отклонил запрос (${response.code})"
        }
    }
    val responseBody = checkNotNull(response.body) { "OpenAI вернул пустой ответ" }
    val json = responseBody.byteStream().bufferedReader().use { reader ->
        val limit = 24 * 1024 * 1024
        val buffer = CharArray(8192)
        buildString {
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                check(length + n <= limit) { "Ответ OpenAI слишком большой" }
                append(buffer, 0, n)
            }
        }
    }
    return JSONObject(json).optJSONArray("data")?.optJSONObject(0)?.text("b64_json").orEmpty().also {
        check(it.isNotBlank()) { "OpenAI не вернул изображение" }
    }
}

internal enum class AiPhotoCommand(val label: String, val instruction: String) {
    Enhance("Улучшить фото", "Мягко улучши экспозицию, контраст и чёткость. Сохрани цвета, композицию, детали и пропорции исходного кадра."),
    CleanBackground("Очистить фон", "Убери отвлекающие мелкие детали на заднем плане. Сохрани главный объект, его контуры, освещение и естественную глубину фона."),
    Restore("Восстановить", "Уменьши видимый шум, мелкие царапины и артефакты сжатия. Сохрани написанный текст, лица и детали оригинала."),
    CorrectLight("Исправить свет", "Выровняй баланс белого, мягко осветли глубокие тени и приглуши пересвеченные зоны. Сохрани естественные цвета кадра."),
    Document("Улучшить скан", "Выровняй фон документа, убери тени и сделай буквы читаемее, сохранив все символы, колонки, линии и порядок. Не восстанавливай неразборчивые буквы догадкой."),
}

internal enum class AiPhotoSize(val label: String, val parameter: String?, val outputEstimate: String?) {
    // OpenAI image generation guide, verified 2026-12-13. Output only at quality=low.
    Automatic("Авто", null, null),
    Square("1:1", "1024x1024", "0,006 $"),
    Portrait("2:3", "1024x1536", "0,005 $"),
    Landscape("3:2", "1536x1024", "0,005 $");

    val dimensions get() = parameter?.replace("x", " × ")
}

@Composable internal fun AiImageSheet(
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: (String, String, AiPhotoSize) -> Unit,
    editedDraft: Boolean = false,
    onCancel: (() -> Unit)? = null,
) {
    var prompt by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var output by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(AiPhotoSize.Automatic) }
    val credential = rememberAiPhotoCredential()
    val locked = busy || credential.loading
    PostActionSheet("Редактировать с ИИ", onDismiss, busy = busy) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiPhotoCommand.entries.forEach { command ->
                    FilterChip(selected = prompt == command.instruction,
                        onClick = { prompt = command.instruction }, enabled = !locked, label = { Text(command.label) })
                }
            }
            OutlinedTextField(prompt, { prompt = recoveryAiPrefix(it, AiQuestionLimit) },
                Modifier.fillMaxWidth().testTag("ai-photo-prompt"), enabled = !locked,
                label = { Text("Что изменить") }, minLines = 2, maxLines = 4,
                placeholder = { Text("Выберите команду или напишите свой запрос") })
            if (editedDraft) Text("В запросе будет текущий черновик фото с правками", color = HubPalette.Muted)
            AiPhotoCredentialField(credential, locked)
            Text("Размер результата", color = HubPalette.Muted)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiPhotoSize.entries.forEach { size ->
                    FilterChip(selected = output == size, onClick = { output = size }, enabled = !locked,
                        label = { Text(size.label) })
                }
            }
            AiPhotoRequestInfo(output.dimensions ?: "OpenAI подбирает размер результата.",
                "Фото и инструкция отправляются в OpenAI.", locked, output.outputEstimate)
            Button(onClick = {
                val instruction = prompt.trim()
                credential.use { onApply(it, instruction, output) }
            }, enabled = !locked && credential.available && prompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-photo-send")) {
                Text(if (busy) "Обработка…" else "Отправить")
            }
        }
        if (busy) AiPhotoProgress(onCancel)
    }
}

@Composable private fun AiPhotoRequestInfo(
    dimensions: String,
    transmission: String,
    locked: Boolean,
    outputEstimate: String? = null,
) {
    val uriHandler = LocalUriHandler.current
    if (dimensions.isNotBlank()) Text(dimensions, color = HubPalette.Muted)
    Text(transmission, color = HubPalette.Muted)
    outputEstimate?.let {
        Text("Генерация около $it по тарифу на 13.12.2026. Фото и текст запроса оплачиваются отдельно.",
            color = HubPalette.Muted)
    }
    TextButton(onClick = { runCatching { uriHandler.openUri("https://openai.com/api/pricing/") } }, enabled = !locked) {
        Text("Тариф OpenAI API")
    }
}

@Composable private fun AiPhotoProgress(onCancel: (() -> Unit)?) {
    LinearProgressIndicator(Modifier.fillMaxWidth())
    if (onCancel != null) OutlinedButton(onClick = onCancel,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-photo-cancel")) {
        Text("Отменить запрос")
    }
}

private class AiPhotoCredential(
    private val settings: RecoveryAiSettings,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    private val config = settings.config(RecoveryAiProvider.OpenAi)
    private val stored = settings.hasCredential(config)
    var manual by mutableStateOf("")
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val hasSaved get() = stored && error == null
    val available get() = if (manual.isBlank()) hasSaved else validAiCredential(manual.trim())

    fun use(onReady: (String) -> Unit) {
        if (!available || loading) return
        val denied = runCatching { settings.rules().verifyCloud(RecoveryAiProvider.OpenAi) }.exceptionOrNull()
        if (denied != null) {
            error = denied.message
            return
        }
        error = null
        val typed = manual.trim()
        if (typed.isNotEmpty()) {
            onReady(typed)
            return
        }
        scope.launch {
            loading = true
            try {
                val saved = withContext(Dispatchers.IO) { settings.credential(config) }
                settings.rules().verifyCloud(RecoveryAiProvider.OpenAi)
                if (saved.isBlank()) error = "Введите ключ OpenAI API"
                else onReady(saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (denied: RecoveryAiServiceException) {
                error = denied.message
            } catch (_: Exception) {
                error = "Не удалось прочитать сохранённый ключ. Введите ключ OpenAI API."
            } finally {
                loading = false
            }
        }
    }
}

@Composable private fun rememberAiPhotoCredential(): AiPhotoCredential {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember(app, scope) { AiPhotoCredential(RecoveryAiSettings(app), scope) }
}

@Composable private fun AiPhotoCredentialField(value: AiPhotoCredential, locked: Boolean) {
    var enterAnother by remember { mutableStateOf(false) }
    if (!value.hasSaved || enterAnother) {
        OutlinedTextField(value.manual, { value.manual = recoveryAiPrefix(it, AiCredentialLimit) },
            Modifier.fillMaxWidth().testTag("ai-photo-key"), enabled = !locked,
            label = { Text("Ключ OpenAI API") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = value.manual.isNotBlank() && !validAiCredential(value.manual.trim()))
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Ключ OpenAI сохранён", Modifier.weight(1f), color = HubPalette.Muted)
            TextButton(onClick = { enterAnother = true }, enabled = !locked) { Text("Другой ключ") }
        }
    }
    value.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}


@Composable internal fun AiEraseSheet(
    source: File,
    busy: Boolean,
    onDismiss: () -> Unit,
    draft: ImageEdit = ImageEdit(),
    onCancel: (() -> Unit)? = null,
    onApply: (String, String, ImageEraseMask) -> Unit,
) {
    var prompt by remember(source.path) { mutableStateOf("") }
    val credential = rememberAiPhotoCredential()
    var mask by remember(source.path, source.lastModified(), draft) { mutableStateOf(ImageEraseMask()) }
    var mode by remember(source.path, draft) { mutableStateOf(EraseSelectionMode.Paint) }
    var localSelection by remember(source.path, draft) { mutableStateOf<ErasePoint?>(null) }
    var localError by remember(source.path, draft) { mutableStateOf(false) }
    var priorColorSelection by remember(source.path, draft) { mutableStateOf<ImageEraseMask?>(null) }
    val locked = busy || credential.loading || localSelection != null
    var brush by remember { mutableFloatStateOf(.035f) }
    val decoded by produceState<Result<Bitmap>?>(null, source.path, source.lastModified(), draft) {
        value = withContext(Dispatchers.IO) { runCatching { renderPhotoDraft(source, 1536, draft) } }
    }
    val bitmap = decoded?.getOrNull()
    val currentSelection = localSelection
    val validSelection = if (!mask.hasSelection || bitmap == null) false
        else if (mask.strokes.none(ImageEraseStroke::subtract)) true
        else key(mask, bitmap) {
            val checked by produceState(false) {
                delay(80)
                value = withContext(Dispatchers.Default) {
                    val scale = minOf(1f, 384f / maxOf(bitmap.width, bitmap.height))
                    val rendered = renderEraseMask(mask, (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                        (bitmap.height * scale).roundToInt().coerceAtLeast(1))
                    try { hasEditableMaskPixels(rendered) } finally { rendered.recycle() }
                }
            }
            checked
        }
    LaunchedEffect(bitmap, currentSelection) {
        if (bitmap == null || currentSelection == null) return@LaunchedEffect
        val found = withContext(Dispatchers.Default) { selectConnectedPhotoColors(bitmap, currentSelection) }
        if (found != null) {
            priorColorSelection = mask.takeIf(ImageEraseMask::hasSelection)
            mask = ImageEraseMask(region = found)
        }
        localError = found == null
        localSelection = null
    }
    PostActionSheet("Убрать объект с ИИ", onDismiss, busy = busy) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                bitmap != null -> {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EraseSelectionMode.entries.forEach { option ->
                            FilterChip(selected = mode == option, onClick = { mode = option; localError = false },
                                enabled = !locked && (option != EraseSelectionMode.Subtract || mask.hasSelection),
                                label = { Text(option.label) })
                        }
                    }
                    Text(when (mode) {
                        EraseSelectionMode.Paint -> if (draft.changed) "Отметьте область на текущем черновике" else "Отметьте область кистью"
                        EraseSelectionMode.Subtract -> "Проведите по участку, который нужно оставить"
                        EraseSelectionMode.Color -> "Коснитесь участка с похожим цветом. Контур считается на устройстве"
                    }, color = HubPalette.Muted)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val height = (maxWidth * bitmap.height.toFloat() / bitmap.width).coerceIn(180.dp, 340.dp)
                        AiEraseCanvas(bitmap, mask, mode, brush, !locked, { mask = it },
                            onSelectColor = { localSelection = it; localError = false },
                            modifier = Modifier.fillMaxWidth().height(height).background(HubPalette.Soft))
                    }
                    if (currentSelection != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (localError) Text("Не удалось отделить участок по цвету. Выделите его кистью.", color = HubPalette.Muted)
                    if (mode != EraseSelectionMode.Color) {
                        Text("Размер кисти", color = HubPalette.Muted)
                        Slider(value = brush, onValueChange = { brush = it }, valueRange = .01f.. .12f,
                            enabled = !locked, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Размер кисти" })
                    }
                    val canUndo = mask.region != null || mask.strokes.isNotEmpty()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            mask = if (mask.strokes.isEmpty() && mask.region != null) {
                                val previous = priorColorSelection ?: ImageEraseMask()
                                priorColorSelection = null
                                previous
                            } else mask.undo()
                            if (!mask.hasSelection && mode == EraseSelectionMode.Subtract) mode = EraseSelectionMode.Paint
                        }, enabled = !locked && canUndo, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                            Text(if (mask.strokes.isNotEmpty() || mask.region == null) "Отменить мазок" else "Отменить выбор")
                        }
                        OutlinedButton(onClick = {
                            mask = ImageEraseMask()
                            priorColorSelection = null
                            if (mode == EraseSelectionMode.Subtract) mode = EraseSelectionMode.Paint
                        }, enabled = !locked && canUndo,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Очистить") }
                    }
                }
                decoded == null -> {
                    Text("Открываем фото…", color = HubPalette.Muted)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                else -> Text(decoded?.exceptionOrNull()?.message ?: "Не удалось открыть фото", color = MaterialTheme.colorScheme.error)
            }
            OutlinedTextField(prompt, { prompt = recoveryAiPrefix(it, AiQuestionLimit) }, Modifier.fillMaxWidth(), enabled = !locked,
                label = { Text("Уточнение (необязательно)") }, minLines = 1, maxLines = 3)
            AiPhotoCredentialField(credential, locked)
            val dimensions = bitmap?.let { "Размер копии ${it.width} × ${it.height}" }.orEmpty()
            AiPhotoRequestInfo(dimensions, "Фото, выделение и инструкция отправляются в OpenAI.", locked)
            Button(onClick = {
                val instruction = prompt.trim()
                val selection = mask.snapshot()
                credential.use { onApply(it, instruction, selection) }
            }, enabled = !locked && validSelection && credential.available,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("ai-erase-apply")) {
                Text(if (busy) "Обработка…" else "Убрать выделенное")
            }
        }
        if (busy) AiPhotoProgress(onCancel)
    }
}

private enum class EraseSelectionMode(val label: String) {
    Paint("Кисть"), Color("По цвету"), Subtract("Уточнить край")
}

@Composable private fun AiEraseCanvas(
    bitmap: Bitmap,
    mask: ImageEraseMask,
    mode: EraseSelectionMode,
    brush: Float,
    enabled: Boolean,
    onChange: (ImageEraseMask) -> Unit,
    onSelectColor: (ErasePoint) -> Unit,
    modifier: Modifier,
) {
    val currentMask by rememberUpdatedState(mask)
    val currentBrush by rememberUpdatedState(brush)
    val changed by rememberUpdatedState(onChange)
    val selectColor by rememberUpdatedState(onSelectColor)
    val editableColor = HubPalette.Accent.copy(alpha = .58f).toArgb()
    Canvas(modifier.testTag("ai-erase-canvas").semantics {
        contentDescription = "Фото для выделения области удаления"
        stateDescription = if (mask.region == null) "Мазков: ${mask.strokes.size}" else "Участок выбран. Мазков: ${mask.strokes.size}"
    }.pointerInput(bitmap, enabled, mode) {
        if (!enabled) return@pointerInput
        if (mode == EraseSelectionMode.Color) {
            detectTapGestures { tap ->
                val bounds = erasePhotoBounds(size.width.toFloat(), size.height.toFloat(), bitmap.width, bitmap.height)
                erasePointAt(tap, bounds)?.let(selectColor)
            }
            return@pointerInput
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val bounds = erasePhotoBounds(size.width.toFloat(), size.height.toFloat(), bitmap.width, bitmap.height)
            val first = erasePointAt(down.position, bounds) ?: return@awaitEachGesture
            val previous = currentMask
            val prior = previous.strokes
            val priorCount = previous.pointCount
            if (prior.size >= ImageEraseMask.MAX_STROKES || priorCount >= ImageEraseMask.MAX_POINTS) return@awaitEachGesture
            val radius = currentBrush
            var segments = listOf(listOf(first))
            var pointCount = 1
            var gap = false
            fun publish() { changed(previous.copy(strokes = prior + ImageEraseStroke(segments, radius, mode == EraseSelectionMode.Subtract))) }
            down.consume()
            publish()
            drag(down.id) { change ->
                change.consume()
                val point = erasePointAt(change.position, bounds)
                if (point == null) gap = true
                else if (priorCount + pointCount < ImageEraseMask.MAX_POINTS) {
                    val last = segments.last().last()
                    if (gap || hypot(point.x - last.x, point.y - last.y) >= .001f) {
                        segments = if (gap) segments + listOf(listOf(point))
                            else segments.dropLast(1) + listOf(segments.last() + point)
                        pointCount++; gap = false; publish()
                    }
                }
            }
        }
    }) {
        val bounds = erasePhotoBounds(size.width, size.height, bitmap.width, bitmap.height)
        drawImage(bitmap.asImageBitmap(), dstOffset = IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()),
            dstSize = IntSize(bounds.width.roundToInt().coerceAtLeast(1), bounds.height.roundToInt().coerceAtLeast(1)))
        if (mask.hasSelection) drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val layer = native.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, null)
            native.clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom)
            native.translate(bounds.left, bounds.top)
            drawEraseSelection(native, mask, bounds.width, bounds.height, editableColor)
            native.restoreToCount(layer)
        }
    }
}
