package com.inspira.app.domain

/**
 * Explicit content lifecycle used by Phase 1 protected screens.
 *
 * UI code must render these states as real states rather than replacing loading,
 * empty, partial, or failure with static mock content.
 */
sealed interface ContentState<out T> {
    data object Loading : ContentState<Nothing>

    data class Empty(
        val reason: EmptyReason = EmptyReason.NO_CONTENT,
    ) : ContentState<Nothing>

    data class Ready<T>(
        val value: T,
    ) : ContentState<T>

    data class Partial<T>(
        val value: T,
        val message: String,
    ) : ContentState<T> {
        init {
            require(message.isNotBlank()) { "partial-state message must not be blank" }
        }
    }

    data class Failure(
        val message: String,
        val retryable: Boolean,
    ) : ContentState<Nothing> {
        init {
            require(message.isNotBlank()) { "failure-state message must not be blank" }
        }
    }
}

enum class EmptyReason {
    NO_CONTENT,
    NO_RESULTS,
}

/**
 * Transforms only payload-bearing states and preserves lifecycle/error semantics.
 */
inline fun <T, R> ContentState<T>.mapValue(transform: (T) -> R): ContentState<R> = when (this) {
    ContentState.Loading -> ContentState.Loading
    is ContentState.Empty -> this
    is ContentState.Ready -> ContentState.Ready(transform(value))
    is ContentState.Partial -> ContentState.Partial(transform(value), message)
    is ContentState.Failure -> this
}
