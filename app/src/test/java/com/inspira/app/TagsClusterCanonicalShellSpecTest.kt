package com.inspira.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.inspira.app.ui.TagsClusterCanonicalShellSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class TagsClusterCanonicalShellSpecTest {
    @Test
    fun clusterShellSpecMatchesAcceptedReferenceTokens() {
        assertEquals(101.dp, TagsClusterCanonicalShellSpec.height)
        assertEquals(9.dp, TagsClusterCanonicalShellSpec.radius)
        assertEquals(Color.White, TagsClusterCanonicalShellSpec.background)
        assertEquals(0.6.dp, TagsClusterCanonicalShellSpec.borderWidth)
        assertEquals(9.dp, TagsClusterCanonicalShellSpec.padding)
    }
}
