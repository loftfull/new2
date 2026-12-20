@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal fun LibraryEntry.isReel(): Boolean = instagramPostIdentity(url)?.first == "reel"

internal fun LibraryEntry.localReelVideo(store: LibraryStore): JSONObject? = content.firstOrNull {
    store.usableVideoFile(it) != null
}

@Composable internal fun ReelsViewer(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    onClose: () -> Unit,
    onDetails: (String) -> Unit,
    onFullscreen: (String, JSONObject, VideoPlayback) -> Unit = { id, _, _ -> onDetails(id) },
    resumedPlayback: Map<String, VideoPlayback> = emptyMap(),
    onPlaybackEnd: ((String, JSONObject, VideoPlayback) -> Unit)? = null,
    onFrame: (LibraryEntry, org.json.JSONObject, Long) -> Unit = { _, _, _ -> },
    onRetry: ((String) -> Unit)? = null,
    onOpenSource: ((String) -> Unit)? = null,
) {
    val pager = rememberPagerState(pageCount = { entries.size })
    var positions by rememberSaveable { mutableStateOf(hashMapOf<String, Long>()) }
    var videoZoom by remember(pager.currentPage) { mutableFloatStateOf(1f) }
    val (background, selectBackground) = rememberViewerBackground(reels = true)
    Column(Modifier.fillMaxSize().background(background.bottom).testTag("reels-viewer")) {
        Row(Modifier.fillMaxWidth().background(HubPalette.Surface).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Reels", Modifier.weight(1f), color = HubPalette.Ink, fontSize = 18.sp)
            if (entries.isNotEmpty()) Text("${pager.currentPage + 1} / ${entries.size}", color = HubPalette.Muted, fontSize = 12.sp)
            HubIcon("close", "Закрыть Reels", onClose)
        }
        VerticalPager(state = pager, userScrollEnabled = videoZoom <= 1.01f, modifier = Modifier.fillMaxWidth().weight(1f).testTag("reels-pages"), key = { entries.getOrNull(it)?.id ?: it }) { index ->
            Column(Modifier.fillMaxSize()) {
                val entry = entries.getOrNull(index) ?: return@VerticalPager
                val asset = entry.localReelVideo(store)
                val clip = asset?.let { store.usableVideoFile(it) }
                val active = index == pager.settledPage
                val poster = entry.cover
                val cover = poster?.let(store::localFile)
                val mediaBackdrop = rememberMediaBackdrop(background, image = cover, video = clip)
                val duration = videoTimeLabel(asset, clip)
                Box(Modifier.fillMaxWidth().weight(1f).background(mediaBackdrop.brush())) {
                    if (clip != null && active) {
                        key(clip) {
                            val playbackKey = videoPlaybackKey(entry.id, asset)
                            val resumed = resumedPlayback[playbackKey]
                            MediaPlayer(clip, Modifier.fillMaxSize(), loop = true, playingAllowed = !pager.isScrollInProgress,
                                fullscreen = true,
                                initialMs = resumed?.positionMs ?: positions[playbackKey] ?: 0,
                                autoPlay = resumed?.playing ?: true, restoredPlayback = resumed != null,
                                onPlaybackEnd = { onPlaybackEnd?.invoke(entry.id, asset, it) },
                                onPosition = { time ->
                                    if (positions[playbackKey] != time) positions = HashMap(positions).apply { put(playbackKey, time) }
                                },
                                onZoom = { videoZoom = it },
                                backdrop = mediaBackdrop.bottom, poster = cover, posterFraming = poster?.let(entry::imageFraming),
                                description = entry.readerTitle,
                                inlineBadge = { CompactVideoBadge(reel = true, duration) },
                                onFull = { onFullscreen(entry.id, asset, it) }, onFrame = { onFrame(entry, asset, it) },
                                videoOptions = { close ->
                                    Text("Фон Reels", Modifier.padding(horizontal = 16.dp), color = HubPalette.Muted, fontSize = 12.sp)
                                    BackgroundOptions(background) { selectBackground(it); close() }
                                })
                        }
                    } else if (cover != null || clip != null) {
                        LocalPicture(cover, entry.readerTitle, Modifier.fillMaxSize(), fit = true, target = 1600, videoFile = clip,
                            framing = poster?.let(entry::imageFraming), preferVideoFrame = clip != null)
                    }
                    if (clip == null && active) {
                        val pending = entry.importState in setOf(ImportState.Queued, ImportState.Processing)
                        val status = when (entry.importState) {
                            ImportState.Queued -> "Видео в очереди на загрузку"
                            ImportState.Processing -> "Видео загружается"
                            ImportState.Cancelled -> "Загрузка отменена"
                            else -> "Видео не загружено"
                        }
                        Surface(Modifier.align(Alignment.Center).padding(16.dp).widthIn(max = 340.dp),
                            shape = RoundedCornerShape(12.dp), color = HubPalette.Surface, contentColor = HubPalette.Ink) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                                    if (pending) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = HubPalette.Accent)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(status, textAlign = TextAlign.Center)
                                }
                                if (entry.url.isNotBlank() && (onRetry != null || onOpenSource != null)) {
                                    FlowRow(horizontalArrangement = Arrangement.Center) {
                                        if (onRetry != null && (pending || entry.importState in setOf(ImportState.Partial, ImportState.Failed, ImportState.Error, ImportState.Ready, ImportState.Cancelled))) {
                                            TextButton(onClick = { onRetry(entry.id) }, enabled = !pending) { Text("Повторить") }
                                        }
                                        if (onOpenSource != null) TextButton(onClick = { onOpenSource(entry.url) }) { Text("Открыть источник") }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().background(HubPalette.Surface).navigationBarsPadding().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.readerTitle, Modifier.weight(1f), color = HubPalette.Ink, fontSize = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (clip == null) ReelsBackgroundMenu(background, selectBackground)
                    TextButton(onClick = { onDetails(entry.id) }) { Text("Материал") }
                }
            }
        }
        if (entries.isEmpty()) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("В текущей подборке нет Reels", color = MediaBackdrop(background.top, background.bottom).ink)
        }
    }
}
