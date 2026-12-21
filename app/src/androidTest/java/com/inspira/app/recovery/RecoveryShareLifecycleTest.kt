package com.inspira.app.recovery

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.inspira.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class RecoveryShareLifecycleTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun fiveExternalSharesUseOneTaskAndSaveInOrder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activityManager = checkNotNull(context.getSystemService(ActivityManager::class.java))
        val store = LibraryStore.get(context)
        val run = UUID.randomUUID()
        val urls = (1..5).map { "https://example.invalid/one-task-$run-$it" }
        val activity = ComponentName(context, MainActivity::class.java).flattenToShortString()
        val flags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        val original = compose.activity
        val taskId = original.taskId
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty() }
        fun appTaskIds() = activityManager.appTasks.map { checkNotNull(it.taskInfo).persistentId }
        fun shell(command: String): String =
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
        try {
            shell("input keyevent KEYCODE_HOME")
            for (url in urls) {
                val result = shell("am start -W -f $flags -a android.intent.action.SEND " +
                    "-t text/plain --es android.intent.extra.TEXT $url -n $activity")
                assertTrue(result, result.contains("Status: ok") || result.contains("delivered to currently running"))
                assertEquals(listOf(taskId), appTaskIds())
            }
            assertSame(original, compose.activity)
            for (url in urls) {
                compose.waitUntil(15_000) { compose.onAllNodesWithText(url).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("import-url").assertTextContains(url)
                compose.onNodeWithText("Сохранить").performClick()
                compose.waitUntil(15_000) { store.entries.value.count { it.url == url } == 1 }
            }
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("import-form").fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(taskId), appTaskIds())
            assertEquals(urls.size, store.entries.value.count { it.url in urls })
        } finally {
            store.entries.value.filter { it.url in urls }.forEach { store.setDeleted(it.id, true) }
        }
    }

    @Test fun inboundShareWaitsForManualDraftAndSurvivesRecreation() {
        val manual = "https://example.invalid/manual-draft"
        val shared = "https://example.invalid/queued-share"
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithTag("paste-link").performClick()
        compose.onNodeWithText("Ссылка").performTextReplacement(manual)
        compose.activityRule.scenario.onActivity {
            it.startActivity(Intent(it, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, shared))
        }
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Ссылка").assertTextContains(manual)
        compose.onNodeWithContentDescription("Закрыть добавление").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText(shared).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ссылка").assertTextContains(shared)
        compose.onNodeWithContentDescription("Закрыть добавление").performClick()
        compose.onNodeWithContentDescription("Закрыть добавление").assertDoesNotExist()
    }

    @Test fun addingFromManualCollectionKeepsDestinationAndReturnsToIt() {
        val store = LibraryStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val id = store.createCollection("Маршруты ${UUID.randomUUID().toString().take(6)}")
        val url = "https://example.invalid/collection-${UUID.randomUUID()}"
        compose.onNodeWithContentDescription("Коллекции").performClick()
        compose.onNodeWithTag("collection-card-$id").performClick()
        compose.onNodeWithContentDescription("Добавить").performClick()
        compose.onNodeWithTag("paste-link").performClick()
        compose.onNodeWithText("Ссылка").performTextReplacement(url)
        compose.onNodeWithText("Маршруты", substring = true).assertExists()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(20_000) {
            store.entries.value.firstOrNull { it.url == url }?.id?.let { id in store.collectionsFor(it) } == true
        }
        compose.onNodeWithTag("collection-gallery").assertIsDisplayed()
    }

    @Test fun handledShareIsNotReopenedAfterActivityRecreation() {
        compose.waitUntil(15000){compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty()}
        compose.activityRule.scenario.onActivity { it.startActivity(Intent(it,MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"https://example.invalid/recovery-lifecycle")) }
        compose.onNodeWithText("Добавить материал").assertExists()
        compose.onNodeWithText("Сохранить").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("Добавить материал").fetchSemanticsNodes().isEmpty()}
        val store = LibraryStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
        assertTrue(store.entries.value.any { it.url == "https://example.invalid/recovery-lifecycle" })
        compose.activityRule.scenario.recreate()
        compose.waitUntil(15000){compose.onAllNodesWithTag("unified-catalog").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Добавить материал").assertDoesNotExist()
    }
    @Test fun sharedImageBatchMakesOneMaterialWithOriginalNames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore.get(context)
        val prefix = "Карусель-${UUID.randomUUID()}"
        val files = (1..2).map { index ->
            File(store.mediaRoot, "$prefix-$index.png").apply {
                val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(if (index == 1) android.graphics.Color.BLUE else android.graphics.Color.RED)
                outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
            }
        }
        try {
            val uris = ArrayList<Uri>(files.map {
                FileProvider.getUriForFile(context, "${context.packageName}.files", it)
            })
            compose.activityRule.scenario.onActivity {
                it.startActivity(
                    Intent(it, MainActivity::class.java).setAction(Intent.ACTION_SEND_MULTIPLE)
                        .setType("image/png").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
            compose.waitUntil(15000) {
                compose.onAllNodesWithText("Передано файлов: 2").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Сохранить").performClick()
            compose.waitUntil(30000) {
                store.entries.value.any { it.title.startsWith(prefix) } ||
                    compose.onAllNodesWithText("Результат операции").fetchSemanticsNodes().isNotEmpty()
            }
            check(store.entries.value.any { it.title.startsWith(prefix) }) {
                compose.onAllNodes(isDialog()).fetchSemanticsNodes().joinToString { it.toString() }
            }
            val item = store.entries.value.single { it.title.startsWith(prefix) }
            assertEquals("Карусель", item.format)
            assertEquals(files.map { it.name }, item.attachments.map { it.text("displayName") })
            assertTrue(item.attachments.all { store.localFile(it)?.isFile == true })
        } finally {
            files.forEach { it.delete() }
        }
    }
    @Test fun editorSavesNoteAndTitleIntoSearchIndex() {
        val store = LibraryStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val id = "editor-test-${UUID.randomUUID()}"
        store.upsert(LibraryEntry(JSONObject().put("id", id)
            .put("title", "Материал для проверки редактора").put("state", "READY")
            .put("savedAt", System.currentTimeMillis())))
        compose.waitUntil(20000) { compose.onAllNodesWithTag("material-grid").fetchSemanticsNodes().isNotEmpty() }
        try {
            compose.waitUntil(20000) { compose.onAllNodesWithTag("material-$id").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("material-$id").performClick()
            compose.onNodeWithContentDescription("Действия с материалом").performClick()
            compose.onNodeWithText("Название, тема, теги и заметка").performClick()
            compose.onNodeWithText("Название").performTextReplacement("Новый заголовок")
            compose.onNodeWithText("Моя заметка").performTextInput("Заметка аквамарин")
            compose.onNodeWithText("Сохранить материал").performClick()
            compose.waitUntil(10000) { store.find(id)?.note == "Заметка аквамарин" }
            assertEquals("Новый заголовок", store.find(id)?.title)
            assertTrue(id in store.search("аквамар"))
            assertEquals(0, store.find(id)?.attachments?.size)
        } finally {
            store.setDeleted(id, true)
        }
    }

}
