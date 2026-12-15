package com.inspira.app.data

import com.inspira.app.domain.MaterialId
import com.inspira.app.domain.MaterialKind
import com.inspira.app.domain.SavedMaterial
import com.inspira.app.domain.Tag
import com.inspira.app.domain.Topic
import com.inspira.app.domain.TopicId

/** Locked deterministic content derived from accepted canonical references. */
object ReferenceFixtureRepository {
    val topics: List<Topic> = listOf(
        Topic(TopicId("ai"), "AI", 24, "robot"),
        Topic(TopicId("marketing"), "Маркетинг", 18, "bars"),
        Topic(TopicId("design"), "Дизайн", 32, "palette", isHighlighted = true),
        Topic(TopicId("travel"), "Путешествия", 27, "mountains"),
        Topic(TopicId("recipes"), "Рецепты", 16, "cutlery"),
        Topic(TopicId("finance"), "Финансы", 21, "coins"),
    )

    /** Home `Сохранённое` cards; order/content belongs to the Home reference only. */
    val saved: List<SavedMaterial> = listOf(
        SavedMaterial(MaterialId("workspace"), "Рабочее пространство, которое вдохновляет", listOf(Tag("#дизайн"), Tag("#интерьер"), Tag("#идеи")), MaterialKind.IMAGE, isCarousel = true),
        SavedMaterial(MaterialId("good-design"), "Хороший дизайн — лучшее мышление", listOf(Tag("#цитаты"), Tag("#дизайн"), Tag("#вдохновение")), MaterialKind.IMAGE),
        SavedMaterial(MaterialId("morning"), "Утренние ритуалы и красивая подача", listOf(Tag("#эстетика"), Tag("#фото"), Tag("#лайфстайл")), MaterialKind.VIDEO),
        SavedMaterial(MaterialId("mountains"), "Горы учат видеть главное", listOf(Tag("#путешествия"), Tag("#природа"), Tag("#горы")), MaterialKind.IMAGE, "Это место напомнило мне, как важно иногда останавливаться…"),
        SavedMaterial(MaterialId("small-steps"), "Маленькие шаги — большие изменения", listOf(Tag("#мотивация"), Tag("#дизайн"), Tag("#продуктивность")), MaterialKind.IMAGE),
        SavedMaterial(MaterialId("sketches"), "Эскизы и идеи для новых проектов", listOf(Tag("#скетчинг"), Tag("#идеи"), Tag("#дизайн")), MaterialKind.IMAGE, "Люблю, когда идеи сначала на бумаге. Здесь несколько набросков для нового проекта…"),
    )

    val savedLibraryFilters: List<String> = listOf(
        "Все",
        "Фото",
        "Видео",
        "Карусели",
        "С комментариями",
    )

    const val savedLibraryTotal: Int = 24

    /** Six deterministic cards visible in the accepted `Сохранённое` reference. */
    val savedLibrary: List<SavedMaterial> = listOf(
        SavedMaterial(MaterialId("workspace"), "Рабочее пространство, которое вдохновляет", listOf(Tag("#дизайн"), Tag("#интерьер"), Tag("#уют")), MaterialKind.IMAGE, isCarousel = true),
        SavedMaterial(MaterialId("good-design"), "Хороший дизайн — лучшее мышление", listOf(Tag("#цитаты"), Tag("#дизайн"), Tag("#вдохновение")), MaterialKind.IMAGE),
        SavedMaterial(MaterialId("morning-coffee"), "Утренние ритуалы и красивая подача", listOf(Tag("#эстетика"), Tag("#фото"), Tag("#лайфстайл")), MaterialKind.VIDEO),
        SavedMaterial(MaterialId("mountains"), "Горы учат видеть главное", listOf(Tag("#путешествия"), Tag("#природа"), Tag("#жизнь")), MaterialKind.IMAGE, "Это место напомнило мне, как важно иногда останавливаться…"),
        SavedMaterial(MaterialId("sketches"), "Эскизы и идеи для новых проектов", listOf(Tag("#скетчи"), Tag("#идеи"), Tag("#дизайн")), MaterialKind.IMAGE, "Люблю, когда идея сначала на бумаге. Здесь несколько набросков для нового проекта."),
        SavedMaterial(MaterialId("pasta"), "Простой рецепт пасты за 15 минут", listOf(Tag("#рецепты"), Tag("#еда"), Tag("#быстро")), MaterialKind.VIDEO),
    )
}
