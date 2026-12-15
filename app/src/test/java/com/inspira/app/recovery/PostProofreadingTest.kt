package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PostProofreadingTest {
    private val proofreader = OcrProofreader(emptySet(), emptySet())
    private val link = "https://example.org/help?q=proofreading&language=ru"

    @Test fun localCorrectionKeepsRunsHeadingsMediaCodeAndDestination() {
        val heading = block("HEADING", run("Инструкция")).put("anchor", "intro")
        val paragraph = block(
            "PARAGRAPH",
            run("Проверьте "),
            run("teh   spelling").put("bold", true).put("italic", true),
            run(" и "),
            run("зделать").put("href", link),
            run(" teh_value").put("code", true),
        )
        val image = block("IMAGE").put("attachmentId", "local-image")
        val code = block("CODE", run("val phrase = \"teh\""))
        val entry = LibraryEntry(JSONObject().put("title", "Другой заголовок").put("webPublication", JSONObject()
            .put("readerBlocks", JSONArray(listOf(heading, paragraph, image, code)))))
        val source = postProofreadSource(entry)
        val changes = proofreadPostLocally(source, proofreader, ProofreadingOptions())
        val revised = source.apply(changes)
        val runs = revised[1].getJSONArray("runs")
        assertEquals(listOf("HEADING", "PARAGRAPH", "IMAGE", "CODE"), revised.map { it.text("kind") })
        assertEquals("intro", revised[0].text("anchor"))
        assertEquals("the spelling", runs.getJSONObject(1).text("text"))
        assertTrue(runs.getJSONObject(1).getBoolean("bold"))
        assertTrue(runs.getJSONObject(1).getBoolean("italic"))
        assertEquals(link, runs.getJSONObject(3).text("href"))
        assertEquals("сделать", runs.getJSONObject(3).text("text"))
        assertEquals(" teh_value", runs.getJSONObject(4).text("text"))
        assertEquals("local-image", revised[2].text("attachmentId"))
        assertEquals(code.toString(), revised[3].toString())
        assertEquals("teh   spelling", entry.readerBlocks[1].getJSONArray("runs").getJSONObject(1).text("text"))
    }

    @Test fun manualCaptionPreservesRepeatedLinksAndCodeBetweenParagraphs() {
        val fence = 96.toChar().toString().repeat(3)
        val body = "Исправить teh: $link и $link.\n\n${fence}kotlin\nval teh = 1\n$fence\n\nПосле кода teh."
        val entry = LibraryEntry(JSONObject().put("title", "Заметка").put("recoveryReadingText", body))
        val source = postProofreadSource(entry)
        val revised = source.apply(proofreadPostLocally(source, proofreader, ProofreadingOptions()))
        assertEquals(listOf("PARAGRAPH", "CODE", "PARAGRAPH"), revised.map { it.text("kind") })
        assertEquals(listOf(link, link), revised.first().getJSONArray("runs").objects().map { it.text("href") }.filter(String::isNotBlank))
        assertEquals("${fence}kotlin\nval teh = 1\n$fence", revised[1].readerBlockText())
        assertEquals("После кода the.", revised[2].readerBlockText())
    }

    @Test fun localParametersAreIndependent() {
        val input = "я думаю что тут teh   spelling"
        assertEquals("Я думаю что тут the   spelling", proofreader.revise(input, ProofreadingOptions(punctuation = false, spacing = false)))
        assertEquals("я думаю, что тут teh   spelling.", proofreader.revise(input, ProofreadingOptions(grammar = false, spacing = false)))
        assertEquals("я думаю что тут teh spelling", proofreader.revise(input, ProofreadingOptions(grammar = false, punctuation = false)))
    }

    @Test fun remoteCannotReplaceProtectedDataOrOmitRuns() {
        val input = listOf(ProofreadRun(0, 0, "teh #tag @author", true, true), ProofreadRun(0, 1, link, false, true))
        val options = ProofreadingOptions()
        assertEquals(mapOf("0:0" to "the #tag @author"), parseAiProofreadPostReply(
            JSONObject().put("0:0", "the #tag @author").put("0:1", link).toString(), input, options))
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiProofreadPostReply(JSONObject().put("0:0", "changed").put("0:1", link).toString(), input, options)
        }
        assertThrows(RecoveryAiServiceException::class.java) {
            parseAiProofreadPostReply(JSONObject().put("0:0", "the #tag @author").toString(), input, options)
        }
        val payload = aiProofreadPostPayload(RecoveryAiConfig(RecoveryAiProvider.OpenAi),
            ProofreadingOptions(punctuation = false), input)
        assertTrue(payload.has("max_completion_tokens"))
        assertFalse(payload.getJSONArray("messages").getJSONObject(0).text("content").contains("расставляйте"))
        assertFalse(payload.getJSONArray("messages").getJSONObject(0).text("content").contains("#tag"))
    }

    @Test fun storedCorrectionSurvivesSourceMetadataRefreshAndZipButIsInvalidatedByNewText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("recovery-library.db")
        val originalText = "Тут надо зделать тест"
        val archive = ByteArrayOutputStream()
        LibraryStore(context).use { store ->
            val id = store.saveUrl("https://example.org/revision")
            store.edit(id) { it.put("webPublication", JSONObject().put("readableText", originalText)) }
            val original = store.find(id)!!
            val source = postProofreadSource(original)
            val changes = proofreadPostLocally(source, proofreader, ProofreadingOptions())
            store.savePostProofreading(id, source, changes, "Локальная правка")
            assertEquals(originalText, store.find(id)!!.readerBody)
            store.selectPostProofreading(id, false)
            val updated = store.find(id)!!
            assertFalse(updated.postProofreading(postProofreadSource(updated))!!.optBoolean("active"))
            store.exportArchive(archive)
            store.setReaderBody(id, "Новая версия текста")
            val replaced = store.find(id)!!
            assertNull(replaced.postProofreading(postProofreadSource(replaced)))
            assertThrows(IllegalStateException::class.java) { store.savePostProofreading(id, source, changes, "Локальная правка") }
        }
        context.deleteDatabase("recovery-library.db")
        LibraryStore(context).use { store ->
            val existingStub = store.saveUrl("https://example.org/revision")
            store.importArchive(archive.toByteArray().inputStream())
            val restored = store.find(existingStub)!!
            assertEquals(originalText, restored.readerBody)
            assertNotNull(restored.postProofreading(postProofreadSource(restored)))
        }
    }

    private fun block(kind: String, vararg parts: JSONObject) =
        JSONObject().put("kind", kind).put("runs", JSONArray(parts.toList()))

    private fun run(text: String) = JSONObject().put("text", text)
}
