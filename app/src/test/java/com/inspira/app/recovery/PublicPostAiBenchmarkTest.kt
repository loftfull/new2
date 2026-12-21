package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opt-in benchmark using captured public post pages and raw responses from an external model runner. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublicPostAiBenchmarkTest {
    private val instagram = listOf(3, 8, 9, 10, 12, 16, 19, 22, 23, 24, 25)
    private val telegram = listOf(62, 64, 66)
    private val work = System.getProperty("kh.ai.publicPostBenchmark")?.let(::File)
    private val expectedModels = setOf("qwen.gguf", "gemma.gguf")
    private fun workDirectory(): File {
        assumeTrue("Set kh.ai.publicPostBenchmark to an explicit public capture directory", work != null)
        return checkNotNull(work)
    }

    @Test fun exportRequestsFromPublicPostCaptures() = runBlocking {
        val root = workDirectory()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceDir = root.resolve("instagram")
        val urls = sourceDir.resolve("new-urls.txt").readLines()
        val posts = JSONArray()
        val requests = JSONArray()
        val results = JSONArray()
        val now = System.currentTimeMillis()
        val catalog = OpenRouterCatalog(parseOpenRouterFreeModels(JSONObject(root.resolve("openrouter.json").readText())), now)
        val cloud = RecoveryAiConfig(RecoveryAiProvider.OpenRouter, "openrouter/free")
        val local = RecoveryAiConfig(RecoveryAiProvider.Custom, "benchmark-model", "https://example.org/v1/chat/completions")
        LibraryStore(context).use { store ->
            val entries = mutableMapOf<String, LibraryEntry>()
            suspend fun load(key: String, url: String, page: File, embed: File? = null) {
                val id = store.saveUrl(url)
                store.edit(id) { it.put("note", "PRIVATE_BENCHMARK_SENTINEL") }
                val bytes = page.readBytes()
                val embedCapture = embed?.readText()
                applyImportedPage(store, requireNotNull(store.find(id)), bytes, "text/html", url,
                    getCaptionedEmbed = embedCapture?.let { captured -> { instagramEmbedMedia(captured, url, url) } },
                    download = { _, _ -> throw IOException("Media download skipped in a caption benchmark") })
                val entry = requireNotNull(store.find(id))
                val material = aiCenterMaterialText(entry)
                assertTrue("$key has no post text", material.isNotBlank())
                assertFalse(material.contains("PRIVATE_BENCHMARK_SENTINEL"))
                entries[key] = entry
                posts.put(JSONObject().put("id", key).put("url", canonicalUrl(url)).put("savedFormat", entry.format)
                    .put("title", entry.readerTitle).put("chars", material.length))
            }
            for (index in instagram) {
                val capture = sourceDir.resolve("new-public/%02d".format(index))
                load("ig$index", urls[index - 1], capture.resolve("page.html"), capture.resolve("captioned.html"))
            }
            for (index in telegram) {
                load("tg$index", "https://t.me/durov_russia/$index", root.resolve("telegram-$index.html"))
            }
            suspend fun record(id: String, task: AiCenterTask?, keys: List<String>, parameter: String = "") {
                val sources = keys.map { entries.getValue(it) }.map { aiCenterSource(it, "Сохранённый текст", aiCenterMaterialText(it)) }
                fun payload(config: RecoveryAiConfig): JSONObject = if (task != null) aiCenterTextPayload(config, task, sources, parameter)
                    else aiChatPayload(config, parameter, emptyList(), sources.single().let { RecoveryAiContext(it.title, it.url, it.excerpt) })
                val route = planAiModelRoute(cloud, "benchmark", true, catalog, now, payload(cloud))
                val attempts = JSONArray()
                val seen = mutableListOf<String>()
                val answer = executeAiModelRoute(route, { assertTrue(route.matchesCatalog(catalog, now)) }, ::payload) { config, body ->
                    seen += config.model
                    assertFalse(body.toString().contains("PRIVATE_BENCHMARK_SENTINEL"))
                    attempts.put(body)
                    if (seen.size == 1) throw RecoveryAiServiceException("Controlled HTTP 404", 404)
                    "Controlled reserve response"
                }
                assertEquals(listOf(route.primary.model, route.reserve?.model), seen)
                assertEquals(route.reserve?.model, answer.requestedModel)
                assertEquals(attempts.getJSONObject(0).getJSONArray("messages").toString(), attempts.getJSONObject(1).getJSONArray("messages").toString())
                requests.put(JSONObject().put("id", id).put("task", task?.name ?: "Chat").put("posts", JSONArray(keys))
                    .put("primary", route.primary.model).put("reserve", route.reserve?.model).put("context", route.minimumContext)
                    .put("body", payload(local)).put("openrouterBody", attempts.getJSONObject(0)))
                results.put(JSONObject().put("id", id).put("sources", JSONArray(sources.map { source ->
                    JSONObject().put("url", source.url).put("title", source.title).put("text", source.excerpt)
                })))
            }
            record("korean-recipe", AiCenterTask.Translation, listOf("ig3"), "Русский")
            record("gorilla", AiCenterTask.Summary, listOf("ig8"))
            record("photography", AiCenterTask.Summary, listOf("ig9"))
            record("everest", AiCenterTask.Note, listOf("ig10"))
            record("galaxies", AiCenterTask.Summary, listOf("ig12"))
            record("soup", AiCenterTask.Guide, listOf("ig16"))
            record("marketing", AiCenterTask.Apply, listOf("ig19"), "Предложи практические шаги для одного поста")
            record("missing-recipe", null, listOf("ig22"), "Сколько граммов чеснока и сколько минут варить? Ответь только по приложенному материалу.")
            record("aurora", AiCenterTask.Note, listOf("ig23"))
            record("tarantula", AiCenterTask.Translation, listOf("ig24"), "Русский")
            record("sound", AiCenterTask.Summary, listOf("ig25"))
            record("programming", AiCenterTask.Summary, listOf("tg62"))
            record("cocoon", AiCenterTask.Summary, listOf("tg64"))
            record("music", AiCenterTask.Translation, listOf("tg66"), "English")
            record("nasa-comparison", AiCenterTask.Compare, listOf("ig12", "ig23", "ig24", "ig25"),
                "Сопоставь инструмент, объект и числа. Где данных о расстоянии нет, укажи это явно.")
        }
        root.resolve("requests.json").writeText(requests.toString(2))
        root.resolve("sources.json").writeText(JSONObject().put("posts", posts).put("cases", results).toString(2))
        assertEquals(14, posts.length())
        assertEquals(15, requests.length())
    }

    @Test fun persistRealModelRepliesWithTheirPublicSources() {
        val root = workDirectory()
        val responseFile = root.resolve("responses.json")
        assumeTrue("Run the selected models first", responseFile.isFile)
        val replies = JSONArray(responseFile.readText()).objects()
        val cases = JSONObject(root.resolve("sources.json").readText()).getJSONArray("cases").objects().associateBy { it.getString("id") }
        val requests = JSONArray(root.resolve("requests.json").readText()).objects().associateBy { it.getString("id") }
        assertEquals(expectedModels, replies.map { it.getString("model") }.toSet())
        for (model in expectedModels) {
            val received = replies.filter { it.getString("model") == model }.map { it.getString("case") }
            assertEquals(requests.size, received.size)
            assertEquals(requests.keys, received.toSet())
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val evidence = JSONArray()
        var noteCount = 0
        LibraryStore(context).use { store ->
            for (reply in replies) {
                val id = reply.getString("case")
                val model = reply.getString("model")
                val row = JSONObject().put("case", id).put("model", model)
                evidence.put(row)
                val raw = reply.optJSONObject("result")
                if (raw == null) {
                    row.put("status", "TRANSPORT_ERROR")
                    continue
                }
                val content = try { parseAiChatReply(raw) } catch (_: RecoveryAiServiceException) {
                    row.put("status", "UNREADABLE_RESPONSE")
                    continue
                }
                val task = requests.getValue(id).getString("task")
                if (task == "Chat") {
                    row.put("status", "CHAT_PARSED")
                    continue
                }
                val sources = cases.getValue(id).getJSONArray("sources").objects().map { row ->
                    val url = row.getString("url")
                    val materialId = store.saveUrl(url)
                    store.edit(materialId) { it.put("title", row.getString("title")).put("originalText", row.getString("text")) }
                    aiCenterSource(requireNotNull(store.find(materialId)), "Сохранённый текст", row.getString("text"))
                }
                val result = AiCenterResult(AiCenterTask.valueOf(task), content, sources, model)
                val noteId = store.saveAiCenterResult(result, content)
                val note = requireNotNull(store.find(noteId))
                assertTrue(note.savedInNotes)
                assertTrue(note.json.optBoolean(NoteMarkdownKey))
                assertEquals(content, note.json.getString("originalText"))
                assertEquals(model, note.json.getString("recoveryAiEngine"))
                assertEquals(sources.map { it.url }, note.aiCenterReferences().map { it.getString("url") })
                assertEquals(sources.map { it.id }, note.aiCenterReferences().map { ref ->
                    resolveAiCenterReference(ref, sources.map { requireNotNull(store.find(it.id)) })
                })
                row.put("status", "NOTE_SAVED").put("sourceCount", sources.size)
                noteCount++
            }
        }
        assertTrue("No real responses were saved", noteCount > 0)
        root.resolve("note-validation.json").writeText(evidence.toString(2))
    }
}
