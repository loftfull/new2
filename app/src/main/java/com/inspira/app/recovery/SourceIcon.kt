package com.inspira.app.recovery

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.key as keyedContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.inspira.app.R
import java.io.File
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SourceSquircle = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(w * .5f, 0f)
    cubicTo(w * .9f, 0f, w, h * .1f, w, h * .5f)
    cubicTo(w, h * .9f, w * .9f, h, w * .5f, h)
    cubicTo(w * .1f, h, 0f, h * .9f, 0f, h * .5f)
    cubicTo(0f, h * .1f, w * .1f, 0f, w * .5f, 0f)
    close()
}

internal val SourceIconShape.badgeShape
    get() = when (this) {
        SourceIconShape.ROUND -> CircleShape
        SourceIconShape.ROUNDED_SQUARE -> RoundedCornerShape(22)
        SourceIconShape.SQUIRCLE -> SourceSquircle
    }

internal enum class SourceBrand { Instagram, YouTube, Telegram, Pinterest, VC, VK, X }

internal fun sourceBrand(key: String, url: String? = null): SourceBrand? {
    val host = (url?.let { runCatching { URI(it).host }.getOrNull() }
        ?: key.takeIf { it.startsWith("web:") }?.removePrefix("web:")).orEmpty()
        .lowercase(Locale.ROOT).trimEnd('.').removePrefix("www.")
    fun hostIs(domain: String) = host == domain || host.endsWith(".$domain")
    return when {
        key == "Instagram" || hostIs("instagram.com") -> SourceBrand.Instagram
        key == "YouTube" || hostIs("youtube.com") || hostIs("youtu.be") || hostIs("youtube-nocookie.com") -> SourceBrand.YouTube
        key == "Telegram" || hostIs("t.me") || hostIs("telegram.me") || hostIs("telegram.org") -> SourceBrand.Telegram
        key == "Pinterest" || hostIs("pinterest.com") || hostIs("pinterest.ru") || hostIs("pin.it") -> SourceBrand.Pinterest
        key == "VC" || hostIs("vc.ru") -> SourceBrand.VC
        key == "VK" || hostIs("vk.com") || hostIs("vk.ru") -> SourceBrand.VK
        key == "X" || xHost(host) -> SourceBrand.X
        else -> null
    }
}

private data class OrbitBrandArtwork(
    @param:DrawableRes val icon: Int,
    val color: Color,
    val size: Dp = 24.dp,
    @param:DrawableRes val activeIcon: Int = icon,
    val keepColorOnActive: Boolean = false,
)

private val orbitBrandArtwork = mapOf(
    "Instagram" to OrbitBrandArtwork(R.drawable.ic_orbit_source_instagram, Color(0xFFFF0069), 22.dp),
    "YouTube" to OrbitBrandArtwork(R.drawable.ic_orbit_source_youtube, Color(0xFFFF0000), 28.dp),
    "Pinterest" to OrbitBrandArtwork(R.drawable.ic_orbit_source_pinterest, Color(0xFFBD081C), 23.dp),
    "X" to OrbitBrandArtwork(R.drawable.ic_orbit_source_x, Color.Black, 21.dp),
    "VK" to OrbitBrandArtwork(R.drawable.ic_orbit_source_vk, Color(0xFF0077FF), 26.dp),
    "Telegram" to OrbitBrandArtwork(R.drawable.ic_orbit_source_telegram, Color(0xFF26A5E4)),
    "GitHub" to OrbitBrandArtwork(R.drawable.ic_orbit_source_github, Color.Black),
    "Reddit" to OrbitBrandArtwork(R.drawable.ic_orbit_source_reddit, Color(0xFFFF4500), keepColorOnActive = true),
    "Дзен" to OrbitBrandArtwork(R.drawable.ic_orbit_source_dzen_dark, Color(0xFF202022), 22.dp,
        activeIcon = R.drawable.ic_orbit_source_dzen_light),
    "MAX" to OrbitBrandArtwork(R.drawable.ic_orbit_source_max, Color.Black),
)

internal fun hasOrbitBrandArtwork(key: String): Boolean = key in orbitBrandArtwork

private fun orbitIconContrast(color: Color, fill: Color): Float {
    val foreground = color.luminance() + .05f
    val background = fill.luminance() + .05f
    return maxOf(foreground, background) / minOf(foreground, background)
}

/** Artwork only. The parent supplies the target, source name and selection semantics. */
@Composable
internal fun OrbitSourceBadge(key: String, active: Boolean, shape: SourceIconShape, modifier: Modifier = Modifier) {
    val artwork = orbitBrandArtwork[key]
    val color = artwork?.color ?: HubPalette.Accent
    val selection by animateFloatAsState(if (active) 1f else 0f, tween(150), label = "Источник")
    val fill = lerp(HubPalette.Surface, color, selection)
    val whiteContrast = orbitIconContrast(Color.White, fill)
    val brandContrast = orbitIconContrast(color, fill)
    val ink = when {
        selection == 0f -> color
        selection == 1f -> Color.White
        brandContrast >= 3f && brandContrast >= whiteContrast -> color
        whiteContrast >= 3f && whiteContrast >= orbitIconContrast(Color.Black, fill) -> Color.White
        artwork?.activeIcon != artwork?.icon -> color
        else -> Color.Black
    }
    Box(modifier.testTag("orbit-source-badge-$key"), contentAlignment = Alignment.Center) {
        val shapeTag = when (shape) {
            SourceIconShape.ROUND -> "source-round-$key"
            SourceIconShape.ROUNDED_SQUARE -> "source-square-$key"
            SourceIconShape.SQUIRCLE -> "source-squircle-$key"
        }
        Box(Modifier.fillMaxSize().clip(shape.badgeShape).background(fill).testTag(shapeTag),
            contentAlignment = Alignment.Center) {
            if (artwork != null) {
                // Preserve Reddit OrangeRed and a separate neutral surface for the mark in both states.
                val logoBackground = if (artwork.keepColorOnActive) Modifier.background(Color.White, RoundedCornerShape(7.dp)) else Modifier
                val resource = if (ink == Color.White) artwork.activeIcon else artwork.icon
                Image(painterResource(resource), contentDescription = null,
                    modifier = Modifier.size(artwork.size).then(logoBackground),
                    colorFilter = when {
                        artwork.activeIcon != artwork.icon -> null
                        artwork.keepColorOnActive -> ColorFilter.tint(color)
                        else -> ColorFilter.tint(ink)
                    })
            } else {
                OrbitFallbackArtwork(key, ink)
            }
        }
    }
}

@Composable
private fun OrbitFallbackArtwork(key: String, ink: Color) {
    val cacheKey = orbitSourceIconCacheKey(key)
    val context = LocalContext.current.applicationContext
    val cache = remember(context) { SourceIconCache(context) }
    val revision by sourceIconCacheRevision.collectAsState()
    val cached by keyedContent(cacheKey, revision) {
        produceState<File?>(null) {
            value = withContext(Dispatchers.IO) { cache.cachedIcon(cacheKey) }
        }
    }
    val icon = when (key) {
        "Файлы" -> "folder"
        "Internet" -> "link"
        else -> null
    }
    when {
        cached != null -> LocalPicture(cached, "", Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)), fit = true, target = 48)
        icon != null -> Glyph(icon, ink, 22.dp)
        else -> {
            val initial = catalogSourceLabel(key).firstOrNull(Char::isLetterOrDigit)?.uppercaseChar()
            val lettering = with(LocalDensity.current) { 16.dp.toSp() }
            if (initial == null) Glyph("link", ink, 22.dp)
            else Text(initial.toString(), color = ink, fontSize = lettering, lineHeight = lettering,
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

/** Labels and filter semantics stay on the parent. Reading this icon never performs networking. */
@Composable
internal fun SourceIcon(key: String, modifier: Modifier = Modifier.size(16.dp), originUrl: String? = null,
    accessibilityLabel: String? = null, monochrome: Boolean = true,
    shape: SourceIconShape? = null,
) {
    val context = LocalContext.current.applicationContext
    val brand = remember(key, originUrl) { sourceBrand(key, originUrl) }
    val max = key == "MAX"
    val cache = remember(context) { SourceIconCache(context) }
    val revision by sourceIconCacheRevision.collectAsState()
    val cached by keyedContent(key, originUrl, revision, brand) {
        produceState<File?>(null) {
            if (brand == null && !max) value = withContext(Dispatchers.IO) { cache.cachedIcon(key, originUrl) }
        }
    }
    Box(Modifier.testTag("source-icon-$key").then(modifier).clearAndSetSemantics {
        accessibilityLabel?.let { contentDescription = it }
    }, contentAlignment = Alignment.Center) {
        when {
            max -> Box(Modifier.fillMaxSize().clip(shape?.badgeShape ?: RoundedCornerShape(24))
                .background(if (monochrome) Color.Black else HubPalette.Accent), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_orbit_source_max), null,
                    Modifier.fillMaxSize(.74f))
            }
            shape != null -> SourceBadgeArtwork(key, brand, cached, monochrome, shape)
            brand == SourceBrand.VC || brand == SourceBrand.VK || brand == SourceBrand.X -> {
                Box(Modifier.fillMaxSize().background(if (!monochrome && brand == SourceBrand.VK) Color(0xFF1677FF) else Color.Black,
                    RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
                    val lettering = with(LocalDensity.current) { 10.dp.toSp() }
                    Text(when (brand) { SourceBrand.VK -> "VK"; SourceBrand.X -> "X"; else -> "vc" }, color = Color.White,
                        fontSize = lettering, lineHeight = lettering, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false)
                }
            }
            brand != null -> SourceBrandGlyph(brand, Modifier.fillMaxSize(), monochrome)
            cached != null -> LocalPicture(cached, "", Modifier.fillMaxSize().clip(RoundedCornerShape(3.dp)), target = 32,
                colorFilter = if (monochrome) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null)
            key.startsWith("web:") -> {
                val host = key.removePrefix("web:")
                val palette = TopicColor.entries[(host.hashCode() and Int.MAX_VALUE) % TopicColor.entries.size]
                Box(Modifier.fillMaxSize().background(if (monochrome) Color(0xFFEEEEEE) else palette.surface, RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
                    val lettering = with(LocalDensity.current) { 10.dp.toSp() }
                    Text(host.firstOrNull()?.uppercase().orEmpty(), color = if (monochrome) Color.Black else palette.ink,
                        fontSize = lettering, lineHeight = lettering, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false)
                }
            }
            else -> SourceFallbackGlyph(key, Modifier.fillMaxSize(), monochrome)
        }
    }
}

@Composable
private fun SourceBadgeArtwork(key: String, brand: SourceBrand?, cached: File?, monochrome: Boolean, shape: SourceIconShape) {
    val round = shape == SourceIconShape.ROUND
    val outline = shape.badgeShape
    val background = when {
        monochrome && brand != null -> Color.Black
        brand == SourceBrand.Instagram -> Color(0xFFE94677)
        brand == SourceBrand.YouTube -> Color(0xFFFF0033)
        brand == SourceBrand.Telegram -> Color(0xFF249BD7)
        brand == SourceBrand.Pinterest -> Color(0xFFE60023)
        brand == SourceBrand.VK -> Color(0xFF1677FF)
        brand != null -> Color.Black
        else -> TopicColor.entries[key.hashCode().mod(TopicColor.entries.size)].surface
    }
    Box(Modifier.fillMaxSize().clip(outline).background(background)
        .testTag(when (shape) {
            SourceIconShape.ROUND -> "source-round-$key"
            SourceIconShape.ROUNDED_SQUARE -> "source-square-$key"
            SourceIconShape.SQUIRCLE -> "source-squircle-$key"
        }),
        contentAlignment = Alignment.Center) {
        when {
            brand == SourceBrand.Instagram || brand == SourceBrand.Telegram ||
                brand == SourceBrand.YouTube || brand == SourceBrand.Pinterest ->
                SourceBrandGlyph(brand, Modifier.fillMaxSize(), monochrome, badge = shape)
            brand != null || (key.startsWith("web:") && cached == null) -> {
                if (brand == SourceBrand.X) {
                    Canvas(Modifier.fillMaxSize()) {
                        val s = size.minDimension
                        drawPath(Path().apply {
                            moveTo(s * .21f, s * .21f); lineTo(s * .36f, s * .21f)
                            lineTo(s * .79f, s * .79f); lineTo(s * .64f, s * .79f)
                            close()
                        }, Color.White)
                        drawPath(Path().apply {
                            moveTo(s * .29f, s * .25f); lineTo(s * .34f, s * .25f)
                            lineTo(s * .71f, s * .75f); lineTo(s * .66f, s * .75f)
                            close()
                        }, background)
                        drawLine(Color.White, Offset(s * .72f, s * .22f), Offset(s * .27f, s * .78f), s * .046f)
                    }
                } else {
                    val label = when (brand) {
                        SourceBrand.VK -> "VK"
                        SourceBrand.VC -> "vc"
                        else -> catalogSourceLabel(key).firstOrNull()?.uppercase().orEmpty()
                    }
                    val lettering = with(LocalDensity.current) { 13.dp.toSp() }
                    Text(label, color = if (brand == null) HubPalette.Ink else Color.White,
                        fontSize = lettering, lineHeight = lettering, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
            }
            cached != null -> LocalPicture(cached, "", Modifier.fillMaxSize(), target = 48)
            else -> SourceFallbackGlyph(key, Modifier.fillMaxSize(.65f), monochrome)
        }
    }
}

/** Small program marks are drawn locally; no tracking/remote brand image service is involved. */
@Composable
private fun SourceBrandGlyph(
    brand: SourceBrand, modifier: Modifier, monochrome: Boolean, badge: SourceIconShape? = null,
) {
    Canvas(modifier) {
        val s = size.minDimension
        when (brand) {
            SourceBrand.Instagram -> {
                val gradient = Brush.linearGradient(listOf(Color(0xFFFFB843), Color(0xFFF34262), Color(0xFF8047C2)))
                when {
                    badge != null && !monochrome -> drawRect(gradient)
                    badge != null -> Unit
                    monochrome -> drawRoundRect(Color.Black, cornerRadius = CornerRadius(s * .26f))
                    else -> drawRoundRect(gradient, cornerRadius = CornerRadius(s * .26f))
                }
                val inset = if (badge != null) .24f else .20f
                val stroke = Stroke(s * if (badge != null) .065f else .075f)
                drawRoundRect(Color.White, Offset(s * inset, s * inset), Size(s * (1 - 2 * inset), s * (1 - 2 * inset)),
                    CornerRadius(s * if (badge != null) .15f else .17f), style = stroke)
                drawCircle(Color.White, s * if (badge != null) .13f else .15f, center, style = stroke)
                val dot = if (badge != null) .65f else .70f
                drawCircle(Color.White, s * if (badge != null) .039f else .045f, Offset(s * dot, s * (1 - dot)))
            }
            SourceBrand.YouTube -> {
                if (badge == null) drawRoundRect(if (monochrome) Color.Black else Color(0xFFFF0033),
                    Offset(0f, s * .14f), Size(s, s * .72f), CornerRadius(s * .19f))
                drawPath(Path().apply {
                    if (badge == null) {
                        moveTo(s * .41f, s * .32f); lineTo(s * .72f, s * .50f); lineTo(s * .41f, s * .68f)
                    } else {
                        moveTo(s * .33f, s * .26f); lineTo(s * .76f, s * .50f); lineTo(s * .33f, s * .74f)
                    }
                    close()
                }, Color.White)
            }
            SourceBrand.Telegram -> {
                if (badge == null) drawCircle(if (monochrome) Color.Black else Color(0xFF249BD7), s / 2, center)
                drawPath(Path().apply { moveTo(s * .16f, s * .47f); lineTo(s * .82f, s * .23f)
                    lineTo(s * .70f, s * .79f); lineTo(s * .49f, s * .60f); lineTo(s * .38f, s * .72f)
                    lineTo(s * .40f, s * .54f); close() }, Color.White)
                drawLine(if (monochrome) Color.Black else Color(0xFF249BD7), Offset(s * .41f, s * .55f), Offset(s * .68f, s * .35f), s * .04f)
            }
            SourceBrand.Pinterest -> {
                if (badge == null) drawCircle(if (monochrome) Color.Black else Color(0xFFE60023), s / 2, center)
                drawLine(Color.White, Offset(s * .40f, s * .84f), Offset(s * .51f, s * .35f), s * .115f)
                drawArc(Color.White, 150f, 320f, false, Offset(s * .30f, s * .20f), Size(s * .43f, s * .47f),
                    style = Stroke(s * .10f))
            }
            else -> Unit
        }
    }
}

@Composable
private fun SourceFallbackGlyph(key: String, modifier: Modifier, monochrome: Boolean) {
    if (key.startsWith("web:")) {
        val labels = catalogSourceLabel(key).split('.')
        val initial = labels.firstOrNull()?.firstOrNull(Char::isLetterOrDigit)?.uppercaseChar()
        if (initial != null) {
            val (background, ink) = when (key.hashCode().mod(4)) {
                0 -> Color(0xFFE5EDF9) to Color(0xFF234B80)
                1 -> Color(0xFFE2F2EE) to Color(0xFF254F47)
                2 -> Color(0xFFF6EBDC) to Color(0xFF6A4624)
                else -> Color(0xFFF2E7F5) to Color(0xFF655079)
            }
            Box(modifier.background(background, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                val size = with(LocalDensity.current) { 10.dp.toSp() }
                Text(initial.toString(), color = ink, fontWeight = FontWeight.SemiBold, fontSize = size, lineHeight = size)
            }
            return
        }
    }
    Canvas(modifier) {
        val s = size.minDimension
        val color = if (monochrome) Color.Black else HubPalette.Muted
        val stroke = Stroke(s * .085f)
        when (key) {
            ALL_CATALOG_SOURCES -> for (y in 0..1) for (x in 0..1) {
                drawRoundRect(color, Offset(s * (.10f + x * .45f), s * (.10f + y * .45f)),
                    Size(s * .32f, s * .32f), CornerRadius(s * .06f), style = stroke)
            }
            "Файлы" -> {
                drawPath(Path().apply { moveTo(s * .10f, s * .22f); lineTo(s * .40f, s * .22f)
                    lineTo(s * .50f, s * .35f); lineTo(s * .90f, s * .35f); lineTo(s * .90f, s * .83f)
                    lineTo(s * .10f, s * .83f); close() }, color, style = stroke)
            }
            else -> {
                drawCircle(color, s * .40f, center, style = stroke)
                drawOval(color, Offset(s * .30f, s * .10f), Size(s * .40f, s * .80f), style = stroke)
                drawLine(color, Offset(s * .10f, s * .50f), Offset(s * .90f, s * .50f), s * .075f)
            }
        }
    }
}

/** Keep a long-press name inside the window even when a source rail touches its top edge. */
internal fun sourceTooltipPosition(anchor: androidx.compose.ui.unit.IntRect,
    window: androidx.compose.ui.unit.IntSize, popup: androidx.compose.ui.unit.IntSize,
    gap: Int): androidx.compose.ui.unit.IntOffset {
    val left = (anchor.left + (anchor.width - popup.width) / 2)
        .coerceIn(0, (window.width - popup.width).coerceAtLeast(0))
    val above = anchor.top - popup.height - gap
    val top = (if (above >= 0) above else anchor.bottom + gap)
        .coerceIn(0, (window.height - popup.height).coerceAtLeast(0))
    return androidx.compose.ui.unit.IntOffset(left, top)
}

/** Same source line for catalog, search and grouped collection tiles. No source URL path is displayed. */
@Composable
internal fun SourceMetadataLine(key: String, name: String, url: String?, modifier: Modifier = Modifier,
    accessibilityLabel: String = name, contentTag: String? = null, contextParts: List<String> = emptyList(),
    trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        SourceIcon(key, Modifier.size(14.dp).then(contentTag?.let { Modifier.testTag("material-source-$it") } ?: Modifier),
            originUrl = url, accessibilityLabel = accessibilityLabel, monochrome = true)
        BoxWithConstraints(Modifier.weight(1f)) {
            val measurer = rememberTextMeasurer()
            val style = HubType.Metadata
            val pixels = with(LocalDensity.current) { maxWidth.roundToPx() }
            val label = remember(name, contextParts, pixels, style, measurer) {
                fitSourceMetadata(name, contextParts, pixels) { text ->
                    measurer.measure(text, style = style, softWrap = false, maxLines = 1).size.width
                }
            }
            Text(label, contentTag?.let { Modifier.testTag("material-source-name-$it") } ?: Modifier,
                style = style, color = HubPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}
