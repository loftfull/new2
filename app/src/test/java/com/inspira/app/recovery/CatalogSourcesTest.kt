package com.inspira.app.recovery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogSourcesTest {
    @get:Rule val compose = createComposeRule()

    private fun material(url: String, fragment: Boolean = false) = LibraryEntry(JSONObject().put("sourceUrl", url)
        .apply { if (fragment) put("recoveryPartKind", "Фото") })

    @Test fun actualSourcesAreRankedByPostCountAndTiesHaveStableOrder() {
        val posts = listOf(
            material("https://www.B.example/article"),
            material("https://b.example/other"),
            material("https://www.a.example/article"),
            material("https://t.me/channel/1"),
            material("https://telegram.me/channel/2"),
            material("https://www.telegram.org/channel/3"),
            material("https://www.x.example/fragment", fragment = true),
            material("https://b.example/fragment", fragment = true),
        )

        assertEquals(listOf(
            CatalogSource(ALL_CATALOG_SOURCES, 6), CatalogSource("Telegram", 3), CatalogSource("web:b.example", 2),
            CatalogSource("web:a.example", 1), CatalogSource("Internet", 3), CatalogSource("Файлы", 0),
        ), catalogSources(posts))
        val equalCounts = posts + material("https://a.example/other")
        assertEquals(listOf("Все", "Telegram", "web:a.example", "web:b.example", "Internet", "Файлы"),
            catalogSources(equalCounts).map { it.key })
    }

    @Test fun platformAliasesGroupWithoutMatchingImpostorsAndOldWebFilterStillWorks() {
        assertEquals("Instagram", catalogSourceKey("https://M.INSTAGRAM.COM/p/Example/"))
        assertEquals("YouTube", catalogSourceKey("https://youtu.be/Example"))
        assertEquals("Pinterest", catalogSourceKey("https://pin.it/example"))
        assertEquals("Pinterest", catalogSourceKey("https://www.pinterest.ru/pin/123/"))
        assertEquals("VC.ru", catalogSourceLabel(catalogSourceKey("https://www.vc.ru/story")))
        assertEquals("Файлы", catalogSourceKey(""))
        assertEquals("web:example.org", catalogSourceKey("https://www.example.org./a"))
        val impostor = material("https://instagram.com.example.org/p/Example/")
        assertFalse(matchesCatalogSource(impostor, "Instagram"))
        assertTrue(matchesCatalogSource(impostor, "web:instagram.com.example.org"))
        assertTrue(matchesCatalogSource(impostor, "Internet"))
        assertTrue(matchesCatalogSource(material("https://pin.it/test"), "Internet"))
        assertFalse(matchesCatalogSource(material("https://t.me/channel/1"), "Internet"))
    }

    @Test fun aggregateSitesAndFilesStayLastRegardlessOfTheirCounts() {
        val posts = List(8) { material("") } + material("https://article.example/a") + material("https://instagram.com/p/Example/")
        assertEquals(listOf("Internet", "Файлы"), catalogSources(posts).takeLast(2).map { it.key })
        assertEquals(8, catalogSources(posts).last().count)
        assertEquals(listOf(CatalogSource("Все", 0), CatalogSource("Internet", 0), CatalogSource("Файлы", 0)), catalogSources(emptyList()))
        assertEquals(listOf("Все", "web:removed.example", "Internet", "Файлы"),
            orderedCatalogSources(catalogSources(emptyList()) + CatalogSource("web:removed.example", 0)).map { it.key })
    }

    @Test fun orbitCatalogGroupsAliasesHidesEmptySourcesAndKeepsThePinnedOrder() {
        val originals = listOf(
            material("https://m.youtube.com/watch?v=example"),
            material("https://youtu.be/example"),
            material("https://mobile.twitter.com/example/status/1"),
            material("https://x.com/example/status/2"),
            material("https://www.pinterest.co.uk/pin/123"),
            material("https://pin.it/example"),
            material("https://old.reddit.com/r/fixtures"),
            material("https://github.com/fixtures/example"),
            material("https://x.com/attachment", fragment = true),
        )
        val additional = orbitCatalogSources(originals)
        assertEquals(2, additional.single { it.key == "YouTube" }.count)
        assertEquals(2, additional.single { it.key == "X" }.count)
        assertEquals(2, additional.single { it.key == "Pinterest" }.count)
        assertEquals(1, additional.single { it.key == "Reddit" }.count)
        assertEquals(1, additional.single { it.key == "GitHub" }.count)
        assertTrue(matchesCatalogSource(originals[7], "web:github.com"))
        assertFalse(matchesCatalogSource(material("https://github.com.example/p"), "web:github.com"))
        assertTrue(additional.none { it.key == "Файлы" || it.key == ALL_CATALOG_SOURCES || it.count == 0 })
        assertEquals(defaultCatalogPins, orbitDockSources(additional, defaultCatalogPins, null).map(CatalogSource::key))
        assertEquals(0, orbitDockSources(additional, defaultCatalogPins, null).first().count)
        assertEquals(defaultCatalogPins + "Reddit",
            orbitDockSources(additional, defaultCatalogPins, "Reddit").map(CatalogSource::key))
        assertEquals(defaultCatalogPins, orbitDockSources(additional.reversed(), defaultCatalogPins, "YouTube")
            .map(CatalogSource::key))
        assertEquals("https://mobile.twitter.com/example/status/1", originals[2].url)
    }

    @Test fun sourceSelectionSwitchesExclusivelyAndSecondTapClearsOnlySource() {
        val site = material("https://a.example/story")
        val instagram = material("https://instagram.com/p/Post/")
        val files = material("")
        val entries = listOf(site, instagram, files)
        var selection = emptyList<String>()
        selection = toggleCatalogSource(selection, "Internet")
        assertEquals(listOf("Internet"), selection)
        assertEquals(listOf(site), entries.filter { matchesSelectedCatalogSources(it, selection) })
        selection = toggleCatalogSource(selection, "Instagram")
        assertEquals(listOf("Instagram"), selection)
        assertEquals(listOf(instagram), entries.filter { matchesSelectedCatalogSources(it, selection) })
        selection = toggleCatalogSource(selection, "Instagram")
        assertEquals(emptyList<String>(), selection)
        assertEquals(entries, entries.filter { matchesSelectedCatalogSources(it, selection) })
    }

    @Test fun newDomainAppearsInExpansionAndMovesToRailUntilDeselected() {
        var posts by mutableStateOf(listOf(material("https://a.example/a"), material("https://a.example/b")))
        var active by mutableStateOf<String?>(null)
        compose.setContent {
            RecoveryTheme {
                SourceDock(orbitCatalogSources(posts), active, SourceDisplayMode.ICONS, SourceIconShape.ROUND,
                    listOf("Instagram"), {}, { active = it.takeUnless { it == active } }, {})
            }
        }
        val more = compose.onNodeWithTag("catalog-source-more")
        more.performClick()
        compose.onNodeWithTag("source-expansion-web:b.example").assertDoesNotExist()
        compose.runOnIdle { posts = posts + material("https://b.example/a") }
        compose.onNodeWithTag("source-expansion-web:b.example").assertIsDisplayed().performClick()
        compose.onNodeWithTag("source-expansion-panel").assertDoesNotExist()
        val activeDomain = compose.onNodeWithTag("catalog-source-web:b.example")
        activeDomain.assertIsDisplayed().assertIsSelected()
        activeDomain.performClick().assertDoesNotExist()
        compose.runOnIdle { posts = posts.filterNot { it.catalogSourceKey() == "web:b.example" } }
        more.performClick()
        compose.onNodeWithTag("source-expansion-web:b.example").assertDoesNotExist()
        compose.onNodeWithTag("source-expansion-web:a.example").assertIsDisplayed()
    }

    @Test fun sourceMetadataSectionAppearsOnlyWithinItsSelectedSpecificTopic() {
        val entry = LibraryEntry(JSONObject().put("topic", "Дизайн"))
        applyTopicSection(entry.json, "Дизайн", "Гайды")
        assertEquals(listOf("Дизайн"), catalogMetadataContext(entry, null))
        assertEquals(listOf("Дизайн", "Гайды"), catalogMetadataContext(entry, "Дизайн"))
        assertEquals(listOf("Дизайн"), catalogMetadataContext(entry, "Финансы"))
        assertEquals(listOf("Дизайн"), catalogMetadataContext(entry, "Без темы"))
        entry.json.put("topic", "Без темы")
        assertTrue(catalogMetadataContext(entry, "Без темы").isEmpty())
    }

    @Test fun sourceMetadataNeverUsesHalfATopicOrLetsSectionBypassItsTopic() {
        val width = { text: String -> text.length * 10 }
        val source = "site"
        val parts = listOf("Topic", "Section")
        assertEquals("site", fitSourceMetadata(source, parts, 90, width))
        assertEquals("site | Topic", fitSourceMetadata(source, parts, 120, width))
        assertEquals("site | Topic | Section", fitSourceMetadata(source, parts, 220, width))
        assertEquals("site", fitSourceMetadata(source, parts, 5, width))
    }

}
