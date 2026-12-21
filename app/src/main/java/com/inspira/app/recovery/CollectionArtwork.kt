package com.inspira.app.recovery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.inspira.app.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CollectionArtworkTile(
    val entryId: String,
    val attachmentId: String,
    val sha256: String,
    val file: File,
)

/** Recent visible member images, one per material, deduplicated by bytes. */
internal fun collectionArtworkTiles(entries: List<LibraryEntry>, store: LibraryStore): List<CollectionArtworkTile> {
    val result = mutableListOf<CollectionArtworkTile>()
    val seen = mutableSetOf<String>()
    for (entry in entries.sortedByDescending(LibraryEntry::savedAt)) {
        val candidates = (listOfNotNull(entry.localCover(store)) + entry.visualAttachments.filter {
            !isVcSocialCover(it.text("originUrl")) &&
            it.text("role") !in setOf("FRAME", "EDITED")
        }).distinctBy { it.text("id") }
        val selected = candidates.firstNotNullOfOrNull { asset ->
            if (!asset.text("mimeType").startsWith("image/")) return@firstNotNullOfOrNull null
            val file = store.localFile(asset)?.takeIf { it.length() > 0 } ?: return@firstNotNullOfOrNull null
            val sha = asset.text("sha256").lowercase()
            if (sha in seen) return@firstNotNullOfOrNull null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@firstNotNullOfOrNull null
            CollectionArtworkTile(entry.id, asset.text("id"), sha, file)
        } ?: continue
        seen += selected.sha256
        result += selected
        if (result.size == 4) break
    }
    return result
}

@Composable
private fun artworkTiles(entries: List<LibraryEntry>, store: LibraryStore): List<CollectionArtworkTile> {
    val tiles by key(entries, store) {
        produceState(emptyList<CollectionArtworkTile>()) {
            value = withContext(Dispatchers.IO) { collectionArtworkTiles(entries, store) }
        }
    }
    return tiles
}

/**
 * Automatic covers are made from this collection's current members. Explicit
 * user photos/presets and their style remain overrides. A name alone produces
 * a category pictogram rather than pretending a stock image belongs to it.
 */
@Composable
internal fun CollectionArtwork(
    name: String,
    cover: CollectionCover,
    file: File?,
    entries: List<LibraryEntry>,
    store: LibraryStore,
    modifier: Modifier = Modifier,
) {
    val appearance = remember(name) { topicAppearance(name) }
    val starter = starterCollections.firstOrNull { it.name.equals(name, ignoreCase = true) }
    val automatic = cover.preset == CoverPreset.Automatic
    val tiles = artworkTiles(if (automatic && file == null) entries else emptyList(), store)
    val preset = cover.preset.takeUnless { automatic } ?: CoverPreset.forName(name)
    val image = if (automatic) null else when (preset) {
        CoverPreset.Tech -> R.drawable.home_workspace
        CoverPreset.Design -> R.drawable.home_sketches
        CoverPreset.Travel -> R.drawable.home_mountains
        CoverPreset.Daily -> R.drawable.home_morning
        else -> null
    }
    val color = when (cover.style) {
        CoverStyle.Cool -> TopicColor.Blue
        CoverStyle.Warm -> TopicColor.Clay
        CoverStyle.Mono -> TopicColor.Slate
        CoverStyle.Natural -> starter?.color?.takeIf { automatic } ?: when (preset) {
            CoverPreset.Tech, CoverPreset.Auto -> TopicColor.Blue
            CoverPreset.Design -> TopicColor.Rose
            CoverPreset.Business -> TopicColor.Teal
            CoverPreset.Travel -> TopicColor.Sky
            CoverPreset.Reading, CoverPreset.Food -> TopicColor.Amber
            else -> appearance.color
        }
    }
    val filter = if (cover.style == CoverStyle.Mono)
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
    Box(modifier.background(color.surface).testTag("collection-artwork-$name"), contentAlignment = Alignment.Center) {
        when {
            file != null -> LocalPicture(file, "", Modifier.fillMaxSize().testTag("collection-custom-cover-$name"),
                target = 540, colorFilter = filter)
            automatic && tiles.isNotEmpty() -> ArtworkMosaic(tiles, "collection-mosaic-$name", Modifier.fillMaxSize(), filter)
            image != null -> Image(painterResource(image), null, Modifier.fillMaxSize()
                .testTag("collection-preset-cover-$name"), contentScale = ContentScale.Crop, colorFilter = filter)
            automatic && starter != null -> Glyph(starter.icon, color.ink, 36.dp)
            else -> {
                val glyph = if (automatic) appearance.icon else when (preset) {
                    CoverPreset.Business -> TopicIcon.Finance
                    CoverPreset.Auto -> TopicIcon.Car
                    CoverPreset.Food -> TopicIcon.Food
                    CoverPreset.Reading -> TopicIcon.Learning
                    else -> appearance.icon
                }
                Box(Modifier.size(64.dp).background(HubPalette.Surface.copy(alpha = .82f), RoundedCornerShape(18.dp))
                    .testTag("collection-semantic-cover-$name"), contentAlignment = Alignment.Center) {
                    Icon(painterResource(glyph.drawable), null, Modifier.size(37.dp), tint = color.ink)
                }
            }
        }
        if (file != null || image != null || automatic && tiles.isNotEmpty()) {
            val tint = when (cover.style) {
                CoverStyle.Cool -> Color(0x443275AD)
                CoverStyle.Warm -> Color(0x44CF7836)
                CoverStyle.Mono -> Color(0x1035485C)
                CoverStyle.Natural -> Color.Transparent
            }
            if (tint != Color.Transparent) Box(Modifier.matchParentSize().background(tint))
        }
    }
}

@Composable
private fun ArtworkMosaic(
    tiles: List<CollectionArtworkTile>,
    tag: String,
    modifier: Modifier,
    filter: ColorFilter? = null,
) {
    val gap = 2.dp
    @Composable fun Tile(index: Int, cell: Modifier) {
        LocalPicture(tiles[index].file, "", cell.testTag("$tag-tile-$index"), target = 540, colorFilter = filter)
    }
    Box(modifier.testTag(tag)) {
        when (tiles.size) {
            1 -> Tile(0, Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Tile(0, Modifier.weight(1.6f).fillMaxHeight())
                Tile(1, Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Tile(0, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    Tile(1, Modifier.weight(1f).fillMaxWidth())
                    Tile(2, Modifier.weight(1f).fillMaxWidth())
                }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                for (row in 0..1) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (column in 0..1) Tile(row * 2 + column, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}
