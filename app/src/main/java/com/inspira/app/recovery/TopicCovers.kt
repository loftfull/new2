@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.inspira.app.recovery

import android.net.Uri
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.R
import org.json.JSONObject
import java.io.File

internal enum class TopicCoverPreset(val label: String, @param:DrawableRes val image: Int, val tone: TopicColor) {
    AI("AI и разработка", R.drawable.topic_cover_ai, TopicColor.Blue),
    Design("Дизайн и UI/UX", R.drawable.topic_cover_design, TopicColor.Violet),
    Finance("Бизнес и финансы", R.drawable.topic_cover_finance, TopicColor.Sky),
    Car("Авто и техника", R.drawable.topic_cover_car, TopicColor.Rose),
    Travel("Путешествия и отдых", R.drawable.topic_cover_travel, TopicColor.Teal),
    Learning("Обучение и развитие", R.drawable.topic_cover_learning, TopicColor.Violet),
    Film("Кино и сериалы", R.drawable.topic_cover_film, TopicColor.Violet),
    Prompts("Промпты и нейросети", R.drawable.topic_cover_prompts, TopicColor.Violet),
    Health("Медицина и здоровье", R.drawable.topic_cover_health, TopicColor.Blue),
    Food("Кулинария и рецепты", R.drawable.topic_cover_food, TopicColor.Clay),
    Home("Дом и недвижимость", R.drawable.topic_cover_home, TopicColor.Green),
    Photo("Фото и съёмка", R.drawable.topic_cover_photo, TopicColor.Blue),
    Sport("Спорт и фитнес", R.drawable.topic_cover_sport, TopicColor.Violet),
    Shopping("Покупки и стиль", R.drawable.topic_cover_shopping, TopicColor.Rose),
    Security("Безопасность", R.drawable.topic_cover_security, TopicColor.Blue),
    Audio("Музыка и подкасты", R.drawable.topic_cover_audio, TopicColor.Violet),
    Nature("Природа и сад", R.drawable.topic_cover_nature, TopicColor.Green),
    Planning("Планирование", R.drawable.topic_cover_planning, TopicColor.Sky),
    News("Новости и медиа", R.drawable.topic_cover_news, TopicColor.Blue),
    Science("Наука", R.drawable.topic_cover_science, TopicColor.Teal),
    English("Английский язык", R.drawable.topic_cover_english, TopicColor.Blue),
    Construction("Строительство и ремонт", R.drawable.topic_cover_construction, TopicColor.Clay),
    Humor("Юмор", R.drawable.topic_cover_humor, TopicColor.Violet),
    Hobbies("Хобби и творчество", R.drawable.topic_cover_hobbies, TopicColor.Rose),
}

internal fun topicCoverFor(name: String): TopicCoverPreset? {
    TopicCoverPreset.entries.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { return it }
    val normalized = name.lowercase()
    return when {
        listOf("английск", "english").any(normalized::contains) -> TopicCoverPreset.English
        listOf("строитель", "ремонт", "renovation").any(normalized::contains) -> TopicCoverPreset.Construction
        listOf("юмор", "мемы", "humor").any(normalized::contains) -> TopicCoverPreset.Humor
        listOf("хобби", "рукодел", "hobby").any(normalized::contains) -> TopicCoverPreset.Hobbies
        listOf("музык", "подкаст", "аудио", "music").any(normalized::contains) -> TopicCoverPreset.Audio
        listOf("природ", "садов", "эколог", "nature").any(normalized::contains) -> TopicCoverPreset.Nature
        listOf("наук", "науч", "science").any(normalized::contains) -> TopicCoverPreset.Science
        else -> when (TopicIcon.forName(name)) {
            TopicIcon.AI, TopicIcon.Technology -> TopicCoverPreset.AI
            TopicIcon.Design -> TopicCoverPreset.Design
            TopicIcon.Finance -> TopicCoverPreset.Finance
            TopicIcon.Car -> TopicCoverPreset.Car
            TopicIcon.Travel -> TopicCoverPreset.Travel
            TopicIcon.Learning -> TopicCoverPreset.Learning
            TopicIcon.Film -> TopicCoverPreset.Film
            TopicIcon.Prompts -> TopicCoverPreset.Prompts
            TopicIcon.Medicine, TopicIcon.Health -> TopicCoverPreset.Health
            TopicIcon.Food -> TopicCoverPreset.Food
            TopicIcon.Home -> TopicCoverPreset.Home
            TopicIcon.Photo -> TopicCoverPreset.Photo
            TopicIcon.Sport -> TopicCoverPreset.Sport
            TopicIcon.Shopping -> TopicCoverPreset.Shopping
            TopicIcon.Security -> TopicCoverPreset.Security
            TopicIcon.Planning -> TopicCoverPreset.Planning
            TopicIcon.News -> TopicCoverPreset.News
            else -> null
        }
    }
}

internal fun SharedPreferences.readTopicCovers(): Map<String, TopicCoverPreset> = runCatching {
    val json = JSONObject(getString("topic-covers", "{}").orEmpty())
    json.keys().asSequence().mapNotNull { name ->
        TopicCoverPreset.entries.firstOrNull { it.name == json.optString(name) }?.let { name to it }
    }.toMap()
}.getOrDefault(emptyMap())

internal fun SharedPreferences.writeTopicCovers(covers: Map<String, TopicCoverPreset>) {
    edit().putString("topic-covers", JSONObject(covers.mapValues { it.value.name }).toString()).apply()
}

internal fun SharedPreferences.readTopicLabels(): Map<String, String> = runCatching {
    val json = JSONObject(getString("topic-labels", "{}").orEmpty())
    json.keys().asSequence().associateWith { json.getString(it) }
}.getOrDefault(emptyMap())

internal fun SharedPreferences.writeTopicLabels(labels: Map<String, String>) {
    edit().putString("topic-labels", JSONObject(labels).toString()).apply()
}

@Composable
internal fun IllustratedTopicCard(
    name: String,
    cover: TopicCoverPreset?,
    active: Boolean,
    modifier: Modifier = Modifier,
    fallbackIcon: TopicIcon? = null,
    topic: String = name,
    allTopics: Boolean = false,
    compact: Boolean = false,
    photo: File? = null,
) {
    val color = cover?.tone ?: fallbackIcon?.color ?: topicAppearance(topic).color
    val base = if (allTopics) Color(0xFF213F69) else lerp(color.ink, HubPalette.Ink, .55f)
    val shape = RoundedCornerShape(if (compact) 11.dp else 16.dp)
    val rim = if (active) HubPalette.Selected else Color.White.copy(alpha = .76f)
    val artwork = if (allTopics) R.drawable.topic_cover_all else topicArtwork(topic, cover, fallbackIcon)
    val largeType = LocalDensity.current.fontScale > 1.3f
    val geometry = if (compact) Modifier else Modifier.aspectRatio(if (largeType) .86f else .93f)
    Box(modifier.then(geometry).clip(shape).background(base)
        .border(if (active) 2.dp else 1.dp, rim, shape)) {
        if (photo != null) {
            LocalPicture(photo, "", Modifier.matchParentSize().testTag("topic-cover-photo"), target = 640)
        } else if (artwork != null) {
            val focalAlignment = if (cover in topAlignedTopicCovers) Alignment.TopCenter else Alignment.Center
            Image(painterResource(artwork), null, Modifier.matchParentSize()
                .testTag("topic-cover-${cover?.name ?: if (allTopics) "all" else "inbox"}"),
                alignment = focalAlignment, contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(
                lerp(color.ink, color.surface, .72f), color.ink, base,
            ))))
            Box(Modifier.fillMaxWidth().fillMaxHeight(.72f), contentAlignment = Alignment.Center) {
                TopicIllustration(topic, 36.dp, fallbackIcon)
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(TopicTitleFade)) {
            BasicText(
                name,
                Modifier.fillMaxWidth().padding(start = 5.dp, end = 5.dp, top = 7.dp, bottom = 4.dp),
                style = HubType.Metadata.copy(color = Color.White, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                    shadow = Shadow(Color.Black.copy(alpha = .80f), Offset(0f, 1f), blurRadius = 3f)),
                maxLines = if (name.any(Char::isWhitespace)) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = HubType.Metadata.fontSize, stepSize = .5.sp),
            )
        }
        if (active) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp)
            .background(HubPalette.Accent, androidx.compose.foundation.shape.CircleShape)
            .border(1.dp, HubPalette.Selected, androidx.compose.foundation.shape.CircleShape)
            .testTag("topic-selected-mark"), contentAlignment = Alignment.Center) {
            Glyph("check", Color.White, 11.dp)
        }
    }
}

private val TopicTitleFade = Brush.verticalGradient(
    0f to Color.Transparent, .39f to Color(0xA6071424), 1f to Color(0xC2071424),
)

private val topAlignedTopicCovers = setOf(TopicCoverPreset.Finance, TopicCoverPreset.Audio,
    TopicCoverPreset.Planning, TopicCoverPreset.Science)

private fun topicArtwork(name: String, preset: TopicCoverPreset?, fallback: TopicIcon?): Int? =
    preset?.image ?: if (name == "Без темы" && fallback == null) R.drawable.topic_cover_inbox else null

@Composable
internal fun TopicThumbnail(name: String?, preset: TopicCoverPreset?, fallback: TopicIcon?, photo: File? = null) {
    val art = if (name == null && preset == null && fallback == null) R.drawable.topic_cover_all
        else topicArtwork(name ?: ALL_TOPICS_LABEL, preset, fallback)
    if (photo != null) {
        LocalPicture(photo, "", Modifier.size(32.dp).clip(RoundedCornerShape(7.dp))
            .testTag("topic-index-cover-photo"), target = 96)
    } else if (art != null) {
        Image(painterResource(art), null, Modifier.size(32.dp).clip(RoundedCornerShape(7.dp))
            .testTag("topic-index-cover-${preset?.name ?: "all"}"), contentScale = ContentScale.Crop)
    } else TopicIllustration(name ?: ALL_TOPICS_LABEL, 32.dp, fallback)
}

@Composable
internal fun TopicLabelSheet(topic: String, saved: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var label by rememberSaveable(topic) { mutableStateOf(saved.ifBlank { topic }) }
    RecoverySheet(onDismiss = onClose, containerColor = catalogFrost, sheetMaxWidth = 840.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecoverySheetHeader("Подпись плитки", "Закрыть подпись плитки", onClose)
            OutlinedTextField(label, { label = it.take(100) }, Modifier.fillMaxWidth().testTag("topic-label-field"),
                label = { Text("Название на плитке") }, minLines = 1, maxLines = 3)
            Text("Для темы «$topic»", color = HubPalette.Muted, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onSave("") }, enabled = saved.isNotBlank()) { Text("Сбросить") }
                Button(onClick = { onSave(label.trim()) }, enabled = label.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Сохранить подпись") }
            }
        }
    }
}

@Composable
internal fun TopicCoverGrid(selectedCover: TopicCoverPreset?, modifier: Modifier, onSelect: (TopicCoverPreset) -> Unit) {
    val minWidth = if (LocalDensity.current.fontScale > 1.4f) 176.dp else 142.dp
    LazyVerticalGrid(columns = GridCells.Adaptive(minWidth), modifier = modifier.fillMaxWidth().testTag("topic-cover-grid"),
        contentPadding = PaddingValues(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(TopicCoverPreset.entries, key = { it.name }) { preset ->
            IllustratedTopicCard(preset.label, preset, selectedCover == preset,
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onSelect(preset) }
                    .semantics { selected = selectedCover == preset }.testTag("topic-preset-${preset.name}"))
        }
    }
}

@Composable
internal fun TopicCoverPicker(
    topic: String,
    cover: TopicCoverPreset?,
    photo: File?,
    busy: Boolean,
    error: String?,
    onClose: () -> Unit,
    onLegacy: () -> Unit,
    onEditLabel: () -> Unit,
    onResetPhoto: () -> Unit,
    onImport: (Uri) -> Unit,
    onSave: (TopicCoverPreset?) -> Unit,
) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri)
    }
    RecoverySheet(onDismiss = onClose, busy = busy, containerColor = catalogFrost, sheetMaxWidth = 840.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
            RecoverySheetHeader("Обложка темы", "Закрыть оформление темы", onClose, busy)
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (photo != null) TopicThumbnail(topic, cover, null, photo)
                Text(topic, Modifier.weight(1f), style = HubType.Section)
            }
            OutlinedButton(onClick = { pick.launch(arrayOf("image/*")) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().testTag("import-topic-cover")) {
                Text(if (photo == null) "Выбрать изображение" else "Заменить изображение")
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = HubPalette.Danger, style = HubType.Body) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (!busy) {
                    if (photo != null) CatalogPill("Убрать своё изображение", "close", onClick = onResetPhoto)
                    else CatalogPill("Автоматически", "star", active = cover == null) { onSave(null) }
                    CatalogPill("Пиктограммы", "image", onClick = onLegacy)
                    CatalogPill("Изменить подпись", "edit", onClick = onEditLabel)
                }
            }
            Text("Иллюстрации", Modifier.padding(vertical = 4.dp), style = HubType.Section)
            TopicCoverGrid(cover.takeIf { photo == null }, Modifier.weight(1f, fill = false).heightIn(max = 500.dp)) {
                if (!busy) onSave(it)
            }
        }
    }
}

@Composable
internal fun TopicDesignSheet(illustrated: Boolean, onClose: () -> Unit, onSelect: (Boolean) -> Unit) {
    RecoverySheet(onDismiss = onClose, containerColor = catalogFrost, sheetMaxWidth = 840.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
            RecoverySheetHeader("Оформление тем", "Закрыть оформление тем", onClose)
            listOf(true to "Иллюстрированные обложки", false to "Компактные плитки с пиктограммами").forEach { (value, title) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .semantics { selected = value == illustrated }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Glyph(if (value == illustrated) "check" else if (value) "image" else "grid2", HubPalette.Accent, 22.dp)
                    Text(title, Modifier.weight(1f), color = HubPalette.Ink, fontSize = 16.sp)
                }
            }
        }
    }
}
