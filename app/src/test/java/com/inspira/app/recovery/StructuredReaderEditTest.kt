package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StructuredReaderEditTest {
    private lateinit var context: Context
    private lateinit var store: LibraryStore

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
    }

    @After fun close() { store.close() }

    @Test fun smallCorrectionsKeepStructureAndMediaAndIndexOnlyTheManualText() {
        val blocks = listOf(
            block("HEADING", run("Подробности")).put("anchor", "details").put("level", 2),
            block("PARAGRAPH", run("Здесь необхдимо "), run("сравнить", bold = true), run(" и открыть "),
                run("исходный докмент", href = "https://example.org/source"), run(".")),
            JSONObject().put("kind", "IMAGE").put("attachmentId", "photo").put("caption", "Иллюстрация"),
            block("LIST_ITEM", run("Вычисление "), run("sum(&lt;)", code = true)).put("marker", "2."),
            block("CODE", run("if (a < b) {\n\n    println(\"&lt;\")\n}", code = true)),
            JSONObject().put("kind", "LINK").put("linkUrl", "https://example.org/read").put("label", "Читать ещё"),
            block("QUOTE", run("Цытата", italic = true)),
        )
        val id = save(blocks)
        val before = store.find(id)!!
        val raw = before.web.toString()
        val revision = before.editableReaderText.replace("необхдимо", "необходимо")
            .replace("докмент", "документ").replace("Цытата", "Цитата")
        store.setReaderBody(id, revision)

        val edited = store.find(id)!!
        assertEquals(revision, edited.editableReaderText)
        assertEquals(blocks.map { it.text("kind") }, edited.readerBlocks.map { it.text("kind") })
        assertEquals("details", edited.readerBlocks[0].text("anchor"))
        val prose = edited.readerBlocks[1].getJSONArray("runs").objects()
        assertTrue(prose.any { it.text("text").contains("сравнить") && it.optBoolean("bold") })
        assertEquals("исходный документ", prose.filter { it.text("href") == "https://example.org/source" }
            .joinToString("") { displayText(it.text("text")) })
        assertEquals("Иллюстрация", edited.readerBlocks[2].text("caption"))
        assertEquals("2.", edited.readerBlocks[3].text("marker"))
        assertEquals(blocks[4].toString(), edited.readerBlocks[4].toString())
        assertTrue(edited.readerBlocks[6].getJSONArray("runs").objects().all { it.optBoolean("italic") })
        assertTrue(id in store.search("необходимо"))
        assertTrue(store.search("необхдимо").isEmpty())
        assertEquals(raw, edited.web.toString())
        assertEquals(edited.readerBlocks.map { it.text("kind") }, postProofreadSource(edited).blocks.map { it.text("kind") })
        assertTrue(aiCenterMaterialText(edited).contains("`sum(&lt;)`"))
        assertTrue(aiCenterMaterialText(edited).contains("```\nif (a < b) {\n\n    println(\"&lt;\")\n}\n```"))
    }

    @Test fun insertedAndAmbiguousTextCannotBorrowAnUnrelatedLink() {
        val file = JSONObject().put("kind", "IMAGE").put("attachmentId", "image")
        val id = save(listOf(
            block("HEADING", run("Начало")),
            block("PARAGRAPH", run("Повтор", href = "https://example.org/one")),
            file,
            block("PARAGRAPH", run("Повтор", href = "https://example.org/two")),
            block("PARAGRAPH", run("Окончание")),
        ))
        store.setReaderBody(id, "Начало\n\nПовтор\n\nМоя вставка\n\nПовтор\n\nПовтор\n\nОкончание")
        val updated = store.find(id)!!.readerBlocks
        assertEquals(1, updated.count { it.text("kind") == "IMAGE" })
        assertEquals(3, updated.count { it.readerBlockText() == "Повтор" })
        assertFalse(updated.any { block -> block.optJSONArray("runs")?.objects().orEmpty().any { it.text("href").isNotBlank() } })
    }

    @Test fun repeatedLinkLabelsAreAmbiguousButAnUnchangedLiteralUrlKeepsItsAddress() {
        val url = "https://example.org/stable"
        val id = save(listOf(block("PARAGRAPH", run("Опечатка тут. "),
            run("Подробнее", href = "https://example.org/one"), run(" или "),
            run("Подробнее", href = "https://example.org/two"), run(" и "), run(url, href = url), run("."))))
        val revision = "Исправлено тут. Подробнее или подробности и $url."
        store.setReaderBody(id, revision)
        val firstEdit = store.find(id)!!.readerBlocks.single().getJSONArray("runs").objects()
        assertEquals(listOf(url), firstEdit.map { it.text("href") }.filter(String::isNotBlank))
        store.setReaderBody(id, revision.replace("stable", "stabler"))
        val changedUrl = store.find(id)!!.readerBlocks.single().getJSONArray("runs").objects()
        assertTrue(changedUrl.none { it.text("href").isNotBlank() })
    }

    @Test fun encodedSourcesAndLiteralManualTextDecodeOnceAcrossArchiveAndReset() {
        val blocks = listOf(
            block("PARAGRAPH", run("Оригинал &amp;lt; и &amp; знак")),
            JSONObject().put("kind", "IMAGE").put("attachmentId", "photo").put("caption", "Подпись"),
            JSONObject().put("kind", "LINK").put("linkUrl", "https://example.org/read"),
        )
        val id = save(blocks)
        assertEquals("Оригинал &lt; и & знак", store.find(id)!!.editableReaderText)
        store.edit(id) { it.put("recoveryReadingText", "Старый текст &lt; и &amp;") }
        assertEquals("Старый текст < и &", store.find(id)!!.editableReaderText)

        val literal = "Мой текст &lt; и &amp; < >"
        store.setReaderBody(id, literal)
        val archive = ByteArrayOutputStream().also(store::exportArchive).toByteArray()
        store.close()
        context.deleteDatabase("recovery-library.db")
        store = LibraryStore(context)
        store.importArchive(archive.inputStream())
        assertEquals(literal, store.find(id)!!.editableReaderText)
        assertEquals(literal, displayText(store.find(id)!!.readerBlocks.first().readerBlockText()))

        store.setReaderBody(id, "")
        val afterDeletion = store.find(id)!!.readerBlocks.single()
        assertEquals("IMAGE", afterDeletion.text("kind"))
        assertTrue(afterDeletion.text("caption").isEmpty())
        assertTrue(store.search("текст").isEmpty())

        store.setReaderBody(id, null)
        assertEquals("Оригинал &lt; и & знак", store.find(id)!!.editableReaderText)
        assertEquals(blocks.map { it.toString() }, store.find(id)!!.readerBlocks.map { it.toString() })
    }

    private fun save(blocks: List<JSONObject>): String = store.saveUrl("https://example.org/structure").also { id ->
        store.edit(id) {
            it.put("title", "Заголовок статьи").put("webPublication", JSONObject()
                .put("readableText", blocks.joinToString("\n\n") { block -> block.readerBlockText() })
                .put("readerBlocks", JSONArray(blocks)))
        }
    }

    private fun block(kind: String, vararg runs: JSONObject) =
        JSONObject().put("kind", kind).put("runs", JSONArray(runs.toList()))

    private fun run(text: String, bold: Boolean = false, italic: Boolean = false, code: Boolean = false,
        href: String = "") = JSONObject().put("text", text).put("bold", bold).put("italic", italic)
        .put("code", code).put("href", href)
}
