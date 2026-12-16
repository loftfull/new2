package com.inspira.app.recovery

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal const val TOPIC_APPEARANCE_ARCHIVE_KEY = "recoveryTopicAppearance"
private const val MAX_TOPIC_APPEARANCES = 10_000
private const val MAX_TOPIC_KEY_LENGTH = 4_096
private const val MAX_TOPIC_APPEARANCE_BYTES = 512 * 1024

internal data class ArchivedTopicPhoto(val sha256: String, val bytes: Long) {
    val archivePath get() = "library-media/topic-cover-$sha256.jpg"

    fun validate(file: File, verifiedSha256: String = hash(file)) {
        require(file.isFile && file.length() == bytes && verifiedSha256 == sha256) {
            "Не совпадает контрольная сумма обложки темы"
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..960 && bounds.outHeight in 1..960) {
            "Некорректное изображение обложки темы"
        }
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path)) { "Не удалось прочитать обложку темы" }
        bitmap.recycle()
    }
}

internal data class ArchivedTopicAppearance(
    val entries: Map<String, ArchivedTopic>,
    val illustrated: Boolean?,
) {
    val isEmpty get() = entries.isEmpty() && illustrated == null

    fun encode(): JSONObject = JSONObject().apply {
        illustrated?.let { put("illustrated", it) }
        put("topics", JSONArray(entries.toSortedMap().map { (key, topic) ->
            JSONObject().apply {
                if (key == ALL_TOPICS_COVER) put("allTopics", true) else put("name", key)
                if (topic.named) put("named", true)
                topic.label?.let { put("label", it) }
                topic.cover?.let { put("preset", it.name) }
                topic.icon?.let { put("icon", it.name) }
                if (topic.illustratedOverride) put("illustratedOverride", true)
                topic.photo?.let { put("photo", JSONObject().put("sha256", it.sha256).put("byteSize", it.bytes)) }
            }
        }))
    }

    companion object {
        fun decode(value: Any?): ArchivedTopicAppearance {
            require(value is JSONObject) { "Неверное оформление тем" }
            require(value.toString().toByteArray(Charsets.UTF_8).size <= MAX_TOPIC_APPEARANCE_BYTES) {
                "Описание оформления тем превышает 512 КиБ"
            }
            val topics = strictObjects(value.opt("topics"), "темы")
            require(topics.size <= MAX_TOPIC_APPEARANCES) { "Слишком много тем в архиве" }
            val entries = buildMap {
                for (row in topics) {
                    val isAll = row.optionalBoolean("allTopics") == true
                    val name = if (isAll) {
                        require(!row.has("name")) { "Неверная запись «Все темы»" }
                        ALL_TOPICS_COVER
                    } else {
                        row.text("name").also { key ->
                            require(key.isNotBlank() && key.length <= MAX_TOPIC_KEY_LENGTH && '\u0000' !in key) {
                                "Неверное название темы"
                            }
                        }
                    }
                    require(!containsKey(name)) { "Темы в архиве повторяются" }
                    val named = row.optionalBoolean("named") == true
                    require(!named || !isAll && name != "Без темы") { "Некорректная созданная тема" }
                    val label = row.optionalText("label", 100)
                    val cover = row.optionalText("preset", 100)?.let { type ->
                        requireNotNull(TopicCoverPreset.entries.find { it.name == type }) { "Неизвестный тип обложки темы" }
                    }
                    val icon = row.optionalText("icon", 100)?.let { type ->
                        requireNotNull(TopicIcon.entries.find { it.name == type }) { "Неизвестный значок темы" }
                    }
                    val photo = if (row.has("photo")) {
                        val obj = requireNotNull(row.optJSONObject("photo")) { "Некорректное фото темы" }
                        val sha = obj.text("sha256")
                        val size = when (val bytes = obj.opt("byteSize")) {
                            is Int -> bytes.toLong()
                            is Long -> bytes
                            else -> error("Некорректный размер фото темы")
                        }
                        require(collectionCoverDigest.matches(sha) && size in 1L..COLLECTION_COVER_BYTES) {
                            "Некорректный размер или хеш фото темы"
                        }
                        ArchivedTopicPhoto(sha, size)
                    } else null
                    put(name, ArchivedTopic(named, label, cover, icon, row.optionalBoolean("illustratedOverride") == true, photo))
                }
            }
            return ArchivedTopicAppearance(entries, value.optionalBoolean("illustrated"))
        }
    }
}

internal data class ArchivedTopic(
    val named: Boolean,
    val label: String?,
    val cover: TopicCoverPreset?,
    val icon: TopicIcon?,
    val illustratedOverride: Boolean,
    val photo: ArchivedTopicPhoto?,
)

private fun JSONObject.optionalBoolean(key: String) = if (has(key)) {
    requireNotNull(opt(key) as? Boolean) { "Неверное свойство темы: $key" }
} else null

private fun JSONObject.optionalText(key: String, limit: Int): String? = if (has(key)) {
    text(key).also { require(it.isNotBlank() && it.length <= limit) { "Неверное свойство темы: $key" } }
} else null

internal class TopicAppearanceArchive(private val context: Context, private val projectId: String, private val mediaRoot: File) {
    private val catalog = topicCatalogPreferences(context, projectId)
    private val photos = TopicPhotoPreferences(context, catalog)
    private val icons = TopicIconPreferences(context, projectId)

    // Pin legacy UUID-backed covers while the user is choosing the SAF destination. Pool files are immutable.
    fun snapshot(): ArchivedTopicAppearance = synchronized(topicAppearanceLock) {
        val names = catalog.getStringSet("named-topics", emptySet()).orEmpty()
        val labels = catalog.readTopicLabels()
        val covers = catalog.readTopicCovers()
        val manualIcons = icons.read()
        val overrides = catalog.getStringSet("illustrated-topic-overrides", emptySet()).orEmpty()
        val references = photos.savedNames()
        val files = photos.read()
        val keys = names + labels.keys + covers.keys + manualIcons.keys + overrides + references.keys().asSequence().toSet()
        require(keys.size <= MAX_TOPIC_APPEARANCES) { "Слишком много тем для архивирования" }
        val pinned = mutableMapOf<File, ArchivedTopicPhoto>()
        val entries = keys.associateWith { key ->
            val photo = if (references.has(key)) {
                val file = requireNotNull(files[key]) { "Не найдена обложка темы" }
                pinned.getOrPut(file) { pin(file) }
            } else null
            ArchivedTopic(key in names, labels[key], covers[key], manualIcons[key], key in overrides, photo)
        }
        val illustrated = catalog.getBoolean("illustrated-topics", true).takeIf { catalog.contains("illustrated-topics") }
        // Export and import enforce the same metadata rules.
        ArchivedTopicAppearance.decode(ArchivedTopicAppearance(entries, illustrated).encode())
    }

    private fun pin(file: File): ArchivedTopicPhoto {
        require(file.length() in 1L..COLLECTION_COVER_BYTES) { "Обложка темы слишком большая" }
        val photo = ArchivedTopicPhoto(hash(file), file.length())
        photo.validate(file, photo.sha256)
        val target = mediaRoot.resolve(photo.sha256)
        if (target != file && !target.exists()) {
            val temp = File.createTempFile(".topic-archive-", ".jpg", mediaRoot)
            try {
                file.inputStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        copyBounded(input, output, COLLECTION_COVER_BYTES)
                        output.fd.sync()
                    }
                }
                photo.validate(temp)
                installVerifiedMediaDownload(temp, mediaRoot)
            } finally {
                temp.delete()
            }
        }
        return photo
    }

    // Commit the whole per-profile appearance together. Replaying after a process stop is idempotent.
    fun merge(appearance: ArchivedTopicAppearance): Boolean = synchronized(topicAppearanceLock) {
        val names = catalog.getStringSet("named-topics", emptySet()).orEmpty().toMutableSet()
        val labels = catalog.readTopicLabels().toMutableMap()
        val covers = catalog.readTopicCovers().toMutableMap()
        val manualIcons = icons.read().toMutableMap()
        val overrides = catalog.getStringSet("illustrated-topic-overrides", emptySet()).orEmpty().toMutableSet()
        val photoNames = photos.savedNames()
        val verified = hashSetOf<String>()
        for ((name, topic) in appearance.entries) {
            if (topic.named) names += name
            topic.label?.let { labels.putIfAbsent(name, it) }
            topic.photo?.takeIf { photoNames.optString(name) == it.sha256 }?.let { photo ->
                if (verified.add(photo.sha256)) requireCurrentCover(photo)
            }
            if (name in covers || name in manualIcons || name in overrides || photoNames.has(name)) continue
            topic.cover?.let { covers[name] = it }
            topic.icon?.let { manualIcons[name] = it }
            if (topic.illustratedOverride) overrides += name
            topic.photo?.let {
                if (verified.add(it.sha256)) requireCurrentCover(it)
                photoNames.put(name, it.sha256)
            }
        }
        val edit = catalog.edit()
            .putStringSet("named-topics", names)
            .putString("topic-labels", JSONObject(labels).toString())
            .putString("topic-covers", JSONObject(covers.mapValues { it.value.name }).toString())
            .putString(TOPIC_ICON_PREFERENCES, encodeTopicIcons(manualIcons))
            .putStringSet("illustrated-topic-overrides", overrides)
            .putString("topic-photos", photoNames.toString())
        if (!catalog.contains("illustrated-topics")) appearance.illustrated?.let { edit.putBoolean("illustrated-topics", it) }
        edit.commit()
    }

    private fun requireCurrentCover(photo: ArchivedTopicPhoto) {
        val file = mediaRoot.resolve(photo.sha256)
        require(file.isFile && file.length() == photo.bytes && hash(file) == photo.sha256) { "Обложка темы недоступна" }
    }
}
