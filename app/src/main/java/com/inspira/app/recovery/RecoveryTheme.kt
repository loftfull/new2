package com.inspira.app.recovery

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object HubPalette {
    val Background = Color(0xFFF5F7FA)
    val Surface = Color.White
    val Ink = Color(0xFF172438)
    val Muted = Color(0xFF52647A)
    val Accent = Color(0xFF285BA5)
    val Border = Color(0xFFC5D0DC)
    val Selected = Color(0xFFDFEBFA)
    val Soft = Color(0xFFEAF0F7)
    val AccentSoft = Color(0xFFE7F2F1)
    val Success = Color(0xFF21765D)
    val Danger = Color(0xFFB42336)
}

internal object HubType {
    val SheetTitle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
    val PageTitle = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
    val Section = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val CardTitle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    val Body = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val Metadata = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val ReaderTitle = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold)
    val ReaderHeading = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    val ReaderBody = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
    val Navigation = Metadata.copy(fontWeight = FontWeight.Medium)
}

internal object HubDimensions {
    val TouchTarget = 48.dp
    val ActionHeight = 52.dp
    val FieldRadius = 12.dp
    val CardRadius = 14.dp
    val SheetRadius = 28.dp
    val PagePadding = 16.dp
    val ItemGap = 8.dp
    val SectionGap = 16.dp
    val SourceBadge = 28.dp
    val CatalogSourceBadge = 32.dp
}

private val RecoveryColors = lightColorScheme(
    primary = HubPalette.Accent,
    onPrimary = HubPalette.Surface,
    primaryContainer = HubPalette.Selected,
    onPrimaryContainer = HubPalette.Ink,
    inversePrimary = Color(0xFFB8D3FA),
    secondary = HubPalette.Muted,
    onSecondary = HubPalette.Surface,
    secondaryContainer = HubPalette.Soft,
    onSecondaryContainer = HubPalette.Ink,
    tertiary = HubPalette.Success,
    onTertiary = HubPalette.Surface,
    tertiaryContainer = HubPalette.AccentSoft,
    onTertiaryContainer = HubPalette.Ink,
    background = HubPalette.Background,
    onBackground = HubPalette.Ink,
    surface = HubPalette.Surface,
    onSurface = HubPalette.Ink,
    surfaceVariant = HubPalette.Soft,
    onSurfaceVariant = HubPalette.Muted,
    surfaceTint = HubPalette.Accent,
    inverseSurface = HubPalette.Ink,
    inverseOnSurface = HubPalette.Background,
    error = HubPalette.Danger,
    onError = HubPalette.Surface,
    errorContainer = Color(0xFFFFE8EA),
    onErrorContainer = Color(0xFF7D2831),
    outline = HubPalette.Muted,
    outlineVariant = HubPalette.Border,
    scrim = Color.Black,
    surfaceBright = HubPalette.Surface,
    surfaceContainer = HubPalette.Soft,
    surfaceContainerHigh = Color(0xFFE5EDF6),
    surfaceContainerHighest = HubPalette.Border,
    surfaceContainerLow = HubPalette.Background,
    surfaceContainerLowest = HubPalette.Surface,
    surfaceDim = Color(0xFFD3DFED),
    primaryFixed = HubPalette.Soft,
    primaryFixedDim = Color(0xFFD0DFF3),
    onPrimaryFixed = HubPalette.Ink,
    onPrimaryFixedVariant = Color(0xFF304E7B),
    secondaryFixed = HubPalette.Soft,
    secondaryFixedDim = HubPalette.Border,
    onSecondaryFixed = HubPalette.Ink,
    onSecondaryFixedVariant = Color(0xFF3C4D65),
    tertiaryFixed = HubPalette.AccentSoft,
    tertiaryFixedDim = Color(0xFFC3E3DD),
    onTertiaryFixed = HubPalette.Ink,
    onTertiaryFixedVariant = Color(0xFF175F55),
)

@Composable
internal fun RecoveryTheme(content: @Composable () -> Unit) {
    val defaults = androidx.compose.material3.Typography()
    MaterialTheme(colorScheme = RecoveryColors, typography = defaults.copy(
        headlineSmall = HubType.PageTitle,
        titleLarge = HubType.SheetTitle,
        titleMedium = HubType.CardTitle,
        bodyMedium = HubType.Body,
        bodySmall = HubType.Metadata,
        labelMedium = HubType.Navigation,
    ), content = content)
}
