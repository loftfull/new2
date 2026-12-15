package com.inspira.app.recovery

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.inspira.app.R
import java.text.Normalizer
import java.util.Locale

internal enum class TopicColor(val ink: Color, val surface: Color) {
    Slate(Color(0xFF41546D), Color(0xFFE9EFF6)),
    Blue(Color(0xFF245F9A), Color(0xFFE2EEF9)),
    Sky(Color(0xFF116387), Color(0xFFDEF1FB)),
    Teal(Color(0xFF12685D), Color(0xFFDDF2EE)),
    Green(Color(0xFF386744), Color(0xFFE5F1E5)),
    Amber(Color(0xFF80511B), Color(0xFFF9EBD6)),
    Clay(Color(0xFF964326), Color(0xFFF8E7DE)),
    Rose(Color(0xFF8A3D56), Color(0xFFF8E7ED)),
    Violet(Color(0xFF6245A0), Color(0xFFEEE8FB)),
}

internal enum class TopicIcon(
    @param:DrawableRes val drawable: Int,
    val color: TopicColor,
    val words: Set<String> = emptySet(),
    val stems: List<String> = emptyList(),
) {
    Inbox(R.drawable.topic_inbox, TopicColor.Slate),
    AI(R.drawable.topic_thought, TopicColor.Blue,
        setOf("ии", "ai", "ml", "llm", "chatgpt", "deepseek", "нейросеть"), listOf("нейросет", "нейронн")),
    Security(R.drawable.topic_shield, TopicColor.Slate,
        setOf("security", "military", "defense"), listOf("военн", "оборон", "безопасност", "кибербез")),
    Food(R.drawable.topic_food, TopicColor.Green,
        setOf("еда", "food", "cooking", "recipe", "recipes"), listOf("кулин", "рецепт", "напит", "ресторан")),
    Film(R.drawable.topic_video, TopicColor.Clay,
        setOf("video", "cinema", "film", "films", "reels", "storytelling"), listOf("видео", "кино", "сторителлинг", "фильм")),
    Design(R.drawable.topic_design, TopicColor.Violet,
        setOf("design", "ui", "ux", "art", "illustration", "figma", "искусство"),
        listOf("дизайн", "типограф", "иллюстрац")),
    Shopping(R.drawable.topic_shopping, TopicColor.Amber,
        setOf("shopping", "fashion", "style", "мода", "стиль"), listOf("товар", "покупк", "магазин", "маркетплейс", "одежд")),
    Planning(R.drawable.topic_planning, TopicColor.Sky,
        setOf("planning", "productivity"), listOf("планирован", "мышл", "продуктив")),
    Technology(R.drawable.topic_technology, TopicColor.Teal,
        setOf("tech", "technology", "development", "programming", "automation", "software", "code", "coding", "dev"),
        listOf("технолог", "разработ", "программ", "компьют", "автоматиз")),
    Learning(R.drawable.topic_graduation, TopicColor.Violet,
        setOf("education", "learning", "book", "books", "courses"), listOf("навык", "обуч", "книг", "учеб", "образован")),
    Prompts(R.drawable.topic_magic, TopicColor.Violet, setOf("prompt", "prompts"), listOf("промпт", "промт")),
    Car(R.drawable.topic_car, TopicColor.Blue,
        setOf("авто", "машина", "машины", "машин", "car", "cars", "automotive", "vehicle", "vehicles"),
        listOf("автомобил", "транспорт", "кроссовер")),
    Finance(R.drawable.topic_finance, TopicColor.Teal,
        setOf("finance", "financial", "business", "investing", "economics"), listOf("финанс", "эконом", "инвест", "вклад", "бизнес")),
    Travel(R.drawable.topic_travel, TopicColor.Sky,
        setOf("travel", "tourism", "vacation", "отдых", "поездки"), listOf("путешеств", "туризм", "отпуск")),
    Medicine(R.drawable.topic_medicine, TopicColor.Rose,
        setOf("medicine", "medical", "doctor", "hospital"), listOf("медицин", "лечен", "лекар", "терапевт", "врач", "больниц")),
    Health(R.drawable.topic_health, TopicColor.Rose,
        setOf("health", "wellness"), listOf("здоров", "самочувств")),
    Sport(R.drawable.topic_sport, TopicColor.Green,
        setOf("sport", "sports", "fitness"), listOf("спорт", "фитнес", "трениров")),
    News(R.drawable.topic_news, TopicColor.Slate,
        setOf("news", "politics"), listOf("новост", "событи", "политик")),
    Photo(R.drawable.topic_photo, TopicColor.Clay,
        setOf("photo", "photography"), listOf("фото", "сним")),
    Home(R.drawable.topic_home, TopicColor.Green,
        setOf("дом", "home", "property", "realty"), listOf("ремонт", "интерьер", "недвижим", "новострой")),
    Folder(R.drawable.topic_folder, TopicColor.Slate),
    Archive(R.drawable.topic_archive, TopicColor.Slate),
    Bookmark(R.drawable.topic_bookmark, TopicColor.Slate),
    Layers(R.drawable.topic_layers, TopicColor.Slate);

    companion object {
        private val genericNames = setOf("без темы", "не разобрано", "uncategorized", "untitled", "inbox")
        private val phrases = mapOf(
            "искусственный интеллект" to AI,
            "искусственного интеллекта" to AI,
            "artificial intelligence" to AI,
            "machine learning" to AI,
            "машинное обучение" to AI,
            "машинного обучения" to AI,
            "машинному обучению" to AI,
            "машинным обучением" to AI,
            "машинном обучении" to AI,
            "real estate" to Home,
        )
        private val exactWords = entries.flatMap { icon -> icon.words.map { it to icon } }.toMap()
        private val wordStems = entries.flatMap { icon -> icon.stems.map { it to icon } }
            .sortedByDescending { (stem, _) -> stem.length }

        fun forName(name: String): TopicIcon {
            val tokens = topicTokens(name)
            if (tokens.joinToString(" ") in genericNames) return Inbox
            return tokens.asSequence().mapIndexedNotNull { index, token ->
                phrases["$token ${tokens.getOrNull(index + 1).orEmpty()}"]
                    ?: exactWords[token]
                    ?: wordStems.firstOrNull { (stem, _) -> token.startsWith(stem) }?.second
            }.firstOrNull() ?: Folder
        }
    }
}

private val topicWord = Regex("[\\p{L}\\p{N}]+")
private fun topicTokens(name: String): List<String> = topicWord.findAll(
    Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace('ё', 'е'),
).map { it.value }.toList()

internal data class TopicAppearance(
    val icon: TopicIcon,
    val color: TopicColor,
    val initials: String = "",
)

private val fallbackColors = listOf(TopicColor.Blue, TopicColor.Sky, TopicColor.Teal, TopicColor.Green,
    TopicColor.Amber, TopicColor.Clay, TopicColor.Rose, TopicColor.Violet)
private val fallbackIcons = listOf(TopicIcon.Folder, TopicIcon.Archive, TopicIcon.Bookmark, TopicIcon.Layers)

/** Unknown names get a stable neutral pictogram, never an unrelated subject or a letter monogram. */
internal fun topicAppearance(name: String): TopicAppearance {
    val icon = TopicIcon.forName(name)
    if (icon != TopicIcon.Folder) return TopicAppearance(icon, icon.color)
    val normalized = topicTokens(name).joinToString(" ")
    if (normalized.isBlank()) return TopicAppearance(icon, icon.color)
    val seed = normalized.hashCode() and Int.MAX_VALUE
    return TopicAppearance(fallbackIcons[seed % fallbackIcons.size], fallbackColors[(seed / fallbackIcons.size) % fallbackColors.size])
}

@Composable
internal fun TopicIllustration(name: String, size: Dp = 24.dp, icon: TopicIcon? = null, paintBackground: Boolean = true) {
    val appearance = remember(name, icon) { icon?.let { TopicAppearance(it, it.color) } ?: topicAppearance(name) }
    Box(
        Modifier.size(size)
            .then(if (paintBackground) Modifier.background(appearance.color.surface, RoundedCornerShape(size / 4)) else Modifier)
            .testTag("topic-icon-${appearance.icon.name}-$name")
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(appearance.icon.drawable), contentDescription = null,
            modifier = Modifier.fillMaxSize(.75f), tint = appearance.color.ink,
        )
    }
}
