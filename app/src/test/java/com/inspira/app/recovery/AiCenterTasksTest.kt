package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiCenterTasksTest {
    @Test fun workspaceKeepsAnswersAssociatedWithTheirQuestionsAndSources() {
        val first = AiAnswerKey(AiCenterTask.ResearchAnswer, listOf("item"), "revision", "  Где маяк? ")
        val same = AiAnswerKey(AiCenterTask.ResearchAnswer, listOf("item"), "revision", "Где маяк?")
        val otherQuestion = AiAnswerKey(AiCenterTask.ResearchAnswer, listOf("item"), "revision", "Где порт?")
        val otherSource = AiAnswerKey(AiCenterTask.ResearchAnswer, listOf("item"), "updated", "Где маяк?")
        val workspace = AiWorkspaceDraft()
        workspace.answers[first.normalized()] = AiAnswerDraft().apply { answer = "У причала" }
        assertEquals("У причала", workspace.answers[same.normalized()]?.answer)
        assertNull(workspace.answers[otherQuestion.normalized()])
        assertNull(workspace.answers[otherSource.normalized()])
        val edited = AiAnswerDraft().apply {
            result = AiCenterResult(AiCenterTask.ResearchAnswer, "Первый ответ", emptyList(), "Тест")
            answer = "Моя правка"
        }
        workspace.rememberAnswer(first.normalized(), edited)
        repeat(14) { index ->
            workspace.rememberAnswer(first.copy(parameter = "Вопрос $index"), AiAnswerDraft())
        }
        assertEquals("Моя правка", workspace.answers[same]?.answer)
        assertEquals(12, workspace.answers.size)
    }

    @Test fun editorUsesFullReadablePostAndFallsBackToPdfText() {
        val body = "Инструкция по материалу. ".repeat(170).trim()
        val video = LibraryEntry(JSONObject().put("id", "reel").put("sourceUrl", "https://www.instagram.com/reel/Example/")
            .put("originalText", body))
        assertTrue(video.hasAiEditorSource())
        val entirePost = checkNotNull(video.aiEditorSource())
        assertEquals(body, entirePost.excerpt)
        assertEquals(body, currentAiReferenceExcerpt(entirePost.reference(), video))
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val pdf = JSONObject().put("id", "editor-pdf").put("sha256", "c".repeat(64)).put("mimeType", "application/pdf")
            val id = store.saveSharedContent("", JSONArray().put(pdf))
            store.saveResearchPdfPage(id, pdf, 2, "Номер заказа и контрольные величины")
            val document = checkNotNull(store.find(id)).aiEditorSource()
            assertEquals(2, document?.documentPage)
            assertEquals("Номер заказа и контрольные величины", document?.excerpt)
        }
    }

    @Test fun claimAuditChecksLiteralEvidenceAndNumericalChanges() {
        val source = AiCenterSource("1", "Инструкция", "", "Текст", "Выдерживать плитку при 25 °C после обжига.")
        val text = """{
            "claims":[
              {"text":"Температура составляет 25 °C","evidence":[{"source":1,"quote":"Выдерживать плитку при 25 °C"}]},
              {"text":"Температура составляет 52 °C","evidence":[{"source":1,"quote":"Выдерживать плитку при 25 °C"}]},
              {"text":"Плитка портится","evidence":[{"source":1,"quote":"Плитка портится во время обжига"}]}
            ],"inferences":["Нужен термометр"],"gaps":["Неизвестно время"]}
        """
        val result = auditResearchClaims(text, listOf(source))
        assertEquals(1, result.citedClaims)
        assertEquals(2, result.unverifiedClaims)
        assertEquals(setOf(1), usedResearchCitations(result.markdown, 1))
        assertTrue(result.markdown.substringAfter("Требуют сверки").contains("52 °C"))
        assertTrue(result.markdown.contains("Нужен термометр"))
        assertEquals(1, auditResearchClaims("Непроверяемое утверждение [1]", listOf(source)).unverifiedClaims)
    }

    @Test fun researchFindsSavedPdfPageAndRevokesOutdatedExcerpts() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val pdf = JSONObject().put("id", "pdf-a").put("sha256", "a".repeat(64)).put("mimeType", "application/pdf")
            val id = store.saveSharedContent("Приложение к отчёту", JSONArray().put(pdf))
            val table = listOf(listOf("Код", "Значение"), listOf("101", "15,50"), listOf("102", "24,00"))
            store.saveResearchPdfPage(id, pdf, 7, "Эксклюзивный метод фильтрации", table)
            store.saveResearchPdfPage(id, pdf, 8, "Другой лист")
            LibraryStore(app).use { reopened ->
                val material = checkNotNull(reopened.find(id))
                assertEquals(table, material.savedPdfPage(pdf, 7)?.grid)
                assertNull(material.savedPdfPage(pdf, 8)?.grid)
                assertNull(material.savedPdfPage(JSONObject(pdf.toString()).put("sha256", "f".repeat(64)), 7))
            }
            val source = store.selectResearchSources("фильтрация", setOf(id)).single()
            assertEquals(7, source.documentPage)
            assertEquals("pdf-a", source.attachmentId)
            assertEquals(7, resolveAiCenterReferenceTarget(source.reference(), listOf(checkNotNull(store.find(id))))?.documentPage)
            store.saveResearchPdfPage(id, pdf, 7, "Раздел исправлен")
            assertNull(store.find(id)?.savedPdfPage(pdf, 7)?.grid)
            assertNull(resolveAiCenterReferenceTarget(source.reference(), listOf(checkNotNull(store.find(id)))))
        }
    }

    @Test fun directQuotesRequireExactWordsFromTheNumberedExcerpt() {
        val source = AiCenterSource("1", "Инструкция", "", "Текст", "Покройте\nглазурью и обожгите.")
        val answer = verifiedResearchAnswer(
            "«Покройте глазурью» ([1]). \"Выдуманное действие\" [1]. “Изменённый текст” [1].", listOf(source))
        assertTrue(answer.contains("«Покройте глазурью» ([1])"))
        assertTrue(answer.contains("\"Выдуманное действие\" (дословность не подтверждена)"))
        assertTrue(answer.contains("“Изменённый текст” (дословность не подтверждена)"))
        assertEquals(setOf(1), usedResearchCitations(answer, 1))
    }

    @Test fun videoFrameSamplingUsesBoundedDistinctPositionsWithoutOverflow() {
        assertEquals(emptyList<Long>(), aiVideoFramePositions(0))
        assertEquals(listOf(0L), aiVideoFramePositions(1))
        assertEquals(listOf(1000L, 3000L, 4999L), aiVideoFramePositions(6000))
        assertTrue(aiVideoFramePositions(Long.MAX_VALUE).all { it in 0 until Long.MAX_VALUE })
    }

    @Test fun scopedResearchFindsAnExcerptLateInTheTextWithoutUsingPersonalAnnotations() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val first = store.saveSharedContent("Дневник работ\n" + "Подготовка мастера. ".repeat(700) + " Керамика для ремонта.", JSONArray())
            val second = store.saveSharedContent("Керамика подходит для ремонта ванной", JSONArray())
            val outOfScope = store.saveSharedContent("Керамика для ремонта и керамический ремонт", JSONArray())
            val privateMatch = store.saveSharedContent("Путешествие на север", JSONArray())
            store.edit(privateMatch) { it.put("note", "керамика ремонт") }
            val sources = store.selectResearchSources("Сравни керамика ремонт", setOf(first, second, privateMatch))
            assertEquals(setOf(first, second), sources.map { it.id }.toSet())
            assertFalse(sources.any { it.id == outOfScope || it.id == privateMatch })
            val late = sources.single { it.id == first }
            assertTrue(late.excerpt.contains("Керамика для ремонта"))
            assertTrue(checkNotNull(late.excerptStart) > 10_000)
            val ref = late.reference()
            assertEquals(first, resolveAiCenterReference(ref, listOf(checkNotNull(store.find(first)))))
            store.edit(first) { it.put("recoveryReadingText", "Текст изменился") }
            assertNull(resolveAiCenterReference(ref, listOf(checkNotNull(store.find(first)))))
            assertTrue(store.selectResearchSources("керамика", emptySet()).isEmpty())
        }
    }

    @Test fun librarianLearnsManualChangesWithinTheCurrentProfileOnly() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val first = "11111111-aaaa-4111-8111-111111111111"
        val second = "22222222-bbbb-4222-8222-222222222222"
        val content = "Бинокулярная коллимация зеркального телескопа на оптической скамье"
        val topic = "Домашняя обсерватория"
        val topics = setOf(topic, "Ремонт")
        val sections = mapOf(topic to listOf("Оптика"))
        lateinit var example: String
        lateinit var target: String
        LibraryStore(app, projectId = first).use { store ->
            example = store.saveSharedContent(content, JSONArray())
            target = store.saveSharedContent("$content по звезде", JSONArray())
            val accepted = store.saveSharedContent("Другой искусственный пример", JSONArray())
            assertTrue(store.applyLibrarianTopic(accepted, topic))
            assertNull(store.find(accepted)?.json?.optJSONObject("recoveryLibrarianExample"))
            store.updateMaterialMetadata(example, null, MaterialOrganizationEdit(topic, "Оптика"))
        }
        LibraryStore(app, projectId = first).use { store ->
            val current = checkNotNull(store.find(target))
            store.refresh()
            val examples = librarianExamples(store.entries.value, topics)
            val suggestion = current.librarianAssessment(topics, sections, examples).proposal
            assertEquals(topic, suggestion?.topic)
            assertEquals("Оптика", suggestion?.section)
            assertTrue(suggestion?.evidence?.contains("вручную") == true)
            assertEquals("Без темы", store.find(target)?.topic)
            val competing = store.saveSharedContent(content, JSONArray())
            store.updateMaterialMetadata(competing, null, MaterialOrganizationEdit("Ремонт", null))
            val conflicting = librarianExamples(store.entries.value, topics)
            assertNull(current.librarianAssessment(topics, sections, conflicting).proposal)
            store.setMaterialTopic(example, null)
            assertTrue(librarianExamples(store.entries.value, topics).none { it.id == example })
        }
        LibraryStore(app, projectId = second).use { store ->
            assertTrue(librarianExamples(store.entries.value, topics).isEmpty())
        }
    }

    @Test fun batchTopicUndoRestoresOnlyUnchangedRecords() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(app).use { store ->
            val keep = store.saveSharedContent("Материал один", JSONArray())
            val restore = store.saveSharedContent("Материал два", JSONArray())
            val stale = store.saveSharedContent("Материал три", JSONArray())
            val proposals = listOf(keep, restore, stale).map { id ->
                LibrarianBatchProposal(id, "Керамика", checkNotNull(store.find(id)).json.toString())
            }
            store.setMaterialTopic(stale, "Без темы")
            val receipt = store.applyLibrarianBatch(proposals)
            assertEquals(setOf(keep, restore), receipt.appliedPayloads.keys)
            assertEquals("Керамика", store.find(restore)?.topic)
            store.setMaterialTopic(keep, "Ручная тема")
            assertEquals(1, store.undoLibrarianBatch(receipt))
            assertEquals("Ручная тема", store.find(keep)?.topic)
            assertEquals("Без темы", store.find(restore)?.topic)
            assertFalse(checkNotNull(store.find(restore)).json.optBoolean("recoveryTopicEdited"))
            assertEquals(0, store.undoLibrarianBatch(receipt))
        }
    }

    @Test fun personalAnnotationNeverFillsMissingOrExplicitlyDeletedArticleText() {
        val post = LibraryEntry(JSONObject().put("id", "private").put("title", "Доклад")
            .put("note", "Личная пометка").put("sourceUrl", "https://example.org/private"))
        assertTrue(aiCenterMaterialText(post).isEmpty())
        post.json.put("recoveryReadingText", "").put("originalText", "Удалённое описание")
        assertTrue(aiCenterMaterialText(post).isEmpty())
        val source = aiCenterSource(post, "Текст", aiCenterMaterialText(post))
        assertThrows(IllegalArgumentException::class.java) {
            aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Summary, listOf(source), "")
        }
    }

    @Test fun hiddenTranslationParameterDoesNotTravelWithASummary() {
        val source = AiCenterSource("id", "Статья", "", "Текст", "Материал")
        fun request(task: AiCenterTask): String =
            aiCenterTextPayload(RecoveryAiConfig(), task, listOf(source), "Черновик").toString()
        assertTrue(request(AiCenterTask.Translation).contains("Черновик"))
        assertFalse(request(AiCenterTask.Summary).contains("Черновик"))
    }

    @Test fun aMatchingUrlAloneDoesNotProveTheCitedTextStillExists() {
        val post = LibraryEntry(JSONObject().put("id", "original").put("title", "Статья")
            .put("originalText", "Содержание").put("sourceUrl", "https://example.org/story"))
        val ref = aiCenterSource(post, "Текст", aiCenterMaterialText(post)).reference()
        assertEquals(post.id, resolveAiCenterReference(ref, listOf(post)))
        post.json.put("recoveryReadingText", "Другой материал")
        assertNull(resolveAiCenterReference(ref, listOf(post)))
    }

    @Test fun videoResultRetainsOnlySupportedTimestampMarkers() {
        val source = AiCenterSource("id", "Видео", "", "Транскрипция", "[0:03] Вступление")
        val verified = verifiedVideoAnswer("[0:03] Вступление\n[1:45] Заключение", source)
        assertTrue("[0:03]" in verified)
        assertFalse("[1:45]" in verified)
        assertTrue("не найдены" in verified)
    }

    @Test fun multiSourcePayloadUsesNumberedExcerptsWithoutInternalIdsAndPersonalNotes() {
        val post = LibraryEntry(JSONObject().put("id", "private-one").put("title", "Доклад")
            .put("note", "Личная пометка").put("originalText", "Первый аргумент")
            .put("sourceUrl", "https://www.youtube.com/watch?v=12345678901"))
        val first = aiCenterSource(post, "Текст", aiCenterMaterialText(post))
        val second = AiCenterSource("private-two", "Статья", "", "Текст", "Другой аргумент")
        assertEquals(post.url, first.url)
        val payload = aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Compare, listOf(first, second), "О сроках")
        val user = JSONObject(payload.getJSONArray("messages").getJSONObject(1).text("content"))
        assertEquals("О сроках", user.text("parameter"))
        val excerpts = user.getJSONArray("materials").objects()
        assertEquals(listOf(1, 2), excerpts.map { it.getInt("number") })
        assertEquals(listOf("Первый аргумент", "Другой аргумент"), excerpts.map { it.text("excerpt") })
        assertFalse(payload.toString().contains("private-one"))
        assertFalse(payload.toString().contains("Личная пометка"))
        assertFalse(payload.toString().contains("youtube"))
        assertThrows(IllegalArgumentException::class.java) {
            aiCenterTextPayload(RecoveryAiConfig(), AiCenterTask.Compare, listOf(first), "")
        }
    }

    @Test fun savesAndUpdatesSeparateResultAndRestoresItsReferencesFromZip() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val archive = ByteArrayOutputStream()
        var resultId = ""
        var originalId = ""
        LibraryStore(app).use { store ->
            originalId = store.saveSharedContent("Материал о керамике", JSONArray())
            val original = store.find(originalId)!!
            val source = aiCenterSource(original, "Текст", aiCenterMaterialText(original))
            val result = AiCenterResult(AiCenterTask.Summary, "Краткий конспект", listOf(source), "Модель")
            resultId = store.saveAiCenterResult(result, result.text)
            assertEquals(resultId, store.saveAiCenterResult(result, "Исправленный конспект", resultId))
            val derived = store.find(resultId)!!
            assertEquals("Исправленный конспект", derived.readerBody)
            assertTrue(derived.authoredNote)
            assertTrue(derived.json.optBoolean(NoteMarkdownKey))
            assertEquals(listOf(originalId), derived.noteMaterialIds)
            assertTrue(derived.attachments.isEmpty())
            assertEquals(listOf(result.text), derived.aiNoteVersions().map { it.text.body })
            assertEquals(original.readerBody, store.find(originalId)!!.readerBody)
            assertEquals(originalId, resolveAiCenterReference(derived.aiCenterReferences().single(), listOf(original)))
            store.exportArchive(archive)
        }
        app.deleteDatabase("recovery-library.db")
        LibraryStore(app).use { store ->
            store.importArchive(archive.toByteArray().inputStream())
            val derived = store.find(resultId)!!
            assertEquals("Исправленный конспект", derived.readerBody)
            assertEquals(listOf(originalId), derived.noteMaterialIds)
            assertEquals(originalId, resolveAiCenterReference(derived.aiCenterReferences().single(), store.entries.value))
            assertEquals(listOf("Краткий конспект"), derived.aiNoteVersions().map { it.text.body })
            store.clearAiNoteVersions(resultId)
            assertTrue(checkNotNull(store.find(resultId)).aiNoteVersions().isEmpty())
            assertEquals("Исправленный конспект", store.find(resultId)?.readerBody)
        }
    }
}
