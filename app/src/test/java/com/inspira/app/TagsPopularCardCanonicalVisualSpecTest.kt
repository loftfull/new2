package com.inspira.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.ui.TagsPopularCardCanonicalSpec
import org.junit.Assert.assertEquals
import org.junit.Test

class TagsPopularCardCanonicalVisualSpecTest {
    @Test
    fun popularTagCardSpecMatchesAcceptedReferenceTokens() {
        assertEquals(40.dp, TagsPopularCardCanonicalSpec.height)
        assertEquals(10.dp, TagsPopularCardCanonicalSpec.radius)
        assertEquals(Color(0xFFF3F1FF), TagsPopularCardCanonicalSpec.selectedBackground)
        assertEquals(Color.White, TagsPopularCardCanonicalSpec.unselectedBackground)
        assertEquals(1.dp, TagsPopularCardCanonicalSpec.selectedBorderWidth)
        assertEquals(0.6.dp, TagsPopularCardCanonicalSpec.unselectedBorderWidth)
        assertEquals(Color(0xFF7767FF), TagsPopularCardCanonicalSpec.selectedBorderColor)
        assertEquals(Color(0xFF4937E9), TagsPopularCardCanonicalSpec.selectedTextColor)
        assertEquals(12.dp, TagsPopularCardCanonicalSpec.horizontalPadding)
        assertEquals(7.dp, TagsPopularCardCanonicalSpec.verticalPadding)
        assertEquals(11.5.sp, TagsPopularCardCanonicalSpec.titleSize)
        assertEquals(10.sp, TagsPopularCardCanonicalSpec.countSize)
    }
}
