package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URI
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun materialCount(n:Int):String {
    val word=when {n%100 in 11..14->"материалов";n%10==1->"материал";n%10 in 2..4->"материала";else->"материалов"}
    return "$n $word"
}
internal fun foundMaterials(n:Int):String=(if(n%10==1&&n%100!=11)"Найден "else"Найдено ")+materialCount(n)
@Composable internal fun Glyph(kind:String,color:Color=HubPalette.Ink,size:Dp=20.dp) {
    Canvas(Modifier.size(size)) {
        scale(this.size.width/24f,this.size.height/24f,pivot=Offset.Zero) {
            val s=Stroke(1.6f)
            fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(color,Offset(x,y),Offset(a,b),1.6f)
            when(kind) {
                "search"->{drawCircle(color,7f,Offset(10f,10f),style=s);line(15f,15f,22f,22f)}
                "close"->{line(5f,5f,19f,19f);line(19f,5f,5f,19f)}
                "link"->{line(5f,7f,11f,7f);line(5f,17f,11f,17f);line(5f,7f,5f,17f);line(13f,7f,19f,7f);line(13f,17f,19f,17f);line(19f,7f,19f,17f);line(8f,12f,16f,12f)}
                "add"->{line(12f,3f,12f,21f);line(3f,12f,21f,12f)}
                "pin" -> {
                    val head = Path().apply {
                        moveTo(10f, 3f); lineTo(18f, 7f); lineTo(16f, 9f); lineTo(15f, 13f)
                        lineTo(15f, 16f); lineTo(7f, 12f); lineTo(10f, 10f); lineTo(12f, 6f); close()
                    }
                    drawPath(head, color, style = s)
                    line(11f, 14f, 7f, 21f)
                }
                "more"->{for(y in listOf(5f,12f,19f))drawCircle(color,1.5f,Offset(12f,y))}
                "menu" -> { line(3f, 6f, 21f, 6f); line(3f, 12f, 17f, 12f); line(3f, 18f, 21f, 18f) }
                "sort" -> {
                    line(7f, 3f, 7f, 21f); line(3f, 7f, 7f, 3f); line(7f, 3f, 11f, 7f)
                    line(17f, 3f, 17f, 21f); line(13f, 17f, 17f, 21f); line(17f, 21f, 21f, 17f)
                }
                "text" -> { line(4f, 5f, 20f, 5f); line(12f, 5f, 12f, 20f); line(8f, 20f, 16f, 20f) }
                "document" -> {
                    val outline = Path().apply {
                        moveTo(5f, 2f); lineTo(14f, 2f); lineTo(20f, 8f); lineTo(20f, 22f); lineTo(5f, 22f); close()
                    }
                    drawPath(outline, color, style = s)
                    line(14f, 2f, 14f, 8f); line(14f, 8f, 20f, 8f); line(8f, 13f, 17f, 13f); line(8f, 17f, 17f, 17f)
                }
                "back"->{line(16f,3f,7f,12f);line(7f,12f,16f,21f)}
                "next"->{line(8f,3f,17f,12f);line(17f,12f,8f,21f)}
                "check"->{line(4f,12f,10f,18f);line(10f,18f,21f,6f)}
                "clock" -> { drawCircle(color, 8.5f, Offset(12f, 12f), style = s); line(12f, 6f, 12f, 12f); line(12f, 12f, 16f, 14f) }
                "stack" -> { drawRect(color, Offset(6f, 4f), Size(14f, 13f), style = s); line(3f, 7f, 3f, 20f); line(3f, 20f, 16f, 20f) }
                "download" -> {
                    line(12f, 3f, 12f, 15f); line(7f, 10f, 12f, 15f); line(12f, 15f, 17f, 10f)
                    line(5f, 15f, 5f, 21f); line(5f, 21f, 19f, 21f); line(19f, 21f, 19f, 15f)
                }
                "share" -> {
                    line(7f, 11f, 16f, 6f); line(7f, 13f, 16f, 18f)
                    for ((x, y) in listOf(5f to 12f, 18f to 5f, 18f to 19f))
                        drawCircle(color, 2.5f, Offset(x, y), style = s)
                }
                "down", "up" -> {
                    val outer = if (kind == "down") 9f else 15f
                    line(5f, outer, 12f, 24f - outer)
                    line(12f, 24f - outer, 19f, outer)
                }
                "calendar" -> {
                    drawRect(color, Offset(3f, 5f), Size(18f, 16f), style = s)
                    line(7f, 2f, 7f, 7f); line(17f, 2f, 17f, 7f); line(3f, 10f, 21f, 10f)
                }
                "edit" -> {
                    val pencil = Path().apply {
                        moveTo(4f, 16f); lineTo(16f, 4f); lineTo(20f, 8f)
                        lineTo(8f, 20f); lineTo(4f, 20f); close()
                    }
                    drawPath(pencil, color, style = s)
                }
                "crop" -> {
                    line(6f, 2f, 6f, 18f); line(6f, 18f, 22f, 18f)
                    line(2f, 6f, 18f, 6f); line(18f, 6f, 18f, 22f)
                }
                "mirror" -> {
                    line(12f, 3f, 12f, 21f)
                    line(3f, 18f, 8f, 6f); line(8f, 6f, 8f, 18f); line(8f, 18f, 3f, 18f)
                    line(21f, 18f, 16f, 6f); line(16f, 6f, 16f, 18f); line(16f, 18f, 21f, 18f)
                }
                "fullscreen" -> {
                    for (x in listOf(4f, 20f)) for (y in listOf(4f, 20f)) {
                        line(x, y, x + if (x < 12f) 5f else -5f, y)
                        line(x, y, x, y + if (y < 12f) 5f else -5f)
                    }
                }
                "fullscreen-exit" -> {
                    for (x in listOf(9f, 15f)) for (y in listOf(9f, 15f)) {
                        line(x, y, x + if (x < 12f) -5f else 5f, y)
                        line(x, y, x, y + if (y < 12f) -5f else 5f)
                    }
                }
                "frame" -> {
                    drawRect(color, Offset(3f, 7f), Size(18f, 13f), style = s)
                    drawCircle(color, 3.5f, Offset(12f, 13.5f), style = s)
                    line(8f, 4f, 16f, 4f)
                }
                "scan" -> {
                    for (x in listOf(3f, 21f)) for (y in listOf(3f, 21f)) {
                        line(x, y, x + if (x < 12f) 4f else -4f, y)
                        line(x, y, x, y + if (y < 12f) 4f else -4f)
                    }
                    line(7f, 9f, 17f, 9f); line(7f, 13f, 17f, 13f); line(7f, 17f, 13f, 17f)
                }
                "folder"->{val p=Path().apply { moveTo(2f,6f);lineTo(9f,6f);lineTo(12f,9f);lineTo(22f,9f);lineTo(22f,21f);lineTo(2f,21f);close() };drawPath(p,color,style=s)}
                "tag" -> {
                    val path = Path().apply {
                        moveTo(3f, 4f); lineTo(11f, 4f); lineTo(21f, 14f)
                        lineTo(14f, 21f); lineTo(3f, 11f); close()
                    }
                    drawPath(path, color, style = s)
                    drawCircle(color, 1.4f, Offset(7.5f, 8.5f))
                }
                "home"->{val p=Path().apply{moveTo(2f,11f);lineTo(12f,2f);lineTo(22f,11f);lineTo(22f,22f);lineTo(15f,22f);lineTo(15f,14f);lineTo(9f,14f);lineTo(9f,22f);lineTo(2f,22f);close()};drawPath(p,color,style=s)}
                "list"->{for(y in listOf(3f,10f,17f)){drawRect(color,Offset(2f,y),Size(4f,4f),style=s);line(10f,y+2,23f,y+2)}}
                "grid2", "grid3" -> {
                    val count = if (kind == "grid2") 2 else 3
                    val cell = if (count == 2) 8f else 4.5f
                    val gap = 2.5f
                    val start = (24f - count * cell - (count - 1) * gap) / 2f
                    for (x in 0 until count) for (y in 0 until count) {
                        drawRect(color, Offset(start + x * (cell + gap), start + y * (cell + gap)), Size(cell, cell), style = s)
                    }
                }
                "feed" -> {
                    drawRect(color, Offset(3f, 4f), Size(18f, 16f), style = s)
                    line(7f, 9f, 18f, 9f); line(7f, 14f, 18f, 14f)
                    drawCircle(color, 1.3f, Offset(5f, 9f)); drawCircle(color, 1.3f, Offset(5f, 14f))
                }
                "article" -> {
                    drawRect(color, Offset(5f, 3f), Size(14f, 18f), style = s)
                    for (y in listOf(8f, 12f, 16f)) line(8f, y, 16f, y)
                }
                "tune" -> {
                    for ((y, stop) in listOf(6f to 8f, 12f to 16f, 18f to 10f)) {
                        line(3f, y, stop - 2.5f, y)
                        line(stop + 2.5f, y, 21f, y)
                        drawCircle(color, 2.3f, Offset(stop, y), style = s)
                    }
                }
                "clipboard" -> {
                    drawRect(color, Offset(5f, 5f), Size(14f, 16f), style = s)
                    drawRect(color, Offset(9f, 2f), Size(6f, 5f), style = s)
                    line(8f, 12f, 16f, 12f); line(8f, 16f, 16f, 16f)
                }
                "undo", "redo" -> scale(scaleX = if (kind == "redo") -1f else 1f, scaleY = 1f, pivot = Offset(12f, 12f)) {
                    line(3f, 9f, 8f, 4f); line(3f, 9f, 8f, 14f)
                    val path = Path().apply {
                        moveTo(3f, 9f); lineTo(14f, 9f); cubicTo(23f, 9f, 23f, 20f, 14f, 20f); lineTo(9f, 20f)
                    }
                    drawPath(path, color, style = s)
                }
                "compare" -> {
                    drawRect(color, Offset(3f, 4f), Size(18f, 16f), style = s)
                    line(12f, 2f, 12f, 22f); line(6f, 14f, 9f, 10f); line(15f, 14f, 18f, 10f)
                }
                "reset" -> {
                    val path = Path().apply { arcTo(androidx.compose.ui.geometry.Rect(4f, 4f, 20f, 20f), -135f, 295f, true) }
                    drawPath(path, color, style = s)
                    line(4f, 5f, 4f, 11f)
                    line(4f, 11f, 10f, 11f)
                }
                "image"->{drawRect(color,Offset(3f,3f),Size(18f,18f),style=s);drawCircle(color,2f,Offset(16f,8f),style=s);line(4f,19f,10f,12f);line(10f,12f,15f,18f);line(15f,18f,18f,14f);line(18f,14f,21f,18f)}
                "play"->{val p=Path().apply { moveTo(7f,3f);lineTo(21f,12f);lineTo(7f,21f);close() };drawPath(p,color,style=s)}
                "video" -> {
                    drawRoundRect(color, Offset(3f, 4f), Size(18f, 16f), CornerRadius(2.5f), style = s)
                    line(3f, 9f, 21f, 9f)
                    line(8f, 4f, 11f, 9f)
                    line(14f, 4f, 17f, 9f)
                }
                "pause" -> { line(9f, 5f, 9f, 19f); line(15f, 5f, 15f, 19f) }
                "seek" -> {
                    drawCircle(color, 9f, Offset(12f, 12f), style = s)
                    line(12f, 6f, 12f, 12f); line(12f, 12f, 16f, 14f)
                }
                "volume", "mute" -> {
                    val speaker = Path().apply {
                        moveTo(3f, 9f); lineTo(7f, 9f); lineTo(12f, 5f); lineTo(12f, 19f)
                        lineTo(7f, 15f); lineTo(3f, 15f); close()
                    }
                    drawPath(speaker, color, style = s)
                    if (kind == "mute") { line(16f, 9f, 21f, 15f); line(21f, 9f, 16f, 15f) }
                    else {
                        drawArc(color, -55f, 110f, false, Offset(9f, 8f), Size(10f, 8f), style = s)
                        drawArc(color, -55f, 110f, false, Offset(8f, 4f), Size(15f, 16f), style = s)
                    }
                }
                "speed" -> {
                    drawArc(color, 195f, 150f, false, Offset(2f, 4f), Size(20f, 18f), style = s)
                    line(12f, 14f, 17f, 9f); drawCircle(color, 1.4f, Offset(12f, 14f))
                }
                "loop" -> {
                    line(4f, 9f, 4f, 6f); line(4f, 6f, 20f, 6f); line(17f, 3f, 20f, 6f); line(20f, 6f, 17f, 9f)
                    line(20f, 15f, 20f, 18f); line(20f, 18f, 4f, 18f); line(7f, 15f, 4f, 18f); line(4f, 18f, 7f, 21f)
                }
                "erase" -> {
                    val eraser = Path().apply {
                        moveTo(3f, 14f); lineTo(13f, 4f); lineTo(21f, 12f); lineTo(13f, 20f); lineTo(9f, 20f); close()
                    }
                    drawPath(eraser, color, style = s)
                    line(8f, 9f, 16f, 17f); line(13f, 20f, 22f, 20f)
                }
                "star"->{val p=Path().apply { moveTo(12f,1f);lineTo(15f,9f);lineTo(23f,12f);lineTo(15f,15f);lineTo(12f,23f);lineTo(9f,15f);lineTo(1f,12f);lineTo(9f,9f);close() };drawPath(p,color,style=s)}
                "trash" -> {
                    line(4f, 6f, 20f, 6f); line(9f, 3f, 15f, 3f)
                    line(6f, 6f, 7f, 21f); line(7f, 21f, 17f, 21f); line(17f, 21f, 18f, 6f)
                    line(10f, 9f, 10f, 17f); line(14f, 9f, 14f, 17f)
                }
                "bookmark"->{val p=Path().apply { moveTo(6f,2f);lineTo(18f,2f);lineTo(18f,22f);lineTo(12f,17f);lineTo(6f,22f);close() };drawPath(p,color,style=s)}
                else->{drawCircle(color,8f,Offset(12f,12f),style=s);line(7f,12f,17f,12f)}
            }
        }
    }
}
@Composable internal fun HubIcon(
    kind: String, label: String, onClick: () -> Unit, selected: Boolean = false, glyphSize: Dp = 20.dp,
    accessibilityState: String? = null, color: Color = HubPalette.Ink, enabled: Boolean = true, badgeCount: Int = 0,
) {
    val tint by animateColorAsState(if (!enabled) HubPalette.Muted else if (selected) HubPalette.Accent else color, tween(SelectionMotionMs), label = "Icon")
    val fill by animateColorAsState(if (selected) HubPalette.Soft else Color.Transparent, tween(SelectionMotionMs), label = "Selection")
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (accessibilityState != null) stateDescription = accessibilityState
                else if (selected) this.selected = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).background(fill, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Glyph(kind, tint, glyphSize)
        }
        if (badgeCount > 0) Box(
            Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 2.dp).testTag("active-filter-count")
                .background(HubPalette.Accent, RoundedCornerShape(8.dp)).padding(horizontal = 4.dp)
                .clearAndSetSemantics {},
        ) {
            Text(badgeCount.toString(), color = HubPalette.Surface, fontSize = 10.sp, lineHeight = 13.sp,
                maxLines = 1)
        }
    }
}

@Composable internal fun CompactChip(
    text: String, selected: Boolean = false, icon: String? = null, dense: Boolean = false, onClick: () -> Unit,
) {
    val border by animateColorAsState(if (selected) HubPalette.Accent else HubPalette.Border, tween(SelectionMotionMs), label = "Chip border")
    val fill by animateColorAsState(if (selected) HubPalette.Soft else HubPalette.Surface, tween(SelectionMotionMs), label = "Chip fill")
    val textColor = if (selected) HubPalette.Accent else HubPalette.Ink
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .semantics { if (selected) this.selected = true },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.border(1.dp, border, shape).background(fill, shape)
            .padding(horizontal = if (dense) 7.dp else 9.dp, vertical = if (icon != null) 6.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Glyph(icon, HubPalette.Accent, 16.dp)
            Text(text, fontSize = 13.sp, color = textColor)
        }
    }
}
internal fun LibraryEntry.sourceLabel(): String = runCatching {
    URI(url).host?.removePrefix("www.")
}.getOrNull().orEmpty().ifBlank { source }

/** True when the importer found a title that is useful to a reader. */
internal fun LibraryEntry.hasCatalogTitle(): Boolean {
    val value = title.trim()
    if (value.isBlank()) return false
    val host = runCatching { URI(url).host?.removePrefix("www.").orEmpty() }.getOrDefault("")
    val generic = setOf(
        sourceLabel(), source, host, "Публикация Instagram", "Reel из Instagram", "Видео YouTube", "Публикация X", "Публикация",
    ).filter { it.isNotBlank() }
    if (value in generic) return false
    return runCatching { URI(value).host == null }.getOrDefault(true)
}

internal fun catalogTitle(entry: LibraryEntry): String =
    entry.readerTitle.trim().ifBlank { entry.sourceLabel() }

/**
 * The catalogue is intentionally a scan surface.  Keep its title compact and
 * leave the immutable, full source title to the detail reader.  The thresholds
 * are content based rather than viewport guesses: a long title gets a slightly
 * smaller type size, then a bounded number of lines with a visible ellipsis.
 */
internal fun compactCatalogTitle(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()

internal fun catalogTitleFontSize(title: String, columns: Int): Float {
    val base = when (columns) {
        1 -> 14f
        2 -> 13f
        else -> 12f
    }
    val length = title.codePointCount(0, title.length)
    return when {
        length > 120 -> maxOf(10.5f, base - 2f)
        length > 84 -> maxOf(11f, base - 1.25f)
        length > 56 -> maxOf(11.5f, base - .65f)
        else -> base
    }
}

internal fun catalogTitleMaxLines(columns: Int): Int = if (columns == 1) 2 else 3

internal fun relativeMaterialDate(savedAt: Long): String {
    if (savedAt <= 0L) return ""
    val age = (System.currentTimeMillis() - savedAt).coerceAtLeast(0L)
    val day = 24L * 60L * 60L * 1000L
    return when {
        age < day -> "сегодня"
        age < day * 2 -> "вчера"
        age < day * 7 -> "${age / day} дн."
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(savedAt))
    }
}

internal fun showCatalogDescription(entry: LibraryEntry): Boolean =
    !entry.hasCatalogTitle() && entry.description.trim().isNotBlank()

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryCatalog(
    all: List<LibraryEntry>,
    visible: List<LibraryEntry>,
    store: LibraryStore,
    source: String,
    topic: String?,
    columns: Int,
    feedView: Boolean,
    filters: MaterialFilters,
    collectionName: String?,
    query: String,
    filterToken: String,
    filtering: Boolean,
    filterError: String?,
    onAdd: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onSource: (String) -> Unit,
    onTopic: (String?) -> Unit,
    onFilters: () -> Unit,
    onOpen: (String) -> Unit,
    topicSection: String? = null,
    onEditMaterial: ((String) -> Unit)? = null,
    sourceDisplayMode: SourceDisplayMode,
    sourceIconShape: SourceIconShape = SourceIconShape.ROUND,
    onSourceSettings: () -> Unit,
    onLayoutSelect: (Int, Boolean) -> Unit = { _, _ -> },
    savedTopics: List<String> = emptyList(),
    illustratedTopics: Boolean = true,
    projectId: String = "",
    topicCovers: Map<String, TopicCoverPreset> = emptyMap(),
    illustratedOverrides: Set<String> = emptySet(),
    topicPhotos: Map<String, java.io.File> = emptyMap(),
    onChangeTopicPhoto: suspend (String, android.net.Uri?) -> Unit = { _, _ -> },
    onChooseTopicCover: (String, TopicCoverPreset?) -> Unit = { _, _ -> },
    onNewTopic: () -> Unit = {},
    onTopicSettings: () -> Unit = {},
    topicLabels: Map<String, String> = emptyMap(),
    onChooseTopicLabel: (String, String) -> Unit = { _, _ -> },
    onClearContext: (() -> Unit)? = null,
    pendingImports: Int = 0,
    onOpenImports: (() -> Unit)? = null,
) {
    val topicGroups = remember(all, savedTopics) { catalogTopicGroups(all, savedTopics) }
    fun topicTitle(name: String): String = topicLabels[name] ?: when (name) {
        ALL_TOPICS_COVER -> ALL_TOPICS_LABEL
        "Без темы" -> "Входящие"
        else -> name
    }
    var topicMenu by rememberSaveable { mutableStateOf(false) }
    var sourceMenu by rememberSaveable { mutableStateOf(false) }
    var topicsOpen by rememberSaveable { mutableStateOf(false) }
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    val sources = remember(all, source) {
        val ranked = catalogSources(all)
        if (ranked.none { it.key == source }) ranked + CatalogSource(source, 0) else ranked
    }
    val grid = rememberLazyGridState()
    val androidContext = androidx.compose.ui.platform.LocalContext.current
    val topicIcons = remember(androidContext, projectId) { TopicIconPreferences(androidContext, projectId) }
    var manualIcons by remember(topicIcons) { mutableStateOf(topicIcons.read()) }
    var iconTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var editLegacyIcon by rememberSaveable { mutableStateOf(false) }
    var labelTopic by rememberSaveable { mutableStateOf<String?>(null) }
    var coverBusy by remember { mutableStateOf(false) }
    var coverError by rememberSaveable { mutableStateOf<String?>(null) }
    val coverScope = rememberCoroutineScope()
    fun changePhoto(name: String, uri: android.net.Uri?, onSaved: () -> Unit) {
        if (coverBusy) return
        coverBusy = true
        coverError = null
        coverScope.launch {
            try {
                onChangeTopicPhoto(name, uri)
                onSaved()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                coverError = if (uri == null) "Не удалось изменить обложку" else "Не удалось открыть изображение. Выберите другой файл."
            } finally {
                coverBusy = false
            }
        }
    }
    fun editCover(name: String) {
        iconTopic = name
        editLegacyIcon = false
        coverError = null
    }
    val activeFilterCount = filters.formats.count { it in materialFormats } + filters.tags.size + filters.notes.distinct().size +
        listOf(filters.from != null || filters.to != null, filters.oldestFirst,
            topic != null, topicSection != null, source != ALL_CATALOG_SOURCES,
            collectionName != null, query.isNotBlank()).count { it }
    val fontScale = LocalDensity.current.fontScale
    val layoutColumns = if (fontScale >= 1.5f || feedView) 1 else columns
    val fingerprint = listOf(source, topic, topicSection, filters, feedView, layoutColumns, filterToken).toString()
    var previous by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(fingerprint) }
    LaunchedEffect(fingerprint) {
        if (previous != fingerprint) {
            grid.scrollToItem(if (grid.firstVisibleItemIndex == 0) 0 else 1)
            previous = fingerprint
        }
    }
    Column(Modifier.fillMaxSize().background(catalogPage).testTag("unified-catalog")) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(layoutColumns),
            state = grid,
            modifier = Modifier.weight(1f).testTag("material-grid"),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "catalog-topics-and-sources", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.testTag("catalog-topics-and-sources")) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("library-brand")
                        .padding(start = 3.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        androidx.compose.foundation.Image(
                            androidx.compose.ui.res.painterResource(com.inspira.app.R.drawable.knowledge_hub_mark),
                            null, Modifier.size(34.dp),
                        )
                        Column(Modifier.weight(1f).semantics {
                            customActions = listOf(CustomAccessibilityAction("Настройки приложения") {
                                onOpenSettings()
                                true
                            })
                        }) {
                            Text("Knowledge Hub", Modifier.semantics { heading() }, fontSize = 20.sp,
                                lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = HubPalette.Ink)
                            Text("Ваша интеллектуальная медиатека", fontSize = 11.sp, lineHeight = 14.sp, color = HubPalette.Muted)
                        }
                        CatalogMoreMenu("Прочее · темы", topicMenu, { topicMenu = it }) {
                            DropdownMenuItem(text = { Text("Все темы") }, onClick = { topicMenu = false; topicsOpen = true })
                            DropdownMenuItem(text = { Text("Новая тема") }, onClick = { topicMenu = false; onNewTopic() })
                            DropdownMenuItem(text = { Text("Оформление тем") }, onClick = { topicMenu = false; onTopicSettings() })
                        }
                    }
                    TopicRails(topicGroups, all.size, topic, manualIcons, illustratedTopics, topicCovers, illustratedOverrides, topicPhotos, topicLabels, onTopic,
                        onEditIcon = ::editCover)
                    CatalogSourcesHeader(sources, source, sourceDisplayMode, sourceIconShape, menuOpen = sourceMenu,
                        onMenuOpen = { sourceMenu = it }, onAll = { sourceMenu = false; sourcesOpen = true },
                        onSourceSettings = { sourceMenu = false; onSourceSettings() }, onSource = onSource)
                }
            }
            stickyHeader(key = "catalog-controls") {
                Row(Modifier.fillMaxWidth().background(catalogFrost).heightIn(min = 40.dp).testTag("catalog-controls"),
                    verticalAlignment = Alignment.CenterVertically) {
                    val label = when {
                        filtering -> "Поиск…"
                        filterError != null -> "Ошибка"
                        else -> materialCount(visible.size)
                    }
                    Column(Modifier.weight(1f).padding(end = 4.dp, top = 2.dp, bottom = 2.dp)) {
                        val topicLabel = topicTitle(topic ?: ALL_TOPICS_COVER)
                        Text(topicLabel, Modifier.testTag("catalog-scope").semantics { contentDescription = topicLabel },
                            fontSize = 12.sp, lineHeight = 14.sp, color = HubPalette.Ink,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(label, Modifier.testTag("catalog-count"),
                            fontSize = 10.sp, lineHeight = 13.sp, color = HubPalette.Muted)
                    }
                    // A special context, such as "Избранное", has to be visible and leaveable.
                    collectionName?.let { name ->
                        Row(
                            Modifier.padding(end = 6.dp)
                                .background(HubPalette.Accent.copy(alpha = .14f), RoundedCornerShape(9.dp))
                                .padding(start = 8.dp, end = 2.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, color = HubPalette.Accent, fontSize = 11.sp,
                                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (onClearContext != null) {
                                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { onClearContext() }
                                    .semantics { contentDescription = "Выйти из «$name»" },
                                    contentAlignment = Alignment.Center) {
                                    Glyph("close", HubPalette.Accent, 13.dp)
                                }
                            }
                        }
                    }
                    CatalogLayoutBar(columns, feedView, onLayoutSelect)
                    // The background pipeline is visible where the user works.
                    if (pendingImports > 0) {
                        Box {
                            CatalogBareIcon("clock", "Очередь импорта: $pendingImports",
                                width = 40.dp, height = 40.dp,
                                onClick = { onOpenImports?.invoke() })
                            Text(pendingImports.toString(),
                                Modifier.align(Alignment.TopEnd).padding(top = 3.dp)
                                    .testTag("pending-import-count")
                                    .background(HubPalette.Accent, androidx.compose.foundation.shape.CircleShape)
                                    .padding(horizontal = 4.dp).clearAndSetSemantics {},
                                color = Color.White, fontSize = 8.sp, lineHeight = 10.sp)
                        }
                    }
                    Box {
                        CatalogBareIcon("tune", "Фильтры", active = activeFilterCount > 0,
                            width = 40.dp, height = 40.dp, onClick = onFilters)
                        if (activeFilterCount > 0) Text(activeFilterCount.toString(),
                            Modifier.align(Alignment.TopEnd).padding(top = 3.dp).testTag("active-filter-count")
                                .background(HubPalette.Accent, androidx.compose.foundation.shape.CircleShape)
                                .padding(horizontal = 4.dp).clearAndSetSemantics {},
                            color = Color.White, fontSize = 8.sp, lineHeight = 10.sp)
                    }
                }
            }
            when {
                filtering -> item(key = "search-progress", span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                visible.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(filterError ?: if (all.isEmpty()) "Библиотека пока пуста" else "Нет подходящих материалов",
                            fontWeight = FontWeight.SemiBold)
                        if (all.isEmpty()) TextButton(onClick = onAdd) {
                            Text("Добавить материал")
                        }
                    }
                }
                else -> items(visible, key = { it.id }, contentType = { if (feedView) "feed" else layoutColumns }) { entry ->
                    MaterialTile(entry, store, layoutColumns, feedView = feedView,
                        selectedTopic = topic, onEdit = onEditMaterial?.let { edit -> { edit(entry.id) } }) { onOpen(entry.id) }
                }
            }
        }
    }
    if (topicsOpen) CatalogIndexSheet("Темы", topicTitle(ALL_TOPICS_COVER), topicGroups, topic,
        onClose = { topicsOpen = false }, labelFor = { topicTitle(it) },
        onCreate = { topicsOpen = false; onNewTopic() },
        allCount = all.size, leading = { name ->
            val key = name ?: ALL_TOPICS_COVER
            val photo = topicPhotos[key]
            val explicitCover = topicCovers[key]
            if (illustratedTopics || key in illustratedOverrides || photo != null) {
                val preset = explicitCover ?: name?.let { topicCoverFor(it).takeIf { _ -> manualIcons[it] == null } }
                TopicThumbnail(name, preset, manualIcons[key], photo)
            } else TopicIllustration(name ?: ALL_TOPICS_LABEL, 32.dp, manualIcons[key] ?: TopicIcon.Layers.takeIf { name == null })
        }, onEdit = { name ->
            topicsOpen = false
            editCover(name)
        }) { name ->
        topicsOpen = false
        if (name != topic) onTopic(name)
    }
    if (sourcesOpen) CatalogIndexSheet("Источники", "Все источники",
        sources.filter { it.key != ALL_CATALOG_SOURCES }.map { it.key to it.count },
        source.takeUnless { it == ALL_CATALOG_SOURCES },
        onClose = { sourcesOpen = false }, labelFor = ::catalogSourceLabel,
        allCount = all.size, leading = { key ->
            SourceIcon(key ?: ALL_CATALOG_SOURCES, Modifier.size(HubDimensions.SourceBadge), monochrome = false, shape = sourceIconShape)
        }) { name ->
        sourcesOpen = false
        onSource(name ?: ALL_CATALOG_SOURCES)
    }
    iconTopic?.let { name ->
        val editLabel = { labelTopic = name; iconTopic = null }
        val title = if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name
        if (editLegacyIcon) {
            TopicIconPicker(title, manualIcons[name], { if (!coverBusy) iconTopic = null }, onEditLabel = editLabel,
                busy = coverBusy, error = coverError) { icon ->
                changePhoto(name, null) {
                    if (icon != null) onChooseTopicCover(name, null)
                    topicIcons.set(name, icon)
                    manualIcons = topicIcons.read()
                    iconTopic = null
                }
            }
        } else TopicCoverPicker(title, topicCovers[name], topicPhotos[name], coverBusy, coverError, { iconTopic = null },
            onLegacy = { editLegacyIcon = true; coverError = null }, onEditLabel = editLabel,
            onResetPhoto = { changePhoto(name, null) {} },
            onImport = { uri -> changePhoto(name, uri) {} }) { preset ->
            changePhoto(name, null) {
                topicIcons.set(name, null)
                manualIcons = topicIcons.read()
                onChooseTopicCover(name, preset)
                iconTopic = null
            }
        }
    }
    labelTopic?.let { name ->
        TopicLabelSheet(if (name == ALL_TOPICS_COVER) ALL_TOPICS_LABEL else name, topicLabels[name].orEmpty(), onClose = { labelTopic = null }) { label ->
            onChooseTopicLabel(name, label)
            labelTopic = null
        }
    }
}

@Composable
private fun CatalogSourcesHeader(
    sources: List<CatalogSource>,
    selected: String,
    mode: SourceDisplayMode,
    iconShape: SourceIconShape,
    menuOpen: Boolean,
    onMenuOpen: (Boolean) -> Unit,
    onAll: () -> Unit,
    onSourceSettings: () -> Unit,
    onSource: (String) -> Unit,
) {
    val pinned = listOf("Instagram", "YouTube", "Pinterest", "X")
    val ordered = remember(sources) {
        val byKey = sources.associateBy(CatalogSource::key)
        val extra = sources.filter { it.key !in pinned + listOf(ALL_CATALOG_SOURCES, "Internet", "Файлы") }
        listOf(byKey[ALL_CATALOG_SOURCES] ?: CatalogSource(ALL_CATALOG_SOURCES, 0)) +
            pinned.map { byKey[it] ?: CatalogSource(it, 0) } + extra +
            listOfNotNull(byKey["Internet"], byKey["Файлы"])
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            CatalogSourceRail(ordered, selected, mode, iconShape, onSourceSettings, onSource, tiles = true)
        }
        CatalogMoreMenu("Прочее · источники", menuOpen, onMenuOpen) {
            DropdownMenuItem(text = { Text("Все источники") }, onClick = onAll)
            DropdownMenuItem(text = { Text("Настройки источников") }, onClick = onSourceSettings)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun CatalogSourceRail(sources: List<CatalogSource>, selectedSource: String, onSource: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember(context) { CatalogSourcePreferences(context) }
    var modeName by rememberSaveable { mutableStateOf(preferences.mode.name) }
    val mode = SourceDisplayMode.valueOf(modeName)
    var iconShape by rememberSaveable { mutableStateOf(preferences.shape) }
    var settings by rememberSaveable { mutableStateOf(false) }
    CatalogSourceRail(sources, selectedSource, mode, iconShape, { settings = true }, onSource)
    if (settings) CatalogSourceAppearanceSheet(mode, iconShape, { settings = false }, onShape = {
        iconShape = it
        preferences.shape = it
    }, onSelect = {
        modeName = it.name
        preferences.mode = it
    })
}

@Composable private fun CatalogSourceRail(
    sources: List<CatalogSource>, selectedSource: String, mode: SourceDisplayMode, iconShape: SourceIconShape,
    onSettings: () -> Unit, onSource: (String) -> Unit,
    tiles: Boolean = false,
) {
    val ordered = remember(sources, tiles) { if (tiles) sources else orderedCatalogSources(sources) }
    val rail = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Reflowing labels or reranking sources can move the active tab outside the viewport.
    val activeIndex = ordered.indexOfFirst { it.key == selectedSource }
    LaunchedEffect(mode, activeIndex, selectedSource) {
        if (activeIndex >= 0) {
            withFrameNanos { }
            val layout = rail.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex }
            if (item == null || item.offset < layout.viewportStartOffset ||
                item.offset + item.size > layout.viewportEndOffset) rail.scrollToItem(activeIndex)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val iconSlot = if (tiles && mode == SourceDisplayMode.ICONS) {
            val visibleSlots = (maxWidth / HubDimensions.TouchTarget).toInt().coerceIn(1, ordered.size.coerceAtLeast(1))
            maxWidth / visibleSlots
        } else null
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f).selectableGroup().testTag("catalog-source-rail"), state = rail,
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tiles) 0.dp else 5.dp)) {
                items(ordered, key = { it.key }) { source ->
                    val active = selectedSource == source.key
                    val label = catalogSourceLabel(source.key)
                    var tooltip by remember(source.key) { mutableStateOf(false) }
                    val tooltipGap = with(LocalDensity.current) { 6.dp.roundToPx() }
                    val tooltipPosition = remember(tooltipGap) {
                        object : androidx.compose.ui.window.PopupPositionProvider {
                            override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect,
                                windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset =
                                sourceTooltipPosition(anchorBounds, windowSize, popupContentSize, tooltipGap)
                        }
                    }
                    LaunchedEffect(tooltip) { if (tooltip) { kotlinx.coroutines.delay(2200); tooltip = false } }
                    Box {
                        val allSources = source.key == ALL_CATALOG_SOURCES
                        Box(
                            Modifier.then(if (iconSlot != null) Modifier.width(iconSlot) else Modifier)
                                .sizeIn(minWidth = HubDimensions.TouchTarget, minHeight = HubDimensions.TouchTarget,
                                maxWidth = if (tiles) 162.dp else 200.dp)
                                .combinedClickable(role = Role.Tab, onClick = { onSource(source.key) },
                                    onLongClickLabel = "Показать название источника", onLongClick = { tooltip = true })
                                .semantics { selected = active; stateDescription = materialCount(source.count); contentDescription = label }
                                .testTag("catalog-source-${source.key}").padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(if (tiles) 4.dp else 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if ((tiles && allSources) || mode != SourceDisplayMode.NAMES) {
                                    SourceIcon(source.key, Modifier.size(HubDimensions.SourceBadge), monochrome = false, shape = iconShape)
                                }
                                if ((!tiles || !allSources) && mode != SourceDisplayMode.ICONS) Text(label,
                                    fontSize = if (tiles) 11.sp else 13.sp, lineHeight = if (tiles) 14.sp else 16.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) HubPalette.Accent else HubPalette.Ink,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (active) Box(Modifier.align(Alignment.BottomCenter)
                                .padding(bottom = 5.dp).size(20.dp, 2.dp)
                                .background(HubPalette.Accent, RoundedCornerShape(1.dp)).testTag("source-selected-mark"))
                        }
                        if (tooltip) androidx.compose.ui.window.Popup(popupPositionProvider = tooltipPosition,
                            onDismissRequest = { tooltip = false }) {
                            Surface(shape = RoundedCornerShape(8.dp), color = HubPalette.Ink,
                                modifier = Modifier.testTag("source-tooltip-${source.key}")) {
                                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    color = HubPalette.Surface, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (!tiles) item(key = "source-settings") {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onSettings).testTag("catalog-source-settings")
                        .semantics { contentDescription = "Настройки источников" }, contentAlignment = Alignment.Center) {
                        Glyph("tune", HubPalette.Muted, 18.dp)
                    }
                }
            }
            if (!tiles) HubIcon("next", "Следующие источники", {
                val visible = rail.layoutInfo.visibleItemsInfo
                val next = visible.lastOrNull()?.index ?: return@HubIcon
                scope.launch { rail.animateScrollToItem(maxOf(rail.firstVisibleItemIndex + 1, next)) }
            }, enabled = rail.canScrollForward, glyphSize = 14.dp)
        }
    }
}

@Composable internal fun CatalogSourceAppearanceSheet(
    mode: SourceDisplayMode, iconShape: SourceIconShape, onClose: () -> Unit,
    onShape: (SourceIconShape) -> Unit, onSelect: (SourceDisplayMode) -> Unit,
) {
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RecoverySheetHeader("Настройки источников", "Закрыть настройки источников", onClose)
            Text("Вид строки источников", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            SourceDisplayMode.entries.forEach { option ->
                val choose = { onSelect(option) }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.RadioButton, onClick = choose)
                    .semantics { selected = mode == option }.testTag("source-mode-${option.name}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == option, onClick = choose)
                    Text(option.label, fontSize = 14.sp)
                }
            }
            Text("Форма значков", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SourceIconShape.entries.forEach { option ->
                    Column(Modifier.weight(1f).heightIn(min = 60.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (iconShape == option) HubPalette.Soft else HubPalette.Surface)
                        .selectable(iconShape == option, role = Role.RadioButton) { onShape(option) }
                        .testTag("source-shape-${option.name}").padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                        SourceIcon("Instagram", Modifier.size(HubDimensions.SourceBadge), monochrome = false, shape = option)
                        Text(option.label, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (iconShape == option) HubPalette.Accent else HubPalette.Ink, fontSize = 12.sp)
                    }
                }
            }
            Text("Сайты и файлы всегда находятся в конце. Название значка можно увидеть удержанием.",
                color = HubPalette.Muted, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(8.dp))
        }
    }
}


@Composable
internal fun CatalogLayoutSheet(columns: Int, feedView: Boolean, onClose: () -> Unit,
    onReels: () -> Unit, onSelect: (Int, Boolean) -> Unit) {
    RecoverySheet(onDismiss = onClose, containerColor = HubPalette.Background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
            RecoverySheetHeader("Вид каталога", "Закрыть вид каталога", onClose)
            Column(Modifier.selectableGroup().testTag("catalog-layout-choices")) {
                CatalogLayoutOption("Лента новостей", 1, feed = true, active = feedView) {
                    onSelect(columns, true)
                }
                (1..3).forEach { count ->
                    CatalogLayoutOption(if (count == 1) "В строку" else "$count столбца", count,
                        active = !feedView && count == columns) {
                        onSelect(count, false)
                    }
                }
            }
            Box(Modifier.testTag("catalog-layout-reels")) { CatalogLayoutOption("Reels", 1, reels = true, onClick = onReels) }
        }
    }
}

@Composable
private fun CatalogLayoutOption(label: String, columns: Int, feed: Boolean = false, active: Boolean = false,
    reels: Boolean = false, onClick: () -> Unit) {
    val action = if (reels) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected = active, role = Role.RadioButton, onClick = onClick)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
        .background(if (active) HubPalette.Soft else Color.Transparent)
        .then(action).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CatalogLayoutPreview(columns, feed, active, reels)
        Text(label, Modifier.weight(1f), color = if (active) HubPalette.Accent else HubPalette.Ink, fontSize = 14.sp)
        if (reels) Glyph("next", HubPalette.Muted, 15.dp)
    }
}

@Composable
private fun CatalogLayoutPreview(columns: Int, feed: Boolean, active: Boolean, reels: Boolean = false) {
    Canvas(Modifier.size(52.dp, 34.dp).then(if (reels) Modifier.testTag("catalog-layout-reels-preview") else Modifier)
        .background(HubPalette.Soft, RoundedCornerShape(7.dp)).padding(5.dp)) {
        val image = if (active) HubPalette.Accent.copy(alpha = .58f) else HubPalette.Muted.copy(alpha = .44f)
        val text = if (active) HubPalette.Accent else HubPalette.Muted
        val gap = 3.dp.toPx()
        if (reels) {
            val width = size.height * 9f / 16f
            val left = (size.width - width) / 2
            drawRoundRect(image, Offset(left, 0f), Size(width, size.height), CornerRadius(gap))
            drawLine(text, Offset(left + gap, size.height * .78f), Offset(left + width - gap, size.height * .78f), 1.dp.toPx())
            drawLine(text, Offset(left + gap, size.height * .89f), Offset(left + width * .66f, size.height * .89f), 1.dp.toPx())
            return@Canvas
        }
        val cellWidth = (size.width - gap * (columns - 1)) / columns
        val cellHeight = (size.height - gap) / 2
        for (row in 0..1) for (column in 0 until columns) {
            val x = column * (cellWidth + gap)
            val y = row * (cellHeight + gap)
            val horizontal = columns == 1 && !feed
            val previewWidth = if (horizontal) cellWidth * .38f else cellWidth
            val previewHeight = if (horizontal) cellHeight else cellHeight * .63f
            drawRect(image, Offset(x, y), Size(previewWidth, previewHeight))
            val textLeft = if (horizontal) x + previewWidth + gap else x
            val textTop = if (horizontal) y + cellHeight * .45f else y + cellHeight * .83f
            drawLine(text, Offset(textLeft, textTop), Offset(x + cellWidth * .86f, textTop), 1.dp.toPx())
        }
    }
}

internal fun catalogTopicGroups(entries: List<LibraryEntry>, savedTopics: List<String>): List<Pair<String, Int>> {
    val counts = entries.groupingBy(LibraryEntry::topic).eachCount()
    val known = counts.keys + savedTopics + "Без темы"
    val represented = known.mapNotNull(::topicCoverFor).toSet()
    val ranked = known.map { it to counts.getOrDefault(it, 0) }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    return ranked + TopicCoverPreset.entries.filterNot { it in represented }.map { it.label to 0 }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopicRails(
    groups: List<Pair<String, Int>>,
    total: Int,
    selectedTopic: String?,
    manualIcons: Map<String, TopicIcon>,
    illustrated: Boolean,
    covers: Map<String, TopicCoverPreset>,
    illustratedOverrides: Set<String>,
    photos: Map<String, java.io.File>,
    labels: Map<String, String>,
    onSelect: (String?) -> Unit,
    onEditIcon: (String) -> Unit,
) {
    val rail = rememberLazyListState()
    val selectedIndex = groups.indexOfFirst { it.first == selectedTopic } + 1
    LaunchedEffect(selectedIndex) {
        withFrameNanos { }
        val info = rail.layoutInfo
        val selectedKey = selectedTopic ?: 0
        val selectedItem = info.visibleItemsInfo.firstOrNull { it.key == selectedKey }
        if (selectedItem == null || selectedItem.offset < info.viewportStartOffset ||
            selectedItem.offset + selectedItem.size > info.viewportEndOffset) {
            rail.scrollToItem(selectedIndex)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val gap = 5.dp
        val density = LocalDensity.current
        val tileWidth = if (illustrated) with(density) {
            ((constraints.maxWidth - gap.roundToPx() * 3) / 4).coerceAtLeast(1).toDp().coerceAtMost(138.dp)
        } else if (scale > 1.3f) 132.dp else 114.dp
        val tileHeight = (tileWidth * 1.13f).coerceIn(74.dp, 124.dp) +
            if (scale > 1.45f) 22.dp else 0.dp
        LazyRow(Modifier.fillMaxWidth().testTag("topics-row-0"), state = rail,
            horizontalArrangement = Arrangement.spacedBy(gap),
            contentPadding = PaddingValues(vertical = 1.dp)) {
            item(key = 0) {
                val active = selectedTopic == null
                val action = Modifier.width(tileWidth).combinedClickable(role = Role.Tab, onLongClickLabel = "Оформление темы",
                    onLongClick = { onEditIcon(ALL_TOPICS_COVER) }, onClick = { onSelect(null) })
                    .testTag("topic-tile-all").semantics { selected = active; stateDescription = materialCount(total) }
                val photo = photos[ALL_TOPICS_COVER]
                val icon = manualIcons[ALL_TOPICS_COVER]
                val label = labels[ALL_TOPICS_COVER] ?: ALL_TOPICS_LABEL
                val cover = covers[ALL_TOPICS_COVER]
                if (illustrated || ALL_TOPICS_COVER in illustratedOverrides || photo != null) {
                    IllustratedTopicCard(label, cover, active, action.height(tileHeight), fallbackIcon = icon,
                        topic = ALL_TOPICS_LABEL, allTopics = icon == null && cover == null, compact = true, photo = photo)
                } else {
                    CompactTopicTile(ALL_TOPICS_LABEL, label, active, icon ?: TopicIcon.Layers, action)
                }
            }
            items(groups, key = { it.first }) { (name, count) ->
                val active = name == selectedTopic
                val action = Modifier.width(tileWidth)
                    .combinedClickable(role = Role.Button, onLongClickLabel = "Оформление темы",
                        onLongClick = { onEditIcon(name) }, onClick = { onSelect(name) })
                    .testTag("topic-tile-$name")
                    .semantics { selected = active; stateDescription = materialCount(count) }
                val label = labels[name] ?: if (name == "Без темы") "Входящие" else name
                val photo = photos[name]
                if (illustrated || name in illustratedOverrides || photo != null) {
                    val cover = covers[name] ?: topicCoverFor(name).takeIf { manualIcons[name] == null }
                    IllustratedTopicCard(label, cover, active, action.height(tileHeight), fallbackIcon = manualIcons[name],
                        topic = name, compact = true, photo = photo)
                } else {
                    CompactTopicTile(name, label, active, manualIcons[name], action)
                }
            }
        }
    }
}

@Composable
private fun CompactTopicTile(
    name: String, label: String, active: Boolean, icon: TopicIcon?, modifier: Modifier,
) {
    val tone = icon?.color ?: topicAppearance(name).color
    Column(modifier.heightIn(min = 70.dp).catalogGlass(12.dp, 0.dp, tone.surface)
        .then(if (active) Modifier.border(1.5.dp, HubPalette.Accent, RoundedCornerShape(12.dp)) else Modifier)
        .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        TopicIllustration(name, 30.dp, icon, paintBackground = false)
        Text(label, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MaterialTile(
    entry: LibraryEntry,
    store: LibraryStore,
    columns: Int,
    feedView: Boolean = false,
    cardTag: String = "material-${entry.id}",
    searchHint: String? = null,
    selectedTopic: String? = null,
    searchExcerpt: androidx.compose.ui.text.AnnotatedString? = null,
    compactList: Boolean = false,
    showTypeLabel: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val row = columns == 1 && !feedView
    val compact = columns == 3 && !feedView
    val cover = entry.localCover(store)
    val file = cover?.let(store::localFile)?.takeIf { it.length() > 0 }
    val motion = LocalCatalogCoverMotion.current
    val coverKey = catalogCoverKey(entry, cover)
    var previewBitmap by remember(coverKey) { mutableStateOf<Bitmap?>(null) }
    fun open() {
        motion?.preview?.select(coverKey, previewBitmap)
        onClick()
    }
    val reel = entry.isReel()
    val localReel = if (reel) entry.localReelVideo(store) else null
    val missingReel = reel && localReel == null
    var adjustCover by rememberSaveable(entry.id, cover?.text("id")) { mutableStateOf(false) }
    // Match the visible gallery order, not obsolete retained resolution variants.
    val visuals = galleryAssets(entry, null)
    val video = if (reel) localReel else visuals.firstOrNull { it.text("mimeType").startsWith("video/") }
    val videoFile = video?.let { store.usableVideoFile(it) }
        ?.takeIf { reel || entry.format == "Видео" || file == null }
    val title = compactCatalogTitle(catalogTitle(entry))
    val cardDescription = displayText(if (entry.source == "Instagram") entry.readerBody else entry.description).trim()
    val storedVideos = if (reel) entry.attachments.filter { it.text("mimeType").startsWith("video/") } else emptyList()
    val hiddenReel = missingReel && storedVideos.isNotEmpty() && storedVideos.all(entry::hidesMedia)
    val unavailableReelStatus = if (hiddenReel) "Видео скрыто" else "Видео не загружено"
    val instagramPosterOnly = entry.source == "Instagram" && cover?.text("role") == "POSTER" &&
        file != null && entry.content.isEmpty()
    val status = when (entry.importState) {
        ImportState.Queued -> "В очереди"
        ImportState.Processing -> "Обрабатывается"
        ImportState.Cancelled -> "Загрузка отменена"
        ImportState.Partial -> when {
            missingReel -> unavailableReelStatus
            reel -> "Видео офлайн"
            instagramPosterOnly -> "Сохранена только обложка"
            entry.web == null && file == null -> "Только ссылка"
            else -> "Частично офлайн"
        }
        ImportState.Error, ImportState.Failed -> "Ошибка загрузки"
        else -> unavailableReelStatus.takeIf { missingReel }
    }
    val hasPreview = file != null || videoFile != null
    val kind = if (missingReel) { if (file != null) "image" else "link" }
        else if (reel || youtubeVideoId(entry.url) != null) "video" else when (entry.format) {
        "Видео" -> "video"
        "Статья", "Документ", "Текст" -> "article"
        "Скан" -> "scan"
        "Фото" -> "image"
        "Карусель" -> "stack"
        else -> "link"
    }
    val typeLabel = if (missingReel) { if (file != null) "Обложка" else "Ссылка" }
        else if (reel) "Reels" else if (kind == "video") "Видео" else entry.format
    val prefersVideoFrame = kind == "video" && videoFile != null
    val framing = cover?.let(entry::imageFraming)
    val previewRatio = if (feedView) 16f / 9f else if (compact) 1f else 5f / 4f
    var renderedPreviewRatio by remember(coverKey, feedView, columns, compactList) { mutableFloatStateOf(previewRatio) }
    val slideCount = if (entry.content.isNotEmpty()) visuals.count {
        it.text("mimeType").let { mime -> mime.startsWith("image/") || mime.startsWith("video/") }
    } else 0
    val duration = videoTimeLabel(video, if (kind == "video") videoFile else null)
    val measure = if (kind == "stack" && slideCount > 0) slideCount.toString() else duration
    val measureDescription = if (kind == "stack" && slideCount > 0) {
        val noun = when {
            slideCount % 100 in 11..14 -> "вложений"
            slideCount % 10 == 1 -> "вложение"
            slideCount % 10 in 2..4 -> "вложения"
            else -> "вложений"
        }
        "$slideCount $noun"
    } else duration?.let { "Продолжительность: $it" }
    val card = Modifier.fillMaxWidth().catalogGlass(14.dp, 1.dp, HubPalette.Surface)
        .clickable(role = Role.Button, onClick = ::open).testTag(cardTag)

    @Composable
    fun Metadata() {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (showTypeLabel) Text(typeLabel, color = HubPalette.Muted, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status != null) Text(status, Modifier.testTag("material-status-${entry.id}"),
                fontSize = 10.sp, lineHeight = 13.sp, color = HubPalette.Muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            SourceMetadataLine(entry.catalogSourceKey(), entry.catalogSourceName(), entry.url,
                Modifier.testTag("material-meta-${entry.id}"), entry.sourceLabel(), contentTag = entry.id,
                contextParts = if (feedView || row) catalogMetadataContext(entry, selectedTopic) else emptyList()) {
                if (feedView) relativeMaterialDate(entry.savedAt).takeIf(String::isNotBlank)?.let {
                    Text(it, fontSize = 10.sp, lineHeight = 14.sp, color = HubPalette.Muted, maxLines = 1)
                }
                if (!hasPreview) MediaCornerBadge(kind, typeLabel, measure, measureDescription,
                    compact = compact, contentTag = entry.id, onCover = false)
            }
        }
    }

    @Composable
    fun Preview(modifier: Modifier) {
        val previewShape = if (row) RoundedCornerShape(8.dp) else RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
        val gestures = if (cover != null && file != null) Modifier.combinedClickable(
            onClick = ::open, onLongClickLabel = "Настроить кадр обложки", onLongClick = { adjustCover = true },
        ) else Modifier
        Box(modifier.onSizeChanged { size ->
            if (size.height > 0) renderedPreviewRatio = size.width.toFloat() / size.height
        }.clip(previewShape).then(gestures)
            .background(HubPalette.Soft).testTag("material-preview-${entry.id}"), contentAlignment = Alignment.Center) {
            if (hasPreview) {
                LocalPicture(file, entry.readerTitle,
                    Modifier.fillMaxSize(), fit = instagramPosterOnly, target = 512, videoFile = videoFile,
                    preferVideoFrame = kind == "video",
                    catalogCover = coverKey, coverShape = previewShape,
                    onPictureReady = if (motion != null && coverKey != null) ({ previewBitmap = it }) else null,
                    framing = framing)
                MediaCornerBadge(kind, typeLabel, measure, measureDescription,
                    Modifier.align(Alignment.BottomEnd)
                        .padding(if (compact || row) 3.dp else 5.dp),
                    compact = compact || row, contentTag = entry.id)
            } else if (kind != "video" && !reel) Glyph(kind, HubPalette.Accent, 22.dp)
        }
    }

    @Composable
    fun Title(style: androidx.compose.ui.text.TextStyle, maxLines: Int) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(title, Modifier.weight(1f).testTag("title-${entry.id}"),
                style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                color = HubPalette.Ink)
            if (onEdit != null) {
                CatalogBareIcon("more", "Изменить название, тему или раздел",
                    width = 28.dp, height = 32.dp, glyphSize = 16.dp,
                    tag = "material-edit-${entry.id}", onClick = onEdit)
            }
        }
    }

    @Composable
    fun Words(modifier: Modifier) {
        Column(modifier.testTag("material-description-${entry.id}"), verticalArrangement = Arrangement.spacedBy(if (row) 2.dp else 0.dp)) {
            val fontSize = catalogTitleFontSize(title, columns)
            val style = if (columns == 1) HubType.CardTitle else HubType.CardTitle.copy(fontSize = fontSize.sp, lineHeight = (fontSize * 1.22f).sp)
            Title(style, catalogTitleMaxLines(columns))
            val excerpt = cardDescription.removePrefix(entry.readerTitle.trim()).trim()
            if (searchExcerpt != null) {
                Text(searchExcerpt, Modifier.testTag("material-search-excerpt-${entry.id}"),
                    style = HubType.Body, maxLines = 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Ink)
            } else if (!compactList && (row || showCatalogDescription(entry)) && excerpt.isNotBlank()) {
                Text(excerpt, Modifier.testTag("material-excerpt-${entry.id}"),
                    style = HubType.Body,
                    maxLines = if (row) 2 else 3, overflow = TextOverflow.Ellipsis, color = HubPalette.Muted)
            }
            searchHint?.takeIf(String::isNotBlank)?.let {
                val visibleHint = it.removeSuffix(" · ${entry.sourceLabel()}")
                Text(visibleHint, Modifier.semantics { contentDescription = it },
                    fontSize = 12.sp, lineHeight = 15.sp, color = HubPalette.Muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Metadata()
        }
    }
    if (feedView) {
        Column(card) {
            if (hasPreview) Preview(Modifier.fillMaxWidth().aspectRatio(previewRatio))
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Title(HubType.CardTitle, 2)
                Metadata()
            }
        }
    } else if (row) {
        BoxWithConstraints(card) {
            val largeType = LocalDensity.current.fontScale >= 1.5f
            val coverWidth = if (compactList) 72.dp else catalogRowCoverWidth(maxWidth)
            if (largeType && maxWidth < 440.dp) {
                Column(Modifier.fillMaxWidth().padding(2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (hasPreview) Preview(Modifier.fillMaxWidth().aspectRatio(if (compactList) 72f / 52f else 2f))
                    Words(Modifier.fillMaxWidth().padding(start = 5.dp, bottom = 4.dp))
                }
            } else {
                val showCover = hasPreview || compactList || kind == "video" || reel
                Row(Modifier.fillMaxWidth().padding(2.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showCover) Preview(Modifier.width(coverWidth).height(if (compactList) 52.dp else coverWidth * .66f))
                    Words(Modifier.weight(1f).padding(start = if (showCover) 0.dp else 5.dp, top = 4.dp, bottom = 4.dp))
                }
            }
        }
    } else {
        Column(card) {
            if (hasPreview) Preview(Modifier.fillMaxWidth().aspectRatio(previewRatio))
            Words(Modifier.fillMaxWidth().padding(start = if (compact) 4.dp else 6.dp, end = 2.dp, top = 3.dp, bottom = 4.dp))
        }
    }
    if (adjustCover && cover != null && file != null) {
        ImageFramingSheet(entry, cover, file, store, renderedPreviewRatio, onDismiss = { adjustCover = false },
            fillByDefault = !instagramPosterOnly, videoFrameSource = videoFile.takeIf { prefersVideoFrame },
            videoFrameRatio = previewBitmap?.takeIf { prefersVideoFrame }?.let { it.width.toFloat() / it.height }
                ?: assetAspectRatio(video).takeIf { prefersVideoFrame })
    }
}

internal fun catalogRowCoverWidth(cardWidth: Dp): Dp = minOf(108.dp, cardWidth * .34f)

@Composable
internal fun videoTimeLabel(asset: org.json.JSONObject?, file: File?): String? {
    val known = asset?.videoTimeLabel()
    if (known != null || file == null) return known
    val duration by produceState<String?>(null, file) {
        value = withContext(Dispatchers.IO) {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.path)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.takeIf { it > 0 }?.let(::playbackTime)
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    return duration
}

@Composable
internal fun MediaCornerBadge(
    kind: String,
    typeLabel: String,
    measure: String? = null,
    measureDescription: String? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    contentTag: String? = null,
    onCover: Boolean = true,
    shade: Boolean = false,
) {
    val ink = if (onCover && shade) Color.White else if (onCover) HubPalette.Ink else HubPalette.Muted
    val surface = if (shade) Color(0xB1151E2C) else MaterialTheme.colorScheme.surface.copy(alpha = .94f)
    val shell = if (onCover) modifier.background(surface, RoundedCornerShape(7.dp))
        .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = if (compact) 2.dp else 3.dp) else modifier
    val prefix = if (onCover) "material-cover" else "material"
    Row(shell.then(if (kind == "video") Modifier.testTag("video-type-badge") else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
        Box((contentTag?.let { Modifier.testTag("$prefix-kind-$it") } ?: Modifier).semantics {
            contentDescription = "Тип публикации: $typeLabel"
        }) { Glyph(kind, ink, if (compact) 10.dp else 13.dp) }
        if (measure != null) Text(measure, (contentTag?.let { Modifier.testTag("$prefix-measure-$it") } ?: Modifier)
            .semantics { contentDescription = measureDescription ?: measure },
            fontSize = if (compact) 9.sp else 11.sp, lineHeight = if (compact) 11.sp else 14.sp,
            color = ink, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun RecoveryBottomBar(current: RecoveryDestination, onSelect: (RecoveryDestination) -> Unit) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val destinations = RecoveryDestination.entries
    Column(Modifier.fillMaxWidth().background(catalogFrost).navigationBarsPadding().testTag("bottom-navigation")
        .padding(horizontal = 5.dp, vertical = 4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().catalogGlass(26.dp, 5.dp)) {
            val split = largeText && maxWidth < 520.dp
            val rows = destinations.chunked(if (split) 3 else destinations.size)
            Column {
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (split && row.size == 2) Spacer(Modifier.weight(.5f))
                        row.forEach { destination ->
                            val label = destination.label
                            val icon = destination.glyph
                            val primary = destination == RecoveryDestination.Add
                            val active = current == destination
                            val tint by animateColorAsState(
                                if (primary) Color.White else if (active) HubPalette.Accent else HubPalette.Muted,
                                tween(SelectionMotionMs), label = "Navigation icon",
                            )
                            val fill by animateColorAsState(
                                if (primary) HubPalette.Accent else if (active) HubPalette.Soft else Color.Transparent,
                                tween(SelectionMotionMs), label = "Navigation selection",
                            )
                            Column(
                                Modifier.weight(if (split && icon == "home") 1.28f else if (split && icon == "folder") 1.22f else 1f)
                                    .heightIn(min = 55.dp).clip(RoundedCornerShape(12.dp))
                                    .clickable(role = if (primary) Role.Button else Role.Tab) { onSelect(destination) }
                                    .semantics { contentDescription = label; if (!primary) selected = active }
                                    .padding(vertical = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (primary) {
                                    Box(Modifier.size(if (largeText) 36.dp else 50.dp)
                                        .catalogGlass(40.dp, 4.dp, active = true), contentAlignment = Alignment.Center) {
                                        Glyph(icon, Color.White, if (largeText) 22.dp else 30.dp)
                                    }
                                } else {
                                    Box(Modifier.size(39.dp, 26.dp).background(fill, RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center) { Glyph(icon, tint, 21.dp) }
                                }
                                if (!primary) {
                                    BasicText(label, style = HubType.Navigation.copy(
                                        color = tint, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                                        maxLines = if (split) 2 else 1,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 1.dp),
                                        overflow = TextOverflow.Ellipsis,
                                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = HubType.Navigation.fontSize,
                                            stepSize = .5.sp))
                                }
                            }
                        }
                        if (split && row.size == 2) Spacer(Modifier.weight(.5f))
                    }
                }
            }
        }
    }
}
