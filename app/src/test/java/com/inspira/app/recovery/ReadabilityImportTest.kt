package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReadabilityImportTest {
    private val url = "https://example.org/notes/archives/article"
    private val html = """
        <title>Полевой дневник экспедиции</title>
        <meta name="description" content="Краткий анонс экспедиции">
        <header>Меню журнала и архив выпусков</header>
        <dialog open><p>Подпишитесь, чтобы получать новые письма</p></dialog>
        <h2 id="route">Маршрут экспедиции</h2>
        <p>В начале маршрута исследователи проверили уровень воды и осмотрели переправу. Эти данные опубликованы в <a href="../report">отчёте</a> полевой группы.</p>
        <p>Каждое утро группа сверяла показания приборов, фотографировала берег и отмечала на карте места, где изменилось течение реки.</p>
        <figure><img src="../images/river.jpg"><figcaption>Переправа через реку</figcaption></figure>
        <div class="advertisement"><p>Партнёрская реклама и предложение купить подписку.</p></div>
        <ul><li>Замеры повторили в трёх точках.</li><li>Снимки приложили к дневнику.</li></ul>
        <p>В итоговом протоколе участники подтвердили, что уровень воды снижался три дня подряд. Результат описывает условия именно на этом участке.</p>
        <footer><p>Все права защищены. Архив и каталог.</p></footer>
    """.trimIndent()

    @Test fun fallbackPreservesArticleStructureAndIndexesTheRecoveredText() = runBlocking {
        val page = extractPage(html, url)
        val blocks = page.blocks.objects()
        assertEquals("Полевой дневник экспедиции", page.title)
        assertEquals(blocks.map { it.readerBlockText() }.toString(), "Маршрут экспедиции", blocks.first().readerBlockText())
        assertEquals("route", blocks.first().text("anchor"))
        assertEquals(listOf("HEADING", "PARAGRAPH", "PARAGRAPH", "IMAGE", "LIST_ITEM", "LIST_ITEM", "PARAGRAPH"),
            blocks.map { it.text("kind") })
        assertEquals("https://example.org/notes/report", blocks[1].getJSONArray("runs").objects()
            .single { it.text("href").isNotBlank() }.text("href"))
        assertEquals("https://example.org/notes/images/river.jpg", blocks[3].text("imageOriginUrl"))
        assertEquals("Переправа через реку", blocks[3].text("caption"))
        assertFalse(Regex("Подпишитесь|Партнёрская|Меню журнала|Все права").containsMatchIn(page.readable))

        LibraryStore(ApplicationProvider.getApplicationContext<Context>()).use { store ->
            val id = store.saveUrl(url)
            store.edit(id) { it.put("note", "Моя заметка о маршруте")
                .put("webPublication", JSONObject().put("description", "Старое превью")) }
            applyImportedPage(store, requireNotNull(store.find(id)), html.toByteArray(), "text/html; charset=UTF-8", url) { address, role ->
                assertEquals(blocks[3].text("imageOriginUrl"), address)
                val file = store.mediaRoot.resolve("2".repeat(64)).apply { writeBytes(byteArrayOf(1)) }
                JSONObject().put("id", "river").put("sha256", file.name).put("role", role)
                    .put("mimeType", "image/jpeg").put("originUrl", address)
            }
            val saved = requireNotNull(store.find(id))
            assertEquals("READY", saved.state)
            assertEquals("Статья", saved.format)
            assertEquals("Моя заметка о маршруте", saved.note)
            assertEquals("river", saved.readerBlocks.single { it.text("kind") == "IMAGE" }.text("attachmentId"))
            assertTrue(id in store.search("переправу"))
        }
    }

    @Test fun nativeStructuredAndSocialRoutesRetainPriority() {
        val structured = """<script type="application/ld+json">{"@type":"Article","url":"$url","articleBody":"Статья из проверенных метаданных."}</script>"""
        assertEquals("Статья из проверенных метаданных.", extractPage(structured + html, url).readable)
        assertTrue(extractPage("<article><p>Лаконичная редакционная заметка.</p></article>" + html, url)
            .readable.startsWith("Лаконичная редакционная заметка."))
        assertTrue(extractPage(html, url, "https://pin.it/example").readable.isBlank())
        assertTrue(extractPage(html, url, "https://t.me/example/1").readable.isBlank())
        assertTrue(extractPage(html, url, "https://youtu.be/example").readable.isBlank())
        assertTrue(extractPage("<meta name=description content='Требуется вход'><dialog><p>${"Войдите для доступа. ".repeat(30)}</p></dialog>", url)
            .readable.isBlank())
    }

    @Test fun currentPublicCapturesKeepTheirArticleBodyAndMedia() {
        val folder = System.getenv("INSTA_ARTICLE_COMPARISON")
        assumeTrue("Public HTML captures are optional", folder != null)
        val cases = listOf(
            Triple("ixbt-user", "https://www.ixbt.com/live/flashlight/acebeam-vypustila-titanovyy-fonar-k1-s-tremya-istochnikami-sveta-i-neobychnym-golubym-luchom.html", "Acebeam"),
            Triple("azimut", "https://www.autopanorama.ru/test-drives/video-lada-azimut-a-stoit-li-brat-ceny-motory-korobki.html", "Lada Azimut"),
            Triple("lifehacker", "https://lifehacker.ru/glavnye-gollivudskie-blokbastery-vysmeyali-v-novoj-komedii-kosmicheskie-yajca-2-trejler/", "Космические яйца"),
            Triple("esteo", "https://5koleso.ru/tests/polnyj-privod-klassicheskij-avtomat-i-klirens-21-sm-test-krossovera-esteo-mx/", "Esteo"),
            Triple("practicum", "https://practicum.yandex.ru/blog/prompty-dlya-deepseek/", "DeepSeek"),
        )
        for ((name, link, marker) in cases) {
            val article = extractPageBytes(File(requireNotNull(folder), "$name.html").readBytes(), "text/html; charset=UTF-8", link)
            val blocks = article.blocks.objects()
            assertTrue(name, article.readable.length > 150 && (article.title + article.readable).contains(marker, ignoreCase = true))
            assertTrue(name, article.cover != null || blocks.any { it.text("kind") in setOf("IMAGE", "VIDEO", "EMBED") })
            println("$name chars=${article.readable.length} kinds=${blocks.groupingBy { it.text("kind") }.eachCount()} cover=${article.cover != null}")
        }
    }
}
