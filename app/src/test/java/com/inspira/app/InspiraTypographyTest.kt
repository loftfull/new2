package com.inspira.app

import androidx.compose.ui.text.font.FontFamily
import com.inspira.app.ui.InspiraTypography
import org.junit.Assert.assertEquals
import org.junit.Test

class InspiraTypographyTest {
    @Test
    fun protectedReferenceFamilyIsExplicitAndInheritedByBaseStyle() {
        assertEquals(FontFamily.SansSerif, InspiraTypography.Family)
        assertEquals(InspiraTypography.Family, InspiraTypography.BaseStyle.fontFamily)
    }
}
