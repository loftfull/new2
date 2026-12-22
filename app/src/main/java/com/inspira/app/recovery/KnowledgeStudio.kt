package com.inspira.app.recovery

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

internal enum class KnowledgeStudioTab(val label: String) {
    Sources("Источники"), Dialogue("Диалог"), Results("Результаты")
}

@Composable
internal fun KnowledgeStudioTabs(current: KnowledgeStudioTab, enabled: Boolean, onSelect: (KnowledgeStudioTab) -> Unit) {
    HubSectionTabs(KnowledgeStudioTab.entries, current, KnowledgeStudioTab::label,
        Modifier.padding(bottom = HubDimensions.ItemGap).testTag("knowledge-studio-tabs"),
        enabled = enabled, onSelect = onSelect)
}
