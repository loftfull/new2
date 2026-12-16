package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class TopicIconPreferences(context: Context, projectId: String = "") {
    private val catalog = topicCatalogPreferences(context.applicationContext, projectId)
    private val legacy = context.applicationContext.getSharedPreferences(
        if (projectId.isEmpty()) "topic_icons" else "topic_icons-$projectId", Context.MODE_PRIVATE,
    )

    fun read(): Map<String, TopicIcon> {
        val persisted = runCatching { catalog.getString(TOPIC_ICON_PREFERENCES, null)?.let(::JSONObject) }.getOrNull()
        val entries = if (persisted == null) legacy.all else {
            persisted.keys().asSequence().associateWith { persisted.optString(it) }
        }
        return entries.mapNotNull { (topic, value) ->
            TopicIcon.entries.find { it.name == value }?.let { topic to it }
        }.toMap()
    }

    fun set(topic: String, icon: TopicIcon?) = synchronized(topicAppearanceLock) {
        val icons = read().toMutableMap()
        if (icon == null) icons.remove(topic) else icons[topic] = icon
        catalog.edit().putString(TOPIC_ICON_PREFERENCES, encodeTopicIcons(icons)).apply()
    }
}

internal const val TOPIC_ICON_PREFERENCES = "topic-manual-icons"

internal fun encodeTopicIcons(icons: Map<String, TopicIcon>): String =
    JSONObject(icons.mapValues { it.value.name }).toString()

private val topicIconChoices = listOf(
    TopicIcon.AI to "Искусственный интеллект", TopicIcon.Technology to "Технологии",
    TopicIcon.Design to "Дизайн", TopicIcon.Learning to "Обучение",
    TopicIcon.Finance to "Финансы", TopicIcon.Planning to "Планирование",
    TopicIcon.Travel to "Путешествия", TopicIcon.Car to "Автомобили",
    TopicIcon.Home to "Дом", TopicIcon.Food to "Еда и напитки",
    TopicIcon.Medicine to "Медицина", TopicIcon.Health to "Здоровье",
    TopicIcon.Sport to "Спорт", TopicIcon.Shopping to "Покупки",
    TopicIcon.Photo to "Фотография", TopicIcon.Film to "Видео",
    TopicIcon.Security to "Безопасность", TopicIcon.News to "Новости",
    TopicIcon.Folder to "Папка", TopicIcon.Bookmark to "Закладка",
    TopicIcon.Archive to "Архив", TopicIcon.Layers to "Подборка",
)

@Composable
internal fun TopicIconPicker(
    topic: String,
    selectedIcon: TopicIcon?,
    onClose: () -> Unit,
    onEditLabel: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    onSelect: (TopicIcon?) -> Unit,
) {
    RecoverySheet(onDismiss = onClose, busy = busy, sheetMaxWidth = 840.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            RecoverySheetHeader("Иконка темы", "Закрыть оформление темы", onClose, busy)
            Text(topic, color = HubPalette.Muted, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
            if (!busy) CatalogPill("Изменить подпись", "edit", onClick = onEditLabel)
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Body) }
            LazyColumn(Modifier.heightIn(max = 360.dp).selectableGroup()) {
                item {
                    IconOption(topic, "Автоматически", null, selectedIcon == null) { onSelect(null) }
                }
                items(topicIconChoices, key = { it.first.name }) { (icon, label) ->
                    IconOption(topic, label, icon, selectedIcon == icon) { onSelect(icon) }
                }
            }
        }
    }
}

@Composable
private fun IconOption(topic: String, label: String, icon: TopicIcon?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopicIllustration(topic, 30.dp, icon)
        Text(label, Modifier.weight(1f), color = HubPalette.Ink)
        if (selected) Glyph("check", HubPalette.Accent, 18.dp)
    }
}
