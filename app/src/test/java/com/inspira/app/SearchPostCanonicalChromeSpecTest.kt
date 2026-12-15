package com.inspira.app

import com.inspira.app.ui.SearchPostCanonicalChromeSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPostCanonicalChromeSpecTest {
    @Test
    fun chromeTokensMatchAcceptedReference() {
        assertEquals(11f, SearchPostCanonicalChromeSpec.titleSize.value, 0f)
        assertEquals(13f, SearchPostCanonicalChromeSpec.titleLineHeight.value, 0f)
        assertEquals(18f, SearchPostCanonicalChromeSpec.bookmarkSize.value, 0f)
        assertEquals(9.5f, SearchPostCanonicalChromeSpec.savedHeartSize.value, 0f)
        assertEquals(9.5f, SearchPostCanonicalChromeSpec.savedTextSize.value, 0f)
        assertEquals(15f, SearchPostCanonicalChromeSpec.overflowSize.value, 0f)
    }
}
