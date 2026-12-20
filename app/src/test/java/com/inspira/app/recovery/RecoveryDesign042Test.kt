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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

    @Test fun narrowNavigationKeepsEveryLabelReadableAt200Percent() {
        var selected: RecoveryDestination? = null
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                RecoveryTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        RecoveryBottomBar(RecoveryDestination.Library) { selected = it }
                    }
                }
            }
        }
        // Four items carry a visible label; the primary button is an icon
        // and announces itself through its description.
        RecoveryDestination.entries.filter { it != RecoveryDestination.Add }.forEach { destination ->
            val title = destination.label
            compose.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
                    val results = mutableListOf<TextLayoutResult>()
                    get(results)
                    val layout = results.single()
                    assertTrue(title, layout.lineCount in 1..2)
                    val lastLine = layout.lineCount - 1
                    assertTrue(title, !layout.isLineEllipsized(lastLine))
                    assertEquals(title, title.length, layout.getLineEnd(lastLine, visibleEnd = true))
                }
        }
        compose.onNodeWithContentDescription(RecoveryDestination.Add.label, useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNodeWithText(RecoveryDestination.Collections.label).performClick()
        compose.runOnIdle { assertEquals(RecoveryDestination.Collections, selected) }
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
