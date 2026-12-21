package com.inspira.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** Scale relative to filling the frame, shift relative to the available overflow on each axis. */
internal data class ImageFraming(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    val valid get() = scale.isFinite() && scale > 0f && scale <= 4f &&
        x in -1f..1f && y in -1f..1f

    fun encode(digest: String): JSONObject = JSONObject()
        .put("sha256", digest).put("scale", scale.toDouble()).put("x", x.toDouble()).put("y", y.toDouble())

    companion object {
        fun read(record: JSONObject): ImageFraming? = ImageFraming(
            record.optDouble("scale").toFloat(), record.optDouble("x").toFloat(), record.optDouble("y").toFloat(),
        ).takeIf(ImageFraming::valid)
    }
}

private const val framingField = "recoveryImageFraming"

internal fun LibraryEntry.imageFraming(asset: JSONObject): ImageFraming? {
    if (!asset.text("mimeType").startsWith("image/")) return null
    val digest = asset.text("sha256").takeIf(String::isNotBlank) ?: return null
    return json.optJSONObject(framingField)?.optJSONObject(asset.text("id"))
        ?.takeIf { it.text("sha256") == digest }?.let(ImageFraming::read)
}

internal fun LibraryStore.setImageFraming(entryId: String, asset: JSONObject, framing: ImageFraming?) {
    synchronized(this) {
        check(find(entryId) != null) { "Материал недоступен" }
        edit(entryId) { record ->
            val entry = LibraryEntry(record)
            val id = asset.text("id")
            val digest = asset.text("sha256")
            check(id.isNotBlank() && digest.isNotBlank() && entry.visualAttachments.any {
                it.text("id") == id && it.text("sha256") == digest &&
                    it.text("mimeType").startsWith("image/") && localFile(it) != null
            }) { "Изображение изменилось или недоступно" }
            val frames = record.optJSONObject(framingField) ?: JSONObject()
            if (framing == null) frames.remove(id) else {
                require(framing.valid) { "Некорректное кадрирование" }
                frames.put(id, framing.encode(digest))
            }
            if (frames.length() == 0) record.remove(framingField) else record.put(framingField, frames)
        }
    }
}

internal class ImageFramingGeometry(private val viewport: Size, source: Size, fillBounds: Boolean = false) {
    private val widthScale = viewport.width / source.width
    private val heightScale = viewport.height / source.height
    private val fillScale = maxOf(widthScale, heightScale)
    private val base = Size(source.width * fillScale, source.height * fillScale)
    val minimumScale = if (fillBounds) 1f else minOf(widthScale, heightScale) / fillScale
    private val center = Offset(viewport.width / 2f, viewport.height / 2f)

    fun drawSize(framing: ImageFraming): Size {
        val scale = framing.scale.coerceIn(minimumScale, 4f)
        return Size(base.width * scale, base.height * scale)
    }

    private fun limits(image: Size) = Offset(
        ((image.width - viewport.width) / 2f).coerceAtLeast(0f),
        ((image.height - viewport.height) / 2f).coerceAtLeast(0f),
    )

    private fun translation(framing: ImageFraming, image: Size): Offset {
        val limit = limits(image)
        return Offset(framing.x * limit.x, framing.y * limit.y)
    }

    fun drawOrigin(framing: ImageFraming, image: Size): Offset =
        center - Offset(image.width / 2f, image.height / 2f) + translation(framing, image)

    fun adjust(current: ImageFraming, centroid: Offset, pan: Offset, zoom: Float): ImageFraming {
        val currentScale = current.scale.coerceIn(minimumScale, 4f)
        val nextScale = (currentScale * zoom).coerceIn(minimumScale, 4f)
        val delta = nextScale / currentScale
        val desired = translation(current, drawSize(current)) * delta + (centroid - center) * (1 - delta) + pan
        val limit = limits(drawSize(ImageFraming(nextScale)))
        fun fraction(offset: Float, boundary: Float) = if (boundary > .01f) (offset / boundary).coerceIn(-1f, 1f) else 0f
        return ImageFraming(nextScale, fraction(desired.x, limit.x), fraction(desired.y, limit.y))
    }
}

@Composable
internal fun FramedImage(
    bitmap: ImageBitmap,
    description: String,
    framing: ImageFraming,
    modifier: Modifier,
    colorFilter: ColorFilter?,
    onChange: ((ImageFraming) -> Unit)?,
    fillBounds: Boolean = false,
) {
    val source = remember(bitmap) { Size(bitmap.width.toFloat(), bitmap.height.toFloat()) }
    val latestFraming by rememberUpdatedState(framing)
    val latestChange by rememberUpdatedState(onChange)
    val gestures = if (onChange != null) Modifier.pointerInput(source, fillBounds) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false).consume()
            val viewport = Size(size.width.toFloat(), size.height.toFloat())
            val geometry = ImageFramingGeometry(viewport, source, fillBounds)
            var live = latestFraming
            do {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val centroid = event.calculateCentroid(useCurrent = false)
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                if (centroid.isSpecified && (pan != Offset.Zero || zoom != 1f)) {
                    live = geometry.adjust(live, centroid, pan, zoom)
                    latestChange?.invoke(live)
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } while (event.changes.any { it.pressed })
        }
    } else Modifier
    Canvas(modifier.clipToBounds().then(gestures).semantics {
        if (description.isNotBlank()) contentDescription = description
    }) {
        if (size.width <= 0 || size.height <= 0) return@Canvas
        val geometry = ImageFramingGeometry(size, source, fillBounds)
        val image = geometry.drawSize(framing)
        val origin = geometry.drawOrigin(framing, image)
        drawImage(bitmap, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
            dstSize = IntSize(image.width.roundToInt().coerceAtLeast(1), image.height.roundToInt().coerceAtLeast(1)),
            colorFilter = colorFilter, filterQuality = FilterQuality.Medium)
    }
}

private val imageFramingSaver = listSaver<ImageFraming, Float>(
    save = { value -> listOf(value.scale, value.x, value.y) },
    restore = { ImageFraming(it[0], it[1], it[2]) },
)

@Composable
internal fun rememberPhotoRatio(asset: JSONObject?, file: File?): Float? {
    val metadata = assetAspectRatio(asset)
    return key(file, asset) {
        val ratio by produceState<Float?>(metadata) {
            value = withContext(Dispatchers.IO) { orientedPhotoRatio(asset, file) }
        }
        ratio
    }
}

internal fun orientedPhotoRatio(asset: JSONObject?, file: File?): Float? {
    val metadata = assetAspectRatio(asset)
    if (file == null || asset?.text("mimeType")?.startsWith("image/") != true) return metadata
    val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return metadata
    val orientation = if (options.outMimeType in setOf("image/jpeg", "image/png", "image/webp", "image/heif", "image/heic")) {
        runCatching {
            android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        }.getOrDefault(1)
    } else 1
    return if (orientation in 5..8) options.outHeight.toFloat() / options.outWidth else options.outWidth.toFloat() / options.outHeight
}

@Composable
internal fun ImageFramingSheet(
    entry: LibraryEntry,
    asset: JSONObject,
    file: File,
    store: LibraryStore,
    ratio: Float,
    onDismiss: () -> Unit,
    fillByDefault: Boolean = true,
    videoFrameSource: File? = null,
    videoFrameRatio: Float? = null,
    fillBounds: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val initial = entry.imageFraming(asset)?.let { frame ->
        if (fillBounds) frame.copy(scale = frame.scale.coerceAtLeast(1f)) else frame
    }
    val safeRatio = ratio.coerceIn(.4f, 3f)
    val sourceRatio = videoFrameRatio ?: rememberPhotoRatio(asset, file) ?: safeRatio
    val fitScale = minOf(sourceRatio / safeRatio, safeRatio / sourceRatio)
    val original = if (fillByDefault) ImageFraming() else ImageFraming(scale = fitScale)
    var adjustment by rememberSaveable(entry.id, asset.text("id"), file.name, stateSaver = imageFramingSaver) {
        mutableStateOf(initial ?: ImageFraming())
    }
    var edited by rememberSaveable(entry.id, asset.text("id"), file.name) { mutableStateOf(initial != null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    RecoverySheet(onDismiss = onDismiss, busy = busy) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecoverySheetHeader("Ракурс изображения", "Закрыть настройку ракурса", onDismiss, busy)
            Text("Разведите пальцы для увеличения и перетащите изображение в рамке.",
                color = HubPalette.Muted, style = MaterialTheme.typography.bodySmall)
            val frame = RoundedCornerShape(12.dp)
            Box(Modifier.fillMaxWidth().testTag("image-framing-preview"), contentAlignment = Alignment.Center) {
                LocalPicture(file, "Рамка кадрирования", Modifier.widthIn(max = 340.dp * safeRatio).fillMaxWidth()
                    .aspectRatio(safeRatio).clip(frame).background(HubPalette.Soft).testTag("image-framing-viewport"),
                    target = 1440, videoFile = videoFrameSource, preferVideoFrame = videoFrameSource != null,
                    framing = if (edited) adjustment else original, fillFramingBounds = fillBounds,
                    onFramingChange = if (busy) null else { value ->
                        adjustment = value
                        edited = true
                    })
            }
            error?.let { Text(it, color = HubPalette.Danger) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { edited = false }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("Сбросить")
                }
                Button(enabled = !busy, modifier = Modifier.weight(1f), onClick = {
                    val chosen = adjustment.takeIf { edited && it != original }
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                store.setImageFraming(entry.id, asset, chosen)
                            }
                            onDismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "Не удалось сохранить ракурс"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Сохранить ракурс") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
