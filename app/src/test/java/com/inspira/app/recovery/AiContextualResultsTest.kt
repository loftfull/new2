package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-xhdpi")
class AiContextualResultsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun commonTabsKeepLargeLabelsReachableAndDisableSelectionWhileBusy() {
        val selected = androidx.compose.runtime.mutableStateOf(KnowledgeStudioTab.Sources)
        val enabled = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            RecoveryTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                    Box(Modifier.width(320.dp).padding(horizontal = 16.dp)) {
                        KnowledgeStudioTabs(selected.value, enabled.value) { selected.value = it }
                    }
                }
            }
        }
        compose.onNodeWithText("Источники").assertIsSelected()
        compose.runOnIdle { selected.value = KnowledgeStudioTab.Results }
        compose.onNodeWithText("Результаты").assertIsDisplayed().assertIsSelected()
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithText("Диалог").performScrollTo().assertIsNotEnabled()
        compose.onRoot().captureRoboImage("audit-studio-tabs-large-text.png")
    }

    @Test fun resultHasReadableHeadingTableAndCodeAt320Dp() {
        val text = """
            ## Результат исследования

            **Важное** и *уточнение*.

            - Первый пункт
            - Второй пункт

            | Вариант | Стоимость | Условия |
            | --- | --- | --- |
            | Базовый | 50 ₽ | Без доплаты |

            ```sh
            echo 'строка для проверки прокрутки в результате'
            ```
        """.trimIndent()
        compose.setContent {
            RecoveryTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = HubDimensions.PagePadding)) {
                    AiResultDocument(text)
                }
            }
        }
        compose.onNodeWithText("Результат исследования").assertIsDisplayed()
        compose.onNodeWithText("Важное и уточнение.").assertExists()
        compose.onNodeWithTag("ai-result-table").assertIsDisplayed()
        compose.onNodeWithTag("ai-result-code").assertIsDisplayed()
        compose.onRoot().captureRoboImage("contextual-ai-result-320.png")
        assertNull(aiResultLink("javascript:alert(1)"))
        assertNull(aiResultLink("https://user:password@example.org/a"))
        assertEquals("https://example.org/a", aiResultLink("https://example.org/a"))
    }

    @Test fun aiTilesFitAt320DpWithLargeTextAndKeepTheirActions() {
        var tapped = false
        compose.setContent {
            RecoveryTheme {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                    Box(Modifier.width(320.dp).padding(16.dp)) {
                        DashboardTools(listOf(
                            DashboardTool("Исследовать", "search", "wide-research", "Ответ с источниками") { tapped = true },
                            DashboardTool("Распознать", "scan", "wide-scan", "Текст и таблицы") {},
                            DashboardTool("Видео", "play", "wide-video", "Речь, кадры, главы") {},
                        ))
                    }
                }
            }
        }
        compose.onNodeWithText("Ответ с источниками").assertIsDisplayed()
        compose.onNodeWithTag("wide-research").performClick()
        compose.runOnIdle { assertTrue(tapped) }
        compose.onRoot().captureRoboImage("ai-visual4-large-text-320.png")
    }

    @Test fun documentFieldsAndTablesPreserveEvidenceAndOmitMissingValues() {
        val parsed = structureAiDocument("""
            Электронный билет
            Откуда: Казань
            Куда: Москва
            Вагон № 6
            Место: 12
            Место: 17

            | Позиция | Сумма |
            | --- | --- |
            | Билет | 1990 ₽ |
        """.trimIndent())
        assertEquals("Билет", parsed.type)
        assertEquals(listOf("12", "17"), parsed.fields.filter { it.label == "Место" }.map(AiDocumentField::value))
        assertTrue(parsed.fields.any { it.label == "Вагон" && it.evidence == "Вагон № 6" })
        assertFalse(parsed.fields.any { it.label in setOf("Прибытие", "В пути", "Поезд") })
        assertTrue(checkNotNull(parsed.table).contains("1990 ₽"))
        assertEquals(1200 to 2400, aiPdfRasterSize(500, 1000, 2400))
        assertEquals(900 to 1, aiPdfRasterSize(100_000, 1, 900))
    }

    @Test fun pdfWorkspaceShowsTheSelectedPageAndSavedReferenceResolvesToIt() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val file = File.createTempFile("two-pages", ".pdf", app.cacheDir)
            file.writeText("%PDF-1.4\nFixture used with a deterministic renderer\n%%EOF")
            val digest = installVerifiedMediaDownload(file, store.mediaRoot).name
            val attachment = JSONObject().put("id", "pdf-test").put("sha256", digest)
                .put("mimeType", "application/pdf").put("role", "CONTENT")
            val id = store.saveSharedContent("Две страницы", JSONArray().put(attachment))
            val entry = checkNotNull(store.find(id))
            assertTrue(resolveMaterialAiContext(entry, store, null).options.any { it.action == MaterialAiAction.DocumentText && it.unavailable == null })
            val source = aiCenterSource(entry, AiPdfPageKind, "Document page 2", attachment).copy(documentPage = 2)
            assertEquals(AiCenterReferenceTarget(id, "pdf-test", 2), resolveAiCenterReferenceTarget(source.reference(), listOf(entry)))
            val rendered = mutableListOf<Int>()
            val openRequest = mutableIntStateOf(1)
            val targetPage = mutableIntStateOf(1)
            val restored = StateRestorationTester(compose)
            restored.setContent {
                RecoveryTheme {
                    rememberSaveableStateHolder().SaveableStateProvider("material:$id") {
                    AiPdfWorkspace(entry, "pdf-test", store, {}, {}, initialPage = targetPage.intValue, renderer = { _, index ->
                        synchronized(rendered) { rendered.add(index) }
                        2 to Bitmap.createBitmap(200, 260, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(android.graphics.Color.WHITE)
                            val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = 16f }
                            android.graphics.Canvas(this).drawText("Document page ${index + 1}", 20f, 48f, paint)
                        }
                    }, openRequest = openRequest.intValue)
                    }
                }
            }
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Страница 2 из 2").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Оригинал страницы 2").assertIsDisplayed()
            compose.onRoot().captureRoboImage("contextual-ai-pdf-320.png")
            compose.onNodeWithContentDescription("Предыдущая страница").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Страница 1 из 2").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf(1, 0), synchronized(rendered) { rendered.toList() })
            restored.emulateSavedInstanceStateRestore()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Страница 1 из 2").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { openRequest.intValue++ }
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Страница 2 из 2").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { targetPage.intValue = 0; openRequest.intValue++ }
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Страница 1 из 2").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun scopedResearchChecksOriginalAndSavesAnswerWithSourceWithoutCopying() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val allowed = store.saveSharedContent("Маяк в Мурманске. Архивный план навигации в порту.", JSONArray())
            val excluded = store.saveSharedContent("Маяк в Мурманске. Секрет второго контекста.", JSONArray())
            val pack = checkNotNull(store.chatResearchContext("Где маяк?", "Путешествия", setOf(allowed), false))
            assertEquals(listOf(allowed), pack.second.map(AiCenterSource::id))
            assertTrue(pack.first.context.text.contains("[1]"))
            assertFalse(pack.first.context.text.contains("Секрет второго контекста"))
            store.verifyChatResearchSources(pack.second)
            val turn = RecoveryAiTurn("Где маяк?", "Маяк в порту [1].", references = pack.second, indexedSources = true)
            val saved = checkNotNull(store.find(store.saveContextualAiTurn(turn)))
            assertEquals(listOf(allowed), saved.noteMaterialIds)
            assertTrue(saved.attachments.isEmpty())
            assertEquals(allowed, saved.aiCenterReferences().single().text("materialId"))
            val noteId = store.saveSharedContent("Моя исходная заметка", JSONArray(), saveInNotes = true)
            val noteText = checkNotNull(store.find(noteId)).readerBody
            val collectionId = store.createCollection("Результаты теста")
            store.linkAiAnswerToNote(saved.id, noteId)
            store.linkAiAnswerToNote(saved.id, noteId)
            store.linkAiAnswerToCollection(saved.id, collectionId)
            assertEquals(noteText, store.find(noteId)?.readerBody)
            assertEquals(listOf(saved.id), store.find(noteId)?.noteMaterialIds)
            assertTrue(store.collections.value.any { it.id == collectionId && saved.id in it.visibleMembers })
            assertNotNull(store.find(excluded))
            store.setReaderBody(allowed, "Текст изменился")
            assertThrows(RecoveryAiServiceException::class.java) { store.verifyChatResearchSources(pack.second) }
            assertThrows(IllegalArgumentException::class.java) { store.saveContextualAiTurn(turn.copy(id = java.util.UUID.randomUUID().toString())) }
        }
    }

    @Test fun historyRoundTripsTurnWithoutStoringPayloadAndIsIsolatedByProfile() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val primary = AiChatHistoryStore(app, "")
        val secondary = AiChatHistoryStore(app, "20000000-0000-4000-8000-000000000000")
        val reference = AiCenterSource("source", "Материал", "", "Текст", "Личный исходный фрагмент")
        val turn = RecoveryAiTurn("Вопрос", "Ответ", references = listOf(reference), indexedSources = true)
        primary.write(listOf(AiChatHistoryEntry("library", "Диалог", listOf(turn))))
        val restored = primary.read().single().turns.single()
        assertEquals(turn.id, restored.id)
        assertEquals("Ответ", restored.answer)
        assertEquals(reference.inputHash, restored.references.single().inputHash)
        assertEquals("", restored.references.single().excerpt)
        assertTrue(secondary.read().isEmpty())
        val base = app.noBackupFilesDir.resolve("ai-chat-home.json")
        assertTrue(base.renameTo(app.noBackupFilesDir.resolve("ai-chat-home.json.bak")))
        assertEquals(turn.id, primary.read().single().turns.single().id)
    }
}
