package com.inspira.app.recovery

import org.json.JSONArray
import java.net.URI
import java.util.Locale

internal const val ALL_CATALOG_SOURCES = "Все"
private const val WEBSITE_PREFIX = "web:"
private const val PINTEREST_SOURCE = "Pinterest"
internal val defaultCatalogPins = listOf("Instagram", "YouTube", PINTEREST_SOURCE, "X", "VK")
internal const val CatalogPinLimit = 5

private val additionalSiteDomains = mapOf(
    "GitHub" to setOf("github.com"),
    "Reddit" to setOf("reddit.com", "redd.it"),
    "Дзен" to setOf("dzen.ru", "zen.yandex.ru"),
    "Smart-lab" to setOf("smart-lab.ru"),
)
private val pinterestDomains = setOf(
    "pin.it", "pinterest.com", "pinterest.ru", "pinterest.co.uk", "pinterest.ca", "pinterest.de",
    "pinterest.fr", "pinterest.es", "pinterest.it", "pinterest.pt", "pinterest.at", "pinterest.ch",
    "pinterest.dk", "pinterest.se", "pinterest.no", "pinterest.nz", "pinterest.jp", "pinterest.kr",
    "pinterest.com.au", "pinterest.com.mx", "pinterest.com.br", "pinterest.co.kr", "pinterest.ie",
)

private fun String.inDomain(domain: String): Boolean = this == domain || endsWith(".$domain")

internal data class CatalogSource(val key: String, val count: Int)

internal fun catalogSourceKey(url: String): String {
    val host = runCatching { URI(url.trim()).host.orEmpty() }.getOrDefault("")
        .lowercase(Locale.ROOT).trimEnd('.').removePrefix("www.")
    if (host.isBlank()) return "Файлы"
    val provider = sourceName("https://$host")
    if (provider != "Internet") return provider
    if (host.inDomain("youtube-nocookie.com")) return "YouTube"
    if (pinterestDomains.any(host::inDomain)) return PINTEREST_SOURCE
    return additionalSiteDomains.entries.firstOrNull { (_, domains) -> domains.any(host::inDomain) }?.key
        ?: "$WEBSITE_PREFIX$host"
}

internal fun LibraryEntry.catalogSourceKey(): String = catalogSourceKey(url)

internal fun catalogSourceLabel(key: String): String = when (key) {
    "Internet" -> "Сайты"
    "VC" -> "VC.ru"
    else -> key.removePrefix(WEBSITE_PREFIX)
}

internal fun matchesCatalogSource(entry: LibraryEntry, key: String): Boolean = matchesCatalogSourceKey(entry.catalogSourceKey(), key)

private fun matchesCatalogSourceKey(source: String, key: String): Boolean = when (key) {
    ALL_CATALOG_SOURCES -> true
    "Internet" -> isWebsiteSource(source)
    else -> source == key || key.startsWith(WEBSITE_PREFIX) && source == catalogSourceKey("https://${key.removePrefix(WEBSITE_PREFIX)}")
}

internal fun matchesSelectedCatalogSources(entry: LibraryEntry, selection: List<String>): Boolean {
    if (selection.isEmpty()) return true
    val source = entry.catalogSourceKey()
    return selection.any { matchesCatalogSourceKey(source, it) }
}

internal fun toggleCatalogSource(selection: List<String>, key: String): List<String> =
    if (key == ALL_CATALOG_SOURCES || selection.lastOrNull() == key) emptyList() else listOf(key)

private fun isWebsiteSource(key: String): Boolean =
    key.startsWith(WEBSITE_PREFIX) || key == PINTEREST_SOURCE || key in additionalSiteDomains

/** Availability is profile-wide. Counts may change with context without renumbering the dock. */
internal fun orbitCatalogSources(entries: List<LibraryEntry>): List<CatalogSource> =
    catalogSources(entries).filter { it.key != ALL_CATALOG_SOURCES && it.count > 0 }
        .sortedWith(compareBy<CatalogSource> { catalogSourceLabel(it.key).lowercase(Locale.ROOT) }.thenBy { it.key })

internal fun orbitDockSources(sources: List<CatalogSource>, pinned: List<String>, selected: String?): List<CatalogSource> {
    val counts = sources.associateBy(CatalogSource::key)
    return (pinned + listOfNotNull(selected)).distinct().map { counts[it] ?: CatalogSource(it, 0) }
}

internal fun catalogSources(entries: List<LibraryEntry>): List<CatalogSource> {
    val materials = entries.filterNot { it.collectionOnly }
    val counts = materials.groupingBy { it.catalogSourceKey() }.eachCount()
    val ranked = counts.map { (key, count) -> CatalogSource(key, count) }
        .sortedWith(compareByDescending<CatalogSource> { it.count }.thenBy { catalogSourceLabel(it.key).lowercase(Locale.ROOT) })
    val websites = ranked.filter { isWebsiteSource(it.key) }.sumOf { it.count }
    return orderedCatalogSources(listOf(CatalogSource(ALL_CATALOG_SOURCES, materials.size)) + ranked +
        CatalogSource("Internet", websites))
}

/** Aggregate sites and local files never compete with individual sources for rank. */
internal fun orderedCatalogSources(sources: List<CatalogSource>): List<CatalogSource> {
    val unique = sources.distinctBy { it.key }
    return listOf(unique.firstOrNull { it.key == ALL_CATALOG_SOURCES } ?: CatalogSource(ALL_CATALOG_SOURCES, 0)) +
        unique.filter { it.key !in setOf(ALL_CATALOG_SOURCES, "Internet", "Файлы") } +
        listOf(unique.firstOrNull { it.key == "Internet" } ?: CatalogSource("Internet", 0),
            unique.firstOrNull { it.key == "Файлы" } ?: CatalogSource("Файлы", 0))
}

internal enum class SourceDisplayMode(val label: String) {
    ICONS("Значки"), ICONS_AND_NAMES("Значки и названия"), NAMES("Названия"),
}

internal enum class SourceIconShape(val label: String) {
    ROUND("Круглые"), ROUNDED_SQUARE("Скруглённые квадраты"), SQUIRCLE("Сквиркл"),
}

internal class CatalogSourcePreferences(context: android.content.Context, private val projectId: String = "") {
    private val preferences = context.applicationContext.getSharedPreferences("catalog-source-appearance", android.content.Context.MODE_PRIVATE)
    var pinned: List<String>
        get() {
            val saved = preferences.getString("orbit-pins:$projectId", null) ?: return defaultCatalogPins
            return runCatching {
                val pins = JSONArray(saved)
                normalizePins(List(pins.length(), pins::getString))
            }.getOrDefault(defaultCatalogPins)
        }
        set(value) {
            preferences.edit().putString("orbit-pins:$projectId", JSONArray(normalizePins(value)).toString()).apply()
        }

    private fun normalizePins(pins: List<String>): List<String> =
        pins.filter { it.isNotBlank() && it != ALL_CATALOG_SOURCES }.distinct().take(CatalogPinLimit)

    private fun appearanceKey(key: String): String = if (projectId.isEmpty()) key else "orbit-${key}:$projectId"

    private fun appearance(key: String): String? = preferences.getString(appearanceKey(key), null)
        ?: preferences.getString(key, null)

    var mode: SourceDisplayMode
        get() = SourceDisplayMode.entries.firstOrNull { it.name == appearance("mode") } ?: SourceDisplayMode.ICONS
        set(value) { preferences.edit().putString(appearanceKey("mode"), value.name).apply() }

    var shape: SourceIconShape
        get() = SourceIconShape.entries.firstOrNull { it.name == appearance("shape") } ?: SourceIconShape.ROUND
        set(value) { preferences.edit().putString(appearanceKey("shape"), value.name).apply() }
}

internal fun catalogSourceName(key: String, url: String? = null): String = when (sourceBrand(key, url)) {
    SourceBrand.Instagram -> "Instagram"
    SourceBrand.YouTube -> "YouTube"
    SourceBrand.Telegram -> "Telegram"
    SourceBrand.Pinterest -> "Pinterest"
    SourceBrand.VC -> "VC.ru"
    SourceBrand.VK -> "VK"
    else -> catalogSourceLabel(key)
}

internal fun LibraryEntry.catalogSourceName(): String = catalogSourceName(catalogSourceKey(), url)

/** A section is contextual only inside its own selected topic, never in the global catalog. */
internal fun catalogMetadataContext(entry: LibraryEntry, selectedTopic: String?): List<String> {
    val topic = entry.topic.trim().takeUnless { it.isBlank() || it == "Без темы" } ?: return emptyList()
    val section = entry.topicSection.takeIf { selectedTopic == topic && selectedTopic != "Без темы" }
    return listOfNotNull(topic, section).distinct()
}

/** Add only complete context parts; source always wins and section never bypasses an omitted topic. */
internal fun fitSourceMetadata(name: String, contextParts: List<String>, availableWidth: Int,
    measureWidth: (String) -> Int): String {
    var text = name
    for (part in contextParts.map(String::trim).filter(String::isNotBlank)) {
        val candidate = "$text | $part"
        if (measureWidth(candidate) > availableWidth.coerceAtLeast(0)) break
        text = candidate
    }
    return text
}
