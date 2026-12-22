package com.inspira.app.recovery

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class MaterialAiContextTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actionsDistinguishSilentUnavailableAndAlreadyTranscribedVideo() {
        val video = MaterialAiCapabilities(video = true, localVideo = true, audio = MaterialAudio.Present)
        fun actions(c: MaterialAiCapabilities) = contextualMaterialActions(c).map(MaterialAiOption::action)
        val processed = actions(video.copy(indexedVideo = true, indexedSpeech = true, text = true))
        assertEquals(MaterialAiAction.SavedVideo, processed.first())
        assertFalse(MaterialAiAction.Speech in processed)
        assertTrue(MaterialAiAction.Speech in actions(video))
        assertEquals(listOf(MaterialAiAction.Scenes, MaterialAiAction.Frames), actions(video.copy(audio = MaterialAudio.Absent)))
        assertEquals(listOf(MaterialAiAction.Scenes, MaterialAiAction.Frames), actions(video.copy(audio = MaterialAudio.Unknown)))
        assertFalse(MaterialAiAction.Speech in actions(video.copy(transcript = true)))
        assertTrue(MaterialAiAction.Summary in actions(video.copy(transcript = true)))
        assertEquals(listOf(MaterialAiAction.Retry, MaterialAiAction.Attach, MaterialAiAction.Original),
            actions(MaterialAiCapabilities(video = true, link = true, retry = true, attach = true)))
    }

    @Test fun bindsTheRequestedLocalSlideAndRejectsChangedSource() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            fun picture(id: String, data: String): JSONObject {
                val temp = java.io.File.createTempFile("photo", ".fixture", app.cacheDir).apply { writeText(data) }
                val installed = installVerifiedMediaDownload(temp, store.mediaRoot)
                return JSONObject().put("id", id).put("sha256", installed.name).put("mimeType", "image/png").put("role", "CONTENT")
            }
            val first = picture("first", "first fixture")
            val second = picture("second", "second fixture")
            val id = store.saveSharedContent("", JSONArray(listOf(first, second)))
            val entry = checkNotNull(store.find(id))
            val context = resolveMaterialAiContext(entry, store, "second")
            assertEquals("second", context.attachmentId)
            assertEquals(second.text("sha256"), context.photoSha256)
            assertTrue(context.options.any { it.action == MaterialAiAction.Slides })
            val token = materialConversationKey(store.projectId, id, context)
            assertNotEquals(token, materialConversationKey("other-profile", id, context))
            verifyMaterialAiSource(store, id, "second", token, photo = true)
            checkNotNull(context.photo).writeText("changed fixture")
            assertThrows(RecoveryAiServiceException::class.java) {
                verifyMaterialAiSource(store, id, "second", token, photo = true)
            }
        }
    }

    @Test fun aiCenterOcrPersistsForTheMaterialChatAndLibrarianAndReusesTheScan() = kotlinx.coroutines.runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val input = java.io.File.createTempFile("rail", ".png", app.cacheDir).apply { writeText("test pixels") }
            val stored = installVerifiedMediaDownload(input, store.mediaRoot)
            val asset = JSONObject().put("id", "ticket").put("sha256", stored.name)
                .put("mimeType", "image/png").put("role", "CONTENT")
            val id = store.saveSharedContent("", JSONArray().put(asset))
            val entry = checkNotNull(store.find(id))
            val before = resolveMaterialAiContext(entry, store, "ticket")
            assertTrue(before.options.any { it.action == MaterialAiAction.PhotoText })
            val source = aiCenterSource(entry, "Изображение", "", asset)
            val original = "ПОЕЗД ВАГОН МЕСТО\n025 10 019\nКупе"
            val empty = runPhotoOcrJob(app, store, AiCenterTask.Text, source) {
                MediaOcrResult("", "fixture", "Local fixture")
            }
            assertTrue(empty.partial)
            assertNull(store.find(id)?.activeMediaOcr(asset))
            var runs = 0
            repeat(2) {
                val outcome = runPhotoOcrJob(app, store, AiCenterTask.Text, source) {
                    runs++
                    MediaOcrResult(original, "fixture", "Local fixture")
                }
                assertTrue(outcome.result.text.contains("## Железнодорожный билет"))
                assertTrue(outcome.result.text.contains("- **Место** 019"))
                assertTrue(outcome.result.text.endsWith(original))
            }
            assertEquals(1, runs)
            val updated = checkNotNull(store.find(id))
            assertEquals(original, updated.activeMediaOcr(asset)?.text("text"))
            assertEquals(setOf(id), store.search("Купе"))
            val after = resolveMaterialAiContext(updated, store, "ticket")
            assertEquals(MaterialAiSubject.Document, after.subject)
            assertEquals("Текст распознан", after.localStatus)
            assertEquals(listOf("025", "10", "019", "Купе"), railTicketDetails(original).map { it.second })
            assertEquals(listOf("025", "10", "019"),
                railTicketDetails("ПОЕЗД\nВАГОН\nМЕСТО\n025\n10\n019").map { it.second })
            assertTrue(railTicketDetails("Поезд за 2 часа прошёл 300 км. Вагон и место уточняются.").isEmpty())
            assertTrue(after.source?.text?.contains("019") == true)
            assertFalse(after.options.any { it.action == MaterialAiAction.PhotoText || it.action == MaterialAiAction.Description })
            assertTrue(after.options.any { it.action == MaterialAiAction.SavedPhotoText })
            val proposal = updated.librarianAssessment(setOf("Путешествия"), mapOf("Путешествия" to listOf("Билеты")))
            assertEquals("Путешествия", proposal.proposal?.topic)
            assertEquals("Билеты", proposal.proposal?.section)
            val secondId = store.saveSharedContent("", JSONArray().put(JSONObject(asset.toString()).put("id", "second-ticket")))
            val secondEntry = checkNotNull(store.find(secondId))
            val secondAsset = secondEntry.visualAttachments.single()
            val secondSource = aiCenterSource(secondEntry, "Изображение", "", secondAsset)
            val interrupted = runCatching {
                runPhotoOcrJob(app, store, AiCenterTask.Text, secondSource) {
                    it.writeText("changed pixels")
                    MediaOcrResult(original, "fixture", "Local fixture")
                }
            }
            assertTrue(interrupted.isFailure)
            assertNull(store.find(secondId)?.activeMediaOcr(secondAsset))
            val corrupted = runCatching { runPhotoOcrJob(app, store, AiCenterTask.Text, source) { error("unexpected scan") } }
            assertTrue(corrupted.isFailure)
        }
    }

    @Test fun recognitionAndPanelUseTheActiveEditedScanWithAFullScanInHistory() = kotlinx.coroutines.runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val input = java.io.File.createTempFile("active", ".png", app.cacheDir).apply { writeText("active scan fixture") }
            val installed = installVerifiedMediaDownload(input, store.mediaRoot)
            val asset = JSONObject().put("id", "receipt").put("sha256", installed.name)
                .put("mimeType", "image/png").put("role", "CONTENT")
            val id = store.saveSharedContent("", JSONArray().put(asset))
            store.saveMediaOcr(id, asset, "Число 107 из старой версии")
            store.saveMediaOcr(id, asset, "Число 107", region = ImageEdit(left = .1f), editedText = "Число 101")
            val entry = checkNotNull(store.find(id))
            assertEquals(2, entry.ocrVersions(asset).size)
            val job = runPhotoOcrJob(app, store, AiCenterTask.Text, aiCenterSource(entry, "Изображение", "", asset)) {
                error("Must reuse active OCR")
            }
            assertEquals("Число 101", job.result.text)
            assertTrue(resolveMaterialAiContext(entry, store, "receipt").source?.text?.endsWith("Число 101") == true)
        }
    }

    @Test fun selectsSavedPageForTheRequestedPdfEvenWhenTheMaterialAlsoHasAnImage() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            fun localAsset(id: String, mime: String): JSONObject {
                val file = java.io.File.createTempFile("scope-", ".fixture", app.cacheDir).apply { writeText("test $id") }
                val installed = installVerifiedMediaDownload(file, store.mediaRoot)
                return JSONObject().put("id", id).put("sha256", installed.name).put("mimeType", mime).put("role", "CONTENT")
            }
            val photo = localAsset("photo", "image/png")
            val pdf = localAsset("pdf", "application/pdf")
            val id = store.saveSharedContent("Заметка к вложениям", JSONArray(listOf(photo, pdf)))
            store.saveResearchPdfPage(id, pdf, 4, "Название на четвёртой странице")
            store.saveResearchPdfPage(id, pdf, 2, "Название на второй странице")
            val entry = checkNotNull(store.find(id))
            val selected = resolveMaterialAiContext(entry, store, "pdf")
            assertEquals("pdf", selected.attachmentId)
            assertEquals(2, selected.savedPdfPage)
            assertEquals(null, selected.photo)
            assertTrue(selected.options.any { it.action == MaterialAiAction.SavedPdfText })
            assertTrue(selected.source?.text?.endsWith("Название на второй странице") == true)
            assertEquals(null, resolveMaterialAiContext(entry, store, "photo").savedPdfPage)
            val token = materialConversationKey(store.projectId, id, selected)
            verifyMaterialAiSource(store, id, "pdf", token, photo = false)
            store.saveResearchPdfPage(id, pdf, 2, "Исправленное название")
            assertThrows(RecoveryAiServiceException::class.java) {
                verifyMaterialAiSource(store, id, "pdf", token, photo = false)
            }
        }
    }

    @Test fun materialPanelRevealsRealToolsInlineAndOpensTheActiveScanDirectly() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val input = java.io.File.createTempFile("panel-rail", ".png", app.cacheDir).apply { writeText("panel pixels") }
            val installed = installVerifiedMediaDownload(input, store.mediaRoot)
            val asset = JSONObject().put("id", "rail").put("sha256", installed.name)
                .put("mimeType", "image/png").put("role", "CONTENT")
            val id = store.saveSharedContent("", JSONArray().put(asset))
            store.saveMediaOcr(id, asset, "ПОЕЗД\nВАГОН\nМЕСТО\n025\n10\n019")
            var opened = ""
            var question = ""
            var requested: Pair<MaterialAiAction?, String?>? = null
            compose.setContent {
                RecoveryTheme {
                    MaterialAiPanel(checkNotNull(store.find(id)), store, "rail", onAsk = { action, slide ->
                        requested = action to slide
                    }, onQuestion = { text, slide -> assertEquals("rail", slide); question = text },
                        onOriginal = {}, onScan = { error("Should open saved OCR") }, onSavedScan = { opened = it })
                }
            }
            compose.waitUntil(7_000) {
                compose.onAllNodesWithTag("material-ai-SavedPhotoText").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onRoot().captureRoboImage("material-ai-recognized.png")
            compose.onNodeWithTag("material-ai-question").performTextInput("Когда отправление?")
            compose.onNodeWithTag("material-ai-ask").performClick()
            assertEquals("Когда отправление?", question)
            compose.onNodeWithTag("material-ai-SavedPhotoText").performClick()
            assertEquals("rail", opened)
            compose.onNodeWithTag("material-ai-all-tools").performClick()
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.onNodeWithTag("material-ai-Summary").assertIsDisplayed().performClick()
            assertEquals(MaterialAiAction.Summary to "rail", requested)
            compose.onRoot().captureRoboImage("material-ai-expanded.png")
        }
    }

    @Test fun recognitionWorkspaceReadsSavedOcrWithoutQueuingAnAnalysis() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val file = java.io.File.createTempFile("workspace-ocr", ".png", app.cacheDir).apply { writeText("workspace pixels") }
            val installed = installVerifiedMediaDownload(file, store.mediaRoot)
            val asset = JSONObject().put("id", "ocr-photo").put("sha256", installed.name)
                .put("mimeType", "image/png").put("role", "CONTENT")
            val id = store.saveSharedContent("", JSONArray().put(asset))
            store.saveMediaOcr(id, asset, "ПОЕЗД\nВАГОН\nМЕСТО\n025\n10\n019")
            val entry = checkNotNull(store.find(id))
            val oldJobs = store.aiJobs.records.value
            compose.setContent {
                RecoveryTheme {
                    RecoveryAiCenter(listOf(entry), store, rememberRecoveryAiChatSession(store.projectId),
                        origin = entry, onOpenSaved = {}, initialMode = AiCenterMode.Recognition)
                }
            }
            // On reopen the active revision is shown without clicking or launching a new job.
            compose.waitUntil(7_000) {
                compose.onAllNodesWithText("Железнодорожный билет").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("ai-center-result").performScrollTo()
            assertEquals(oldJobs, store.aiJobs.records.value)
            compose.onRoot().captureRoboImage("recognition-structured-result.png")
        }
    }

    @Test fun materialReaderOpensChatWithItsOwnTextAndExplicitConsent() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        val config = RecoveryAiConfig(RecoveryAiProvider.OpenRouter)
        settings.save(config, "", false)
        // Consent preview only. No credential access or network request is needed.
        check(app.getSharedPreferences("recovery_ai_chat_v1", Context.MODE_PRIVATE).edit()
            .putString("binding_OpenRouter", config.credentialBinding()).putString("secret_OpenRouter", "preview-only").commit())
        OpenRouterCatalogCache(app).save(OpenRouterCatalog(
            listOf(OpenRouterModel("example/text:free", "Text", 32768, true)), System.currentTimeMillis()))
        LibraryStore(app).use { store ->
            val id = store.saveSharedContent("Доказательная нагрузка для одной заметки", JSONArray(), saveInNotes = true)
            val entry = checkNotNull(store.find(id))
            var opened by mutableStateOf(false)
            compose.setContent {
                val session = rememberRecoveryAiChatSession(store.projectId)
                RecoveryTheme {
                    if (opened) MaterialAiChat(entry, null, MaterialAiAction.Summary, store, session, listOf(entry)) { opened = false }
                    else RecoveryDetail(listOf(entry), id, store, onBack = {}, onEdit = {}, onCollection = {},
                        onDelete = {}, onRetry = {}, onSave = {}, onSend = {},
                        onMaterialQuestion = { _, _, _ -> fail("No question expected") },
                        onContextualAi = { current, slide, action ->
                            assertEquals(id, current)
                            assertNull(slide)
                            assertEquals(MaterialAiAction.Summary, action)
                            opened = true
                        })
                }
            }
            compose.onNodeWithText("Knowledge AI").performClick()
            compose.waitUntil(7_000) {
                compose.onAllNodesWithTag("material-ai-Summary").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onRoot().captureRoboImage("contextual-ai-material.png")
            compose.onNodeWithTag("material-ai-Summary").performClick()
            compose.waitUntil(7_000) {
                compose.onAllNodesWithTag("ai-chat-input").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("Текст заметки") and hasAnyAncestor(hasTestTag("ai-chat-material-kind"))).assertIsDisplayed()
            compose.onNodeWithTag("ai-chat-selected-tool").assertTextContains(MaterialAiAction.Summary.label)
            compose.onNodeWithTag("ai-chat-input").assert(hasText(MaterialAiAction.Summary.prompt.orEmpty()).not())
            compose.onRoot().captureRoboImage("contextual-ai-dialog.png")
            compose.onNodeWithTag("ai-chat-send").performClick()
            compose.onNode(hasText("— Начало цитаты —", substring = true) and hasAnyAncestor(isDialog()))
                .assertTextContains("Доказательная нагрузка для одной заметки", substring = true)
            compose.onNodeWithTag("ai-chat-send-confirm").assertIsEnabled()
            compose.onNodeWithText("Отмена").performClick()
            compose.onNodeWithText("Ответ AI").assertDoesNotExist()
        }
    }

    @Test fun distinguishesSubjectsFromEvidenceAndDoesNotGuessAmbiguousMedia() {
        fun actions(text: String) = contextualMaterialActions(MaterialAiCapabilities(video = true, text = true,
            subject = detectMaterialAiSubject(text, document = false))).map(MaterialAiOption::action)
        assertTrue(MaterialAiAction.MedicalClaims in actions("Нафтизиновый ринит: признаки и лечение"))
        assertTrue(MaterialAiAction.SoftwareNames in actions("Windows и настройка рабочего стола"))
        assertTrue(MaterialAiAction.DesignAudit in actions("UI dashboard, компоненты интерфейса"))
        assertNull(detectMaterialAiSubject("Утро в городе", document = false))
        assertNull(detectMaterialAiSubject("Windows dashboard", document = false))
        assertEquals("Электронный билет", materialAiTitle("IMG_202612.jpg", listOf("IMG_202612.jpg"), "Электронный билет\nМесто № 4", "Документ"))
        assertEquals("Поездка домой", materialAiTitle("Поездка домой", listOf("IMG_202612.jpg"), "Электронный билет", "Документ"))
    }

    @Test fun materialTabsKeepSecondSlideDraftAndEvidence() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            fun slide(index: Int): JSONObject {
                val file = java.io.File.createTempFile("slide", ".png", app.cacheDir)
                val bitmap = android.graphics.Bitmap.createBitmap(700, 440, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(android.graphics.Color.rgb(224, 237, 252))
                val ink = android.graphics.Paint().apply {
                    textSize = 54f
                    color = android.graphics.Color.rgb(36, 72, 118)
                }
                canvas.drawText("Показатели · $index", 48f, 110f, ink)
                ink.textSize = 36f
                canvas.drawText("Выручка   12 000 ₽", 48f, 248f, ink)
                canvas.drawText("Прибыль     2 000 ₽", 48f, 316f, ink)
                file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
                val installed = installVerifiedMediaDownload(file, store.mediaRoot)
                return JSONObject().put("id", "slide$index").put("sha256", installed.name)
                    .put("mimeType", "image/png").put("role", "CONTENT").put("width", 700).put("height", 440)
            }
            val second = slide(2)
            val id = store.saveSharedContent("Экономика проекта", JSONArray(listOf(slide(1), second)))
            store.saveMediaOcr(id, second, "Выручка 12 000 ₽. Прибыль 2 000 ₽.")
            val entry = checkNotNull(store.find(id))
            var asked: String? = null
            compose.setContent {
                RecoveryTheme {
                    RecoveryDetail(listOf(entry), id, store, {}, {}, {}, {}, {}, {}, {},
                        onContextualAi = { _, _, _ -> }, onMaterialQuestion = { _, asset, _ -> asked = asset })
                }
            }
            compose.onNodeWithContentDescription("Слайд 2 из 2").performClick()
            compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
            compose.onRoot().captureRoboImage("workspace-original.png")
            compose.onNodeWithText("Knowledge AI").performClick()
            fun awaitPanel() = compose.waitUntil(12_000) {
                compose.onAllNodesWithTag("material-ai-Metrics").fetchSemanticsNodes().isNotEmpty()
            }
            awaitPanel()
            compose.onNodeWithTag("material-ai-question").performTextInput("Какая маржа?")
            compose.onNodeWithText("Содержание").performClick()
            compose.onNodeWithText("Выручка 12 000 ₽. Прибыль 2 000 ₽.").assertIsDisplayed()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Копировать").fetchSemanticsNodes().isNotEmpty()
            }
            compose.mainClock.advanceTimeBy(450)
            compose.onRoot().captureRoboImage("workspace-content.png")
            compose.onNodeWithText("В заметки").performClick()
            compose.waitUntil(10_000) { store.entries.value.any { it.aiCenterReferences().isNotEmpty() } }
            val note = store.entries.value.single { it.aiCenterReferences().isNotEmpty() }
            assertEquals(id, note.aiCenterReferences().single().text("materialId"))
            assertEquals(2, note.aiCenterReferences().single().optInt("mediaPosition"))
            assertTrue(note.readerBody.contains("12 000 ₽"))
            compose.onNodeWithText("Оригинал").performClick()
            compose.onNodeWithTag("inline-media-counter").assertTextEquals("2 / 2")
            compose.onNodeWithText("Knowledge AI").performClick()
            awaitPanel()
            compose.onNodeWithTag("material-ai-question").assertTextContains("Какая маржа?")
            compose.mainClock.advanceTimeBy(450)
            compose.onRoot().captureRoboImage("workspace-intelligence.png")
            compose.onNodeWithTag("material-ai-ask").performClick()
            assertEquals("slide2", asked)
        }
    }
}
