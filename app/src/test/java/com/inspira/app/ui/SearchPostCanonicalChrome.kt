package com.inspira.app.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SearchPostCanonicalTitleRow(title: String) {
    val spec = SearchPostCanonicalChromeSpec
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = title,
            color = InspiraColors.TextPrimary,
            fontSize = spec.titleSize,
            lineHeight = spec.titleLineHeight,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ProductBookmarkGlyph(
            modifier = Modifier
                .size(spec.bookmarkSize)
                .semantics { contentDescription = "Закладка результата: $title" },
        )
    }
}

@Composable
internal fun SearchPostCanonicalSavedFooter(title: String) {
    val spec = SearchPostCanonicalChromeSpec
    Row(verticalAlignment = Alignment.CenterVertically) {
        SavedHeartCanvasGlyph(
            modifier = Modifier
                .size(spec.savedHeartSize)
                .semantics { contentDescription = "Сохранено в результате: $title" },
        )
        Spacer(Modifier.size(3.dp))
        Text(
            text = "Сохранено",
            color = InspiraColors.Teal,
            fontSize = spec.savedTextSize,
        )
    }
}

@Composable
internal fun RowScope.SearchPostCanonicalOverflow(title: String) {
    val spec = SearchPostCanonicalChromeSpec
    OverflowCanvasGlyph(
        modifier = Modifier
            .align(Alignment.Bottom)
            .padding(7.dp)
            .size(spec.overflowSize)
            .semantics { contentDescription = "Меню результата: $title" },
    )
}
