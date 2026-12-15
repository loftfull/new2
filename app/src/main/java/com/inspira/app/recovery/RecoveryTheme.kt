package com.inspira.app.recovery

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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

/**
 * Deterministic production typography.
 *
 * The fidelity harness locks the family explicitly (InspiraTypography) so rendered
 * evidence does not depend on whatever font the device or the test runtime provides.
 * Production needs the same lock: an implicit font family makes text metrics - and
 * therefore row heights and truncation - device-dependent.
 */
internal object HubFont {
    val Family: FontFamily = FontFamily.SansSerif
}

internal object HubType {
    val Section = TextStyle(fontFamily = HubFont.Family, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val CardTitle = TextStyle(fontFamily = HubFont.Family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    val Body = TextStyle(fontFamily = HubFont.Family, fontSize = 14.sp, lineHeight = 20.sp)
    val Metadata = TextStyle(fontFamily = HubFont.Family, fontSize = 12.sp, lineHeight = 16.sp)
    val Navigation = Metadata.copy(fontWeight = FontWeight.Medium)
}

internal object HubDimensions {
    val TouchTarget = 48.dp
    val SourceBadge = 28.dp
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

private val RecoveryTypography = Typography(
    titleLarge = TextStyle(fontFamily = HubFont.Family, fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = HubFont.Family, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = HubFont.Family, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = HubFont.Family, fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = TextStyle(fontFamily = HubFont.Family, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = HubFont.Family, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = HubFont.Family, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = HubFont.Family, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = HubFont.Family, fontSize = 11.sp, lineHeight = 16.sp),
)

@Composable
internal fun RecoveryTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = RecoveryColors, typography = RecoveryTypography, content = content)
}
