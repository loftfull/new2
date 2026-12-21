package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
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

    @androidx.compose.runtime.Composable
    private fun appearanceFixture() {
        val preferences = CatalogSourcePreferences(context)
        var mode by rememberSaveable { mutableStateOf(preferences.mode) }
        var shape by rememberSaveable { mutableStateOf(preferences.shape) }
        var settings by rememberSaveable { mutableStateOf(false) }
        val sources = defaultCatalogPins.map { CatalogSource(it, 1) } +
            listOf(CatalogSource("web:news.example", 1), CatalogSource("Файлы", 1))
        RecoveryTheme {
            SourceDock(sources, "Instagram", mode, shape, defaultCatalogPins, {}, {}, { settings = true })
            if (settings) CatalogSourceAppearanceSheet(mode, shape, { settings = false }, onShape = {
                shape = it
                preferences.shape = it
            }, onSelect = {
                mode = it
                preferences.mode = it
            })
        }
    }

    private fun openAppearance() {
        compose.onNodeWithTag("catalog-source-more").performClick()
        compose.onNodeWithTag("source-manage-open").performClick()
        compose.onNodeWithTag("source-appearance").performClick()
    }

    @Test fun sourceSettingsPersistAllThreeModesAndOverflowStaysOutsideRail() {
        val restore = StateRestorationTester(compose)
        restore.setContent { appearanceFixture() }
        val rail = compose.onNodeWithTag("catalog-source-rail")
        val more = compose.onNodeWithTag("catalog-source-more")
        val rightSlot = more.getUnclippedBoundsInRoot()
        rail.performScrollToNode(hasTestTag("catalog-source-VK"))
        assertEquals(rightSlot, more.getUnclippedBoundsInRoot())
        openAppearance()
        compose.onNodeWithTag("source-mode-ICONS_AND_NAMES").performClick()
        assertEquals(SourceDisplayMode.ICONS_AND_NAMES, CatalogSourcePreferences(context).mode)
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        val instagramLabel = compose.onNode(hasText("Instagram") and hasAnyAncestor(hasTestTag("catalog-source-rail")),
            useUnmergedTree = true)
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        instagramLabel.assertIsDisplayed()
        compose.onNodeWithTag("orbit-source-badge-Instagram", useUnmergedTree = true).assertExists()
        restore.emulateSavedInstanceStateRestore()
        instagramLabel.assertExists()
        compose.onNodeWithTag("source-expansion-panel").assertDoesNotExist()
        openAppearance()
        compose.onNodeWithTag("source-mode-NAMES").performClick()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        instagramLabel.assertIsDisplayed()
        compose.onNodeWithTag("orbit-source-badge-Instagram", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(SourceDisplayMode.NAMES, CatalogSourcePreferences(context).mode)
        compose.onRoot().captureRoboImage("recovery-source-names-mode.png")
    }

    @Test fun allPinnedBadgesShareTheirDiameterAndShapeSurvivesRestore() {
        val restore = StateRestorationTester(compose)
        restore.setContent { appearanceFixture() }
        val rail = compose.onNodeWithTag("catalog-source-rail")
        val source = compose.onNodeWithTag("catalog-source-Instagram")
        fun assertCommonBadgeShape(prefix: String) {
            for (key in defaultCatalogPins) {
                rail.performScrollToNode(hasTestTag("catalog-source-$key"))
                compose.onNodeWithTag("catalog-source-$key").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                val face = compose.onNodeWithTag("$prefix-$key", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertEquals(face.right - face.left, face.bottom - face.top)
                assertTrue(face.right - face.left in 36.dp..40.dp)
            }
        }
        assertCommonBadgeShape("source-round")
        openAppearance()
        compose.onNodeWithTag("source-shape-ROUNDED_SQUARE").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        restore.emulateSavedInstanceStateRestore()
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        source.assertIsSelected()
        compose.onNodeWithTag("source-round-Instagram", useUnmergedTree = true).assertDoesNotExist()
        assertCommonBadgeShape("source-square")
        assertEquals(SourceIconShape.ROUNDED_SQUARE, CatalogSourcePreferences(context).shape)
    }

    @Test fun appearanceOverridesStayInsideTheirProfileAndKeepTheExistingDefaultFallback() {
        val home = CatalogSourcePreferences(context)
        val work = CatalogSourcePreferences(context, "33333333-3333-4333-8333-333333333333")
        val research = CatalogSourcePreferences(context, "44444444-4444-4444-8444-444444444444")
        home.mode = SourceDisplayMode.ICONS
        home.shape = SourceIconShape.ROUND
        work.mode = SourceDisplayMode.NAMES
        work.shape = SourceIconShape.SQUIRCLE
        assertEquals(SourceDisplayMode.ICONS, home.mode)
        assertEquals(SourceIconShape.ROUND, home.shape)
        assertEquals(home.mode, research.mode)
        assertEquals(home.shape, research.shape)
        assertEquals(SourceDisplayMode.NAMES,
            CatalogSourcePreferences(context, "33333333-3333-4333-8333-333333333333").mode)
        assertEquals(SourceIconShape.SQUIRCLE,
            CatalogSourcePreferences(context, "33333333-3333-4333-8333-333333333333").shape)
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
