package com.inspira.app

import com.inspira.app.domain.ContentState
import com.inspira.app.domain.EmptyReason
import com.inspira.app.domain.mapValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ContentStateTest {
    @Test
    fun `mapValue transforms ready payload`() {
        val state: ContentState<Int> = ContentState.Ready(3)

        assertEquals(ContentState.Ready("3"), state.mapValue(Int::toString))
    }

    @Test
    fun `mapValue transforms partial payload and preserves message`() {
        val state: ContentState<Int> = ContentState.Partial(
            value = 7,
            message = "Часть материалов недоступна",
        )

        assertEquals(
            ContentState.Partial("7", "Часть материалов недоступна"),
            state.mapValue(Int::toString),
        )
    }

    @Test
    fun `mapValue preserves non-content states without inventing data`() {
        val loading: ContentState<Int> = ContentState.Loading
        val empty: ContentState<Int> = ContentState.Empty(EmptyReason.NO_RESULTS)
        val failure: ContentState<Int> = ContentState.Failure(
            message = "Нет соединения",
            retryable = true,
        )

        assertSame(ContentState.Loading, loading.mapValue(Int::toString))
        assertEquals(ContentState.Empty(EmptyReason.NO_RESULTS), empty.mapValue(Int::toString))
        assertEquals(
            ContentState.Failure("Нет соединения", retryable = true),
            failure.mapValue(Int::toString),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `partial state rejects blank operator message`() {
        ContentState.Partial(value = 1, message = "   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `failure state rejects blank user message`() {
        ContentState.Failure(message = "", retryable = false)
    }
}
