package com.inspira.app.recovery

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val TagSuggestionsPage = 12
private const val MaxTagLength = 80
private const val RelevantTagLimit = 5
private val tagSpaces = Regex("\\s+")
private val hashtagSeparators = Regex("[_\\s]+")
private fun pickerTagKey(tag: String): String = tagKey(tag).replace(tagSpaces, " ")
private fun TagAliases.pickerIdentity(tag: String): String = pickerTagKey(canonical(tag))
private fun TagAliases.matchesPickerTag(tag: String, query: String): Boolean =
    matches(tag, query) || pickerIdentity(tag).contains(pickerTagKey(query))
private fun typedTags(input: String, editing: String? = null) =
    cleanTags(if (input == editing) listOf(input) else input.split(',').map { it.trim().replace(tagSpaces, " ") })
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
    fun identity(label: String) = aliases.pickerIdentity(label)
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
    val legacy: List<String> = emptyList(),
    val contextual: List<String> = emptyList(),
)

internal enum class TagSuggestionOrigin(val title: String) {
    Contextual("По теме и подразделу"), Ai("Рекомендации AI"), Local("Локальные рекомендации"), Legacy("Ранее добавленные"),
    Recent("Недавние теги"), Catalog("Каталог тегов"),
}

internal data class TagSuggestionGroup(val origin: TagSuggestionOrigin, val tags: List<String>)

internal fun tagSuggestionGroups(
    selected: List<String>,
    catalog: List<String>,
    sources: TagSuggestionSources,
    aliases: TagAliases,
    query: String,
    displayedHashtags: List<String> = emptyList(),
): List<TagSuggestionGroup> {
    val seen = selected.mapTo(hashSetOf(), aliases::pickerIdentity)
    val matches = tagKey(query)
    val userTags = alphabeticalTags(aliases.display(catalog))
    displayedHashtags.mapTo(seen) { aliases.pickerIdentity(matchingHashtagTag(it, userTags, aliases) ?: it) }
    val userTagsByKey = userTags.associateBy(aliases::pickerIdentity)
    val recommendations = listOf(
        TagSuggestionOrigin.Ai to sources.ai,
        TagSuggestionOrigin.Local to sources.local,
    ).flatMap { (origin, candidates) ->
        aliases.display(candidates.filter(::isImportSemanticTag)).filter(::isImportSemanticTag)
            .map { origin to (userTagsByKey[aliases.pickerIdentity(it)] ?: it) }
    }.distinctBy { aliases.pickerIdentity(it.second) }
        .filter { (_, label) -> aliases.pickerIdentity(label) !in seen && aliases.matchesPickerTag(label, matches) }
        .sortedBy { (_, label) -> aliases.pickerIdentity(label) !in userTagsByKey }
        .take(RelevantTagLimit)
        .groupBy({ it.first }, { it.second })
    return listOf(
        TagSuggestionOrigin.Contextual to sources.contextual,
        TagSuggestionOrigin.Ai to recommendations[TagSuggestionOrigin.Ai].orEmpty(),
        TagSuggestionOrigin.Local to recommendations[TagSuggestionOrigin.Local].orEmpty(),
        TagSuggestionOrigin.Legacy to sources.legacy,
        TagSuggestionOrigin.Recent to sources.recent,
        TagSuggestionOrigin.Catalog to userTags,
    ).mapNotNull { (origin, candidates) ->
        val tags = aliases.display(candidates).filter { aliases.matchesPickerTag(it, matches) && seen.add(aliases.pickerIdentity(it)) }
        tags.takeIf { it.isNotEmpty() }?.let { TagSuggestionGroup(origin, it) }
    }
}

/** Keep the author's spelling when rendering source hashtags. */
internal fun visibleSourceHashtags(hashtags: List<String>, query: String): List<String> =
    cleanTags(hashtags).filter { tagKey(it).contains(tagKey(query)) }.map { "#$it" }

internal fun matchingHashtagTag(hashtag: String, catalog: List<String>, aliases: TagAliases): String? {
    val label = aliases.canonical(hashtag.removePrefix("#"))
    val key = tagKey(label)
    val readableKey = key.replace(hashtagSeparators, " ")
    val names = aliases.display(catalog)
    return names.firstOrNull { tagKey(it) == key }
        ?: names.singleOrNull { tagKey(it).replace(hashtagSeparators, " ") == readableKey }
}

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
    trailingGlyph: String = "close",
    count: Int? = null,
    fitLabel: Boolean = false,
) {
    val shape = RoundedCornerShape(HubDimensions.FieldRadius)
    val ink by animateColorAsState(if (picked) HubPalette.Accent else HubPalette.Ink,
        tween(SelectionMotionMs), label = "Tag text")
    val fill by animateColorAsState(if (picked) HubPalette.AccentSoft else HubPalette.Surface,
        tween(SelectionMotionMs), label = "Tag surface")
    val border by animateColorAsState(if (picked) HubPalette.Accent else HubPalette.Border,
        tween(SelectionMotionMs), label = "Tag border")
    val fitText = fitLabel || count != null
    Box(modifier.widthIn(max = 238.dp).sizeIn(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget)
        .then(if (onClick != null && onRemove == null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick)
            .semantics { selected = picked } else Modifier)
        .then(if (fitText) Modifier.semantics {
            contentDescription = tag
            selected = picked
            if (count != null) stateDescription = materialCount(count)
        } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().padding(vertical = 7.dp).background(fill, shape).border(1.dp, border, shape))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (picked) Box(Modifier.padding(start = 9.dp).size(14.dp), contentAlignment = Alignment.Center) {
                Glyph("check", ink, 14.dp)
            }
            Box(
                Modifier.weight(1f, fill = false).heightIn(min = HubDimensions.TouchTarget)
                    .then(if (onClick != null && onRemove != null)
                    Modifier.widthIn(min = HubDimensions.TouchTarget).clickable(enabled, role = Role.Button, onClick = onClick)
                        .semantics {
                            if (rename) contentDescription = "Изменить тег $tag"
                            if (picked) selected = true
                        }
                    else Modifier).padding(start = if (picked) 4.dp else 9.dp, end = if (onRemove == null) 9.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (fitText) {
                    BasicText(tag, Modifier.clearAndSetSemantics {}, style = HubType.Metadata.copy(color = ink),
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = HubType.Metadata.fontSize,
                            stepSize = .5.sp))
                } else {
                    Text(tag, style = HubType.Metadata, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = if (picked && onClick == null) Modifier.semantics { stateDescription = "Выбран" } else Modifier)
                }
            }
            if (count != null) {
                Text(count.toString(), Modifier.padding(start = 2.dp, end = 9.dp).clearAndSetSemantics {},
                    color = if (picked) ink else HubPalette.Muted,
                    style = HubType.Metadata.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false)
            }
            if (onRemove != null) {
                Box(
                    Modifier.size(HubDimensions.TouchTarget).clickable(enabled, role = Role.Button, onClick = onRemove)
                        .semantics { contentDescription = "$removeLabel $tag" },
                    contentAlignment = Alignment.Center,
                ) { Glyph(trailingGlyph, ink, 14.dp) }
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
            key(tagKey(tag)) {
                TagChip(tag, modifier = Modifier.captureFade(tag), picked = true, enabled = enabled,
                    onClick = onRename?.let { { it(tag) } }, onRemove = { onRemove(tag) },
                    removeLabel = removeLabel, rename = onRename != null)
            }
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
    dismissedHashtags: Set<String> = emptySet(),
    onDismissHashtag: ((String) -> Unit)? = null,
    captureMode: Boolean = false,
) {
    var catalogOpen by rememberSaveable { mutableStateOf(false) }
    var hashtagLimit by rememberSaveable { mutableIntStateOf(TagSuggestionsPage) }
    var localEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var editedHashtag by rememberSaveable { mutableStateOf<String?>(null) }
    var mappingHashtag by rememberSaveable { mutableStateOf<String?>(null) }
    var localDismissedHashtags by rememberSaveable(sources.hashtags) { mutableStateOf(emptyList<String>()) }
    val editingTag = if (onEdit == null) localEditing else editing
    val editingCandidate = editedHashtag != null
    val focus = remember { FocusRequester() }
    val query = input.substringAfterLast(',')
    var limit by rememberSaveable(query) { mutableIntStateOf(TagSuggestionsPage) }
    val catalog = remember(suggestions, aliases) { aliases.display(suggestions) }
    val displaySelected = remember(tags, aliases) { tags.distinctBy(aliases::pickerIdentity) }
    val selectedKeys = remember(displaySelected, aliases) { displaySelected.mapTo(hashSetOf(), aliases::pickerIdentity) }
    val hashtags = visibleSourceHashtags(sources.hashtags, query).filter { hashtag ->
        val identity = aliases.pickerIdentity(matchingHashtagTag(hashtag, catalog, aliases) ?: hashtag)
        tagKey(hashtag) !in dismissedHashtags && tagKey(hashtag) !in localDismissedHashtags && identity !in selectedKeys
    }.let { visible ->
        if (captureMode) visible.distinctBy { aliases.pickerIdentity(matchingHashtagTag(it, catalog, aliases) ?: it) }
        else visible
    }
    val groups = remember(tags, suggestions, sources, aliases, query, mappingHashtag, captureMode, hashtags, hashtagLimit) {
        if (mappingHashtag == null) tagSuggestionGroups(tags, suggestions, sources, aliases, query,
            hashtags.take(hashtagLimit).takeIf { captureMode }.orEmpty())
        else tagSuggestionGroups(emptyList(), suggestions, TagSuggestionSources(), aliases, query)
    }
    val invalidInput = input != editingTag && !tagInputCanSave(input)
    val validInput = input.isNotBlank() && !invalidInput
    fun setEdit(tag: String?) {
        if (onEdit == null) localEditing = tag else onEdit(tag)
    }
    fun dismissHashtag(tag: String) {
        val key = tagKey(tag)
        if (onDismissHashtag == null) localDismissedHashtags = localDismissedHashtags + key else onDismissHashtag(key)
    }
    fun resetInput() {
        onInput("")
        setEdit(null)
        editedHashtag = null
        mappingHashtag = null
    }
    fun submit(picked: String? = null) {
        val revised = applyTagInput(tags, if (mappingHashtag == null) input else "", editingTag, catalog, aliases, picked)
        (editedHashtag ?: mappingHashtag)?.takeIf { revised != tags || mappingHashtag != null && picked != null }
            ?.let(::dismissHashtag)
        onTags(revised)
        resetInput()
    }
    fun remove(tag: String) {
        val identity = aliases.pickerIdentity(tag)
        onTags(tags.filterNot { aliases.pickerIdentity(it) == identity })
        if (tag == editingTag) resetInput()
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val fieldLabel = when {
            mappingHashtag != null -> "Найти существующий тег"
            editingCandidate -> "Исправить хештег"
            editingTag != null -> "Изменить тег"
            else -> "Найти или создать тег"
        }
        HubSearchField(input, onInput, fieldLabel,
            modifier = Modifier.focusRequester(focus).onPreviewKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) false
                else when {
                    event.key == Key.Enter && validInput && mappingHashtag == null -> { submit(); true }
                    event.key == Key.Backspace && input.isEmpty() && editingTag == null && editedHashtag == null &&
                        mappingHashtag == null && tags.isNotEmpty() -> {
                        remove(tags.last()); true
                    }
                    else -> false
                }
            }.testTag("tag-picker-input"), enabled = enabled, invalid = invalidInput, imeAction = ImeAction.Done,
            onSearch = { if (enabled && validInput && mappingHashtag == null) submit() },
            trailingAction = {
                val confirmingEdit = editingTag != null || editingCandidate
                if (mappingHashtag == null) HubIcon(if (confirmingEdit) "check" else "add",
                    if (confirmingEdit) "Применить имя тега" else "Добавить тег",
                    { submit() }, enabled = enabled && validInput, glyphSize = 18.dp)
            })
        if (mappingHashtag != null || editingCandidate) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(mappingHashtag ?: editedHashtag.orEmpty(), Modifier.weight(1f), style = HubType.Metadata,
                    color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = ::resetInput, enabled = enabled) { Text("Отмена") }
            }
        }
        if (invalidInput) Text(
            if (typedTags(input).isEmpty()) "Введите название тега" else "До $MaxTagLength символов в теге",
            style = HubType.Metadata, color = HubPalette.Danger,
        )
        if (!captureMode || displaySelected.isNotEmpty()) {
            Text(if (captureMode) "Будут сохранены · ${displaySelected.size}" else "Выбрано · ${displaySelected.size}",
                style = HubType.CardTitle, modifier = Modifier.testTag("tag-selected-group").semantics { heading() })
        }
        SelectedTagChips(displaySelected, ::remove, enabled = enabled, onRename = { tag ->
            resetInput(); setEdit(tag); onInput(tag); focus.requestFocus()
        })
        if (mappingHashtag == null && !editingCandidate && hashtags.isNotEmpty()) {
            Text("Хештеги публикации", style = HubType.CardTitle, modifier = Modifier.semantics { heading() })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                hashtags.take(hashtagLimit).forEach { hashtag ->
                    val matching = matchingHashtagTag(hashtag, catalog, aliases)
                    SourceHashtagChip(hashtag, enabled = enabled, canMap = catalog.isNotEmpty(),
                        selectable = matching != null || hashtag.length <= MaxTagLength + 1,
                        onSelect = { onTags(applyTagInput(tags, "", suggestions = catalog, aliases = aliases,
                            picked = matching ?: hashtag.removePrefix("#"))) },
                        onDismiss = { dismissHashtag(hashtag) },
                        onEdit = { setEdit(null); editedHashtag = hashtag; onInput(hashtag.removePrefix("#")); focus.requestFocus() },
                        onMap = { setEdit(null); mappingHashtag = hashtag; onInput(""); focus.requestFocus() })
                }
            }
            if (hashtags.size > hashtagLimit) TextButton(onClick = { hashtagLimit += TagSuggestionsPage }, enabled = enabled) {
                Text("Ещё хештеги")
            }
        }
        for ((origin, labels) in groups) {
            val catalogGroup = origin == TagSuggestionOrigin.Catalog
            if (!catalogGroup && (mappingHashtag != null || editingCandidate)) continue
            if (catalogGroup && !catalogOpen && query.isBlank() && mappingHashtag == null) continue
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
        if (mappingHashtag != null && groups.none { it.origin == TagSuggestionOrigin.Catalog }) {
            Text("Подходящие теги не найдены", style = HubType.Metadata, color = HubPalette.Muted)
        } else if (captureMode && hashtags.isEmpty() && !editingCandidate && mappingHashtag == null &&
            groups.none { it.origin != TagSuggestionOrigin.Catalog || catalogOpen || query.isNotBlank() }) {
            Text(if (query.isBlank()) "Нет рекомендаций" else "Подходящие теги не найдены",
                style = HubType.Metadata, color = HubPalette.Muted)
        }
        if (catalog.isNotEmpty() && query.isBlank() && mappingHashtag == null && !editingCandidate) {
            TextButton(onClick = { catalogOpen = !catalogOpen; limit = TagSuggestionsPage }, enabled = enabled) {
                Text(if (catalogOpen) "Свернуть каталог" else "Все теги")
            }
        }
    }
}

@Composable
private fun SourceHashtagChip(
    hashtag: String, enabled: Boolean, canMap: Boolean, selectable: Boolean, onSelect: () -> Unit,
    onDismiss: () -> Unit, onEdit: () -> Unit, onMap: () -> Unit,
) {
    var actionsOpen by rememberSaveable(hashtag) { mutableStateOf(false) }
    Box {
        TagChip(hashtag, modifier = Modifier.testTag("tag-hashtag-$hashtag"), enabled = enabled, onClick = onSelect.takeIf { selectable },
            onRemove = { actionsOpen = true }, removeLabel = "Действия для", trailingGlyph = "more")
        DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
            DropdownMenuItem(text = { Text("Изменить") }, onClick = { actionsOpen = false; onEdit() })
            DropdownMenuItem(text = { Text("Выбрать существующий тег") }, enabled = canMap,
                onClick = { actionsOpen = false; onMap() })
            DropdownMenuItem(text = { Text("Отклонить") }, onClick = { actionsOpen = false; onDismiss() })
        }
    }
}
