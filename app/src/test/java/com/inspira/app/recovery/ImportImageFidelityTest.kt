package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportImageFidelityTest {
    private val pageUrl = "https://example.org/article"
    private val instagramUrl = "https://www.instagram.com/p/FidelityPost/"
    private val small = "https://scontent.cdninstagram.com/small.jpg"
    private val original = "https://scontent.cdninstagram.com/original.jpg"

    @Test fun responsiveOriginalWinsOverLazyThumbnailAndKeepsOtherDeclaredCandidates() {
        val page = extractPage("""
            <article><p>Текст статьи.</p><picture>
              <source type="image/avif" srcset="/unsupported.avif 3000w">
              <source type="image/webp" srcset="/middle.webp 900w, /large.webp 2400w">
              <img data-src="/lazy-thumb.jpg" src="/thumb.jpg" srcset="/medium.jpg 1200w" alt="Подпись">
            </picture></article>
        """.trimIndent(), pageUrl)
        val image = page.blocks.objects().single { it.text("kind") == "IMAGE" }
        assertEquals("https://example.org/large.webp", image.text("imageOriginUrl"))
        assertEquals(listOf("https://example.org/medium.jpg", "https://example.org/middle.webp",
            "https://example.org/lazy-thumb.jpg", "https://example.org/thumb.jpg"),
            image.optJSONArray("alternateImageUrls")?.strings())
        assertEquals("Подпись", image.text("caption"))
    }

    @Test fun structuredImageUsesActualContentUrlAndLargestDeclaredDimensions() {
        val images = JSONArray().put(JSONObject().put("url", "/small-image-page")
            .put("contentUrl", "/small.jpg").put("width", 320).put("height", 200))
            .put(JSONObject().put("url", "/original-image-page")
                .put("contentUrl", "/original.jpg").put("width", 2400).put("height", 1600))
        assertEquals("/original.jpg", structuredArticleImage(images))
    }

    @Test fun openGraphCoverSelectsLargestPublisherVariantAndRetainsFallbacks() {
        val page = extractPage("""
            <meta property="og:image" content="/small.jpg">
            <meta property="og:image:width" content="320"><meta property="og:image:height" content="180">
            <meta property="og:image" content="/original.jpg">
            <meta property="og:image:width" content="2400"><meta property="og:image:height" content="1350">
            <meta name="twitter:image" content="/twitter.jpg">
            <article><p>Текст статьи.</p></article>
        """.trimIndent(), pageUrl)
        assertEquals("https://example.org/original.jpg", page.cover)
    }

    @Test fun instagramPrefersTheDeclaredOriginalAspectAndKeepsDownloadFallbacks() {
        val media = JSONObject().put("code", "FidelityPost").put("media_type", 1)
            .put("original_width", 1200).put("original_height", 800)
            .put("image_versions2", JSONObject().put("candidates", JSONArray()
                .put(JSONObject().put("url", small).put("width", 320).put("height", 213))
                .put(JSONObject().put("url", "https://scontent.cdninstagram.com/cropped.jpg").put("width", 1440).put("height", 1440))
                .put(JSONObject().put("url", original).put("width", 1200).put("height", 800))))
        val json = JSONObject().put("xig_polaris_media", media)
        val html = "<meta property='og:url' content='$instagramUrl'><script type='application/json'>$json</script>"
        val parsed = instagramPublicMedia(Jsoup.parse(html, instagramUrl), "FidelityPost")!!
        assertEquals(original, parsed.assets.single().url)
        val block = extractPage(html, instagramUrl).blocks.objects().single()
        assertEquals(original, block.text("imageOriginUrl"))
        assertTrue(block.optJSONArray("alternateImageUrls")!!.strings().contains(small))
    }

    @Test fun graphImageEmbedUsesLargestStructuredOriginalInsteadOfTheRenderedThumbnail() {
        val media = JSONObject().put("shortcode", "FidelityPost").put("__typename", "GraphImage")
            .put("display_url", small).put("dimensions", JSONObject().put("width", 1200).put("height", 800))
            .put("display_resources", JSONArray()
                .put(JSONObject().put("src", small).put("config_width", 320).put("config_height", 213))
                .put(JSONObject().put("src", original).put("config_width", 1200).put("config_height", 800)))
        val context = JSONObject().put("context", JSONObject().put("shortcode", "FidelityPost"))
            .put("gql_data", JSONObject().put("shortcode_media", media))
        val encoded = JSONObject().put("contextJSON", context.toString())
        val html = "<div class='Embed' data-permalink='$instagramUrl' data-media-type='GraphImage'>" +
            "<img class='EmbeddedMediaImage' src='$small'></div><script>PolarisEmbedSimple; $encoded</script>"
        val asset = instagramEmbedMedia(html, instagramUrl + "embed/", instagramUrl)!!.assets.single()
        assertEquals(original, asset.url)
        assertTrue(asset.alternates.contains(small))
    }

    @Test fun graphImageWithoutStructuredPayloadStillUsesTheLargestSupportedSrcset() {
        val html = "<div class='Embed' data-permalink='$instagramUrl' data-media-type='GraphImage'>" +
            "<img class='EmbeddedMediaImage' src='$small' srcset='$small 320w, $original 1200w'></div>"
        val asset = instagramEmbedMedia(html, instagramUrl + "embed/", instagramUrl)!!.assets.single()
        assertEquals(original, asset.url)
        assertEquals(listOf(small), asset.alternates)
    }
    @Test fun coverFallbacksRemainUsableIfTheLargestFileCannotBeDownloaded() {
        val page = extractPage("""
            <meta property="og:image" content="/small.jpg">
            <meta property="og:image:width" content="320"><meta property="og:image:height" content="180">
            <meta property="og:image" content="/original.jpg">
            <meta property="og:image:width" content="2400"><meta property="og:image:height" content="1350">
            <meta name="twitter:image" content="/twitter.jpg">
            <article><p>Текст статьи.</p></article>
        """.trimIndent(), pageUrl)
        assertEquals(listOf("https://example.org/small.jpg", "https://example.org/twitter.jpg"), page.coverAlternates)
        val attempted = mutableListOf<String>()
        val selected = firstDownload(listOfNotNull(page.cover) + page.coverAlternates) { address ->
            attempted += address
            if (address.endsWith("original.jpg")) throw java.io.IOException("Original exceeds download limit")
            address
        }
        assertEquals("https://example.org/small.jpg", selected)
        assertEquals(listOf("https://example.org/original.jpg", selected), attempted)
    }

    @Test fun responsiveUrlsKeepSignedTransformsAndUnsafeImageFormatsAreNotPromoted() {
        val signed = "https://images.example.org/photo.jpg?width=2400&token=abc%2Fdef&crop=none"
        val html = "<picture><source type='image/avif' srcset='/unsupported.avif 8000w'>" +
            "<img src='/small.jpg' srcset='" + signed.replace("&", "&amp;") + " 2400w, /medium.jpg 900w'></picture>"
        val document = Jsoup.parse(html, pageUrl)
        val picture = document.selectFirst("picture")!!
        val image = document.selectFirst("img")!!
        assertEquals(signed, articleImageUrl(picture, image))
        assertEquals(listOf(signed, "https://example.org/medium.jpg", "https://example.org/small.jpg"),
            articleImageUrls(picture, image))
    }

}
