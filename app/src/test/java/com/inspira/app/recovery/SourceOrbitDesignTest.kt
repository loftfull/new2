package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h800dp-xhdpi")
class SourceOrbitDesignTest {
    @get:Rule val compose = createComposeRule()

    private val primary = listOf("Instagram", "YouTube", "Pinterest", "X", "VK")
    private val ordinary = listOf("Telegram", "Reddit", "GitHub", "VC", "Дзен", "web:offline.example", "Файлы")
    private val counts = (primary + ordinary).mapIndexed { index, key -> CatalogSource(key, index + 1) }
    private var selected by mutableStateOf<String?>(null)
    private var pinned by mutableStateOf(defaultCatalogPins)

    private fun fixture(
        sources: List<CatalogSource> = counts,
        scale: Float = 1f,
        projectId: String? = null,
    ) {
        RuntimeEnvironment.setFontScale(scale)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = projectId?.let { CatalogSourcePreferences(context, it) }
        pinned = prefs?.pinned ?: defaultCatalogPins
        compose.setContent {
            RecoveryTheme {
                Column(Modifier.fillMaxSize().background(HubPalette.Background).padding(horizontal = 8.dp)) {
                    Text("Knowledge Hub", Modifier.heightIn(min = 56.dp).padding(start = 8.dp, top = 12.dp),
                        style = HubType.PageTitle, color = HubPalette.Ink)
                    SourceDock(sources, selected, SourceDisplayMode.ICONS, SourceIconShape.ROUND, pinned,
                        onPinned = { pinned = it; prefs?.pinned = it },
                        onSource = { selected = it.takeUnless { it == selected } }, onAppearance = {})
                }
            }
        }
    }

    private fun item(tag: String) = compose.onNodeWithTag(tag)
    private val more get() = item("catalog-source-more")
    private val rail get() = item("catalog-source-rail")
    private val panel get() = item("source-expansion-panel")
    private fun slot(key: String) = item("catalog-source-$key")

    private fun managementAction(tag: String): SemanticsNodeInteraction {
        item("source-management-list").performScrollToNode(hasTestTag(tag))
        return item(tag).assertIsDisplayed()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("source-orbit-$name.png",
            RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 1.0, applyDeviceCrop = false)))
    }

    @Test fun allFiveBrandsSwitchExclusivelyAndKeepTheirHitTargets() {
        fixture()
        item("catalog-source-Все").assertDoesNotExist()
        capture("01-inactive")
        val brandColors = listOf(0xFFFF0069, 0xFFFF0000, 0xFFBD081C, 0xFF000000, 0xFF0077FF)
        var former: String? = null
        for ((index, key) in primary.withIndex()) {
            rail.performScrollToNode(hasTestTag("catalog-source-$key"))
            val button = slot(key).assertIsDisplayed().assertIsNotSelected()
                .assertContentDescriptionEquals(key).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "В профиле: ${materialCount(index + 1)}"))
            val before = button.getUnclippedBoundsInRoot()
            val badge = compose.onNodeWithTag("orbit-source-badge-$key", useUnmergedTree = true)
            fun badgeBackground(): Int {
                val image = badge.captureToImage().asAndroidBitmap()
                return image.getPixel(image.width / 2, image.height / 8)
            }
            assertEquals(android.graphics.Color.WHITE, badgeBackground())
            button.performClick().assertIsSelected()
            assertEquals("$key brand background", brandColors[index].toInt(), badgeBackground())
            former?.let { slot(it).assertIsNotSelected() }
            assertEquals(before, button.getUnclippedBoundsInRoot())
            assertEquals(key, selected)
            capture("0${index + 2}-active-${key.lowercase(java.util.Locale.ROOT)}")
            former = key
        }
        slot("VK").performClick().assertIsNotSelected()
        org.junit.Assert.assertNull(selected)
        assertEquals(primary, pinned)
    }

    @Test fun expansionDoesNotDuplicatePinsAndKeepsTheAdditionalSelectionVisible() {
        fixture()
        val moreBounds = more.getUnclippedBoundsInRoot()
        more.assertContentDescriptionEquals("Дополнительные источники").performClick()
        panel.assertIsDisplayed()
        more.assertContentDescriptionEquals("Свернуть источники")
        primary.forEach { item("source-expansion-$it").assertDoesNotExist() }
        item("source-expansion-search").assertDoesNotExist()
        capture("07-expansion")
        item("source-expansion-Telegram").assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performClick()
        panel.assertDoesNotExist()
        val active = slot("Telegram").assertIsDisplayed().assertIsSelected()
        assertEquals(moreBounds, more.getUnclippedBoundsInRoot())
        assertEquals(primary, pinned)
        capture("08-active-additional")
        more.performClick()
        item("source-expansion-Telegram").assertIsSelected()
        more.performClick()
        active.assertIsDisplayed().assertIsSelected().performClick()
        active.assertDoesNotExist()
        org.junit.Assert.assertNull(selected)
    }

    @Test fun managementReplacesOnlyAfterConfirmationAndKeepsSavedOrderPerProfile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = "11111111-1111-4111-8111-111111111111"
        val otherProfile = "22222222-2222-4222-8222-222222222222"
        fixture(projectId = profile)
        slot("Instagram").performClick().assertIsSelected()
        more.performClick()
        item("source-manage-open").performClick()
        item("source-management").assertIsDisplayed()
        capture("09-management")
        managementAction("source-pin-Telegram").performClick()
        item("source-replacement-options").assertExists()
        assertEquals(primary, pinned)
        item("source-replace-cancel").performClick()
        assertEquals(primary, pinned)
        managementAction("source-pin-Telegram").performClick()
        item("source-replacement-options").performScrollToNode(hasTestTag("source-replace-VK"))
        item("source-replace-VK").performClick()
        val replaced = listOf("Instagram", "YouTube", "Pinterest", "X", "Telegram")
        assertEquals(replaced, pinned)
        managementAction("source-move-up-Telegram").performClick()
        capture("10-reordered-pins")
        val reordered = listOf("Instagram", "YouTube", "Pinterest", "Telegram", "X")
        assertEquals(reordered, CatalogSourcePreferences(context, profile).pinned)
        assertEquals(defaultCatalogPins, CatalogSourcePreferences(context, otherProfile).pinned)
        assertEquals("Instagram", selected)
        managementAction("source-unpin-Telegram").performClick()
        assertEquals(reordered - "Telegram", pinned)
        managementAction("source-pin-VK").performClick()
        assertEquals(reordered - "Telegram" + "VK", pinned)
        item("source-pins-reset").performClick()
        assertEquals(defaultCatalogPins, CatalogSourcePreferences(context, profile).pinned)
        item("source-manage-done").performClick()
        more.performClick()
        slot("Instagram").assertIsSelected()
    }

    @Test fun manyAdditionalSourcesCanBeSearchedWithoutClippingThePanel() {
        val extra = List(50) { index -> CatalogSource("web:source-${index.toString().padStart(2, '0')}.example", index + 1) }
        fixture(sources = counts + extra)
        more.performClick()
        val grid = item("source-expansion-grid")
        val box = grid.getUnclippedBoundsInRoot()
        assertTrue(box.bottom - box.top <= 230.dp)
        capture("11-many-additional")
        val last = "source-expansion-web:source-49.example"
        grid.performScrollToNode(hasTestTag(last))
        item(last).assertIsDisplayed()
        item("source-expansion-search").performTextInput("source-49")
        item("source-expansion-Telegram").assertDoesNotExist()
        item(last).assertIsDisplayed().performClick()
        panel.assertDoesNotExist()
        slot("web:source-49.example").assertIsDisplayed().assertIsSelected()
    }

    @Test fun emptyExpansionAndPinnedZeroSourceStayAccessible() {
        fixture(sources = emptyList())
        val zero = slot("Instagram").assertIsDisplayed().assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "В профиле: 0 материалов"))
        capture("12-pinned-zero")
        more.performClick()
        compose.onNodeWithText("Других источников пока нет").assertIsDisplayed()
        item("source-expansion-search").assertDoesNotExist()
        capture("13-empty-expansion")
        more.performClick()
        zero.performClick().assertIsSelected()
        zero.performClick().assertIsNotSelected()
    }

    @Test fun unknownSiteHasAnOfflineFallbackWithoutNetworkCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = context.cacheDir.resolve("source-icons")
        val originalFiles = cache.list().orEmpty().toSet()
        fixture()
        more.performClick()
        item("source-expansion-web:offline.example").assertContentDescriptionEquals("offline.example").performClick()
        slot("web:offline.example").assertIsDisplayed().assertIsSelected()
        assertEquals(originalFiles, cache.list().orEmpty().toSet())
        capture("14-offline-unknown-site")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun dockFits320Dp() = verifyWidth(320)

    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun dockFits360Dp() = verifyWidth(360)

    @Test fun dockFits390Dp() = verifyWidth(390)

    @Test @Config(qualifiers = "w412dp-h830dp-xhdpi")
    fun dockFits412Dp() = verifyWidth(412)

    private fun verifyWidth(width: Int) {
        fixture()
        val surface = item("catalog-source-surface").getUnclippedBoundsInRoot()
        val moreBounds = more.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        assertTrue("Source panel stays compact", surface.bottom - surface.top in 48.dp..56.dp)
        assertTrue("Overflow is pinned to the right", surface.right - moreBounds.right in 0.dp..12.dp)
        assertTrue("No empty All slot", slot("Instagram").getUnclippedBoundsInRoot().left - surface.left in 0.dp..12.dp)
        capture("15-width-$width")
        for (key in primary) {
            rail.performScrollToNode(hasTestTag("catalog-source-$key"))
            slot(key).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            assertEquals(moreBounds, more.getUnclippedBoundsInRoot())
        }
        more.performClick()
        val expansion = panel.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(expansion.left >= surface.left && expansion.right <= surface.right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun systemFontAtTwoHundredPercentKeepsExpansionInteractive() {
        fixture(scale = 2f)
        more.assertIsDisplayed().performClick()
        item("source-manage-open").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        item("source-expansion-Telegram").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        capture("16-font-200")
        item("source-expansion-Telegram").performClick()
        slot("Telegram").assertIsDisplayed().assertIsSelected()
    }

    @Test fun catalogOutsideTapAndAndroidBackCloseExpansionWhileReaderRetainsSourceAndFilters() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        CatalogSourcePreferences(context).pinned = defaultCatalogPins
        val store = LibraryStore.get(context)
        fun add(id: String, url: String, topic: String, note: String) {
            store.upsert(LibraryEntry(JSONObject().put("id", id).put("sourceUrl", url).put("title", id)
                .put("state", "READY").put("topic", topic).put("recoveryTopicEdited", true)
                .put("originalText", "Сохранённый материал").put("note", note)
                .put("tags", JSONArray(listOf("Проверка")))))
        }
        add("orbit-ig", "https://instagram.com/p/OrbitReference/", "Опыт", "Заметка")
        add("orbit-tg", "https://t.me/sourceorbit/10", "Опыт", "Заметка")
        add("orbit-other-topic", "https://t.me/sourceorbit/11", "Другая тема", "Заметка")
        add("orbit-no-note", "https://t.me/sourceorbit/12", "Опыт", "")
        compose.setContent { RecoveryApp() }
        val topic = item("topic-tile-Опыт")
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("topic-tile-Опыт").fetchSemanticsNodes().isNotEmpty() }
        topic.performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Фильтры").performClick()
        item("filter-tab-Notes").performClick()
        item("filter-note-С заметкой").performClick()
        item("apply-material-filters").performClick()
        more.performClick()
        item("source-expansion-Telegram").performClick()
        val telegram = slot("Telegram").assertIsDisplayed().assertIsSelected()
        val count = compose.onNodeWithTag("catalog-count", useUnmergedTree = true).assertTextEquals("1 материал")
        capture("17-material-filters")
        more.performClick()
        panel.assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        panel.assertDoesNotExist()
        telegram.assertIsSelected()
        more.performClick()
        val header = item("library-brand").assertIsDisplayed()
        header.performTouchInput { click(center) }
        panel.assertDoesNotExist()
        telegram.assertIsSelected()
        item("material-orbit-tg").performClick()
        compose.onNodeWithContentDescription("Назад").performClick()
        telegram.assertIsDisplayed().assertIsSelected()
        count.assertTextEquals("1 материал")
        capture("18-reader-return")
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        slot("Instagram").performClick().assertIsSelected()
        item("material-orbit-ig").assertIsDisplayed()
        count.assertTextEquals("1 материал")
        slot("Instagram").performClick().assertIsNotSelected()
        count.assertTextEquals("2 материала")
        assertEquals(setOf("orbit-ig", "orbit-tg", "orbit-other-topic", "orbit-no-note"),
            store.entries.value.map(LibraryEntry::id).toSet())
    }
}
