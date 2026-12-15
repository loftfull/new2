package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

internal const val COLLECTION_COVER_BYTES = 2L * 1024 * 1024
internal val collectionCoverDigest = Regex("[a-f0-9]{64}")

internal enum class CoverPreset(val label: String) {
    Automatic("Авто · мозаика"), Tech("Технологии"), Design("Дизайн"), Business("Бизнес"), Auto("Автомобили"),
    Travel("Путешествия"), Reading("Обучение"), Daily("Повседневное"), Food("Еда");

    companion object {
        fun forName(name: String) = when (TopicIcon.forName(name)) {
            TopicIcon.AI, TopicIcon.Technology -> Tech
            TopicIcon.Design, TopicIcon.Photo -> Design
            TopicIcon.Finance -> Business
            TopicIcon.Car -> Auto
            TopicIcon.Travel, TopicIcon.Sport -> Travel
            TopicIcon.Learning, TopicIcon.Planning -> Reading
            TopicIcon.Food -> Food
            else -> Daily
        }
    }
}

internal enum class CoverStyle(val label: String) {
    Natural("Естественный"), Cool("Прохладный"), Warm("Тёплый"), Mono("Монохром"),
}

internal data class CollectionCover(
    val preset: CoverPreset = CoverPreset.Automatic,
    val style: CoverStyle = CoverStyle.Natural,
    val photoSha: String = "",
) {
    val archiveFileName get() = "collection-cover-$photoSha.jpg"

    fun encode(): String = if (this == CollectionCover()) "" else JSONObject()
        .put("preset", preset.name).put("style", style.name).put("photoSha", photoSha).toString()

    companion object {
        fun parse(value: String): CollectionCover {
            val json = runCatching { JSONObject(value) }.getOrNull() ?: return CollectionCover()
            return CollectionCover(
                preset = CoverPreset.entries.firstOrNull { it.name == json.text("preset") } ?: CoverPreset.Automatic,
                style = CoverStyle.entries.firstOrNull { it.name == json.text("style") } ?: CoverStyle.Natural,
                photoSha = json.text("photoSha").takeIf(collectionCoverDigest::matches).orEmpty(),
            )
        }
    }
}

/** Create a small private, orientation-correct copy while the picker grant is valid. */
internal fun prepareCollectionPhoto(context: Context, uri: Uri): File {
    require(uri.scheme == "content" || uri.scheme == "file") { "Выберите изображение на телефоне" }
    val source = File.createTempFile("collection-source-", ".image", context.cacheDir)
    val output = File.createTempFile("collection-preview-", ".jpg", context.cacheDir)
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            source.outputStream().use { copyBounded(input, it, 32L * 1024 * 1024) }
        } ?: error("Изображение недоступно")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            require(bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000L) { "Изображение слишком большое" }
        }
        val bitmap = if (bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp") ||
            android.os.Build.VERSION.SDK_INT < 28) {
            decodeMediaImage(source, 960)
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                val (width, height) = info.size.let { it.width to it.height }
                require(width > 0 && height > 0 && width.toLong() * height <= 100_000_000L) { "Изображение слишком большое" }
                val scale = (960f / maxOf(width, height)).coerceAtMost(1f)
                decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        try {
            val rgb = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(rgb)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(bitmap, 0f, 0f, null)
                output.outputStream().use { check(rgb.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
            } finally { rgb.recycle() }
        } finally { bitmap.recycle() }
        require(output.length() in 1L..COLLECTION_COVER_BYTES) { "Не удалось подготовить обложку" }
        return output
    } catch (e: Exception) {
        output.delete()
        throw e
    } finally { source.delete() }
}
