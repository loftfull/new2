package com.inspira.app.recovery

import android.content.Context
import android.content.SharedPreferences

/**
 * The two decisions the background pipeline actually needs from the user.
 *
 * The import used to be a black box: it ran on whatever network was
 * available, retried on its own and the only way to learn about it was to
 * open the history screen and guess. These settings make the behaviour
 * explicit and are stored per profile, so a personal library and a work
 * library can differ.
 */
internal class RecoveryProcessingSettings(context: Context, private val projectId: String = "") {
    private val preferences: SharedPreferences = context.applicationContext
        .getSharedPreferences("recovery_processing_v1", Context.MODE_PRIVATE)

    private fun key(name: String) = if (projectId.isEmpty()) name else "$projectId.$name"

    /** Tell the user when a background import has finished. */
    var notifyOnImport: Boolean
        get() = preferences.getBoolean(key("notify"), true)
        set(value) {
            preferences.edit().putBoolean(key("notify"), value).apply()
        }

    /** Spend mobile traffic only when the user allows it. */
    var unmeteredOnly: Boolean
        get() = preferences.getBoolean(key("unmetered"), false)
        set(value) {
            preferences.edit().putBoolean(key("unmetered"), value).apply()
        }

    /** The recognition mode that opens when the user scans an image. */
    var ocrMode: OcrMode
        get() = if (preferences.getString(key("ocrMode"), OcrMode.Automatic.name) == OcrMode.Document.name) {
            OcrMode.Document
        } else {
            OcrMode.Automatic
        }
        set(value) {
            preferences.edit().putString(key("ocrMode"), value.name).apply()
        }
}
