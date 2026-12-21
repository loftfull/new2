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
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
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

internal fun LibraryEntry.isReel(): Boolean = instagramPostIdentity(url)?.first == "reel" && expectsInstagramVideo()

internal fun LibraryEntry.localInstagramVideo(store: LibraryStore): JSONObject? {
    val currentIds = web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty()
    val playable = content.filter { store.usableVideoFile(it) != null }
    return currentIds.firstNotNullOfOrNull { id -> playable.firstOrNull { it.text("id") == id } }
        ?: playable.firstOrNull()
}

@Composable internal fun ReelsViewer(
    entries: List<LibraryEntry>,
    store: LibraryStore,
    onClose: () -> Unit,
    onDetails: (String) -> Unit,
    onFullscreen: (String, JSONObject, VideoPlayback) -> Unit = { id, _, _ -> onDetails(id) },
    resumedPlayback: Map<String, VideoPlayback> = emptyMap(),
    playingAllowed: Boolean = true,
    onPlaybackEnd: ((String, JSONObject, VideoPlayback) -> Unit)? = null,
    onFrame: (LibraryEntry, org.json.JSONObject, Long) -> Unit = { _, _, _ -> },
    onSave: ((JSONObject) -> Unit)? = null,
    onShare: ((JSONObject) -> Unit)? = null,
    onRetry: ((String) -> Unit)? = null,
    onOpenSource: ((String) -> Unit)? = null,
    onPlaybackPosition: ((Long) -> Unit)? = null,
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
                val asset = entry.localInstagramVideo(store)
                val clip = asset?.let { store.usableVideoFile(it) }
                val active = index == pager.settledPage
                val poster = entry.cover
                val cover = poster?.let(store::localFile)
                val mediaBackdrop = rememberMediaBackdrop(background, image = cover, video = clip)
                val duration = videoTimeLabel(asset, clip)
                Box(Modifier.fillMaxWidth().weight(1f).background(mediaBackdrop.brush())) {
                    if (clip != null && active) {
                        // The pager is saveable. The player restores from the latest playback
                        // history, including any changes made in the fullscreen viewer.
                        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                            key(clip) {
                                val playbackKey = videoPlaybackKey(entry.id, asset)
                                val resumed = resumedPlayback[playbackKey]
                                MediaPlayer(clip, Modifier.fillMaxSize(), loop = true, playingAllowed = playingAllowed && !pager.isScrollInProgress,
                                    initialMs = positions[playbackKey] ?: 0, resume = resumed,
                                    onPlaybackEnd = { onPlaybackEnd?.invoke(entry.id, asset, it) },
                                    onPosition = { time ->
                                        if (positions[playbackKey] != time) positions = HashMap(positions).apply { put(playbackKey, time) }
                                        onPlaybackPosition?.invoke(time)
                                    },
                                    onZoom = { videoZoom = it },
                                    backdrop = mediaBackdrop.bottom, poster = cover, posterFraming = poster?.let(entry::imageFraming),
                                    description = entry.readerTitle,
                                    reelPreview = true, reelsDuration = duration,
                                    onSaveVideo = onSave?.let { save -> { save(asset) } },
                                    onShareVideo = onShare?.let { share -> { share(asset) } },
                                    onFull = { onFullscreen(entry.id, asset, it) }, onFrame = { onFrame(entry, asset, it) },
                                    expectedAspect = assetAspectRatio(asset),
                                    videoBackground = background, onBackground = selectBackground)
                            }
                        }
                    } else if (cover != null || clip != null) {
                        LocalPicture(cover, entry.readerTitle, Modifier.fillMaxSize(), fit = true, target = 1600, videoFile = clip,
                            framing = poster?.let(entry::imageFraming), preferVideoFrame = clip != null)
                    }
                    if (clip == null && active) {
                        val pending = entry.state in setOf("QUEUED", "PROCESSING")
                        val status = when (entry.state) {
                            "QUEUED" -> "Видео в очереди на загрузку"
                            "PROCESSING" -> "Видео загружается"
                            "CANCELLED" -> "Загрузка отменена"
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
                                        if (onRetry != null && (pending || entry.state in setOf("PARTIAL", "FAILED", "ERROR", "READY", "CANCELLED"))) {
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
