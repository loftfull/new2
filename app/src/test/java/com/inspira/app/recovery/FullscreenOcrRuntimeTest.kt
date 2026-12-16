package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.semantics.SemanticsActions
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w384dp-h740dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FullscreenOcrRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previousOcrIsPreviewedBeforeActivation() {
        val active = JSONObject().put("scanId", "active").put("text", "Текущий результат")
        val earlier = JSONObject().put("scanId", "prior").put("text", "Сырой текст").put("editedText", "Выверенная версия")
        var activated: String? = null
        compose.setContent {
            RecoveryTheme {
                OcrResultSheet("Текущий результат", "", false, {}, {}, versions = listOf(active, earlier),
                    onActivateVersion = { activated = it })
            }
        }
        compose.onNodeWithText("Версии OCR · 2").performClick()
        compose.onNodeWithText("Выверенная версия").performClick()
        compose.onNodeWithText("Выверенная версия").assertIsDisplayed()
        compose.runOnIdle { check(activated == null) }
        compose.onNodeWithText("Сделать активной").performClick()
        compose.runOnIdle { check(activated == "prior") }
    }

    @Test fun opensSavedScanAfterNavigatingOutsideOriginalResults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore.get(context)
        fun entry(index: Int): LibraryEntry {
            val digest = (index + 10).toString(16).repeat(64)
            val id = "audit-photo-$index"
            val attachment = JSONObject().put("id", id).put("sha256", digest).put("mimeType", "image/png")
                .put("width", 300).put("height", 400).put("role", "CONTENT")
            val bitmap = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
            try {
                store.mediaRoot.resolve(digest).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
            return LibraryEntry(JSONObject().put("id", "audit-entry-$index").put("title", "Проверка $index")
                .put("topic", "Аудит").put("attachments", JSONArray().put(attachment))
                .put("recoveryMediaOcr", JSONObject().put(id, JSONObject().put("sha256", digest).put("text", "Исходный скан $index"))))
        }
        val original = entry(1)
        val neighbor = entry(2)
        compose.setContent {
            RecoveryDetail(listOf(original), original.id, store, {}, {}, {}, {}, {}, {}, {}, mediaScope = listOf(original, neighbor))
        }
        compose.onNodeWithTag("inline-media-${original.id}").performTouchInput { click(center) }
        val viewer = compose.onNodeWithTag("fullscreen-media")
        val next = viewer.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .single { it.label == "Следующий материал" }
        compose.runOnIdle { check(next.action()) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Проверка 2").fetchSemanticsNodes().isNotEmpty() }
        viewer.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithContentDescription("Сканировать фото").performClick()
        compose.onNodeWithText("Сохранённый текст").assertIsDisplayed().performClick()
        compose.onNodeWithText("Исходный скан 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Закрыть распознанный текст").performClick()
        viewer.assertIsDisplayed()
    }
}
