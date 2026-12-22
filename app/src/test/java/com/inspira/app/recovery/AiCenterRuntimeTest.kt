package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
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

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun dashboardKeepsHistoryAndToolsReachableAtDoubleTextSize() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            compose.setContent {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                    RecoveryTheme { RecoveryAiCenter(emptyList(), store, rememberRecoveryAiChatSession(), onOpenSaved = {},
                        onImportSettings = {}) }
                }
            }
            compose.onNodeWithTag("ai-dashboard-execution-mode").assertIsDisplayed()
            compose.onRoot().captureRoboImage("recovery-ai-dashboard-large-font.png")
            compose.onNodeWithTag("ai-dashboard-scenarios").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Задачи AI").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("История диалогов").performClick()
            compose.onNodeWithText("Рекомендации по истории").assertIsOn().performClick().assertIsOff()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun jobHistoryFiltersErrorsAndShowsRecordedModelAndDuration() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val db = store.writableDatabase
            val input = org.json.JSONObject().put("task", "Summary").put("kind", "Cloud").toString()
            db.execSQL("INSERT INTO ai_processing_jobs(id,state,input,updated_at) VALUES(?,?,?,?)",
                arrayOf<Any>("ready", "Done", input, 2L))
            db.execSQL("INSERT INTO ai_processing_jobs(id,state,input,diagnostic,updated_at) VALUES(?,?,?,?,?)",
                arrayOf<Any>("broken", "Failed", input, "Лимит запросов", 1L))
            db.execSQL("INSERT INTO ai_job_execution(job_id,duration_ms,model,zero_cost) VALUES(?,?,?,?)",
                arrayOf<Any>("ready", 2500L, "test/model:free", 1))
            compose.setContent {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                    RecoveryTheme { AiJobCenter(store, emptyList(), {}, {}, null, {}, wholeProfile = true) }
                }
            }
            compose.waitUntil(7_000) { compose.onAllNodesWithTag("ai-job-broken").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("ai-job-filter-Attention").performScrollTo().performClick()
            compose.onNodeWithTag("ai-job-ready").assertDoesNotExist()
            compose.onNodeWithTag("ai-job-broken").performClick()
            compose.onNodeWithText("Лимит запросов").assertIsDisplayed()
            compose.onNodeWithContentDescription("К задачам AI").performClick()
            compose.onNodeWithTag("ai-job-filter-Done").performScrollTo().performClick()
            compose.onNodeWithTag("ai-job-ready").performClick()
            compose.onNodeWithText("Модель · test/model:free").assertIsDisplayed()
            compose.onNodeWithText("Время обработки", substring = true).assertIsDisplayed()
            compose.onRoot().captureRoboImage("unified-ai-job-history.png")
        }
    }

    @Test fun savedVideoMarksPassMillisecondPositionToThePlayerAction() {
        var opened: AiVideoMark? = null
        val marks = listOf(AiVideoMark(365_321, false), AiVideoMark(370_000, true))
        compose.setContent {
            RecoveryTheme { Column { VideoReferenceMarks(marks) { opened = it } } }
        }
        compose.onNodeWithText("Речь · 6:05").assertDoesNotExist()
        compose.onNodeWithText("Таймкоды · 2").performClick()
        compose.onNodeWithText("Речь · 6:05").performClick()
        compose.runOnIdle { assertEquals(marks.first(), opened) }
        compose.onNodeWithText("Кадр · около 6:10").assertIsDisplayed()
        compose.onNodeWithText("Свернуть таймкоды").performClick()
        compose.onNodeWithText("Кадр · около 6:10").assertDoesNotExist()
    }

    @Test fun researchPreviewsOnlyIncludedCollectionExcerptsBeforeSending() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val previous = settings.config()
        val custom = RecoveryAiConfig(RecoveryAiProvider.Custom, "sample-model", "https://fixture.example.org/v1/chat/completions")
        settings.save(custom, "", false)
        try {
            LibraryStore(app).use { store ->
                fun material(title: String, body: String): LibraryEntry {
                    val id = store.saveSharedContent(body, JSONArray())
                    store.edit(id) { it.put("title", title) }
                    return checkNotNull(store.find(id))
                }
                val first = material("Плитка для ванной", "Керамика при ремонте ванной")
                val second = material("Выбор материала", "Керамика для кухонного фартука")
                val third = material("Лишний источник", "Керамика для фасадов")
                material("Другая коллекция", "Керамика и ремонт крыши")
                compose.setContent {
                    RecoveryTheme {
                        RecoveryAiCenter(listOf(first, second, third), store, rememberRecoveryAiChatSession(),
                            initialMode = AiCenterMode.Research, scopeName = "Коллекция ремонта", onOpenSaved = {})
                    }
                }
                compose.onNodeWithTag("ai-center-parameter").performScrollTo().performTextInput("Сравни керамика ремонт")
                compose.onNodeWithTag("ai-research-find").performScrollTo().performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText(third.readerTitle).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(third.readerTitle).performScrollTo().performClick()
                compose.onNodeWithTag("ai-studio-dialogue").performScrollTo().performClick()
                compose.onNodeWithTag("ai-center-parameter").assertTextContains("Сравни керамика ремонт")
                compose.onRoot().captureRoboImage("audit-knowledge-studio-dialogue.png")
                compose.onNodeWithTag("ai-center-parameter").performTextReplacement("Керамика для ремонта")
                compose.onNodeWithText("Подобрать заново").assertExists()
                compose.onNodeWithTag("ai-center-run").assertIsNotEnabled()
                compose.onNodeWithTag("ai-center-parameter").performTextReplacement("Сравни керамика ремонт")
                compose.onNodeWithTag("ai-center-run").performScrollTo().performClick()
                val dialog = hasAnyAncestor(isDialog())
                compose.onNode(hasText(first.readerTitle) and dialog).assertExists()
                compose.onNode(hasText(second.readerTitle) and dialog).assertExists()
                compose.onNode(hasText(third.readerTitle) and dialog).assertDoesNotExist()
                compose.onNode(hasText("Другая коллекция") and dialog).assertDoesNotExist()
                compose.onNodeWithText("Отмена").performClick()
                compose.onNodeWithTag("ai-center-result").assertDoesNotExist()
            }
        } finally {
            settings.save(previous, "", false)
        }
    }

    @Test fun semanticGraphShowsSharedTermsAndCanRecenter() {
        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            val ids = listOf("Устройство телескопа и оптика", "Оптика телескопа для наблюдения звёзд")
                .map { store.saveSharedContent(it, JSONArray()) }
            val rows = ids.map { checkNotNull(store.find(it)) }
            compose.setContent { RecoveryTheme { DashboardConnections(rows, store, {}, {}, {}) } }
            compose.onNodeWithText("Выбрать материал").performClick()
            compose.onNodeWithText(rows.first().readerTitle).performScrollTo().performClick()
            compose.onNodeWithText("Готово").performClick()
            compose.onNodeWithText("По содержанию").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("Похожее содержание", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onRoot().captureRoboImage("knowledge-semantic-graph.png")
            compose.onNodeWithText("Почему связаны").performScrollTo().performClick()
            compose.onNodeWithText("Свернуть сравнение").assertExists()
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("knowledge-graph-evidence.png")
            compose.onNodeWithTag("ai-graph-node-" + ids.last()).performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithTag("ai-graph-node-" + ids.first()).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun compactDashboardOpensConnectionsAndUsesOnlyTheChosenTopic() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val source = store.saveSharedContent("Материал курса о керамике", JSONArray())
            val related = store.saveSharedContent("Описание керамической плитки", JSONArray())
            val other = store.saveSharedContent("Путешествие", JSONArray())
            listOf(source, related).forEach { id -> store.edit(id) { it.put("topic", "Ремонт").put("recoveryTopicEdited", true) } }
            store.edit(other) { it.put("topic", "Путешествия").put("recoveryTopicEdited", true) }
            val entries = listOf(source, related, other).map { checkNotNull(store.find(it)) }
            var opened: String? = null
            compose.setContent {
                RecoveryTheme { RecoveryAiCenter(entries, store, rememberRecoveryAiChatSession(), onOpenSaved = { opened = it },
                    onImportSettings = {}) }
            }
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("recovery-ai-dashboard.png")
            compose.onNodeWithText("Все инструменты").assertDoesNotExist()
            compose.onNodeWithTag("ai-dashboard-scenarios").assertIsDisplayed()
            compose.onNodeWithTag("ai-dashboard-context").performClick()
            compose.onNodeWithText("Темы").performClick()
            compose.onNodeWithTag("ai-context-search").performTextInput("Ремонт")
            compose.onNodeWithText("Ремонт · 2").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(isPopup()).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("ai-dashboard-connections").performScrollTo().performClick()
            compose.onNodeWithText("Выбрать материал").performClick()
            compose.onNodeWithText(entries.first().readerTitle).performScrollTo().performClick()
            compose.onNodeWithText("Готово").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-connection-graph").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText(entries.first().readerTitle).assertCountEquals(1)
            compose.onRoot().captureRoboImage("ai-connections-graph.png")
            compose.onNodeWithTag("ai-graph-node-$related").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-graph-node-$source").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("ai-graph-node-$source").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-graph-node-$related").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText(entries[1].readerTitle) and hasText("Общая тема · Ремонт")).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(related, opened) }
            compose.onNodeWithText(entries.last().readerTitle, substring = true).assertDoesNotExist()
            compose.onNodeWithText("План по связанным материалам").performScrollTo().performClick()
            compose.onNodeWithText("Связи · 2 материала").assertIsDisplayed()
            compose.onNodeWithTag("ai-chat-input").assertTextContains("Составь план действий по связанным материалам.")
            compose.onNodeWithContentDescription("Добавить вложение").assertDoesNotExist()
        }
    }

    @Test fun dashboardOpensTheSharedChatWithTheQuestionAndWithoutSubmitting() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            compose.setContent {
                RecoveryTheme { RecoveryAiCenter(emptyList(), store, rememberRecoveryAiChatSession(), onOpenSaved = {}) }
            }
            compose.onNodeWithTag("ai-center-question").performTextInput("Что сохранено о ремонте?")
            compose.onNodeWithTag("ai-center-chat").performClick()
            compose.onNodeWithTag("ai-chat-input").assertTextContains("Что сохранено о ремонте?")
            compose.onRoot().captureRoboImage("recovery-ai-draft.png")
            compose.onNodeWithContentDescription("К AI-центру").performClick()
            compose.onNodeWithTag("ai-center-question").assertTextContains("Что сохранено о ремонте?")
        }
    }

    @Test fun dashboardOpensPersistedImportStatesFromTheActiveLibrary() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val id = store.saveSharedContent("Разбор материала", JSONArray())
            store.edit(id) { it.put(ImportAiStateKey, ImportAiState.QUEUED.name) }
            val material = checkNotNull(store.find(id))
            assertEquals(ImportAiState.QUEUED, material.importAiState)
            var opened: String? = null
            compose.setContent {
                RecoveryTheme { RecoveryAiCenter(listOf(material), store, rememberRecoveryAiChatSession(), onOpenSaved = { opened = it }) }
            }
            compose.onNodeWithText("AI-анализ при импорте", substring = true).performScrollTo().performClick()
            compose.onNodeWithTag("ai-import-activity").assertIsDisplayed()
            compose.onNodeWithText("AI ожидает данные публикации", substring = true).performClick()
            compose.runOnIdle { assertEquals(id, opened) }
        }
    }

    @Test fun dashboardOpensAnExistingResultFromTheActiveLibrary() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val source = AiCenterSource("source", "Материал о ремонте", "", "Текст", "Данные источника")
            val id = store.saveAiCenterResult(AiCenterResult(AiCenterTask.Guide, "Шаги ремонта", listOf(source), "test"), "Шаги ремонта")
            val result = checkNotNull(store.find(id))
            var opened: String? = null
            compose.setContent {
                RecoveryTheme { RecoveryAiCenter(listOf(result), store, rememberRecoveryAiChatSession(), onOpenSaved = { opened = it }) }
            }
            compose.onNodeWithText("Последние результаты").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(result.readerTitle).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(id, opened) }
        }
    }

    @Test fun autoRoutingShowsBothModelsAndEndpointBeforeSendingFromChat() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val config = RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "openrouter/free")
        settings.save(config, "", false, autoText = true)
        val prefs = app.getSharedPreferences("recovery_ai_chat_v1", Context.MODE_PRIVATE)
        // Only satisfy the readiness indicator. Cancel before the code could access a credential.
        check(prefs.edit().putString("binding_OpenRouter", config.credentialBinding())
            .putString("secret_OpenRouter", "unused-test-fixture").commit())
        val primary = OpenRouterModel("sample/small:free", "Small", 8192, true)
        val reserve = OpenRouterModel("sample/large:free", "Large", 32768, true)
        OpenRouterCatalogCache(app).save(OpenRouterCatalog(listOf(reserve, primary), System.currentTimeMillis()))
        LibraryStore(app).use { store ->
            compose.setContent {
                RecoveryTheme { RecoveryAiCenter(emptyList(), store, rememberRecoveryAiChatSession(), onOpenSaved = {}) }
            }
            compose.onNodeWithTag("ai-center-question").performTextInput("Что сохранено о ремонте?")
            compose.onNodeWithTag("ai-center-chat").performClick()
            compose.onNodeWithContentDescription("Автовыбор модели").assertExists()
            compose.onNodeWithTag("ai-chat-send").performClick()
            compose.onNodeWithText("Источники не найдены").assertIsDisplayed()
            compose.onNodeWithText("Задать общий вопрос").performClick()
            val dialog = hasAnyAncestor(isDialog())
            compose.waitUntil(5_000) { compose.onAllNodes(hasText(primary.id + " · openrouter.ai") and dialog).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText(primary.id + " · openrouter.ai") and dialog).assertExists()
            compose.onNode(hasText(reserve.id, substring = true) and dialog).assertExists()
            compose.onNode(hasText("Предел цены", substring = true) and dialog).assertExists()
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithTag("ai-chat-input").assertTextContains("Что сохранено о ремонте?")
            compose.onNodeWithText("Ответ AI").assertDoesNotExist()
        }
    }

    @Test fun cachedOpenRouterModelsCanBeChosenWithoutChangingTheActiveModel() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val current = settings.config()
        val model = OpenRouterModel("example/text:free", "Text model", 4096)
        OpenRouterCatalogCache(app).save(OpenRouterCatalog(listOf(model), 100L))
        compose.setContent {
            RecoveryTheme { RecoveryAiSettingsSheet(rememberRecoveryAiChatSession()) {} }
        }
        compose.onNodeWithTag("ai-connection-OpenRouter").performClick()
        compose.onNodeWithTag("ai-settings-Models").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("моделей 1", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Text model").performScrollTo().performClick()
        compose.onNodeWithTag("ai-model-id").performScrollTo().assertTextContains(model.id)
        assertEquals(current, settings.config())
    }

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
        compose.onRoot().captureRoboImage("video-analysis-available.png")
        compose.onNodeWithText("Список таймкодов").performClick()
        val save = compose.onNodeWithText("Сохранить заметку")
        save.performScrollTo().performClick()
        compose.onNodeWithContentDescription("К AI-центру").assertIsDisplayed()
        compose.onNodeWithContentDescription("Настройки AI").assertIsDisplayed()
        compose.waitUntil(10_000) { store.entries.value.any { it.json.text("recoveryAiTask") == "Video" } }
        val saved = store.entries.value.single { it.json.text("recoveryAiTask") == "Video" }
        assertTrue(saved.readerBody.contains("1:15"))
        assertEquals(id, saved.aiCenterReferences().single().text("materialId"))
        assertEquals(video.url, saved.aiCenterReferences().single().text("url"))
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Открыть заметку") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Открыть заметку").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(saved.id, opened) }
        store.close()
    }

    @Test fun editsTranscriptCueWithoutExposingWebVttOrChangingTiming() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val id = store.saveUrl("https://www.youtube.com/watch?v=23456789012")
            val initial = checkNotNull(store.find(id))
            val original = parseAiTranscript("WEBVTT\n\n00:00:01.125 --> 00:00:03.875\nПервая команда")
            assertTrue(store.saveVideoTranscript(id, null, null, original, initial.url))
            val entry = checkNotNull(store.find(id))
            compose.setContent {
                RecoveryTheme {
                    RecoveryAiCenter(listOf(entry), store, rememberRecoveryAiChatSession(),
                        origin = entry, initialMode = AiCenterMode.Video, onOpenSaved = {})
                }
            }
            compose.onNodeWithText("Текст").performClick()
            compose.onNodeWithText("Редактировать транскрипцию").performScrollTo().performClick()
            compose.onNodeWithText("WEBVTT", substring = true).assertDoesNotExist()
            compose.onNodeWithTag("ai-transcript-cue-0").performTextReplacement("Команда исправлена")
            compose.onNodeWithText("Сохранить транскрипцию").performClick()
            compose.waitUntil(5_000) {
                store.find(id)?.availableVideoTranscript(null)?.cues?.singleOrNull()?.text == "Команда исправлена"
            }
            val changed = checkNotNull(store.find(id)?.availableVideoTranscript(null))
            assertEquals(original.cues.single().copy(text = "Команда исправлена"), changed.cues.single())
        }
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
            compose.onNodeWithTag("ai-connection-GigaChat").performClick()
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
            compose.onNodeWithContentDescription("Редактировать результат").performScrollTo().performClick()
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
        val openRouter = RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "openrouter/free")
        settings.save(openRouter, "", false)
        val prefs = app.getSharedPreferences("recovery_ai_chat_v1", Context.MODE_PRIVATE)
        // The confirmation is cancelled before a credential can be used or a request sent.
        check(prefs.edit().putString("binding_OpenRouter", openRouter.credentialBinding())
            .putString("secret_OpenRouter", "unused-test-fixture").commit())
        compose.setContent {
            RecoveryTheme { RecoveryAiSettingsSheet(rememberRecoveryAiChatSession()) {} }
        }
        compose.onNodeWithTag("ai-connection-OpenRouter").performClick()
        compose.onNodeWithText("Проверить подключение").performScrollTo().performClick()
        compose.onNodeWithText("Проверить подключение?").onParent().onParent().captureRoboImage("recovery-ai-probe.png")
        compose.onNodeWithText(AiProbeQuestion, substring = true).assertExists()
        compose.onNodeWithText("Отмена").performClick()
        assertNull(settings.lastCheck(openRouter.provider))
        compose.onNodeWithTag("ai-settings-Rules").performClick()
        compose.onNodeWithText("Автовыбор бесплатной модели для текста").performScrollTo().performClick()
        compose.onNodeWithTag("ai-settings-Connections").performClick()
        compose.onNodeWithText("Проверить подключение").performScrollTo().assertIsNotEnabled()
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
            compose.onNodeWithTag("ai-mode-Research").performScrollTo().performClick()
            compose.onNodeWithText(AiCenterTask.Compare.label).performClick()
            compose.onNodeWithTag("ai-studio-dialogue").assertIsNotEnabled()
            compose.onNodeWithTag("ai-center-select").performClick()
            compose.onNodeWithText("Второй источник").performClick()
            compose.onNodeWithText("Готово").performClick()
            compose.onNodeWithTag("ai-studio-dialogue").performScrollTo().performClick()
            compose.onNodeWithTag("ai-center-run").performScrollTo().performClick()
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
