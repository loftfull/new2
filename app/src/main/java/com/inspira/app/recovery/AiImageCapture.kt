package com.inspira.app.recovery

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class AiTakePicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input).apply {
        clipData = ClipData.newRawUri("Фото для распознавания", input)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}

internal fun aiCameraFile(context: Context, name: String): File {
    require(name.matches(Regex("image-[a-zA-Z0-9_-]+\\.jpg"))) { "Файл снимка недоступен" }
    return File(context.cacheDir, "ai-camera").resolve(name)
}

internal fun newAiCameraFile(context: Context): File {
    val directory = File(context.cacheDir, "ai-camera")
    check(directory.isDirectory || directory.mkdirs()) { "Не удалось подготовить камеру" }
    val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    directory.listFiles()?.filter { it.isFile && it.name.startsWith("image-") && it.lastModified() in 1 until expiry }
        ?.forEach { it.delete() }
    return File.createTempFile("image-", ".jpg", directory)
}

internal fun aiCameraUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

internal suspend fun importAiImages(context: Context, store: LibraryStore, uris: List<Uri>, camera: Boolean): String =
    withContext(Dispatchers.IO) {
        require(uris.isNotEmpty())
        val assets = readSharedAttachments(context, store, uris.distinct(), mimeHint = if (camera) "image/jpeg" else null,
            checkActive = { ensureActive() }, imageOnly = true)
        ensureActive()
        val title = when {
            camera -> "Фото с камеры"
            assets.length() > 1 -> "Изображения · ${assets.length()}"
            else -> assets.optJSONObject(0)?.text("displayName").orEmpty().ifBlank { "Изображение" }
        }
        store.saveSharedContent("", assets, importEdits = ImportEdits(title = title))
    }
