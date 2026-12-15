package com.inspira.app

import com.inspira.app.data.SavedLibraryView
import com.inspira.app.data.savedLibraryColumns
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedLibraryViewTest {
    @Test
    fun gridUsesTwoColumnsAndListUsesOneColumn() {
        assertEquals(2, savedLibraryColumns(SavedLibraryView.GRID))
        assertEquals(1, savedLibraryColumns(SavedLibraryView.LIST))
    }

    @Test
    fun viewModeTogglesRoundTrip() {
        assertEquals(SavedLibraryView.LIST, SavedLibraryView.GRID.toggled())
        assertEquals(SavedLibraryView.GRID, SavedLibraryView.LIST.toggled())
    }
}
