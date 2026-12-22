package com.inspira.app.recovery

internal enum class ImportIssueKind(val label: String?) {
    Network("Не удалось подключиться к сайту"),
    SourceUnavailable("Источник недоступен"),
    Restricted("Источник ограничил доступ"),
    Partial(null),
    MissingMetadata("Текст и сведения о публикации недоступны"),
    Notice(null),
    Other("Не удалось загрузить содержимое"),
}

internal data class ImportIssuePresentation(val kind: ImportIssueKind, val summary: String, val diagnostic: String) {
    val catalogStatus: String? get() = kind.label
}

private val importHttpStatus = Regex("\\bHTTP(?:/\\d(?:\\.\\d)?)?\\s+([45]\\d{2})\\b", RegexOption.IGNORE_CASE)
private val importProgressText = Regex("(?:(?:Сохранено (?:медиа|слайдов): |X: сохранено вложений )\\d+ из \\d+|Загружены первые \\d+ изображения)\\.?")
private val importNetworkError = Regex(
    "unable to resolve host|unknownhostexception|no address associated with hostname|temporary failure in name resolution|" +
        "failed to connect to|could not resolve host|connection (?:timed out|refused|reset)|connectexception|" +
        "sockettimeoutexception|\\btimed?\\s*out\\b|network is unreachable|no route to host|" +
        "ssl(?:handshake|peerunverified)exception|unable to find valid certification path|" +
        "trust anchor for certification path not found|истекло время попытки загрузки|" +
        "не удалось подключиться к сайту|ошибка сети|сеть недоступна",
    RegexOption.IGNORE_CASE,
)

private val importSourceNotices = setOf(
    INSTAGRAM_LINK_ONLY,
    "YouTube воспроизводит ролик в источнике.",
    "Ссылка сохранена. Откройте сообщение в Telegram.",
    "Видео доступно в источнике.",
    "Сохранена обложка. Видео недоступно для загрузки из Instagram.",
    "Сохранена обложка. Instagram не предоставил файл публикации.",
    "Видео недоступно для загрузки из Instagram.",
    "Instagram не предоставил оригиналы для загрузки.",
    "Часть изображений недоступна",
    "Обработка недоступна. Ссылка сохранена.",
)

internal fun LibraryEntry.presentImportIssue(): ImportIssuePresentation? {
    if (error.isBlank()) return null
    val details = socialImportDetails()
    val summary = details?.summary().orEmpty()
    if (details == null || summary.isBlank() || summary != error) return importIssuePresentation(error)
    return ImportIssuePresentation(ImportIssueKind.Partial, summary, buildString {
        append(source)
        details.expected?.let { append("\nОжидалось вложений: $it") }
        details.saved?.let { append("\nПроверенных локальных вложений: $it") }
        if (details.issues.isNotEmpty()) append("\n").append(details.issues.joinToString("\n", transform = SocialSourceIssue::label))
    })
}

internal fun importIssuePresentation(raw: String): ImportIssuePresentation? {
    val message = raw.trim()
    if (message.isEmpty()) return null
    val httpStatus = importHttpStatus.find(message)?.groupValues?.get(1)?.toIntOrNull()
    val progress = importProgressText.find(message)?.value
    val kind = when {
        httpStatus in setOf(401, 403, 429, 451) || message.contains(INSTAGRAM_ACCESS_REQUIRED) ||
            message.contains("отклонил ключ доступа") || message.startsWith("Бот MAX не получил доступ") ->
            ImportIssueKind.Restricted
        httpStatus in setOf(404, 410) || httpStatus != null && httpStatus >= 500 ||
            message == "Источник недоступен" -> ImportIssueKind.SourceUnavailable
        httpStatus == 408 || importNetworkError.containsMatchIn(message) -> ImportIssueKind.Network
        message.contains("Текст для чтения офлайн не найден") ||
            message in setOf(INSTAGRAM_CONTENT_UNAVAILABLE, VkSourceUnavailable, MaxSourceUnavailable,
                "Нет метаданных публикации", "Текст и сведения о публикации недоступны",
                "X не предоставил публичные данные поста. Ссылка сохранена.") -> ImportIssueKind.MissingMetadata
        message in importSourceNotices || progress != null -> ImportIssueKind.Notice
        else -> ImportIssueKind.Other
    }
    val summary = when {
        kind == ImportIssueKind.Notice -> progress ?: message
        message == VkSourceUnavailable || message == MaxSourceUnavailable -> message
        else -> listOfNotNull(kind.label, progress).joinToString(" · ")
    }
    return ImportIssuePresentation(kind, summary, raw)
}
