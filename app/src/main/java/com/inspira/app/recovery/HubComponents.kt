package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HubPrimaryButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, busy: Boolean = false, glyph: String? = null) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = HubDimensions.ActionHeight)
        .semantics { if (busy) stateDescription = "Выполняется" }, enabled = enabled && !busy) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Spacer(Modifier.width(HubDimensions.ItemGap))
        } else if (glyph != null) {
            Glyph(glyph, LocalContentColor.current, 20.dp)
            Spacer(Modifier.width(HubDimensions.ItemGap))
        }
        Text(label, style = HubType.CardTitle)
    }
}

@Composable
internal fun HubSelectionRow(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    supporting: String? = null, multiple: Boolean = false, enabled: Boolean = true,
    leading: @Composable (() -> Unit)? = null) {
    val interaction = if (multiple) Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { onClick() }
        else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Row(modifier.fillMaxWidth().heightIn(min = HubDimensions.TouchTarget)
        .clip(RoundedCornerShape(HubDimensions.FieldRadius))
        .background(if (selected) HubPalette.Selected else HubPalette.Surface).then(interaction)
        .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(label, style = HubType.Body, color = if (enabled) HubPalette.Ink else HubPalette.Muted)
            if (!supporting.isNullOrBlank()) Text(supporting, style = HubType.Metadata, color = HubPalette.Muted)
        }
        if (multiple) Checkbox(selected, onCheckedChange = null, enabled = enabled)
        else RadioButton(selected, onClick = null, enabled = enabled)
    }
}

@Composable
internal fun HubTopicRow(name: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    HubSelectionRow(if (name == "Без темы") "Входящие" else name, selected, onClick, enabled = enabled,
        leading = { TopicIllustration(name, 24.dp) })
}

@Composable
internal fun HubCollectionRow(item: LibraryCollection, label: String, entries: Map<String, LibraryEntry>,
    store: LibraryStore, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val cover = remember(item.cover, store) { store.collectionCoverFile(item.cover) }
    val members = remember(item.visibleMembers, entries) {
        item.visibleMembers.take(4).mapNotNull(entries::get)
    }
    HubSelectionRow(label, selected, onClick, multiple = true, enabled = enabled, leading = {
        CollectionArtwork(item.name, item.cover, cover, members, store,
            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
    })
}

@Composable
internal fun HubPageHeader(
    title: String, modifier: Modifier = Modifier,
    back: (() -> Unit)? = null, backLabel: String = "Назад", supporting: String? = null,
    titleSemantics: Modifier = Modifier,
    leading: @Composable (() -> Unit)? = null,
    announceSupporting: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) HubIcon("back", backLabel, back)
        leading?.invoke()
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, titleSemantics.semantics { heading() }, style = HubType.PageTitle,
                color = HubPalette.Ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (supporting != null) Text(supporting, Modifier.semantics {
                if (announceSupporting) liveRegion = LiveRegionMode.Polite
            }, style = HubType.Metadata, color = HubPalette.Muted)
        }
        actions()
    }
}

@Composable
internal fun HubScreenState(
    icon: String, title: String, modifier: Modifier = Modifier, detail: String? = null,
    error: Boolean = false, action: String? = null, onAction: (() -> Unit)? = null,
) {
    val tint = if (error) HubPalette.Danger else HubPalette.Accent
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(HubDimensions.CardRadius))
        .background(HubPalette.Surface).padding(HubDimensions.PagePadding),
        horizontalArrangement = Arrangement.spacedBy(HubDimensions.ItemGap)) {
        Glyph(icon, tint, 22.dp)
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.CardTitle,
                color = if (error) HubPalette.Danger else HubPalette.Ink)
            if (detail != null) Text(detail, style = HubType.Body, color = HubPalette.Muted)
            if (action != null && onAction != null) TextButton(onClick = onAction,
                modifier = Modifier.heightIn(min = HubDimensions.TouchTarget)) { Text(action) }
        }
    }
}

@Composable
internal fun HubLoadingState(label: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = HubType.Metadata,
            color = HubPalette.Muted)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
