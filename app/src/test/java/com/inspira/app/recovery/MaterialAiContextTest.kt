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
        assertTrue(MaterialAiAction.Speech in actions(video))
        assertEquals(listOf(MaterialAiAction.Frames), actions(video.copy(audio = MaterialAudio.Absent)))
        assertEquals(listOf(MaterialAiAction.Frames), actions(video.copy(audio = MaterialAudio.Unknown)))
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

    @Test fun materialReaderOpensChatWithItsOwnTextAndExplicitConsent() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val settings = RecoveryAiSettings(app)
        settings.save(RecoveryAiConfig(RecoveryAiProvider.Custom, "test-model", "https://example.org/v1/chat/completions"), "", false)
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
                        onContextualAi = { current, slide, action ->
                            assertEquals(id, current)
                            assertNull(slide)
                            assertEquals(MaterialAiAction.Summary, action)
                            opened = true
                        })
                }
            }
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
            compose.onNodeWithTag("ai-chat-send-confirm").assertIsNotEnabled()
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
}
