package com.inspira.app.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The trial of the link routing, on the machine of the application.
 *
 * Thirty real links from Instagram and YouTube - the same thirty the
 * trial of `tools/trials` uses - run through the rules of the
 * application. The rules decide what the application makes of a link:
 * which source it is, which publication it is, and which address it will
 * fetch. A link that a person pastes in any of its forms has to lead to
 * the same publication.
 *
 * The corpus was gathered from the live pages, so a change in the rules
 * that breaks one of these links is a change that breaks the application.
 */
class LinkRoutingTrialTest {

    private data class TrialCase(
        val key: String,
        val url: String,
        val source: String,
        val isInstagram: Boolean,
        val isYouTube: Boolean,
        val route: String,
        val code: String,
        val video: String,
        val canonical: String,
    )

    private val CASES = listOf(
        TrialCase("ig-01", "https://www.instagram.com/p/CUbHfhpswxt/", "Instagram", true, false, "p", "CUbHfhpswxt", "", "https://www.instagram.com/p/CUbHfhpswxt/"),
        TrialCase("ig-02", "https://www.instagram.com/p/DgqSvVqn29N", "Instagram", true, false, "p", "DgqSvVqn29N", "", "https://www.instagram.com/p/DgqSvVqn29N/"),
        TrialCase("ig-03", "https://www.instagram.com/p/DhGd-I6Dw11/", "Instagram", true, false, "p", "DhGd-I6Dw11", "", "https://www.instagram.com/p/DhGd-I6Dw11/"),
        TrialCase("ig-04", "https://www.instagram.com/p/DhDfBOmjwUS/", "Instagram", true, false, "p", "DhDfBOmjwUS", "", "https://www.instagram.com/p/DhDfBOmjwUS/"),
        TrialCase("ig-05", "https://www.instagram.com/p/Df8Tj7uNwUe/", "Instagram", true, false, "p", "Df8Tj7uNwUe", "", "https://www.instagram.com/p/Df8Tj7uNwUe/"),
        TrialCase("ig-06", "https://www.instagram.com/p/Df4ywsum3SV/", "Instagram", true, false, "p", "Df4ywsum3SV", "", "https://www.instagram.com/p/Df4ywsum3SV/"),
        TrialCase("ig-07", "https://www.instagram.com/reel/DeTUk4sDSp-/", "Instagram", true, false, "reel", "DeTUk4sDSp-", "", "https://www.instagram.com/reel/DeTUk4sDSp-/"),
        TrialCase("ig-08", "https://www.instagram.com/reel/DcBx_I1iHZW/", "Instagram", true, false, "reel", "DcBx_I1iHZW", "", "https://www.instagram.com/reel/DcBx_I1iHZW/"),
        TrialCase("ig-09", "https://www.instagram.com/reel/DdcI4o0Prsz/", "Instagram", true, false, "reel", "DdcI4o0Prsz", "", "https://www.instagram.com/reel/DdcI4o0Prsz/"),
        TrialCase("ig-10", "https://instagram.com/p/Dg745GERLp5", "Instagram", true, false, "p", "Dg745GERLp5", "", "https://www.instagram.com/p/Dg745GERLp5/"),
        TrialCase("ig-11", "https://m.instagram.com/p/DhBKaFJpZRz/", "Instagram", true, false, "p", "DhBKaFJpZRz", "", "https://www.instagram.com/p/DhBKaFJpZRz/"),
        TrialCase("ig-12", "https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link", "Instagram", true, false, "p", "DgqSvVqn29N", "", "https://www.instagram.com/p/DgqSvVqn29N/"),
        TrialCase("ig-13", "https://www.instagram.com/reels/Dg745GERLp5", "Instagram", true, false, "reel", "Dg745GERLp5", "", "https://www.instagram.com/reel/Dg745GERLp5/"),
        TrialCase("ig-14", "https://www.instagram.com/p/Dg0iHhQK_Q9/", "Instagram", true, false, "p", "Dg0iHhQK_Q9", "", "https://www.instagram.com/p/Dg0iHhQK_Q9/"),
        TrialCase("ig-15", "https://www.instagram.com/p/Dgxk4mokeIg/", "Instagram", true, false, "p", "Dgxk4mokeIg", "", "https://www.instagram.com/p/Dgxk4mokeIg/"),
        TrialCase("yt-01", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "YouTube", false, true, "", "", "dQw4w9WgXcQ", ""),
        TrialCase("yt-02", "https://youtu.be/dQw4w9WgXcQ", "YouTube", false, true, "", "", "dQw4w9WgXcQ", ""),
        TrialCase("yt-03", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", "YouTube", false, true, "", "", "dQw4w9WgXcQ", ""),
        TrialCase("yt-04", "https://m.youtube.com/watch?v=dQw4w9WgXcQ", "YouTube", false, true, "", "", "dQw4w9WgXcQ", ""),
        TrialCase("yt-05", "https://www.youtube.com/embed/dQw4w9WgXcQ", "YouTube", false, true, "", "", "dQw4w9WgXcQ", ""),
        TrialCase("yt-06", "https://www.youtube.com/watch?v=jNQXAC9IVRw", "YouTube", false, true, "", "", "jNQXAC9IVRw", ""),
        TrialCase("yt-07", "https://youtu.be/jNQXAC9IVRw", "YouTube", false, true, "", "", "jNQXAC9IVRw", ""),
        TrialCase("yt-08", "https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PLbpi6ZahtOH6Blw3RGYpWkSByi_T7Rygb", "YouTube", false, true, "", "", "jNQXAC9IVRw", ""),
        TrialCase("yt-09", "https://www.youtube.com/shorts/aqz-KE-bpKQ", "YouTube", false, true, "", "", "aqz-KE-bpKQ", ""),
        TrialCase("yt-10", "https://www.youtube.com/watch?v=aqz-KE-bpKQ", "YouTube", false, true, "", "", "aqz-KE-bpKQ", ""),
        TrialCase("yt-11", "https://youtu.be/aqz-KE-bpKQ", "YouTube", false, true, "", "", "aqz-KE-bpKQ", ""),
        TrialCase("yt-12", "https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk", "YouTube", false, true, "", "", "kJQP7kiw5Fk", ""),
        TrialCase("yt-13", "https://www.youtube.com/live/kJQP7kiw5Fk", "YouTube", false, true, "", "", "kJQP7kiw5Fk", ""),
        TrialCase("yt-14", "https://www.youtube.com/watch?v=kJQP7kiw5Fk", "YouTube", false, true, "", "", "kJQP7kiw5Fk", ""),
        TrialCase("yt-15", "https://www.youtube.com/shorts/kJQP7kiw5Fk", "YouTube", false, true, "", "", "kJQP7kiw5Fk", ""),
    )

    @Test fun everyLinkOfTheCorpusIsRoutedTheWayTheCorpusSays() {
        var checked = 0
        for (case in CASES) {
            val identity = instagramPostIdentity(case.url)
            val video = youtubeVideoId(case.url)
            assertEquals(case.source, sourceName(case.url))
            assertEquals(case.isInstagram, identity != null)
            assertEquals(case.isYouTube, video != null)
            if (case.isInstagram) {
                assertEquals(case.route, identity?.first)
                assertEquals(case.code, identity?.second)
                assertEquals(case.canonical, canonicalUrl(case.url))
            } else {
                assertEquals(case.video, video)
            }
            checked++
        }
        assertEquals(30, checked)
    }

    @Test fun aShortLinkAndAPlainLinkLeadToTheSameVideo() {
        assertEquals(youtubeVideoId("https://youtu.be/dQw4w9WgXcQ"), youtubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(
            canonicalUrl("https://youtu.be/dQw4w9WgXcQ"),
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        )
    }

    @Test fun aVideoWithoutCookiesIsStillAVideoOfYouTube() {
        assertEquals("YouTube", sourceName("https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk"))
        assertEquals("kJQP7kiw5Fk", youtubeVideoId("https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk"))
    }

    @Test fun aTrackedLinkFetchesTheSameAddressAsAPlainOne() {
        assertEquals(
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link"),
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/"),
        )
        assertEquals(
            canonicalUrl("https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link"),
            "https://www.instagram.com/p/DgqSvVqn29N/",
        )
    }

    @Test fun theMobileHostAndThePlainHostAreTheSamePost() {
        assertEquals(
            instagramPostIdentity("https://m.instagram.com/p/DhBKaFJpZRz/")?.second,
            instagramPostIdentity("https://www.instagram.com/p/DhBKaFJpZRz/")?.second,
        )
    }
}
