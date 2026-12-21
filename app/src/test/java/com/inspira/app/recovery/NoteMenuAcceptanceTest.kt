package com.inspira.app.recovery

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h800dp-xhdpi")
class NoteMenuAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editorMenuOpensAndDismisses() = checkMenu(393, 1f)
    @Test @Config(qualifiers = "w320dp-h720dp-xhdpi") fun editorMenuAt320DpAnd200Percent() = checkMenu(320, 2f)
    @Test @Config(qualifiers = "w360dp-h720dp-xhdpi") fun editorMenuAt360Dp() = checkMenu(360, 1f)
    @Test @Config(qualifiers = "w412dp-h800dp-xhdpi") fun editorMenuAt412Dp() = checkMenu(412, 1f)

    private fun checkMenu(width: Int, fontScale: Float) {
        val store = LibraryStore.get(ApplicationProvider.getApplicationContext<Context>())
        val id = store.saveSharedContent("Материал для проверки редактора", JSONArray(), saveInNotes = true)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { RecoveryApp() }
        }
        compose.waitUntil(15_000) { compose.onAllNodesWithContentDescription("Заметки").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Заметки").performClick()
        compose.onNodeWithTag("material-edit-$id", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Редактировать заметку").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("notes-body-field").fetchSemanticsNodes().isNotEmpty() }
        val actions = compose.onNodeWithContentDescription("Действия редактора")
        actions.performClick()
        val paste = compose.onNodeWithText("Вставить с форматированием")
        paste.assertIsDisplayed()
        compose.onAllNodes(isPopup()).onFirst().captureRoboImage("note-menu-$width-${(fontScale * 100).toInt()}.png")
        compose.onNodeWithText("Папка и категория").performScrollTo().performClick()
        paste.assertDoesNotExist()
        compose.onNodeWithTag("note-editor-screen").assertIsDisplayed()
    }
}
