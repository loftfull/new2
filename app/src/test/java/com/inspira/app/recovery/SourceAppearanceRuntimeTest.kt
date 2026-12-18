package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-xhdpi")
class SourceAppearanceRuntimeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var context: Context
    private lateinit var store: LibraryStore
    @Before fun prepare() {
        context = ApplicationProvider.getApplicationContext()
        CatalogSourcePreferences(context).mode = SourceDisplayMode.ICONS
        CatalogSourcePreferences(context).shape = SourceIconShape.ROUND
        store = LibraryStore(context)
    }
    @After fun close() { CatalogSourcePreferences(context).mode = SourceDisplayMode.ICONS; store.close() }

    @Test fun sourceSettingsPersistAllThreeModesAndRemainLastAfterSitesAndFiles() {
        val restore = StateRestorationTester(compose)
        val sources = listOf(CatalogSource("Все", 3), CatalogSource("Instagram", 2), CatalogSource("web:news.example", 1))
        restore.setContent { CatalogSourceRail(sources, "Instagram") {} }
        val rail = compose.onNodeWithTag("catalog-source-rail")
        rail.performScrollToNode(hasTestTag("catalog-source-settings"))
        val sites = compose.onNodeWithTag("catalog-source-Internet").fetchSemanticsNode().boundsInRoot.left
        val files = compose.onNodeWithTag("catalog-source-Файлы").fetchSemanticsNode().boundsInRoot.left
        val settings = compose.onNodeWithTag("catalog-source-settings").fetchSemanticsNode().boundsInRoot.left
        assertTrue(sites < files && files < settings)
        compose.onNodeWithTag("catalog-source-settings").performClick()
        compose.onNodeWithTag("source-mode-ICONS_AND_NAMES").performClick()
        assertEquals(SourceDisplayMode.ICONS_AND_NAMES, CatalogSourcePreferences(context).mode)
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        compose.onNodeWithText("Instagram").assertIsDisplayed()
        compose.onNodeWithTag("source-icon-Instagram", useUnmergedTree = true).assertExists()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Instagram").assertExists()
        rail.performScrollToNode(hasTestTag("catalog-source-settings"))
        compose.onNodeWithTag("catalog-source-settings").performClick()
        compose.onNodeWithTag("source-mode-NAMES").performClick()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        compose.onNodeWithText("Instagram").assertIsDisplayed()
        compose.onNodeWithTag("source-icon-Instagram", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(SourceDisplayMode.NAMES, CatalogSourcePreferences(context).mode)
        compose.onRoot().captureRoboImage("recovery-source-names-mode.png")
    }

    @Test fun roundBadgesShareTheirDiameterAndShapeSurvivesRestore() {
        val restore = StateRestorationTester(compose)
        val sources = listOf("Instagram", "YouTube", "Pinterest", "X", "Telegram", "web:news.example").map { CatalogSource(it, 1) }
        restore.setContent { CatalogSourceRail(sources, "Instagram") {} }
        val brands = sources.map(CatalogSource::key) + "Файлы"
        brands.forEach { key ->
            val rail = compose.onNodeWithTag("catalog-source-rail")
            rail.performScrollToNode(hasTestTag("catalog-source-$key"))
            compose.onNodeWithTag("catalog-source-$key").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
            compose.onNodeWithTag("source-round-$key", useUnmergedTree = true)
                .assertWidthIsEqualTo(28.dp).assertHeightIsEqualTo(28.dp)
        }
        val settings = compose.onNodeWithTag("catalog-source-settings")
        compose.onNodeWithTag("catalog-source-rail").performScrollToNode(hasTestTag("catalog-source-settings"))
        settings.performClick()
        compose.onNodeWithTag("source-shape-ROUNDED_SQUARE").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("catalog-source-rail").performScrollToNode(hasTestTag("catalog-source-Instagram"))
        compose.onNodeWithTag("source-round-Instagram", useUnmergedTree = true).assertDoesNotExist()
        brands.forEach { key ->
            compose.onNodeWithTag("catalog-source-rail").performScrollToNode(hasTestTag("catalog-source-$key"))
            compose.onNodeWithTag("source-square-$key", useUnmergedTree = true)
                .assertWidthIsEqualTo(28.dp).assertHeightIsEqualTo(28.dp)
        }
        assertEquals(SourceIconShape.ROUNDED_SQUARE, CatalogSourcePreferences(context).shape)
        compose.onNodeWithTag("catalog-source-rail").performScrollToNode(hasTestTag("catalog-source-settings"))
        settings.performClick()
        compose.onNodeWithTag("source-shape-SQUIRCLE").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        restore.emulateSavedInstanceStateRestore()
        brands.forEach { key ->
            compose.onNodeWithTag("catalog-source-rail").performScrollToNode(hasTestTag("catalog-source-$key"))
            compose.onNodeWithTag("source-squircle-$key", useUnmergedTree = true)
                .assertWidthIsEqualTo(28.dp).assertHeightIsEqualTo(28.dp)
        }
        assertEquals(SourceIconShape.SQUIRCLE, CatalogSourcePreferences(context).shape)
    }

    @Test fun narrowTextOnlyRowsUseTheWholeWidthAndShowTwoLineSourceExcerpt() {
        val entry = LibraryEntry(JSONObject().put("id", "narrow-card").put("sourceUrl", "https://article.example/story")
            .put("title", "Полезная статья").put("state", "READY").put("webPublication", JSONObject()
                .put("description", "Первое полезное предложение. Второе предложение раскрывает детали. Третье завершает описание.")))
        val scale = mutableStateOf(1f)
        compose.setContent { CompositionLocalProvider(LocalDensity provides Density(2f, scale.value)) {
            Box(Modifier.width(280.dp)) { MaterialTile(entry, store, 1) {} }
        } }
        for (value in listOf(1f, 2f)) {
            compose.runOnIdle { scale.value = value }
            // Text-only records must not waste half the card on an empty media rectangle.
            compose.onNodeWithTag("material-preview-${entry.id}", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("title-${entry.id}", useUnmergedTree = true).assertIsDisplayed()
            val excerpt = compose.onNodeWithTag("material-excerpt-${entry.id}", useUnmergedTree = true)
            excerpt.assertExists()
            var layout: androidx.compose.ui.text.TextLayoutResult? = null
            excerpt.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { action ->
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>(); action(results); layout = results.single()
            }
            assertTrue(layout!!.lineCount <= 2)
            compose.onNodeWithTag("material-source-name-${entry.id}", useUnmergedTree = true).assertTextEquals("article.example")
            compose.onRoot().captureRoboImage("recovery-floating-row-${if (value == 1f) "normal" else "large"}.png")
        }
        assertEquals(108.dp, catalogRowCoverWidth(328.dp))
    }
}
