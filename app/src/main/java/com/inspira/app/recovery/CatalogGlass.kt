package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val catalogFrost = Color(0xFFEDF4FB)
internal val catalogHighlight = Brush.verticalGradient(listOf(Color(0xFF3269A9), Color(0xFF28558B)))
internal val catalogPage = Brush.verticalGradient(listOf(Color(0xFFE4EFFB), catalogFrost, Color(0xFFF5F8FC)))

internal fun Modifier.catalogGlass(
    radius: Dp,
    elevation: Dp = 3.dp,
    tint: Color = Color(0xFFEDF5FE),
    active: Boolean = false,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return shadow(minOf(elevation, 1.5.dp), shape,
        ambientColor = Color(0x2438495E), spotColor = Color(0x2838495E))
        .clip(shape)
        .background(if (active) catalogHighlight else Brush.verticalGradient(listOf(Color(0xA8FFFFFF), tint.copy(alpha = .65f))))
        .border(1.dp, if (active) Color(0xFFB9DCFF) else Color(0xE9FFFFFF), shape)
}

internal fun Modifier.catalogSelectionGlass(): Modifier {
    val shape = RoundedCornerShape(20.dp)
    return background(Brush.verticalGradient(listOf(Color(0xFFF6FAFF), Color(0xFFD8E8FB))), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color(0xFF8DAED1), Color(0xFF6D96BF))), shape)
}

@Composable
internal fun CatalogPill(
    text: String,
    icon: String? = null,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    description: String? = null,
    hitHeight: Dp = 48.dp,
    onClick: () -> Unit,
) {
    val ink = if (active) Color.White else HubPalette.Ink
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = hitHeight).clickable(role = Role.Button, onClick = onClick)
        .semantics {
            selected = active
            if (description != null) contentDescription = description
        }, contentAlignment = Alignment.Center) {
        Row(Modifier.catalogGlass(22.dp, 2.dp, active = active).heightIn(min = 29.dp)
            .padding(horizontal = 7.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, ink, 15.dp)
            Text(text, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
                color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun CatalogIconPill(icon: String, label: String, tag: String? = null,
    width: Dp = 48.dp, height: Dp = 48.dp, onClick: () -> Unit) {
    Box(Modifier.size(width, height).clickable(role = Role.Button, onClick = onClick)
        .then(if (tag == null) Modifier else Modifier.testTag(tag))
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp, 29.dp).catalogGlass(20.dp, 2.dp), contentAlignment = Alignment.Center) {
            Glyph(icon, HubPalette.Ink, 16.dp)
        }
    }
}

@Composable
internal fun CatalogBareIcon(
    icon: String, label: String, active: Boolean = false, width: Dp = 48.dp,
    tag: String? = null, height: Dp = 48.dp, glyphSize: Dp = 19.dp,
    glyphEndInset: Dp? = null, layoutChoice: Boolean = false, actionLabel: String? = null,
    accessibilityState: String? = null, onClick: () -> Unit,
) {
    val action = if (layoutChoice) Modifier.selectable(active, interactionSource = null, indication = null,
        role = Role.RadioButton, onClick = onClick)
    else Modifier.clickable(interactionSource = null, indication = null, role = Role.Button,
        onClickLabel = actionLabel, onClick = onClick)
    Box(Modifier.size(width, height)
        .then(action)
        .semantics {
            contentDescription = label
            if (accessibilityState != null) stateDescription = accessibilityState
        }
        .then(if (tag == null) Modifier else Modifier.testTag(tag)), contentAlignment = Alignment.Center) {
        Box(if (glyphEndInset == null) Modifier else Modifier.align(Alignment.CenterEnd).padding(end = glyphEndInset)) {
            Glyph(icon, if (active) HubPalette.Accent else HubPalette.Ink, glyphSize, active = active)
        }
        if (active) Spacer(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(12.dp, 2.dp)
            .background(HubPalette.Accent, RoundedCornerShape(1.dp)))
    }
}

@Composable
internal fun CatalogMoreMenu(
    label: String, expanded: Boolean, onExpanded: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Box {
        CatalogBareIcon("more", label, glyphSize = 16.dp, glyphEndInset = 8.dp) { onExpanded(true) }
        DropdownMenu(expanded, { onExpanded(false) }, content = content)
    }
}

@Composable
internal fun CatalogLayoutBar(
    columns: Int, feedView: Boolean, activeFilterCount: Int, onFilters: () -> Unit, onLayoutSelect: (Int, Boolean) -> Unit,
) {
    val selectedLayout = CatalogLayout.selected(columns, feedView)
    Row(Modifier.fillMaxWidth().testTag("catalog-layout-bar"), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("catalog-layout-modes").horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            for (layout in CatalogLayout.entries) {
                val feed = layout == CatalogLayout.Feed
                val tag = when (layout) {
                    CatalogLayout.Feed -> "catalog-mode-0"
                    CatalogLayout.Automatic -> "catalog-mode-auto"
                    CatalogLayout.Project -> "catalog-mode-project"
                    else -> "catalog-mode-${layout.columns}"
                }
                val requester = remember { BringIntoViewRequester() }
                val active = layout == selectedLayout
                LaunchedEffect(active) {
                    if (active) {
                        withFrameNanos { }
                        requester.bringIntoView()
                    }
                }
                Box(Modifier.bringIntoViewRequester(requester)) {
                    CatalogBareIcon(layout.icon, layout.label, active, tag = tag, layoutChoice = true) {
                        onLayoutSelect(if (feed) columns else layout.columns, feed)
                    }
                }
            }
        }
        Box {
            CatalogBareIcon("filter", "Фильтры", active = activeFilterCount > 0, tag = "catalog-filter",
                accessibilityState = if (activeFilterCount > 0) "Применено фильтров: $activeFilterCount" else null,
                onClick = onFilters)
            if (activeFilterCount > 0) Text(activeFilterCount.toString(),
                Modifier.align(Alignment.TopEnd).padding(top = 3.dp).testTag("active-filter-count")
                    .background(HubPalette.Accent, androidx.compose.foundation.shape.CircleShape)
                    .padding(horizontal = 4.dp).clearAndSetSemantics {},
                color = Color.White, fontSize = 8.sp, lineHeight = 10.sp)
        }
    }
}

@Composable
internal fun CatalogLayoutOptions(layout: CatalogLayout, singleColumn: Boolean, onChooseLayout: () -> Unit, modifier: Modifier) {
    val adapted = singleColumn && layout in setOf(CatalogLayout.TwoColumns, CatalogLayout.ThreeColumns, CatalogLayout.Automatic)
    val description = if (adapted) "Вид каталога: один столбец при крупном шрифте" else "Вид каталога: ${layout.label}"
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button,
        onClickLabel = "Открыть варианты отображения и Reels", onClick = onChooseLayout)
        .testTag("catalog-layout-trigger").semantics { contentDescription = description },
        contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.padding(start = 4.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(layout.label, Modifier.weight(1f, fill = false), color = HubPalette.Muted,
                fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph("down", HubPalette.Muted, 12.dp)
        }
    }
}

@Composable
internal fun CatalogIndexSheet(
    title: String,
    allLabel: String,
    choices: List<Pair<String, Int>>,
    selected: String?,
    onClose: () -> Unit,
    labelFor: (String) -> String = { it },
    allCount: Int,
    leading: @Composable (String?) -> Unit,
    onEdit: ((String) -> Unit)? = null,
    onCreate: (() -> Unit)? = null,
    selectedKeys: List<String>? = null,
    onSelect: (String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    RecoverySheet(onDismiss = onClose, containerColor = catalogFrost) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
            RecoverySheetHeader(title, "Закрыть $title", onClose)
            HubSearchField(query, { query = it.take(100) }, "Найти", modifier = Modifier.testTag("catalog-index-search"))
            if (onCreate != null) CatalogPill("Новая тема", "add", onClick = onCreate)
            val matching = choices.filter { (key, _) ->
                key.contains(query.trim(), ignoreCase = true) || labelFor(key).contains(query.trim(), ignoreCase = true)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp)
                .then(if (selectedKeys == null) Modifier.selectableGroup() else Modifier),
                contentPadding = PaddingValues(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (selectedKeys != null || query.isBlank()) item {
                    CatalogIndexRow(allLabel, allCount, selectedKeys?.isEmpty() ?: (selected == null), { leading(null) },
                        multiple = selectedKeys != null,
                        onEdit = onEdit?.let { edit -> { edit(ALL_TOPICS_COVER) } }) { onSelect(null) }
                }
                items(matching, key = { it.first }) { (key, count) ->
                    CatalogIndexRow(labelFor(key), count, selectedKeys?.contains(key) ?: (key == selected), { leading(key) },
                        multiple = selectedKeys != null,
                        onEdit = onEdit?.let { edit -> { edit(key) } }) { onSelect(key) }
                }
                if (query.isNotBlank() && matching.isEmpty()) item {
                    Text("Ничего не найдено", Modifier.padding(12.dp), color = HubPalette.Muted)
                }
            }
            if (selectedKeys != null) Button(onClick = onClose,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("catalog-sources-done")) {
                Text("Готово")
            }
        }
    }
}

@Composable
private fun CatalogIndexRow(
    label: String, count: Int, active: Boolean, leading: @Composable () -> Unit,
    multiple: Boolean = false, onEdit: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(11.dp))
        .background(if (active) HubPalette.Soft else HubPalette.Surface.copy(alpha = .65f))
        .selectable(active, role = if (multiple) Role.Button else Role.RadioButton, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { leading() }
        Column(Modifier.weight(1f)) {
            Text(label, color = HubPalette.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(materialCount(count), color = HubPalette.Muted, fontSize = 12.sp)
        }
        if (active) Glyph("check", HubPalette.Accent, 17.dp)
        if (onEdit != null) HubIcon("edit", "Оформление темы $label", onEdit, glyphSize = 17.dp)
    }
}

@Composable
internal fun CatalogTopicNameSheet(
    existing: List<String>,
    onClose: () -> Unit,
    busy: Boolean,
    error: String?,
    onSave: (String, TopicCoverPreset?, android.net.Uri?) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var chosenCover by rememberSaveable { mutableStateOf<TopicCoverPreset?>(null) }
    var photoUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            photoUri = uri
            chosenCover = null
        }
    }
    val clean = name.trim().replace(Regex("\\s+"), " ")
    val exists = listOf("Без темы", "Все темы").any { it.equals(clean, ignoreCase = true) } || existing.any { it.equals(clean, ignoreCase = true) }
    RecoverySheet(onDismiss = onClose, busy = busy, containerColor = catalogFrost, sheetMaxWidth = 840.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
            RecoverySheetHeader("Новая тема", "Закрыть создание темы", onClose, busy)
            OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Название темы") },
                enabled = !busy, minLines = 1, maxLines = 3, isError = exists,
                supportingText = if (exists) ({ Text("Тема уже существует") }) else null)
            OutlinedButton(onClick = { pick.launch(arrayOf("image/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (photoUri == null) "Выбрать изображение" else "Заменить изображение")
            }
            if (photoUri != null) TextButton(onClick = { photoUri = null }, enabled = !busy) {
                Text("Сбросить изображение")
            }
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Body) }
            Text("Готовые темы", Modifier.padding(top = 10.dp, bottom = 3.dp), style = HubType.Section)
            TopicCoverGrid(chosenCover, Modifier.weight(1f, fill = false).heightIn(max = 430.dp)) { preset ->
                if (!busy) {
                    photoUri = null
                    chosenCover = preset
                    if (name.isBlank() || TopicCoverPreset.entries.any { it.label == name }) name = preset.label
                }
            }
            Button(onClick = { onSave(clean, chosenCover, photoUri) }, enabled = !busy && clean.isNotBlank() && !exists,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Создать тему") }
            Spacer(Modifier.height(8.dp))
        }
    }
}
