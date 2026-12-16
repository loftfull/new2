package com.inspira.app.recovery

import java.util.Locale
import org.json.JSONObject

/**
 * Scores distinct content cues. Instagram puts the author's name in the heading and repeats
 * captions across endpoints. Neither an author nor repeated hashtags count as evidence.
 */
internal object InstagramTopicEvidence {
    private data class Rule(val topics: List<String>, val cues: List<Regex>)
    private fun rule(topics: String, vararg cues: String) = Rule(topics.split('|'), cues.map {
        Regex("(?<![\\p{L}\\p{N}])(?:$it)(?![\\p{L}\\p{N}])")
    })

    private val rules = listOf(
        rule("Нейросети|Промпты и нейросети|Искусственный интеллект", "промпт\\p{L}*|prompts?", "chatgpt|deepseek|claude|llms?", "нейросет\\p{L}*|large language model|генеративн\\p{L}+ ии", "генераци\\p{L}+ изображени\\p{L}+|image generation"),
        rule("AI и разработка|Разработка|Программирование", "github|gitlab", "kotlin|python|javascript|typescript|jetpack compose", "программировани\\p{L}*|software development", "репозитори\\p{L}*|source code|pull requests?"),
        rule("Дизайн и UI/UX|Дизайн", "figma|ui[/ ]ux|interface design", "типографик\\p{L}*|typography", "дизайн\\p{L}*|design system", "макет\\p{L}*|wireframes?|user interface"),
        rule("Бизнес и финансы|Бизнес|Финансы|Инвестиции", "инвестиц\\p{L}*|investment\\p{L}*|stocks", "предпринимательств\\p{L}*|entrepreneur\\p{L}*|бизнес[- ]план", "доходност\\p{L}*|дивиденд\\p{L}*|dividends?|cash flow", "финанс\\p{L}*|financial|маркетинг\\p{L}*|marketing"),
        rule("Авто и техника|Автомобили|Авто", "автомобил\\p{L}*|тест[- ]драйв\\p{L}*|кроссовер\\p{L}*|pickup truck", "car engine|auto repair|motor vehicle|classic truck", "двигател\\p{L}*|трансмисси\\p{L}*|коробк\\p{L}+ передач|brake pads", "ford|toyota|bmw|mercedes"),
        rule("Путешествия и отдых|Путешествия|Туризм", "путешестви\\p{L}*|travel|туризм", "travel itinerary|itinerary|маршрут\\p{L}*|экскурси\\p{L}*", "турист\\p{L}*|tourists?|destinations?|отел\\p{L}*|hotel\\p{L}*", "авиабилет\\p{L}*|travel guide|places to visit"),
        rule("Кулинария и рецепты|Кулинария|Рецепты", "рецепт\\p{L}*|recipes?", "ингредиент\\p{L}*|ingredients?|tablespoons?", "духовк\\p{L}*|запека\\p{L}*|bake|baking", "готовим|обжар\\p{L}*|разогре\\p{L}*|cook|cooking|simmer", "тесто|dough|flour|мук[аиуы]|pasta|соус\\p{L}*"),
        rule("Кино и сериалы|Кино", "фильм\\p{L}*|movies?|cinema", "трейлер\\p{L}*|trailers?|кинопремьер\\p{L}*", "сериал\\p{L}*|tv series|season finale", "режисс[её]р\\p{L}*|directed by|screenplay"),
        rule("Медицина и здоровье|Медицина|Здоровье", "врач\\p{L}*|doctor\\p{L}*|clinical", "терапи\\p{L}*|therapy|лечени\\p{L}*|treatment", "диагноз\\p{L}*|diagnos\\p{L}*|симптом\\p{L}*|symptoms?", "паркинсон\\p{L}*|parkinson|migraine|мигрен\\p{L}*"),
        rule("Дом и недвижимость|Недвижимость|Дом", "недвижимост\\p{L}*|real estate|новостройк\\p{L}*", "ипотек\\p{L}*|mortgage|floor plan", "квартир\\p{L}*|apartment\\p{L}*|home organization", "ремонт квартир\\p{L}*|renovation|woodworking|столяр\\p{L}*"),
        rule("Фото и съёмка|Фотография|Фото", "фотограф\\p{L}*|photograph\\p{L}*", "объектив\\p{L}*|camera lens|aperture", "выдержк\\p{L}*|shutter speed|focal length", "[сc][ъь][её]мк\\p{L}*|shot on iphone"),
        rule("Спорт и фитнес|Спорт|Фитнес", "трениров\\p{L}*|workouts?|fitness", "упражнени\\p{L}*|exercises?|приседани\\p{L}*", "гантел\\p{L}*|dumbbells?|strength training", "rugby|soccer|football|футбол\\p{L}*|регби"),
        rule("Наука", "телескоп\\p{L}*|telescope\\p{L}*|hubble", "галактик\\p{L}*|galax(?:y|ies)|nebula\\p{L}*", "астронавт\\p{L}*|astronauts?|space station|космонавт\\p{L}*", "научн\\p{L}*|science|эксперимент\\p{L}*|experiment"),
        rule("Природа и сад|Природа|Сад", "дик\\p{L}+ природ\\p{L}*|wildlife|национальн\\p{L}+ парк\\p{L}*", "садов\\p{L}*|gardening|seedlings?|рассад\\p{L}*", "pollinators?|опылител\\p{L}*|ecosystems?|экосистем\\p{L}*", "rainforest|gorillas?|экологи\\p{L}*"),
        rule("Музыка и подкасты|Музыка|Подкасты", "подкаст\\p{L}*|podcasts?", "гитар\\p{L}*|guitar\\p{L}*|фортепиано", "запись звука|sound recording|sound design", "альбом\\p{L}*|new album|music production"),
        rule("Планирование|Продуктивность", "планировани\\p{L}*|weekly planning", "ежедневник\\p{L}*|weekly planner", "тайм[- ]менеджмент|time management", "список задач|task list"),
        rule("Обучение и развитие|Обучение|Образование", "обучени\\p{L}*|teaching|образовани\\p{L}*", "учебн\\p{L}*|curriculum|урок\\p{L}*", "экзамен\\p{L}*|exams?|lecture\\p{L}*", "саморазвити\\p{L}*|study skills"),
        rule("Безопасность", "кибербезопасност\\p{L}*|cybersecurity", "фишинг\\p{L}*|phishing", "двухфакторн\\p{L}*|two.factor authentication", "парол\\p{L}*|password manager"),
        rule("Покупки и стиль|Стиль|Мода", "гардероб\\p{L}*|wardrobe|outfits?", "одежд\\p{L}*|fashion|стилист\\p{L}*", "обзор покупок|shopping haul", "капсульн\\p{L}+ гардероб\\p{L}*|capsule wardrobe"),
        rule("Новости и медиа|Новости", "новостн\\p{L}*|news briefing", "журналист\\p{L}*|journalist\\p{L}*", "репортаж\\p{L}*|press conference", "редакци\\p{L}*|newsroom"),
    )
    private val decorative = Regex("""(?:https?://\S+|(?<!\w)[@#][\p{L}\p{N}_.-]+)""")
    private val spaces = Regex("\\s+")
    private fun normalize(text: String) = decorative.replace(text.take(4_000), " ")
        .lowercase(Locale.ROOT).replace('ё', 'е').replace(spaces, " ").trim()

    data class Match(val topic: String, val score: Int)

    fun match(captions: List<String>, visualText: List<String>, available: Set<String>, speech: List<String> = emptyList()): Match? {
        if (available.isEmpty()) return null
        val caption = captions.map(::normalize).filter(String::isNotEmpty).distinct().joinToString(" ")
        val visuals = visualText.map(::normalize).filter(String::isNotEmpty).distinct()
        val spoken = speech.map(::normalize).filter(String::isNotEmpty).distinct()
        val ranks = rules.map { rule ->
            val written = rule.cues.filterTo(hashSetOf()) { it.containsMatchIn(caption) }
            val visible = rule.cues.filterTo(hashSetOf()) { cue -> visuals.any { cue.containsMatchIn(it) } }
            val audible = rule.cues.filterTo(hashSetOf()) { cue -> spoken.any { cue.containsMatchIn(it) } }
            val distinct = (written + visible + audible).size
            val channels = listOf(written, visible, audible).count { it.isNotEmpty() }
            val score = distinct * 3 + if (distinct >= 2 && channels > 1) 2 else 0
            Triple(rule, score, distinct >= 2 && (written.isNotEmpty() || visible.isNotEmpty() || audible.size >= 3))
        }.sortedByDescending { it.second }
        val (rule, score, eligible) = ranks.first()
        if (!eligible || score - ranks[1].second < 3) return null
        val named = rule.topics.firstNotNullOfOrNull { label ->
            available.filter { it.equals(label, ignoreCase = true) }.singleOrNull()
        } ?: return null
        return Match(named, score)
    }
}

internal fun JSONObject.applyInstagramTopic(match: InstagramTopicEvidence.Match?, verifiedContent: Boolean) {
    if (optBoolean("recoveryTopicEdited") || (text("topic").isNotBlank() && text("topic") != "Без темы" &&
            !text("topic").startsWith("Из "))) return
    // A weaker network response during retry must preserve a decision supported by an earlier import.
    val previousTopic = text("recoveryAutoTopic").takeIf { optBoolean("recoveryInstagramTopic") }.orEmpty()
    val previousScore = optInt("recoveryAutoTopicConfidence")
    if (!verifiedContent && (match == null || previousTopic.isNotBlank() &&
            match.topic != previousTopic && match.score <= previousScore)) return
    put("recoveryInstagramTopic", true)
    if (match == null) {
        remove("recoveryAutoTopic")
        remove("recoveryAutoTopicConfidence")
    } else {
        put("recoveryAutoTopic", match.topic)
        put("recoveryAutoTopicConfidence", match.score)
    }
}
