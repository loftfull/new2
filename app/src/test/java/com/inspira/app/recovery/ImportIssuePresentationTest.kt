package com.inspira.app.recovery

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class ImportIssuePresentationTest {
    @get:Rule val compose = createComposeRule()

    private val dns = "Unable to resolve host \"example.org\": No address associated with hostname"

    @Test fun legacyFailuresHaveDistinctSummaries() {
        assertIssue(ImportIssueKind.Network, "Не удалось подключиться к сайту", dns)
        assertIssue(ImportIssueKind.Network, "Не удалось подключиться к сайту", "failed to connect to example.org")
        assertIssue(ImportIssueKind.SourceUnavailable, "Источник недоступен", "Источник вернул HTTP 404")
        assertIssue(ImportIssueKind.SourceUnavailable, "Источник недоступен", "Источник вернул HTTP 503")
        assertIssue(ImportIssueKind.Restricted, "Источник ограничил доступ", "Источник вернул HTTP 403")
        assertIssue(ImportIssueKind.Restricted, "Источник ограничил доступ", "HTTP 429")
        assertIssue(ImportIssueKind.Restricted, "Источник ограничил доступ", INSTAGRAM_ACCESS_REQUIRED)
        assertIssue(ImportIssueKind.MissingMetadata, "Текст и сведения о публикации недоступны",
            "Текст для чтения офлайн не найден. Ссылка сохранена.")
        assertIssue(ImportIssueKind.Other, "Не удалось загрузить содержимое", "Unexpected response payload at offset 166")
        assertNull(importIssuePresentation(""))
    }

    @Test fun incompleteCarouselKeepsCountAlongsideAccessRestriction() {
        val count = "Сохранено медиа: 2 из 3."
        assertEquals(count, importIssuePresentation(count)?.summary)
        val combined = "$count $INSTAGRAM_ACCESS_REQUIRED"
        assertIssue(ImportIssueKind.Restricted, "Источник ограничил доступ · $count", combined)
    }

    @Test fun catalogAndProjectHideRawNetworkException() {
        LibraryStore(ApplicationProvider.getApplicationContext()).use { store ->
            val entry = failedEntry(store)
            val columns = androidx.compose.runtime.mutableIntStateOf(CatalogLayout.Rows.columns)
            compose.setContent {
                RecoveryTheme {
                    LibraryCatalog(listOf(entry), listOf(entry), store, emptyList(), null, columns.intValue, false,
                        MaterialFilters(), null, "", "", false, null,
                        onAdd = {}, onSource = {}, onTopic = {}, onFilters = {}, onOpen = {},
                        projectReasons = mapOf(entry.id to "Содержимое недоступно"),
                        sourceDisplayMode = SourceDisplayMode.ICONS, onSourceSettings = {})
                }
            }
            val grid = compose.onNodeWithTag("material-grid")
            val summary = "Не удалось подключиться к сайту"
            grid.performScrollToKey(entry.id)
            compose.onNodeWithTag("material-status-${entry.id}", useUnmergedTree = true)
                .assertIsDisplayed().assertTextEquals(summary)
            compose.onNodeWithText(dns, useUnmergedTree = true).assertDoesNotExist()
            compose.runOnIdle { columns.intValue = CatalogLayout.TwoColumns.columns }
            grid.performScrollToKey(entry.id)
            compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, summary))
                .assertIsDisplayed()
            compose.onNodeWithText(dns, useUnmergedTree = true).assertDoesNotExist()
            compose.runOnIdle { columns.intValue = CatalogLayout.Project.columns }
            grid.performScrollToKey(entry.id)
            compose.onNodeWithTag("project-material-${entry.id}").assertIsDisplayed()
            compose.onNodeWithText(summary, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText(dns, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun detailOpensOriginalDiagnosticWithoutChangingMaterialOrRetryAction() {
        LibraryStore(ApplicationProvider.getApplicationContext()).use { store ->
            val entry = failedEntry(store)
            var retried: String? = null
            compose.setContent {
                RecoveryTheme {
                    RecoveryDetail(listOf(entry), entry.id, store, {}, {}, {}, {},
                        onRetry = { retried = it }, onSave = {}, onSend = {})
                }
            }
            val reader = compose.onNodeWithTag("post-reader-${entry.id}")
            reader.performScrollToNode(hasText("Не удалось подключиться к сайту"))
            compose.onNodeWithText(dns).assertDoesNotExist()
            reader.performScrollToNode(hasText("Технические сведения"))
            compose.onNodeWithText("Технические сведения").performClick()
            compose.onNodeWithText(dns).assertIsDisplayed()
            compose.onNodeWithText("ID материала · ${entry.id}").assertIsDisplayed()
            compose.onNodeWithContentDescription("Закрыть окно «Технические сведения»").performClick()
            compose.onNodeWithText(dns).assertDoesNotExist()
            reader.performScrollToNode(hasText("Повторить загрузку"))
            compose.onNodeWithText("Повторить загрузку").performClick()
            compose.runOnIdle {
                assertEquals(entry.id, retried)
                assertEquals(dns, store.find(entry.id)?.error)
                assertEquals("PARTIAL", store.find(entry.id)?.state)
            }
        }
    }

    private fun failedEntry(store: LibraryStore): LibraryEntry {
        val entry = LibraryEntry(JSONObject().put("id", "import-diagnostic")
            .put("sourceUrl", "https://example.org/article").put("title", "Материал")
            .put("state", "PARTIAL").put("error", dns))
        store.upsert(entry)
        return requireNotNull(store.find(entry.id))
    }

    private fun assertIssue(kind: ImportIssueKind, summary: String, raw: String) {
        val issue = requireNotNull(importIssuePresentation(raw))
        assertEquals(kind, issue.kind)
        assertEquals(summary, issue.summary)
        assertEquals(raw, issue.diagnostic)
    }
}
