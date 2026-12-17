package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogGesturesDeviceTest {
    @get:Rule val compose = createComposeRule()

    private fun start() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore.get(context)
        val image = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { output ->
            image.eraseColor(Color.rgb(81, 132, 181))
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
            image.recycle()
            output.toByteArray()
        }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        store.mediaRoot.resolve(sha).writeBytes(bytes)
        repeat(24) { index ->
            val id = "catalog-gesture-$index"
            if (store.find(id) != null) return@repeat
            val url = when (index % 4) {
                0 -> "https://www.instagram.com/p/design$index/"
                1 -> "https://www.youtube.com/watch?v=fixture$index"
                2 -> "https://t.me/fixtures/$index"
                else -> "https://catalog.example/story/$index"
            }
            val cover = JSONObject().put("id", "catalog-cover-$index").put("sha256", sha)
                .put("mimeType", "image/png").put("role", "COVER").put("width", 96).put("height", 64)
            store.upsert(LibraryEntry(JSONObject().put("id", id)
                .put("title", "Материал для проверки $index").put("sourceUrl", url)
                .put("state", "READY").put("savedAt", 1_760_000_000_000L - index * 10_000L)
                .put("attachments", JSONArray().put(cover))))
        }
        store.refresh()
        compose.setContent { RecoveryApp() }
        compose.waitUntil(45_000) {
            compose.onAllNodes(hasTestTag("catalog-count") and hasText("24 материала"), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun pinchChangesOneStepInEachDirectionWithoutLosingTheVisibleMaterial() {
        start()
        val compact = compose.onAllNodesWithTag("catalog-layout-trigger").fetchSemanticsNodes().isNotEmpty()
        if (compact) {
            compose.onNodeWithTag("catalog-layout-trigger").performClick()
            compose.onNodeWithText("Лента новостей").performClick()
        } else compose.onNodeWithTag("catalog-mode-0").performClick()
        val grid = compose.onNodeWithTag("material-grid")
        val key = "catalog-gesture-12"
        grid.performScrollToKey(key)
        val card = compose.onNodeWithTag("material-$key")
        card.assertIsDisplayed().performTouchInput {
            val fixed = center + Offset(0f, height * .25f)
            pinch(center - Offset(0f, height * .17f), center + Offset(0f, height * .12f), fixed, fixed)
        }
        if (compact) compose.onNodeWithContentDescription("Вид каталога: 2 столбца").assertIsDisplayed()
        else compose.onNodeWithTag("catalog-mode-2").assertIsSelected()
        card.assertIsDisplayed()
        compose.onNodeWithTag("material-catalog-gesture-0").assertIsNotDisplayed()
        card.performTouchInput {
            pinch(center - Offset(width * .15f, 0f), center - Offset(width * .34f, 0f),
                center + Offset(width * .15f, 0f), center + Offset(width * .34f, 0f))
        }
        if (compact) compose.onNodeWithContentDescription("Вид каталога: Лента").assertIsDisplayed()
        else compose.onNodeWithTag("catalog-mode-0").assertIsSelected()
        card.assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithText("Материал").assertExists()
    }

    @Test fun sourcesInTheRailAndIndexFilterTheSameCatalog() {
        val preferences = CatalogSourcePreferences(InstrumentationRegistry.getInstrumentation().targetContext)
        preferences.mode = SourceDisplayMode.ICONS
        preferences.shape = SourceIconShape.ROUND
        start()
        val count = compose.onNodeWithTag("catalog-count", useUnmergedTree = true)
        val instagram = compose.onNodeWithTag("catalog-source-Instagram")
        val youtube = compose.onNodeWithTag("catalog-source-YouTube")
        val rail = compose.onNodeWithTag("catalog-source-rail")
        val reset = compose.onNodeWithTag("catalog-source-Все")
        reset.assertIsDisplayed().assertIsSelected().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val resetLeft = reset.fetchSemanticsNode().boundsInRoot.left
        val youtubeFace = compose.onNodeWithTag("source-round-YouTube", useUnmergedTree = true)
        val unselectedFace = youtubeFace.captureToImage().toPixelMap()
        val unselectedTab = youtube.captureToImage().toPixelMap()
        val round = compose.onNodeWithTag("source-round-Instagram", useUnmergedTree = true)
        round.assertWidthIsEqualTo(32.dp).assertHeightIsEqualTo(32.dp)
        instagram.performClick().assertIsSelected()
        youtube.performClick().assertIsSelected()
        instagram.assertIsSelected()
        val selectedFace = youtubeFace.captureToImage().toPixelMap()
        val selectedTab = youtube.captureToImage().toPixelMap()
        val sampleX = selectedFace.width / 2
        val sampleY = selectedFace.height / 9
        org.junit.Assert.assertEquals(unselectedFace[sampleX, sampleY], selectedFace[sampleX, sampleY])
        org.junit.Assert.assertEquals(unselectedFace[sampleX, selectedFace.height / 2], selectedFace[sampleX, selectedFace.height / 2])
        val tabX = selectedTab.width / 2
        val tabY = selectedTab.height / 8
        org.junit.Assert.assertTrue(selectedTab[tabX, tabY].luminance() < unselectedTab[tabX, tabY].luminance() - .01f)
        round.assertWidthIsEqualTo(32.dp).assertHeightIsEqualTo(32.dp)
        count.assertTextEquals("12 материалов")
        reset.assertContentDescriptionEquals("Сбросить выбор источников")
        val x = compose.onNodeWithTag("catalog-source-X")
        val xFace = compose.onNodeWithTag("source-round-X", useUnmergedTree = true)
        rail.performScrollToNode(hasTestTag("catalog-source-X"))
        org.junit.Assert.assertEquals(resetLeft, reset.fetchSemanticsNode().boundsInRoot.left)
        val beforeX = xFace.captureToImage().toPixelMap()
        x.performClick().assertIsSelected()
        val afterX = xFace.captureToImage().toPixelMap()
        val xColumn = afterX.width / 2
        val xRow = afterX.height * 8 / 9
        org.junit.Assert.assertEquals(beforeX[xColumn, xRow], afterX[xColumn, xRow])
        x.performClick().assertIsNotSelected()
        compose.onNodeWithContentDescription("Прочее · источники").performClick()
        compose.onNode(hasText("Настройки источников") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithTag("source-shape-ROUNDED_SQUARE").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Закрыть настройки источников").performClick()
        rail.performScrollToNode(hasTestTag("catalog-source-Instagram"))
        round.assertDoesNotExist()
        compose.onNodeWithTag("source-square-Instagram", useUnmergedTree = true)
            .assertWidthIsEqualTo(32.dp).assertHeightIsEqualTo(32.dp)
        instagram.assertIsSelected()
        rail.performScrollToNode(hasTestTag("catalog-source-YouTube"))
        youtube.assertIsSelected()
        compose.onNodeWithContentDescription("Прочее · источники").performClick()
        compose.onNode(hasText("Все источники") and hasAnyAncestor(isPopup())).performClick()
        compose.onNodeWithTag("catalog-index-search").performTextInput("Telegram")
        compose.onNode(hasText("Telegram") and isSelectable() and hasAnyAncestor(isDialog()))
            .performClick().assertIsSelected()
        compose.onNodeWithTag("catalog-sources-done").performClick()
        compose.onNodeWithTag("catalog-source-Telegram").assertIsSelected()
        count.assertTextEquals("18 материалов")
        reset.assertIsDisplayed().performClick().assertIsSelected()
        count.assertTextEquals("24 материала")
    }
}
