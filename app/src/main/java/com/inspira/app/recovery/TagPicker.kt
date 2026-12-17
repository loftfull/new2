package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val SelectedTagColors = listOf(TopicColor.Blue, TopicColor.Violet, TopicColor.Green, TopicColor.Amber, TopicColor.Rose)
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
            val color = SelectedTagColors[tagKey(tag).hashCode().mod(SelectedTagColors.size)]
            val shape = RoundedCornerShape(8.dp)
            Box {
                Spacer(Modifier.matchParentSize().padding(vertical = 6.dp).background(color.surface, shape))
                Row(Modifier.padding(start = if (onRename == null) 9.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tag, Modifier.widthIn(min = if (onRename == null) 0.dp else 48.dp, max = 180.dp)
                        .then(if (onRename == null) Modifier else Modifier
                        .heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button) { onRename(tag) }
                        .semantics { contentDescription = "Изменить тег $tag" }
                        .wrapContentHeight(Alignment.CenterVertically).padding(start = 9.dp)),
                        style = HubType.Metadata, color = color.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button) { onRemove(tag) }
                        .semantics { contentDescription = "$removeLabel $tag" }, contentAlignment = Alignment.Center) {
                        Glyph("close", color.ink, 13.dp)
                    }
                }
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
) {
    var limit by rememberSaveable(input) { mutableIntStateOf(TagSuggestionsPage) }
    val focus = remember { FocusRequester() }
    val catalog = remember(suggestions, aliases) { alphabeticalTags(aliases.display(suggestions)) }
    val selectedKeys = remember(tags, aliases) { tags.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) } }
    val query = tagKey(input.substringAfterLast(','))
    val matches = remember(catalog, selectedKeys, query, aliases) {
        catalog.filter { tagKey(it) !in selectedKeys && aliases.matches(it, query) }
    }
    val invalidInput = input != editing && !tagInputCanSave(input)
    val validInput = input.isNotBlank() && !invalidInput
    fun submit(picked: String? = null) {
        onTags(applyTagInput(tags, input, editing, catalog, aliases, picked))
        onInput("")
        onEdit?.invoke(null)
    }
    fun remove(tag: String) {
        onTags(tags - tag)
        if (tag == editing) { onInput(""); onEdit?.invoke(null) }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val shape = RoundedCornerShape(14.dp)
        Column(Modifier.fillMaxWidth().background(HubPalette.Surface, shape).border(1.dp, HubPalette.Border, shape)
            .padding(horizontal = 5.dp, vertical = 3.dp)) {
            SelectedTagChips(tags, ::remove, enabled = enabled, onRename = onEdit?.let { change ->
                { tag -> change(tag); onInput(tag); focus.requestFocus() }
            })
            OutlinedTextField(input, onInput, Modifier.fillMaxWidth().focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    if (!enabled || event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) false
                    else when {
                        event.key == Key.Enter && validInput -> { submit(); true }
                        event.key == Key.Backspace && input.isEmpty() && editing == null && tags.isNotEmpty() -> {
                            remove(tags.last()); true
                        }
                        else -> false
                    }
                }.testTag("tag-picker-input"),
                singleLine = true, enabled = enabled, shape = RoundedCornerShape(10.dp),
                isError = invalidInput,
                supportingText = if (invalidInput) {
                    { Text(if (typedTags(input).isEmpty()) "Введите название тега" else "До $MaxTagLength символов в теге") }
                } else null,
                label = { Text(if (editing == null) "Найти или добавить тег" else "Изменить тег") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (enabled && validInput) submit() }),
                trailingIcon = {
                    HubIcon(if (editing == null) "add" else "check", if (editing == null) "Добавить тег" else "Применить имя тега",
                        { submit() }, enabled = enabled && validInput, glyphSize = 18.dp)
                },
            )
        }
        if (matches.isNotEmpty()) {
            Text("Подсказки", Modifier.padding(start = 2.dp), style = HubType.Metadata, color = HubPalette.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                matches.take(limit).forEach { tag ->
                    OutlinedButton(onClick = { submit(tag) }, enabled = enabled &&
                        typedTags(input.substringBeforeLast(',', "")).none { it.length > MaxTagLength },
                        shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, HubPalette.Border),
                        modifier = Modifier.widthIn(max = 235.dp).heightIn(min = 48.dp).testTag("tag-suggestion-$tag"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        Text(tag, style = HubType.Metadata, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (matches.size > limit) TextButton(onClick = { limit += TagSuggestionsPage }, enabled = enabled) { Text("Показать ещё") }
        }
    }
}
