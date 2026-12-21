package com.inspira.app.recovery

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ru-rRU-w360dp-h720dp-xhdpi")
class ImportQueueNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun activeJobsOpenTheQueueAndHistoryCanReturnToTheLibrary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore.get(context)
        val otherStore = LibraryStore.get(context, "00000000-0000-4000-8000-000000000089")
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }

        val otherJob = otherStore.putFileJob(fileDraft("Документ другого профиля"))
        compose.onNodeWithTag("active-import-queue").assertDoesNotExist()
        val job = store.putFileJob(fileDraft("Снимок для текущей библиотеки"))
        try {
            compose.onNodeWithTag("active-import-queue").assertTextContains("Загрузки · 1").performClick()
            compose.onNodeWithTag("import-queue").assertIsDisplayed()
            compose.onNodeWithTag("file-import-${job.id}").assertIsDisplayed()
            compose.onNodeWithTag("file-import-${otherJob.id}").assertDoesNotExist()

            store.stopFileJob(job.id)
            compose.onNodeWithText("Активных загрузок нет").assertIsDisplayed()
            pressBack()
            compose.onNodeWithText("История загрузок").assertIsDisplayed()
            compose.onNodeWithTag("open-import-queue").assertTextContains("Очередь")
            pressBack()
            compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
            compose.onNodeWithTag("active-import-queue").assertDoesNotExist()
        } finally {
            store.stopFileJob(job.id)
            otherStore.stopFileJob(otherJob.id)
        }
    }

    @Test fun quickEditReportsSuccessWithoutBlockingTheLibrary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LibraryStore.get(context)
        val id = "operation-confirmation"
        store.upsert(LibraryEntry(JSONObject().put("id", id).put("title", "Черновик материала")
            .put("state", "READY").put("savedAt", System.currentTimeMillis())))
        compose.setContent { RecoveryApp() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("material-edit-$id").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag("material-edit-$id").performClick()
        compose.onNodeWithText("Изменить название, тему или раздел").performClick()
        compose.onNodeWithTag("quick-material-title").performTextReplacement("Готовый материал")
        compose.onNodeWithTag("material-topic-save").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Материал обновлён").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithTag("unified-catalog").assertIsDisplayed()
        compose.onNodeWithText("Готовый материал").assertIsDisplayed()
    }

    private fun fileDraft(name: String) = ImportFileDraft(
        uris = listOf("content://documents/document/test"),
        ownedGrants = emptySet(),
        name = name,
        text = "",
        topic = null,
        section = null,
        tags = emptyList(),
        collections = emptySet(),
        edits = ImportEdits(),
    )
}
