package com.inspira.app.recovery

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal const val ALL_TOPICS_COVER = "\u0000all-topics"
internal const val ALL_TOPICS_LABEL = "Все темы"

internal class TopicPhotoPreferences(private val context: Context, private val preferences: SharedPreferences) {
    private val directory = File(context.filesDir, "topic-covers")
    private val fileName = Regex("[0-9a-f-]{36}\\.jpg")

    private fun savedNames(): JSONObject =
        runCatching { JSONObject(preferences.getString("topic-photos", "{}").orEmpty()) }.getOrDefault(JSONObject())

    fun read(): Map<String, File> {
        val saved = savedNames()
        return saved.keys().asSequence().mapNotNull { key ->
            val name = saved.optString(key)
            if (!fileName.matches(name)) return@mapNotNull null
            File(directory, name).takeIf { it.isFile && it.length() > 0 }?.let { key to it }
        }.toMap()
    }

    @Synchronized
    fun save(topic: String, uri: Uri, namedTopics: Set<String>? = null): Map<String, File> {
        val source = prepareCollectionPhoto(context, uri)
        val previous = read()[topic]
        val target = File(directory, "${UUID.randomUUID()}.jpg")
        try {
            check(directory.isDirectory || directory.mkdirs()) { "Не удалось создать папку обложек" }
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            val editor = preferences.edit().putString("topic-photos", savedNames().put(topic, target.name).toString())
            if (namedTopics != null) editor.putStringSet("named-topics", namedTopics + topic)
            check(editor.commit()) { "Не удалось сохранить обложку" }
        } catch (failure: Exception) {
            target.delete()
            throw failure
        } finally {
            source.delete()
        }
        previous?.delete()
        return read()
    }

    @Synchronized
    fun clear(topic: String): Map<String, File> {
        val previous = read()[topic]
        val saved = savedNames()
        if (saved.remove(topic) != null) {
            check(preferences.edit().putString("topic-photos", saved.toString()).commit()) { "Не удалось изменить обложку" }
        }
        previous?.delete()
        return read()
    }
}
