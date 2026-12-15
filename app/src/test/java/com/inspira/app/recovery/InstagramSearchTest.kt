package com.inspira.app.recovery

import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class InstagramSearchTest {
    @Test fun keywordsPreserveUnicodeAndKeepTheQueryInOneParameter() {
        val query = "нейросети & дизайн? #идеи"
        val actions = instagramSearchActions(query)
        assertEquals(listOf(InstagramSearchKind.KEYWORDS, InstagramSearchKind.PUBLIC_INDEX), actions.map { it.kind })
        val address = URI(actions.first().url)
        assertEquals("www.instagram.com", address.host)
        assertEquals("/explore/search/keyword/", address.path)
        assertEquals(query, URLDecoder.decode(address.rawQuery.substringAfter("q="), "UTF-8"))
        assertFalse(address.rawQuery.contains('&'))
        assertNull(address.fragment)
    }

    @Test fun explicitHashtagRanksTheExactTagBeforeKeywordSearch() {
        val actions = instagramSearchActions("  #Нейросети  ")
        assertEquals(listOf(InstagramSearchKind.HASHTAG, InstagramSearchKind.KEYWORDS, InstagramSearchKind.PUBLIC_INDEX), actions.map { it.kind })
        assertEquals("/explore/tags/Нейросети/", URI(actions.first().url).path)
        assertEquals("Нейросети", URLDecoder.decode(URI(actions[1].url).rawQuery.substringAfter("q="), "UTF-8"))
    }

    @Test fun plainWordRanksKeywordsFirstAndPhraseDoesNotInventAHashtag() {
        assertEquals(listOf(InstagramSearchKind.KEYWORDS, InstagramSearchKind.HASHTAG, InstagramSearchKind.PUBLIC_INDEX),
            instagramSearchActions("дизайн").map { it.kind })
        assertEquals(listOf(InstagramSearchKind.KEYWORDS, InstagramSearchKind.PUBLIC_INDEX), instagramSearchActions("дизайн интерьера").map { it.kind })
    }

    @Test fun indexedFallbackScopesPostsAndReelsAndQuotesThePhrase() {
        val action = instagramSearchActions("нейросети для работы").last()
        assertEquals(InstagramSearchKind.PUBLIC_INDEX, action.kind)
        val address = URI(action.url)
        assertEquals("www.google.com", address.host)
        assertEquals("(site:instagram.com/p/ OR site:instagram.com/reel/) \"нейросети для работы\"",
            URLDecoder.decode(address.rawQuery.substringAfter("q="), "UTF-8"))
    }

    @Test fun directPublicationIsAnOpenOrImportTargetRatherThanAQuery() {
        val actions = instagramSearchActions("https://www.instagram.com/author/reels/Clip_123/?igsh=tracking#fragment")
        assertEquals(InstagramSearchKind.PUBLICATION, actions.single().kind)
        assertEquals("https://www.instagram.com/reel/Clip_123/", actions.single().url)
    }

    @Test fun urlsThatAreNotPublicInstagramPostsAreNotSentAsSearchTerms() {
        for (value in listOf("https://private.example.com/document?token=secret", "https://www.instagram.com/direct/inbox/",
            "https://user:secret@www.instagram.com/p/Post/", "https://www.instagram.com:444/p/Post/",
            "ftp://www.instagram.com/p/Post/", "https://evilinstagram.com/p/Post/", "content://private/file")) {
            assertTrue(value, instagramSearchActions(value).isEmpty())
        }
    }

    @Test fun emptyOrBareHashtagHasNoOutboundAction() {
        for (value in listOf("", "   ", "#", "###")) assertTrue(instagramSearchActions(value).isEmpty())
    }
}
