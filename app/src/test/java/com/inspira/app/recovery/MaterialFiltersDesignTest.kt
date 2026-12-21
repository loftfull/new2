package com.inspira.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h800dp-xhdpi")
class MaterialFiltersDesignTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.of(2026, 3, 18)
    private val aliases = TagAliases(mapOf("ux" to "Дизайн"))
    private val draft = mutableStateOf(MaterialFilters())
    private val open = mutableStateOf(true)
    private var applied: MaterialFilters? = null
    private val entries = listOf(
        material("reel", "https://www.instagram.com/reel/ReferenceReel/", 0, "UX", "Промпты", note = "К просмотру"),
        material("article", "https://example.org/article", 2, "Дизайн", "Интерфейс", article = true),
        material("photo", "https://example.org/photo", 28, "Промпты", "Идеи", types = listOf("image/jpeg")),
        material("video", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", 5, "Проекты", note = "Разобрать"),
        material("carousel", "https://www.instagram.com/p/ReferenceCarousel/", 3, "Учёба", types = List(2) { "image/jpeg" }),
        material("link", "https://example.org/link", 40, "Практика"),
        material("document", "https://example.org/document", 10, "Интерфейс", types = listOf("application/pdf")),
    )

    private fun material(
        id: String,
        url: String,
        daysAgo: Long,
        vararg tags: String,
        note: String = "",
        types: List<String> = emptyList(),
        article: Boolean = false,
        textOnly: Boolean = false,
        partKind: String? = null,
    ): LibraryEntry = LibraryEntry(JSONObject()
        .put("id", id)
        .put("sourceUrl", url)
        .put("savedAt", today.minusDays(daysAgo).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        .put("tags", JSONArray(tags.toList()))
        .put("note", note)
        .put("attachments", JSONArray(types.mapIndexed { index, type ->
            JSONObject().put("id", "$id-$index").put("role", "CONTENT").put("mimeType", type)
        }))
        .apply {
            if (article) put("webPublication", JSONObject().put("readableText", "Текст статьи"))
            if (textOnly) put("originalText", "Самостоятельный текст")
            if (partKind != null) put("recoveryPartKind", partKind)
        })

    private val allFormats = entries + listOf(
        material("scan", "", 4, partKind = "Скан"),
        material("text", "", 5, textOnly = true),
    )

    private fun link(index: Int) = material("link-$index", "https://example.org/link/$index", index.toLong())

    private fun show(
        scale: Float = 1f,
        scope: String = "",
        materials: List<LibraryEntry> = entries,
        geometryEvaluation: FilterEvaluation? = null,
        loading: () -> Boolean = { false },
        liveMaterials: () -> List<LibraryEntry> = { materials },
    ) {
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent {
            val records = liveMaterials()
            val engine = remember(records) { FilterQueryEngine(records, aliases) }
            RecoveryTheme {
                Box(Modifier.fillMaxSize().background(HubPalette.Background)) {
                    Text("Библиотека", Modifier.padding(18.dp), style = HubType.SheetTitle)
                    if (open.value) MaterialFiltersSheet(
                        draft = draft.value,
                        evaluation = if (loading()) null else geometryEvaluation ?: engine.evaluate(draft.value, today = today),
                        aliases = aliases,
                        onChange = { draft.value = it },
                        onApply = { applied = draft.value; open.value = false },
                        onClose = { open.value = false },
                        scopeLabel = scope,
                        today = today,
                    )
                }
            }
        }
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag)
    private val apply get() = node("apply-material-filters")
    private val reset get() = compose.onNodeWithText("Сбросить", substring = false)
    private val footerCount get() = node("filter-condition-count")
    private val otherFormats get() = inBody("filter-other-formats").assertHasClickAction()
    private val indicator get() = compose.onNodeWithTag("filter-tab-indicator", useUnmergedTree = true)
    private val tabs = linkedMapOf("Format" to "Формат", "Period" to "Период", "Tags" to "Теги",
        "Notes" to "Заметки", "Sort" to "Порядок")

    private fun assertConditionCount(count: Int, text: String) {
        footerCount.assertIsDisplayed().assertTextEquals(text)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Выбрано: $count"))
    }

    private fun assertBadgedTab(name: String, description: String) {
        node("filter-tab-$name").assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, description))
    }

    private fun tab(name: String) {
        val row = node("filter-panel-tabs").fetchSemanticsNode()
        val item = node("filter-tab-$name")
        if (generateSequence(row) { it.parent }.any {
                it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
            }) item.performScrollTo()
        item.assertHasClickAction().performClick().assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    private fun inBody(tag: String): SemanticsNodeInteraction {
        node("filter-panel-body").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }

    private fun assertSingleLineWithoutOverflow(label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layouts) }
        val layout = layouts.single()
        assertEquals("$label stays on one line", 1, layout.lineCount)
        val lastCharacter = label.lastIndex
        val lineEnd = layout.getLineEnd(0, visibleEnd = true)
        val glyph = layout.getBoundingBox(lastCharacter)
        val constraints = layout.layoutInput.constraints
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else layout.size.width
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else layout.size.height
        val lineWidth = layout.getLineRight(0) - layout.getLineLeft(0)
        val tolerancePx = 1.5f
        val layoutDetails = "$label: visibleEnd=$lineEnd, textLength=${label.length}, size=${layout.size}, " +
            "constraints=$constraints, lineWidth=$lineWidth, lastGlyph=$glyph, " +
            "didOverflowWidth=${layout.didOverflowWidth}, didOverflowHeight=${layout.didOverflowHeight}"
        assertEquals(layoutDetails, label.length, lineEnd)
        assertTrue(layoutDetails, !layout.isLineEllipsized(0) && lineWidth <= width + tolerancePx &&
            glyph.right <= width + tolerancePx && glyph.left >= -tolerancePx &&
            glyph.bottom <= height + tolerancePx && glyph.top >= -tolerancePx)
    }

    private fun format(name: String) = inBody("filter-format-$name")
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))

    private fun radio(tag: String) = node(tag)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    private fun preset(name: String) = radio("filter-period-preset-$name").performScrollTo()
    private fun openCalendar() = node("filter-period-toggle").performScrollTo().performClick()

    private fun day(date: LocalDate) = compose.onNodeWithContentDescription(
        date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru-RU"))),
    ).performScrollTo()

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(state: String) {
        compose.waitForIdle()
        captureScreenRoboImage(
            "filters-v2-$state.png",
            RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 1.0, applyDeviceCrop = false)),
        )
    }

    @Test fun formatsDraftCombinesTwoChoicesAndAppliesOnlyOnConfirmation() {
        show()
        node("filter-tab-Format").assertIsSelected()
        format("Фото").assertIsOff().assertContentDescriptionEquals("1 материал")
        format("Reels").assertIsOff().assertContentDescriptionEquals("1 материал")
        apply.assertTextEquals("Показать 7")
        footerCount.assertDoesNotExist()
        reset.assertIsDisplayed().assertIsNotEnabled()
        capture("01-format-default")
        node("filter-format-Скан").assertDoesNotExist()
        node("filter-format-Текст").assertDoesNotExist()
        otherFormats.assertTextContains("Показать пустые форматы · 2").performClick()
        format("Скан").performScrollTo().assertIsOff()
        format("Текст").performScrollTo().assertIsOff()
        otherFormats.performClick()
        node("filter-format-Скан").assertDoesNotExist()
        format("Фото").performScrollTo().performClick().assertIsOn()
        assertConditionCount(1, "1 условие")
        format("Reels").performScrollTo().performClick().assertIsOn()
        assertConditionCount(2, "2 условия")
        reset.assertIsEnabled()
        val buttonBounds = apply.getUnclippedBoundsInRoot()
        val counterBounds = footerCount.getUnclippedBoundsInRoot()
        assertTrue("At 393 dp the condition count belongs to the action row",
            counterBounds.top >= buttonBounds.top && counterBounds.bottom <= buttonBounds.bottom)
        format("Документ").performScrollTo().assertIsOff()
        node("filter-panel-body").performScrollToIndex(0)
        format("Фото").assertIsOn()
        apply.assertTextEquals("Показать 2")
        assertNull(applied)
        capture("22-04-format-multi")
        apply.performClick()
        assertEquals(listOf("Фото", "Reels"), applied?.formats)
        node("material-filters").assertDoesNotExist()
    }

    @Test fun formatsFollowCurrentCountsAndZeroRowsCanBeRevealedAndHidden() {
        show(materials = List(5, ::link) + entries.first())
        val link = format("Ссылка").assertContentDescriptionEquals("5 материалов")
        val reel = format("Reels").assertContentDescriptionEquals("1 материал")
        val compactHeight = node("material-filters").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue(link.getUnclippedBoundsInRoot().top < reel.getUnclippedBoundsInRoot().top)
        node("filter-format-Фото").assertDoesNotExist()
        node("filter-format-Текст").assertDoesNotExist()
        apply.assertTextEquals("Показать 6")
        val toggle = otherFormats.assertTextContains("Показать пустые форматы · 7")
        capture("22-01-two-formats")
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Свёрнуто")).performClick()
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Развёрнуто"))
        val expandedHeight = node("material-filters").getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("Two visible formats do not reserve space for hidden rows", expandedHeight >= compactHeight + 48.dp)
        node("filter-panel-body").performScrollToIndex(0)
        format("Фото").assertContentDescriptionEquals("0 материалов")
        capture("22-03-other-formats-expanded")
        format("Текст").performScrollTo().assertIsDisplayed()
        otherFormats.performClick()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Свёрнуто"))
        node("filter-format-Фото").assertDoesNotExist()
        node("filter-format-Текст").assertDoesNotExist()
        apply.assertTextEquals("Показать 6")
    }

    @Test fun allNinePositiveFormatsHaveStableCanonicalOrderAndNeedNoDisclosure() {
        show(materials = allFormats)
        capture("22-02-all-nine-formats")
        val orderedRows = materialFormats.map { label ->
            node("filter-format-$label").assertIsDisplayed()
                .assertContentDescriptionEquals("1 материал").getUnclippedBoundsInRoot().top
        }
        assertTrue("Tie counts preserve canonical top-to-bottom order", orderedRows.zipWithNext().all { (a, b) -> a < b })
        node("filter-other-formats").assertDoesNotExist()
        apply.assertTextEquals("Показать 9")
    }

    @Test fun emptyFormatScopeHasExplanationAndResetPreservesContext() {
        draft.value = MaterialFilters(tags = listOf("Дизайн"))
        val scope = "Тема · Поездки"
        show(scope = scope, materials = emptyList())
        node("filter-format-empty").assertIsDisplayed()
        compose.onNodeWithText("Нет доступных форматов").assertIsDisplayed()
        compose.onNodeWithText("Измените условия фильтрации").assertIsDisplayed()
        node("filter-format-Фото").assertDoesNotExist()
        node("filter-format-Ссылка").assertDoesNotExist()
        otherFormats.assertTextContains("Показать пустые форматы · 9")
        apply.assertTextEquals("Показать 0")
        capture("22-06-empty-format")
        otherFormats.performClick()
        format("Фото").assertContentDescriptionEquals("0 материалов")
        otherFormats.performClick()
        reset.assertIsEnabled().performClick()
        assertEquals(MaterialFilters(), draft.value)
        inBody("filter-scope").assertTextContains(scope, substring = true)
        reset.assertIsNotEnabled()
    }

    @Test fun newAndRemovedMaterialsReorderFormatsAndReopeningKeepsStableOrder() {
        val initial = listOf(link(0), link(1), entries.first())
        val liveMaterials = mutableStateOf(initial)
        show(liveMaterials = { liveMaterials.value })
        val link = format("Ссылка")
        val reel = format("Reels")
        assertTrue(link.getUnclippedBoundsInRoot().top < reel.getUnclippedBoundsInRoot().top)
        compose.runOnIdle {
            liveMaterials.value = initial + listOf(
                material("reel-2", "https://www.instagram.com/reel/ReferenceReelTwo/", 0),
                material("reel-3", "https://www.instagram.com/reel/ReferenceReelThree/", 0),
                entries.first { it.id == "photo" },
            )
        }
        apply.assertTextEquals("Показать 6")
        assertTrue(reel.getUnclippedBoundsInRoot().top < link.getUnclippedBoundsInRoot().top)
        format("Фото").assertContentDescriptionEquals("1 материал")
        capture("22-07-data-reordered")
        compose.runOnIdle { liveMaterials.value = initial }
        node("filter-format-Фото").assertDoesNotExist()
        apply.assertTextEquals("Показать 3")
        assertTrue(link.getUnclippedBoundsInRoot().top < reel.getUnclippedBoundsInRoot().top)
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        node("material-filters").assertDoesNotExist()
        assertNull(applied)
        compose.runOnIdle { open.value = true }
        apply.assertTextEquals("Показать 3")
        assertTrue(link.getUnclippedBoundsInRoot().top < reel.getUnclippedBoundsInRoot().top)
    }

    @Test fun loadingKeepsKnownRowsWithoutPublishingAnOlderCountOrFalseEmptyState() {
        val loading = mutableStateOf(false)
        show(materials = List(5, ::link) + entries.first(), loading = { loading.value })
        format("Ссылка").assertContentDescriptionEquals("5 материалов")
        apply.assertTextEquals("Показать 6")
        compose.runOnIdle { loading.value = true }
        node("filter-format-empty").assertDoesNotExist()
        format("Ссылка").assertIsDisplayed().assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription),
        )
        apply.assertTextEquals("Показать").assertIsNotEnabled()
        compose.runOnIdle { loading.value = false }
        format("Ссылка").assertContentDescriptionEquals("5 материалов")
        apply.assertTextEquals("Показать 6").assertIsEnabled()
    }

    @Test fun firstFormatEvaluationAnnouncesLoadingWithoutPretendingTheLibraryIsEmpty() {
        val loading = mutableStateOf(true)
        show(materials = emptyList(), loading = { loading.value })
        node("filter-format-loading").assertIsDisplayed()
        node("filter-format-empty").assertDoesNotExist()
        apply.assertTextEquals("Показать").assertIsNotEnabled()
        compose.runOnIdle { loading.value = false }
        node("filter-format-loading").assertDoesNotExist()
        node("filter-format-empty").assertIsDisplayed()
        apply.assertTextEquals("Показать 0").assertIsEnabled()
    }

    @Test fun countUpdateDoesNotMoveTheFormatUnderAnActivePointer() {
        val initial = List(2, ::link) + entries.first()
        val liveMaterials = mutableStateOf(initial)
        show(liveMaterials = { liveMaterials.value })
        val link = format("Ссылка")
        val reel = format("Reels")
        val originalLinkTop = link.getUnclippedBoundsInRoot().top
        val originalReelTop = reel.getUnclippedBoundsInRoot().top
        assertTrue(originalLinkTop < originalReelTop)
        link.performTouchInput { down(center) }
        try {
            compose.runOnIdle {
                liveMaterials.value = initial + listOf(
                    material("reel-2", "https://www.instagram.com/reel/ReferenceReelTwo/", 0),
                    material("reel-3", "https://www.instagram.com/reel/ReferenceReelThree/", 0),
                )
            }
            assertEquals(originalLinkTop, link.getUnclippedBoundsInRoot().top)
            assertEquals(originalReelTop, reel.getUnclippedBoundsInRoot().top)
        } finally {
            node("filter-panel-body").performTouchInput { up() }
        }
        assertEquals(listOf("Ссылка"), draft.value.formats)
        assertTrue(reel.getUnclippedBoundsInRoot().top < link.getUnclippedBoundsInRoot().top)
        apply.assertTextEquals("Показать 2")
    }

    @Test fun relativePeriodsAndCalendarUseSeparateDraftsForApplyCancelAndReset() {
        show()
        tab("Period")
        preset("All").assertIsSelected()
        preset("Month").performClick().assertIsSelected()
        apply.assertTextEquals("Показать 6")
        assertConditionCount(1, "1 условие")
        node("inline-filter-calendar").assertDoesNotExist()
        listOf("All", "Today", "Yesterday", "Week", "Month", "Quarter").forEach {
            preset(it).assertIsDisplayed().assertHasClickAction()
        }
        capture("03-period")
        openCalendar()
        node("inline-filter-calendar").assertExists()
        node("filter-panel-body").performScrollToIndex(0)
        capture("04b-calendar-top")
        val first = today.withDayOfMonth(3)
        val last = today.withDayOfMonth(8)
        day(first).performClick().assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Выбранная дата"))
        node("filter-calendar-selection").assertTextContains("03.03.2026", substring = true)
        val calendarApply = node("filter-period-apply").performScrollTo().assertIsEnabled()
        assertTrue("Single-day calendar action remains above the main footer",
            calendarApply.getUnclippedBoundsInRoot().bottom <= node("filter-panel-footer").getUnclippedBoundsInRoot().top)
        capture("22-08-calendar-one-day")
        day(last).performClick().assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Конец диапазона"))
        day(first).assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Начало диапазона"))
        day(first.plusDays(2)).assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "В диапазоне"))
        day(today).assertIsNotSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Сегодня"))
        node("filter-calendar-selection").assertTextContains("08.03.2026", substring = true)
        calendarApply.performScrollTo().assertIsEnabled()
        assertTrue("Calendar actions remain above the pinned main footer",
            calendarApply.getUnclippedBoundsInRoot().bottom <= node("filter-panel-footer").getUnclippedBoundsInRoot().top)
        val clearance = node("inline-filter-calendar").getUnclippedBoundsInRoot().bottom -
            node("filter-calendar-actions").getUnclippedBoundsInRoot().bottom
        assertTrue("Calendar leaves at least 8dp below its actions", clearance >= 8.dp)
        assertEquals(CalendarPreset.Month, draft.value.period)
        assertNull(draft.value.from)
        capture("22-09-calendar-range")
        node("filter-period-cancel").performScrollTo().performClick()
        node("inline-filter-calendar").assertDoesNotExist()
        preset("Month").assertIsSelected()
        openCalendar()
        day(first).performClick()
        day(last).performClick()
        calendarApply.performScrollTo().performClick()
        node("inline-filter-calendar").assertDoesNotExist()
        assertEquals(first.toPickerDate(), draft.value.from)
        assertEquals(last.toPickerDate(), draft.value.to)
        assertNull(draft.value.period)
        preset("Month").assertIsNotSelected()
        node("filter-period-toggle").performScrollTo().assertTextContains(first.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), substring = true)
        capture("05-confirmed-range")
        openCalendar()
        node("filter-period-reset").performScrollTo().performClick()
        assertEquals(first.toPickerDate(), draft.value.from)
        calendarApply.performScrollTo().performClick()
        preset("All").assertIsSelected()
        footerCount.assertDoesNotExist()
        assertNull(draft.value.from)
        assertNull(draft.value.to)
    }

    @Test fun tagsSearchAliasSelectionAndEmptyQueryRetainSelectedConditions() {
        show()
        tab("Tags")
        val search = node("filter-tag-search").performScrollTo()
        val design = inBody("filter-tag-Дизайн")
        inBody("filter-tag-Промпты").assertExists()
        search.performScrollTo()
        compose.onNodeWithText("Выбрано тегов: 0").assertDoesNotExist()
        capture("06-tags")
        search.performTextInput("UX")
        design.assertIsDisplayed()
        node("filter-tag-Промпты").assertDoesNotExist()
        design.performClick().assertIsSelected()
        search.performTextClearance()
        inBody("filter-tag-Промпты").performClick().assertIsSelected()
        assertEquals(setOf("Дизайн", "Промпты"), draft.value.tags.toSet())
        apply.assertTextEquals("Показать 3")
        inBody("filter-tag-match-All").performClick().assertIsSelected()
        apply.assertTextEquals("Показать 1")
        inBody("filter-tag-match-Any").performClick().assertIsSelected()
        search.performScrollTo()
        capture("07-tags-multi")
        search.performTextReplacement("несуществующий тег")
        inBody("filter-tag-Дизайн").assertIsSelected()
        inBody("filter-tag-Промпты").assertIsSelected()
        node("filter-panel-body").performScrollToNode(hasText("Теги не найдены"))
        compose.onNodeWithText("Теги не найдены").assertIsDisplayed()
        apply.assertTextEquals("Показать 3")
        capture("08-tags-empty")
        inBody("filter-tag-Промпты").performClick().assertDoesNotExist()
        assertEquals(listOf("Дизайн"), draft.value.tags)
        apply.assertTextEquals("Показать 2")
    }

    @Test fun tenTagsStaySearchable() = assertDenseTags(10)

    @Test fun fiftyTagsStaySearchable() = assertDenseTags(50)

    @Test fun oneHundredTagsStaySearchable() = assertDenseTags(100)

    private fun assertDenseTags(count: Int) {
        fun label(index: Int) = "Метка ${index.toString().padStart(3, '0')}"
        show(materials = List(count) { index ->
            material("tag-$index", "https://example.org/tags/$index", 0, label(index + 1))
        })
        tab("Tags")
        val search = node("filter-tag-search").assertIsDisplayed()
        apply.assertTextEquals("Показать $count")
        capture(if (count == 100) "22-10-tags-100" else "22-tags-$count")
        val farTag = inBody("filter-tag-${label(count)}").performScrollTo().assertIsDisplayed()
        farTag.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 материал"))
        assertEquals(1, compose.onAllNodesWithTag("apply-material-filters").fetchSemanticsNodes().size)
        apply.assertIsDisplayed()
        node("filter-panel-body").performScrollToIndex(0)
        search.performTextInput(label(count))
        node("filter-tag-${label(1)}").assertDoesNotExist()
        inBody("filter-tag-${label(count)}").performClick().assertIsSelected()
        assertEquals(listOf(label(count)), draft.value.tags)
        apply.assertTextEquals("Показать 1")
    }

    @Test fun anUntaggedScopeProvidesAnExplicitEmptyState() {
        show(materials = listOf(material("no-tags", "https://example.org", 0)))
        tab("Tags")
        compose.onNodeWithText("Нет тегов").assertIsDisplayed()
        compose.onNodeWithText("У материалов в этом разделе пока нет тегов.").assertIsDisplayed()
        node("filter-tag-search").assertDoesNotExist()
        compose.onNodeWithText("Выбрано тегов: 0").assertDoesNotExist()
        footerCount.assertDoesNotExist()
        apply.assertTextEquals("Показать 1")
        capture("08b-tags-no-existing-tags")
    }

    @Test fun selectedTagsCanBeRemovedWhenTheirCountsReachZero() {
        draft.value = MaterialFilters(tags = listOf("Дизайн"))
        show(materials = listOf(material("no-tags", "https://example.org", 0)))
        tab("Tags")
        val selected = inBody("filter-tag-Дизайн").assertIsSelected().assertHasClickAction()
        apply.assertTextEquals("Показать 0")
        assertConditionCount(1, "1 условие")
        selected.performClick().assertDoesNotExist()
        apply.assertTextEquals("Показать 1")
        footerCount.assertDoesNotExist()
        node("filter-tag-search").assertDoesNotExist()
        compose.onNodeWithText("Нет тегов").assertIsDisplayed()
    }

    @Test fun activeIndicatorMovesBetweenEqualWidthTabsWithoutMovingTheHitTargets() {
        show()
        val initialTabs = tabs.keys.map { node("filter-tab-$it").getUnclippedBoundsInRoot() }
        val initialPosition = indicator.getUnclippedBoundsInRoot()
        assertTrue(initialPosition.left in initialTabs.first().left..initialTabs.first().right)
        val target = initialTabs[tabs.keys.indexOf("Notes")]
        compose.mainClock.autoAdvance = false
        try {
            node("filter-tab-Notes").performClick()
            compose.mainClock.advanceTimeByFrame()
            val firstFrame = indicator.getUnclippedBoundsInRoot()
            assertTrue("The indicator must still be between the original segments", firstFrame.left < target.left)
            compose.mainClock.advanceTimeBy(96)
            val intermediate = indicator.getUnclippedBoundsInRoot()
            assertTrue("The indicator must move before the animation finishes", intermediate.left > initialPosition.left)
            assertTrue("The indicator must animate toward its destination", intermediate.left < target.left)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        node("filter-tab-Notes").assertIsSelected()
        node("filter-tab-Format").assertIsNotSelected()
        val finalPosition = indicator.getUnclippedBoundsInRoot()
        assertTrue(finalPosition.left in target.left..target.right)
        assertEquals(initialTabs.map { it.left to it.right }, tabs.keys.map { name ->
            node("filter-tab-$name").getUnclippedBoundsInRoot().let { it.left to it.right }
        })
    }

    @Test fun notesAndSortExposeIndependentRadioOptionsAndCounts() {
        show()
        tab("Notes")
        val withNote = radio("filter-note-С заметкой").performScrollTo().assertContentDescriptionEquals("2 материала")
        val withoutNote = radio("filter-note-Без заметки").performScrollTo().assertContentDescriptionEquals("5 материалов")
        withNote.performClick().assertIsSelected()
        withoutNote.assertIsNotSelected()
        apply.assertTextEquals("Показать 2")
        capture("09-notes")
        tab("Sort")
        val sorts = listOf(SortNewest, SortOldest, SortTitleAscending, SortTitleDescending)
        sorts.forEach { radio("filter-sort-$it").performScrollTo().assertHasClickAction() }
        radio("filter-sort-$SortNewest").assertIsSelected()
        radio("filter-sort-$SortTitleAscending").performScrollTo().performClick().assertIsSelected()
        radio("filter-sort-$SortNewest").assertIsNotSelected()
        assertEquals(SortTitleAscending, draft.value.sort)
        assertEquals(1, draft.value.conditionCount)
        assertBadgedTab("Notes", "Выбрано: 1")
        apply.assertTextEquals("Показать 2")
        capture("10-sort")
    }

    @Test fun combinedConditionsShowCountAndZeroResultsCanBeApplied() {
        show()
        format("Фото").performScrollTo().performClick()
        format("Reels").performScrollTo().performClick()
        tab("Period")
        preset("Month").performClick()
        tab("Tags")
        inBody("filter-tag-Промпты").performClick()
        tab("Notes")
        radio("filter-note-С заметкой").performScrollTo().performClick()
        tab("Sort")
        radio("filter-sort-$SortOldest").performScrollTo().performClick()
        tab("Format")
        assertConditionCount(5, "5 условий")
        assertEquals(5, draft.value.conditionCount)
        assertBadgedTab("Period", "Выбрано: 1")
        assertBadgedTab("Tags", "Выбрано: 1")
        assertBadgedTab("Notes", "Выбрано: 1")
        assertBadgedTab("Sort", "Порядок изменён")
        format("Фото").assertIsOn().assertContentDescriptionEquals("0 материалов")
        format("Reels").assertIsOn().assertContentDescriptionEquals("1 материал")
        apply.assertTextEquals("Показать 1")
        capture("22-11-combined")
        format("Reels").performScrollTo().performClick().assertIsOff()
        apply.assertTextEquals("Показать 0").assertIsEnabled()
        format("Фото").assertIsOn().assertContentDescriptionEquals("0 материалов")
        capture("22-05-selected-zero-format")
        apply.performClick()
        assertEquals(listOf("Фото"), applied?.formats)
        assertEquals(listOf("Промпты"), applied?.tags)
        assertEquals(CalendarPreset.Month, applied?.period)
        assertEquals(SortOldest, applied?.sort)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun panelFits320Dp() = assertPanelBounds(320, "14-minimal-width-320")

    @Test @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun panelFits360Dp() = assertPanelBounds(360, "width-360")

    @Test fun panelFits393Dp() = assertPanelBounds(393)

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun fourDigitMatchCountAndCounterStayOnOneLineAt320Dp() {
        draft.value = MaterialFilters(formats = listOf("Фото"), notes = listOf("С заметкой"))
        val record = entries.first()
        show(geometryEvaluation = FilterEvaluation(
            entries = List(5_200) { record },
            formats = mapOf("Фото" to 5_200),
            notes = mapOf("С заметкой" to 5_200),
            tags = emptyList(),
        ))
        apply.assertTextEquals("Показать 5200")
        assertConditionCount(2, "2 условия")
        capture("width-320-5200-results")
        assertSingleLineWithoutOverflow("Показать 5200")
        assertSingleLineWithoutOverflow("2 условия")
        assertSingleLineWithoutOverflow("Сбросить")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun dayCellKeepsA48DpTargetOnNarrowCalendar() {
        show()
        tab("Period")
        openCalendar()
        compose.onNodeWithText("Прокрутите календарь вбок").assertDoesNotExist()
        node("filter-calendar-day-grid").assertContentDescriptionEquals("Дни месяца")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        val date = today.withDayOfMonth(3)
        val cell = day(date).assertHasClickAction().assertIsDisplayed()
        val hit = cell.getUnclippedBoundsInRoot()
        assertTrue("Calendar day is at least 48 dp wide", hit.right - hit.left >= 48.dp)
        assertTrue("Calendar day is at least 48 dp high", hit.bottom - hit.top >= 48.dp)
        cell.performClick().assertIsSelected()
        node("filter-period-apply").performScrollTo().performClick()
        assertEquals(date.toPickerDate(), draft.value.from)
        assertEquals(date.toPickerDate(), draft.value.to)
    }

    @Test @Config(qualifiers = "w412dp-h830dp-xhdpi")
    fun panelFits412Dp() = assertPanelBounds(412, "width-412")

    private fun assertPanelBounds(width: Int, screenshot: String? = null) {
        show(materials = allFormats)
        screenshot?.let(::capture)
        val sheet = node("material-filters").getUnclippedBoundsInRoot()
        assertTrue("sheet fits $width dp", sheet.right - sheet.left <= width.dp)
        val header = node("filter-panel-header").getUnclippedBoundsInRoot()
        val firstTab = node("filter-tab-Format").getUnclippedBoundsInRoot()
        val footer = node("filter-panel-footer").getUnclippedBoundsInRoot()
        assertTrue(header.bottom <= firstTab.top && footer.top > firstTab.bottom)
        apply.assertIsDisplayed().assertHasClickAction()
        val action = apply.getUnclippedBoundsInRoot()
        assertTrue("apply target is 48–52 dp", action.bottom - action.top in 48.dp..52.dp)
        for ((name, label) in tabs) {
            val item = node("filter-tab-$name").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$name is horizontally inside the sheet", item.left >= sheet.left && item.right <= sheet.right)
            assertTrue("$name has a touch target at least 48 dp high", item.bottom - item.top >= 48.dp)
            assertTrue("$name has an even width",
                kotlin.math.abs(((item.right - item.left) - (firstTab.right - firstTab.left)).value) <= 1f)
            assertSingleLineWithoutOverflow(label)
        }
        tabs.keys.drop(1).forEach { tab(it); apply.assertIsDisplayed() }
        tab("Format")
        for (name in materialFormats) {
            val bounds = format(name).performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$name row is 48–52 dp", bounds.bottom - bounds.top in 48.dp..52.dp)
        }
    }

    @Test @Config(qualifiers = "w320dp-h569dp-xhdpi")
    fun twoHundredPercentFontKeepsFooterAndCalendarActionsReachable() {
        show(scale = 2f, scope = "Тема и очень длинная область поиска ".repeat(8))
        val tabRail = node("filter-panel-tabs").fetchSemanticsNode()
        assertTrue("The rail scrolls at a real system font scale of 200%", generateSequence(tabRail) { it.parent }.any {
            it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
        })
        val footer = node("filter-panel-footer")
        tab("Period")
        openCalendar()
        val footerBottom = footer.getUnclippedBoundsInRoot().bottom
        node("filter-period-cancel").performScrollTo().assertIsDisplayed()
        assertEquals(footerBottom, footer.getUnclippedBoundsInRoot().bottom)
        apply.assertIsDisplayed()
        capture("font-200-calendar")
        node("filter-period-cancel").performClick()
        tab("Tags")
        node("filter-tag-search").performScrollTo().performTextInput("Дизайн")
        apply.assertIsDisplayed()
        capture("font-200-tags")
        tab("Sort")
        radio("filter-sort-$SortOldest").performScrollTo().performClick().assertIsSelected()
        apply.performClick()
        assertEquals(SortOldest, applied?.sort)
    }

    @Test fun closeDiscardsDraftAndResetLeavesScope() {
        val scope = "Тема · Дизайн"
        show(scope = scope)
        format("Фото").performScrollTo().performClick()
        tab("Notes")
        radio("filter-note-С заметкой").performScrollTo().performClick()
        reset.assertIsDisplayed().performClick()
        assertEquals(MaterialFilters(), draft.value)
        reset.assertIsNotEnabled()
        footerCount.assertDoesNotExist()
        apply.assertTextEquals("Показать 7")
        tab("Format")
        inBody("filter-scope").assertTextContains(scope, substring = true)
        format("Фото").performClick().assertIsOn()
        apply.assertTextEquals("Показать 1")
        compose.onNodeWithContentDescription("Закрыть фильтры").performClick()
        node("material-filters").assertDoesNotExist()
        assertNull(applied)
    }
}
