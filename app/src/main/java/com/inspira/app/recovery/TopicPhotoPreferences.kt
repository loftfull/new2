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

internal val topicAppearanceLock = Any()

internal fun topicCatalogPreferences(context: Context, projectId: String): SharedPreferences =
    context.getSharedPreferences(if (projectId.isEmpty()) "catalog" else "catalog-$projectId", Context.MODE_PRIVATE)

internal class TopicPhotoPreferences(private val context: Context, private val preferences: SharedPreferences) {
    private val directory = File(context.filesDir, "topic-covers")
    private val mediaDirectory = File(context.filesDir, "library-media")
    private val fileName = Regex("[0-9a-f-]{36}\\.jpg")
    private val digest = Regex("[a-f0-9]{64}")

    internal fun savedNames(): JSONObject =
        runCatching { JSONObject(preferences.getString("topic-photos", "{}").orEmpty()) }.getOrDefault(JSONObject())

    fun read(): Map<String, File> {
        val saved = savedNames()
        return saved.keys().asSequence().mapNotNull { key ->
            val name = saved.optString(key)
            val file = when {
                fileName.matches(name) -> File(directory, name)
                digest.matches(name) -> File(mediaDirectory, name)
                else -> return@mapNotNull null
            }
            file.takeIf { it.isFile && it.length() > 0 }?.let { key to it }
        }.toMap()
    }

    fun save(topic: String, uri: Uri): Map<String, File> = synchronized(topicAppearanceLock) {
        val source = prepareCollectionPhoto(context, uri)
        val previous = read()[topic]
        val target = File(directory, "${UUID.randomUUID()}.jpg")
        try {
            check(directory.isDirectory || directory.mkdirs()) { "Не удалось создать папку обложек" }
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            check(preferences.edit().putString("topic-photos", savedNames().put(topic, target.name).toString()).commit()) {
                "Не удалось сохранить обложку"
            }
        } catch (failure: Exception) {
            target.delete()
            throw failure
        } finally {
            source.delete()
        }
        previous?.takeIf { it.parentFile == directory }?.delete()
        read()
    }

    fun clear(topic: String): Map<String, File> = synchronized(topicAppearanceLock) {
        val previous = read()[topic]
        val saved = savedNames()
        if (saved.remove(topic) != null) {
            check(preferences.edit().putString("topic-photos", saved.toString()).commit()) { "Не удалось изменить обложку" }
        }
        previous?.takeIf { it.parentFile == directory }?.delete()
        read()
    }
}
