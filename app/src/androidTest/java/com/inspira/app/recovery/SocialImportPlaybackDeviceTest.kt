package com.inspira.app.recovery

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SocialImportPlaybackDeviceTest {
    @get:Rule val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val vk = "https://vk.com/wall-23946501_9796"
    private val max = "https://max.ru/c/-78461781216518/AaJo8FyrBfg"
    private val fixtureKey = "synthetic-qa-key"

    private fun fixture(name: String): JSONObject = instrumentation.context.assets.open(name)
        .bufferedReader().use { JSONObject(it.readText()) }

    private val offlineSource: (String, (String) -> Boolean) -> Triple<ByteArray, String, String> = { url, _ ->
        throw AssertionError("Unexpected public-page fetch in offline fixture: ${url.substringBefore('?')}")
    }

    private fun importAsset(
        store: LibraryStore, bytes: ByteArray, url: String, mime: String, role: String,
    ): JSONObject {
        val temporary = File.createTempFile("qa-social-media-", ".part", store.mediaRoot)
        try {
            temporary.writeBytes(bytes)
            val target = installVerifiedMediaDownload(temporary, store.mediaRoot)
            return JSONObject().put("id", UUID.randomUUID().toString())
                .put("sha256", target.name).put("originUrl", url)
                .put("mimeType", mime).put("role", role).put("byteSize", target.length())
        } finally {
            temporary.delete()
        }
    }

    private fun picture(color: Int): ByteArray {
        val image = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            val bytes = java.io.ByteArrayOutputStream()
            check(image.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            return bytes.toByteArray()
        } finally {
            image.recycle()
        }
    }

    private fun <T> withTestStore(action: (LibraryStore) -> T): T {
        val project = UUID.randomUUID().toString()
        val localFiles = context.cacheDir.resolve("qa-social-media-$project").apply { mkdirs() }
        val fixtureContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = localFiles
        }
        val store = LibraryStore(fixtureContext, projectId = project)
        try {
            return action(store)
        } finally {
            store.close()
            context.deleteDatabase(libraryDatabaseName(project))
            localFiles.deleteRecursively()
        }
    }

    @Test fun vkOfficialFixtureKeepsPhotoAndOriginalAndDoesNotDownloadTheEmbed() = withTestStore { store ->
        val original = "https://vk.com/wall-23946501_9796?from=android-qa"
        val id = store.saveUrl(original)
        val entry = checkNotNull(store.find(id))
        val photo = picture(Color.GREEN)
        val calls = mutableListOf<String>()
        val retry = runBlocking {
            importSocialPublicationFromSources(
                store, entry, entry.importRevision, fixtureKey,
                readApi = { url, authorization ->
                    assertEquals("https://api.vk.com/method/wall.getById?posts=-23946501_9796&extended=1&v=5.199", url)
                    assertEquals("Bearer $fixtureKey", authorization)
                    calls += "VK API"
                    fixture("vk/5.199/wall.getById-expanded.json")
                },
                readPublic = offlineSource,
                downloadVideo = { throw AssertionError("An external VK player is not a direct local file") },
                downloadImage = { url, role ->
                    assertEquals("https://sun1-1.userapi.com/content.png", url)
                    assertEquals("CONTENT", role)
                    calls += "photo"
                    importAsset(store, photo, url, "image/png", role)
                },
            )
        }
        val saved = checkNotNull(store.find(id))
        assertFalse(retry)
        assertEquals(listOf("VK API", "photo"), calls)
        assertEquals(id, store.findImportLink(vk)?.id)
        assertEquals(original, saved.url)
        assertEquals("PARTIAL", saved.state)
        assertTrue(saved.readerBody.contains("Тестовая запись VK"))
        assertEquals(SocialImportDetails(setOf(SocialSourceIssue.SourceOnlyVideo), 2, 1), saved.socialImportDetails())
        val image = saved.content.single()
        assertArrayEquals(photo, checkNotNull(store.localFile(image)).readBytes())
        assertEquals(listOf(image.text("id")), saved.orderedSocialMedia)
        val embedded = saved.readerBlocks.single { it.text("kind") == "EMBED" }
        assertEquals("https://vkvideo.ru/video-23946501_20", embedded.text("embedOriginUrl"))
        assertTrue(embedded.text("attachmentId").isBlank())
    }

    @Test fun maxOfficialFixtureFallsBackToLocalMp4AndPlaysInFullViewer() {
        val name = InstrumentationRegistry.getArguments().getString("social_mp4_fixture")
        assumeTrue("Requires the synthetic local H.264 test video", name != null)
        val clip = context.cacheDir.resolve(checkNotNull(name))
        assertTrue("MP4 fixture is missing", clip.isFile)
        val clipBytes = clip.readBytes()
        val photo = picture(Color.YELLOW)
        withTestStore { store ->
            val id = store.saveUrl(max)
            val entry = checkNotNull(store.find(id))
            val apiPaths = mutableListOf<String>()
            val candidates = mutableListOf<String>()
            val retry = runBlocking {
                importSocialPublicationFromSources(
                    store, entry, entry.importRevision, fixtureKey,
                    readApi = { url, key ->
                        assertEquals(fixtureKey, key)
                        apiPaths += url
                        when (url) {
                            "https://platform-api2.max.ru/messages/AaJo8FyrBfg" -> fixture("max/2026-12-22/messages-mixed.json")
                            "https://platform-api2.max.ru/videos/Video_47" -> fixture("max/2026-12-22/videos-mp4.json")
                            else -> throw AssertionError("Unexpected API URL: $url")
                        }
                    },
                    readPublic = offlineSource,
                    downloadVideo = { url ->
                        candidates += url
                        if (url == "https://media.max.ru/720.mp4") throw SourceResponseException(404)
                        assertEquals("https://media.max.ru/360.mp4", url)
                        importAsset(store, clipBytes, url, "video/mp4", "CONTENT")
                    },
                    downloadImage = { url, role ->
                        assertEquals("https://media.max.ru/p.png", url)
                        assertEquals("CONTENT", role)
                        importAsset(store, photo, url, "image/png", role)
                    },
                )
            }
            assertFalse(retry)
            assertEquals(listOf("https://platform-api2.max.ru/messages/AaJo8FyrBfg",
                "https://platform-api2.max.ru/videos/Video_47"), apiPaths)
            assertEquals(listOf("https://media.max.ru/720.mp4", "https://media.max.ru/360.mp4"), candidates)
            val saved = checkNotNull(store.find(id))
            assertEquals(max, saved.url)
            assertEquals("PARTIAL", saved.state)
            assertTrue(saved.readerBody.contains("Тестовое сообщение MAX"))
            assertEquals(SocialImportDetails(setOf(SocialSourceIssue.FileUnavailable), 3, 2), saved.socialImportDetails())
            val (image, video) = saved.orderedSocialMedia.map { assetId ->
                saved.content.single { it.text("id") == assetId }
            }
            assertEquals("image/png", image.text("mimeType"))
            assertEquals("video/mp4", video.text("mimeType"))
            assertArrayEquals(photo, checkNotNull(store.localFile(image)).readBytes())
            assertArrayEquals(clipBytes, checkNotNull(store.usableVideoFile(video, verifySha256 = true)).readBytes())

            val position = AtomicLong()
            val viewerOpen = mutableStateOf(true)
            compose.setContent {
                RecoveryTheme {
                    if (viewerOpen.value) {
                        FullMedia(saved, store, video.text("id"), onDismiss = { viewerOpen.value = false },
                            onFrame = { _, _ -> }, initialPlayback = VideoPlayback(0, false, muted = true),
                            onPlaybackPosition = { _, ms -> position.set(ms) })
                    }
                }
            }
            try {
                compose.onNodeWithTag("video-touch-surface").performTouchInput { click(center) }
                compose.waitUntil(90_000) { position.get() >= 6000L }
                val frame = compose.onNodeWithTag("video-visible-frame", useUnmergedTree = true)
                compose.waitUntil(45_000) {
                    val pixels = frame.captureToImage().toPixelMap()
                    pixels[pixels.width / 2, pixels.height / 2].run { blue > .65f && red < .35f }
                }
            } finally {
                compose.runOnIdle { viewerOpen.value = false }
                compose.waitForIdle()
            }
        }
    }
}
