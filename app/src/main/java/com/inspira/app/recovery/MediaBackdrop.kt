package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal data class MediaBackdrop(val top: Color, val bottom: Color) {
    val ink: Color get() = if (top.usesLightMediaInk) Color.White else HubPalette.Ink

    fun brush(): Brush = Brush.verticalGradient(listOf(top, bottom))
}

internal val Color.usesLightMediaInk: Boolean get() = luminance() < .21f

private const val sampleSize = 96
private const val hueStep = 15
private const val hueCount = 360 / hueStep

internal fun mediaBackdropFromPixels(pixels: IntArray): MediaBackdrop? {
    val weights = FloatArray(hueCount)
    var valueSum = 0f
    var count = 0
    for (pixel in pixels) {
        if (pixel ushr 24 < 192) continue
        val red = (pixel ushr 16 and 255) / 255f
        val green = (pixel ushr 8 and 255) / 255f
        val blue = (pixel and 255) / 255f
        val high = maxOf(red, green, blue)
        val chroma = high - minOf(red, green, blue)
        valueSum += high
        count++
        if (high < .10f || chroma < .07f) continue
        val hue = when (high) {
            red -> (green - blue) / chroma
            green -> 2f + (blue - red) / chroma
            else -> 4f + (red - green) / chroma
        }
        val bucket = (hue * (60f / hueStep)).roundToInt().mod(hueCount)
        weights[bucket] += chroma
    }
    if (count == 0) return null

    // Neighboring bins are counted together so a single hue near a bin boundary is not split.
    fun neighborhood(bucket: Int): Float = weights[bucket] * 2f + weights[(bucket - 1).mod(hueCount)] +
        weights[(bucket + 1).mod(hueCount)]
    val dominant = weights.indices.maxBy(::neighborhood)
    val strength = neighborhood(dominant) / count
    val brightness = valueSum / count
    if (strength < .025f) {
        val neutral = .84f + brightness * .10f
        return MediaBackdrop(Color(neutral + .04f, neutral + .04f, neutral + .04f), Color(neutral, neutral, neutral))
    }

    val hue = dominant * hueStep.toFloat()
    val saturation = (.13f + strength * .15f).coerceAtMost(.29f)
    return MediaBackdrop(Color.hsv(hue, saturation * .42f, .98f), Color.hsv(hue, saturation, .93f))
}

private val backdropCache by lazy { LruCache<File, MediaBackdrop>(80) }
private val backdropDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun rememberMediaBackdrop(
    background: ViewerBackground,
    image: File? = null,
    video: File? = null,
): MediaBackdrop {
    val fallback = MediaBackdrop(background.top, background.bottom)
    if (background != ViewerBackground.Automatic || (image == null && video == null)) return fallback
    val sampled by key(image, video) {
        produceState<MediaBackdrop?>(null) {
            value = withContext(backdropDispatcher) {
                image?.let { cachedBackdrop(it, ::readBackdropImage) }
                    ?: video?.let { cachedBackdrop(it) { file -> videoThumbnail(file, sampleSize, timeUs = 300_000) } }
            }
        }
    }
    return sampled ?: fallback
}

private fun cachedBackdrop(file: File, decode: (File) -> Bitmap?): MediaBackdrop? {
    backdropCache.get(file)?.let { return it }
    val bitmap = decode(file) ?: return null
    return try {
        // On Android 8, a local video frame can exceed the sample size.
        val step = ((maxOf(bitmap.width, bitmap.height) + sampleSize - 1) / sampleSize).coerceAtLeast(1)
        val pixels = IntArray(((bitmap.width + step - 1) / step) * ((bitmap.height + step - 1) / step))
        var index = 0
        for (y in 0 until bitmap.height step step) {
            for (x in 0 until bitmap.width step step) pixels[index++] = bitmap.getPixel(x, y)
        }
        mediaBackdropFromPixels(pixels)?.also { backdropCache.put(file, it) }
    } finally {
        bitmap.recycle()
    }
}

private fun readBackdropImage(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val longer = maxOf(bounds.outWidth, bounds.outHeight)
    if (longer <= 0) return null
    var downsample = 1
    while (longer / downsample > sampleSize * 2) downsample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
        inSampleSize = downsample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}
