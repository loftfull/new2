package com.inspira.app.recovery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w320dp-h569dp-xhdpi")
class RecoveryDesign042Test {
    @get:Rule val compose = createComposeRule()

    @Test fun mutedTextHasEnoughContrastOnRecoverySurfaces() {
        fun ratio(foreground: Color, background: Color): Float {
            val luminance = listOf(foreground.luminance(), background.luminance()).sorted()
            return (luminance.last() + .05f) / (luminance.first() + .05f)
        }
        listOf(HubPalette.Background, HubPalette.Surface, HubPalette.Soft, HubPalette.AccentSoft).forEach { surface ->
            assertTrue(ratio(HubPalette.Muted, surface) >= 4.5f)
        }
    }

    @Test fun navigationUsesEqualCenteredSlotsAtPhoneWidth() {
        compose.setContent { RecoveryTheme { RecoveryBottomBar("Библиотека") {} } }
        val bar = compose.onNodeWithTag("bottom-navigation-surface").getUnclippedBoundsInRoot()
        val actions = listOf("Библиотека", "Коллекции", "Добавить", "Заметки", "AI").map {
            compose.onNodeWithContentDescription(it).getUnclippedBoundsInRoot()
        }
        assertEquals((bar.left + bar.right).value / 2, (actions[2].left + actions[2].right).value / 2, .5f)
        assertTrue(actions.all { it.top == actions[0].top && it.bottom == actions[0].bottom })
        val widths = actions.map { (it.right - it.left).value }
        assertTrue(widths.max() - widths.min() <= 1f)
        compose.onRoot().captureRoboImage("recovery-navigation-centered.png")
    }

    @Test fun narrowNavigationKeepsFourLabelsAndAddActionAt130And200Percent() {
        var selected: String? = null
        val fontScale = mutableStateOf(1.3f)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale.value)) {
                RecoveryTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        RecoveryBottomBar("Библиотека") { selected = it }
                    }
                }
            }
        }
        for (scale in listOf(1.3f, 2f)) {
            compose.runOnIdle { fontScale.value = scale }
            listOf("Библиотека", "Коллекции", "Добавить", "Заметки", "AI").forEach { title ->
                val action = compose.onNodeWithContentDescription(title)
                val bounds = action.getUnclippedBoundsInRoot()
                assertTrue("$title touch width", bounds.right - bounds.left >= 48.dp)
                assertTrue("$title touch height", bounds.bottom - bounds.top >= 48.dp)
                action.assertHasClickAction()
                if (title == "Добавить") return@forEach
                val caption = title
                compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
                        val results = mutableListOf<TextLayoutResult>()
                        get(results)
                        val layout = results.single()
                        assertEquals(caption, 1, layout.lineCount)
                        val lastLine = layout.lineCount - 1
                        assertTrue(title, !layout.isLineEllipsized(lastLine))
                        assertEquals(caption, caption.length, layout.getLineEnd(lastLine, visibleEnd = true))
                    }
            }
        }
        compose.onNodeWithText("Коллекции").performClick()
        compose.runOnIdle { assertEquals("Коллекции", selected) }
    }

    @Test fun unavailableReelOffersRecoveryAndDisablesRetryDuringImport() {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext())
        val state = mutableStateOf("FAILED")
        val url = "https://www.instagram.com/reel/TestOffline/"
        var retried: String? = null
        var opened: String? = null
        compose.setContent {
            val entry = LibraryEntry(JSONObject().put("id", "offline-reel").put("sourceUrl", url).put("state", state.value))
            RecoveryTheme {
                ReelsViewer(listOf(entry), store, onClose = {}, onDetails = {},
                    onRetry = { retried = it; state.value = "QUEUED" }, onOpenSource = { opened = it })
            }
        }
        compose.onNodeWithText("Видео не загружено").assertIsDisplayed()
        compose.onNodeWithText("Открыть источник").assertIsEnabled().performClick()
        compose.onNodeWithText("Повторить").assertIsEnabled().performClick()
        compose.onNodeWithText("Видео в очереди на загрузку").assertIsDisplayed()
        compose.onNodeWithText("Повторить").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals("offline-reel", retried)
            assertEquals(url, opened)
        }
    }
}
