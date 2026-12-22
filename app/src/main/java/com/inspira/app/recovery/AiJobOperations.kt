package com.inspira.app.recovery

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun CenterRequest.jobInput() = AiJobInput(task, AiJobKind.Cloud, sources.map(AiCenterSource::reference), parameter,
    "${config.provider.label} · ${if (route.automatic) "бесплатный автовыбор" else config.model}",
    resumeData = if (task == AiCenterTask.Text && photo != null) route.ocrFingerprint() else "")

internal fun AiModelRoute.ocrFingerprint(): String = aiCenterHash(org.json.JSONArray(listOf(
    primary.provider.name, primary.model, primary.customUrl, reserve?.provider?.name, reserve?.model, reserve?.customUrl,
    revision, policyRevision, selectedConnectionRevision, enforceZeroPrice, minimumContext, requiresImage,
)).toString())

internal fun AiModelRoute.jobExecutionInfo(answer: AiRoutedAnswer) =
    AiJobExecutionInfo(answer.requestedModel, primary.provider == RecoveryAiProvider.OpenRouter)

internal suspend fun executeCenterRequest(app: Context, store: LibraryStore, pending: CenterRequest): AiJobOutcome {
    val settings = RecoveryAiSettings(app)
    settings.verifyRoute(pending.route)
    val verifySources: () -> Unit = {
        synchronized(store) {
            check(pending.sources.all { source ->
                val entry = store.find(source.id) ?: return@all false
                if (pending.photo != null) {
                    val asset = entry.exactAiImage(source.attachmentId, source.sha256)
                    val file = asset?.let(store::localFile)
                    file == pending.photo.file && source.sha256.isNotBlank() && hash(file) == source.sha256
                } else if (source.kind == AiVideoAnalysisTextKind) store.verifiedPreparedVideoExcerpt(entry, source.reference()) == source.excerpt
                else currentAiReferenceExcerpt(source.reference(), entry) == source.excerpt
            }) { "Один из источников изменился. Подберите материалы снова." }
        }
    }
    withContext(Dispatchers.IO) { verifySources() }
    val photo = pending.photo
    val response = if (photo != null) {
        val consent = withContext(Dispatchers.IO) { confirmAiCenterVision(pending.config, photo.file) }
        withContext(Dispatchers.IO) { verifySources() }
        settings.verifyRoute(pending.route)
        recognizeRoutedCenterPhoto(app, photo.file, pending.config, consent, pending.task, pending.route, verifySources)
    } else {
        RecoveryAiOrchestrator(settings, RecoveryAiClient(app)).execute(pending.route, { target ->
            aiCenterTextPayload(target, pending.task, pending.sources, pending.parameter)
        }, verifyOwner = verifySources)
    }
    if (photo != null && pending.task == AiCenterTask.Text) {
        val text = cloudTranscription(response.text)
        return AiJobOutcome(AiCenterResult(pending.task, text.ifBlank { "Текст не найден" }, pending.sources,
            "${pending.config.provider.label} · ${response.requestedModel}"),
            partial = text.isBlank(), executionInfo = pending.route.jobExecutionInfo(response))
    }
    val audit = if (pending.task.usesResearchCitations) auditResearchClaims(response.text, pending.sources) else null
    val text = when (pending.task) {
        AiCenterTask.Video -> verifiedVideoAnswer(response.text, pending.sources.single())
        AiCenterTask.Compare, AiCenterTask.ResearchAnswer -> checkNotNull(audit).markdown
        else -> response.text
    }
    require(text.isNotBlank()) { "Модель вернула пустой ответ" }
    return AiJobOutcome(AiCenterResult(pending.task, text, pending.sources,
        "${pending.config.provider.label} · ${response.requestedModel}"),
        partial = audit != null && audit.unverifiedClaims > 0, executionInfo = pending.route.jobExecutionInfo(response))
}

internal suspend fun prepareCenterRetry(app: Context, store: LibraryStore, record: AiJobRecord,
    config: RecoveryAiConfig, allowedIds: Set<String>,
): CenterRequest = withContext(Dispatchers.IO) {
    check(record.state.retryable && record.input.kind == AiJobKind.Cloud)
    val input = record.input
    check(input.references.isNotEmpty()) { "В задаче нет источников" }
    var photo: CenterMedia? = null
    val sources = input.references.map { reference ->
        val id = reference.text("materialId")
        check(id in allowedIds) { "Материал вне выбранного контекста" }
        val entry = checkNotNull(store.find(id)) { "Материал удалён или недоступен" }
        if (reference.text("kind") == "Изображение") {
            check(input.references.size == 1) { "Для анализа выберите одно изображение" }
            val asset = checkNotNull(entry.exactAiImage(reference.text("attachmentId"), reference.text("sha256"))) {
                "Изображение изменилось. Откройте материал заново."
            }
            val file = checkNotNull(store.localFile(asset)) { "Изображение недоступно на устройстве" }
            photo = CenterMedia(entry, asset, file)
            aiSourceFromReference(reference)
        } else {
            val excerpt = checkNotNull(if (reference.text("kind") == AiVideoAnalysisTextKind) store.verifiedPreparedVideoExcerpt(entry, reference)
                else currentAiReferenceExcerpt(reference, entry)) {
                "Текст источника изменился. Откройте материал и подготовьте новый запрос."
            }
            aiSourceFromReference(reference, excerpt)
        }
    }
    val configStore = RecoveryAiSettings(app)
    val across = configStore.rules().chooseAcrossConnections && !configStore.modelPinned(config.provider)
    check(across || config.provider == RecoveryAiProvider.Custom || configStore.hasCredential(config)) {
        "Настройте провайдера в AI-центре"
    }
    val payload = if (photo == null) aiCenterTextPayload(config, input.task, sources, input.parameter) else null
    val route = configStore.prepareRoute(config, payload,
        imageContext = AiCenterVisionContext.takeIf { photo != null && (config.provider == RecoveryAiProvider.OpenRouter || across) },
        allowAcrossConnections = true)
    check(photo == null || route.primary.supportsAiCenterVision) { "Выберите модель, которая поддерживает изображения" }
    CenterRequest(input.task, route, sources, input.parameter, photo)
}

internal suspend fun recognizeMaterialPhoto(
    store: LibraryStore, materialId: String, attachmentId: String, digest: String, useEditedText: Boolean = true,
    useActiveRegion: Boolean = false,
    recognize: suspend (java.io.File) -> MediaOcrResult,
): MediaOcrResult = withContext(Dispatchers.IO) {
    store.materialOcrLock.withLock {
        fun current(): Pair<LibraryEntry, JSONObject> {
            val entry = checkNotNull(store.find(materialId)) { "Материал недоступен" }
            val asset = checkNotNull(entry.visualAttachments.firstOrNull {
                it.text("id") == attachmentId && digest.isNotBlank() && it.text("sha256") == digest
            }) { "Изображение изменилось или недоступно" }
            return entry to asset
        }
        val (entry, asset) = current()
        val file = checkNotNull(store.localFile(asset)) { "Изображение недоступно" }
        check(file.length() > 0 && hash(file) == digest) { "Файл изображения повреждён" }
        fun JSONObject.asScan(): MediaOcrResult {
            val edited = text("editedText").takeIf { useEditedText && it.isNotBlank() }
            return MediaOcrResult(edited ?: text("text"), text("model"), text("engine"),
                grid = ocrGrid().takeIf { edited == null })
        }
        fun LibraryEntry.cachedScan(target: JSONObject): JSONObject? {
            val active = activeMediaOcr(target)?.takeIf { useActiveRegion && it.mediaOcrText().isNotBlank() }
            return active ?: ocrVersions(target).firstOrNull { !it.has("region") && it.mediaOcrText().isNotBlank() }
        }
        val cached = entry.cachedScan(asset)
        if (cached != null) {
            return@withLock cached.asScan()
        }
        val result = recognize(file)
        coroutineContext.ensureActive()
        synchronized(store) {
            val (latest, target) = current()
            check(store.localFile(target)?.let { it == file && hash(it) == digest } == true) { "Изображение изменилось во время распознавания" }
            val saved = latest.cachedScan(target)
            if (saved != null) return@synchronized saved.asScan()
            if (result.text.isNotBlank()) {
                store.saveMediaOcr(materialId, target, result.text, model = result.model, engine = result.engine, grid = result.grid)
            }
            result
        }
    }
}

internal suspend fun runPhotoOcrJob(app: Context, store: LibraryStore, task: AiCenterTask, source: AiCenterSource,
    recognize: suspend (java.io.File) -> MediaOcrResult = { scanAiCenterPhoto(app, it) },
): AiJobOutcome {
    val ocr = recognizeMaterialPhoto(store, source.id, source.attachmentId, source.sha256,
        useActiveRegion = true, recognize = recognize)
    return AiJobOutcome(photoOcrResult(task, source, ocr), partial = ocr.text.isBlank())
}

internal fun photoOcrResult(task: AiCenterTask, source: AiCenterSource, ocr: MediaOcrResult): AiCenterResult =
    AiCenterResult(task, ocr.asAiDocumentResult().ifBlank { "Текст не найден" }, listOf(source), ocr.engine)

internal suspend fun runCarouselOcrJob(app: Context, store: LibraryStore, entry: LibraryEntry,
    slides: List<CarouselOcrSlide>, onProgress: (CarouselOcrProgress) -> Unit = {},
): AiJobOutcome {
    val result = scanAiCarousel(entry, slides, onProgress) { slide ->
        recognizeMaterialPhoto(store, entry.id, slide.asset.text("id"), slide.asset.text("sha256"), useActiveRegion = true) {
            scanAiCenterPhoto(app, it)
        }.text
    }
    return AiJobOutcome(result, result.sources.size < slides.size || result.sources.any(AiCenterSource::truncated))
}

internal suspend fun runResearchJob(store: LibraryStore, question: String, ids: Set<String>, task: AiCenterTask): AiJobOutcome =
    withContext(Dispatchers.IO) {
        val searchContext = coroutineContext
        val sources = store.selectResearchSources(question, ids) { searchContext.ensureActive() }
        val result = sources.mapIndexed { index, source -> "[${index + 1}] ${source.label}\n${source.excerpt}" }
            .joinToString("\n\n").ifBlank { "Подходящих источников не найдено" }
        AiJobOutcome(AiCenterResult(task, result, sources, "Локальный подбор"), partial = sources.size < task.minimumSources)
    }

internal suspend fun runLocalRetry(app: Context, store: LibraryStore, job: AiJobRecord, allowed: Set<String>): AiJobOutcome {
    val input = job.input
    check(input.materialIds.all(allowed::contains)) { "Источник вне выбранного контекста" }
    return when (input.kind) {
        AiJobKind.PhotoOcr -> runPhotoOcrJob(app, store, input.task, aiSourceFromReference(input.references.single()))
        AiJobKind.CarouselOcr -> {
            val (entry, slides) = withContext(Dispatchers.IO) {
                val entry = checkNotNull(store.find(input.materialIds.single())) { "Материал недоступен" }
                val current = carouselOcrSlides(entry, store::localFile)
                check(current.map { it.asset.text("id") to it.asset.text("sha256") } ==
                    input.references.map { it.text("attachmentId") to it.text("sha256") }) {
                    "Карусель изменилась. Откройте материал для нового анализа."
                }
                entry to current
            }
            runCarouselOcrJob(app, store, entry, slides)
        }
        AiJobKind.Research -> runResearchJob(store, input.parameter, input.materialIds.toSet(), input.task)
        AiJobKind.VideoLocal -> {
            val parameters = JSONObject(input.resumeData)
            val level = AiVideoLevel.valueOf(parameters.getString("level"))
            if (parameters.optBoolean("framesOnly")) {
                return analyzeFrameWindow(app, store, aiSourceFromReference(input.references.single()),
                    parameters.getLong("duration"), parameters.getLong("window"), level)
            }
            val language = LocalSpeechLanguage.valueOf(parameters.getString("language"))
            val duration = parameters.getLong("duration")
            val window = parameters.getLong("window")
            val source = aiSourceFromReference(input.references.single())
            if (parameters.optBoolean("whole")) {
                return runWholeVideoJob(app, store, job.id, source, duration, language, level)
            }
            val (entry, asset, file) = currentAiJobVideo(store, source)
            val output = inspectLocalAiVideo(app, file, duration, language, windowIndex = window, level = level) {
                check(localSpeechModelInstalled(app, language)) { "Установите модель речи в настройках видео" }
            }
            aiJobVideoOutcome(entry, asset, output)
        }
        else -> error("Для этой задачи требуется новая настройка")
    }
}

internal suspend fun analyzeFrameWindow(app: Context, store: LibraryStore, source: AiCenterSource,
    duration: Long, index: Long, level: AiVideoLevel): AiJobOutcome {
    val (entry, asset, file) = currentAiJobVideo(store, source)
    val window = aiVideoWindow(duration, index)
    val scan = scanAiVideoFrames(app, file, window.durationMs, window.startMs, level)
    return aiJobVideoOutcome(entry, asset, AiVideoEvidence(window.durationMs, null, scan, null, null,
        startMs = window.startMs, level = level, framesOnly = true))
}

internal suspend fun currentAiJobVideo(store: LibraryStore, source: AiCenterSource): Triple<LibraryEntry, JSONObject, java.io.File> =
    withContext(Dispatchers.IO) {
        val entry = store.find(source.id) ?: error("Материал недоступен")
        val asset = referencedAiAsset(entry, source.attachmentId, source.sha256)?.takeIf {
            source.sha256.isNotBlank() && it.text("id") == source.attachmentId && it.text("sha256") == source.sha256
        } ?: error("Видео изменилось")
        val file = store.usableVideoFile(asset, verifySha256 = true) ?: error("Файл видео недоступен или повреждён")
        Triple(entry, asset, file)
    }

internal const val AiWholeVideoWindowLimit = 20

internal suspend fun runWholeVideoJob(
    app: Context, store: LibraryStore, jobId: String, source: AiCenterSource,
    duration: Long, language: LocalSpeechLanguage, level: AiVideoLevel,
    onStage: (String) -> Unit = {},
): AiJobOutcome {
    val count = aiVideoWindowCount(duration)
    require(count in 1..AiWholeVideoWindowLimit.toLong())
    val jobs = store.aiJobs
    val parts = (0L until count).map { index ->
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        onStage("Участок ${index + 1} из $count")
        val (entry, asset, file) = currentAiJobVideo(store, source)
        jobs.videoCheckpoint(jobId, index) ?: run {
            val evidence = inspectLocalAiVideo(app, file, duration, language, windowIndex = index, level = level) {
                check(localSpeechModelInstalled(app, language)) { "Установите модель речи в настройках видео" }
            }
            currentAiJobVideo(store, source)
            aiJobVideoOutcome(entry, asset, evidence).also { jobs.saveVideoCheckpoint(jobId, index, it) }
        }
    }
    val (entry, asset) = currentAiJobVideo(store, source)
    return combineWholeVideoResults(entry, asset, duration, parts)
}

internal fun combineWholeVideoResults(entry: LibraryEntry, asset: JSONObject, duration: Long, parts: List<AiJobOutcome>): AiJobOutcome {
    require(parts.isNotEmpty())
    val partials = parts.count(AiJobOutcome::partial)
    val limitPerPart = (AiCenterAnswerLimit - 800) / parts.size - 100
    val evidence = parts.flatMap { it.result.videoEvidence }
    val content = buildString {
        appendLine("## Всё видео · ${playbackTime(duration)}")
        appendLine("Проверено участков: ${parts.size}. Частичный результат: $partials.")
        parts.forEachIndexed { index, part ->
            val window = aiVideoWindow(duration, index.toLong())
            appendLine("\n## ${playbackTime(window.startMs)}–${playbackTime(window.endMs)}")
            val detail = part.result.text.substringAfter("\n").trim()
            appendLine(recoveryAiPrefix(detail, limitPerPart))
            if (detail.length > limitPerPart) appendLine("Фрагмент отчёта сокращён.")
        }
    }.trim()
    val marks = parts.flatMap { part -> part.result.sources.flatMap(AiCenterSource::videoMarks) }
        .distinct().sortedBy(AiVideoMark::timeMs).take(AiVideoMarkLimit)
    val sources = if (parts.all { it.result.sources.isEmpty() }) emptyList() else
        listOf(aiCenterSource(entry, AiVideoEvidenceKind, content, asset).copy(videoMarks = marks))
    return AiJobOutcome(AiCenterResult(AiCenterTask.Video, content, sources, "Локальный анализ всего видео", evidence), partials > 0)
}

internal fun aiJobVideoOutcome(entry: LibraryEntry, asset: JSONObject, output: AiVideoEvidence): AiJobOutcome =
    AiJobOutcome(aiVideoEvidenceResult(entry, asset, output), partial = output.isPartial())
