package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val TagSuggestionsPage = 12
private const val MaxTagLength = 80
private fun typedTags(input: String, editing: String? = null) =
    cleanTags(if (input == editing) listOf(input) else input.split(','))
internal fun tagInputCanSave(input: String): Boolean =
    input.isBlank() || typedTags(input).let { it.isNotEmpty() && it.all { tag -> tag.length <= MaxTagLength } }

/** Uses the same canonical identity as the catalog, while keeping existing tag labels intact. */
internal fun applyTagInput(
    tags: List<String>, input: String, editing: String? = null,
    suggestions: List<String> = emptyList(), aliases: TagAliases = TagAliases(),
    picked: String? = null,
): List<String> {
    val typed = typedTags(if (picked == null) input else input.substringBeforeLast(',', ""), editing)
    if (picked == null && (typed.isEmpty() || typed.any { it.length > MaxTagLength })) return tags
    if (typed.any { it.length > MaxTagLength }) return tags
    fun identity(label: String) = tagKey(aliases.canonical(label))
    val existing = suggestions.associateBy(::identity)
    val additions = typed.map { tag ->
        if (editing != null && tagKey(tag) == tagKey(editing)) tag
        else existing[identity(tag)] ?: aliases.canonical(tag)
    } + listOfNotNull(picked)
    val revised = tags.toMutableList()
    val index = revised.indexOf(editing)
    if (index >= 0 && picked == null && typed == listOf(editing)) return tags
    if (index >= 0) revised.removeAt(index)
    val seen = revised.mapTo(hashSetOf(), ::identity)
    revised.addAll(if (index >= 0) index else revised.size, additions.filter { seen.add(identity(it)) })
    return revised
}

internal data class TagSuggestionSources(
    val ai: List<String> = emptyList(),
    val local: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val hashtags: List<String> = emptyList(),
    val aiUnavailable: Boolean = false,
    val selectedAi: Boolean = false,
)

internal enum class TagSuggestionOrigin(val title: String) {
    Ai("Рекомендации AI"), Local("Локальные правила"), Recent("Недавние теги"), Catalog("Каталог тегов"),
}

internal data class TagSuggestionGroup(val origin: TagSuggestionOrigin, val tags: List<String>)

internal fun tagSuggestionGroups(
    selected: List<String>,
    catalog: List<String>,
    sources: TagSuggestionSources,
    aliases: TagAliases,
    query: String,
): List<TagSuggestionGroup> {
    val seen = selected.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) }
    val matches = tagKey(query)
    return listOf(
        TagSuggestionOrigin.Ai to sources.ai.filter(::isImportSemanticTag),
        TagSuggestionOrigin.Local to sources.local.filter(::isImportSemanticTag),
        TagSuggestionOrigin.Recent to sources.recent,
        TagSuggestionOrigin.Catalog to alphabeticalTags(aliases.display(catalog)),
    ).mapNotNull { (origin, candidates) ->
        val tags = aliases.display(candidates).filter {
            ((origin != TagSuggestionOrigin.Ai && origin != TagSuggestionOrigin.Local) || isImportSemanticTag(it)) &&
                aliases.matches(it, matches) && seen.add(tagKey(it))
        }
        tags.takeIf { it.isNotEmpty() }?.let { TagSuggestionGroup(origin, it) }
    }
}

/** Source spellings are independent of aliases, and informational chips cannot change selected tags. */
internal fun visibleSourceHashtags(hashtags: List<String>, query: String): List<String> =
    cleanTags(hashtags).filter { tagKey(it).contains(tagKey(query)) }.map { "#$it" }

@Composable
internal fun TagChip(
    tag: String,
    modifier: Modifier = Modifier,
    picked: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    removeLabel: String = "Удалить тег",
    rename: Boolean = false,
) {
    val shape = RoundedCornerShape(HubDimensions.FieldRadius)
    val ink = if (picked) HubPalette.Accent else HubPalette.Ink
    val fill = if (picked) HubPalette.AccentSoft else HubPalette.Surface
    val border = if (picked) HubPalette.Accent else HubPalette.Border
    Box(modifier.widthIn(max = 238.dp).sizeIn(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget)
        .then(if (onClick != null && onRemove == null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick)
            .semantics { selected = picked } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().padding(vertical = 7.dp).background(fill, shape).border(1.dp, border, shape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f, fill = false).heightIn(min = HubDimensions.TouchTarget)
                    .then(if (onClick != null && onRemove != null)
                    Modifier.widthIn(min = HubDimensions.TouchTarget).clickable(enabled, role = Role.Button, onClick = onClick)
                        .semantics { if (rename) contentDescription = "Изменить тег $tag" }
                    else Modifier).padding(start = 9.dp, end = if (onRemove == null) 9.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(tag, style = HubType.Metadata, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onRemove != null) {
                Box(
                    Modifier.size(HubDimensions.TouchTarget).clickable(enabled, role = Role.Button, onClick = onRemove)
                        .semantics { contentDescription = "$removeLabel $tag" },
                    contentAlignment = Alignment.Center,
                ) { Glyph("close", ink, 14.dp) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectedTagChips(
    tags: List<String>, onRemove: (String) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, onRename: ((String) -> Unit)? = null, removeLabel: String = "Удалить тег",
) {
    if (tags.isEmpty()) return
    val ordered = remember(tags) { alphabeticalTags(tags) }
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        ordered.forEach { tag ->
            TagChip(tag, picked = true, enabled = enabled, onClick = onRename?.let { { it(tag) } },
                onRemove = { onRemove(tag) }, removeLabel = removeLabel, rename = onRename != null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagPicker(
    tags: List<String>, onTags: (List<String>) -> Unit,
    input: String, onInput: (String) -> Unit,
    suggestions: List<String>, aliases: TagAliases, enabled: Boolean,
    modifier: Modifier = Modifier, editing: String? = null, onEdit: ((String?) -> Unit)? = null,
    sources: TagSuggestionSources = TagSuggestionSources(),
) {
    var limit by rememberSaveable(input) { mutableIntStateOf(TagSuggestionsPage) }
    val focus = remember { FocusRequester() }
    val query = input.substringAfterLast(',')
    val catalog = remember(suggestions, sources, aliases) {
        aliases.display(suggestions + sources.ai + sources.local + sources.recent)
    }
    val groups = remember(tags, suggestions, sources, aliases, query) {
        tagSuggestionGroups(tags, suggestions, sources, aliases, query)
    }
    val hashtags = remember(sources.hashtags, query) { visibleSourceHashtags(sources.hashtags, query) }
    val displaySelected = remember(tags, aliases) { tags.distinctBy { tagKey(aliases.canonical(it)) } }
    val invalidInput = input != editing && !tagInputCanSave(input)
    val validInput = input.isNotBlank() && !invalidInput
    fun submit(picked: String? = null) {
        onTags(applyTagInput(tags, input, editing, catalog, aliases, picked))
        onInput("")
        onEdit?.invoke(null)
    }
    fun remove(tag: String) {
        val identity = tagKey(aliases.canonical(tag))
        onTags(tags.filterNot { tagKey(aliases.canonical(it)) == identity })
        if (tag == editing) { onInput(""); onEdit?.invoke(null) }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HubSearchField(input, onInput, if (editing == null) "Найти или создать тег" else "Изменить тег",
            modifier = Modifier.focusRequester(focus).onPreviewKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) false
                else when {
                    event.key == Key.Enter && validInput -> { submit(); true }
                    event.key == Key.Backspace && input.isEmpty() && editing == null && tags.isNotEmpty() -> {
                        remove(tags.last()); true
                    }
                    else -> false
                }
            }.testTag("tag-picker-input"), enabled = enabled, invalid = invalidInput, imeAction = ImeAction.Done,
            onSearch = { if (enabled && validInput) submit() },
            trailingAction = {
                HubIcon(if (editing == null) "add" else "check", if (editing == null) "Добавить тег" else "Применить имя тега",
                    { submit() }, enabled = enabled && validInput, glyphSize = 18.dp)
            })
        if (invalidInput) Text(
            if (typedTags(input).isEmpty()) "Введите название тега" else "До $MaxTagLength символов в теге",
            style = HubType.Metadata, color = HubPalette.Danger,
        )
        Text("Выбрано · ${displaySelected.size}${if (sources.selectedAi && displaySelected.isNotEmpty()) " · AI" else ""}",
            style = HubType.CardTitle, modifier = Modifier.testTag("tag-selected-group").semantics { heading() })
        SelectedTagChips(displaySelected, ::remove, enabled = enabled, onRename = onEdit?.let { change ->
            { tag -> change(tag); onInput(tag); focus.requestFocus() }
        })
        if (sources.aiUnavailable) Text("AI недоступен", style = HubType.Metadata, color = HubPalette.Muted)
        for ((origin, labels) in groups) {
            val catalogGroup = origin == TagSuggestionOrigin.Catalog
            Text(origin.title, style = HubType.CardTitle, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                labels.take(if (catalogGroup) limit else TagSuggestionsPage).forEach { tag ->
                    TagChip(tag, modifier = Modifier.testTag("tag-suggestion-$tag"), enabled = enabled &&
                        typedTags(input.substringBeforeLast(',', "")).none { it.length > MaxTagLength },
                        onClick = { submit(tag) })
                }
            }
            if (catalogGroup && labels.size > limit) {
                TextButton(onClick = { limit += TagSuggestionsPage }, enabled = enabled) { Text("Показать ещё") }
            }
        }
        if (hashtags.isNotEmpty()) {
            Text("Хештеги публикации", style = HubType.CardTitle, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                hashtags.forEach { TagChip(it) }
            }
        }
    }
}
