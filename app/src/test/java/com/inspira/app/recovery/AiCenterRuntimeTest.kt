package com.inspira.app.recovery

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class AiCenterRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensCenterAndSavesTimestampNoteWithoutAnApiKey() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore(app)
        val id = store.saveUrl("https://www.youtube.com/watch?v=12345678901")
        store.edit(id) { it.put("title", "Мастерская") }
        val source = store.find(id)!!
        val transcript = parseAiTranscript("[00:03] Список инструментов\n\n[01:15] Настройка оборудования")
        assertTrue(store.saveVideoTranscript(id, null, null, transcript, source.url))
        val video = store.find(id)!!
        var opened: String? = null
        compose.setContent {
            RecoveryTheme {
                RecoveryAiCenter(listOf(video), store, rememberRecoveryAiChatSession(), origin = video, onOpenSaved = { opened = it })
            }
        }
        compose.onNodeWithTag("ai-center").assertIsDisplayed().captureRoboImage("recovery-ai-center.png")
        compose.onNodeWithTag("ai-mode-Video").performClick()
        compose.onNodeWithText("Транскрипция доступна").assertIsDisplayed()
        compose.onNodeWithText("Список таймкодов").performClick()
        val save = compose.onNodeWithText("Сохранить заметку")
        save.performScrollTo().performClick()
        compose.waitUntil(10_000) { store.entries.value.any { it.json.text("recoveryAiTask") == "Video" } }
        val saved = store.entries.value.single { it.json.text("recoveryAiTask") == "Video" }
        assertTrue(saved.readerBody.contains("1:15"))
        assertEquals(id, saved.aiCenterReferences().single().text("materialId"))
        assertEquals(video.url, saved.aiCenterReferences().single().text("url"))
        compose.onNodeWithText("Открыть заметку").performScrollTo().performClick()
        assertEquals(saved.id, opened)
        store.close()
    }

    @Test fun modelSetupIsAvailableBeforePickingAPhoto() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            compose.setContent {
                RecoveryTheme {
                    RecoveryAiCenter(emptyList(), store, rememberRecoveryAiChatSession(),
                        initialMode = AiCenterMode.Recognition, onOpenSaved = {})
                }
            }
            compose.onNodeWithText("Распознать на устройстве").assertIsNotEnabled()
            compose.onNodeWithTag("ai-center-run").assertIsEnabled().performScrollTo().performClick()
            compose.onNodeWithTag("ai-provider-key").assertExists()
        }
    }

    @Test fun leavingWorkspaceAndReturningKeepsTheUnsavedAnswer() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val id = store.saveUrl("https://www.youtube.com/watch?v=12345678901")
            val source = checkNotNull(store.find(id))
            assertTrue(store.saveVideoTranscript(id, null, null,
                parseAiTranscript("[00:03] Список инструментов\n[01:15] Настройка оборудования"), source.url))
            val entry = checkNotNull(store.find(id))
            val active = mutableStateOf(true)
            compose.setContent {
                val holder = rememberSaveableStateHolder()
                val session = rememberRecoveryAiChatSession()
                if (active.value) holder.SaveableStateProvider("ai-center") {
                    RecoveryTheme { RecoveryAiCenter(listOf(entry), store, session, entry, onOpenSaved = {}) }
                }
            }
            compose.onNodeWithTag("ai-mode-Video").performClick()
            compose.onNodeWithText("Список таймкодов").performScrollTo().performClick()
            compose.onNodeWithTag("ai-center-result").performScrollTo().performTextReplacement("Мои правки")
            compose.runOnIdle { active.value = false }
            compose.waitForIdle()
            compose.runOnIdle { active.value = true }
            compose.onNodeWithTag("ai-center-result").performScrollTo().assertTextContains("Мои правки")
            compose.onNodeWithText("Список таймкодов").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Сбросить правки результата").performScrollTo().performClick()
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithTag("ai-center-result").assertTextContains("Мои правки")
        }
    }

    @Test fun connectionProbeRequiresApprovalAndIsDisabledForUnsavedModel() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val previous = settings.config()
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "sample-model", "https://fixture.example.org/v1/chat/completions")
        settings.save(custom, "", false)
        try {
            compose.setContent {
                RecoveryTheme { RecoveryAiSettingsSheet(rememberRecoveryAiChatSession()) {} }
            }
            compose.onNodeWithText("Проверить подключение").performScrollTo().performClick()
            compose.onNodeWithText("Проверить подключение?").onParent().onParent().captureRoboImage("recovery-ai-probe.png")
            compose.onNodeWithText(AiProbeQuestion, substring = true).assertExists()
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithText("sample-model").performTextReplacement("another-model")
            compose.onNodeWithText("Проверить подключение").assertIsNotEnabled()
        } finally {
            settings.save(previous, "", false)
        }
    }

    @Test fun comparisonRequiresTwoSourcesAndAsksBeforeSending() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore(app)
        val settings = RecoveryAiSettings(app)
        val previous = settings.config()
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "sample-model", "https://fixture.example.org/v1/chat/completions")
        settings.save(custom, "", false)
        val a = store.saveSharedContent("Первый источник\n" + "Тезис один. ".repeat(22) + "Конец первого источника", JSONArray())
        val b = store.saveSharedContent("Второй источник\nДругой тезис", JSONArray())
        try {
            compose.setContent {
                RecoveryTheme {
                    RecoveryAiCenter(listOf(store.find(a)!!, store.find(b)!!), store, rememberRecoveryAiChatSession(),
                        origin = store.find(a), onOpenSaved = {})
                }
            }
            compose.onNodeWithTag("ai-mode-Research").performClick()
            compose.onNodeWithTag("ai-center-run").assertIsNotEnabled()
            compose.onNodeWithTag("ai-center-select").performClick()
            compose.onNodeWithText("Второй источник").performClick()
            compose.onNodeWithText("Готово").performClick()
            compose.onNodeWithTag("ai-center-run").performClick()
            compose.onNodeWithText("Отправить в Свой сервер?").assertIsDisplayed()
            compose.onNodeWithText("Конец первого источника", substring = true).assertDoesNotExist()
            compose.onNodeWithTag("ai-confirm-source-0").performScrollTo().performClick()
            compose.onNodeWithText("Конец первого источника", substring = true).assertExists()
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithTag("ai-center-result").assertDoesNotExist()
        } finally {
            settings.save(previous, "", false)
            store.close()
        }
    }
}
