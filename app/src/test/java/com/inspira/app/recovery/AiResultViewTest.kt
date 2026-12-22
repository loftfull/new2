package com.inspira.app.recovery

import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-xhdpi")
class AiResultViewTest {
    @get:Rule val compose = createComposeRule()

    private fun show(output: AiCenterResult, entries: List<LibraryEntry> = emptyList()) {
        compose.setContent {
            RecoveryTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    AiResultView(output, output.text, entries, { fail("stale") }, null, null)
                }
            }
        }
    }

    @Test fun compareShowsOnlyActualExcerptsAndSourcesRespectVisibility() {
        val entries = listOf("Утренний поезд", "Вечерний поезд").mapIndexed { index, title ->
            LibraryEntry(JSONObject().put("id", index.toString()).put("title", title).put("recoverySharedContent", true)
                .put("originalText", "Отправление в ${if (index == 0) "08" else "19"}:00"))
        }
        val sources = entries.map { checkNotNull(it.defaultResearchSource()) }
        show(AiCenterResult(AiCenterTask.Compare, "Два отправления [1] [2]", sources, "local"), entries)
        compose.onNodeWithText("Два отправления [1] [2]").assertIsDisplayed()
        compose.onNodeWithText("Сравнение").performScrollTo().performClick()
        compose.onNodeWithText("Отправление в 08:00").assertIsDisplayed()
        compose.onNodeWithText("Отправление в 19:00").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("result-compare-320.png")
        compose.onNodeWithText("Источники").performScrollTo().performClick()
        compose.onNodeWithTag("ai-citation-0").assertExists()
        compose.onNodeWithText("Выводы").performScrollTo().performClick()
        compose.onNodeWithText("Два отправления [1] [2]").assertIsDisplayed()
    }

    @Test fun codeCopiesWithoutMarkdownAndLinksOpenOnlyOnRequest() {
        var opened: String? = null
        val url = "https://example.org/test"
        compose.setContent {
            RecoveryTheme {
                AiResultDocument("```sh\necho hello\n```\n\nПодробности $url") { opened = it }
            }
        }
        compose.onNodeWithContentDescription("Копировать код").performClick()
        val app = ApplicationProvider.getApplicationContext<Context>()
        val clip = app.getSystemService(ClipboardManager::class.java)?.primaryClip
        assertEquals("echo hello", clip?.getItemAt(0)?.text?.toString()?.trimEnd())
        compose.onNodeWithText("Ссылки · 1").performClick()
        assertNull(opened)
        compose.onNodeWithText(url).performClick()
        assertEquals(url, opened)
    }

    @Test fun structuredDocumentHasSelectableOriginalTextAndHonestMissingSource() {
        val raw = "Кассовый чек\nМагазин: Книги\nИтого: 201 ₽"
        val source = AiCenterSource("absent", "Покупки", "", "Изображение", "", "photo", "old")
        show(AiCenterResult(AiCenterTask.Text, raw, listOf(source), "OCR"))
        compose.onNodeWithText("201 ₽").assertIsDisplayed()
        compose.onRoot().captureRoboImage("result-document-320.png")
        compose.onNodeWithText("Текст").performScrollTo().performClick()
        compose.onNodeWithText(raw).assertIsDisplayed()
        compose.onNodeWithText("Оригинал").performScrollTo().performClick()
        compose.onNodeWithTag("ai-citation-unavailable-0").assertExists()
    }
}
