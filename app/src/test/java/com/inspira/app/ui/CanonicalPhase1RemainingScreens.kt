package com.inspira.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inspira.app.R

private enum class ReferenceMetadataGlyph { TOPIC, INSTAGRAM, IMAGE }
private enum class ReferenceActionGlyph { OCR, NOTE, TOPIC, SHARE }

@Composable
fun CanonicalTagsScreenContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .testTag("tags-title-band")
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Теги", color = InspiraColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ReferenceSearchGlyph()
        }
        Spacer(Modifier.height(5.dp))
        Text(
            "Теги добавляются автоматически из сохранённых публикаций\nи помогают быстрее находить нужное.",
            color = InspiraColors.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            modifier = Modifier.testTag("tags-subtitle-band"),
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .testTag("tags-search")
                .fillMaxWidth(),
        ) {
            ReferenceSearchField("Поиск по тегам", 35.dp, filled = false)
        }
        Spacer(Modifier.height(15.dp))
        Box(
            modifier = Modifier
                .testTag("tags-popular-heading")
                .fillMaxWidth(),
        ) {
            ReferenceSectionHeader("Популярные теги", "Все теги  →")
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier.testTag("tags-popular-grid"),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ReferenceTagStat("#дизайн", "32 публикации", true, Modifier.weight(1f))
                ReferenceTagStat("#интерьер", "27 публикаций", false, Modifier.weight(1f))
                ReferenceTagStat("#мотивация", "24 публикации", false, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                ReferenceTagStat("#путешествия", "21 публикация", false, Modifier.weight(1f))
                ReferenceTagStat("#рецепты", "16 публикаций", false, Modifier.weight(1f))
                ReferenceTagStat("#финансы", "14 публикаций", false, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(17.dp))
        Box(
            modifier = Modifier
                .testTag("tags-cluster-heading")
                .fillMaxWidth(),
        ) {
            ReferenceSectionHeader("Кластеры", "Все кластеры  →")
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier.testTag("tags-cluster-grid"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReferenceClusterCard("Рабочее\nпространство", listOf("#дизайн", "#интерьер", "#продуктивность"), "48 публикаций", Color(0xFFE9F0FF), InspiraColors.Accent, Modifier.weight(1f))
                ReferenceClusterCard("Визуальный стиль", listOf("#дизайн", "#фото", "#эстетика", "#вдохновение"), "36 публикаций", Color(0xFFF0ECFF), Color(0xFF6756ED), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReferenceClusterCard("Продуктивность", listOf("#мотивация", "#развитие", "#планирование"), "28 публикаций", Color(0xFFE0F7F2), Color(0xFF169F91), Modifier.weight(1f))
                ReferenceClusterCard("Кофе и ритуалы", listOf("#кофе", "#эстетика", "#утро", "#лайфстайл"), "19 публикаций", Color(0xFFFFEEE1), Color(0xFFF28A25), Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .testTag("tags-material-heading")
                .fillMaxWidth(),
        ) {
            ReferenceSectionHeader("По тегу #дизайн", "Все по тегу  →")
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier
                .testTag("tags-material-row")
                .width(358.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ReferenceMiniCard("Рабочее пространство,\nкоторое вдохновляет", listOf("#дизайн", "#интерьер", "#идеи"), R.drawable.tags_workspace, 116.dp, 95.5f.dp, Modifier)
            ReferenceMiniCard("Хороший дизайн —\nлучшее мышление", listOf("#цитаты", "#дизайн", "#вдохно…"), R.drawable.tags_good_design, 116.dp, 95.5f.dp, Modifier)
            ReferenceMiniCard("Минимализм\nв интерьере", listOf("#дизайн", "#интерьер", "#миним…"), R.drawable.tags_minimalism, 116.dp, 95.5f.dp, Modifier)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
fun CanonicalSearchScreenContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .testTag("search-title-band")
                .fillMaxWidth(),
        ) {
            Text("Поиск", color = InspiraColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(9.dp))
        Box(
            modifier = Modifier
                .testTag("search-query-field")
                .fillMaxWidth(),
        ) {
            ReferenceSearchQuery()
        }
        Spacer(Modifier.height(10.dp))
        Column(modifier = Modifier.testTag("search-recent-queries")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Недавние запросы", color = InspiraColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Очистить все", color = InspiraColors.TextSecondary, fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReferenceRecentChip("маркетинг")
                ReferenceRecentChip("кофе")
                ReferenceRecentChip("путешествия")
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .testTag("search-segmented-filter")
                .fillMaxWidth(),
        ) {
            ReferenceSegmentedSearch()
        }
        Spacer(Modifier.height(14.dp))
        Column(modifier = Modifier.testTag("search-topic-section")) {
            ReferenceSectionHeader("Темы (1)", "Все темы  →")
            Spacer(Modifier.height(7.dp))
            ReferenceTopicResult()
        }
        Spacer(Modifier.height(12.dp))
        Column(modifier = Modifier.testTag("search-tag-section")) {
            ReferenceSectionHeader("Теги (4)", "Все теги  →")
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReferenceTagStat("#дизайн", "321 пост", true, Modifier.weight(1f))
                ReferenceTagStat("#вдохновение", "128 постов", false, Modifier.weight(1f))
                ReferenceTagStat("#интерьер", "86 постов", false, Modifier.weight(1f))
                ReferenceTagStat("#айдентика", "54 поста", false, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(13.dp))
        Column(modifier = Modifier.testTag("search-post-section")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Посты (24)", color = InspiraColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Row(
                    modifier = Modifier
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(.5.dp, InspiraColors.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Сначала релевантные", color = InspiraColors.TextPrimary, fontSize = 10.sp)
                    Spacer(Modifier.size(3.dp))
                    ChevronDownCanvasGlyph(modifier = Modifier.size(8.dp))
                }
                Spacer(Modifier.size(5.dp))
                ListAddCanvasGlyph(modifier = Modifier.size(12.dp))
            }
            Spacer(Modifier.height(7.dp))
            ReferenceSearchPost("Хороший дизайн —\nлучшее мышление", "Библиотека знаний  ·  12 мар. 2024", listOf("#цитаты", "#дизайн", "#вдохновение"), R.drawable.search_good_design, 101.5f.dp, 86.5f.dp)
            Spacer(Modifier.height(5.dp))
            ReferenceSearchPost("Утренние ритуалы\nи красивая подача", "Библиотека знаний  ·  5 мар. 2024", listOf("#эстетика", "#фото", "#дизайн", "#кофе"), R.drawable.search_morning_coffee, 101.5f.dp, 86.dp)
            Spacer(Modifier.height(5.dp))
            ReferenceSearchPost("Рабочее пространство,\nкоторое вдохновляет", "Библиотека знаний  ·  28 февр. 2024", listOf("#дизайн", "#интерьер", "#идеи"), R.drawable.search_workspace, 101.5f.dp, 113.dp, comment = "Здесь важен не только дизайн, но и ощущения. Минимализм помогает сфокусироваться…")
            Spacer(Modifier.height(5.dp))
        }
    }
}

@Composable
fun CanonicalMaterialDetailScreenContent() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 12.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .testTag("detail-top-bar")
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReferenceBackGlyph()
            Spacer(Modifier.size(13.dp))
            Text("Детали публикации", color = InspiraColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ReferenceBookmarkGlyph(filled = true)
            Spacer(Modifier.size(14.dp))
            OverflowCanvasGlyph(modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        ReferenceExactMedia(
            drawableResId = R.drawable.detail_workspace_hero,
            modifier = Modifier
                .testTag("detail-hero-media")
                .fillMaxWidth()
                .height(191.dp)
                .clip(RoundedCornerShape(9.dp)),
        )
        Row(
            modifier = Modifier
                .testTag("detail-carousel-dots")
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            listOf(true, false, false).forEach { active ->
                Box(Modifier.padding(horizontal = 4.dp).size(7.dp).clip(RoundedCornerShape(50)).background(if (active) InspiraColors.Accent else Color(0xFFDDE2EE)))
            }
        }
        Spacer(Modifier.height(7.dp))
        Box(
            modifier = Modifier
                .testTag("detail-title-band")
                .fillMaxWidth(),
        ) {
            Text("Рабочее пространство,\nкоторое вдохновляет", color = InspiraColors.TextPrimary, fontSize = 20.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.testTag("detail-metadata-cards"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReferenceMetadataCard(ReferenceMetadataGlyph.TOPIC, "Тема:", "Дизайн", InspiraColors.Accent, Modifier.weight(1f))
            ReferenceMetadataCard(ReferenceMetadataGlyph.INSTAGRAM, "Источник:", "Instagram", Color(0xFFE73570), Modifier.weight(1f))
            ReferenceMetadataCard(ReferenceMetadataGlyph.IMAGE, "Формат:", "Карусель", InspiraColors.Accent, Modifier.weight(1f))
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.testTag("detail-tags-band"),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            ReferencePill("#дизайн")
            ReferencePill("#интерьер")
            ReferencePill("#идеи")
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .testTag("detail-author-comment")
                .fillMaxWidth()
                .background(Color(0xFFF0F3FF), RoundedCornerShape(10.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            AuthorCommentCanvasGlyph(modifier = Modifier.size(18.dp))
            Column(Modifier.padding(start = 9.dp).weight(1f)) {
                Text("Комментарий автора", color = InspiraColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text("Здесь важен не только дизайн, но и ощущения.\nМинимализм помогает сфокусироваться, а растения\nдобавляют жизни и уюта. Рабочее пространство —\nэто место, где рождаются большие идеи.", color = InspiraColors.TextSecondary, fontSize = 11.5.sp, lineHeight = 14.sp)
            }
            ChevronRightCanvasGlyph(color = InspiraColors.TextSecondary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(9.dp))
        Row(
            modifier = Modifier.testTag("detail-action-row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReferenceActionCard(ReferenceActionGlyph.OCR, "OCR текста", Modifier.weight(1f))
            ReferenceActionCard(ReferenceActionGlyph.NOTE, "Добавить\nзаметку", Modifier.weight(1f))
            ReferenceActionCard(ReferenceActionGlyph.TOPIC, "В тему", Modifier.weight(1f))
            ReferenceActionCard(ReferenceActionGlyph.SHARE, "Поделиться", Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .testTag("detail-related-heading")
                .fillMaxWidth(),
        ) {
            ReferenceSectionHeader("Связанные материалы", "Все по теме  →")
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.testTag("detail-related-grid"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReferenceRelatedCard("Минимализм\nв интерьере", listOf("#дизайн", "#интерьер", "#минимализм"), R.drawable.detail_minimalism, 58.dp, Modifier.weight(1f))
            ReferenceRelatedCard("Хороший дизайн —\nлучшее мышление", listOf("#цитаты", "#дизайн", "#вдохновение"), R.drawable.detail_good_design, 58.dp, Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun ReferenceExactMedia(drawableResId: Int, modifier: Modifier) {
    Image(
        painter = painterResource(drawableResId),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.FillBounds,
    )
}

@Composable
private fun ReferenceSearchField(label: String, height: Dp, filled: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(10.dp))
            .background(if (filled) Color(0xFFF0F3FF) else Color.White)
            .border(if (filled) 0.dp else .6.dp, InspiraColors.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReferenceSearchGlyph()
        Spacer(Modifier.size(12.dp))
        Text(label, color = InspiraColors.TextSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun ReferenceSearchQuery() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF0F3FF))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ReferenceSearchGlyph()
        Spacer(Modifier.size(11.dp))
        Text("дизайн", color = InspiraColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        CloseCanvasGlyph(modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun ReferenceSectionHeader(title: String, action: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = InspiraColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(action, color = InspiraColors.TextSecondary, fontSize = 11.5.sp)
    }
}

@Composable
private fun ReferenceTagStat(title: String, count: String, selected: Boolean, modifier: Modifier) {
    Column(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFFF3F1FF) else Color.White)
            .border(if (selected) 1.dp else .6.dp, if (selected) Color(0xFF7767FF) else InspiraColors.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(title, color = if (selected) Color(0xFF4937E9) else InspiraColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(count, color = InspiraColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun ReferenceClusterCard(title: String, tags: List<String>, count: String, iconBg: Color, iconColor: Color, modifier: Modifier) {
    Column(
        modifier = modifier
            .height(101.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White)
            .border(.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))
            .padding(9.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(35.dp).clip(RoundedCornerShape(10.dp)).background(iconBg), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(20.dp)) {
                    drawRoundRect(iconColor, Offset(size.width * .08f, size.height * .18f), Size(size.width * .84f, size.height * .60f), CornerRadius(2.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                    drawLine(iconColor, Offset(size.width * .30f, size.height * .85f), Offset(size.width * .70f, size.height * .85f), 1.5.dp.toPx())
                }
            }
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(title, color = InspiraColors.TextPrimary, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tags.forEach { ReferenceTinyPill(it) }
                }
            }
            ChevronRightCanvasGlyph(modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OcrCanvasGlyph(color = InspiraColors.TextSecondary, modifier = Modifier.size(10.dp))
            Spacer(Modifier.size(3.dp))
            Text(count, color = InspiraColors.TextSecondary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ReferenceMiniCard(
    title: String,
    tags: List<String>,
    drawableResId: Int,
    mediaWidth: Dp,
    mediaHeight: Dp,
    modifier: Modifier,
) {
    Column(
        modifier
            .width(mediaWidth)
            .clip(RoundedCornerShape(7.dp))
            .background(Color.White)
            .border(.5.dp, InspiraColors.Border, RoundedCornerShape(7.dp)),
    ) {
        ReferenceExactMedia(
            drawableResId = drawableResId,
            modifier = Modifier
                .width(mediaWidth)
                .height(mediaHeight),
        )
        Column(Modifier.padding(6.dp)) {
            Text(title, color = InspiraColors.TextPrimary, fontSize = 10.5.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) { tags.forEach { ReferenceTinyPill(it) } }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedHeartCanvasGlyph(modifier = Modifier.size(9.dp))
                Spacer(Modifier.size(3.dp))
                Text("Сохранено", color = InspiraColors.Teal, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun ReferenceRecentChip(text: String) {
    Row(
        modifier = Modifier.background(Color(0xFFF2F4FB), RoundedCornerShape(14.dp)).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HistoryCanvasGlyph(modifier = Modifier.size(11.dp))
        Spacer(Modifier.size(4.dp))
        Text(text, color = InspiraColors.TextPrimary, fontSize = 11.sp)
    }
}

@Composable
private fun ReferenceSegmentedSearch() {
    Row(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(9.dp)).border(.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp))) {
        listOf("Все", "Темы", "Теги", "Посты").forEachIndexed { index, label ->
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .background(if (index == 0) Color(0xFFF2F0FF) else Color.White)
                    .then(if (index == 0) Modifier.border(1.dp, Color(0xFF7767FF), RoundedCornerShape(9.dp)) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (index == 0) Color(0xFF4937E9) else InspiraColors.TextSecondary, fontSize = 11.sp, fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun ReferenceTopicResult() {
    Row(Modifier.fillMaxWidth().height(73.dp).clip(RoundedCornerShape(9.dp)).background(Color.White).border(.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp)).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(51.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF0ECFF)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(30.dp)) { drawCircle(InspiraColors.Accent, radius = size.minDimension * .42f) }
        }
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text("Дизайн", color = InspiraColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("32 сохранённых материала", color = InspiraColors.TextSecondary, fontSize = 10.5.sp)
            Text("Идеи, вдохновение, инструменты и примеры\nхорошего дизайна", color = InspiraColors.TextSecondary, fontSize = 10.sp, lineHeight = 12.sp)
        }
        ChevronRightCanvasGlyph(modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ReferenceSearchPost(
    title: String,
    meta: String,
    tags: List<String>,
    drawableResId: Int,
    mediaWidth: Dp,
    mediaHeight: Dp,
    comment: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(mediaHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .border(.5.dp, InspiraColors.Border, RoundedCornerShape(8.dp)),
    ) {
        ReferenceExactMedia(
            drawableResId = drawableResId,
            modifier = Modifier
                .width(mediaWidth)
                .height(mediaHeight),
        )
        Column(Modifier.padding(7.dp).weight(1f)) {
            Row {
                Text(title, color = InspiraColors.TextPrimary, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2)
                ReferenceBookmarkGlyph(false)
            }
            Text(meta, color = InspiraColors.TextSecondary, fontSize = 9.5.sp)
            comment?.let {
                Row(verticalAlignment = Alignment.Top) {
                    AuthorCommentCanvasGlyph(modifier = Modifier.size(9.dp))
                    Spacer(Modifier.size(3.dp))
                    Text("Комментарий автора:\n$it", color = InspiraColors.TextSecondary, fontSize = 9.sp, lineHeight = 10.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) { tags.forEach { ReferenceTinyPill(it) } }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedHeartCanvasGlyph(modifier = Modifier.size(9.5.dp))
                Spacer(Modifier.size(3.dp))
                Text("Сохранено", color = InspiraColors.Teal, fontSize = 9.5.sp)
            }
        }
        OverflowCanvasGlyph(modifier = Modifier.align(Alignment.Bottom).padding(7.dp).size(15.dp))
    }
}

@Composable
private fun ReferenceMetadataCard(icon: ReferenceMetadataGlyph, label: String, value: String, iconColor: Color, modifier: Modifier) {
    Row(modifier.height(40.dp).clip(RoundedCornerShape(9.dp)).background(Color.White).border(.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp)).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        when (icon) {
            ReferenceMetadataGlyph.TOPIC -> TopicDotCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))
            ReferenceMetadataGlyph.INSTAGRAM -> InstagramCameraCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))
            ReferenceMetadataGlyph.IMAGE -> GenericImageCanvasGlyph(color = iconColor, modifier = Modifier.size(19.dp))
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(label, color = InspiraColors.TextSecondary, fontSize = 9.5.sp)
            Text(value, color = InspiraColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun ReferenceActionCard(icon: ReferenceActionGlyph, title: String, modifier: Modifier) {
    Column(modifier.height(58.dp).clip(RoundedCornerShape(9.dp)).background(Color.White).border(.6.dp, InspiraColors.Border, RoundedCornerShape(9.dp)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        when (icon) {
            ReferenceActionGlyph.OCR -> OcrCanvasGlyph(modifier = Modifier.size(18.dp))
            ReferenceActionGlyph.NOTE -> NoteCanvasGlyph(modifier = Modifier.size(18.dp))
            ReferenceActionGlyph.TOPIC -> TopicMoveCanvasGlyph(modifier = Modifier.size(18.dp))
            ReferenceActionGlyph.SHARE -> ShareCanvasGlyph(modifier = Modifier.size(18.dp))
        }
        Text(title, color = InspiraColors.TextPrimary, fontSize = 10.5.sp, lineHeight = 12.sp, maxLines = 2)
    }
}

@Composable
private fun ReferenceRelatedCard(
    title: String,
    tags: List<String>,
    drawableResId: Int,
    mediaHeight: Dp,
    modifier: Modifier,
) {
    Column(modifier.clip(RoundedCornerShape(7.dp)).background(Color.White).border(.5.dp, InspiraColors.Border, RoundedCornerShape(7.dp))) {
        ReferenceExactMedia(
            drawableResId = drawableResId,
            modifier = Modifier
                .fillMaxWidth()
                .height(mediaHeight),
        )
        Column(Modifier.padding(7.dp)) {
            Text(title, color = InspiraColors.TextPrimary, fontSize = 10.5.sp, lineHeight = 12.sp, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) { tags.forEach { ReferenceTinyPill(it) } }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SavedHeartCanvasGlyph(modifier = Modifier.size(9.dp))
                Spacer(Modifier.size(3.dp))
                Text("Сохранено", color = InspiraColors.Teal, fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                OverflowCanvasGlyph(modifier = Modifier.size(9.dp))
            }
        }
    }
}

@Composable
private fun ReferencePill(text: String) {
    Text(text, color = InspiraColors.TextSecondary, fontSize = 10.5.sp, modifier = Modifier.background(Color(0xFFF1F4FC), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
}

@Composable
private fun ReferenceTinyPill(text: String) {
    Text(text, color = InspiraColors.TextSecondary, fontSize = 8.5.sp, maxLines = 1, modifier = Modifier.background(Color(0xFFF1F4FC), RoundedCornerShape(8.dp)).padding(horizontal = 4.dp, vertical = 2.dp))
}

@Composable
private fun ReferenceSearchGlyph() {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.5.dp.toPx()
        drawCircle(InspiraColors.TextPrimary, radius=size.minDimension*.31f, center=Offset(size.width*.40f,size.height*.40f), style=Stroke(stroke))
        drawLine(InspiraColors.TextPrimary, Offset(size.width*.62f,size.height*.62f), Offset(size.width*.88f,size.height*.88f), stroke)
    }
}

@Composable
private fun ReferenceBackGlyph() {
    Canvas(Modifier.size(20.dp)) {
        val c=InspiraColors.TextPrimary; val s=1.7.dp.toPx()
        drawLine(c, Offset(size.width*.78f,size.height*.18f), Offset(size.width*.28f,size.height*.50f), s)
        drawLine(c, Offset(size.width*.28f,size.height*.50f), Offset(size.width*.78f,size.height*.82f), s)
    }
}

@Composable
private fun ReferenceBookmarkGlyph(filled: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val c=if(filled) InspiraColors.Accent else InspiraColors.TextPrimary
        val p=Path().apply { moveTo(size.width*.23f,size.height*.08f); lineTo(size.width*.77f,size.height*.08f); lineTo(size.width*.77f,size.height*.92f); lineTo(size.width*.50f,size.height*.72f); lineTo(size.width*.23f,size.height*.92f); close() }
        drawPath(p,c,style=if(filled) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.4.dp.toPx()))
    }
}