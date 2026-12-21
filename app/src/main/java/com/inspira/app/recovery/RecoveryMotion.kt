package com.inspira.app.recovery

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.File

internal const val SelectionMotionMs = 160
internal const val ScreenMotionMs = 210
internal const val CoverMotionMs = 240

internal class CatalogCoverMotion(
    val shared: SharedTransitionScope,
    val visibility: AnimatedVisibilityScope,
    val entryId: String?,
    val preview: CatalogCoverPreview,
)

internal val LocalCatalogCoverMotion = compositionLocalOf<CatalogCoverMotion?> { null }

internal data class CoverMotionKey(val entryId: String, val digest: String)

/** One decoded image bridges the requests for the card's thumbnail and the reader's larger photo. */
internal class CatalogCoverPreview {
    private var frame by mutableStateOf<Pair<CoverMotionKey, Bitmap>?>(null)
    fun get(key: CoverMotionKey): Bitmap? = frame?.takeIf { it.first == key }?.second
    fun select(key: CoverMotionKey?, bitmap: Bitmap?) {
        frame = if (key != null && bitmap != null) key to bitmap else null
    }
    fun clear() { frame = null }
}

internal fun catalogCoverKey(entry: LibraryEntry, asset: JSONObject?): CoverMotionKey? {
    if (asset == null || !asset.text("mimeType").startsWith("image/")) return null
    val digest = asset.text("sha256").takeIf(String::isNotBlank) ?: return null
    return CoverMotionKey(entry.id, digest)
}

@Composable
internal fun Modifier.catalogCoverMotion(motion: CatalogCoverMotion, key: CoverMotionKey, clip: Shape): Modifier =
    with(motion.shared) {
        val sharedState = rememberSharedContentState(key)
        sharedBounds(
            sharedContentState = sharedState,
            animatedVisibilityScope = motion.visibility,
            boundsTransform = BoundsTransform { _, _ -> tween(CoverMotionMs, easing = FastOutSlowInEasing) },
            enter = fadeIn(tween(CoverMotionMs)),
            exit = fadeOut(tween(CoverMotionMs)),
            clipInOverlayDuringTransition = OverlayClip(clip),
        ).then(if (sharedState.isMatchFound) Modifier.testTag("matched-cover-${key.entryId}") else Modifier)
    }

@Composable
internal fun Modifier.screenEntrance(destination: Any): Modifier {
    val progress = remember(destination) { Animatable(0f) }
    val distance = with(LocalDensity.current) { 8.dp.toPx() }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(ScreenMotionMs, easing = FastOutSlowInEasing))
    }
    return graphicsLayer {
        alpha = 0.72f + 0.28f * progress.value
        translationY = distance * (1f - progress.value)
    }
}

internal fun Modifier.captureHeightMotion(): Modifier =
    animateContentSize(tween(ScreenMotionMs), alignment = Alignment.TopCenter)

@Composable
internal fun Modifier.captureFade(key: Any?, durationMillis: Int = SelectionMotionMs): Modifier {
    val opacity = remember(key) { Animatable(0.76f) }
    LaunchedEffect(opacity) { opacity.animateTo(1f, tween(durationMillis)) }
    return graphicsLayer { alpha = opacity.value }
}
