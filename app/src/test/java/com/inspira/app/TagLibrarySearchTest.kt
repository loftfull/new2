package com.inspira.app

import com.inspira.app.data.TagLibraryIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class TagLibrarySearchTest {
    @Test
    fun blankQueryPreservesFullDeterministicSummaryOrder() {
        assertEquals(
            TagLibraryIndex.summaries(),
            TagLibraryIndex.searchSummaries(""),
        )
    }

    @Test
    fun searchAcceptsHashPrefixAndMatchesCaseInsensitively() {
        assertEquals(
            listOf("#дизайн"),
            TagLibraryIndex.searchSummaries("#ДИЗАЙН").map { it.tag },
        )
    }

    @Test
    fun partialQueryFiltersExistingTagIndexWithoutFabricatingTags() {
        assertEquals(
            listOf("#путешествия"),
            TagLibraryIndex.searchSummaries("путеш").map { it.tag },
        )
    }

    @Test
    fun unknownQueryReturnsEmptyResults() {
        assertEquals(emptyList<String>(), TagLibraryIndex.searchSummaries("zzzz").map { it.tag })
    }
}
