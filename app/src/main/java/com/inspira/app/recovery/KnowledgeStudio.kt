package com.inspira.app.recovery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

internal enum class KnowledgeStudioTab(val label: String) {
    Sources("Источники"), Dialogue("Диалог"), Results("Результаты")
}

@Composable
internal fun KnowledgeStudioTabs(current: KnowledgeStudioTab, enabled: Boolean, onSelect: (KnowledgeStudioTab) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        .padding(bottom = HubDimensions.ItemGap).testTag("knowledge-studio-tabs"),
        horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        KnowledgeStudioTab.entries.forEach { tab ->
            CompactChip(tab.label, current == tab) { if (enabled) onSelect(tab) }
        }
    }
}
