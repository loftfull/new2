package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal data class ImportPolicy(val preview: Boolean = true, val classifyLocally: Boolean = true, val autoTags: Boolean = true)

internal class ImportPreferences(context: Context, projectId: String) {
    private val prefs = context.getSharedPreferences("recovery_import_v1_${projectId.ifBlank { "default" }}", Context.MODE_PRIVATE)

    fun read() = ImportPolicy(prefs.getBoolean("preview", true), prefs.getBoolean("local_topic", true),
        prefs.getBoolean("auto_tags", true))

    fun save(policy: ImportPolicy) {
        prefs.edit().putBoolean("preview", policy.preview).putBoolean("local_topic", policy.classifyLocally)
            .putBoolean("auto_tags", policy.autoTags).apply()
    }
}

@Composable
internal fun ImportSettingsSheet(projectId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context, projectId) { ImportPreferences(context, projectId) }
    var policy by remember(preferences) { mutableStateOf(preferences.read()) }
    fun update(next: ImportPolicy) { policy = next; preferences.save(next) }
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            RecoverySheetHeader("Импорт материалов", "Закрыть настройки импорта", onClose)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ImportPreference("Предпросмотр ссылок", "Загружать доступные метаданные перед сохранением.",
                    policy.preview) { update(policy.copy(preview = it)) }
                ImportPreference("Автоматическая тема", "Определять тему по локальным правилам. При сомнении материал остаётся во «Входящих».",
                    policy.classifyLocally) { update(policy.copy(classifyLocally = it)) }
                ImportPreference("Автоматические теги", "Добавлять смысловые теги из доступных данных публикации.",
                    policy.autoTags) { update(policy.copy(autoTags = it)) }
                Text("Ссылки сохраняются офлайн. AI-запрос выполняется по отдельному подтверждению.",
                    style = HubType.Body, color = HubPalette.Muted)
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
