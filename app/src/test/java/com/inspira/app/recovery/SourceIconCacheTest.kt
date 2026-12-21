package com.inspira.app.recovery

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SourceIconCacheTest {
    private lateinit var context: Context
    @Before fun prepare() {
        context = ApplicationProvider.getApplicationContext()
        context.cacheDir.resolve("source-icons").deleteRecursively()
    }

    private fun png(width: Int = 16, height: Int = 16): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    @Test fun originsDropPrivatePathsQueriesAndRejectUnsafeSchemesPortsAndCredentials() {
        assertEquals("https://news.example", sourceIconOrigin("https://NEWS.example:443/private/account?token=secret#anchor"))
        assertEquals("https://news.example", sourceIconOriginForKey("web:news.example"))
        assertTrue(sourceIconOriginDigest("https://news.example").matches(Regex("[a-f0-9]{64}")))
        listOf("http://news.example/a", "https://user:secret@news.example/a", "https://news.example:8443/a",
            "https://127.0.0.1/a", "https://[::1]/a", "https://localhost/a", "file:///private/file")
            .forEach { assertNull(it, sourceIconOrigin(it)) }
    }

    @Test fun localProgramMarksRecognizeAliasesWithoutMatchingImpostorsOrFetching() {
        assertEquals(SourceBrand.Instagram, sourceBrand("web:m.instagram.com"))
        assertEquals(SourceBrand.YouTube, sourceBrand("web:youtu.be"))
        assertEquals(SourceBrand.Telegram, sourceBrand("web:telegram.me"))
        assertEquals(SourceBrand.Pinterest, sourceBrand("web:pin.it"))
        assertEquals(SourceBrand.VK, sourceBrand("web:vk.ru"))
        assertNull(sourceBrand("web:instagram.com.attacker.example"))
        assertNull(sourceBrand("web:evilinstagram.com"))
        assertFalse(SourceIconCache(context).cacheForImportedUrl("https://www.instagram.com/p/Example/") {
            fail("Built-in program icons must not request a favicon"); error("unreachable")
        })
    }

    @Test fun orbitUsesTheExactImportedVcOriginWhilePackagedBrandsSkipFaviconRequests() {
        val cache = SourceIconCache(context)
        val vcs = "https://www.vc.ru/design/fixture?token=local"
        val packaged = listOf("https://github.com/user/project", "https://www.reddit.com/r/example/",
            "https://dzen.ru/a/example", "https://max.ru/c/fixture")
        val bytes = png()
        val requested = mutableListOf<String>()
        fun recordResponse(url: String): SourceIconResponse {
            requested += url
            return SourceIconResponse(bytes, "image/png", url)
        }
        assertTrue(cache.cacheForImportedUrl(vcs, fetch = ::recordResponse))
        for (url in packaged) assertFalse(cache.cacheForImportedUrl(url, fetch = ::recordResponse))
        assertEquals(listOf("https://www.vc.ru/favicon.ico"), requested)
        assertArrayEquals(bytes, cache.cachedIcon(orbitSourceIconCacheKey("VC"))?.readBytes())
        val entries = (packaged + vcs).map { url -> LibraryEntry(org.json.JSONObject().put("sourceUrl", url)) }
        assertEquals(listOf(vcs), sourceIconBackfillUrls(entries))
    }

    @Test fun importCachesOnlyTheOriginalOriginAndRefreshFailureKeepsOfflineImage() {
        val bytes = png()
        var clock = 1_000_000L
        val cache = SourceIconCache(context) { clock }
        val urls = mutableListOf<String>()
        val imported = "https://www.news.example/private/item?secret=value"
        assertTrue(cache.cacheForImportedUrl(imported) { url -> urls += url; SourceIconResponse(bytes, "image/png", url) })
        assertEquals(listOf("https://www.news.example/favicon.ico"), urls)
        val file = SourceIconCache(context).cachedIcon("web:news.example")!!
        assertArrayEquals(bytes, file.readBytes())
        assertTrue(file.name.matches(Regex("[a-f0-9]{64}-[a-f0-9]{64}[.]icon")))
        assertFalse(cache.cacheForImportedUrl(imported) { fail("Positive cache should suppress repeated requests"); error("unreachable") })
        clock += 8L * 24 * 60 * 60 * 1000
        assertFalse(cache.cacheForImportedUrl(imported) { urls += it; throw java.io.IOException("Offline") })
        assertEquals(2, urls.size)
        assertArrayEquals(bytes, cache.cachedIcon("web:news.example")!!.readBytes())
        assertFalse(cache.cacheForImportedUrl(imported) { fail("Failed refresh should back off"); error("unreachable") })
    }

    @Test fun oversizedUnsupportedAndForeignOriginResponsesNeverEnterTheImageCache() {
        val bytes = png()
        val responses = listOf(
            SourceIconResponse(ByteArray(SOURCE_ICON_BYTES + 1), "image/png", "https://invalid0.example/favicon.ico"),
            SourceIconResponse(bytes, "image/svg+xml", "https://invalid1.example/favicon.ico"),
            SourceIconResponse(bytes, "image/png", "https://foreign.example/favicon.ico"),
            SourceIconResponse("not an image".toByteArray(), "image/png", "https://invalid3.example/favicon.ico"),
            SourceIconResponse(png(600, 1), "image/png", "https://invalid4.example/favicon.ico"),
        )
        val cache = SourceIconCache(context)
        responses.forEachIndexed { index, response ->
            assertFalse(cache.cacheForImportedUrl("https://invalid$index.example/private") { response })
            assertNull(cache.cachedIcon("web:invalid$index.example"))
        }
    }

    @Test fun modernIcoEmbeddedPngIsUsableAndCorruptCacheCanRecoverOnExplicitImport() {
        val bytes = png()
        val ico = java.nio.ByteBuffer.allocate(22 + bytes.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putShort(0).putShort(1).putShort(1)
            .put(16.toByte()).put(16.toByte()).put(0).put(0).putShort(1).putShort(32)
            .putInt(bytes.size).putInt(22).put(bytes).array()
        assertArrayEquals(bytes, sourceIconImageBytes(ico))
        val cache = SourceIconCache(context)
        val url = "https://icons.example/private"
        assertTrue(cache.cacheForImportedUrl(url) { SourceIconResponse(ico, "image/x-icon", it) })
        val file = cache.cachedIcon("web:icons.example")!!
        assertArrayEquals(bytes, file.readBytes())
        file.writeText("corrupted")
        assertNull(cache.cachedIcon("web:icons.example"))
        assertTrue(cache.cacheForImportedUrl(url) { SourceIconResponse(bytes, "image/png", it) })
        assertArrayEquals(bytes, cache.cachedIcon("web:icons.example")!!.readBytes())
    }
    @Test fun importedHtmlHintsStayOnTheSameOriginAndPrecedeTheDefaultFavicon() {
        val document = org.jsoup.Jsoup.parse("""
            <base href="https://source.example/assets/">
            <link rel="stylesheet" href="/style.css">
            <link rel="icon" href="small.png" sizes="32x32" type="image/png">
            <link rel="icon" href="large.png" sizes="256x256" type="image/png">
            <link rel="icon" href="https://third.example/private?query=secret" sizes="512x512">
            <link rel="mask-icon" href="/mask.svg" type="image/svg+xml">
        """.trimIndent(), "https://source.example/article")
        val hints = sameOriginIconCandidates(document, "https://source.example/article")
        assertEquals(listOf("https://source.example/assets/large.png", "https://source.example/assets/small.png"), hints)
        val attempted = mutableListOf<String>()
        val bytes = png()
        assertTrue(SourceIconCache(context).cacheForImportedUrl("https://source.example/article", declaredIcons = hints) {
            attempted += it
            if (it.endsWith("large.png")) throw java.io.IOException("Unavailable original icon")
            SourceIconResponse(bytes, "image/png", it)
        })
        assertEquals(hints, attempted)
    }

    @Test fun backfillRotatesAcrossOlderOriginsInsteadOfRepeatingTheFirstTwelve() {
        val entries = (0 until 30).map { index -> LibraryEntry(org.json.JSONObject()
            .put("sourceUrl", "https://site${index.toString().padStart(2, '0')}.example/private?secret=$index")) }
        val first = sourceIconBackfillUrls(entries)
        val second = sourceIconBackfillUrls(entries, sourceIconOriginDigest(sourceIconOrigin(first.last())!!))
        val third = sourceIconBackfillUrls(entries, sourceIconOriginDigest(sourceIconOrigin(second.last())!!))
        assertEquals(12, first.size); assertEquals(12, second.size); assertEquals(12, third.size)
        assertTrue(first.toSet().intersect(second.toSet()).isEmpty())
        assertEquals(30, (first + second + third).distinct().size)
    }

    @Test fun aNewDeclaredImageCanRecoverAnOlderMissingDefaultFaviconWithoutWaitingADay() {
        val cache = SourceIconCache(context)
        val url = "https://declared.example/article"
        assertFalse(cache.cacheForImportedUrl(url) { throw java.io.IOException("No favicon.ico") })
        val bytes = png()
        assertTrue(cache.cacheForImportedUrl(url, declaredIcons = listOf("https://declared.example/icon.png")) {
            assertEquals("https://declared.example/icon.png", it)
            SourceIconResponse(bytes, "image/png", it)
        })
    }

}
