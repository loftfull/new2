package com.inspira.app.recovery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MaterialFiltersV2Test {
    private val noAliases = TagAliases()
    private val aliases = TagAliases(mapOf("ux" to "Дизайн", "ui" to "Дизайн"))
    private val today = LocalDate.of(2026, 3, 8)
    private val utc = ZoneOffset.UTC

    @Test fun filterGroupsCombineWithAndWhileFormatsAndNotesAcceptAlternatives() {
        val date = today.toPickerDate()
        val entries = listOf(
            entry("reel", savedAt = date, url = "https://instagram.com/reel/CombinedReel/",
                tags = listOf("UX", "Практика"), note = "Сохранить пример", section = "Уроки"),
            entry("article", savedAt = date + 1, article = true,
                tags = listOf("Дизайн", "Практика"), note = "К прочтению", section = "Уроки"),
            entry("video", savedAt = date, url = "https://youtu.be/dQw4w9WgXcQ",
                tags = listOf("UX", "Практика"), note = "Разобрать", section = "Уроки"),
            entry("wrong-tag", savedAt = date, article = true,
                tags = listOf("Практика"), note = "К прочтению", section = "Уроки"),
            entry("wrong-period", savedAt = date - 1, article = true,
                tags = listOf("UX", "Практика"), note = "К прочтению", section = "Уроки"),
            entry("wrong-section", savedAt = date, article = true,
                tags = listOf("UX", "Практика"), note = "К прочтению", section = "Идеи"),
            entry("no-note", savedAt = date, article = true,
                tags = listOf("UX", "Практика"), note = "  ", section = "Уроки"),
        )
        val filters = MaterialFilters(
            formats = listOf("Reels", "Статья"),
            tags = listOf("Дизайн", "Практика"),
            notes = listOf("С заметкой"),
            section = " уроки ",
            period = CalendarPreset.Today,
            tagMatch = FilterTagMatch.All,
        )

        assertEquals(listOf("reel", "article"), filters.matching(entries, aliases, utc, today).ids())
        assertEquals(listOf("article", "reel"), ordered(entries, filters).ids())
        assertEquals(setOf("reel", "article", "no-note"),
            evaluate(entries, filters.copy(notes = listOf("Без заметки", "С заметкой"))).entries.ids().toSet())
        assertEquals(listOf("no-note"),
            evaluate(entries, filters.copy(notes = listOf("Без заметки"))).entries.ids())
    }

    @Test fun selectedTagsMatchConfirmedAliasesOnceAndNeverMatchAutomaticOrSourceTags() {
        val entries = listOf(
            entry("both", tags = listOf(" #UX ", "UI", "Практика")),
            entry("design-only", tags = listOf("Дизайн")),
            entry("practice-only", tags = listOf("ПРАКТИКА")),
            entry("automatic-only", automaticTags = listOf("Дизайн", "Практика")),
            entry("caption-only", title = "Публикация о дизайне", caption = "#дизайн #практика"),
        )
        val filters = MaterialFilters(tags = listOf("дизайн", "# ux", "Практика"))

        assertEquals(setOf("both", "design-only", "practice-only"), evaluate(entries, filters).entries.ids().toSet())
        assertEquals(listOf("both"), evaluate(entries, filters.copy(tagMatch = FilterTagMatch.All)).entries.ids())
        assertEquals(mapOf("Дизайн" to 2, "Практика" to 2),
            evaluate(entries, filters).tags.associate { it.label to it.count })
        assertEquals(entries.size, evaluate(entries, MaterialFilters(tagMatch = FilterTagMatch.All)).entries.size)
    }

    @Test fun customCalendarDaysUseTheLocalZoneAndIncludeTheLastDay() {
        val start = today.toPickerDate()
        val end = today.plusDays(1).toPickerDate()
        val entries = listOf(
            entry("moscow-midnight", "2026-03-07T21:00:00Z"),
            entry("la-before", "2026-03-08T07:59:59.999Z"),
            entry("la-midnight", "2026-03-08T08:00:00Z"),
            entry("moscow-last", "2026-03-09T20:59:59.999Z"),
            entry("moscow-after", "2026-03-09T21:00:00Z"),
            entry("la-last", "2026-03-10T06:59:59.999Z"),
            entry("la-after", "2026-03-10T07:00:00Z"),
        )
        val filters = MaterialFilters(from = start, to = end)

        assertEquals(listOf("la-midnight", "moscow-last", "moscow-after", "la-last"),
            filters.matching(entries, noAliases, ZoneId.of("America/Los_Angeles"), today).ids())
        assertEquals(listOf("moscow-midnight", "la-before", "la-midnight", "moscow-last"),
            filters.matching(entries, noAliases, ZoneId.of("Europe/Moscow"), today).ids())
        assertEquals(entries.drop(2).ids(),
            filters.copy(to = null).matching(entries, noAliases, ZoneId.of("America/Los_Angeles"), today).ids())
        assertEquals(entries.dropLast(1).ids(),
            filters.copy(from = null).matching(entries, noAliases, ZoneId.of("America/Los_Angeles"), today).ids())
    }

    @Test fun relativePeriodsIncludeTodayAndRecalculateAcrossLocalMidnight() {
        val testToday = LocalDate.of(2026, 3, 9)
        val losAngeles = ZoneId.of("America/Los_Angeles")
        val entries = (-90L..1L).map { offset ->
            entry("$offset", savedAt = testToday.plusDays(offset).atStartOfDay(losAngeles).toInstant().toEpochMilli())
        }

        fun match(preset: CalendarPreset, date: LocalDate = testToday) =
            MaterialFilters(period = preset).matching(entries, noAliases, losAngeles, date).ids()

        assertEquals(listOf("0"), match(CalendarPreset.Today))
        assertEquals(listOf("-1"), match(CalendarPreset.Yesterday))
        assertEquals((-6L..0L).map(Long::toString), match(CalendarPreset.Week))
        assertEquals((-29L..0L).map(Long::toString), match(CalendarPreset.Month))
        assertEquals((-89L..0L).map(Long::toString), match(CalendarPreset.Quarter))
        assertEquals(listOf("1"), match(CalendarPreset.Today, testToday.plusDays(1)))
        assertEquals(listOf("0"), match(CalendarPreset.Yesterday, testToday.plusDays(1)))
    }

    @Test fun facetCountsIgnoreOnlyTheirOwnSelectionAndCountDistinctMaterials() {
        val date = today.toPickerDate()
        val first = entry("photo-note", savedAt = date, photo = true, tags = listOf("UX", "Дизайн"), note = "Первая")
        val scope = listOf(
            first,
            first,
            entry("photo-no-note", savedAt = date, photo = true, tags = listOf("UI")),
            entry("article-note", savedAt = date, article = true, tags = listOf("Дизайн"), note = "Вторая"),
            entry("other-tag", savedAt = date, photo = true, tags = listOf("Практика"), note = "Другая"),
            entry("outside-period", savedAt = date - 1, photo = true, tags = listOf("Практика"), note = "Раньше"),
        )
        val filters = MaterialFilters(
            formats = listOf("Фото"), notes = listOf("С заметкой"),
            tags = listOf("UX"), period = CalendarPreset.Today,
        )

        val result = evaluate(scope, filters)
        assertEquals(listOf("photo-note"), result.entries.ids())
        assertEquals(1, result.formats["Фото"])
        assertEquals(1, result.formats["Статья"])
        assertEquals(mapOf("С заметкой" to 1, "Без заметки" to 1), result.notes)
        assertEquals(mapOf("Дизайн" to 1, "Практика" to 1), result.tags.associate { it.label to it.count })
    }

    @Test fun separateCatalogScopesCannotInflateResultsOrFacetCounts() {
        val filters = MaterialFilters(tags = listOf("Дизайн"))
        val library = listOf(
            entry("library-only", photo = true, tags = listOf("Дизайн")),
            entry("shared", article = true, tags = listOf("UX", "Общее")),
        )
        val collection = listOf(
            library.last(),
            entry("collection-only", article = true, tags = listOf("Общее")),
        )

        val inLibrary = evaluate(library, filters)
        val inCollection = evaluate(collection, filters)
        val emptyScope = evaluate(emptyList(), filters)
        assertEquals(setOf("library-only", "shared"), inLibrary.entries.ids().toSet())
        assertEquals(listOf("shared"), inCollection.entries.ids())
        assertEquals(mapOf("Дизайн" to 2, "Общее" to 1), inLibrary.tags.associate { it.label to it.count })
        assertEquals(mapOf("Дизайн" to 1, "Общее" to 2), inCollection.tags.associate { it.label to it.count })
        assertEquals(emptyList<String>(), emptyScope.entries.ids())
        assertEquals(0, emptyScope.formats.values.sum())
        assertEquals(0, emptyScope.notes.values.sum())
    }

    @Test fun importedRecordsWithoutAnIdentityDoNotCollapseIntoOneMaterial() {
        val first = entry("", title = "Первая", photo = true, tags = listOf("Дизайн"))
        val second = entry("", title = "Вторая", article = true, tags = listOf("UX"))
        val result = evaluate(listOf(first, second), MaterialFilters(tags = listOf("Дизайн")))

        assertEquals(setOf("Первая", "Вторая"), result.entries.map(LibraryEntry::title).toSet())
        assertEquals(1, result.formats["Фото"])
        assertEquals(1, result.formats["Статья"])
        assertEquals(2, result.tags.single { it.label == "Дизайн" }.count)
    }

    @Test fun datesAndTitlesSortBothWaysWhileUntitledMaterialsStayAtTheEndOfTitleSort() {
        val entries = listOf(
            entry("b", title = "Альфа", savedAt = 20),
            entry("z", title = "Январь", savedAt = 40),
            entry("empty", title = "", savedAt = 50),
            entry("a", title = "Альфа", savedAt = 20),
            entry("old", title = "Альфа", savedAt = 10),
        )

        assertEquals(listOf("empty", "z", "a", "b", "old"), ordered(entries, MaterialFilters(sort = SortNewest)).ids())
        assertEquals(listOf("old", "a", "b", "z", "empty"), ordered(entries, MaterialFilters(sort = SortOldest)).ids())
        assertEquals(listOf("a", "b", "old", "z", "empty"), ordered(entries, MaterialFilters(sort = SortTitleAscending)).ids())
        assertEquals(listOf("z", "a", "b", "old", "empty"), ordered(entries, MaterialFilters(sort = SortTitleDescending)).ids())
        assertEquals(listOf("a", "b", "old", "z", "empty"), MaterialFilters(sort = SortTitleAscending).ordered(entries).ids())
    }

    @Test fun mixedLatinAndCyrillicTitlesKeepAlphabeticalOrderInEachScript() {
        val entries = listOf(
            entry("z", title = "Zebra"),
            entry("y", title = "Яна"),
            entry("a", title = "apple"),
            entry("b", title = "Бета"),
            entry("r", title = "альфа"),
        )
        val ascending = MaterialFilters(sort = SortTitleAscending).ordered(entries).ids()
        val descending = MaterialFilters(sort = SortTitleDescending).ordered(entries).ids()
        assertEquals(listOf("a", "z"), ascending.filter { it in setOf("a", "z") })
        assertEquals(listOf("r", "b", "y"), ascending.filter { it in setOf("r", "b", "y") })
        assertEquals(ascending.reversed(), descending)
    }

    @Test fun conditionCountExcludesSortAndCountsGroupSelections() {
        assertEquals(0, MaterialFilters(sort = SortTitleDescending).conditionCount)
        assertEquals(0, MaterialFilters(tagMatch = FilterTagMatch.All).conditionCount)
        val filters = MaterialFilters(formats = listOf("Фото", "Статья"), tags = listOf("UX", "Практика"),
            notes = listOf("С заметкой"), section = UnassignedSection, period = CalendarPreset.Today,
            sort = SortTitleAscending)
        assertEquals(7, filters.conditionCount)
        assertEquals(7, filters.copy(period = null, from = today.toPickerDate(), to = today.toPickerDate()).conditionCount)
    }

    @Test fun largeScopeKeepsExactCountsForDuplicateIdsAndAliases() {
        val entries = List(5_000) { index ->
            entry("material-$index", savedAt = index.toLong(), photo = index % 2 == 0,
                tags = if (index % 5 == 0) listOf("UX", "UI", "Практика") else listOf("Дизайн"),
                note = if (index % 3 == 0) "Заметка" else "")
        }
        val scope = entries + entries.take(200)
        val filters = MaterialFilters(formats = listOf("Фото"), tags = listOf("Дизайн", "Практика"), tagMatch = FilterTagMatch.All)
        val result = evaluate(scope, filters)
        val ordered = filters.ordered(result.entries)

        assertEquals(500, result.entries.size)
        assertEquals(500, result.entries.ids().toSet().size)
        assertEquals("material-4990", ordered.first().id)
        assertEquals("material-0", ordered.last().id)
        assertEquals(500, result.formats["Фото"])
        assertEquals(500, result.formats["Ссылка"])
        assertEquals(500, result.notes.values.sum())
        assertEquals(mapOf("Дизайн" to 2_500, "Практика" to 500), result.tags.associate { it.label to it.count })
    }

    private fun evaluate(entries: List<LibraryEntry>, filters: MaterialFilters) =
        FilterQueryEngine(entries, aliases).evaluate(filters, zone = utc, today = today)

    private fun ordered(entries: List<LibraryEntry>, filters: MaterialFilters) =
        filters.ordered(evaluate(entries, filters).entries)

    private fun List<LibraryEntry>.ids() = map(LibraryEntry::id)

    private fun entry(id: String, instant: String) = entry(id, savedAt = Instant.parse(instant).toEpochMilli())

    private fun entry(
        id: String,
        savedAt: Long = 0,
        title: String = id,
        url: String = "https://example.org/$id",
        photo: Boolean = false,
        article: Boolean = false,
        tags: List<String> = emptyList(),
        automaticTags: List<String> = emptyList(),
        note: String = "",
        section: String? = null,
        caption: String = "",
    ): LibraryEntry {
        val payload = JSONObject()
            .put("id", id)
            .put("savedAt", savedAt)
            .put("sourceUrl", url)
            .put("title", title)
            .put("recoveryTitleOrigin", "user")
            .put("note", note)
            .put("tags", JSONArray(tags))
            .put("recoveryAutoTags", JSONArray(automaticTags))
        if (photo) payload.put("attachments", JSONArray().put(
            JSONObject().put("id", "photo").put("mimeType", "image/jpeg").put("role", "CONTENT"),
        ))
        if (article) payload.put("webPublication", JSONObject().put("readableText", "Текст статьи"))
        if (caption.isNotBlank()) payload.put("originalText", caption)
        if (section != null) applyTopicSection(payload, "Учёба", section)
        return LibraryEntry(payload)
    }
}
