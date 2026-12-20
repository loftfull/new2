@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.io.Serializable
import java.text.Collator
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal data class MaterialFilters(
    val formats: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val sort: String = SortNewest,
    val from: Long? = null,
    val to: Long? = null,
    val section: String? = null,
    val period: CalendarPreset? = null,
    val tagMatch: FilterTagMatch = FilterTagMatch.Any,
) : Serializable {
    val hasPeriod: Boolean get() = period != null || from != null || to != null
    val conditionCount: Int get() = formats.filter { it in materialFormats }.distinct().size +
        tags.map(::tagKey).filter(String::isNotBlank).distinct().size +
        listOf(hasPeriod, notes.isNotEmpty(), section != null).count { it }
    val hasOptions: Boolean get() = conditionCount > 0 || sort != SortNewest || tagMatch != FilterTagMatch.Any

    fun normalized(aliases: TagAliases): MaterialFilters = copy(
        formats = formats.filter { it in materialFormats }.distinct(),
        tags = aliases.display(tags),
        sort = when (sort) {
            "Сначала старое" -> SortOldest
            in filterSortOptions -> sort
            else -> SortNewest
        },
    )

    fun matching(
        entries: List<LibraryEntry>,
        aliases: TagAliases,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): List<LibraryEntry> = FilterQueryEngine(entries, aliases).matching(this, zone, today)

    fun ordered(entries: List<LibraryEntry>): List<LibraryEntry> {
        val newest = compareByDescending(LibraryEntry::savedAt).thenBy(LibraryEntry::id)
        return when (sort) {
            SortOldest, "Сначала старое" -> entries.sortedWith(compareBy(LibraryEntry::savedAt).thenBy(LibraryEntry::id))
            SortTitleAscending, SortTitleDescending -> {
                val collator = Collator.getInstance(Locale.forLanguageTag("ru")).apply { strength = Collator.SECONDARY }
                val titles = entries.associateWith { it.readerTitle.trim() }
                entries.sortedWith(compareBy<LibraryEntry> { titles.getValue(it).isEmpty() }
                    .thenComparator { left, right ->
                        if (sort == SortTitleAscending) collator.compare(titles.getValue(left), titles.getValue(right))
                        else collator.compare(titles.getValue(right), titles.getValue(left))
                    }.then(newest))
            }
            else -> entries.sortedWith(newest)
        }
    }
}

internal val materialFormats = listOf("Фото", "Видео", "Reels", "Карусель", "Статья", "Документ", "Скан", "Ссылка", "Текст")
internal data class FormatFacetOrder(val primary: List<String>, val hidden: List<String>)

internal fun formatFacetOrder(counts: Map<String, Int>, selected: List<String>): FormatFacetOrder {
    // Kotlin's stable sort preserves the canonical format order for equal counts.
    val (primary, hidden) = materialFormats.partition { counts.getOrDefault(it, 0) > 0 || it in selected }
    return FormatFacetOrder(primary.sortedByDescending { counts.getOrDefault(it, 0) }, hidden)
}

internal fun LibraryEntry.filterFormat(): String = when {
    isReel() -> "Reels"
    youtubeVideoId(url) != null -> "Видео"
    else -> format
}
internal const val SortNewest = "Сначала новые"
internal const val SortOldest = "Сначала старые"
internal const val SortTitleAscending = "По названию А–Я"
internal const val SortTitleDescending = "По названию Я–А"
internal val filterSortOptions = listOf(SortNewest, SortOldest, SortTitleAscending, SortTitleDescending)
internal const val FilterWithNote = "С заметкой"
internal const val FilterWithoutNote = "Без заметки"
internal enum class FilterTagMatch { Any, All }

@Composable
internal fun FilterOption(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(modifier.defaultMinSize(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget)
        .selectable(active, role = Role.RadioButton, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, Modifier.padding(vertical = 3.dp)
            .background(if (active) HubPalette.Selected else HubPalette.Surface, shape)
            .border(1.dp, if (active) HubPalette.Accent else HubPalette.Border, shape)
            .padding(horizontal = 11.dp, vertical = 7.dp),
            color = if (active) HubPalette.Accent else HubPalette.Ink,
            style = HubType.Metadata.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            textAlign = TextAlign.Center)
    }
}
