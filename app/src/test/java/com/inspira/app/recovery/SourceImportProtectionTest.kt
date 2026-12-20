package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SourceImportProtectionTest {
    // Fixtures reproduce the URL shape and restricted response without retaining a user's share tokens.
    private val post = "https://www.instagram.com/p/FixtureVeryLongShareToken_One-123456789/?jplx=first"
    private val reel = "https://www.instagram.com/reel/FixtureVeryLongShareToken_Two-123456789/?cnvx=second=="
    private val privatePage = "<title>Instagram</title><h1>This profile is private</h1>"

    @Test fun originalIntentsAndProviderRequestsPreserveOpaqueShareLinks() {
        for (url in listOf(post, reel)) {
            assertEquals(url, sourceOpeningUrl(url))
            assertEquals(url, instagramPublicRequestUrl(url))
            assertEquals(url.substringBefore('?'), canonicalUrl(url))
            assertTrue(instagramPostIdentity(url)?.second.orEmpty().length > 30)
        }
        assertEquals("https://www.instagram.com/p/ShortCode/", instagramPublicRequestUrl(
            "https://m.instagram.com/p/ShortCode/?utm_source=share"))
        assertNull(sourceOpeningUrl("javascript:alert(1)"))
        assertNull(sourceOpeningUrl("https://user@www.instagram.com/p/Fake/"))
        assertNull(instagramPublicRequestUrl("https://www.instagram.com.example.org/p/Fake/?cnvx=one"))
        assertFalse(isInstagramAccessUrl("https://example.org/accounts/login/"))
        assertFalse(isInstagramAccessUrl("https://www.instagram.com/accounts/login-help"))
        assertTrue(isInstagramAccessUrl("https://www.instagram.com/accounts/login/?next=%2Fp%2F"))
    }

    @Test fun restrictedPublicationKeepsExistingRecordAndDoesNotTryOtherExtractors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { store ->
            for (url in listOf(post, reel)) {
                val id = store.saveUrl(url)
                val collection = store.createCollection("Тест ${url.length}", id)
                store.edit(id) { it.put("topic", "Тестовая тема").put("recoveryTopicEdited", true).put("note", "Моя заметка")
                    .put("tags", JSONArray().put("Мой тег")).put("favorite", true) }
                val entry = requireNotNull(store.find(id))
                val revision = entry.importRevision
                assertNotNull(store.claimImport(id, revision))
                assertFalse(applyImportedPage(store, entry, privatePage.toByteArray(), "text/html", url, revision = revision,
                    getInstagramEmbed = { error("Do not try an embed after an explicit access denial") }) { _, _ ->
                    error("Source did not supply any file")
                })
                val saved = requireNotNull(store.find(id))
                assertEquals(url, saved.url)
                assertEquals("PARTIAL", saved.state)
                assertEquals(INSTAGRAM_ACCESS_REQUIRED, saved.error)
                assertEquals("Тестовая тема", saved.topic)
                assertEquals("Моя заметка", saved.note)
                assertEquals(listOf("Мой тег"), saved.manualTags)
                assertEquals(setOf(collection), store.collectionsFor(id))
                assertTrue(saved.favorite)
                assertTrue(saved.attachments.isEmpty())
                assertNotNull(saved.catalogProjectReason())
                assertNull(saved.availableImportPreview(store))
                assertEquals(id, store.saveUrl(canonicalUrl(url)))
                assertTrue(store.requestImportRetry(id))
                assertFalse(store.editImport(id, revision) { it.put("state", "READY") })
                assertEquals(revision + 1, store.find(id)?.importRevision)
            }
        }
    }

    @Test fun explicitRestrictionFromEmbedStopsLaterFallbackAndNetworkRetries() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LibraryStore(context, projectId = UUID.randomUUID().toString()).use { store ->
            val id = store.saveUrl(post)
            val entry = requireNotNull(store.find(id))
            val retry = applyImportedPage(store, entry, byteArrayOf(), "text/html", post,
                getInstagramEmbed = { throw IOException("Temporary failure") },
                getCaptionedEmbed = { restrictedInstagramMedia() },
                getAlternateVideoEmbed = { error("Do not try an alternate route after denial") }) { _, _ ->
                error("No downloadable asset")
            }
            assertFalse(retry)
            assertEquals(INSTAGRAM_ACCESS_REQUIRED, store.find(id)?.error)
        }
    }

    @Test fun aGenericPageIsNotReportedAsPrivateAndRejectsAnotherPublication() {
        assertEquals("", extractPage("<title>Instagram</title>", reel).sourceNotice)
        assertEquals(INSTAGRAM_ACCESS_REQUIRED, extractPage("<title>Login</title>",
            "https://www.instagram.com/accounts/login/", reel).sourceNotice)
        val metadata = """<meta property="og:url" content="$post">
            <meta property="og:video" content="https://scontent.cdninstagram.com/video.mp4">"""
        assertEquals(0, extractPage(metadata, reel).blocks.length())
    }

    @Test fun publicFileRoutingRecognizesAttachmentsAndRejectsUnsupportedAddresses() {
        assertEquals(PublicFileKind.Pdf, directPublicFileKind("https://example.org/report.PDF?v=1"))
        for (extension in listOf("jpeg", "jpg", "png", "webp", "gif")) {
            assertEquals(PublicFileKind.Image, directPublicFileKind("https://example.org/image.$extension?width=640"))
        }
        assertNull(directPublicFileKind("http://example.org/report.pdf"))
        assertNull(directPublicFileKind("https://user@example.org/report.pdf"))
        assertNull(directPublicFileKind("https://example.org/page?fake=download.pdf"))
        assertNull(directPublicFileKind("https://example.org/movie.mp4"))
    }
}
