package com.inspira.app

import androidx.compose.ui.graphics.Color
import com.inspira.app.ui.canonicalTagClusters
import org.junit.Assert.assertEquals
import org.junit.Test

class TagsCanonicalClusterContentTest {
    @Test
    fun clusterContentMatchesAcceptedReference() {
        assertEquals(4, canonicalTagClusters.size)

        assertEquals("Рабочее\nпространство", canonicalTagClusters[0].title)
        assertEquals(listOf("#дизайн", "#интерьер", "#продуктивность"), canonicalTagClusters[0].tags)
        assertEquals("48 публикаций", canonicalTagClusters[0].count)
        assertEquals("#интерьер", canonicalTagClusters[0].clickTag)
        assertEquals(Color(0xFFE9F0FF), canonicalTagClusters[0].iconBackground)

        assertEquals("Визуальный стиль", canonicalTagClusters[1].title)
        assertEquals(listOf("#дизайн", "#фото", "#эстетика", "#вдохновение"), canonicalTagClusters[1].tags)
        assertEquals("36 публикаций", canonicalTagClusters[1].count)

        assertEquals("Продуктивность", canonicalTagClusters[2].title)
        assertEquals(listOf("#мотивация", "#развитие", "#планирование"), canonicalTagClusters[2].tags)
        assertEquals("28 публикаций", canonicalTagClusters[2].count)

        assertEquals("Кофе и ритуалы", canonicalTagClusters[3].title)
        assertEquals(listOf("#кофе", "#эстетика", "#утро", "#лайфстайл"), canonicalTagClusters[3].tags)
        assertEquals("19 публикаций", canonicalTagClusters[3].count)
        assertEquals("#лайфстайл", canonicalTagClusters[3].clickTag)
    }
}
