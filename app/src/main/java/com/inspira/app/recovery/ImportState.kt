package com.inspira.app.recovery

/**
 * The state of a material in the import pipeline.
 *
 * The state is stored in the database as a string, so it was spelled out
 * wherever it was compared: "READY", "PARTIAL", "QUEUED", "PROCESSING",
 * "CANCELLED", "FAILED", "ERROR". A misspelled comparison was invisible -
 * the compiler accepts a string against a string, and the material silently
 * stayed in a state the screen did not know.
 *
 * The vocabulary is typed now. The stored values did not change, so every
 * material of every archive keeps its state; only the code that reads and
 * writes it became explicit.
 */
internal enum class ImportState(val value: String) {
    Queued("QUEUED"),
    Processing("PROCESSING"),
    Ready("READY"),
    Partial("PARTIAL"),
    Cancelled("CANCELLED"),
    Failed("FAILED"),
    Error("ERROR");

    companion object {
        /** The state of a stored value, or nothing for an unknown one. */
        fun of(value: String?): ImportState? = entries.firstOrNull { it.value == value }
    }
}
