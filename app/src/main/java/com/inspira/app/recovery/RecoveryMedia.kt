@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.unit.sp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.BitmapImage
import coil3.decode.BitmapFactoryDecoder
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

internal data class VideoPlayback(
    val positionMs: Long,
    val playing: Boolean,
    val muted: Boolean = false,
    val speed: Float = 1f,
    val repeat: Boolean = false,
) : java.io.Serializable

private const val VideoPlaybackCacheLimit = 64

internal fun MutableMap<String, VideoPlayback>.storePlayback(key: String, playback: VideoPlayback) {
    remove(key)
    put(key, playback)
    while (size > VideoPlaybackCacheLimit) remove(keys.first())
}

@Composable
internal fun rememberVideoPlaybackHistory(): MutableMap<String, VideoPlayback> = rememberSaveable(
    saver = Saver<MutableMap<String, VideoPlayback>, ArrayList<Pair<String, VideoPlayback>>>(
        save = { ArrayList(it.toList()) },
        restore = { it.toMap(LinkedHashMap()) },
    ),
) { linkedMapOf() }

@Composable internal fun LocalPicture(file:File?,description:String,modifier:Modifier=Modifier,fit:Boolean=false,target:Int=768,videoFile: File? = null,
    colorFilter: androidx.compose.ui.graphics.ColorFilter? = null, framing: ImageFraming? = null,
    onFramingChange: ((ImageFraming) -> Unit)? = null,
    catalogCover: CoverMotionKey? = null, coverShape: Shape? = null,
    onPictureReady: ((android.graphics.Bitmap?) -> Unit)? = null,
    preferVideoFrame: Boolean = false,
    fillFramingBounds: Boolean = false,
) {
    val context = LocalContext.current
    val motion = LocalCatalogCoverMotion.current?.takeIf { it.entryId == catalogCover?.entryId }
    val contentScale = if (fit) ContentScale.Fit else ContentScale.Crop
    val bitmap by key(file, videoFile, target, preferVideoFrame) {
        produceState<android.graphics.Bitmap?>(null) {
            suspend fun decodePoster() = file?.let {
                val result = context.imageLoader.execute(localPictureRequest(context, it, target))
                ((result as? SuccessResult)?.image as? BitmapImage)?.bitmap
            }
            suspend fun decodeFrame() = videoFile?.let { video ->
                withContext(Dispatchers.IO) { videoThumbnail(video, target) }
            }
            value = if (preferVideoFrame) decodeFrame() ?: decodePoster() else decodePoster() ?: decodeFrame()
        }
    }
    val decoded = bitmap
    if (onPictureReady != null) SideEffect { onPictureReady(decoded) }
    val picture = decoded ?: catalogCover?.let { motion?.preview?.get(it) }
    val imageModifier = if (picture != null && motion != null && catalogCover != null && coverShape != null && file != null)
        Modifier.catalogCoverMotion(motion, catalogCover, coverShape).then(modifier)
    else modifier
    if (picture != null && framing != null) {
        val composeBitmap = remember(picture) { picture.asImageBitmap() }
        FramedImage(composeBitmap, description, framing, imageModifier, colorFilter, onFramingChange,
            fillBounds = fillFramingBounds)
    } else if (picture != null) {
        Image(picture.asImageBitmap(), description.takeIf(String::isNotBlank), imageModifier,
            contentScale = contentScale, colorFilter = colorFilter)
    } else {
        PicturePlaceholder(imageModifier)
    }
}

private val localImageDecoder = BitmapFactoryDecoder.Factory()

internal fun localPictureRequest(context: Context, file: File, target: Int): ImageRequest =
    ImageRequest.Builder(context)
        .data(file)
        .decoderFactory(localImageDecoder)
        .size(target * 2, target * 2)
        .scale(Scale.FIT)
        .precision(Precision.INEXACT)
        .allowHardware(false)
        .diskCachePolicy(CachePolicy.DISABLED)
        .networkCachePolicy(CachePolicy.DISABLED)
        .build()

@Composable
private fun PicturePlaceholder(modifier: Modifier) {
    Box(modifier.background(HubPalette.Soft), contentAlignment = Alignment.Center) {
        Glyph("image", HubPalette.Muted, 24.dp)
    }
}

internal fun android.media.MediaMetadataRetriever.videoDisplaySize(): android.util.Size? {
    val width = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
    val height = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
    if (width <= 0 || height <= 0) return null
    val rotation = extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
    return if (Math.floorMod(rotation, 180) == 90) android.util.Size(height, width) else android.util.Size(width, height)
}

internal fun readVideoDisplayRatio(file: File): Float? = runCatching {
    val retriever = android.media.MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        retriever.videoDisplaySize()?.let { it.width.toFloat() / it.height }
    } finally {
        retriever.release()
    }
}.getOrNull()

@Composable
internal fun rememberVideoDisplayRatio(asset: JSONObject?, file: File?): Float? = key(file, asset) {
    val metadata = assetAspectRatio(asset)
    val ratio by produceState(metadata) {
        value = withContext(Dispatchers.IO) { file?.let(::readVideoDisplayRatio) ?: metadata }
    }
    ratio
}

internal fun videoThumbnail(file: File, target: Int, timeUs: Long = 0): android.graphics.Bitmap? = runCatching {
    android.media.MediaMetadataRetriever().run {
        try {
            setDataSource(file.path)
            val size = videoDisplaySize() ?: return@run null
            val (width, height) = size.width to size.height
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                val ratio = minOf(1f, target.toFloat() / maxOf(width, height))
                val scaledWidth = (width * ratio).toInt().coerceAtLeast(1)
                val scaledHeight = (height * ratio).toInt().coerceAtLeast(1)
                if (timeUs == 0L) getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    scaledWidth, scaledHeight) ?: frameAtTime
                else getScaledFrameAtTime(timeUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST, scaledWidth, scaledHeight)
                    ?: getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, scaledWidth, scaledHeight)
            } else if (width.toLong() * height <= 2_500_000L) {
                if (timeUs == 0L) frameAtTime
                else getFrameAtTime(timeUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: frameAtTime
            } else null
        } finally {
            release()
        }
    }
}.getOrNull()

@Suppress("DEPRECATION")
internal fun orientJpeg(bitmap: android.graphics.Bitmap, file: File): android.graphics.Bitmap {
    val orientation = runCatching {
        android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
    }.getOrDefault(1)
    val matrix = android.graphics.Matrix()
    when (orientation) {
        2 -> matrix.setScale(-1f, 1f)
        3 -> matrix.setRotate(180f)
        4 -> matrix.setScale(1f, -1f)
        5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        6 -> matrix.setRotate(90f)
        7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        8 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    return android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        .also { if (it !== bitmap) bitmap.recycle() }
}
internal fun LibraryEntry.instagramMediaOrder(): List<String> {
    if (source != "Instagram") return emptyList()
    return web?.optJSONArray("instagramOriginalIds")?.strings().orEmpty().ifEmpty {
        readerBlocks.filter { it.text("kind") in setOf("IMAGE", "VIDEO") }
            .map { it.text("attachmentId") }.filter(String::isNotBlank).distinct()
    }
}

internal fun galleryAssets(entry: LibraryEntry, requestedId: String?): List<JSONObject> {
    val visuals = entry.visualAttachments.filter {
        val mime = it.text("mimeType")
        mime.startsWith("image/") || mime.startsWith("video/")
    }
    val selectedDerivative = visuals.find { it.text("id") == requestedId && it.text("role") in setOf("FRAME", "EDITED") }
    if (selectedDerivative != null) {
        return visuals.filter { it.text("role") in setOf("FRAME", "EDITED") }
    }
    val originals = visuals.filter { it.text("role") in setOf("CONTENT", "ORIGINAL", "") }
    if (originals.isEmpty() && requestedId == null && entry.hiddenMedia.isNotEmpty()) return emptyList()
    val socialOrder = entry.orderedSocialMedia
    val order = entry.instagramMediaOrder().ifEmpty {
        if ((entry.web?.optInt("pinterestExpectedAssets") ?: 0) > 0) {
            entry.readerBlocks.filter { it.text("kind") == "IMAGE" }.map { it.text("attachmentId") }.filter(String::isNotBlank)
        } else socialOrder
    }
    val byId = originals.associateBy { it.text("id") }
    val ordered = if (socialOrder.isNotEmpty()) {
        order.mapNotNull(byId::get) + originals.filter { it.text("id") !in order }
    } else if (requestedId == null || requestedId in order) {
        order.mapNotNull(byId::get).ifEmpty { originals }
    } else originals.filter { it.text("id") !in order }
    val requested = visuals.find { it.text("id") == requestedId }
    return if (originals.isEmpty()) visuals.filter { it.text("role") !in setOf("FRAME", "EDITED") }.ifEmpty { listOfNotNull(requested) }
    else if (requested == null || requested in originals) ordered.distinctBy {
        if (entry.isCombinedPhotoCarousel) it.text("id")
        else it.text("recoveryOriginalSha256").ifBlank { it.text("sha256") }.ifBlank { it.text("id") }
    }
    else listOf(requested)
}

/** Inline chrome is a separate measured row; fullscreen chrome animates only on demand. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable internal fun MediaPlayer(
    file: File,
    modifier: Modifier = Modifier,
    loop: Boolean = false,
    playingAllowed: Boolean = true,
    initialMs: Long = 0,
    chromeVisible: Boolean = false,
    onToggleChrome: (() -> Unit)? = null,
    onFull: ((VideoPlayback) -> Unit)? = null,
    onCollapse: (() -> Unit)? = null,
    onFrame: ((Long) -> Unit)? = null,
    onSaveVideo: (() -> Unit)? = null,
    onShareVideo: (() -> Unit)? = null,
    onCollectVideo: (() -> Unit)? = null,
    backdrop: Color = Color.Black,
    onPosition: ((Long) -> Unit)? = null,
    videoBackground: ViewerBackground? = null,
    onBackground: ((ViewerBackground) -> Unit)? = null,
    onAdjustCover: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    autoPlay: Boolean = true,
    poster: File? = null,
    description: String = "Видео",
    fullscreen: Boolean = false,
    reelPreview: Boolean = false,
    reelsDuration: String? = null,
    onZoom: (Float) -> Unit = {},
    posterFraming: ImageFraming? = null,
    onPlaybackReader: (((() -> VideoPlayback)?) -> Unit)? = null,
    inlinePictureHeight: Dp? = null,
    inlineViewportHeight: Dp? = null,
    fillInlineFrame: Boolean = false,
    onPlaybackEnd: ((VideoPlayback) -> Unit)? = null,
    showCoverPlay: Boolean = false,
    resume: VideoPlayback? = null,
    expectedAspect: Float? = null,
    onTouchBounds: ((Rect) -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember(file) { mutableStateOf<ExoPlayer?>(null) }
    var playbackState by remember(file) { mutableIntStateOf(Player.STATE_IDLE) }
    var playbackError by remember(file) { mutableStateOf(false) }
    var speed by rememberSaveable(file) { mutableFloatStateOf(resume?.speed ?: 1f) }
    var muted by rememberSaveable(file) { mutableStateOf(resume?.muted ?: false) }
    var looping by rememberSaveable(file) { mutableStateOf(resume?.repeat ?: loop) }
    val startPlaying = resume?.playing ?: autoPlay
    val startPosition = (resume?.positionMs ?: initialMs).coerceAtLeast(0L)
    val isRestored = resume != null
    var wantsPlayback by rememberSaveable(file) { mutableStateOf(startPlaying) }
    var hasFrame by remember(file) { mutableStateOf(false) }
    var hasPlayed by remember(file) { mutableStateOf(false) }
    var hasPrepared by remember(file) { mutableStateOf(false) }
    var isPlaying by remember(file) { mutableStateOf(false) }
    var position by rememberSaveable(file) { mutableLongStateOf(startPosition) }
    var durationMs by remember(file) { mutableLongStateOf(0L) }
    var aspect by remember(file) { mutableFloatStateOf(0f) }
    var speedMenu by rememberSaveable(file) { mutableStateOf(false) }
    var backgroundMenu by rememberSaveable(file) { mutableStateOf(false) }
    var seekMenu by rememberSaveable(file) { mutableStateOf(false) }
    var moreMenu by rememberSaveable(file) { mutableStateOf(false) }
    val playerPreferences = remember(context) { context.getSharedPreferences("video_player", Context.MODE_PRIVATE) }
    var seekSeconds by remember(playerPreferences) { mutableIntStateOf(videoSeekInterval(playerPreferences.getInt("seek_seconds", 10))) }
    DisposableEffect(playerPreferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
            if (key == "seek_seconds") seekSeconds = videoSeekInterval(preferences.getInt(key, 10))
        }
        playerPreferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { playerPreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var seeking by remember(file) { mutableStateOf(false) }
    var destination by remember(file) { mutableFloatStateOf(startPosition.toFloat()) }
    var positionBeforeScrub by remember(file) { mutableLongStateOf(startPosition) }
    var leavingPlayer by remember(file) { mutableStateOf(false) }
    val allow by rememberUpdatedState(playingAllowed)
    val toggleChrome by rememberUpdatedState(onToggleChrome)
    val positionCallback by rememberUpdatedState(onPosition)
    val fullCallback by rememberUpdatedState(onFull)
    val endCallback by rememberUpdatedState(onPlaybackEnd)
    val ready = !playbackError && (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED)
    val canSeek = !playbackError && hasPrepared && durationMs > 0 && player?.isCurrentMediaItemSeekable == true
    val buffering = playbackState == Player.STATE_BUFFERING && wantsPlayback
    var resumedActivity by remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val videoRequested = resumedActivity && playingAllowed && wantsPlayback && !playbackError && !leavingPlayer
    DisposableEffect(videoRequested) {
        if (videoRequested) instagramPlaybackActivity(true)
        onDispose { if (videoRequested) instagramPlaybackActivity(false) }
    }
    val audioAttributes = remember { AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).build() }

    fun currentPosition() = if (hasPrepared) player?.currentPosition ?: position else position
    fun snapshot() = VideoPlayback(if (seeking) positionBeforeScrub else currentPosition(), wantsPlayback, muted, speed, looping)
    fun publishPosition() { position = currentPosition(); positionCallback?.invoke(position) }
    fun syncPlayback(media: ExoPlayer) {
        val active = allow && !leavingPlayer && !playbackError && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (active && media.playbackState == Player.STATE_IDLE) media.prepare()
        media.playWhenReady = active && wantsPlayback
    }
    fun finishScrub(target: Long) {
        seeking = false
        player?.let { media ->
            media.setScrubbingModeEnabled(false)
            media.seekTo(target)
            syncPlayback(media)
        }
        position = target
        positionCallback?.invoke(target)
    }
    fun togglePlayback() {
        if (playbackError) {
            playbackError = false
            hasFrame = false
            wantsPlayback = true
        } else {
            wantsPlayback = !wantsPlayback
        }
        player?.let { media ->
            if (wantsPlayback && media.playbackState == Player.STATE_ENDED) media.seekTo(0)
            syncPlayback(media)
            if (!wantsPlayback) publishPosition()
        }
    }
    fun pause() {
        publishPosition()
        wantsPlayback = false
        player?.pause()
    }
    fun enterFullscreen() {
        val state = snapshot()
        leavingPlayer = true
        player?.pause()
        fullCallback?.invoke(state)
    }
    fun collapseFullscreen() {
        leavingPlayer = true
        player?.pause()
        onCollapse?.invoke()
    }

    DisposableEffect(context, file, lifecycle) {
        val media = ExoPlayer.Builder(context).build()
        media.volume = if (muted) 0f else 1f
        media.setAudioAttributes(audioAttributes, !muted)
        media.setHandleAudioBecomingNoisy(true)
        media.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        media.setPlaybackSpeed(speed)
        media.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), position)
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playbackState = player.playbackState
                if (player.playbackState == Player.STATE_READY) {
                    hasPrepared = true
                    if (player.duration >= 0) durationMs = player.duration
                }
                isPlaying = player.isPlaying
                if (player.isPlaying) hasPlayed = true
                if (!seeking && events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED) {
                    wantsPlayback = false
                    player.pause()
                    publishPosition()
                }
                if (!seeking && events.contains(Player.EVENT_POSITION_DISCONTINUITY)) publishPosition()
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
            override fun onRenderedFirstFrame() { hasFrame = true }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)) {
                    wantsPlayback = false
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (seeking) {
                    seeking = false
                    position = positionBeforeScrub
                    media.setScrubbingModeEnabled(false)
                }
                playbackError = true
                wantsPlayback = false
                hasFrame = false
                durationMs = 0
            }
        }
        player = media
        onPlaybackReader?.invoke(::snapshot)
        media.addListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumedActivity = false
                    if (seeking) {
                        seeking = false
                        media.setScrubbingModeEnabled(false)
                        media.seekTo(positionBeforeScrub)
                    }
                    publishPosition()
                    media.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    resumedActivity = true
                    syncPlayback(media)
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        syncPlayback(media)
        onDispose {
            lifecycle.removeObserver(observer)
            media.removeListener(listener)
            val finalPlayback = snapshot()
            positionCallback?.invoke(finalPlayback.positionMs)
            endCallback?.invoke(finalPlayback)
            onPlaybackReader?.invoke(null)
            media.release()
        }
    }
    LaunchedEffect(playingAllowed, player) {
        if (!playingAllowed && seeking) finishScrub(positionBeforeScrub) else player?.let(::syncPlayback)
    }
    LaunchedEffect(seeking, player) {
        if (!seeking) return@LaunchedEffect
        val media = player ?: return@LaunchedEffect
        var sent = -1L
        while (seeking) {
            val target = boundedVideoSeek(destination, durationMs)
            if (target != sent) {
                // Keep the player out of ENDED during the drag so only the final target can end playback.
                media.seekTo(target.coerceAtMost((durationMs - 1).coerceAtLeast(0)))
                sent = target
            }
            kotlinx.coroutines.delay(65)
        }
    }
    LaunchedEffect(isPlaying, seeking) {
        if (isPlaying && !seeking) {
            while (true) {
                publishPosition()
                kotlinx.coroutines.delay(300)
            }
        }
    }
    var localChrome by remember(file) { mutableStateOf(isRestored && !startPlaying) }
    var viewport by remember(file) { mutableStateOf(VideoViewport(1f, 0f, 0f)) }
    var fillFrame by rememberSaveable(file) { mutableStateOf(false) }
    val zoomCallback by rememberUpdatedState(onZoom)
    val visibleChrome = if (onToggleChrome != null) chromeVisible else localChrome
    val canExpand = !fullscreen && onFull != null
    val canCollapse = fullscreen && onCollapse != null
    val modeButtonVisible = canExpand || canCollapse
    fun toggleControls() { if (onToggleChrome != null) toggleChrome?.invoke() else localChrome = !localChrome }
    fun setControls(visible: Boolean) {
        if (!visible) {
            speedMenu = false
            backgroundMenu = false
            seekMenu = false
            moreMenu = false
        }
        if (visibleChrome != visible) toggleControls()
    }
    var interaction by remember { mutableIntStateOf(0) }
    val setVideoControls by rememberUpdatedState(::setControls)
    val tapPlayback by rememberUpdatedState({ togglePlayback(); setControls(true); interaction++ })
    val tapControls by rememberUpdatedState({ setControls(!visibleChrome) })
    LaunchedEffect(wantsPlayback, hasPlayed) {
        if (!wantsPlayback && hasPlayed) setVideoControls(true)
    }
    val playbackIsActive by rememberUpdatedState(isPlaying)
    var temporarySpeed by remember(file) { mutableStateOf(false) }
    val chromeTimeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        4_500L, containsIcons = true, containsText = true, containsControls = true,
    ) ?: 4_500L
    LaunchedEffect(visibleChrome) {
        if (!visibleChrome) {
            speedMenu = false
            backgroundMenu = false
            seekMenu = false
            moreMenu = false
        }
    }
    val menuOpen = speedMenu || backgroundMenu || seekMenu || moreMenu
    LaunchedEffect(visibleChrome, isPlaying, seeking, menuOpen, chromeTimeout, interaction) {
        if (visibleChrome && isPlaying && !seeking && !menuOpen) {
            kotlinx.coroutines.delay(chromeTimeout)
            setVideoControls(false)
        }
    }
    fun commitSeek() {
        if (!seeking) return
        finishScrub(boundedVideoSeek(destination, durationMs))
        interaction++
    }
    fun skip(delta: Long) {
        finishScrub((currentPosition() + delta).coerceIn(0L, durationMs))
        interaction++
    }
    fun setSpeed(value: Float) {
        speed = value
        player?.setPlaybackSpeed(value)
        speedMenu = false
        interaction++
    }
    val darkControls = videoBackground == ViewerBackground.Cinema ||
        (fullscreen && videoBackground == ViewerBackground.Gray)
    val panel = if (darkControls) Color(0xFF151922) else HubPalette.Surface
    val tint = if (darkControls) Color(0xFFF4F6FA) else HubPalette.Ink
    val secondary = if (darkControls) Color(0xFFAEB9CD) else HubPalette.Muted
    val accent = if (darkControls) Color(0xFFA5CBFF) else HubPalette.Accent

    @Composable fun BackgroundButton() {
        val selected = videoBackground ?: return
        val select = onBackground ?: return
        Box {
            VideoAction("wallpaper", "Фон просмотра", tint, accent, active = backgroundMenu) { backgroundMenu = true }
            DropdownMenu(backgroundMenu, { backgroundMenu = false }, containerColor = panel) {
                val options = ViewerBackground.entries.filter { fullscreen || it != ViewerBackground.Cinema }
                for (option in options) {
                    DropdownMenuItem(text = { Text(option.label, color = tint) },
                        modifier = Modifier.semantics { this.selected = option == selected },
                        leadingIcon = {
                            Box(Modifier.size(16.dp).background(option.bottom, RoundedCornerShape(4.dp)))
                        },
                        trailingIcon = if (option == selected) ({ Glyph("check", accent, 18.dp) }) else null,
                        onClick = {
                            select(option)
                            backgroundMenu = false
                            interaction++
                        })
                }
            }
        }
    }

    @Composable fun Transport(modifier: Modifier) {
        Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            val interval = seekSeconds * 1_000L
            val intervalLabel = if (seekSeconds == 1) "1 секунду" else "$seekSeconds секунд"
            VideoAction("seek-back", "Назад на $intervalLabel", tint, accent, enabled = canSeek, seekSeconds = seekSeconds) {
                skip(-interval)
            }
            val pauseShown = wantsPlayback && !playbackError
            VideoAction(if (pauseShown) "pause" else "play", when {
                playbackError -> "Повторить воспроизведение"
                pauseShown -> "Пауза"
                else -> "Воспроизвести видео"
            }, tint, accent, primary = true) { tapPlayback() }
            VideoAction("seek-forward", "Вперёд на $intervalLabel", tint, accent, enabled = canSeek, seekSeconds = seekSeconds) {
                skip(interval)
            }
            VideoAction(if (muted) "mute" else "volume", if (muted) "Включить звук" else "Выключить звук",
                tint, accent, active = muted) {
                muted = !muted
                player?.let { media ->
                    media.volume = if (muted) 0f else 1f
                    media.setAudioAttributes(audioAttributes, !muted)
                }
                interaction++
            }
            Box {
                VideoAction("seek", "Шаг перемотки", tint, accent, active = seekMenu, value = "$seekSeconds с") { seekMenu = true }
                DropdownMenu(seekMenu, { seekMenu = false }, containerColor = panel) {
                    for (seconds in VideoSeekIntervals) {
                        val selected = seekSeconds == seconds
                        DropdownMenuItem(text = { Text("$seconds с", color = tint) },
                            modifier = Modifier.semantics { this.selected = selected },
                            trailingIcon = if (selected) ({ Glyph("check", accent, 18.dp) }) else null,
                            onClick = {
                                seekSeconds = seconds
                                playerPreferences.edit().putInt("seek_seconds", seconds).apply()
                                seekMenu = false
                                interaction++
                            })
                    }
                }
            }
        }
    }

    @Composable fun Tools(modifier: Modifier) {
        FlowRow(modifier, horizontalArrangement = Arrangement.SpaceEvenly, itemVerticalAlignment = Alignment.CenterVertically) {
            Box {
                VideoAction(null, "Скорость воспроизведения", tint, accent, active = speedMenu,
                    value = playbackSpeedLabel(speed)) { speedMenu = true }
                DropdownMenu(speedMenu, { speedMenu = false }, containerColor = panel) {
                    for (value in listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)) {
                        val selected = speed == value
                        DropdownMenuItem(text = { Text(playbackSpeedLabel(value), color = tint) },
                            modifier = Modifier.semantics { this.selected = selected },
                            trailingIcon = if (selected) ({ Glyph("check", accent, 18.dp) }) else null,
                            onClick = { setSpeed(value) })
                    }
                }
            }
            VideoAction("loop", if (looping) "Отключить повтор" else "Повторять", tint, accent, active = looping) {
                looping = !looping
                player?.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                interaction++
            }
            onFrame?.let { action ->
                VideoAction("frame", "Сохранить кадр", tint, accent, enabled = ready && !seeking) {
                    val time = currentPosition()
                    pause()
                    action(time)
                }
            }
            onSaveVideo?.let { VideoAction("download", "Скачать видео", tint, accent, onClick = it) }
            onShareVideo?.let { VideoAction("share", "Поделиться видео", tint, accent, onClick = it) }
            val canFrameCover = onAdjustCover != null && !wantsPlayback
            if (canFrameCover) {
                VideoAction("crop", "Настроить ракурс обложки", tint, accent, onClick = requireNotNull(onAdjustCover))
            }
            val resetZoom = viewport.scale > 1.01f
            if (onCollectVideo != null || onRemove != null || resetZoom ||
                (!fullscreen && onBackground != null)) {
                Box {
                    VideoAction("more", "Другие действия с видео", tint, accent, active = moreMenu) { moreMenu = true }
                    DropdownMenu(moreMenu, { moreMenu = false }, containerColor = panel) {
                        @Composable fun Action(icon: String, label: String, color: Color = tint, run: () -> Unit) {
                            DropdownMenuItem(
                                text = { Text(label, color = color) },
                                leadingIcon = { Glyph(icon, color, 20.dp) },
                                onClick = { moreMenu = false; interaction++; run() },
                            )
                        }
                        onCollectVideo?.let { Action("folder", "Это видео в коллекцию", run = it) }
                        if (!fullscreen && videoBackground != null && onBackground != null) {
                            for (option in ViewerBackground.entries.filterNot { it == ViewerBackground.Cinema }) {
                                if (option == videoBackground) continue
                                Action("wallpaper", "Фон · ${option.label}") { onBackground(option) }
                            }
                        }
                        if (resetZoom) Action("reset", "Сбросить масштаб") {
                            viewport = VideoViewport(1f, 0f, 0f)
                            zoomCallback(1f)
                        }
                        onRemove?.let { Action("trash", "Убрать видео из карусели", HubPalette.Danger, it) }
                    }
                }
            }
        }
    }

    @Composable fun Controls(shortWindow: Boolean, maxPanelHeight: Dp) {
        val current = if (seeking) destination else position.toFloat()
        Surface(Modifier.fillMaxWidth().heightIn(max = maxPanelHeight).testTag("video-controls"),
            shape = if (fullscreen) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            color = panel, contentColor = tint) {
            Column(Modifier.windowInsetsPadding(
                if (fullscreen) WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                else WindowInsets(0, 0, 0, 0)
            ).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(playbackTime(current.toLong()), color = secondary, fontSize = 12.sp, maxLines = 1,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                    MediaSlider(value = current.coerceIn(0f, durationMs.coerceAtLeast(1).toFloat()),
                        onValueChange = { value ->
                            if (!seeking) {
                                positionBeforeScrub = currentPosition()
                                player?.setScrubbingModeEnabled(true)
                                seeking = true
                            }
                            destination = value
                        }, onValueChangeFinished = ::commitSeek,
                        valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(), enabled = canSeek,
                        playbackScrubber = true,
                        colors = if (darkControls) MediaSliderColors(accent, Color(0xFF525D70), panel) else MediaSliderColors(),
                        modifier = Modifier.weight(1f).padding(horizontal = 9.dp).testTag("video-progress").semantics {
                            contentDescription = "Перемотка видео"
                            stateDescription = "${playbackTime(current.toLong())} из ${playbackTime(durationMs)}"
                        })
                    Text(playbackTime(durationMs), color = secondary, fontSize = 12.sp, maxLines = 1,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                }
                if (shortWindow) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Transport(Modifier.width(248.dp))
                        Tools(Modifier.weight(1f))
                    }
                } else {
                    Transport(Modifier.fillMaxWidth())
                    HorizontalDivider(color = tint.copy(alpha = .15f))
                    Tools(Modifier.fillMaxWidth())
                }
            }
        }
    }

    @Composable fun TopControls() {
        Surface(color = panel, contentColor = tint, modifier = Modifier.fillMaxWidth().testTag("video-top-controls")) {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
            ).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (videoBackground == ViewerBackground.Cinema) Text("Кинотеатр", color = secondary, fontSize = 13.sp)
                VideoAction("crop", if (fillFrame) "Показать видео целиком" else "Заполнить экран видео",
                    tint, accent, active = fillFrame) {
                    fillFrame = !fillFrame
                    viewport = VideoViewport(1f, 0f, 0f)
                    zoomCallback(1f)
                    interaction++
                }
                BackgroundButton()
            }
        }
    }
    @Composable fun VideoSurface(surfaceModifier: Modifier) {
        BoxWithConstraints(surfaceModifier.background(backdrop).clipToBounds().testTag("video-picture"), contentAlignment = Alignment.Center) {
            val widthPx = constraints.maxWidth.toFloat()
            val heightPx = constraints.maxHeight.toFloat()
            val frameAspect = aspect.takeIf { it > 0f } ?: expectedAspect ?: 0f
            val videoWidth = if (frameAspect > 0) minOf(widthPx, heightPx * frameAspect) else widthPx
            val videoHeight = if (frameAspect > 0) minOf(heightPx, widthPx / frameAspect) else heightPx
            val videoSize = if (frameAspect > 0 && maxHeight.value.isFinite()) {
                Modifier.size(minOf(maxWidth, maxHeight * frameAspect), minOf(maxHeight, maxWidth / frameAspect))
            } else Modifier.fillMaxSize()
            val fitScale = if ((fillFrame || fillInlineFrame) && videoWidth > 0 && videoHeight > 0) {
                maxOf(widthPx / videoWidth, heightPx / videoHeight)
            } else 1f
            val actualViewport = boundedVideoViewport(viewport.scale, viewport.x, viewport.y,
                videoWidth * fitScale, videoHeight * fitScale, widthPx, heightPx)
            Box(videoSize.testTag("video-visible-frame").graphicsLayer {
                scaleX = actualViewport.scale * fitScale; scaleY = actualViewport.scale * fitScale
                translationX = actualViewport.x; translationY = actualViewport.y
            }) {
                PlayerSurface(player, Modifier.fillMaxSize(), SURFACE_TYPE_TEXTURE_VIEW)
                if (!hasFrame || !seeking && !hasPlayed && !startPlaying && !isRestored && position == 0L) {
                    val fill = fillFrame || fillInlineFrame
                    LocalPicture(poster, description, Modifier.fillMaxSize(), fit = !fill, target = 1440, videoFile = file,
                        framing = posterFraming, preferVideoFrame = true, fillFramingBounds = fill)
                }
            }
            // Keep the tap running when the first decoded frame changes the aspect ratio
            // or when the controls resize the picture between press and release.
            val touchBounds by rememberUpdatedState({
                videoGestureBounds(viewport, fitScale, videoWidth, videoHeight, widthPx, heightPx)
            })
            val moveViewport by rememberUpdatedState<(Float, Offset) -> Unit> { zoom, pan ->
                viewport = boundedVideoViewport(viewport.scale * zoom, viewport.x + pan.x, viewport.y + pan.y,
                    videoWidth * fitScale, videoHeight * fitScale, widthPx, heightPx)
                zoomCallback(viewport.scale)
            }
            val canStartFromCover = showCoverPlay && !wantsPlayback && !hasPlayed && !seeking &&
                !isRestored && !playbackError
            Box(Modifier.matchParentSize().testTag("video-touch-surface")
                .then(if (onTouchBounds == null) Modifier else Modifier.onGloballyPositioned {
                    onTouchBounds(it.boundsInRoot())
                })
                .semantics {
                    contentDescription = description
                    stateDescription = if (wantsPlayback) "Воспроизведение" else "Пауза"
                    onClick(label = if (wantsPlayback) "Приостановить" else "Воспроизвести") {
                        tapPlayback()
                        true
                    }
                    customActions = buildList {
                        add(CustomAccessibilityAction("Показать или скрыть инструменты") { toggleControls(); true })
                        if (canExpand) add(CustomAccessibilityAction("Развернуть видео") { enterFullscreen(); true })
                        if (canCollapse) add(CustomAccessibilityAction("Вернуть обычный вид") { collapseFullscreen(); true })
                    }
                }
                .pointerInput(file) {
                    detectTapGestures(
                        onTap = { point ->
                            if (touchBounds().contains(point)) tapPlayback() else tapControls()
                        },
                        onLongPress = { point ->
                            val bounds = touchBounds()
                            if (playbackIsActive && bounds.contains(point) &&
                                (point.x <= bounds.left + bounds.width * .23f || point.x >= bounds.right - bounds.width * .23f)) {
                                player?.setPlaybackSpeed(2f)
                                temporarySpeed = true
                            } else setVideoControls(true)
                        },
                        onPress = {
                            try { tryAwaitRelease() } finally {
                                if (temporarySpeed) {
                                    temporarySpeed = false
                                    player?.setPlaybackSpeed(speed)
                                }
                            }
                        },
                    )
                }
                .pointerInput(file) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            val pan = event.calculatePan()
                            val pinching = event.changes.count { it.pressed } > 1
                            if (pinching || (viewport.scale > 1.01f && pan.getDistance() > .5f)) {
                                moveViewport(event.calculateZoom(), pan)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                })
            if (canStartFromCover) VideoCoverPlay { tapPlayback() }
            if (reelPreview && !fullscreen && !visibleChrome) {
                Box(Modifier.align(Alignment.BottomEnd).padding(end = if (modeButtonVisible) 50.dp else 0.dp)) {
                    CompactVideoBadge(reel = true, reelsDuration)
                }
            }
            if (temporarySpeed) Surface(Modifier.align(Alignment.TopCenter).padding(12.dp),
                shape = RoundedCornerShape(16.dp), color = HubPalette.Surface) {
                Text("2×", Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 12.sp)
            }
            if (buffering) CircularProgressIndicator(Modifier.size(28.dp).semantics {
                contentDescription = "Подготовка видео"
            }, color = HubPalette.Accent, strokeWidth = 2.dp)
            if (playbackError) Surface(shape = RoundedCornerShape(14.dp), color = HubPalette.Surface) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Не удалось воспроизвести видео", color = HubPalette.Ink)
                    TextButton(onClick = ::togglePlayback) { Text("Повторить") }
                }
            }
            if (modeButtonVisible) {
                VideoModeButton(expanded = fullscreen, onClick = if (fullscreen) ::collapseFullscreen else ::enterFullscreen,
                    modifier = Modifier.align(Alignment.BottomEnd).then(
                        if (fullscreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(
                            if (visibleChrome) WindowInsetsSides.Horizontal else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        )) else Modifier,
                    ))
            }
        }
    }
    val enter = fadeIn(tween(SelectionMotionMs))
    val exit = fadeOut(tween(SelectionMotionMs))
    val heightLimit = inlineViewportHeight ?: Dp.Infinity
    BoxWithConstraints(modifier.heightIn(max = heightLimit)) {
        val bounded = constraints.hasBoundedHeight
        val shortWindow = bounded && maxHeight < 420.dp && maxWidth >= 560.dp
        // On very short windows the tools can scroll, leaving a usable part of the frame on screen.
        val maxPanelHeight = if (bounded) {
            val reserved = minOf(maxHeight / 2, if (fullscreen) 120.dp else 72.dp)
            maxHeight - reserved
        } else Dp.Infinity
        Column(if (fullscreen || reelPreview || inlinePictureHeight == null) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            if (fullscreen) AnimatedVisibility(visibleChrome, enter = enter + expandVertically(expandFrom = Alignment.Top),
                exit = exit + shrinkVertically(shrinkTowards = Alignment.Top)) {
                TopControls()
            }
            val picture = Modifier.fillMaxWidth()
            VideoSurface(when {
                inlinePictureHeight == null -> picture.weight(1f)
                bounded -> picture.weight(1f, fill = false).heightIn(max = inlinePictureHeight).height(inlinePictureHeight)
                else -> picture.height(inlinePictureHeight)
            })
            AnimatedVisibility(visibleChrome, enter = enter + expandVertically(expandFrom = Alignment.Top),
                exit = exit + shrinkVertically(shrinkTowards = Alignment.Top)) {
                Controls(shortWindow, maxPanelHeight)
            }
        }
    }
}

/** Runtime playback checkpoints identify bytes, never just a reused attachment label. */
internal fun videoPlaybackKey(materialId: String, asset: JSONObject): String =
    org.json.JSONArray(listOf(materialId, asset.text("id"), asset.text("sha256").lowercase())).toString()

internal fun recordVideoPosition(positions: Map<String, Long>, materialId: String, asset: JSONObject, positionMs: Long): Map<String, Long> =
    positions + (videoPlaybackKey(materialId, asset) to positionMs.coerceAtLeast(0L))

internal data class VideoViewport(val scale: Float, val x: Float, val y: Float)
internal fun boundedVideoViewport(scale: Float, x: Float, y: Float, contentWidth: Float, contentHeight: Float,
    viewportWidth: Float, viewportHeight: Float): VideoViewport {
    val zoom = scale.takeIf(Float::isFinite)?.coerceIn(1f, 5f) ?: 1f
    if (zoom == 1f) return VideoViewport(1f, 0f, 0f)
    val boundX = ((contentWidth * zoom - viewportWidth) / 2f).coerceAtLeast(0f)
    val boundY = ((contentHeight * zoom - viewportHeight) / 2f).coerceAtLeast(0f)
    return VideoViewport(zoom, x.takeIf { boundX > 0f && it.isFinite() }?.coerceIn(-boundX, boundX) ?: 0f,
        y.takeIf { boundY > 0f && it.isFinite() }?.coerceIn(-boundY, boundY) ?: 0f)
}
internal fun videoGestureBounds(
    viewport: VideoViewport, fitScale: Float, contentWidth: Float, contentHeight: Float,
    viewportWidth: Float, viewportHeight: Float,
): androidx.compose.ui.geometry.Rect {
    val frame = boundedVideoViewport(viewport.scale, viewport.x, viewport.y,
        contentWidth * fitScale, contentHeight * fitScale, viewportWidth, viewportHeight)
    val halfWidth = contentWidth * frame.scale * fitScale / 2f
    val halfHeight = contentHeight * frame.scale * fitScale / 2f
    val centerX = viewportWidth / 2f + frame.x
    val centerY = viewportHeight / 2f + frame.y
    return androidx.compose.ui.geometry.Rect(
        left = (centerX - halfWidth).coerceAtLeast(0f), top = (centerY - halfHeight).coerceAtLeast(0f),
        right = (centerX + halfWidth).coerceAtMost(viewportWidth), bottom = (centerY + halfHeight).coerceAtMost(viewportHeight),
    )
}

private val VideoSeekIntervals = listOf(1, 5, 10)
internal fun videoSeekInterval(seconds: Int): Int = seconds.takeIf { it in VideoSeekIntervals } ?: 10

internal fun boundedVideoSeek(value: Float, duration: Long): Long =
    if (!value.isFinite() || duration <= 0) 0L else value.toLong().coerceIn(0, duration)

/** A deliberate vertical swipe navigates posts only at normal zoom, never a horizontal page/pinch. */
internal fun fullscreenSwipeDirection(dx: Float, dy: Float, scale: Float, threshold: Float): Int? {
    if (scale > 1.01f || kotlin.math.abs(dy) < threshold || kotlin.math.abs(dy) <= kotlin.math.abs(dx) * 1.25f) return null
    return if (dy < 0) 1 else -1
}

internal fun assetAspectRatio(asset: JSONObject?): Float? =
    asset?.let { (it.optDouble("width") / it.optDouble("height")).toFloat() }
        ?.takeIf { it.isFinite() && it > 0 }

internal fun detailPhotoRatio(sourceRatio: Float) = if (sourceRatio < 1f) 4f / 5f else sourceRatio.coerceAtMost(1.91f)

internal fun detailMediaHeight(width: Dp, maxHeight: Int, entry: LibraryEntry, asset: JSONObject?,
    sourceAspectRatio: Float? = assetAspectRatio(asset),
): Dp {
    val dimensions = sourceAspectRatio
    val isStill = asset?.text("mimeType")?.startsWith("video/") != true
    val isPortrait = isStill && dimensions != null && dimensions < 1f
    val ratio = when {
        isPortrait -> 4f / 5f
        entry.isReel() -> 9f / 16f
        dimensions != null -> if (isStill) detailPhotoRatio(dimensions) else dimensions.coerceIn(4f / 5f, 1.91f)
        entry.format == "Статья" -> 16f / 9f
        else -> 1f
    }
    val heightLimit = if (isPortrait) maxOf(maxHeight, 720) else maxHeight
    return minOf(width / ratio, heightLimit.dp)
}

internal enum class ViewerBackground(val label: String, val top: Color, val bottom: Color) {
    Automatic("Автоматический", HubPalette.Background, HubPalette.Soft),
    Warm("Тёплый", Color(0xFFF9F7F1), Color(0xFFEBEEF2)),
    Light("Светлый", Color(0xFFFAFCFD), Color(0xFFE5EDF5)),
    Gray("Графит", Color(0xFF484E58), Color(0xFF313742)),
    Cinema("Кинотеатр", Color(0xFF080A0E), Color(0xFF080A0E)),
}

@Composable internal fun rememberViewerBackground(
    reels: Boolean = false,
    immersiveVideo: Boolean = false,
): Pair<ViewerBackground, (ViewerBackground) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("fullscreen", Context.MODE_PRIVATE) }
    val key = when {
        immersiveVideo && reels -> "reelsFullscreenBackground"
        immersiveVideo -> "videoFullscreenBackground"
        reels -> "reelsBackground"
        else -> "photoBackground"
    }
    val default = if (immersiveVideo) ViewerBackground.Cinema else ViewerBackground.Automatic
    fun read() = ViewerBackground.entries.find { it.name == prefs.getString(key, null) } ?: default
    var choice by remember(prefs, key) { mutableStateOf(read()) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) choice = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return choice to {
        choice = it
        prefs.edit().putString(key, it.name).apply()
    }
}

@Composable internal fun BackgroundOptions(
    selected: ViewerBackground,
    onSelect: (ViewerBackground) -> Unit,
) {
    ViewerBackground.entries.filterNot { it == ViewerBackground.Cinema }.forEach { option ->
        val isSelected = option == selected
        DropdownMenuItem(
            text = { Text(option.label) },
            modifier = Modifier.semantics { this.selected = isSelected },
            leadingIcon = {
                if (option == ViewerBackground.Automatic) Glyph("image", HubPalette.Accent, 18.dp)
                else Box(Modifier.size(18.dp).background(option.bottom, RoundedCornerShape(4.dp)))
            },
            trailingIcon = if (isSelected) ({ Glyph("check", HubPalette.Accent) }) else null,
            onClick = { onSelect(option) },
        )
    }
}

@Composable internal fun ReelsBackgroundMenu(
    selected: ViewerBackground,
    onSelect: (ViewerBackground) -> Unit,
    color: Color = HubPalette.Ink,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        HubIcon("more", "Фон Reels", { menu = true }, color = color)
        DropdownMenu(menu, { menu = false }, containerColor = HubPalette.Surface) {
            BackgroundOptions(selected) { onSelect(it); menu = false }
        }
    }
}

internal fun LibraryStore.playableLocalMedia(asset: JSONObject): File? =
    if (asset.text("mimeType").startsWith("video/")) usableVideoFile(asset)
    else localFile(asset)?.takeIf { it.length() > 0L }

@Composable internal fun FullMedia(
    entry: LibraryEntry, store: LibraryStore, requestedId: String?, onDismiss: () -> Unit,
    onFrame: (JSONObject, Long) -> Unit, initialMs: Long = 0,
    playingAllowed: Boolean = true,
    onEdit: (JSONObject) -> Unit = {},
    onScan: (JSONObject) -> Unit = {},
    onSave: (JSONObject) -> Unit = {},
    onCollect: (JSONObject) -> Unit = {},
    onShare: (JSONObject) -> Unit = {},
    onRemove: ((JSONObject) -> Unit)? = null,
    onPreviousMaterial: (() -> Unit)? = null,
    onNextMaterial: (() -> Unit)? = null,
    onPlaybackPosition: ((JSONObject, Long) -> Unit)? = null,
    initialPlayback: VideoPlayback? = null,
    onPlaybackReturn: ((JSONObject, VideoPlayback) -> Unit)? = null,
    resumedPlayback: Map<String, VideoPlayback> = emptyMap(),
    snackbar: SnackbarHostState? = null,
    onWindow: ((Boolean) -> Unit)? = null,
) {
    val assets = remember(entry, requestedId, store) {
        val visible = galleryAssets(entry, requestedId).filter { store.playableLocalMedia(it) != null }
        val requestedVideo = entry.content.firstOrNull {
            it.text("id") == requestedId && store.usableVideoFile(it) != null
        }
        if (requestedVideo != null && visible.none { it.text("id") == requestedId }) listOf(requestedVideo) + visible
        else visible
    }
    if (assets.isEmpty()) {
        PostActionSheet("Просмотр материала", onDismiss) {
            HubScreenState("info", "Медиафайл недоступен", detail = "Вернитесь к материалу, чтобы проверить источник.")
            HubPrimaryButton("Вернуться", onDismiss)
        }
        return
    }
    // Keep the window stable and retain each material's slide/position during vertical browsing.
    val slideByEntry = remember { mutableMapOf<String, Int>() }
    val pager = key(entry.id, requestedId) {
        val initialSlide = if (requestedId != null) assets.indexOfFirst { it.text("id") == requestedId }
            else slideByEntry[entry.id] ?: 0
        rememberPagerState(initialPage = initialSlide.coerceIn(0, assets.lastIndex), pageCount = { assets.size })
    }
    LaunchedEffect(entry.id, pager) {
        snapshotFlow { pager.settledPage }.collect { slideByEntry[entry.id] = it }
    }
    val selected = assets[pager.settledPage.coerceIn(assets.indices)]
    val video = selected.text("mimeType").startsWith("video/")
    val selectedKey = videoPlaybackKey(entry.id, selected)
    val initialKey = rememberSaveable { videoPlaybackKey(entry.id, assets.firstOrNull { it.text("id") == requestedId } ?: assets.first()) }
    val firstPlayback by rememberSaveable { mutableStateOf(initialPlayback) }
    val firstPosition = rememberSaveable { initialMs }
    val playbackByAsset = rememberVideoPlaybackHistory()
    var controls by remember(entry.id, if (video) selectedKey else null) {
        val resume = playbackByAsset[selectedKey] ?: firstPlayback.takeIf { selectedKey == initialKey } ?: resumedPlayback[selectedKey]
        mutableStateOf(resume?.playing == false)
    }
    var backgrounds by remember { mutableStateOf(false) }
    var photoBarHeight by remember { mutableIntStateOf(0) }
    var photoTopHeight by remember { mutableIntStateOf(0) }
    var zoom by remember(selected.text("id")) { mutableFloatStateOf(1f) }
    val gestureZoom by rememberUpdatedState(zoom)
    val positions = remember { mutableMapOf(initialKey to firstPosition) }
    val playbackReaders = remember { mutableMapOf<String, () -> VideoPlayback>() }
    val committedPlayback = remember { mutableMapOf<String, VideoPlayback>() }
    fun recordPlayback(asset: JSONObject, assetKey: String, playback: VideoPlayback) {
        positions[assetKey] = playback.positionMs
        playbackByAsset.storePlayback(assetKey, playback)
        if (committedPlayback.put(assetKey, playback) != playback) {
            onPlaybackPosition?.invoke(asset, playback.positionMs)
            onPlaybackReturn?.invoke(asset, playback)
        }
    }
    fun publishFinalPlayback() {
        if (!video) return
        val playback = playbackReaders[selectedKey]?.invoke() ?: playbackByAsset[selectedKey] ?: return
        recordPlayback(selected, selectedKey, playback)
    }
    fun closeViewer() {
        publishFinalPlayback()
        onDismiss()
    }
    val previous by rememberUpdatedState(onPreviousMaterial)
    val next by rememberUpdatedState(onNextMaterial)
    var navigationDirection by remember { mutableIntStateOf(0) }
    val arrival = remember { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    var dragOffset by remember(pager) { mutableFloatStateOf(0f) }
    var settleJob by remember(pager) { mutableStateOf<Job?>(null) }
    DisposableEffect(pager) {
        onDispose { settleJob?.cancel() }
    }
    LaunchedEffect(entry.id) {
        if (navigationDirection != 0) {
            arrival.snapTo(navigationDirection * 18f)
            arrival.animateTo(0f, tween(120))
            navigationDirection = 0
        }
    }
    fun navigate(direction: Int) {
        val action = if (direction < 0) previous else next
        if (action != null) { publishFinalPlayback(); navigationDirection = direction; action() }
    }
    val commitSwipe by rememberUpdatedState(::navigate)
    fun settleSwipe() {
        settleJob?.cancel()
        if (dragOffset == 0f) return
        settleJob = swipeScope.launch {
            animate(dragOffset, 0f, animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium, visibilityThreshold = .5f)) { value, _ -> dragOffset = value }
        }
    }
    val (background, selectBackground) = rememberViewerBackground(reels = video && entry.isReel(), immersiveVideo = video)
    val togglePhotoChrome = {
        controls = !controls
    }
    val selectedFile = store.localFile(selected)
    var dialogOrigin by remember { mutableStateOf(Offset.Zero) }
    var videoTouchBounds by remember(selectedKey) { mutableStateOf(Rect.Zero) }
    val poster = entry.cover?.takeIf { video && assets.size == 1 }?.let(store::localFile)
    val mediaBackdrop = rememberMediaBackdrop(background, image = if (video) poster else selectedFile,
        video = selectedFile.takeIf { video })
    val windowChanged by rememberUpdatedState(onWindow)
    Dialog(onDismissRequest=::closeViewer,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        DisposableEffect(Unit) {
            windowChanged?.invoke(true)
            onDispose { windowChanged?.invoke(false) }
        }
        val view=LocalView.current
        DisposableEffect(view){
            val window=(view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val status = WindowInsetsCompat.Type.statusBars()
            val navigation = WindowInsetsCompat.Type.navigationBars()
            val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view)
            val statusWasVisible = insets?.isVisible(status) ?: true
            val navigationWasVisible = insets?.isVisible(navigation) ?: true
            val behavior = controller?.systemBarsBehavior
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(status or navigation)
            onDispose {
                if (behavior != null) controller.systemBarsBehavior = behavior
                if (statusWasVisible) controller?.show(status)
                if (navigationWasVisible) controller?.show(navigation)
            }
        }
        val canNavigate = onPreviousMaterial != null || onNextMaterial != null
        Box(Modifier.fillMaxSize().background(mediaBackdrop.brush()).testTag("fullscreen-media")
            .onGloballyPositioned { dialogOrigin = it.positionInRoot() }
            .semantics {
                customActions = buildList {
                    add(CustomAccessibilityAction(
                        if (controls) "Скрыть инструменты" else "Показать инструменты", { togglePhotoChrome(); true }))
                    add(CustomAccessibilityAction("Закрыть просмотр", { closeViewer(); true }))
                    onPreviousMaterial?.let { action ->
                        add(CustomAccessibilityAction("Предыдущий материал", { navigate(-1); true }))
                    }
                    onNextMaterial?.let { action ->
                        add(CustomAccessibilityAction("Следующий материал", { navigate(1); true }))
                    }
                }
            }
            .pointerInput(pager, canNavigate, selectedKey, video) {
                if (canNavigate) awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (video && !videoTouchBounds.contains(dialogOrigin + down.position)) return@awaitEachGesture
                    var horizontal = 0f
                    var vertical = 0f
                    var dragging = false
                    val touchSlop = viewConfiguration.touchSlop
                    if (gestureZoom > 1.01f || pager.isScrollInProgress) return@awaitEachGesture
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.changes.any { it.id != down.id && (it.pressed || it.previousPressed) } ||
                                gestureZoom > 1.01f || change.isConsumed && change.position != change.previousPosition) break
                            if (!change.pressed) {
                                // A cancelled stream also produces an up event, but Compose marks it consumed.
                                if (dragging && change.changedToUp()) {
                                    val direction = fullscreenSwipeDirection(horizontal, vertical, gestureZoom, 48.dp.toPx())
                                    if (direction != null && (if (direction < 0) previous else next) != null) {
                                        change.consume()
                                        dragOffset = 0f
                                        commitSwipe(direction)
                                    }
                                }
                                break
                            }
                            val delta = event.calculatePan()
                            horizontal += delta.x
                            vertical += delta.y
                            if (!dragging) {
                                if (pager.isScrollInProgress ||
                                    kotlin.math.abs(horizontal) > touchSlop && kotlin.math.abs(horizontal) >= kotlin.math.abs(vertical)) break
                                if (fullscreenSwipeDirection(horizontal, vertical, gestureZoom, touchSlop) == null) continue
                                settleJob?.cancel()
                                dragging = true
                            }
                            val hasNeighbor = (if (vertical > 0f) previous else next) != null
                            val maxOffset = (if (hasNeighbor) 18.dp else 6.dp).toPx()
                            dragOffset = (vertical * .27f).coerceIn(-maxOffset, maxOffset)
                            change.consume()
                        }
                    } finally {
                        if (dragging) settleSwipe()
                    }
                }
            }) {
            HorizontalPager(state = pager, userScrollEnabled = zoom <= 1.01f,
                modifier = Modifier.fillMaxSize().graphicsLayer { translationY = arrival.value * density + dragOffset },
                key = { assets.getOrNull(it)?.text("id") ?: it }) { index ->
                val a = assets.getOrNull(index) ?: return@HorizontalPager
                val file = store.playableLocalMedia(a)
                val assetId = a.text("id")
                val isVideo = a.text("mimeType").startsWith("video/")
                if (isVideo && file != null && index == pager.settledPage) {
                    key(entry.id, assetId, file) {
                        val assetKey = videoPlaybackKey(entry.id, a)
                        val resume = playbackByAsset[assetKey]
                            ?: firstPlayback.takeIf { assetKey == initialKey }
                            ?: resumedPlayback[assetKey]
                        MediaPlayer(file, Modifier.fillMaxSize(),
                            initialMs = positions[assetKey] ?: 0, fullscreen = true,
                            loop = entry.isReel(), resume = resume,
                            onCollapse = ::closeViewer,
                            playingAllowed = playingAllowed && !pager.isScrollInProgress,
                            chromeVisible = controls,
                            onToggleChrome = { controls = !controls },
                            onFrame = { onFrame(a, it) }, onSaveVideo = { onSave(a) }, onShareVideo = { onShare(a) },
                            onCollectVideo = { publishFinalPlayback(); onCollect(a) },
                            onRemove = onRemove?.let { remove -> { remove(a) } },
                            backdrop = mediaBackdrop.bottom,
                            poster = poster,
                            onPlaybackReader = { reader ->
                                if (reader == null) playbackReaders.remove(assetKey) else playbackReaders[assetKey] = reader
                            },
                            onPlaybackEnd = { recordPlayback(a, assetKey, it) },
                            onPosition = { positions[assetKey] = it; onPlaybackPosition?.invoke(a, it) }, onZoom = { zoom = it },
                            description = entry.readerTitle, expectedAspect = assetAspectRatio(a),
                            videoBackground = background, onBackground = selectBackground,
                            onTouchBounds = { videoTouchBounds = it })
                    }
                } else if (!isVideo && file != null) {
                    val photoDensity = androidx.compose.ui.platform.LocalDensity.current
                    val top = if (controls && !video) with(photoDensity) { photoTopHeight.toDp() } else 0.dp
                    val bottom = if (controls && !video) with(photoDensity) { photoBarHeight.toDp() } else 0.dp
                    Box(Modifier.fillMaxSize().padding(top = top, bottom = bottom)) {
                        FullscreenPhoto(file, entry.readerTitle, index == pager.settledPage, togglePhotoChrome) { zoom = it }
                    }
                } else {
                    val poster = entry.cover?.takeIf { assets.size == 1 }?.let(store::localFile)
                    LocalPicture(poster, entry.readerTitle, Modifier.fillMaxSize(), fit = true, target = 2048, videoFile = file,
                        preferVideoFrame = isVideo)
                }
            }
            if (!video) {
                for ((position, tag) in listOf(Alignment.TopCenter to "top-gap", Alignment.BottomCenter to "bottom-gap")) {
                    Box(Modifier.align(position).fillMaxWidth().height(HubDimensions.TouchTarget).testTag(tag)
                        .semantics {
                            onClick(if (controls) "Скрыть инструменты фото" else "Показать инструменты фото") {
                                togglePhotoChrome()
                                true
                            }
                        })
                }
            }
            if (controls && !video) {
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .onSizeChanged { photoTopHeight = it.height }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                    .padding(horizontal = HubDimensions.ItemGap), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box {
                        HubIcon("tune", "Фон просмотра", { backgrounds = true }, color = mediaBackdrop.ink)
                        DropdownMenu(backgrounds, { backgrounds = false }, containerColor = HubPalette.Surface) {
                            BackgroundOptions(background) { selectBackground(it); backgrounds = false }
                        }
                    }
                    HubIcon("close", "Закрыть", ::closeViewer, color = mediaBackdrop.ink)
                }
            }
            if (!video) AnimatedVisibility(controls, Modifier.align(Alignment.BottomCenter),
                enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut()) {
                Surface(Modifier.onSizeChanged { photoBarHeight = it.height },
                    color = HubPalette.Surface, tonalElevation = 0.dp) {
                    Column(Modifier.fillMaxWidth().windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
                        CarouselPhotoOriginLabel(selected, Modifier.align(Alignment.CenterHorizontally))
                        if (assets.size > 1) Text("${pager.settledPage + 1} / ${assets.size}",
                            Modifier.align(Alignment.CenterHorizontally), color = HubPalette.Muted, style = HubType.Metadata)
                        FlowRow(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("photo-controls"),
                            horizontalArrangement = Arrangement.SpaceEvenly, itemVerticalAlignment = Alignment.CenterVertically) {
                            HubIcon("edit", "Редактировать фото", { onEdit(selected) })
                            HubIcon("scan", "Сканировать фото", { onScan(selected) })
                            HubIcon("folder", "Только это фото в коллекцию", { onCollect(selected) })
                            HubIcon("download", "Скачать фото", { onSave(selected) })
                            HubIcon("share", "Поделиться фото", { onShare(selected) })
                            onRemove?.let { remove -> HubIcon("trash", "Удалить фото", { remove(selected) }, color = HubPalette.Danger) }
                        }
                    }
                }
            }
            if (snackbar != null) {
                SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
            }
        }
    }
}

@Composable
private fun FullscreenPhoto(file: File, title: String, selected: Boolean, onTap: () -> Unit, onZoom: (Float) -> Unit) {
    val context = LocalContext.current
    val state = rememberZoomableImageState(rememberZoomableState(ZoomSpec(maxZoomFactor = 5f)))
    val updateZoom by rememberUpdatedState(onZoom)
    val tap by rememberUpdatedState(onTap)
    val doubleTap = remember {
        val zoomIn = DoubleClickToZoomListener.cycle()
        DoubleClickToZoomListener { zoomable, point ->
            if (zoomable.contentTransformation.scaleMetadata.userZoom > 1.01f) zoomable.resetZoom()
            else zoomIn.onDoubleClick(zoomable, point)
        }
    }
    LaunchedEffect(state, selected) {
        if (selected) {
            snapshotFlow { state.zoomableState.contentTransformation.scaleMetadata.userZoom }
                .collect { updateZoom(it) }
        }
    }
    val request = remember(context, file) {
        ImageRequest.Builder(context).data(Uri.fromFile(file)).decoderFactory(localImageDecoder)
            .allowHardware(false).networkCachePolicy(CachePolicy.DISABLED).build()
    }
    Box(Modifier.fillMaxSize()) {
        ZoomableAsyncImage(request, title, modifier = Modifier.fillMaxSize()
            .then(if (state.isImageDisplayed) Modifier.testTag("fullscreen-photo").semantics {
                stateDescription = if (state.zoomableState.contentTransformation.scaleMetadata.userZoom > 1.01f)
                    "Увеличено" else "По размеру экрана"
            } else Modifier),
            state = state, onClick = { tap() }, onDoubleClick = doubleTap)
        if (!state.isImageDisplayed) {
            PicturePlaceholder(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { tap() } })
        }
    }
}
