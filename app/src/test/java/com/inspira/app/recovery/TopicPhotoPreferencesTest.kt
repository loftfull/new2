package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TopicPhotoPreferencesTest {
    @Test fun borrowedFileIsCopiedAndCanBeReplacedOrReset() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val home = context.getSharedPreferences("test-topic-home", Context.MODE_PRIVATE)
        val work = context.getSharedPreferences("test-topic-work", Context.MODE_PRIVATE)
        val selection = TopicPhotoPreferences(context, home)
        val topic = "Дизайн"
        val input = File.createTempFile("topic-test", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(64, 50, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            input.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val image = Uri.fromFile(input)
            val first = selection.save(topic, image).getValue(topic)
            assertEquals(first, TopicPhotoPreferences(context, home).read()[topic])
            assertNull(TopicPhotoPreferences(context, work).read()[topic])
            val second = selection.save(topic, image).getValue(topic)
            assertNotEquals(first, second)
            assertFalse(first.exists())
            input.delete()
            assertTrue(second.length() > 0)
            assertTrue(selection.clear(topic).isEmpty())
            assertFalse(second.exists())
        } finally {
            input.delete()
            selection.clear(topic)
        }
    }
}
