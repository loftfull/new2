package com.inspira.app.recovery

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun AiChatHistoryPanel(history: List<AiChatHistoryEntry>, recommendationsEnabled: Boolean,
    onToggleRecommendations: () -> Unit, onClose: () -> Unit,
) {
    val app = LocalContext.current
    var opened by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val conversation = history.firstOrNull { it.scope == opened }
    PostActionSheet("История диалогов", onClose) {
        if (conversation != null) HubIcon("back", "К списку диалогов", { opened = null })
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("ai-chat-history"),
            verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (conversation == null) {
                items(history, key = AiChatHistoryEntry::scope) { entry ->
                    PostAction("text", entry.title) { opened = entry.scope }
                }
                if (history.isEmpty()) item { Text("Сохранённых диалогов пока нет", style = HubType.Body) }
                item {
                    HubSelectionRow("Рекомендации по истории", recommendationsEnabled, onToggleRecommendations,
                        multiple = true)
                }
            } else {
                items(conversation.turns, key = RecoveryAiTurn::id) { turn ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(turn.question, style = HubType.CardTitle, color = HubPalette.Ink)
                        AiResultDocument(turn.answer, onLink = { openAiResultLink(app, it) })
                    }
                }
            }
        }
    }
}
