package com.inspira.app.ui

import androidx.compose.ui.graphics.Color

internal data class TagClusterPresentation(
    val title: String,
    val tags: List<String>,
    val count: String,
    val iconBackground: Color,
    val iconColor: Color,
    val clickTag: String,
)

internal val canonicalTagClusters: List<TagClusterPresentation> = listOf(
    TagClusterPresentation(
        title = "Рабочее\nпространство",
        tags = listOf("#дизайн", "#интерьер", "#продуктивность"),
        count = "48 публикаций",
        iconBackground = Color(0xFFE9F0FF),
        iconColor = InspiraColors.Accent,
        clickTag = "#интерьер",
    ),
    TagClusterPresentation(
        title = "Визуальный стиль",
        tags = listOf("#дизайн", "#фото", "#эстетика", "#вдохновение"),
        count = "36 публикаций",
        iconBackground = Color(0xFFF0ECFF),
        iconColor = Color(0xFF6756ED),
        clickTag = "#эстетика",
    ),
    TagClusterPresentation(
        title = "Продуктивность",
        tags = listOf("#мотивация", "#развитие", "#планирование"),
        count = "28 публикаций",
        iconBackground = Color(0xFFE0F7F2),
        iconColor = Color(0xFF169F91),
        clickTag = "#мотивация",
    ),
    TagClusterPresentation(
        title = "Кофе и ритуалы",
        tags = listOf("#кофе", "#эстетика", "#утро", "#лайфстайл"),
        count = "19 публикаций",
        iconBackground = Color(0xFFFFEEE1),
        iconColor = Color(0xFFF28A25),
        clickTag = "#лайфстайл",
    ),
)
