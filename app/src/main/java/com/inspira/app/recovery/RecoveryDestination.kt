package com.inspira.app.recovery

/**
 * The destinations of the bottom bar of the Recovery application.
 *
 * The navigation used to be a string: the label of an item was at the same
 * time its state, its comparison key and the expectation of its test. A
 * typo in one place opened the wrong screen, and nothing else noticed it -
 * a label is not a type, so the compiler accepted every spelling of it.
 *
 * The destinations are typed now. The labels and the glyphs live in one
 * place, the screens compare typed values, and the bottom bar draws the
 * entries of this enumeration instead of a list of string pairs.
 *
 * Two of the five items are not destinations but actions: they open an
 * overlay above the current screen and leave the screen itself as it is.
 */
internal enum class RecoveryDestination(val label: String, val glyph: String) {
    Library("Библиотека", "home"),
    Collections("Коллекции", "folder"),
    Add("Добавить", "add"),
    Search("Поиск", "search"),
    Assistant("AI", "star");

    /** True for the items that open an overlay instead of changing the screen. */
    val isAction: Boolean get() = this == Add || this == Search

    companion object {
        /**
         * The destination of a stored label.
         *
         * The state of the navigation outlives the process, so it is stored
         * as its label. A label that no destination owns - an older build, a
         * restored state of another profile - resolves to nothing, and the
         * caller falls back to the catalogue.
         */
        fun ofLabel(label: String?): RecoveryDestination? =
            entries.firstOrNull { it.label == label }
    }
}
