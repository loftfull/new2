package com.inspira.app.recovery

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The state of a material is stored as a string, so it was spelled out
 * wherever it was compared. The vocabulary is typed now, and the stored
 * values did not change: every material of every archive keeps its state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportStateTest {
    @Test fun everyStoredValueResolvesToItsState() {
        assertEquals(ImportState.Queued, ImportState.of("QUEUED"))
        assertEquals(ImportState.Processing, ImportState.of("PROCESSING"))
        assertEquals(ImportState.Ready, ImportState.of("READY"))
        assertEquals(ImportState.Partial, ImportState.of("PARTIAL"))
        assertEquals(ImportState.Cancelled, ImportState.of("CANCELLED"))
        assertEquals(ImportState.Failed, ImportState.of("FAILED"))
        assertEquals(ImportState.Error, ImportState.of("ERROR"))
    }

    @Test fun anUnknownValueResolvesToNothing() {
        assertNull(ImportState.of("IMPORTING"))
        assertNull(ImportState.of(""))
        assertNull(ImportState.of(null))
    }

    @Test fun theStoredValueIsTheNameOfTheState() {
        for (state in ImportState.entries) assertEquals(state.name.uppercase(), state.value)
    }

    @Test fun theEntryKnowsItsTypedState() {
        val entry = LibraryEntry(JSONObject().put("state", "PARTIAL"))
        assertEquals(ImportState.Partial, entry.importState)
        assertNull(LibraryEntry(JSONObject()).importState)
    }
}
