package com.inspira.app.ui

import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Reference-derived Home tokens for the locked 768x1480 capture profile.
 * Values are measured from design/reference/measurement/topics-home.json and
 * may only be changed in response to canonical reference/diff evidence.
 */
object InspiraColors {
    val Background = Color(0xFFFDFDFF)
    val TextPrimary = Color(0xFF11182A)
    val TextSecondary = Color(0xFF5F7197)
    val Accent = Color(0xFF5C4DF2)
    val AccentSoft = Color(0xFFF1F0FF)
    val Border = Color(0xFFE4E8F1)
    val TagSurface = Color(0xFFF2F5FD)
    val Teal = Color(0xFF1FA99A)
}

object InspiraSpacing {
    val ScreenHorizontal = 14.dp
    val ScreenTop = 14.dp
    val HeaderToBanner = 16.dp
    val Section = 16.dp
    val HeaderToGrid = 10.dp
    val CardGap = 5.dp
    val BeforeSaved = 20.dp
    val Small = 5.dp
}

object InspiraSize {
    val ShareBannerHeight = 50.dp
    val ShareIcon = 32.dp
    val TopicCardHeight = 46.dp
    val SavedMediaHeight = 112.dp
    val BottomNavigationHeight = 44.dp
    val BottomNavigationIcon = 19.dp
}

object InspiraRadii {
    val Banner = 9.dp
    val TopicCard = 7.dp
    val MediaCard = 7.dp
    val Chip = 4.dp
}

/**
 * Explicit typography family for the locked Android 35 visual fixture.
 *
 * This removes implicit framework/default-family drift from protected screens.
 * The current family is the platform sans-serif family used by the accepted
 * Android reference profile. A bundled byte-locked font can replace this token
 * later without touching screen geometry once exact binary transport is proven.
 */
object InspiraTypography {
    val Family: FontFamily = FontFamily.SansSerif
    val BaseStyle: TextStyle = TextStyle(fontFamily = Family)
}

@Composable
fun InspiraTypographyScope(content: @Composable () -> Unit) {
    ProvideTextStyle(value = InspiraTypography.BaseStyle, content = content)
}

object InspiraType {
    val ScreenTitle = 21.sp
    val SectionTitle = 18.sp
    val TopicTitle = 13.sp
    val Body = 13.sp
    val Caption = 11.sp
    val SavedTitle = 12.5.sp
    val Tag = 9.5.sp
    val Footer = 10.sp
    val BottomNav = 12.sp
    val BannerTitle = 14.sp
    val BannerBody = 11.5.sp
}
