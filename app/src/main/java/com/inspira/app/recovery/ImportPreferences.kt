package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal data class ImportPolicy(
    val preview: Boolean = true,
    val classifyLocally: Boolean = true,
    val autoTags: Boolean = true,
    val defaultTopic: String? = null,
    val defaultCollection: String? = null,
    val unmeteredOnly: Boolean = false,
)

internal class ImportPreferences(context: Context, projectId: String) {
    private val prefs = context.getSharedPreferences("recovery_import_v1_${projectId.ifBlank { "default" }}", Context.MODE_PRIVATE)

    fun read() = ImportPolicy(prefs.getBoolean("preview", true), prefs.getBoolean("local_topic", true),
        prefs.getBoolean("auto_tags", true), prefs.getString("topic", null), prefs.getString("collection", null),
        prefs.getBoolean("unmetered", false))

    fun save(policy: ImportPolicy) {
        prefs.edit().putBoolean("preview", policy.preview).putBoolean("local_topic", policy.classifyLocally)
            .putBoolean("auto_tags", policy.autoTags).putString("topic", policy.defaultTopic)
            .putString("collection", policy.defaultCollection).putBoolean("unmetered", policy.unmeteredOnly).apply()
    }

    @Synchronized fun captureRules(): Map<String, CaptureDestination> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith(CaptureRulePrefix)) return@mapNotNull null
        CaptureDestination.entries.firstOrNull { it.name == value }?.let { key.removePrefix(CaptureRulePrefix) to it }
    }.toMap()

    fun saveCaptureRule(key: String, destination: CaptureDestination?) {
        val setting = CaptureRulePrefix + key
        prefs.edit().apply {
            if (destination == null) remove(setting) else putString(setting, destination.name)
        }.apply()
    }
}

private const val CaptureRulePrefix = "capture_rule:"

internal fun captureRuleKey(links: List<String>, hasFiles: Boolean, sharedBody: String?): String? = when {
    links.size == 1 && !hasFiles -> catalogSourceKey(links.single())
    links.isNotEmpty() -> null
    hasFiles -> "Файлы"
    sharedBody != null -> "Текст"
    else -> null
}

@Composable
internal fun ImportSettingsSheet(projectId: String, topics: List<String>, collections: List<LibraryCollection>, onClose: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context, projectId) { ImportPreferences(context, projectId) }
    var policy by remember(preferences) { mutableStateOf(preferences.read()) }
    var rules by remember(preferences) { mutableStateOf(preferences.captureRules()) }
    var destination by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val manualCollections = remember(collections) { collections.filter { it.settings.rule == null } }
    val collectionsById = remember(collections) { collections.associateBy(LibraryCollection::id) }
    val defaultTopic = policy.defaultTopic?.takeIf { it == "Без темы" || it in topics }
    fun update(next: ImportPolicy) { policy = next; preferences.save(next) }
    fun changeDestination(value: String?) { destination = value; query = "" }
    val settingsScroll = rememberScrollState()
    val close = { if (destination == null) onClose() else changeDestination(null) }
    RecoverySheet(onDismiss = close, containerColor = HubPalette.Background, nestedPage = destination ?: "settings") {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = HubDimensions.PagePadding)) {
            val page = destination
            RecoverySheetHeader(when (page) {
                "topic" -> "Тема по умолчанию"
                "collection" -> "Коллекция по умолчанию"
                    "rules" -> "Сохранённые правила"
                "vk" -> "Импорт из VK"
                "max" -> "Импорт из MAX"
                else -> "Импорт материалов"
            }, if (page == null) "Закрыть настройки импорта" else "Назад к настройкам импорта", close)
            val pageScroll = if (page == null) settingsScroll else key(page) { rememberScrollState() }
            Column(Modifier.weight(1f, fill = false).verticalScroll(pageScroll).padding(vertical = HubDimensions.ItemGap),
                verticalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
                when (page) {
                    "rules" -> {
                        val explanation = "При добавлении направление определяется по содержимому или выбирается вручную."
                        if (rules.isEmpty()) HubScreenState("tune", "Сохранённых правил нет", detail = explanation)
                        else Text(explanation, style = HubType.Metadata, color = HubPalette.Muted)
                        rules.entries.sortedBy { catalogSourceLabel(it.key) }.forEach { (source, target) ->
                            Row(Modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(catalogSourceLabel(source), style = HubType.CardTitle)
                                    Text(target.label, style = HubType.Metadata, color = HubPalette.Muted)
                                }
                                TextButton(onClick = {
                                    preferences.saveCaptureRule(source, null)
                                    rules = preferences.captureRules()
                                }) { Text("Удалить") }
                            }
                        }
                    }
                    "vk", "max" -> SocialImportConnectionSettings(projectId,
                        if (page == "vk") SocialImportProvider.VK else SocialImportProvider.MAX)
                    "topic" -> {
                        HubSearchField(query, { query = it.take(100) }, "Поиск темы")
                        if (query.isBlank()) {
                            if (policy.classifyLocally) HubSelectionRow("Автоматически", defaultTopic == null,
                                onClick = { update(policy.copy(defaultTopic = null)); changeDestination(null) },
                                supporting = "Локальные правила", leading = { Glyph("star", HubPalette.Accent, 24.dp) })
                            HubTopicRow("Без темы", defaultTopic == "Без темы" || defaultTopic == null && !policy.classifyLocally,
                                onClick = { update(policy.copy(defaultTopic = "Без темы")); changeDestination(null) })
                        }
                        val matching = topics.filter { it != "Без темы" && it.contains(query.trim(), true) }
                        matching.forEach { topic ->
                            HubTopicRow(topic, defaultTopic == topic, onClick = {
                                update(policy.copy(defaultTopic = topic)); changeDestination(null)
                            })
                        }
                        if (query.isNotBlank() && matching.isEmpty()) HubScreenState("search", "Темы не найдены")
                    }
                    "collection" -> {
                        HubSearchField(query, { query = it.take(100) }, "Поиск коллекции")
                        val current = manualCollections.firstOrNull { it.id == policy.defaultCollection }
                        if (query.isBlank()) HubSelectionRow("Не назначать", current == null, onClick = {
                            update(policy.copy(defaultCollection = null)); changeDestination(null)
                        })
                        val matching = manualCollections.map { it to collectionPath(it, collectionsById) }
                            .filter { (_, label) -> label.contains(query.trim(), true) }
                        matching.forEach { (item, label) ->
                            HubSelectionRow(label, current?.id == item.id, onClick = {
                                update(policy.copy(defaultCollection = item.id)); changeDestination(null)
                            }, leading = { TopicIllustration(item.name, 24.dp) })
                        }
                        if (matching.isEmpty()) HubScreenState("folder", if (query.isBlank()) "У вас пока нет коллекций"
                            else "Коллекции не найдены")
                    }
                    else -> {
                        ImportPreference("Предпросмотр ссылок", "Загружать доступные метаданные перед сохранением.",
                            policy.preview) { update(policy.copy(preview = it)) }
                        ImportPreference("Автоматическая тема", "Определять тему по локальным правилам. При сомнении материал остаётся во «Входящих».",
                            policy.classifyLocally) { update(policy.copy(classifyLocally = it)) }
                        ImportPreference("Рекомендации тегов", "Предлагать смысловые теги. Сохраняются выбранные вами теги.",
                            policy.autoTags) { update(policy.copy(autoTags = it)) }
                        val topicLabel = when (defaultTopic) {
                            "Без темы" -> "Входящие"
                            null -> if (policy.classifyLocally) "Автоматически" else "Входящие"
                            else -> defaultTopic
                        }
                        ImportActionRow("folder", "Тема по умолчанию", topicLabel) { changeDestination("topic") }
                        val collectionLabel = manualCollections.firstOrNull { it.id == policy.defaultCollection }
                            ?.let { collectionPath(it, collectionsById) } ?: "Не выбрана"
                        ImportActionRow("stack", "Коллекция по умолчанию", collectionLabel) { changeDestination("collection") }
                        ImportActionRow("tune", "Сохранённые правила",
                            if (rules.isEmpty()) "Нет сохранённых правил" else "Сохранено ранее: ${rules.size}") { changeDestination("rules") }
                        ImportPreference("Загрузка через нетарифицируемые сети", "Получать медиа из интернета через Wi-Fi или другую сеть без учёта трафика.",
                            policy.unmeteredOnly) { update(policy.copy(unmeteredOnly = it)) }
                        ImportActionRow("link", "Импорт из VK", "Подключить VK API") { changeDestination("vk") }
                        ImportActionRow("link", "Импорт из MAX", "Подключить бота MAX") { changeDestination("max") }
                        Text("Ссылки сохраняются офлайн. AI-запрос выполняется по отдельному подтверждению.",
                            style = HubType.Body, color = HubPalette.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportPreference(title: String, summary: String, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = HubType.CardTitle)
            Text(summary, style = HubType.Body, color = HubPalette.Muted)
        }
        Switch(enabled, onCheckedChange = null)
    }
}
