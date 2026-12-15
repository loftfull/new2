package com.inspira.app

import com.inspira.app.ui.SearchPostCanonicalShellSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPostCanonicalShellSpecTest {
    @Test
    fun shellTokensMatchAcceptedReference() {
        assertEquals(8f, SearchPostCanonicalShellSpec.radius.value, 0f)
        assertEquals(0.5f, SearchPostCanonicalShellSpec.borderWidth.value, 0f)
        assertEquals(101.5f, SearchPostCanonicalShellSpec.mediaWidth.value, 0f)
        assertEquals(7f, SearchPostCanonicalShellSpec.contentPadding.value, 0f)
    }
}
