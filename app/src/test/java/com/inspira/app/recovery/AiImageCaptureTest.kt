package com.inspira.app.recovery

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiImageCaptureTest {
    @Test fun temporaryCameraUriGrantsOnlyTheShotAndImportKeepsOriginalBytes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = newAiCameraFile(context)
        try {
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
            finally { bitmap.recycle() }
            val uri = aiCameraUri(context, file)
            val intent = AiTakePicture().createIntent(context, uri)
            assertEquals(uri, intent.clipData?.getItemAt(0)?.uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            LibraryStore(context).use { store ->
                val id = importAiImages(context, store, listOf(uri), camera = true)
                val entry = checkNotNull(store.find(id))
                assertEquals("Фото с камеры", entry.title)
                val media = entry.content.single()
                assertEquals(32, media.getInt("width"))
                assertArrayEquals(file.readBytes(), checkNotNull(store.localFile(media)).readBytes())
                assertEquals(file, aiCameraFile(context, file.name))
            }
        } finally { file.delete() }
    }
}
