package com.inspira.app

import com.inspira.app.ui.InspiraDestination
import org.junit.Assert.assertEquals
import org.junit.Test

class InspiraDestinationTest {
    @Test
    fun canonicalBottomNavigationOrderAndLabelsCannotDrift() {
        assertEquals(listOf("Темы", "Сохранённое", "Теги", "Поиск"), InspiraDestination.entries.map { it.labelRu })
        assertEquals(listOf("topics", "saved", "tags", "search"), InspiraDestination.entries.map { it.route })
    }
}
