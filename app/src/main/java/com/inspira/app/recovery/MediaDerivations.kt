package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.os.Build
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageSegMode
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class PhotoFilter(val label: String, val saturation: Float, val contrast: Float, val warmth: Float) {
    Original("Без фильтра", 1f, 1f, 0f),
    Mono("Ч/б", 0f, 1.13f, 0f),
    Warm("Тёплый", 1.1f, 1.04f, .25f),
    Cool("Холодный", .94f, 1.04f, -.24f),
    Soft("Мягкий", .82f, .84f, .08f),
    Vivid("Насыщенный", 1.32f, 1.2f, 0f),
}

internal data class ImageEdit(
    val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f,
    val turns: Int = 0, val mirror: Boolean = false,
    val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f,
    val warmth: Float = 0f, val tint: Float = 0f, val fade: Float = 0f, val inverted: Boolean = false,
    val exposure: Float = 0f, val shadows: Float = 0f, val highlights: Float = 0f, val sharpness: Float = 0f,
    val filter: PhotoFilter = PhotoFilter.Original,
    val documentFrame: DocumentFrame? = null,
    val documentStyle: DocumentStyle = DocumentStyle.Original,
) : java.io.Serializable {
    val changed: Boolean get() = this != ImageEdit()
    val hasDetailAdjustments: Boolean get() = shadows != 0f || highlights != 0f || sharpness != 0f

    fun sourceRect(width: Int, height: Int): android.graphics.Rect {
        val x = (width * left).roundToInt().coerceIn(0, width - 1)
        val y = (height * top).roundToInt().coerceIn(0, height - 1)
        val endX = (width * (1 - right)).roundToInt().coerceIn(x + 1, width)
        val endY = (height * (1 - bottom)).roundToInt().coerceIn(y + 1, height)
        return android.graphics.Rect(x, y, endX, endY)
    }

    fun apply(original: Bitmap, checkCancelled: () -> Unit = {}): Bitmap {
        val base = documentBase(original, checkCancelled)
        var rendered: Bitmap? = null
        try {
            rendered = applyPhotoEdits(base, checkCancelled)
            return rendered
        } finally {
            if (base !== original && base !== rendered) base.recycle()
        }
    }

    private fun applyPhotoEdits(source: Bitmap, checkCancelled: () -> Unit): Bitmap {
        val rect = sourceRect(source.width, source.height)
        val matrix = Matrix().apply {
            if (mirror) setScale(-1f, 1f)
            postRotate((turns % 4) * 90f)
        }
        val crop = Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height(), matrix, true)
        val colors = colorFilter()
        if (colors == null && !hasDetailAdjustments) return crop
        try {
            val result = Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888)
            try {
                Canvas(result).drawBitmap(crop, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = colors })
                if (hasDetailAdjustments) applyDetailAdjustments(result, checkCancelled)
                return result
            } catch (failure: Throwable) {
                result.recycle()
                throw failure
            }
        } finally {
            if (crop !== source) crop.recycle()
        }
    }

    /** Preview displays crop geometry separately while reusing the same adjustment passes. */
    fun adjustmentsOnly() = copy(left = 0f, top = 0f, right = 0f, bottom = 0f, turns = 0, mirror = false,
        documentFrame = null, documentStyle = DocumentStyle.Original)

    val hasSelection get() = left > 0f || top > 0f || right > 0f || bottom > 0f || documentFrame != null

    fun editMetadata(): JSONObject = JSONObject().put("left", left.toDouble()).put("top", top.toDouble())
        .put("right", right.toDouble()).put("bottom", bottom.toDouble()).put("turns", turns).put("mirror", mirror)
        .put("brightness", brightness.toDouble()).put("contrast", contrast.toDouble()).put("saturation", saturation.toDouble())
        .put("warmth", warmth.toDouble()).put("tint", tint.toDouble()).put("fade", fade.toDouble()).put("inverted", inverted)
        .put("exposure", exposure.toDouble()).put("shadows", shadows.toDouble()).put("highlights", highlights.toDouble())
        .put("sharpness", sharpness.toDouble()).put("filter", filter.name).apply {
            documentFrame?.let { put("documentFrame", it.metadata()) }
            if (documentStyle != DocumentStyle.Original) put("documentStyle", documentStyle.name)
        }

    fun colorFilter(): ColorMatrixColorFilter? {
        if (brightness == 0f && contrast == 1f && saturation == 1f &&
            warmth == 0f && tint == 0f && fade == 0f && !inverted && exposure == 0f && filter == PhotoFilter.Original) return null
        val amount = contrast * filter.contrast * (1f - fade)
        val gain = amount * 2f.pow(exposure)
        val temperature = warmth + filter.warmth
        val offset = (1f - amount) * 127.5f + brightness * 255f
        val matrix = ColorMatrix().apply {
            setSaturation(saturation * filter.saturation)
            postConcat(ColorMatrix(floatArrayOf(
                gain, 0f, 0f, 0f, offset + temperature * 42f + tint * 17f,
                0f, gain, 0f, 0f, offset - tint * 26f,
                0f, 0f, gain, 0f, offset - temperature * 42f + tint * 17f,
                0f, 0f, 0f, 1f, 0f,
            )))
            if (inverted) postConcat(ColorMatrix(floatArrayOf(
                -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f,
            )))
        }
        return ColorMatrixColorFilter(matrix)
    }

    private fun applyDetailAdjustments(bitmap: Bitmap, checkCancelled: () -> Unit) {
        val width = bitmap.width
        val height = bitmap.height
        var previous = IntArray(width)
        var current = IntArray(width)
        var next = IntArray(width)
        val output = IntArray(width)
        fun readRow(row: Int, into: IntArray) = bitmap.getPixels(into, 0, width, 0, row.coerceAtMost(height - 1), width, 1)
        fun luminance(pixel: Int) = (54 * (pixel ushr 16 and 255) + 183 * (pixel ushr 8 and 255) + 19 * (pixel and 255)) ushr 8
        fun changeChannel(pixel: Int, shift: Int, amount: Int) = ((pixel ushr shift and 255) + amount).coerceIn(0, 255)
        readRow(0, current)
        current.copyInto(previous)
        readRow(1, next)
        for (y in 0 until height) {
            checkCancelled()
            for (x in 0 until width) {
                val pixel = current[x]
                val light = luminance(pixel)
                val level = light / 255f
                val dark = 1f - level
                val tone = shadows * (light + 30f) * dark * dark + highlights * (285f - light) * level * level
                val edge = if (sharpness == 0f) 0 else 4 * light - luminance(previous[x]) - luminance(next[x]) -
                    luminance(current[(x - 1).coerceAtLeast(0)]) - luminance(current[(x + 1).coerceAtMost(width - 1)])
                val delta = (tone + edge * sharpness * .45f).roundToInt()
                output[x] = (pixel and 0xff000000.toInt()) or (changeChannel(pixel, 16, delta) shl 16) or
                    (changeChannel(pixel, 8, delta) shl 8) or changeChannel(pixel, 0, delta)
            }
            bitmap.setPixels(output, 0, width, 0, y, width, 1)
            val recycled = previous
            previous = current
            current = next
            next = recycled
            if (y + 2 < height) readRow(y + 2, next) else current.copyInto(next)
        }
    }
}

internal fun decodeMediaImage(file: File, maxSide: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не удалось открыть изображение" }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight).toLong() > maxSide.toLong() * sample) sample *= 2
    val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })) {
        "Не удалось открыть изображение"
    }
    return if (bounds.outMimeType == "image/jpeg") orientJpeg(bitmap, file) else bitmap
}

internal fun extractVideoFrame(file: File, timeMs: Long): Bitmap {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.path)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        require(width > 0 && height > 0) { "Видеодорожка недоступна" }
        val timeUs = timeMs.coerceIn(0, Long.MAX_VALUE / 1000) * 1000
        fun closest(sync: Int): Bitmap? = if (Build.VERSION.SDK_INT >= 27) {
            val scale = minOf(1f, 1920f / maxOf(width, height))
            retriever.getScaledFrameAtTime(timeUs, sync,
                (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
        } else {
            require(width.toLong() * height <= 8_000_000L) { "Разрешение видео слишком велико для захвата кадра" }
            retriever.getFrameAtTime(timeUs, sync)
        }
        val frame = closest(MediaMetadataRetriever.OPTION_CLOSEST)
            ?: closest(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        return requireNotNull(frame) { "Не удалось извлечь кадр" }
    } finally {
        retriever.release()
    }
}

internal data class PreparedImage(val asset: JSONObject, val file: File)

internal fun storeDerivedImage(
    store: LibraryStore,
    entryId: String,
    source: JSONObject,
    bitmap: Bitmap,
    edit: ImageEdit? = null,
    timeMs: Long? = null,
): JSONObject {
    val image = prepareDerivedImage(store.mediaRoot, source, bitmap, edit, timeMs)
    try {
        return store.addDerivedMedia(entryId, image.asset, image.file)
    } finally {
        image.file.delete()
    }
}

internal fun renderPhotoDraft(source: File, maxSide: Int, edit: ImageEdit, checkCancelled: () -> Unit = {}): Bitmap {
    checkCancelled()
    val original = decodeMediaImage(source, maxSide)
    try {
        checkCancelled()
        val rendered = edit.apply(original, checkCancelled)
        if (rendered !== original) original.recycle()
        return rendered
    } catch (failure: Throwable) {
        original.recycle()
        throw failure
    }
}

internal fun prepareDerivedImage(
    directory: File,
    source: JSONObject,
    bitmap: Bitmap,
    edit: ImageEdit? = null,
    timeMs: Long? = null,
    model: String? = null,
): PreparedImage {
    val temp = File.createTempFile(".derived-", ".png", directory)
    var prepared = false
    try {
        FileOutputStream(temp).use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Не удалось закодировать изображение" }
            output.fd.sync()
        }
        require(temp.length() <= VIDEO_LIMIT) { "Копия превышает 64 МБ" }
        val digest = hash(temp)
        val prefix = if (model == null) "Копия" else "ИИ-правка"
        val asset = JSONObject().put("id", UUID.randomUUID().toString()).put("sha256", digest)
            .put("fileName", "$digest.png").put("mimeType", "image/png").put("byteSize", temp.length())
            .put("displayName", if (timeMs == null) "$prefix-${digest.take(8)}.png" else "Кадр-${timeMs}мс.png")
            .put("role", if (timeMs == null) "EDITED" else "FRAME")
            .put("sourceAttachmentId", source.text("recoveryRenderedVariantId").ifBlank { source.text("id") })
            .put("sourceSha256", source.text("sha256"))
            .put("width", bitmap.width).put("height", bitmap.height)
        timeMs?.let { asset.put("sourceTimeMs", it) }
        model?.let { asset.put("imageEditModel", it) }
        edit?.let { asset.put("imageEdit", it.editMetadata()) }
        return PreparedImage(asset, temp).also { prepared = true }
    } finally {
        if (!prepared) temp.delete()
    }
}

private val ocrModelHashes = mapOf(
    "rus" to "b617eb6830ffabaaa795dd87ea7fd251adfe9cf0efe05eb9a2e8128b7728d6b6",
    "eng" to "8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba",
)

@Synchronized private fun prepareOcrModels(context: Context): File {
    val root = File(context.noBackupFilesDir, "ocr")
    val data = File(root, "tessdata").apply { mkdirs() }
    for ((language, digest) in ocrModelHashes) {
        val name = "$language.traineddata"
        val model = File(data, name)
        if (model.isFile && hash(model) == digest) continue
        val temp = File.createTempFile(".model-", ".tmp", data)
        try {
            context.assets.open("ocr/tessdata/$name").use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output); output.fd.sync() }
            }
            check(hash(temp) == digest && temp.renameTo(model)) { "Не удалось подготовить модель OCR" }
        } finally {
            temp.delete()
        }
    }
    return root
}

private fun Bitmap.prepareForOcr(): Bitmap {
    val scale = minOf(2.5, maxOf(1.0, 1800.0 / maxOf(width, height)),
        sqrt(4_000_000.0 / (width.toLong() * height)))
    val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(this, targetWidth, targetHeight, true)
    try {
        val result = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val histogram = IntArray(256)
        val row = IntArray(targetWidth)
        fun gray(pixel: Int): Int {
            val alpha = pixel ushr 24
            val luminance = (54 * (pixel ushr 16 and 255) + 183 * (pixel ushr 8 and 255) + 19 * (pixel and 255)) ushr 8
            return (luminance * alpha + 255 * (255 - alpha)) / 255
        }
        for (y in 0 until targetHeight step 2) {
            scaled.getPixels(row, 0, targetWidth, 0, y, targetWidth, 1)
            for (x in row.indices step 2) histogram[gray(row[x])]++
        }
        val total = histogram.sum()
        fun percentile(quantile: Double): Int {
            var cumulative = 0
            val target = (total * quantile).roundToInt().coerceAtLeast(1)
            return histogram.indices.first { index -> cumulative += histogram[index]; cumulative >= target }
        }
        val black = percentile(.01)
        val white = percentile(.99)
        for (y in 0 until targetHeight) {
            scaled.getPixels(row, 0, targetWidth, 0, y, targetWidth, 1)
            for (x in row.indices) {
                val value = gray(row[x])
                val contrast = if (white - black >= 24) ((value - black) * 255 / (white - black)).coerceIn(0, 255) else value
                row[x] = 0xFF000000.toInt() or (contrast * 0x010101)
            }
            result.setPixels(row, 0, targetWidth, 0, y, targetWidth, 1)
        }
        return result
    } finally {
        if (scaled !== this) scaled.recycle()
    }
}

internal val ocrNumericCell = Regex("""[0-9]{2,12}(?:[.,][0-9]{1,4})?""")

private fun sameNumericCellShape(original: String, reading: String): Boolean =
    ocrNumericCell.matches(original) && ocrNumericCell.matches(reading) && reading.length == original.length &&
        reading.indices.all { reading[it].isDigit() && original[it].isDigit() || reading[it] == original[it] }

internal fun resolveNumericOcrCell(original: String, tesseract: String, rapid: String?): String {
    if (original == tesseract || !sameNumericCellShape(original, tesseract)) return original
    return if (rapid != null && ocrNumericCell.matches(rapid) && rapid != tesseract) {
        "$original (Tesseract: $tesseract, ONNX: $rapid)"
    } else {
        "$tesseract (OCR страницы: $original)"
    }
}

private fun numericCellCrop(page: Bitmap, source: android.graphics.Rect): Bitmap {
    val width = source.width()
    val height = source.height()
    val crop = Bitmap.createBitmap(width + 24, height + 24, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(crop)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(page, source, android.graphics.Rect(12, 12, 12 + width, 12 + height), null)
    return crop
}

private fun refineNumericGrid(context: Context, root: File, page: Bitmap, cells: List<List<OcrFragment>>,
    tesseractOnly: Boolean,
): List<List<String>> {
    val grid = cells.map { row -> row.map(OcrFragment::text).toMutableList() }
    val numericCells = cells.drop(1).asSequence().flatMapIndexed { offset, row ->
        row.asSequence().mapIndexedNotNull { column, cell ->
            Triple(offset + 1, column, cell).takeIf { ocrNumericCell.matches(cell.text) }
        }
    }.take(16).toList()
    if (numericCells.isEmpty()) return grid

    data class Disputed(val row: Int, val column: Int, val reading: String, val bounds: android.graphics.Rect)
    val changes = mutableListOf<Disputed>()
    val engine = TessBaseAPI()
    try {
        if (!engine.init(root.path, "eng", TessBaseAPI.OEM_LSTM_ONLY)) return grid
        engine.setVariable("tessedit_char_whitelist", "0123456789.,")
        for ((row, column, cell) in numericCells) {
            val margin = (cell.height / 6).coerceIn(2, 12)
            val bounds = android.graphics.Rect((cell.left - margin).coerceAtLeast(0), (cell.top - margin).coerceAtLeast(0),
                (cell.right + margin).coerceAtMost(page.width), (cell.bottom + margin).coerceAtMost(page.height))
            val crop = numericCellCrop(page, bounds)
            try {
                fun read(mode: Int): String {
                    engine.pageSegMode = mode
                    engine.setImage(crop)
                    return engine.utF8Text.orEmpty().trim()
                }
                val word = read(PageSegMode.PSM_SINGLE_WORD)
                if (word != cell.text && sameNumericCellShape(cell.text, word) && word == read(PageSegMode.PSM_SINGLE_LINE)) {
                    changes += Disputed(row, column, word, bounds)
                }
            } finally {
                crop.recycle()
            }
        }
    } finally {
        engine.recycle()
    }

    val independent = if (tesseractOnly) emptyList() else try {
        RapidPhotoOcr.verifyNumericCells(context, changes.take(6).map(Disputed::bounds)) { numericCellCrop(page, it) }
    } catch (_: ai.onnxruntime.OrtException) {
        emptyList()
    } catch (_: java.io.IOException) {
        emptyList()
    } catch (_: LinkageError) {
        emptyList()
    }
    changes.forEachIndexed { index, (row, column, reading) ->
        grid[row][column] = resolveNumericOcrCell(grid[row][column], reading, independent.getOrNull(index))
    }
    return grid
}

internal enum class OcrMode(val label: String) { Automatic("Авто"), Document("Документ") }

private val documentCommandHint = Regex("""(?m)(?:^|\s)[/|\[][A-Za-z][A-Za-z0-9_-]{1,30}[:\s]""")
private val structuredDocumentCommand = Regex("""(?m)^(?:\d{1,3}\. )?/[A-Za-z]""")

internal fun shouldTryStructuredOcr(text: String, confidence: Int, table: String?, columnLayout: Boolean): Boolean =
    table != null || columnLayout || confidence < 82 || text.count(Char::isLetterOrDigit) < 20 ||
        documentCommandHint.findAll(text).take(3).count() == 3

internal fun scanLocalText(context: Context, file: File, region: ImageEdit = ImageEdit(),
    mode: OcrMode = OcrMode.Automatic, tesseractOnly: Boolean = false): MediaOcrResult {
    val bitmap = decodeMediaImage(file, 4096)
    try {
        val selection = region.apply(bitmap)
        try {
            fun rapid(tableOnly: Boolean = false) = try {
                RapidPhotoOcr.read(context, selection, tableOnly)
            } catch (_: ai.onnxruntime.OrtException) {
                null
            } catch (_: LinkageError) {
                null
            } catch (_: OcrRegionTooDenseException) {
                null
            }
            val found = if (mode == OcrMode.Document || tesseractOnly) null else rapid()
            if (found != null && found.text.isNotBlank()) {
                check(found.text.length <= 100_000) { "Слишком много текста. Выделите меньшую область." }
                return MediaOcrResult(found.text, "PP-OCRv5 mobile", "ONNX Runtime", found.grid)
            }
            val root = prepareOcrModels(context)
            val prepared = selection.prepareForOcr()
            try {
                val engine = TessBaseAPI()
                data class Pass(val text: String, val confidence: Int, val table: String?, val columnLayout: Boolean, val grid: List<List<OcrFragment>>?) {
                    val usefulCharacters = text.count(Char::isLetterOrDigit)
                    val score = confidence * minOf(usefulCharacters, 80) / 80 + minOf(usefulCharacters, 80)
                }
                val result = try {
                    check(engine.init(root.path, "rus+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
                        "Не удалось запустить распознавание текста"
                    }
                    engine.setVariable("user_defined_dpi", "300")
                    fun recognize(mode: Int): Pass {
                        engine.pageSegMode = mode
                        engine.setImage(prepared)
                        val text = engine.utF8Text.orEmpty().trim()
                        val words = mutableListOf<OcrFragment>()
                        if (text.isNotBlank()) engine.resultIterator?.let { iterator ->
                            try {
                                iterator.begin()
                                val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
                                do {
                                    val word = iterator.getUTF8Text(level)?.trim().orEmpty()
                                    val box = iterator.getBoundingBox(level)
                                    if (word.isNotBlank() && box != null && box.size == 4) {
                                        words += OcrFragment(box[0], box[1], box[2], box[3], word)
                                    }
                                } while (words.size < 20_000 && iterator.next(level))
                            } finally { iterator.delete() }
                        }
                        return Pass(text, if (text.isEmpty()) 0 else engine.meanConfidence(), arrangeOcrTable(words),
                            hasOcrColumnLayout(words), detectOcrGridCells(words))
                    }
                    val primary = recognize(if (region.hasSelection && mode == OcrMode.Automatic) PageSegMode.PSM_SINGLE_BLOCK else PageSegMode.PSM_AUTO)
                    val selected = if (primary.table != null ||
                        !shouldTryStructuredOcr(primary.text, primary.confidence, primary.table, primary.columnLayout)) primary else {
                        val fallback = recognize(if (region.hasSelection && mode == OcrMode.Automatic) PageSegMode.PSM_AUTO else PageSegMode.PSM_SPARSE_TEXT)
                        if (fallback.table != null || fallback.score > primary.score) fallback else primary
                    }
                    selected to (shouldTryStructuredOcr(primary.text, primary.confidence, primary.table, primary.columnLayout) ||
                        shouldTryStructuredOcr(selected.text, selected.confidence, selected.table, selected.columnLayout))
                } finally {
                    engine.recycle()
                }
                val (reading, tryStructured) = result
                if (!tesseractOnly && mode == OcrMode.Document && tryStructured && reading.grid == null) {
                    val structured = rapid(tableOnly = true)?.text.orEmpty()
                    val rowCount = structuredDocumentCommand.findAll(structured).count()
                    val documentCount = structuredDocumentCommand.findAll(reading.table.orEmpty()).count()
                    if (rowCount >= documentCount && rowCount >= 3 && structured.length <= 100_000) {
                        return MediaOcrResult(structured, "PP-OCRv5 mobile", "ONNX Runtime")
                    }
                }
                check(reading.text.length <= 100_000) { "Слишком много текста. Выделите меньшую область." }
                return MediaOcrResult(reading.table ?: reading.text.takeIf { reading.usefulCharacters > 0 }?.let(::formatDocumentOcr).orEmpty(),
                    "tessdata_best", "Tesseract 5.5.1", reading.grid?.takeIf { reading.table == null }
                        ?.let { refineNumericGrid(context, root, prepared, it, tesseractOnly) })
            } finally {
                prepared.recycle()
            }
        } finally {
            if (selection !== bitmap) selection.recycle()
        }
    } finally {
        bitmap.recycle()
    }
}

private val measuredOcrLine = Regex(
    """^\p{L}[^\n]{0,60}?\s*(?:[:—–]\s*)?\d+(?:[.,]\d+)?\s*(?:кг|г|мг|мл|л|шт|ч\.\s*л|ст\.\s*л|р|p|kg|mg|g|ml|l|pcs|tsp|tbsp|oz|lb)\.?$""",
    RegexOption.IGNORE_CASE,
)
private val physicalListMarker = Regex("^\\d+[.)]\\s+.*")

/** Reflow prose without joining physical rows of a list or measurements. */
internal fun formatDocumentOcr(text: String): String = text.split(Regex("\\n\\s*\\n"))
    .map(String::trim).filter(String::isNotEmpty).joinToString("\n\n") { block ->
        val lines = block.lines().map(String::trim).filter(String::isNotEmpty)
        val measurements = lines.count(measuredOcrLine::matches)
        val structured = block.take(400).lowercase().let { header ->
            ("поезд" in header && "вагон" in header) || "кассовый чек" in header ||
                "посадочный талон" in header || "фискальный" in header
        }
        if (structured || lines.any { it.startsWith("•") || it.startsWith("- ") || physicalListMarker.matches(it) } ||
            (measurements >= 2 && measurements >= lines.size - 2)) {
            lines.joinToString("\n")
        } else lines.joinToString(" ")
    }
