package com.inspira.app.recovery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal const val GENERAL_COLLECTION_NAME = "Общая коллекция"
internal fun JSONObject.text(key: String): String = opt(key) as? String ?: ""
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
internal fun strictObjects(value: Any?,label:String):List<JSONObject> {
    require(value is JSONArray) { "Неверный массив: $label" }
    return (0 until value.length()).map { i->value.optJSONObject(i) ?: error("Некорректный объект: $label[$i]") }
}
internal fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { opt(it) as? String }
internal fun hash(file: File): String = file.inputStream().use { input ->
    val d = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(65536)
    while (true) { val n = input.read(buffer); if (n < 0) break; d.update(buffer, 0, n) }
    d.digest().joinToString("") { "%02x".format(it) }
}
internal fun copyBounded(input: InputStream, out: OutputStream, limit: Long, checkActive: () -> Unit = {}): Long {
    var total = 0L; val buffer = ByteArray(65536)
    while (true) { checkActive(); val n = input.read(buffer); if (n < 0) break; total += n
        require(total <= limit) { "Файл превышает допустимый размер" }; out.write(buffer, 0, n) }
    return total
}
internal const val LIBRARY_ARCHIVE_LIMIT = 2L * 1024 * 1024 * 1024
private const val ARCHIVE_DISK_RESERVE = 16L * 1024 * 1024
internal fun canonicalUrl(raw: String): String {
    val u = URI(raw.trim()); val host = u.host?.lowercase() ?: error("Нужна полная ссылка")
    require(u.scheme?.lowercase() in setOf("https", "http") && u.userInfo == null) { "Поддерживаются HTTP/HTTPS ссылки без пароля" }
    val instagramPost = instagramPostIdentity(raw)
    if (instagramPost != null) return "https://www.instagram.com/${instagramPost.first}/${instagramPost.second}/"
    xPostId(raw)?.let { return xCanonicalPost(it) }
    maxMessagePath(raw)?.let { return "https://max.ru$it" }
    vkWallPost(raw)?.let { return vkPostUrl(it) }
    val path = u.rawPath.ifBlank { "/" }
    val query = when {
        host == "youtu.be" -> null
        (host == "instagram.com" || host.endsWith(".instagram.com")) -> null
        host in setOf("youtube.com", "www.youtube.com", "m.youtube.com") -> u.rawQuery?.split('&')?.filter { it.startsWith("v=") }?.joinToString("&")
        else -> u.rawQuery?.split('&')?.filterNot { it.substringBefore('=').lowercase().let { k -> k.startsWith("utm_") || k in setOf("fbclid", "gclid") } }?.joinToString("&")
    }
    if(host=="youtu.be") return "https://www.youtube.com/watch?v="+path.trim('/').substringBefore('/')
    val port=if(u.port<0 || (u.scheme=="https" && u.port==443) || (u.scheme=="http" && u.port==80)) "" else ":${u.port}"
    return "${u.scheme.lowercase()}://$host$port$path" + (query?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: "")
}
internal fun instagramPostIdentity(url: String): Pair<String, String>? {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "instagram.com" && host != "www.instagram.com" && host != "m.instagram.com") return null
    if (uri.scheme?.lowercase() !in setOf("https", "http") || uri.userInfo != null || uri.port !in setOf(-1, 80, 443)) return null
    val segments = uri.path.orEmpty().trim('/').split('/')
    if (segments.size !in 2..3) return null
    val route = when (segments[segments.lastIndex - 1].lowercase()) {
        "p" -> "p"
        "reel", "reels" -> "reel"
        "tv" -> "tv"
        else -> return null
    }
    val code = segments.last().takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: return null
    return route to code
}
internal fun sourceName(url: String): String {
    val h = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")
    fun domain(d: String) = h == d || h.endsWith(".$d")
    return when { domain("instagram.com") -> "Instagram"; domain("youtube.com") || domain("youtu.be") -> "YouTube"
        domain("t.me") || domain("telegram.me") || domain("telegram.org") -> "Telegram"
        xHost(h) -> "X"; h == "max.ru" || h == "web.max.ru" -> "MAX"; vkHost(h) -> "VK"
        domain("vc.ru") -> "VC"; h.isBlank() -> "Файлы"; else -> "Internet" }
}
internal data class LibraryEntry(val json: JSONObject) {
    val id get() = json.text("id")
    val collectionOnly get() = json.text("recoveryPartKind").isNotBlank()
    val title get():String {
        val raw=json.text("title")
        if (json.text("recoveryTitleOrigin") == "user") return raw
        val fallback=raw.isBlank() || raw==url || runCatching{URI(raw).host!=null}.getOrDefault(false)
        if(!fallback)return raw
        return web?.text("title").orEmpty().ifBlank{json.optJSONObject("externalPublication")?.text("title").orEmpty()}.ifBlank{json.optJSONObject("publication")?.text("caption")?.lineSequence()?.firstOrNull{it.isNotBlank()}.orEmpty()}.ifBlank{sourceName(url)}
    }
    val url get() = json.text("sourceUrl")
    val topic get():String {
        val raw=json.text("topic").ifBlank{"Без темы"}
        if (json.optBoolean("recoveryTopicEdited") || (raw != "Без темы" && !raw.startsWith("Из "))) return raw
        if (json.optBoolean("recoveryInstagramTopic")) return json.text("recoveryAutoTopic").ifBlank { "Без темы" }
        val sourceTopic = web?.text("suggestedTopic").orEmpty().takeUnless { it.startsWith("Из ") || it == "Без темы" }
        return sourceTopic.orEmpty().ifBlank { json.text("recoveryAutoTopic") }.ifBlank { "Без темы" }
    }
    val note get() = json.text("note")
    val savedInNotes get() = json.optBoolean("recoverySavedInNotes")
    val manualTags get(): List<String> = json.optJSONArray("tags")?.strings().orEmpty()
    val automaticTags get(): List<String> =
        if (json.optBoolean("recoveryTagsEdited") || json.optBoolean(ConfirmedImportTagsKey)) emptyList()
        else json.optJSONArray("recoveryAutoTags")?.strings().orEmpty()
    val tags get(): List<String> {
        val automatic = automaticTags
        return if (automatic.isEmpty()) manualTags else cleanTags(manualTags + automatic)
    }
    val attachments get() = json.optJSONArray("attachments")?.objects().orEmpty()
    val web get() = json.optJSONObject("webPublication")
    val description get() = if (hasReaderBodyOverride) readerBody else web?.text("description").orEmpty().ifBlank { web?.text("readableText").orEmpty() }.ifBlank { json.optJSONObject("publication")?.text("caption").orEmpty() }.ifBlank {
        json.optJSONObject("recoveryPreviewMetadata")?.let { it.text("description").ifBlank { it.text("readerExcerpt") } }.orEmpty()
    }.ifBlank { json.text("originalText").takeUnless { it.trim() == url }.orEmpty() }
    val state get() = json.text("state")
    val importRevision get() = json.optLong("recoveryImportRevision")
    val needsImport get() = url.isNotBlank() && state in setOf("QUEUED", "PROCESSING")
    val error get() = json.text("error")
    val favorite get() = json.optBoolean("favorite")
    val savedAt get() = json.optLong("savedAt")
    val source get() = sourceName(url)
    val hiddenMedia get() = json.optJSONArray("recoveryHiddenMedia")?.objects().orEmpty()
    fun hidesMedia(asset: JSONObject): Boolean = hiddenMedia.any { hidden ->
        hidden.text("id") == asset.text("id") ||
            hidden.text("sha256").let { it.isNotBlank() && it == asset.text("sha256") } ||
            hidden.text("url").let { it.isNotBlank() && it == mediaIdentity(asset.text("originUrl")) }
    }
    fun imageReplacementSource(asset: JSONObject): JSONObject? {
        val replacements = json.optJSONObject("recoveryImageReplacements") ?: return null
        val originalId = replacements.keys().asSequence().firstOrNull { key ->
            key == asset.text("id") || replacements.text(key) == asset.text("id") || replacements.text(key) == asset.text("recoveryRenderedVariantId")
        } ?: return null
        return attachments.firstOrNull { it.text("id") == originalId }
    }
    fun renderAttachment(asset: JSONObject): JSONObject {
        val originalId = asset.text("id")
        val variantId = json.optJSONObject("recoveryImageReplacements")?.text(originalId).orEmpty()
        if (variantId.isBlank()) return asset
        val lineage = PhotoLineage(attachments)
        val variant = lineage.asset(variantId) ?: return asset
        if (variantId == originalId || variant.text("role") != "EDITED" || hidesMedia(variant) ||
            !lineage.descendsFrom(variantId, asset)) return asset
        return JSONObject(variant.toString()).put("id",asset.text("id")).put("role",asset.text("role"))
            .put("recoveryRenderedVariantId",variantId).put("recoveryOriginalSha256",asset.text("sha256")).also {
                inheritCarouselPhotoOrigin(asset, it)
            }
    }
    val content get() = attachments.filterNot(::hidesMedia).filter { it.text("role") in setOf("CONTENT", "ORIGINAL", "") }.map(::renderAttachment)
    val format get() = when {
        json.text("recoveryPartKind") in setOf("Текст", "Скан") -> json.text("recoveryPartKind")
        orderedSocialMedia.size > 1 -> "Карусель"
        isReel() || expectsInstagramVideo() || youtubeVideoId(url) != null || isDirectVideoUrl(url) -> "Видео"
        xPostId(url) == null && vkWallPost(url) == null && maxMessagePath(url) == null &&
            !telegramLinkHost(runCatching { URI(url).host }.getOrNull()) &&
            web?.text("readableText")?.isNotBlank() == true -> "Статья"
        (web?.text("instagramKind") == "CAROUSEL" || json.optJSONObject("publication")?.text("kind") == "CAROUSEL") &&
            content.isNotEmpty() -> "Карусель"
        content.any { it.text("mimeType").startsWith("video/") } -> "Видео"
        content.count { it.text("mimeType").startsWith("image/") } > 1 -> "Карусель"
        content.any { it.text("mimeType").startsWith("image/") } -> "Фото"
        attachments.any { it.text("mimeType") == "application/pdf" } -> "Документ"
        url.isBlank() && (json.text("originalText").isNotBlank() || json.has("recoveryReadingText")) -> "Текст"
        source in setOf("Telegram", "X", "VK", "MAX") && readerBody.isNotBlank() -> "Текст"
        else -> "Ссылка"
    }
    val cover: JSONObject? get() = pickCover { true }

    fun localCover(store: LibraryStore): JSONObject? = if (isVcArticle) {
        pickCover { store.localFile(it)?.length()?.let { bytes -> bytes > 0 } == true }
    } else cover

    private val isVcArticle get() = source == "VC" || sourceName(web?.text("resolvedUrl").orEmpty()) == "VC"

    private fun pickCover(available: (JSONObject) -> Boolean): JSONObject? {
        val visible = visualAttachments
        if (hiddenMedia.isNotEmpty() && content.none {
                it.text("mimeType").startsWith("image/") || it.text("mimeType").startsWith("video/")
            }) return null
        if (hiddenMedia.isNotEmpty()) {
            return content.firstOrNull { it.text("mimeType").startsWith("image/") }
        }
        val preferred = json.text("recoveryCarouselCover").ifBlank { web?.text("articleCoverId").orEmpty() }
        if (isVcArticle) {
            val brandedIds = attachments.filter { isVcSocialCover(it.text("originUrl")) }.mapTo(hashSetOf()) { it.text("id") }
            val images = visible.filter {
                it.text("id") !in brandedIds && !isVcSocialCover(it.text("originUrl")) &&
                    it.text("mimeType").startsWith("image/") && it.text("role") !in setOf("FRAME", "EDITED", "ICON") &&
                    available(it)
            }
            val byId = images.associateBy { it.text("id") }
            return byId[preferred] ?: web?.optJSONArray("readerBlocks")?.objects()?.firstNotNullOfOrNull {
                if (it.text("kind") == "IMAGE") byId[it.text("attachmentId")] else null
            } ?: images.firstOrNull()
        }
        return visible.firstOrNull { it.text("id") == preferred && it.text("mimeType").startsWith("image/") }
            ?: visible.firstOrNull { it.text("role") in setOf("POSTER", "COVER") && it.text("mimeType").startsWith("image/") }
            ?: visible.firstOrNull { it.text("mimeType").startsWith("image/") && it.text("role") !in setOf("FRAME", "EDITED") }
    }
}

internal fun mediaIdentity(url: String): String = runCatching {
    val uri = URI(url)
    if (isInstagramMediaUrl(url) && !uri.path.isNullOrBlank()) uri.path else url
}.getOrDefault(url)

/** Private local-first store. Original archive fields remain in payload; no destructive upgrade. */
internal class LibraryStore(
    context: Context,
    private val cancelImport: (String, Long) -> Unit = { _, _ -> },
    internal val projectId: String = "",
    private val enqueueImport: (String, Long) -> Unit = { _, _ -> },
) : SQLiteOpenHelper(context.applicationContext, libraryDatabaseName(projectId), null, 7), java.io.Closeable {
    private val app = context.applicationContext
    internal val neuralDirectory get() = semanticFolder(app)
    private val mutableTagAliases = MutableStateFlow(TagAliases())
    val tagAliases = mutableTagAliases.asStateFlow()
    private val legacyTagVisibility by lazy {
        app.getSharedPreferences("recovery-tag-visibility-$projectId", Context.MODE_PRIVATE)
    }
    private val mutableHiddenLegacyTagKeys = MutableStateFlow(
        legacyTagVisibility.getStringSet("hidden", emptySet()).orEmpty().toSet()
    )
    val hiddenLegacyTagKeys = mutableHiddenLegacyTagKeys.asStateFlow()
    private val mutableTagCatalog = MutableStateFlow(TagCatalogPreferences(
        legacyTagVisibility.getStringSet("custom", emptySet()).orEmpty().toSet(),
        legacyTagVisibility.getStringSet("hiddenManual", emptySet()).orEmpty().toSet(),
    ))
    val tagCatalog = mutableTagCatalog.asStateFlow()

    val mediaRoot = File(app.filesDir, "library-media").apply { mkdirs() }
    private val topicAppearanceArchive by lazy { TopicAppearanceArchive(app, projectId, mediaRoot) }
    private val mutableTopicAppearanceRevision = MutableStateFlow(0)
    val topicAppearanceRevision = mutableTopicAppearanceRevision.asStateFlow()
    fun instagramTopics(): Set<String> {
        val named = topicCatalogPreferences(app, projectId).getStringSet("named-topics", emptySet()).orEmpty()
        return catalogTopicGroups(entries.value.filterNot(LibraryEntry::collectionOnly), named.toList())
            .mapNotNullTo(linkedSetOf()) { (label, _) -> label.takeUnless { it.isBlank() || it == "Без темы" } }
    }
    private val mutable = MutableStateFlow<List<LibraryEntry>>(emptyList())
    val collections = MutableStateFlow<List<LibraryCollection>>(emptyList())
    val entries = mutable.asStateFlow()
    private val mutableFileJobs = MutableStateFlow<List<ImportFileJob>>(emptyList())
    val fileJobs = mutableFileJobs.asStateFlow()
    val aiJobs by lazy { AiJobStore(this) }
    val materialOcrLock = Mutex()
    private var hasCatalogSnapshot = false
    private val catalogRowOrder = mutableMapOf<String, Long>()
    private val catalogOrder = compareByDescending<LibraryEntry> { it.savedAt }
        .thenBy { catalogRowOrder.getValue(it.id) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE materials(id TEXT PRIMARY KEY NOT NULL, url TEXT UNIQUE, payload TEXT NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE VIRTUAL TABLE material_fts USING fts4(id, title, body, topic, tags, tokenize=unicode61)")
        db.execSQL("CREATE TABLE receipts(name TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE collections(id TEXT PRIMARY KEY NOT NULL,name TEXT NOT NULL UNIQUE,cover TEXT NOT NULL DEFAULT '',settings TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE collection_members(collection_id TEXT NOT NULL,material_id TEXT NOT NULL,PRIMARY KEY(collection_id,material_id))")
        createCollectionIndexes(db)
        createTagPolicy(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..6 && newVersion == 7) { "Нет миграции $oldVersion → $newVersion" }
        createTagPolicy(db)
        val legacy = app.getSharedPreferences("recovery-tag-aliases-$projectId", Context.MODE_PRIVATE).getString("rules", null)
        if (legacy != null && readTagPolicy(db) == null) writeTagPolicy(db, TagAliases.decode(legacy))
        if (oldVersion == 6) return
        val columns = db.rawQuery("PRAGMA table_info(collections)", null).use { cursor ->
            val name = cursor.getColumnIndexOrThrow("name")
            buildSet { while (cursor.moveToNext()) add(cursor.getString(name)) }
        }
        if ("cover" !in columns) db.execSQL("ALTER TABLE collections ADD COLUMN cover TEXT NOT NULL DEFAULT ''")
        if ("settings" !in columns) db.execSQL("ALTER TABLE collections ADD COLUMN settings TEXT NOT NULL DEFAULT ''")
        if (oldVersion >= 4) return
        createCollectionIndexes(db)
        val rebuildFts = oldVersion < 3
        val rows = if (rebuildFts) db.rawQuery("SELECT payload FROM materials", null)
            else db.rawQuery("SELECT payload FROM materials WHERE payload LIKE ?", arrayOf("%\"recoveryPartOrigin\"%"))
        rows.use { cursor ->
            while (cursor.moveToNext()) {
                val entry = LibraryEntry(JSONObject(cursor.getString(0)))
                if (rebuildFts) index(db, entry)
                indexCollectionPhotoCopy(db, entry)
            }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) db.execSQL("CREATE TABLE IF NOT EXISTS note_folders(name_key TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL)")
        // Additive metadata lets older APKs keep opening the same schema-7 database.
        if (!db.isReadOnly) db.execSQL("CREATE TABLE IF NOT EXISTS pending_topic_restore(id INTEGER PRIMARY KEY CHECK(id=1), appearance TEXT NOT NULL)")
        if (!db.isReadOnly) db.execSQL("""
            CREATE TABLE IF NOT EXISTS local_import_jobs(
                id TEXT PRIMARY KEY NOT NULL, revision INTEGER NOT NULL, state TEXT NOT NULL,
                draft TEXT NOT NULL, material_id TEXT, error TEXT, created_at INTEGER NOT NULL, copied INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        if (!db.isReadOnly) createAiJobsTable(db)
        if (!db.isReadOnly) {
            db.execSQL("CREATE TABLE IF NOT EXISTS local_index_versions(name TEXT PRIMARY KEY)")
            db.beginTransaction()
            try {
                if (db.compileStatement("INSERT OR IGNORE INTO local_index_versions VALUES('video-1')").executeInsert() != -1L) {
                    db.rawQuery("SELECT payload FROM materials WHERE deleted=0 AND (payload LIKE '%recoveryVideoTranscripts%' OR payload LIKE '%video/%')", null).use { rows ->
                        while (rows.moveToNext()) index(db, LibraryEntry(JSONObject(rows.getString(0))))
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        mutableTagAliases.value = readTagPolicy(db) ?: TagAliases()
    }

    private val mutableNoteFolders = MutableStateFlow<List<String>>(emptyList())
    val noteFolders = mutableNoteFolders.asStateFlow()

    private fun readNoteFolders(db: SQLiteDatabase): List<String> =
        db.rawQuery("SELECT name FROM note_folders ORDER BY name_key", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun insertNoteFolder(db: SQLiteDatabase, value: String) {
        val name = cleanNoteFolder(value)
        require(name.isNotEmpty()) { "Введите название папки" }
        db.insertWithOnConflict("note_folders", null, ContentValues().apply {
            put("name_key", noteFolderKey(name))
            put("name", name)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @Synchronized fun createNoteFolder(name: String) {
        val db = writableDatabase
        insertNoteFolder(db, name)
        mutableNoteFolders.value = readNoteFolders(db)
    }

    @Synchronized fun changeNoteFolder(current: String, replacement: String?) {
        val db = writableDatabase
        val key = noteFolderKey(current)
        val next = replacement?.let(::cleanNoteFolder)
        require(next == null || next.isNotBlank()) { "Введите название папки" }
        db.beginTransaction()
        try {
            val nextKey = next?.let(::noteFolderKey)
            if (nextKey != null && nextKey != key) {
                val knownNames = readNoteFolders(db).asSequence() + entries.value.asSequence().map(LibraryEntry::noteFolder)
                require(knownNames.none { noteFolderKey(it) == nextKey }) { "Папка с таким названием уже существует" }
            }
            db.delete("note_folders", "name_key=?", arrayOf(key))
            if (next != null) insertNoteFolder(db, next)
            val entries = db.rawQuery("SELECT id,payload FROM materials WHERE payload LIKE ?", arrayOf("%\"$NoteFolderKey\"%")).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val record = JSONObject(cursor.getString(1))
                        if (noteFolderKey(record.text(NoteFolderKey)) == key) add(cursor.getString(0) to record)
                    }
                }
            }
            entries.forEach { (id, record) ->
                if (next == null) record.remove(NoteFolderKey) else record.put(NoteFolderKey, next)
                record.put("recoveryEditedAt", System.currentTimeMillis())
                db.update("materials", ContentValues().apply { put("payload", record.toString()) }, "id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refresh()
    }

    private fun pendingTopicAppearance(db: SQLiteDatabase): String? =
        db.rawQuery("SELECT appearance FROM pending_topic_restore WHERE id=1", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun replayTopicAppearance(db: SQLiteDatabase): Boolean {
        if (db.isReadOnly) return false
        val saved = pendingTopicAppearance(db) ?: return true
        return try {
            val committed = topicAppearanceArchive.merge(ArchivedTopicAppearance.decode(JSONObject(saved)))
            if (committed) {
                db.delete("pending_topic_restore", "id=1", null)
                mutableTopicAppearanceRevision.value += 1
            }
            committed
        } catch (_: Exception) {
            android.util.Log.w("LibraryStore", "Topic appearance restore remains pending")
            false
        }
    }

    private fun createTagPolicy(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tag_policy(id INTEGER PRIMARY KEY CHECK(id=1), rules TEXT NOT NULL)")
    }

    private fun readTagPolicy(db: SQLiteDatabase): TagAliases? =
        db.rawQuery("SELECT rules FROM tag_policy WHERE id=1", null).use { cursor ->
            if (cursor.moveToFirst()) TagAliases.fromJson(JSONObject(cursor.getString(0))) else null
        }

    private fun writeTagPolicy(db: SQLiteDatabase, value: TagAliases) {
        val rules = value.toJson()
        TagAliases.fromJson(rules)
        db.insertWithOnConflict("tag_policy", null, ContentValues().apply {
            put("id", 1)
            put("rules", rules.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it == 1L) { "Не удалось сохранить правила тегов" } }
    }

    private fun createCollectionIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS collection_members_by_material ON collection_members(material_id, collection_id)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS collection_photo_copies(
                material_id TEXT PRIMARY KEY NOT NULL,
                source_material_id TEXT NOT NULL,
                source_attachment_id TEXT NOT NULL,
                content_sha TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE INDEX IF NOT EXISTS collection_photo_copies_by_source
            ON collection_photo_copies(source_material_id, material_id, source_attachment_id, content_sha)
        """.trimIndent())
    }

    @Synchronized fun refresh() {
        val db = readableDatabase
        mutableNoteFolders.value = readNoteFolders(db)
        if (!db.inTransaction()) replayTopicAppearance(db)
        val rows = db.rawQuery("SELECT rowid,payload FROM materials WHERE deleted=0", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getLong(0) to LibraryEntry(JSONObject(cursor.getString(1))))
            }
        }
        catalogRowOrder.clear()
        rows.forEach { (row, entry) -> catalogRowOrder[entry.id] = row }
        mutable.value = rows.map { it.second }.sortedWith(catalogOrder)
        hasCatalogSnapshot = true
        refreshCollections()
    }

    /** Writers sharing this project store call this only after their outer transaction commits. */
    internal fun refreshMaterials(ids: Collection<String>, membershipMayHaveChanged: Boolean = false) {
        if (ids.isEmpty()) return
        val db = readableDatabase
        if (db.inTransaction()) return
        if (!hasCatalogSnapshot) {
            refresh()
            return
        }
        val changed = ids.associateWith { id ->
            db.rawQuery("SELECT rowid,payload FROM materials WHERE id=? AND deleted=0", arrayOf(id)).use { cursor ->
                if (!cursor.moveToFirst()) {
                    catalogRowOrder.remove(id)
                    null
                } else {
                    catalogRowOrder[id] = cursor.getLong(0)
                    LibraryEntry(JSONObject(cursor.getString(1)))
                }
            }
        }
        val previous = mutable.value
        val remaining = changed.keys.toMutableSet()
        var orderChanged = false
        val next = buildList {
            for (entry in previous) {
                if (!remaining.remove(entry.id)) {
                    add(entry)
                } else {
                    val current = changed[entry.id]
                    if (current != null) {
                        orderChanged = orderChanged || current.savedAt != entry.savedAt
                        add(current)
                    }
                }
            }
            remaining.mapNotNullTo(this) { changed[it] }
        }
        val currentCollections = collections.value
        val manualChanges = if (currentCollections.any { it.settings.rule == null }) changed.mapNotNull { (id, entry) ->
            if (entry == null || (!membershipMayHaveChanged && id !in remaining)) null
            else id to collectionsFor(id)
        }.toMap() else emptyMap()
        mutable.value = if (orderChanged || remaining.any { changed[it] != null }) next.sortedWith(catalogOrder) else next
        collections.value = currentCollections.map { collection ->
            val rule = collection.settings.rule
            var members: MutableSet<String>? = null
            for ((id, entry) in changed) {
                val wasMember = id in collection.visibleMembers
                val isMember = when {
                    entry == null -> false
                    rule != null -> rule.matches(entry, tagAliases.value)
                    else -> manualChanges[id]?.contains(collection.id) ?: wasMember
                }
                if (isMember == wasMember) continue
                val updated = members ?: collection.visibleMembers.toMutableSet().also { members = it }
                if (isMember) updated.add(id) else updated.remove(id)
            }
            members?.let { collection.copy(count = it.size, visibleMembers = it) } ?: collection
        }
    }

    private fun refreshCollections() {
        if (!hasCatalogSnapshot) {
            refresh()
            return
        }
        val manual = readableDatabase.rawQuery("SELECT collection_id, material_id FROM collection_members", null).use { cursor ->
            val result = mutableMapOf<String, MutableSet<String>>()
            while (cursor.moveToNext()) result.getOrPut(cursor.getString(0), ::hashSetOf).add(cursor.getString(1))
            result
        }
        val active = entries.value
        val activeIds = active.mapTo(hashSetOf(), LibraryEntry::id)
        collections.value = collectionRecords().map { collection ->
            val matchIds = collection.settings.rule?.let { rule ->
                active.asSequence().filter { rule.matches(it, tagAliases.value) }.map(LibraryEntry::id).toSet()
            } ?: manual[collection.id].orEmpty().intersect(activeIds)
            collection.copy(count = matchIds.size, visibleMembers = matchIds)
        }.sortedWith(collectionOrder)
    }

    private fun collectionRecords(): List<LibraryCollection> = readableDatabase.rawQuery(
        "SELECT id,name,cover,settings FROM collections", null,
    ).use { cursor -> buildList {
        while (cursor.moveToNext()) add(LibraryCollection(cursor.getString(0), cursor.getString(1), 0,
            CollectionCover.parse(cursor.getString(2)), CollectionSettings.parse(cursor.getString(3))))
    } }

    fun collectionCoverFile(cover: CollectionCover): File? = cover.photoSha.takeIf(collectionCoverDigest::matches)
        ?.let { mediaRoot.resolve(it).takeIf(File::isFile) }

    @Synchronized fun setCollectionCover(id: String, cover: CollectionCover, preparedPhoto: File? = null) {
        val db = writableDatabase
        check(db.rawQuery("SELECT 1 FROM collections WHERE id=?", arrayOf(id)).use { it.moveToFirst() }) { "Коллекция недоступна" }
        val next = if (preparedPhoto == null) cover else {
            require(preparedPhoto.isFile && preparedPhoto.length() in 1L..COLLECTION_COVER_BYTES) { "Обложка недоступна" }
            val digest = hash(preparedPhoto)
            val target = mediaRoot.resolve(digest)
            if (target.isFile) require(hash(target) == digest) { "Сохранённая обложка повреждена" }
            else {
                val stage = File.createTempFile(".cover-", ".jpg", mediaRoot)
                try {
                    preparedPhoto.copyTo(stage, overwrite = true)
                    require(hash(stage) == digest && stage.renameTo(target)) { "Не удалось сохранить обложку" }
                } finally { stage.delete() }
            }
            cover.copy(photoSha = digest)
        }
        require(next.photoSha.isEmpty() || collectionCoverFile(next) != null) { "Обложка недоступна" }
        val values = ContentValues().apply { put("cover", next.encode()) }
        check(db.update("collections", values, "id=?", arrayOf(id)) == 1) { "Коллекция недоступна" }
        refreshCollections()
    }
    @Synchronized fun find(id: String): LibraryEntry? = readableDatabase.rawQuery("SELECT payload FROM materials WHERE id=? AND deleted=0", arrayOf(id)).use { if (it.moveToFirst()) LibraryEntry(JSONObject(it.getString(0))) else null }
    fun localFile(attachment: JSONObject): File? {
        val sha = attachment.text("sha256").lowercase()
        if (!sha.matches(Regex("[a-f0-9]{64}"))) return null
        return File(mediaRoot, sha).takeIf { it.isFile }
    }
    @Synchronized fun upsert(entry: LibraryEntry, onlyNew: Boolean = false): Boolean {
        val db = writableDatabase; val normalized = entry.url.takeIf { it.isNotBlank() }?.let { canonicalUrl(it) }
        val nested=db.inTransaction()
        db.beginTransaction()
        try {
            val exists = if (normalized == null) {
                db.rawQuery("SELECT id FROM materials WHERE id=?", arrayOf(entry.id)).use { it.moveToFirst() }
            } else {
                db.rawQuery("SELECT id FROM materials WHERE id=? OR url=?", arrayOf(entry.id, normalized))
                    .use { it.moveToFirst() }
            }
            if (onlyNew && (exists || normalized?.let(::findLegacyX) != null)) { db.setTransactionSuccessful(); return false }
            val values = ContentValues().apply { put("id", entry.id); if (normalized == null) putNull("url") else put("url", normalized); put("payload", entry.json.toString()); put("deleted", 0) }
            require(!exists) { "Материал уже существует; используйте явное редактирование" }
            db.insertOrThrow("materials", null, values)
            index(db, entry)
            indexCollectionPhotoCopy(db, entry)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (!nested) refreshMaterials(listOf(entry.id))
        return true
    }
    // Called inside the job transaction. A derived index must not change user edit timestamps.
    internal fun updateKnowledge(entry: LibraryEntry, projection: JSONObject) {
        val db = writableDatabase
        check(db.inTransaction())
        entry.json.put(VideoKnowledgeKey, projection)
        check(db.update("materials", ContentValues().apply { put("payload", entry.json.toString()) },
            "id=? AND deleted=0", arrayOf(entry.id)) == 1)
        index(db, entry)
    }

    private fun index(db: SQLiteDatabase, e: LibraryEntry) {
        db.delete("material_fts", "id=?", arrayOf(e.id))
        val author = e.web?.text("author").orEmpty()
        db.insertOrThrow("material_fts", null, ContentValues().apply {
            put("id", e.id)
            put("title", if (e.hasReaderBodyOverride) e.readerTitle else e.title)
            put("body", (listOf(e.note, e.source, e.url, author) + e.indexedReaderSearchText() + e.activeSearchScans() + e.researchPdfPages().map { it.text }.toList() + e.searchableVideoText()).joinToString("\n"))
            put("topic", listOfNotNull(e.topic, e.topicSection).joinToString(" "))
            put("tags", e.tags.joinToString(" "))
        })
    }

    private fun indexCollectionPhotoCopy(db: SQLiteDatabase, entry: LibraryEntry) {
        val origin = entry.json.optJSONObject("recoveryPartOrigin")
        val sourceId = origin?.text("materialId").orEmpty()
        val attachmentId = origin?.text("attachmentId").orEmpty()
        val digest = if (entry.collectionOnly && sourceId.isNotBlank() && attachmentId.isNotBlank())
            entry.content.singleOrNull()?.text("sha256").orEmpty() else ""
        if (digest.isBlank()) {
            db.delete("collection_photo_copies", "material_id=?", arrayOf(entry.id))
        } else db.replaceOrThrow("collection_photo_copies", null, ContentValues().apply {
            put("material_id", entry.id)
            put("source_material_id", sourceId)
            put("source_attachment_id", attachmentId)
            put("content_sha", digest)
        })
    }

    fun edit(id: String, block: (JSONObject) -> Unit) {
        edit(id, requirePresent = false, block = block)
    }

    @Synchronized fun edit(id: String, requirePresent: Boolean, block: (JSONObject) -> Unit) {
        val e = find(id) ?: run {
            check(!requirePresent) { "Материал больше недоступен" }
            return
        }
        val oldTopic = e.topic
        val oldSection = e.topicSection
        block(e.json)
        if (e.topic != oldTopic && oldSection != null && e.topicSection == null) applyTopicSection(e.json, null, null)
        e.json.put("recoveryEditedAt",System.currentTimeMillis()); val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            db.update("materials", ContentValues().apply { put("payload", e.json.toString()) }, "id=?", arrayOf(id))
            index(db, e)
            indexCollectionPhotoCopy(db, e)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (!nested) refreshMaterials(listOf(id))
    }
    @Synchronized fun attachFiles(id: String, files: List<JSONObject>) {
        check(find(id) != null) { "Материал больше недоступен" }
        edit(id) { record ->
            val attachments = record.optJSONArray("attachments") ?: JSONArray()
            val byDigest = attachments.objects().associateBy { it.text("sha256") }.toMutableMap()
            for (file in files) {
                val digest = file.text("sha256")
                val existing = byDigest[digest]
                if (existing == null) {
                    attachments.put(file)
                    byDigest[digest] = file
                } else if (existing.text("role") in setOf("POSTER", "COVER")) {
                    existing.put("role", "CONTENT")
                }
            }
            record.put("attachments", attachments)
        }
    }
    @Synchronized fun hideMedia(id: String, attachmentId: String) {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val asset = entry.visualAttachments.firstOrNull { it.text("id") == attachmentId }
            ?: return
        require(asset.text("mimeType").let { it.startsWith("image/") || it.startsWith("video/") })
        edit(id) { record ->
            val hidden = record.optJSONArray("recoveryHiddenMedia") ?: JSONArray()
            val marker = JSONObject().put("id", attachmentId)
            if (!entry.isCombinedPhotoCarousel) {
                marker.put("sha256", asset.text("sha256")).put("url", mediaIdentity(asset.text("originUrl")))
            }
            record.put("recoveryHiddenMedia", hidden.put(marker))
        }
    }

    @Synchronized fun restoreHiddenMedia(id: String) = edit(id) { it.remove("recoveryHiddenMedia") }

    @Synchronized fun collectionsFor(materialId: String): Set<String> =
        readableDatabase.rawQuery("SELECT collection_id FROM collection_members WHERE material_id=?", arrayOf(materialId))
            .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    @Synchronized fun setMaterialTags(id: String, tags: List<String>) {
        check(find(id) != null) { "Материал больше недоступен" }
        edit(id) { record -> record.put("tags", JSONArray(cleanTags(tags))).put("recoveryTagsEdited", true) }
    }

    @Synchronized fun mergeTagsAsAliases(variants: List<String>, target: String): Pair<TagAliases, TagAliases> {
        writableDatabase
        val previous = tagAliases.value
        val merged = previous.merge(variants, target)
        saveTagAliases(merged)
        return previous to merged
    }

    @Synchronized fun removeTagAliases(target: String) {
        writableDatabase
        saveTagAliases(tagAliases.value.unmerge(target))
    }

    @Synchronized fun restoreTagAliases(expectedCurrent: TagAliases, previous: TagAliases): Boolean {
        writableDatabase
        if (tagAliases.value.rules != expectedCurrent.rules) return false
        saveTagAliases(previous)
        return true
    }

    @Synchronized fun setLegacyTagVisibility(keys: Set<String>, hidden: Boolean) {
        val normalized = cleanTags(keys.toList()).mapTo(hashSetOf(), ::tagKey)
        val previous = hiddenLegacyTagKeys.value
        val updated = if (hidden) previous + normalized else previous - normalized
        if (updated == previous) return
        check(legacyTagVisibility.edit().putStringSet("hidden", updated).commit()) {
            "Не удалось изменить видимость импортированных тегов"
        }
        mutableHiddenLegacyTagKeys.value = updated
    }

    @Synchronized fun setCatalogTag(raw: String, visible: Boolean) {
        val label = cleanTags(listOf(raw)).singleOrNull() ?: return
        val key = tagKey(tagAliases.value.canonical(label))
        val current = tagCatalog.value
        val added = current.added.filterNot { tagKey(tagAliases.value.canonical(it)) == key }.toSet()
        val hidden = current.hidden.filterNot { tagKey(tagAliases.value.canonical(it)) == key }.toSet()
        val updated = if (visible) TagCatalogPreferences(added + label, hidden)
            else TagCatalogPreferences(added, hidden + key)
        check(legacyTagVisibility.edit().putStringSet("custom", updated.added)
            .putStringSet("hiddenManual", updated.hidden).commit()) { "Не удалось изменить каталог тегов" }
        mutableTagCatalog.value = updated
    }

    private fun saveTagAliases(value: TagAliases) {
        writeTagPolicy(writableDatabase, value)
        mutableTagAliases.value = value
        refreshCollections()
    }

    @Synchronized fun setMaterialTopic(id: String, topic: String?) {
        val entry = checkNotNull(find(id)) { "Материал больше недоступен" }
        edit(id) { record ->
            val name = topic?.trim()?.take(100)?.ifBlank { "Без темы" } ?: "Без темы"
            record.put("topic", name).put("recoveryTopicEdited", topic != null)
            if (entry.topic != name || name == "Без темы") applyTopicSection(record, name, null)
            if (entry.topic != name || name == "Без темы") updateLibrarianExample(record, name, null)
        }
    }

    @Synchronized fun applyLibrarianTopic(id: String, topic: String): Boolean {
        val entry = find(id) ?: return false
        val name = topic.trim()
        if (entry.collectionOnly || entry.topic != "Без темы" || name.isBlank() || name == "Без темы" || name.length > 100) return false
        updateMaterialMetadata(id, null, MaterialOrganizationEdit(name, null), learnTopicChange = false)
        return true
    }

    @Synchronized internal fun applyLibrarianBatch(proposals: List<LibrarianBatchProposal>): LibrarianBatchReceipt {
        val db = writableDatabase
        val applied = linkedMapOf<String, String>()
        db.beginTransaction()
        try {
            for (proposal in proposals.distinctBy(LibrarianBatchProposal::id)) {
                val current = find(proposal.id) ?: continue
                if (!current.canApplyLibrarianSuggestion || current.json.toString() != proposal.expectedPayload) continue
                val section = proposal.section
                if (section != null && topicSections(entries.value, proposal.topic).none {
                        topicSectionKey(it.name) == topicSectionKey(section)
                    }) continue
                if (!applyLibrarianTopic(proposal.id, proposal.topic)) continue
                if (section != null) updateMaterialMetadata(proposal.id, null,
                    MaterialOrganizationEdit(proposal.topic, section), learnTopicChange = false)
                applied[proposal.id] = checkNotNull(find(proposal.id)).json.toString()
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (applied.isNotEmpty()) refreshMaterials(applied.keys)
        return LibrarianBatchReceipt(applied)
    }

    @Synchronized internal fun undoLibrarianBatch(receipt: LibrarianBatchReceipt): Int {
        val db = writableDatabase
        val restored = mutableListOf<String>()
        db.beginTransaction()
        try {
            for ((id, payload) in receipt.appliedPayloads) {
                val current = find(id) ?: continue
                if (current.json.toString() != payload) continue
                setMaterialTopic(id, null)
                restored += id
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (restored.isNotEmpty()) refreshMaterials(restored)
        return restored.size
    }

    @Synchronized fun setMaterialTopicAndSection(id: String, topic: String?, sectionName: String?) =
        updateMaterialMetadata(id, null, MaterialOrganizationEdit(topic, sectionName))

    @Synchronized fun updateMaterialMetadata(id: String, title: String?, organization: MaterialOrganizationEdit?,
        learnTopicChange: Boolean = true,
    ) {
        val entry = checkNotNull(find(id)) { "Материал больше недоступен" }
        if (title == null && organization == null) return
        edit(id) { record ->
            if (title != null) {
                if (entry.source == "Instagram" && record.text("recoveryTitleOrigin") != "user") {
                    record.put("recoverySourceHeading", entry.title)
                }
                record.put("title", title).put("recoveryTitleOrigin", "user")
            }
            if (organization != null) {
                val name = organization.topic?.trim()?.take(100)?.ifBlank { "Без темы" } ?: "Без темы"
                val requested = organization.section?.let(::cleanTopicSectionName)
                    ?.takeIf { it.isNotBlank() && name != "Без темы" }
                val section = requested?.let {
                    topicSections(entries.value, name).firstOrNull { section ->
                        topicSectionKey(section.name) == topicSectionKey(it)
                    }?.name ?: it
                }
                record.put("topic", name).put("recoveryTopicEdited", organization.topic != null)
                applyTopicSection(record, name, section)
                if (learnTopicChange && (entry.topic != name || entry.topicSection != section)) {
                    updateLibrarianExample(record, name, section)
                }
            }
        }
    }

    @Synchronized
    fun saveTopicSection(topic: String, title: String, ids: Set<String>, previousName: String? = null): String {
        val name = cleanTopicSectionName(title)
        require(topic.isNotBlank() && topic != "Без темы" && name.isNotBlank()) { "Укажите тему и название раздела" }
        require(ids.isNotEmpty() || previousName != null) { "Выберите материалы для раздела" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val chosen = ids.map { id ->
                val entry = checkNotNull(find(id)) { "Один из материалов больше недоступен" }
                check(entry.topic == topic && !entry.collectionOnly) { "Выбирайте материалы из темы «$topic»" }
                entry
            }
            val previous = previousName?.let(::topicSectionKey)
            val peers = entries.value.filter { it.topic == topic && !it.collectionOnly }
            val target = peers.mapNotNull { it.topicSection }.firstOrNull {
                topicSectionKey(it) == topicSectionKey(name) && topicSectionKey(it) != previous
            } ?: name
            if (previous != null) peers.filter { it.id !in ids && it.topicSection?.let(::topicSectionKey) == previous }
                .forEach { entry -> edit(entry.id) { applyTopicSection(it, null, null) } }
            chosen.forEach { entry -> edit(entry.id) { applyTopicSection(it, topic, target) } }
            if (previous != null && (ids.isEmpty() || topicSectionKey(target) != previous || target != previousName)) {
                val deleted = deletedEntries().map(DeletedMaterial::entry).filter {
                    it.topic == topic && it.topicSection?.let(::topicSectionKey) == previous
                }
                for (entry in deleted) {
                    applyTopicSection(entry.json, topic, target.takeIf { ids.isNotEmpty() })
                    entry.json.put("recoveryEditedAt", System.currentTimeMillis())
                    db.update("materials", ContentValues().apply { put("payload", entry.json.toString()) },
                        "id=? AND deleted>0", arrayOf(entry.id))
                }
            }
            db.setTransactionSuccessful()
            return target
        } finally {
            db.endTransaction()
            refresh()
        }
    }
    @Synchronized fun addDerivedMedia(id: String, asset: JSONObject, temp: File): JSONObject {
        val entry = checkNotNull(find(id)) { "Материал больше недоступен" }
        var parentId = asset.text("sourceAttachmentId")
        var parent = entry.attachments.firstOrNull {
            it.text("id") == parentId && it.text("sha256") == asset.text("sourceSha256")
        }
        if (parent == null) {
            val rendered = entry.visualAttachments.firstOrNull { it.text("id") == parentId && it.text("sha256") == asset.text("sourceSha256") }
            val variantId = rendered?.text("recoveryRenderedVariantId").orEmpty()
            parent = entry.attachments.firstOrNull { it.text("id") == variantId && it.text("sha256") == asset.text("sourceSha256") }
            if (parent != null) { parentId = variantId; asset.put("sourceAttachmentId", variantId) }
        }
        check(parent != null && localFile(parent) != null) { "Исходный файл больше недоступен" }
        val digest = asset.text("sha256")
        val role = asset.text("role")
        entry.attachments.firstOrNull {
            it.text("sha256") == digest && it.text("role") == role && it.text("sourceAttachmentId") == parentId &&
                it.optLong("sourceTimeMs", -1) == asset.optLong("sourceTimeMs", -1) && localFile(it) != null
        }?.let { return it }
        val target = File(mediaRoot, digest)
        if (target.exists()) check(hash(target) == digest) { "Сохранённый файл повреждён" }
        else check(temp.renameTo(target)) { "Не удалось сохранить копию" }
        edit(id) { record ->
            val attachments = record.optJSONArray("attachments") ?: JSONArray()
            record.put("attachments", attachments.put(asset))
        }
        return asset
    }

    private fun storedActiveAsset(entry: LibraryEntry, attachmentId: String, sha: String): JSONObject {
        val rendered = checkNotNull(entry.visualAttachments.firstOrNull {
            (it.text("id") == attachmentId || it.text("recoveryRenderedVariantId").let { variant -> variant.isNotBlank() && variant == attachmentId }) && it.text("sha256") == sha
        }) { "Исходный файл изменился" }
        val storedId = rendered.text("recoveryRenderedVariantId").ifBlank { rendered.text("id") }
        return checkNotNull(entry.attachments.firstOrNull { it.text("id") == storedId && it.text("sha256") == sha }) { "Исходный файл недоступен" }
    }

    private fun activeOcrAsset(entry: LibraryEntry, asset: JSONObject): JSONObject {
        storedActiveAsset(entry,asset.text("id"),asset.text("sha256"))
        val current = checkNotNull(entry.visualAttachments.firstOrNull {
            (it.text("id") == asset.text("id") || it.text("recoveryRenderedVariantId").let { variant -> variant.isNotBlank() && variant == asset.text("id") }) &&
                it.text("sha256") == asset.text("sha256")
        }) { "Изображение изменилось; повторите распознавание" }
        val file = checkNotNull(localFile(current)) { "Файл недоступен" }
        check(hash(file) == current.text("sha256")) { "Исходный файл повреждён" }
        return current
    }

    private fun retainOcr(record: JSONObject, attachmentId: String, scan: JSONObject) {
        val history = record.optJSONObject("recoveryMediaOcrHistory") ?: JSONObject()
        val key = "$attachmentId:${scan.text("sha256") }"
        require(history.has(key) || history.length() < 64) { "Слишком много сохранённых версий распознавания" }
        history.put(key,JSONObject(scan.toString()))
        record.put("recoveryMediaOcrHistory",history)
    }

    private fun rememberOcrVersion(record: JSONObject, attachmentId: String, scan: JSONObject) {
        val groups = record.optJSONObject(OCR_VERSIONS_KEY) ?: JSONObject()
        val key = "$attachmentId:${scan.text("sha256")}"
        val versions = groups.optJSONArray(key) ?: JSONArray()
        val equivalent = versions.objects().any { it.sameOcrVersion(scan) }
        if (equivalent) return
        require(versions.length() < 12 && groups.keys().asSequence().sumOf { groups.optJSONArray(it)?.length() ?: 0 } < 64) {
            "Достигнут предел сохранённых версий распознавания"
        }
        versions.put(JSONObject(scan.toString()).put("scanId", scan.ocrRevision()))
        record.put(OCR_VERSIONS_KEY, groups.put(key, versions))
    }

    private fun validateOcrPayload(record: JSONObject) {
        require(record.toString().toByteArray(Charsets.UTF_8).size <= 1_500_000) {
            "Результат не помещается в материал. Сохраните распознанный текст отдельной заметкой или файлом."
        }
    }

    private fun switchOcr(record: JSONObject, attachmentId: String, previousSha: String, nextSha: String,
        nextVersionId: String = attachmentId) {
        val scans = record.optJSONObject("recoveryMediaOcr") ?: JSONObject()
        scans.optJSONObject(attachmentId)?.takeIf { it.text("sha256") == previousSha }?.let { retainOcr(record,attachmentId,it) }
        val restored = record.optJSONObject("recoveryMediaOcrHistory")?.optJSONObject("$attachmentId:$nextSha")
            ?: scans.optJSONObject(nextVersionId)?.takeIf { it.text("sha256") == nextSha }
        if (restored == null) scans.remove(attachmentId) else scans.put(attachmentId,JSONObject(restored.toString()))
        record.put("recoveryMediaOcr",scans)
    }

    @Synchronized fun setReaderBody(id: String, text: String?) {
        require(text == null || text.length <= 200_000) { "Текст слишком большой" }
        check(find(id) != null) { "Материал недоступен" }
        edit(id) { record ->
            if (text == null) {
                record.remove("recoveryReadingText")
                record.remove(READER_LITERAL_EDIT_KEY)
            } else record.put("recoveryReadingText", text).put(READER_LITERAL_EDIT_KEY, true)
        }
    }

    @Synchronized fun replaceImage(id: String, originalAttachmentId: String, prepared: PreparedImage): JSONObject {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val supplied = entry.attachments.firstOrNull { it.text("id") == originalAttachmentId } ?: error("Изображение недоступно")
        val original = entry.imageReplacementSource(supplied) ?: supplied
        val current = entry.renderAttachment(original)
        require(original.text("mimeType").startsWith("image/") && prepared.asset.text("mimeType").startsWith("image/"))
        val currentFile = checkNotNull(localFile(current)) { "Исходный файл недоступен" }
        check(hash(currentFile) == current.text("sha256")) { "Исходный файл повреждён" }
        require(prepared.asset.text("sourceAttachmentId") in setOf(original.text("id"),current.text("recoveryRenderedVariantId").ifBlank { original.text("id") })) { "Копия относится к другому изображению" }
        require(prepared.file.length() in 1..64L*1024*1024) { "Копия превышает допустимый размер" }
        require(prepared.asset.text("sourceSha256") == current.text("sha256")) { "Изображение уже изменилось" }
        require(prepared.file.isFile && hash(prepared.file) == prepared.asset.text("sha256") && prepared.file.length() == prepared.asset.optLong("byteSize")) { "Копия повреждена" }
        val asset = JSONObject(prepared.asset.toString()).put("role","EDITED").put("recoveryReplacementVariant",true)
            .put("sourceAttachmentId",current.text("recoveryRenderedVariantId").ifBlank { original.text("id") })
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stored = addDerivedMedia(id,asset,prepared.file)
            edit(id) { record ->
                switchOcr(record,original.text("id"),current.text("sha256"),stored.text("sha256"))
                val map = record.optJSONObject("recoveryImageReplacements") ?: JSONObject()
                record.put("recoveryImageReplacements",map.put(original.text("id"),stored.text("id")))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refreshMaterials(listOf(id))
        return checkNotNull(find(id)).renderAttachment(original)
    }

    @Synchronized fun restoreImage(id: String, attachmentId: String) {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val selected = entry.attachments.firstOrNull { it.text("id") == attachmentId } ?: error("Изображение недоступно")
        val original = entry.imageReplacementSource(selected) ?: return
        activatePhotoVersion(id, original.text("id"), original.text("id"))
    }

    @Synchronized fun activatePhotoVersion(id: String, originalId: String, versionId: String) {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val lineage = PhotoLineage(entry.attachments)
        val original = checkNotNull(lineage.asset(originalId)?.takeIf {
            !entry.hidesMedia(it) && lineage.descendsFrom(versionId, it)
        }) {
            "Версия относится к другому изображению или уже недоступна"
        }
        val next = checkNotNull(lineage.asset(versionId)?.takeUnless(entry::hidesMedia)) { "Версия недоступна" }
        val file = checkNotNull(localFile(next)) { "Файл версии недоступен" }
        check(file.length() > 0 && hash(file) == next.text("sha256")) { "Файл версии повреждён" }
        val current = entry.renderAttachment(original)
        if (current.text("recoveryRenderedVariantId").ifBlank { originalId } == versionId) return
        edit(id) { record ->
            switchOcr(record, originalId, current.text("sha256"), next.text("sha256"), versionId)
            val replacements = record.optJSONObject("recoveryImageReplacements") ?: JSONObject()
            if (versionId == originalId) replacements.remove(originalId) else replacements.put(originalId, versionId)
            record.put("recoveryImageReplacements", replacements)
        }
    }

    @Synchronized fun saveResearchPdfPage(id: String, asset: JSONObject, page: Int, text: String, grid: List<List<String>>? = null) {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val attachment = referencedAiAsset(entry, asset.text("id"), asset.text("sha256"))
        require(attachment?.text("mimeType") == "application/pdf" && page > 0)
        val body = recoveryAiPrefix(text.trim(), 12_000)
        require(body.isNotBlank())
        edit(id) { record ->
            val old = record.optJSONArray(ResearchPdfPagesKey)?.objects().orEmpty()
            val updated = JSONObject().put("id", asset.text("id")).put("sha256", asset.text("sha256"))
                .put("page", page).put("text", body).put("truncated", text.trim().length > body.length)
            grid?.let { table -> updated.put("grid", JSONArray(table.map(::JSONArray))) }
            val pages = old.filterNot { raw -> raw.text("id") == asset.text("id") && raw.optInt("page") == page }
            record.put(ResearchPdfPagesKey, JSONArray((pages + updated).takeLast(40)))
        }
    }

    @Synchronized fun saveMediaOcr(id: String, asset: JSONObject, text: String, region: ImageEdit = ImageEdit(),
        model: String = "tessdata_best", engine: String = "Tesseract 5.5.1", editedText: String? = null,
        grid: List<List<String>>? = null, cloudJobId: String? = null,
    ): Boolean {
        val entry = checkNotNull(find(id)) { "Материал больше недоступен" }
        val active = activeOcrAsset(entry,asset)
        require(active.text("mimeType").startsWith("image/")) { "Для распознавания нужно изображение" }
        require(text.length <= 100_000) { "Текст распознавания слишком большой" }
        val versions = entry.ocrVersions(active)
        var activeChanged = true
        edit(id) { record ->
            val scans = record.optJSONObject("recoveryMediaOcr") ?: JSONObject()
            val previous = scans.optJSONObject(active.text("id"))?.takeIf { it.text("sha256") == asset.text("sha256") }
            val result = JSONObject().put("text", text).put("sha256", asset.text("sha256"))
                .put("language", "rus+eng").put("engine", engine).put("at", System.currentTimeMillis())
                .put("model", model).put("scanId", UUID.randomUUID().toString())
            if (cloudJobId != null) {
                result.put("cloudJobId", cloudJobId)
                result.remove("language")
            }
            if (region.changed) result.put("region", region.editMetadata())
            grid?.let { table -> result.put("grid", JSONArray(table.map(::JSONArray))) }
            if (editedText != null) {
                require(editedText.isNotBlank() && editedText.length <= 100_000) { "Проверьте длину текста" }
                if (editedText != text) result.put("editedText", editedText)
            }
            if (previous != null) {
                val sameScan = previous.sameOcrVersion(result, includeEdits = false)
                if (sameScan && (result.text("editedText").isBlank() || previous.text("editedText") == result.text("editedText"))) {
                    activeChanged = true
                    return@edit
                }
                if (previous.text("editedText").isNotBlank()) {
                    rememberOcrVersion(record, active.text("id"), result)
                    validateOcrPayload(record)
                    activeChanged = false
                    return@edit
                }
                versions.drop(1).firstOrNull { it.sameOcrVersion(result) }?.let { existing ->
                    selectOcrVersion(record, active, existing)
                    validateOcrPayload(record)
                    return@edit
                }
                rememberOcrVersion(record, active.text("id"), previous)
            }
            scans.put(active.text("id"), result)
            retainOcr(record,active.text("id"),result)
            record.put("recoveryMediaOcr", scans)
            validateOcrPayload(record)
        }
        return activeChanged
    }

    @Synchronized fun activateOcrVersion(id: String, asset: JSONObject, revision: String) {
        val entry = checkNotNull(find(id)) { "Материал больше недоступен" }
        val active = activeOcrAsset(entry, asset)
        val current = entry.ocrVersions(active)
        val selected = checkNotNull(current.firstOrNull { it.ocrRevision() == revision }) { "Версия распознавания недоступна" }
        if (current.firstOrNull()?.ocrRevision() == revision) return
        edit(id) { record ->
            selectOcrVersion(record, active, selected)
            validateOcrPayload(record)
        }
    }

    private fun selectOcrVersion(record: JSONObject, asset: JSONObject, selected: JSONObject) {
        val id = asset.text("id")
        val groups = record.optJSONObject(OCR_VERSIONS_KEY) ?: JSONObject()
        val group = "$id:${asset.text("sha256")}"
        val others = groups.optJSONArray(group)?.objects().orEmpty().filter { it.ocrRevision() != selected.ocrRevision() }
        record.put(OCR_VERSIONS_KEY, groups.put(group, JSONArray(others)))
        val scans = record.optJSONObject("recoveryMediaOcr") ?: JSONObject()
        scans.optJSONObject(id)?.let { rememberOcrVersion(record, id, it) }
        record.put("recoveryMediaOcr", scans.put(id, JSONObject(selected.toString())))
        retainOcr(record, id, selected)
    }

    @Synchronized fun editMediaOcr(id: String, asset: JSONObject, text: String?, expectedRevision: String? = null) {
        val entry = checkNotNull(find(id)) { "Материал недоступен" }
        val active = activeOcrAsset(entry,asset)
        val scan = checkNotNull(entry.json.optJSONObject("recoveryMediaOcr")?.optJSONObject(active.text("id"))
            ?.takeIf { it.text("sha256") == asset.text("sha256") }) { "Результат распознавания недоступен" }
        check(expectedRevision == null || scan.ocrRevision() == expectedRevision) { "Версия распознавания изменилась" }
        require(text == null || text.isNotBlank() && text.length <= 100_000) { "Проверьте длину текста" }
        val previous = JSONObject(scan.toString())
        if (text == null) scan.remove("editedText") else scan.put("editedText", text)
        if (previous.text("editedText") == scan.text("editedText")) return
        scan.put("scanId", UUID.randomUUID().toString())
        edit(id) { record ->
            retainOcr(record,active.text("id"),scan)
            record.getJSONObject("recoveryMediaOcr").put(active.text("id"), scan)
            validateOcrPayload(record)
        }
    }
    @Synchronized fun setDeleted(id: String, deleted: Boolean) {
        val removed = if (deleted) find(id) else null
        val activeImport = removed?.takeIf(LibraryEntry::needsImport)
        val values=ContentValues().apply { put("deleted", if (deleted) System.currentTimeMillis() else 0) }
        if (removed?.importAiApproval != null) {
            val payload = JSONObject(removed.json.toString())
            revokeImportAiApproval(payload)
            values.put("payload", payload.toString())
        }
        if (!deleted) readableDatabase.rawQuery("SELECT payload,deleted FROM materials WHERE id=?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) {
                val record = JSONObject(cursor.getString(0)).put("recoveryEditedAt", System.currentTimeMillis())
                val entry = LibraryEntry(record)
                if (cursor.getLong(1) != 0L && entry.needsImport) {
                    record.put("recoveryImportRevision", entry.importRevision + 1).put("state", "QUEUED")
                }
                values.put("payload", record.toString())
            }
        }
        val db = writableDatabase
        val updated = db.update("materials",values,"id=?",arrayOf(id))
        if (!db.inTransaction()) {
            if (updated != 0) refreshMaterials(listOf(id))
            activeImport?.let { cancelImport(it.id, it.importRevision) }
            removed?.let { cancelBackgroundImportAi(app, projectId, it) }
            if (!deleted) enqueuePendingImports(listOf(id))
        }
    }

    @Synchronized fun deletedEntries(): List<DeletedMaterial> = readableDatabase.rawQuery(
        "SELECT payload,deleted FROM materials WHERE deleted>0 ORDER BY deleted DESC,id", null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(DeletedMaterial(LibraryEntry(JSONObject(cursor.getString(0))), cursor.getLong(1)))
        }
    }

    @Synchronized fun restoreDeleted(ids: Set<String>): Int {
        val restored = mutableSetOf<String>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                val deleted = db.rawQuery("SELECT 1 FROM materials WHERE id=? AND deleted>0", arrayOf(id))
                    .use { it.moveToFirst() }
                if (deleted) {
                    setDeleted(id, false)
                    restored += id
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (restored.isNotEmpty()) {
            refreshMaterials(restored)
            enqueuePendingImports(restored)
        }
        return restored.size
    }

    @Synchronized fun cancelPendingImport(id: String): Boolean {
        val entry = find(id)?.takeIf(LibraryEntry::needsImport) ?: return false
        edit(id) {
            it.put("recoveryImportRevision", entry.importRevision + 1).put("state", "CANCELLED").remove("error")
            revokeImportAiApproval(it)
            recordDownloadOutcome(entry, it, this)
        }
        cancelImport(id, entry.importRevision)
        cancelBackgroundImportAi(app, projectId, entry)
        return true
    }

    @Synchronized fun requestImportRetry(id: String): Boolean {
        if (!markImportRetry(id, includeReady = true)) return false
        enqueuePendingImports(listOf(id))
        return true
    }

    @Synchronized fun retryExistingImports(revisions: Map<String, Long>) {
        if (revisions.isEmpty()) return
        val queued = mutableSetOf<String>()
        val db = writableDatabase
        db.beginTransaction()
        try {
            revisions.forEach { (id, revision) ->
                val entry = find(id) ?: return@forEach
                if (entry.importRevision == revision && entry.state != "CANCELLED" && entry.hiddenMedia.isEmpty() &&
                    markImportRetry(entry.id, includeReady = true)) queued += id
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refreshMaterials(queued)
    }

    private fun markImportRetry(id: String, includeReady: Boolean): Boolean {
        val entry = find(id) ?: return false
        val retryable = entry.state in setOf("PARTIAL", "FAILED", "ERROR") ||
            includeReady && entry.state in setOf("READY", "CANCELLED")
        if (entry.url.isBlank() || !retryable) return false
        edit(id) {
            it.put("recoveryImportRevision", entry.importRevision + 1).put("state", "QUEUED").remove("error")
            revokeImportAiApproval(it)
        }
        cancelBackgroundImportAi(app, projectId, entry)
        return true
    }

    @Synchronized fun enqueuePendingImports(ids: Collection<String>? = null) {
        val candidates = if (ids == null) entries.value else ids.mapNotNull(::find)
        candidates.filter(LibraryEntry::needsImport).forEach { enqueueImport(it.id, it.importRevision) }
    }

    @Synchronized fun editImport(id: String, revision: Long?, block: (JSONObject) -> Unit): Boolean {
        val entry = find(id) ?: return false
        if (revision != null && (!entry.needsImport || entry.importRevision != revision)) return false
        edit(id) { record ->
            block(record)
            recordDownloadOutcome(entry, record, this)
        }
        return true
    }

    @Synchronized fun refineInstagramTopic(
        id: String, revision: Long?, captions: List<String>, visualText: List<String>, complete: Boolean,
        media: Set<Pair<String, String>>,
        audioEvidence: String = "",
    ) {
        val current = find(id) ?: return
        if ((revision != null && current.importRevision != revision) || current.needsImport ||
            current.json.optBoolean("recoveryTopicEdited") || current.hasReaderBodyOverride) return
        val visible = current.visualAttachments.mapTo(hashSetOf()) { it.text("id") to it.text("sha256") }
        if (!visible.containsAll(media)) return
        if (audioEvidence.isNotBlank() && current.topic != "Без темы") return
        val speech = current.boundTopicSpeech().ifEmpty { listOfNotNull(audioEvidence.takeIf(String::isNotBlank)) }
        val topic = InstagramTopicEvidence.match(captions, visualText, instagramTopics(), speech)
        if ((visualText.isEmpty() && speech.isEmpty()) || (topic == null && !complete)) return
        edit(id) { it.applyInstagramTopic(topic, verifiedContent = complete) }
    }

    @Synchronized fun claimImport(id: String, revision: Long): LibraryEntry? {
        val claimed = editImport(id, revision) { it.put("state", "PROCESSING").remove("error") }
        return if (claimed) find(id) else null
    }

    @Synchronized fun requeueImport(id: String, revision: Long): Boolean {
        val entry = find(id) ?: return false
        if (entry.importRevision != revision || entry.state != "PARTIAL") return false
        edit(id) { it.put("state", "QUEUED") }
        return true
    }
    @Synchronized fun search(query: String): Set<String> {
        val words = librarySearchTerms(query)
        if (words.isEmpty()) return entries.value.map { it.id }.toSet()
        val db = readableDatabase
        val aliases = tagAliases.value
        if (aliases.rules.isNotEmpty()) return searchCandidates(words, null, aliases = aliases) {}.map(LibraryEntry::id).toSet()
        return db.rawQuery("SELECT material_fts.id $activeSearchRows", arrayOf(searchMatchExpression(words)))
            .use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
    }

    fun rankedSearch(query: String, allowedIds: Set<String>? = null, checkCancelled: () -> Unit = {}): List<LibrarySearchHit> {
        val terms = librarySearchTerms(query)
        if (terms.isEmpty() || allowedIds?.isEmpty() == true) return emptyList()
        val aliases = synchronized(this) {
            readableDatabase
            tagAliases.value
        }
        return rankLibrarySearch(searchCandidates(terms, allowedIds, aliases = aliases, checkCancelled = checkCancelled),
            terms, tagNames = { aliases.searchable(it.tags) }, checkCancelled = checkCancelled)
    }

    fun rankedTitlePreview(query: String, allowedIds: Set<String>? = null, limit: Int = 24,
        checkCancelled: () -> Unit = {}): List<LibrarySearchHit> {
        val terms = librarySearchTerms(query)
        if (terms.isEmpty() || limit <= 0 || allowedIds?.isEmpty() == true) return emptyList()
        return rankLibraryTitlePreview(searchCandidates(terms, allowedIds, titleOnly = true, checkCancelled = checkCancelled),
            terms, limit, checkCancelled)
    }

    internal fun researchCandidates(terms: List<String>, allowedIds: Set<String>, checkCancelled: () -> Unit): Sequence<LibraryEntry> {
        if (terms.isEmpty() || allowedIds.isEmpty()) return emptySequence()
        val lexical = searchCandidates(terms, allowedIds, matchAny = true, checkCancelled = checkCancelled)
        // Transcripts from earlier versions were persisted outside the article FTS index.
        // Reuse their bound records without rebuilding or migrating the regular library search.
        val videos = entries.value.asSequence().filter { entry ->
            checkCancelled()
            entry.id in allowedIds && (entry.source == "YouTube" || entry.content.any { it.text("mimeType").startsWith("video/") } ||
                instagramPostIdentity(entry.url)?.first in setOf("reel", "tv"))
        }
        return (lexical + videos).distinctBy(LibraryEntry::id)
    }

    private fun searchCandidates(terms: List<String>, allowedIds: Set<String>?, titleOnly: Boolean = false,
        aliases: TagAliases = TagAliases(),
        matchAny: Boolean = false,
        checkCancelled: () -> Unit): Sequence<LibraryEntry> {
        val (catalog, rows) = synchronized(this) {
            checkCancelled()
            val db = readableDatabase
            val snapshot = entries.value.takeIf { hasCatalogSnapshot && !db.inTransaction() }
            val fields = if (snapshot == null) "material_fts.id, materials.payload" else "material_fts.id"
            val index = if (titleOnly) "material_fts.title" else "material_fts"
            val groups = if (titleOnly) emptyList() else terms.map(aliases::keysForSearchWord)
            if (groups.any { it.isNotEmpty() }) {
                val entries = snapshot ?: db.rawQuery("SELECT payload FROM materials WHERE deleted=0", null).use { cursor ->
                    buildList { while (cursor.moveToNext()) { checkCancelled(); add(LibraryEntry(JSONObject(cursor.getString(0)))) } }
                }
                val matchesByWord = terms.map { word ->
                    db.rawQuery("SELECT material_fts.id ${searchRows(index)}", arrayOf(searchMatchExpression(listOf(word)))).use { cursor ->
                        buildSet { while (cursor.moveToNext()) { checkCancelled(); add(cursor.getString(0)) } }
                    }
                }
                return entries.asSequence().filter { entry ->
                    checkCancelled()
                    if (allowedIds != null && entry.id !in allowedIds) return@filter false
                    val keys = entry.tags.mapTo(hashSetOf()) { tagKey(aliases.canonical(it)) }
                    terms.indices.all { entry.id in matchesByWord[it] || keys.any(groups[it]::contains) }
                }
            }
            val expression = if (matchAny) terms.joinToString(" OR ") { searchMatchExpression(listOf(it)) }
                else searchMatchExpression(terms)
            val matches = db.rawQuery("SELECT $fields ${searchRows(index)}", arrayOf(expression)).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        checkCancelled()
                        val id = cursor.getString(0)
                        if (allowedIds == null || id in allowedIds) add(if (snapshot == null) cursor.getString(1) else id)
                    }
                }
            }
            snapshot to matches
        }
        // The IDs and the published entry list describe the same committed state. No payloads need
        // to be copied or parsed for a loaded catalog. Inside a transaction, read uncommitted rows directly.
        return when {
            rows.isEmpty() -> emptySequence()
            catalog == null -> rows.asSequence().map { LibraryEntry(JSONObject(it)) }
            else -> {
                val ids = rows.toHashSet()
                catalog.asSequence().filter { entry ->
                    checkCancelled()
                    entry.id in ids
                }
            }
        }
    }

    private val activeSearchRows: String
        get() = searchRows("material_fts")

    private fun searchRows(index: String) = "FROM material_fts JOIN materials ON materials.id=material_fts.id " +
        "WHERE $index MATCH ? AND materials.deleted=0"
    @Synchronized
    fun saveLinks(links: List<String>, topic: String? = null, tags: List<String> = emptyList(), sharedText: String = "",
        collectionId: String? = null, newCollectionName: String? = null, retryIncomplete: Boolean = false,
        collectionIds: Set<String> = emptySet(), generalCollection: Boolean = false, topicSection: String? = null,
        importEdits: ImportEdits = ImportEdits(), preserveExisting: Boolean = false, requireNew: Boolean = false,
        allowExistingOnly: Boolean = false): List<String> {
        require(links.size in 1..MAX_LINKS_PER_SAVE) { "Можно сохранить до $MAX_LINKS_PER_SAVE ссылок за раз" }
        val caption = sharedText.take(32_000).trim().takeIf { text ->
            val payloadLink = importLinksFromText(text).singleOrNull()
            links.size == 1 && payloadLink != null && canonicalUrl(payloadLink) == canonicalUrl(links.single()) ||
                preserveExisting && links.size > 1 && importLinksFromText(text).toSet() == links.toSet()
        }.orEmpty()
        val db = writableDatabase
        db.beginTransaction()
        val ids = try {
            val matches = if (preserveExisting || requireNew) links.associateWith { existingImportLink(canonicalUrl(it)) }
                else emptyMap()
            if (matches.values.any { it?.second == true }) {
                error("Ссылка уже в корзине. Восстановите материал в корзине, чтобы продолжить.")
            }
            if (requireNew) matches.values.firstNotNullOfOrNull { it }?.let { throw DuplicateImportException(it.first) }
            if (preserveExisting && !allowExistingOnly && matches.values.all { it != null }) {
                val duplicates = matches.values.mapNotNull { it?.first }.distinct()
                duplicates.singleOrNull()?.let { throw DuplicateImportException(it) }
                error("Все ссылки уже сохранены. Откройте их в библиотеке, чтобы изменить параметры.")
            }
            val target = collectionId ?: newCollectionName?.let(::resolveCollection)
                ?: if (generalCollection && collectionIds.isEmpty()) generalCollectionId() else null
            val targets = collectionIds + listOfNotNull(target)
            val ids = links.map { url ->
                matches[url]?.first ?: saveLink(url, topic, cleanTags(tags), caption, importEdits).also { id ->
                    if (topicSection != null) edit(id) {
                        val inferred = LibraryEntry(it).topic.takeIf { name -> importEdits.sourcePreview != null && name != "Без темы" }
                        applyTopicSection(it, topic ?: inferred, topicSection, manual = topic != null)
                    }
                }
            }.distinct()
            ids.forEach { id -> targets.forEach { setMembership(it, id, true) } }
            if (importEdits.capturePlacement.inNotes) {
                saveCaptureNote(ids, importEdits.capturePlacement.noteId, importEdits.capturePlacement.newNote)
            }
            if (retryIncomplete) ids.forEach { markImportRetry(it, includeReady = false) }
            db.setTransactionSuccessful()
            ids
        } finally {
            db.endTransaction()
        }
        if (importEdits.capturePlacement.inNotes || newCollectionName != null ||
            (generalCollection && collectionId == null && collectionIds.isEmpty())) refresh()
        else refreshMaterials(ids, membershipMayHaveChanged = collectionId != null || collectionIds.isNotEmpty())
        enqueuePendingImports(ids)
        return ids
    }

    fun saveUrl(raw: String): String = saveLinks(listOf(raw)).single()

    @Synchronized
    fun findImportLink(raw: String): LibraryEntry? {
        val normalized = canonicalUrl(raw)
        return existingImportLink(normalized)?.takeUnless { it.second }?.first?.let(::find)
    }

    private fun existingImportLink(normalized: String): Pair<String, Boolean>? {
        val exact = readableDatabase.rawQuery("SELECT id,deleted FROM materials WHERE url=?", arrayOf(normalized)).use { c ->
            if (c.moveToFirst()) c.getString(0) to (c.getLong(1) != 0L) else null
        }
        val matches = listOfNotNull(exact, findLegacyInstagram(normalized), findLegacyX(normalized),
            findLegacyYouTube(normalized), findLegacyMax(normalized), findLegacyVk(normalized))
        return matches.firstOrNull { !it.second } ?: matches.firstOrNull()
    }

    private fun findLegacyMax(normalized: String): Pair<String, Boolean>? {
        val path = maxMessagePath(normalized) ?: return null
        return readableDatabase.rawQuery("SELECT id,deleted,url FROM materials WHERE url LIKE ? ORDER BY deleted,rowid",
            arrayOf("%max.ru/c/%")).use { cursor ->
            while (cursor.moveToNext()) {
                if (maxMessagePath(cursor.getString(2)) == path) return@use cursor.getString(0) to (cursor.getLong(1) != 0L)
            }
            null
        }
    }

    private fun findLegacyVk(normalized: String): Pair<String, Boolean>? {
        val post = vkWallPost(normalized) ?: return null
        return readableDatabase.rawQuery("SELECT id,deleted,url FROM materials WHERE url LIKE ? ORDER BY deleted,rowid",
            arrayOf("%wall$post%")).use { cursor ->
            while (cursor.moveToNext()) {
                if (vkWallPost(cursor.getString(2)) == post) return@use cursor.getString(0) to (cursor.getLong(1) != 0L)
            }
            null
        }
    }

    private fun findLegacyYouTube(normalized: String): Pair<String, Boolean>? {
        val videoId = youtubeVideoId(normalized) ?: return null
        return readableDatabase.rawQuery(
            "SELECT id,deleted,url FROM materials WHERE url LIKE ? OR url LIKE ? OR url LIKE ? ORDER BY deleted,rowid",
            arrayOf("%youtube.com/%", "%youtu.be/%", "%youtube-nocookie.com/%"),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (youtubeVideoId(cursor.getString(2)) == videoId) return@use cursor.getString(0) to (cursor.getLong(1) != 0L)
            }
            null
        }
    }

    private fun saveLink(raw: String, topic: String?, tags: List<String>, sharedText: String, importEdits: ImportEdits): String {
        val normalized = canonicalUrl(raw)
        val old = existingImportLink(normalized)
        if (old != null) {
            val (id, deleted) = old
            if (deleted) setDeleted(id, false)
            if (topic != null || tags.isNotEmpty() || sharedText.isNotBlank()) edit(id) { record ->
                val oldTags = record.optJSONArray("tags")?.strings().orEmpty()
                val captionAdded = record.text("recoveryShareText").isBlank() && sharedText.isNotBlank()
                if (captionAdded) record.put("recoveryShareText", sharedText)
                val entry = LibraryEntry(record)
                if ((!record.has("recoveryAutoTags") || captionAdded) && !entry.hasReaderBodyOverride) {
                    val organization = organizeLink(entry.url, entry.readerTitle, entry.description,
                        articleText = entry.web?.text("readableText").orEmpty(), sharedCaption = entry.sharedCaption)
                    if (entry.source == "Instagram") {
                        record.applyAutomaticOrganization(organization.copy(topic = null, confidence = 0))
                        if (instagramPostIdentity(entry.url) != null && captionAdded) {
                            record.applyInstagramTopic(InstagramTopicEvidence.match(
                                listOf(entry.description, entry.sharedCaption), emptyList(), instagramTopics()), false)
                        }
                    } else record.applyAutomaticOrganization(organization)
                }
                if (topic != null) record.put("topic", topic).put("recoveryTopicEdited", true)
                if (tags.isNotEmpty()) {
                    record.put("tags", JSONArray(cleanTags(oldTags + tags)))
                }
            }
            return id
        }
        val id = UUID.randomUUID().toString()
        val j = JSONObject().put("id",id).put("sourceUrl",raw.trim()).put("title",when(sourceName(raw)){
            "Instagram" -> if (instagramPostIdentity(raw)?.first == "reel") "Reel из Instagram" else "Публикация Instagram"
            "YouTube" -> "Видео YouTube"
            "X" -> "Публикация X"
            else -> URI(raw.trim()).host
        }).put("originalText",raw.trim()).put("recoveryTitleOrigin","fallback").put("note","")
            .put("topic",topic ?: "Без темы").put("recoveryTopicEdited",topic != null)
            .put("tags",JSONArray(tags)).put("attachments",JSONArray()).put("savedAt",System.currentTimeMillis()).put("state","QUEUED")
        if (sharedText.isNotBlank()) j.put("recoveryShareText", sharedText)
        importEdits.apply(j)
        if (!importEdits.capturePlacement.inLibrary) j.put(CaptureOutsideLibraryKey, true)
        val entry = LibraryEntry(j)
        val preview = importEdits.sourcePreview
        val previewCaption = preview?.originalCaption.orEmpty().ifBlank { preview?.description.orEmpty() }
        val organization = organizeLink(raw.trim(), title = preview?.title.orEmpty(), description = previewCaption,
            sharedCaption = entry.sharedCaption)
        if (entry.source == "Instagram") {
            j.applyAutomaticOrganization(organization.copy(topic = null, confidence = 0))
            if (instagramPostIdentity(entry.url) != null) j.applyInstagramTopic(
                InstagramTopicEvidence.match(listOf(entry.sharedCaption, previewCaption), emptyList(),
                    importEdits.knownTopics ?: instagramTopics()), false)
        } else j.applyAutomaticOrganization(organization)
        upsert(LibraryEntry(j)); return id
    }

    fun savePhotoCarousel(
        selection: List<CarouselPhotoSelection>,
        title: String,
        topic: String?,
        sectionName: String? = null,
        organization: CarouselImportOrganization = CarouselImportOrganization(),
    ): String = savePhotoCarousel(selection, title, topic, sectionName, ::hash, organization)

    internal fun savePhotoCarousel(
        selection: List<CarouselPhotoSelection>,
        title: String,
        topic: String?,
        sectionName: String?,
        digestFile: (File) -> String,
    ): String = savePhotoCarousel(selection, title, topic, sectionName, digestFile, CarouselImportOrganization())

    private fun savePhotoCarousel(
        selection: List<CarouselPhotoSelection>,
        title: String,
        topic: String?,
        sectionName: String?,
        digestFile: (File) -> String,
        organization: CarouselImportOrganization,
    ): String {
        val ordered = selection.toList()
        require(ordered.size in 2..MaxCarouselPhotos) { "Выберите от 2 до $MaxCarouselPhotos фото" }
        require(ordered.distinct().size == ordered.size) { "В списке повторяются фото" }
        val root = mediaRoot.canonicalFile
        val selectedFiles = synchronized(this) { activeCarouselCandidates(ordered).map(CarouselPhotoCandidate::file) }
        val verified = selectedFiles.distinct().associateWith { file ->
            val version = carouselFileVersion(file, root)
            check(digestFile(file).equals(file.name, ignoreCase = true) && carouselFileVersion(file, root) == version) {
                "Одно из выбранных фото повреждено или изменилось"
            }
            version
        }
        return synchronized(this) {
            val candidates = activeCarouselCandidates(ordered)
            for (file in candidates.map(CarouselPhotoCandidate::file).distinct()) {
                check(verified[file] == carouselFileVersion(file, root)) { "Одно из выбранных фото изменилось" }
            }
            val attachments = candidates.map { candidate ->
                val item = candidate.selection
                val stored = storedActiveAsset(candidate.entry, item.attachmentId, item.sha256)
                combinedCarouselAttachment(candidate, stored)
            }
            val entry = combinedCarouselRecord(title, topic, sectionName, attachments)
            entry.json.put("tags", JSONArray(cleanTags(organization.tags))).put(ConfirmedImportTagsKey, true)
            organization.cover?.let(ordered::indexOf)?.takeIf { it >= 0 }?.let { index ->
                entry.json.put("recoveryCarouselCover", attachments[index].text("id"))
            }
            val db = writableDatabase
            db.beginTransaction()
            try {
                upsert(entry)
                val valid = collectionRecords().filter { it.settings.rule == null }.mapTo(hashSetOf(), LibraryCollection::id)
                organization.collections.intersect(valid).forEach { setMembership(it, entry.id, true) }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            refreshMaterials(listOf(entry.id), membershipMayHaveChanged = organization.collections.isNotEmpty())
            entry.id
        }
    }

    private fun activeCarouselCandidates(selection: List<CarouselPhotoSelection>): List<CarouselPhotoCandidate> {
        val sources = selection.map(CarouselPhotoSelection::materialId).distinct().map { materialId ->
            checkNotNull(find(materialId)) { "Один из исходных материалов больше недоступен" }
        }
        val available = carouselPhotoCandidates(sources, this).associateBy(CarouselPhotoCandidate::selection)
        return selection.map { item ->
            checkNotNull(available[item]) { "Одно из выбранных фото изменилось или больше недоступно" }
        }
    }

    @Synchronized fun saveSharedContent(text: String, attachments: JSONArray, topic: String? = null,
        tags: List<String> = emptyList(), collectionId: String? = null, newCollectionName: String? = null,
        collectionIds: Set<String> = emptySet(), generalCollection: Boolean = false, topicSection: String? = null,
        importEdits: ImportEdits = ImportEdits(), preventDuplicateFiles: Boolean = false, saveInNotes: Boolean = false,
        noteId: String? = null, configureNote: ((JSONObject) -> Unit)? = null): String {
        require(noteId == null || saveInNotes && runCatching { UUID.fromString(noteId).toString() == noteId }.getOrDefault(false))
        val body = text.take(32_000).trim()
        require(body.isNotBlank() || attachments.length() != 0 || saveInNotes && configureNote != null) {
            "Добавьте текст или файл"
        }
        if (preventDuplicateFiles && body.isBlank() && attachments.length() > 0) {
            val wanted = attachments.objects().map { it.text("sha256") }.sorted()
            val existing = activeFileImport(wanted)
            if (existing != null) throw DuplicateImportException(existing.id)
        }
        val id = noteId ?: UUID.randomUUID().toString()
        val title = body.lineSequence().firstOrNull { it.isNotBlank() }?.take(140)
            ?: attachments.objects().firstOrNull()?.text("displayName")?.takeIf(String::isNotBlank)
            ?: "Файлы · ${attachments.length()}"
        val record = JSONObject().put("id", id).put("sourceUrl", "").put("title", title).put("recoverySharedContent", true)
            .put("note", "").put("originalText", body).put("topic", topic ?: "Без темы")
            .put("recoveryTopicEdited", topic != null).put("tags", JSONArray(cleanTags(tags)))
            .put("savedAt", System.currentTimeMillis()).put("attachments", attachments).put("state", "READY")
        importEdits.apply(record)
        if (!importEdits.capturePlacement.inLibrary) record.put(CaptureOutsideLibraryKey, true)
        if (saveInNotes) record.put("recoverySavedInNotes", true).put("recoveryTopicEdited", true)
        else record.applyAutomaticOrganization(organizeLink("", sharedCaption = body))
        if (saveInNotes) configureNote?.invoke(record)
        if (body.isBlank() && attachments.length() == 0) {
            require(LibraryEntry(record).noteMaterialIds.isNotEmpty()) { "Добавьте текст, файл или материал" }
            if (importEdits.title.isBlank()) record.put("title", "Заметка")
        }
        if (topicSection != null) {
            val inferred = LibraryEntry(record).topic.takeIf { it in importEdits.knownTopics.orEmpty() }
            applyTopicSection(record, topic ?: inferred, topicSection, manual = topic != null)
        }
        val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            val target = collectionId ?: newCollectionName?.let(::resolveCollection)
                ?: if (generalCollection && collectionIds.isEmpty()) generalCollectionId() else null
            upsert(LibraryEntry(record))
            (collectionIds + listOfNotNull(target)).forEach { setMembership(it, id, true) }
            if (importEdits.capturePlacement.inNotes) {
                saveCaptureNote(listOf(id), importEdits.capturePlacement.noteId, importEdits.capturePlacement.newNote)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (!nested) {
            if (importEdits.capturePlacement.inNotes || newCollectionName != null ||
                (generalCollection && collectionId == null && collectionIds.isEmpty())) refresh()
            else refreshMaterials(listOf(id), membershipMayHaveChanged = collectionIds.isNotEmpty())
        }
        return id
    }

    private fun saveCaptureNote(ids: List<String>, noteId: String?, draft: CaptureNoteDraft?): String {
        check(writableDatabase.inTransaction())
        val materials = ids.distinct().map { checkNotNull(find(it)) }
        require(materials.isNotEmpty())
        if (noteId != null) {
            val existing = checkNotNull(find(noteId)) { "Выбранная заметка недоступна" }
            require(existing.savedInNotes && existing.json.optBoolean("recoverySharedContent") && noteId !in ids) {
                "Выберите самостоятельную заметку"
            }
            edit(noteId, requirePresent = true) { it.putNoteMaterials(existing.noteMaterialIds + ids) }
            return noteId
        }
        val title = materials.singleOrNull()?.title?.takeIf(String::isNotBlank) ?: "Сохранённые материалы"
        val id = UUID.randomUUID().toString()
        val record = JSONObject().put("id", id).put("title", title).put("state", "READY")
            .put("savedAt", System.currentTimeMillis()).put("recoverySavedInNotes", true)
            .put("recoverySharedContent", true).put("recoveryTopicEdited", true)
            .put("attachments", JSONArray())
        if (draft != null) {
            record.put("originalText", draft.body.trim().take(32_000))
            val folder = noteFolders.value.firstOrNull { noteFolderKey(it) == noteFolderKey(draft.folder) }.orEmpty()
            record.applyNoteOrganization(folder, draft.pinned, null)
        }
        record.putNoteMaterials(ids)
        upsert(LibraryEntry(record))
        return id
    }

    @Synchronized fun addImportNote(id: String, noteId: String? = null, draft: CaptureNoteDraft? = null) =
        addImportNote(listOf(id), noteId, draft)

    @Synchronized fun addImportNote(ids: List<String>, noteId: String? = null, draft: CaptureNoteDraft? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            saveCaptureNote(ids, noteId, draft)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refresh()
    }

    private fun activeFileImport(hashes: List<String>): LibraryEntry? {
        val single = hashes.singleOrNull()
        val sql = if (single != null) "SELECT payload FROM materials WHERE deleted=0 AND payload LIKE ?"
            else "SELECT payload FROM materials WHERE deleted=0 AND (url IS NULL OR url='')"
        val args = single?.let { arrayOf("%$it%") }
        return readableDatabase.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                val entry = LibraryEntry(JSONObject(cursor.getString(0)))
                val assets = entry.json.optJSONArray("attachments")?.objects().orEmpty()
                    .filter { it.text("role") in setOf("", "CONTENT") }
                if (!entry.collectionOnly && !entry.savedInNotes && entry.url.isBlank() && entry.json.optBoolean("recoverySharedContent") &&
                    entry.json.text("originalText").isBlank() &&
                    assets.map { it.text("sha256") }.sorted() == hashes) return@use entry
            }
            null
        }
    }

    private fun readFileJob(cursor: android.database.Cursor) = ImportFileJob(
        cursor.getString(0), ImportFileDraft.decode(JSONObject(cursor.getString(3))),
        ImportFileState.valueOf(cursor.getString(2)), cursor.getLong(1),
        cursor.getString(4), cursor.getString(5), cursor.getInt(6), cursor.getLong(7),
    )

    @Synchronized fun refreshFileJobs(): List<ImportFileJob> {
        val jobs = readableDatabase.rawQuery("SELECT id,revision,state,draft,material_id,error,copied,created_at FROM local_import_jobs ORDER BY created_at DESC,rowid DESC", null)
            .use { cursor -> buildList { while (cursor.moveToNext()) add(readFileJob(cursor)) } }
        mutableFileJobs.value = jobs
        return jobs
    }

    @Synchronized fun backgroundAiCandidates(): List<LibraryEntry> =
        readableDatabase.rawQuery("SELECT payload FROM materials WHERE deleted=0 AND payload LIKE ?", arrayOf("%recoveryBackgroundImportAi%"))
            .use { cursor -> buildList { while (cursor.moveToNext()) add(LibraryEntry(JSONObject(cursor.getString(0)))) } }

    @Synchronized fun getFileJob(id: String): ImportFileJob? =
        readableDatabase.rawQuery("SELECT id,revision,state,draft,material_id,error,copied,created_at FROM local_import_jobs WHERE id=?", arrayOf(id))
            .use { cursor -> if (cursor.moveToFirst()) readFileJob(cursor) else null }

    @Synchronized fun putFileJob(draft: ImportFileDraft): ImportFileJob {
        require(draft.uris.size in 1..40 && draft.uris.distinct().size == draft.uris.size)
        require(draft.uris.all { android.net.Uri.parse(it).scheme == "content" } && draft.ownedGrants.all { it in draft.uris })
        val job = ImportFileJob(draft = draft, createdAt = System.currentTimeMillis())
        writableDatabase.insertOrThrow("local_import_jobs", null, ContentValues().apply {
            put("id", job.id)
            put("revision", job.revision)
            put("state", job.state.name)
            put("draft", draft.encode().toString())
            put("created_at", job.createdAt)
        })
        refreshFileJobs()
        return job
    }

    private fun updateFileJob(job: ImportFileJob) {
        writableDatabase.update("local_import_jobs", ContentValues().apply {
            put("revision", job.revision)
            put("state", job.state.name)
            put("draft", job.draft.encode().toString())
            put("material_id", job.materialId)
            put("error", job.error)
            put("copied", job.copied)
        }, "id=?", arrayOf(job.id))
    }

    @Synchronized fun claimFileJob(id: String, revision: Long): ImportFileJob? {
        val job = getFileJob(id)?.takeIf { it.revision == revision && it.pending } ?: return null
        return job.copy(state = ImportFileState.COPYING).also { updateFileJob(it); refreshFileJobs() }
    }

    @Synchronized fun updateFileJobProgress(id: String, revision: Long, copied: Int) {
        val job = getFileJob(id)?.takeIf { it.revision == revision && it.state == ImportFileState.COPYING } ?: return
        if (copied > job.copied) {
            updateFileJob(job.copy(copied = copied.coerceAtMost(job.draft.uris.size)))
            refreshFileJobs()
        }
    }

    @Synchronized fun requeueFileJob(id: String, revision: Long): Boolean {
        val job = getFileJob(id)?.takeIf { it.revision == revision && it.state == ImportFileState.COPYING } ?: return false
        updateFileJob(job.copy(state = ImportFileState.QUEUED))
        refreshFileJobs()
        return true
    }

    @Synchronized fun failFileJob(id: String, revision: Long, message: String) {
        val job = getFileJob(id)?.takeIf { it.revision == revision && it.pending } ?: return
        updateFileJob(job.copy(state = ImportFileState.FAILED, error = message))
        refreshFileJobs()
    }

    @Synchronized fun restartFileJob(id: String): ImportFileJob? {
        val job = getFileJob(id)?.takeIf { it.state == ImportFileState.FAILED } ?: return null
        return job.copy(revision = job.revision + 1, state = ImportFileState.QUEUED, error = null, copied = 0)
            .also { updateFileJob(it); refreshFileJobs() }
    }

    @Synchronized fun applyPendingImportOrganization(id: String, expected: ImportSuggestion,
        selected: Set<String>, update: (LibraryEntry, JSONObject) -> Unit) {
        val entry = find(id)?.takeIf { it.backgroundAiSuggestion == expected } ?: return
        val db = writableDatabase
        db.beginTransaction()
        try {
            edit(id) { update(entry, it) }
            val manual = collectionRecords().filter { it.settings.rule == null }.mapTo(hashSetOf(), LibraryCollection::id)
            selected.intersect(manual).forEach { setMembership(it, id, true) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refreshMaterials(listOf(id), membershipMayHaveChanged = selected.isNotEmpty())
    }

    @Synchronized fun stopFileJob(id: String): ImportFileJob? {
        val job = getFileJob(id)?.takeIf { it.pending || it.state == ImportFileState.FAILED } ?: return null
        updateFileJob(job.copy(revision = job.revision + 1, state = ImportFileState.CANCELLED, error = null))
        refreshFileJobs()
        return job
    }

    @Synchronized fun takeOwnershipOfFileGrant(raw: String): Boolean {
        val job = refreshFileJobs().firstOrNull {
            (it.pending || it.state == ImportFileState.FAILED) && raw in it.draft.uris
        } ?: return false
        if (raw !in job.draft.ownedGrants) updateFileJob(job.copy(draft = job.draft.copy(ownedGrants = job.draft.ownedGrants + raw)))
        return true
    }

    @Synchronized fun forgetCompletedFileGrants(id: String, revision: Long) {
        val job = getFileJob(id)?.takeIf { it.revision == revision && !it.pending && it.state != ImportFileState.FAILED } ?: return
        updateFileJob(job.copy(draft = job.draft.copy(ownedGrants = emptySet(), uris = emptyList(), text = "",
            edits = ImportEdits())))
        refreshFileJobs()
    }

    fun fileImportScratch(id: String, revision: Long): File {
        require(validLibraryProjectId(id) && id.isNotEmpty())
        return File(File(app.filesDir, "local-import-staging"), "${projectId.ifBlank { "home" }}-$id-$revision")
    }

    @Synchronized fun finishFileJob(id: String, revision: Long, assets: JSONArray): ImportFileJob? {
        val job = getFileJob(id)?.takeIf { it.revision == revision && it.state == ImportFileState.COPYING } ?: return null
        val draft = job.draft
        val db = writableDatabase
        db.beginTransaction()
        val completed = try {
            val valid = collectionRecords().filter { it.settings.rule == null }.mapTo(hashSetOf(), LibraryCollection::id)
            val targets = draft.collections.intersect(valid)
            val placement = draft.edits.capturePlacement
            val general = draft.generalCollection
            val effectiveEdits = if (!general && !placement.inLibrary && !placement.inNotes && targets.isEmpty()) {
                draft.edits.copy(capturePlacement = placement.copy(inLibrary = true))
            } else draft.edits
            val result = try {
                val material = saveSharedContent(draft.text, assets, draft.topic, draft.tags,
                    collectionIds = targets, topicSection = draft.section,
                    importEdits = effectiveEdits, preventDuplicateFiles = true,
                    generalCollection = general)
                job.copy(state = ImportFileState.READY, materialId = material)
            } catch (duplicate: DuplicateImportException) {
                if (targets.isNotEmpty()) targets.forEach { setMembership(it, duplicate.materialId, true) }
                else if (general) setMembership(generalCollectionId(), duplicate.materialId, true)
                if (placement.inNotes) saveCaptureNote(listOf(duplicate.materialId), placement.noteId, placement.newNote)
                job.copy(state = ImportFileState.DUPLICATE, materialId = duplicate.materialId)
            }
            updateFileJob(result)
            db.setTransactionSuccessful()
            result
        } finally { db.endTransaction() }
        if (draft.edits.capturePlacement != CapturePlacement() || draft.generalCollection) refresh()
        else completed.materialId?.let { refreshMaterials(listOf(it), membershipMayHaveChanged = true) }
        refreshFileJobs()
        return completed
    }

    @Synchronized
    fun addImportCollections(id: String, ids: Set<String>) {
        val existing = collectionsFor(id)
        val selected = collectionRecords().filter { it.settings.rule == null }.map { it.id }.toSet()
        if (find(id) != null) setMaterialCollections(id, (existing + ids).intersect(selected), selected)
    }

    private fun resolveCollection(name: String): String =
        readableDatabase.rawQuery("SELECT id FROM collections WHERE name=?", arrayOf(name.trim())).use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: createCollection(name)

    private fun generalCollectionId(): String {
        val (name, collection) = generalCollectionTarget(collectionRecords())
        return collection?.id ?: createCollection(name)
    }

    // The shortcode identifies the publication across route aliases and older URL formats.
    private fun findLegacyInstagram(normalized: String): Pair<String, Boolean>? {
        val shortcode = instagramPostIdentity(normalized)?.second ?: return null
        return readableDatabase.rawQuery(
            "SELECT id,deleted,url FROM materials WHERE url LIKE ? ORDER BY deleted, rowid",
            arrayOf("%instagram.com/%"),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (instagramPostIdentity(cursor.getString(2))?.second == shortcode) {
                    return@use cursor.getString(0) to (cursor.getLong(1) != 0L)
                }
            }
            null
        }
    }
    private fun findLegacyX(normalized: String): Pair<String, Boolean>? {
        val id = xPostId(normalized) ?: return null
        return readableDatabase.rawQuery(
            "SELECT id,deleted,url FROM materials WHERE url LIKE ? OR url LIKE ? ORDER BY deleted, rowid",
            arrayOf("%//%x.com/%", "%//%twitter.com/%"),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (xPostId(cursor.getString(2)) == id) return@use cursor.getString(0) to (cursor.getLong(1) != 0L)
            }
            null
        }
    }
    @Synchronized fun seedDelivered() {
        val bundledArchives = app.assets.list("delivery").orEmpty().toSet()
        for (name in listOf("requested-library.zip", "requested-library-2026-11-23.zip")) {
            if (name !in bundledArchives) continue
            val imported = readableDatabase.rawQuery("SELECT 1 FROM receipts WHERE name=?", arrayOf(name)).use { it.moveToFirst() }
            if (!imported) { app.assets.open("delivery/$name").use { importArchive(it) }; writableDatabase.insertOrThrow("receipts", null, ContentValues().apply { put("name",name) }) }
        }; refresh()
    }
    /** Validate complete archive into bounded staging before changing the database. */
    @Synchronized fun importArchive(input: InputStream): Int = importArchiveInternal(input,portable=false).visibleImported

    @Synchronized fun importPortableArchive(input: InputStream, keepLocalTagRules: Boolean = false): ArchiveImportReport =
        importArchiveInternal(input, portable = true, keepLocalTagRules = keepLocalTagRules)

    private fun importArchiveInternal(input: InputStream, portable: Boolean, keepLocalTagRules: Boolean = false): ArchiveImportReport {
        val stage = File(app.cacheDir, "restore-${UUID.randomUUID()}")
        check(stage.mkdirs()) { "Не удалось подготовить папку восстановления" }
        try {
            var total = 0L; var count = 0
            val stagedFiles = mutableMapOf<String, File>()
            ZipInputStream(input).use { zip ->
                while (true) {
                    val z = zip.nextEntry ?: break
                    require(++count <= 10000) { "Слишком много файлов" }
                    val name=z.name
                    require(!name.contains('\\') && !name.startsWith('/') && name.split('/').none { it==".." || it=="." }) { "Небезопасный путь в архиве" }
                    if (z.isDirectory) {
                        require(name == "library-media/" && zip.read() == -1) { "Некорректная папка вложений" }
                        continue
                    }
                    require(name=="library.json" || (name.startsWith("library-media/") && name.removePrefix("library-media/").isNotBlank() && !name.removePrefix("library-media/").contains('/'))) { "Неизвестная структура архива" }
                    // ZIP names are archive identifiers and may exceed the filesystem's filename limit.
                    val f = File(stage, count.toString())
                    require(stagedFiles.putIfAbsent(name, f) == null) { "Повтор пути в архиве" }
                    val entryLimit = if (name == "library.json") 16L * 1024 * 1024 else 64L * 1024 * 1024
                    val archiveRemaining = LIBRARY_ARCHIVE_LIMIT - total
                    val available = (stage.usableSpace - ARCHIVE_DISK_RESERVE).coerceAtLeast(0L)
                    val limit = minOf(entryLimit, archiveRemaining, available)
                    f.outputStream().use { output ->
                        try { total += copyBounded(zip, output, limit) }
                        catch (failure: IllegalArgumentException) {
                            if (limit == archiveRemaining) error("Распакованный архив превышает 2 ГиБ")
                            if (limit == available) error("Недостаточно места для распаковки архива")
                            throw failure
                        }
                    }
                }
            }
            val manifest = requireNotNull(stagedFiles["library.json"]) { "В архиве отсутствует описание библиотеки" }
            val root = JSONObject(manifest.readText())
            require(root.text("format")=="inspira-library" && root.optInt("schemaVersion") in 1..6) { "Нужен поддерживаемый архив материалов Inspira (схема 1–6)" }
            val archivedTags = if (root.has("recoveryTagAliases")) TagAliases.fromJson(root.opt("recoveryTagAliases")) else null
            val archivedNoteFolders = if (root.has("recoveryNoteFolders")) {
                val raw = root.getJSONArray("recoveryNoteFolders")
                require(raw.length() <= 10000)
                List(raw.length()) { index ->
                    val name = raw.get(index)
                    require(name is String && name.length <= 80 && cleanNoteFolder(name) == name && name.isNotEmpty()) {
                        "Некорректная папка заметок"
                    }
                    name
                }.distinctBy(::noteFolderKey)
            } else emptyList()
            val archivedTopics = if (root.has(TOPIC_APPEARANCE_ARCHIVE_KEY)) {
                ArchivedTopicAppearance.decode(root.opt(TOPIC_APPEARANCE_ARCHIVE_KEY)).takeUnless { it.isEmpty }
            } else null
            val topicPlan = archivedTopics?.encode()?.toString()
            val visibleRecords=strictObjects(root.opt("entries"),"entries").map(::LibraryEntry)
            val deletedRecords=if(root.has("recoveryDeletedEntries"))strictObjects(root.opt("recoveryDeletedEntries"),"recoveryDeletedEntries")else emptyList()
            val records=visibleRecords+deletedRecords.map { LibraryEntry(it.getJSONObject("payload")) }
            records.forEach { sanitizeDownloadHistory(it.json); stripImportAiApproval(it.json); it.json.remove(VideoKnowledgeKey) }
            val newCollections=if(root.has("recoveryCollections"))strictObjects(root.opt("recoveryCollections"),"recoveryCollections")else emptyList()
            val members=if(root.has("recoveryMembers"))strictObjects(root.opt("recoveryMembers"),"recoveryMembers")else emptyList()
            require(newCollections.size<=10000 && newCollections.all { it.text("id").isNotBlank() && it.text("name").isNotBlank() && it.text("name").length<=120 })
            require(newCollections.map { it.text("id") }.distinct().size == newCollections.size &&
                newCollections.map { it.text("name") }.distinct().size == newCollections.size) { "В архиве повторяются коллекции" }
            val archivedCollectionSettings = newCollections.associate { row ->
                require(!row.has("settings") || row.opt("settings") is String) { "Неверные настройки коллекции" }
                row.text("id") to CollectionSettings.parse(row.text("settings"))
            }
            val orderedArchiveMembers = members.groupBy({ it.text("collectionId") }, { it.text("materialId") })
                .mapValues { it.value.toHashSet() }
            require(archivedCollectionSettings.all { (id, settings) -> settings.materialOrder.all { it in orderedArchiveMembers[id].orEmpty() } }) {
                "Ручной порядок содержит материал вне коллекции"
            }
            validateArchiveCollectionParents(archivedCollectionSettings.mapValues { it.value.parentId })
            require(members.none { archivedCollectionSettings[it.text("collectionId")]?.rule != null }) {
                "Умная коллекция в архиве не может содержать ручные связи"
            }
            require(deletedRecords.all { it.optLong("deletedAt")>0 })
            require(records.size<=10000 && records.map { it.id }.distinct().size==records.size && records.all { it.id.isNotBlank() }) { "Неверные идентификаторы" }
            for(e in records) {
                strictObjects(e.json.opt("attachments"),"attachments")
                for(key in listOf("id","title","sourceUrl","note","topic","originalText"))require(!e.json.has(key)||e.json.isNull(key)||e.json.opt(key) is String) { "Неверное текстовое поле: $key" }
                if(e.json.has("tags")) { val value=e.json.opt("tags");require(value is JSONArray && (0 until value.length()).all{value.opt(it) is String}) { "Неверные теги" } }
            }
            val copies=mutableMapOf<File,File>()
            val hashes = mutableMapOf<File, String>()
            for(e in records) for(a in e.attachments) {
                val name=a.text("fileName"); require(name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name!="..")
                val file = requireNotNull(stagedFiles["library-media/$name"]) { "Отсутствует вложение $name" }
                val sha=a.text("sha256").lowercase();require(sha.matches(Regex("[a-f0-9]{64}")) && hashes.getOrPut(file) { hash(file) } == sha) { "Контрольная сумма вложения не совпала" }
                require(a.optLong("byteSize",file.length())==file.length()) { "Размер вложения не совпал" }
                copies[file]=File(mediaRoot,sha)
            }
            for (collection in newCollections) {
                val cover = CollectionCover.parse(collection.text("cover"))
                if (cover.photoSha.isBlank()) continue
                val file = stagedFiles["library-media/${cover.archiveFileName}"]
                require(file != null && file.length() in 1L..COLLECTION_COVER_BYTES &&
                    hashes.getOrPut(file) { hash(file) } == cover.photoSha) { "Повреждена обложка коллекции" }
                copies[file] = mediaRoot.resolve(cover.photoSha)
            }
            val topicPhotos = archivedTopics?.entries?.values.orEmpty().mapNotNull { it.photo }
            require(topicPhotos.distinctBy { it.sha256 }.size == topicPhotos.distinct().size) {
                "У одной обложки темы разные размеры в архиве"
            }
            for (photo in topicPhotos.distinct()) {
                val file = requireNotNull(stagedFiles[photo.archivePath]) { "Не найдена обложка темы в архиве" }
                photo.validate(file, hashes.getOrPut(file) { hash(file) })
                copies[file] = mediaRoot.resolve(photo.sha256)
            }
            val db=writableDatabase;var added=0
            val previousTopicPlan = pendingTopicAppearance(db)
            val repeatedTopicPlan = previousTopicPlan != null && previousTopicPlan == topicPlan
            if (previousTopicPlan != null && !repeatedTopicPlan) {
                require(replayTopicAppearance(db)) { "Не удалось завершить восстановление тем предыдущего архива" }
            }
            var importedCount=0
            var collectionsImported=0
            var restoredTagPolicy = false
            val enrichedTargets=hashSetOf<String>()
            val historyTargets=hashSetOf<String>()
            db.beginTransaction()
            try {
                if (archivedTags != null) {
                    val localTags = readTagPolicy(db)
                    if (localTags == null) {
                        writeTagPolicy(db, archivedTags)
                        restoredTagPolicy = true
                    } else if (localTags.rules != archivedTags.rules && !keepLocalTagRules) {
                        throw ArchiveMergeConflictException(ArchiveImportReport(conflicts = listOf(
                            ArchiveMergeConflict("tagPolicy", "", "", "Объединения тегов", listOf("recoveryTagAliases")),
                        )))
                    }
                }
                val inserted = mutableSetOf<String>()
                val visibleIds = visibleRecords.mapTo(hashSetOf()) { it.id }
                val materialMap = mutableMapOf<String, String>()
                val archivedById = records.associateBy { it.id }
                fun stored(id: String): Pair<LibraryEntry, Long>? =
                    db.rawQuery("SELECT payload,deleted FROM materials WHERE id=?", arrayOf(id)).use { cursor ->
                        if (cursor.moveToFirst()) LibraryEntry(JSONObject(cursor.getString(0))) to cursor.getLong(1) else null
                    }
                // Resolve every canonical group first; an alias may precede a safe fresh ID.
                for (entry in records) if (entry.url.isBlank()) materialMap[entry.id] = entry.id
                val sourceGroups = records.filter { it.url.isNotBlank() }.groupBy { archiveSourceIdentity(it.url) }
                for (aliases in sourceGroups.values) {
                    val normalized = canonicalUrl(aliases.first().url)
                    val exact = db.rawQuery("SELECT id,deleted FROM materials WHERE url=?", arrayOf(normalized)).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) to (cursor.getLong(1) != 0L) else null
                    }
                    val existing = if (instagramPostIdentity(normalized) != null) {
                        exact?.takeUnless { it.second } ?: findLegacyInstagram(normalized) ?: exact
                    } else exact ?: findLegacyX(normalized)
                    val target = existing?.first
                        ?: aliases.firstOrNull { stored(it.id) == null }?.id ?: run {
                        if (portable) throw ArchiveMergeConflictException(ArchiveImportReport(conflicts=aliases.map {
                            ArchiveMergeConflict("material",it.id,it.id,it.title.take(120),listOf("id","sourceUrl"))
                        }))
                        error("Конфликт идентификатора исходника в архиве; текущие данные не изменены")
                    }
                    aliases.forEach { materialMap[it.id] = target }
                }
                fun isEmptyLink(entry: LibraryEntry): Boolean {
                    val original = entry.json.text("originalText").trim()
                    return entry.state != "CANCELLED" && !entry.collectionOnly && entry.attachments.isEmpty() && entry.web == null &&
                        entry.json.optJSONObject("publication") == null && entry.json.optJSONObject("externalPublication") == null &&
                        !entry.hasReaderBodyOverride && !entry.json.has("recoveryVideoTranscripts") && entry.sharedCaption.isBlank() &&
                        (original.isBlank() || original == entry.url.trim())
                }
                val contentFields = setOf(
                    "attachments", "webPublication", "publication", "externalPublication", "originalText", "state", "error",
                    "recoverySnapshotAttachmentId", ResearchPdfPagesKey, "recoveryMediaOcr", "recoveryMediaOcrHistory", OCR_VERSIONS_KEY, "recoveryImageReplacements",
                    "recoveryReadingText", READER_LITERAL_EDIT_KEY, "recoveryHiddenMedia", "ocr",
                    POST_PROOFREAD_KEY,
                    "recoveryImageFraming",
                    "recoveryVideoTranscripts",
                )
                if (portable) {
                    val conflicts = portableArchiveConflicts(db,records,deletedRecords.mapTo(hashSetOf()) { it.getJSONObject("payload").text("id") },newCollections,materialMap,::isEmptyLink)
                    if (conflicts.isNotEmpty()) throw ArchiveMergeConflictException(ArchiveImportReport(conflicts=conflicts))
                }
                for (entry in records) {
                    if (entry.id == materialMap.getValue(entry.id) && upsert(entry, true)) {
                        inserted += entry.id
                        if (entry.id in visibleIds) added++
                    }
                }
                for (entry in records) {
                    if (entry.id !in inserted && entry.id in visibleIds && entry.url.isNotBlank()) {
                        val targetId = materialMap.getValue(entry.id)
                        val local = stored(targetId)
                        // Only a genuinely empty active link may receive verified archive content.
                        // Manual metadata, live local originals, tombstones and reader deletion intent win.
                        if (local != null && local.second == 0L && isEmptyLink(local.first) &&
                            canEnrichFromArchive(entry)) {
                            val record = JSONObject(local.first.json.toString())
                            val oldText = record.text("originalText")
                            for (field in contentFields) if (entry.json.has(field)) {
                                if (field != "originalText" || entry.json.text(field).isNotBlank()) {
                                    record.put(field, entry.json.get(field))
                                }
                            }
                            if (oldText != record.text("originalText") && !record.has("recoveryStubOriginalText")) {
                                record.put("recoveryStubOriginalText", oldText)
                            }
                            if (!entry.json.has("error") && entry.state == "READY") record.remove("error")
                            val filled = LibraryEntry(record)
                            check(db.update("materials", ContentValues().apply { put("payload", record.toString()) }, "id=?", arrayOf(targetId)) == 1)
                            index(db, filled)
                            indexCollectionPhotoCopy(db, filled)
                            enrichedTargets += targetId
                        }
                    }
                }
                // Only structured sanitized terminal evidence is unioned; local material content stays authoritative.
                for (entry in records) {
                    if (entry.id in inserted || entry.url.isBlank()) continue
                    val targetId=materialMap[entry.id] ?: continue
                    val local=stored(targetId)?.first ?: continue
                    if (!runCatching { archiveSourceIdentity(local.url)==archiveSourceIdentity(entry.url) }.getOrDefault(false)) continue
                    if (mergeDownloadHistory(local.json,entry.json)) {
                        check(db.update("materials",ContentValues().apply { put("payload",local.json.toString()) },"id=?",arrayOf(targetId)) == 1)
                        historyTargets += targetId
                    }
                }
                for (fragment in records) {
                    if (fragment.id !in inserted) continue // Never rewrite an existing user's fragment.
                    if (fragment.noteMaterialIds.isNotEmpty()) {
                        val ids = archivedNoteMaterialIds(fragment, materialMap) { stored(it) != null }
                        if (ids != fragment.noteMaterialIds) {
                            fragment.json.putNoteMaterials(ids)
                            check(db.update("materials", ContentValues().apply { put("payload", fragment.json.toString()) },
                                "id=?", arrayOf(fragment.id)) == 1)
                        }
                    }
                    if (remapCarouselPhotoOrigins(fragment, archivedById, materialMap) { stored(it)?.first }) {
                        check(db.update("materials", ContentValues().apply { put("payload", fragment.json.toString()) },
                            "id=?", arrayOf(fragment.id)) == 1)
                        index(db, fragment)
                    }
                    val origin = fragment.json.optJSONObject("recoveryPartOrigin") ?: continue
                    val oldSourceId = origin.text("materialId")
                    val archivedSource = archivedById[oldSourceId] ?: continue // Historical missing parent remains a snapshot.
                    val targetId = materialMap[oldSourceId] ?: continue
                    val target = stored(targetId)?.first ?: continue
                    fun sourceUrl(entry: LibraryEntry): String = entry.url.ifBlank { entry.json.optJSONObject("recoveryPartOrigin")?.text("url").orEmpty() }
                    fun sameSourceUrl(first: String, second: String): Boolean = first.isNotBlank() && second.isNotBlank() &&
                        runCatching { archiveSourceIdentity(first) == archiveSourceIdentity(second) }.getOrDefault(false)
                    val archivedUrl = sourceUrl(archivedSource)
                    val targetUrl = sourceUrl(target)
                    if ((archivedUrl.isNotBlank() || targetUrl.isNotBlank()) && !sameSourceUrl(archivedUrl,targetUrl)) continue
                    if (origin.text("url").isNotBlank() && !sameSourceUrl(origin.text("url"),archivedUrl)) continue
                    val next = JSONObject(origin.toString())
                    val sha = origin.text("sha256")
                    val attachmentId = origin.text("attachmentId")
                    if (sha.isNotBlank() && attachmentId.isNotBlank()) {
                        if (archivedSource.attachments.count { it.text("id") == attachmentId && it.text("sha256").equals(sha,true) } != 1) continue
                        val exact = target.attachments.filter { it.text("id") == attachmentId && it.text("sha256").equals(sha,true) }
                        val matched = if (exact.size == 1) exact.single() else if (exact.isEmpty())
                            target.attachments.filter { it.text("sha256").equals(sha,true) }.singleOrNull() else null
                        if (matched == null) continue // Ambiguous or unavailable bytes never manufacture provenance.
                        next.put("attachmentId",matched.text("id"))
                    } else {
                        if (sha.isNotBlank() || attachmentId.isNotBlank() || archivedSource.readerBody.isBlank() || archivedSource.readerBody != target.readerBody) continue
                    }
                    next.put("materialId",targetId)
                    if (next.toString() == origin.toString()) continue
                    if (!fragment.json.has("recoveryPartOriginSnapshot")) {
                        fragment.json.put("recoveryPartOriginSnapshot", JSONObject(origin.toString()))
                    }
                    fragment.json.put("recoveryPartOrigin", next)
                    check(db.update("materials", ContentValues().apply { put("payload", fragment.json.toString()) }, "id=?", arrayOf(fragment.id)) == 1)
                    index(db, fragment)
                    indexCollectionPhotoCopy(db, fragment)
                }
                for(item in deletedRecords) {
                    val payload = item.getJSONObject("payload")
                    val id=payload.text("id");val deletedAt=item.getLong("deletedAt")
                    // A duplicate canonical source cannot delete an unrelated row which reused its archive ID.
                    if (materialMap[id]?.let { it != id } == true) continue
                    db.rawQuery("SELECT payload,deleted FROM materials WHERE id=?",arrayOf(id)).use { c->if(c.moveToFirst() && (id in inserted || deletedAt>JSONObject(c.getString(0)).optLong("recoveryEditedAt")) && deletedAt>c.getLong(1))db.update("materials",ContentValues().apply{put("deleted",deletedAt)},"id=?",arrayOf(id)) }
                }
                val collectionMap = mutableMapOf<String,String>()
                val resolvedCollectionTargets = hashSetOf<String>()
                val insertedCollections = mutableSetOf<String>()
                for (collection in newCollections) {
                    val candidates = db.rawQuery("SELECT id FROM collections WHERE id=? OR name=?",arrayOf(collection.text("id"),collection.text("name"))).use { cursor ->
                        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                    }
                    require(candidates.size <= 1) { "Неоднозначное совпадение идентификатора и имени коллекции" }
                    val target = candidates.singleOrNull() ?: collection.text("id")
                    require(resolvedCollectionTargets.add(target)) { "Разные коллекции архива совпали с одной локальной коллекцией" }
                    collectionMap[collection.text("id")] = target
                    if (candidates.isEmpty()) {
                        db.insertOrThrow("collections",null,ContentValues().apply {
                            put("id",target); put("name",collection.text("name"))
                            put("cover",CollectionCover.parse(collection.text("cover")).encode())
                            put("settings","")
                        })
                        insertedCollections += target
                    }
                }
                collectionsImported=insertedCollections.size
                // All rows and aliases exist before forward parent references are resolved.
                for (collection in newCollections) {
                    val target = collectionMap.getValue(collection.text("id"))
                    if (target !in insertedCollections) continue // Existing local hierarchy/rules/order always win.
                    val settings = archivedCollectionSettings.getValue(collection.text("id"))
                    val parent = settings.parentId?.let { collectionMap.getValue(it) }
                    val remapped = settings.copy(parentId=parent, materialOrder = settings.materialOrder.mapNotNull(materialMap::get).distinct())
                    check(db.update("collections",ContentValues().apply { put("settings",remapped.encode()) },"id=?",arrayOf(target)) == 1)
                }
                val effectiveSettings = db.rawQuery("SELECT id,settings FROM collections",null).use { cursor ->
                    buildMap { while (cursor.moveToNext()) put(cursor.getString(0),CollectionSettings.parse(cursor.getString(1))) }
                }
                validateArchiveCollectionParents(effectiveSettings.mapValues { it.value.parentId })
                for (member in members) {
                    val collectionId = collectionMap[member.text("collectionId")] ?: member.text("collectionId")
                    val materialId = materialMap[member.text("materialId")] ?: member.text("materialId")
                    require(effectiveSettings.containsKey(collectionId) && db.rawQuery("SELECT 1 FROM materials WHERE id=?",arrayOf(materialId)).use { it.moveToFirst() }) { "Повреждена связь коллекции" }
                    // A legacy manual collection may alias a newer local smart collection; do not override its rule.
                    if (effectiveSettings.getValue(collectionId).rule != null) continue
                    db.insertWithOnConflict("collection_members",null,ContentValues().apply {
                        put("collection_id",collectionId); put("material_id",materialId)
                    },SQLiteDatabase.CONFLICT_IGNORE)
                }
                // Validate all pre-existing blobs before publishing any new one. The pool is shared
                // with other projects and workers, so a transaction must never delete a digest file.
                val canonicalMediaRoot = mediaRoot.canonicalFile
                require(copies.all { (file, target) -> hashes[file] == target.name }) { "Несогласованный хеш вложения" }
                val repairableTopicHashes = if (repeatedTopicPlan) topicPhotos.mapTo(hashSetOf()) { it.sha256 } else emptySet()
                val missing = copies.entries.distinctBy { it.value }.filter { (src, dst) ->
                    require(dst.canonicalFile == File(canonicalMediaRoot, dst.name)) { "Недопустимое расположение вложения" }
                    if (!dst.exists()) true
                    else {
                        val correct = dst.isFile && dst.length() == src.length() &&
                            runCatching { hash(dst) == dst.name }.getOrDefault(false)
                        require(correct || dst.isFile && dst.name in repairableTopicHashes) {
                            "Повреждён существующий файл"
                        }
                        !correct
                    }
                }
                val newBytes = missing.sumOf { it.key.length() }
                require(newBytes == 0L || mediaRoot.usableSpace >= newBytes + ARCHIVE_DISK_RESERVE) {
                    "Недостаточно места для восстановления новых вложений"
                }
                for ((src, dst) in missing) {
                    val temp = File(mediaRoot, ".incoming-${UUID.randomUUID()}")
                    try {
                        src.inputStream().use { source ->
                            java.io.FileOutputStream(temp).use { target ->
                                copyBounded(source, target, 64L * 1024 * 1024)
                                target.fd.sync()
                            }
                        }
                        if (dst.name in repairableTopicHashes) {
                            installVerifiedMediaDownload(temp, mediaRoot)
                        } else require(temp.renameTo(dst)) { "Не удалось сохранить вложение" }
                    } finally {
                        temp.delete()
                    }
                }
                root.optJSONArray("recoveryReceipts")?.strings()?.filter { it in setOf("requested-library.zip", "requested-library-2026-11-23.zip", StarterCollectionsReceipt) }?.forEach { name ->
                    db.insertWithOnConflict("receipts", null, ContentValues().apply { put("name", name) }, SQLiteDatabase.CONFLICT_IGNORE)
                }
                if (portable) db.insertWithOnConflict("receipts", null, ContentValues().apply {
                    put("name", StarterCollectionsReceipt)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                archivedNoteFolders.forEach { insertNoteFolder(db, it) }
                if (topicPlan != null && !repeatedTopicPlan) {
                    db.insertOrThrow("pending_topic_restore", null, ContentValues().apply {
                        put("id", 1)
                        put("appearance", topicPlan)
                    })
                }
                importedCount=inserted.size
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            if (restoredTagPolicy && archivedTags != null) mutableTagAliases.value = archivedTags
            refresh()
            val topicsPending = archivedTopics != null && pendingTopicAppearance(db) != null
            enqueuePendingImports()
            return ArchiveImportReport(imported=importedCount,visibleImported=added,enriched=enrichedTargets.size,
                skipped=records.size-importedCount-enrichedTargets.size,historiesMerged=historyTargets.size,
                collectionsImported=collectionsImported, tagAliasesImported = if (restoredTagPolicy) archivedTags?.rules?.size ?: 0 else 0,
                topicAppearanceImported = archivedTopics != null && !topicsPending, topicAppearancePending = topicsPending)
        } finally { stage.deleteRecursively() }
    }
    /** A consistent metadata snapshot; slow immutable-blob validation never holds the Store monitor. */
    fun prepareArchiveExport(): ArchiveExport {
        val snapshot = synchronized(this) { captureArchiveExport() }
        return snapshot.also { it.revalidate() }
    }

    /** Compatibility entry point. SAF callers should prepare before launching the document picker. */
    fun exportArchive(out: OutputStream) = prepareArchiveExport().writeTo(out)

    @Synchronized fun canRestoreStartupSnapshot(): Boolean {
        val db = readableDatabase
        return listOf("materials", "collections", "receipts", "local_import_jobs", "note_folders", "tag_policy").all { table ->
            db.rawQuery("SELECT 1 FROM $table LIMIT 1", null).use { !it.moveToFirst() }
        }
    }

    private fun validateArchiveCollectionParents(parents: Map<String,String?>) {
        val complete = hashSetOf<String>()
        for (id in parents.keys) {
            val path = hashSetOf<String>()
            var current: String? = id
            while (current != null && current !in complete) {
                require(parents.containsKey(current)) { "Родительская коллекция отсутствует в архиве" }
                require(path.add(current)) { "Цикл в иерархии коллекций" }
                current = parents.getValue(current)
            }
            complete.addAll(path)
        }
    }

    private fun captureArchiveExport(): ArchiveExport {
        val db = readableDatabase
        check(!db.inTransaction()) { "Дождитесь завершения сохранения перед экспортом" }
        require(replayTopicAppearance(db)) { "Не удалось завершить восстановление тем предыдущего архива" }
        val topics = topicAppearanceArchive.snapshot()
        var metadataBytes = 0L
        fun budget(value: String) {
            metadataBytes += value.toByteArray(Charsets.UTF_8).size
            require(metadataBytes <= 16L * 1024 * 1024) { "Описание архива превышает 16 МБ" }
        }
        val visible = mutableListOf<LibraryEntry>()
        val deleted = mutableListOf<JSONObject>()
        val ids = hashSetOf<String>()
        val savedCollections = mutableListOf<JSONObject>()
        val members = mutableListOf<JSONObject>()
        val receipts = mutableListOf<String>()
        val exportedTagPolicy: JSONObject?
        val exportedNoteFolders: List<String>
        db.beginTransaction()
        try {
            exportedTagPolicy = readTagPolicy(db)?.toJson()
            exportedNoteFolders = readNoteFolders(db)
            require(exportedNoteFolders.size <= 10_000) { "В профиле слишком много папок для архива" }
            exportedTagPolicy?.let { budget(it.toString()) }
            db.rawQuery("SELECT id,payload,deleted FROM materials",null).use { cursor ->
                while (cursor.moveToNext()) {
                    require(ids.size < 10000) { "В архиве более 10000 материалов" }
                    val payload = cursor.getString(1)
                    budget(payload)
                    val entry = LibraryEntry(JSONObject(payload))
                    sanitizeDownloadHistory(entry.json)
                    stripImportAiApproval(entry.json)
                    entry.json.remove(VideoKnowledgeKey)
                    require(entry.id.isNotBlank() && entry.id == cursor.getString(0) && ids.add(entry.id)) { "Неверный идентификатор материала" }
                    strictObjects(entry.json.opt("attachments"),"attachments")
                    for (key in listOf("id","title","sourceUrl","note","topic","originalText")) {
                        require(!entry.json.has(key) || entry.json.isNull(key) || entry.json.opt(key) is String) { "Неверное текстовое поле: $key" }
                    }
                    if (entry.json.has("tags")) {
                        val tags = entry.json.opt("tags")
                        require(tags is JSONArray && (0 until tags.length()).all { tags.opt(it) is String }) { "Неверные теги" }
                    }
                    val deletedAt = cursor.getLong(2)
                    require(deletedAt >= 0) { "Неверная отметка удаления" }
                    if (deletedAt == 0L) visible += entry
                    else deleted += JSONObject().put("payload",entry.json).put("deletedAt",deletedAt)
                }
            }
            db.rawQuery("SELECT id,name,cover,settings FROM collections",null).use { cursor ->
                while (cursor.moveToNext()) {
                    require(savedCollections.size < 10000) { "В архиве более 10000 коллекций" }
                    val row = JSONObject().put("id",cursor.getString(0)).put("name",cursor.getString(1))
                    cursor.getString(2).takeIf(String::isNotBlank)?.let { row.put("cover", it) }
                    val storedSettings = CollectionSettings.parse(cursor.getString(3))
                    val settings = if (storedSettings.materialOrder.isEmpty()) storedSettings.encode() else {
                        val linked = memberIds(row.text("id"))
                        storedSettings.copy(materialOrder = storedSettings.materialOrder.filter(linked::contains)).encode()
                    }
                    settings.takeIf(String::isNotBlank)?.let { row.put("settings",it) }
                    require(row.text("id").isNotBlank() && row.text("name").isNotBlank() && row.text("name").length <= 120) { "Неверная коллекция" }
                    budget(row.toString()); savedCollections += row
                }
            }
            val settingsById = savedCollections.associate { it.text("id") to CollectionSettings.parse(it.text("settings")) }
            validateArchiveCollectionParents(settingsById.mapValues { it.value.parentId })
            val collectionIds = settingsById.keys
            db.rawQuery("SELECT collection_id,material_id FROM collection_members",null).use { cursor ->
                while (cursor.moveToNext()) {
                    val row = JSONObject().put("collectionId",cursor.getString(0)).put("materialId",cursor.getString(1))
                    require(row.text("collectionId") in collectionIds && row.text("materialId") in ids) { "Повреждена связь коллекции" }
                    require(settingsById.getValue(row.text("collectionId")).rule == null) { "Умная коллекция содержит ручные связи" }
                    budget(row.toString()); members += row
                }
            }
            db.rawQuery("SELECT name FROM receipts",null).use { cursor ->
                while (cursor.moveToNext()) { val name = cursor.getString(0); budget(name); receipts += name }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        val all = visible + deleted.map { LibraryEntry(it.getJSONObject("payload")) }
        val files = linkedMapOf<String,ArchiveBlob>()
        val namesByDigest = mutableMapOf<String,String>()
        val canonicalRoot = mediaRoot.canonicalFile
        for (photo in topics.entries.values.mapNotNull { it.photo }.distinct()) {
            val file = mediaRoot.resolve(photo.sha256)
            require(file.canonicalFile.parentFile == canonicalRoot) { "Недопустимое расположение обложки темы" }
            val name = photo.archivePath.removePrefix("library-media/")
            files[name] = ArchiveBlob(name, file, photo.sha256, photo.bytes)
            namesByDigest[photo.sha256] = name
            require(files.size + 1 <= 10000) { "В архиве более 10000 файлов" }
        }
        for (row in savedCollections) {
            val cover = CollectionCover.parse(row.text("cover"))
            if (cover.photoSha.isBlank()) continue
            val file = checkNotNull(collectionCoverFile(cover)) { "Нет обложки коллекции" }
            require(file.canonicalFile.parentFile == canonicalRoot && file.length() in 1L..COLLECTION_COVER_BYTES) { "Повреждена обложка коллекции" }
            files[cover.archiveFileName] = ArchiveBlob(cover.archiveFileName, file, cover.photoSha, file.length())
            namesByDigest[cover.photoSha] = cover.archiveFileName
            require(files.size + 1 <= 10000) { "В архиве более 10000 файлов" }
        }
        for (entry in all) for (asset in entry.attachments) {
            val file = localFile(asset) ?: error("Нет вложения: ${asset.text("fileName")}")
            require(file.canonicalFile.parentFile == canonicalRoot) { "Недопустимое расположение вложения" }
            val bytes = file.length()
            require(bytes <= 64L * 1024 * 1024 && bytes == asset.optLong("byteSize",bytes)) { "Размер вложения изменился или превышает 64 МБ" }
            val name = asset.text("fileName")
            require(name.isNotBlank() && name !in setOf(".","..") && !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')) { "Недопустимое имя вложения" }
            var archiveName = namesByDigest[file.name] ?: name
            while (files[archiveName]?.let { it.sha256 != file.name } == true) archiveName = "${file.name}-$archiveName"
            require(("library-media/$archiveName").toByteArray(Charsets.UTF_8).size <= 65535) { "Слишком длинное имя вложения" }
            if (archiveName != name) asset.put("fileName",archiveName)
            files[archiveName] = ArchiveBlob(archiveName,file,file.name,bytes)
            namesByDigest[file.name] = archiveName
            require(files.size + 1 <= 10000) { "В архиве более 10000 файлов" }
        }
        val doc = JSONObject().put("format","inspira-library").put("schemaVersion",6).put("exportedAt",System.currentTimeMillis())
            .put("entries",JSONArray(visible.sortedByDescending { it.savedAt }.map { it.json }))
            .put("recoveryDeletedEntries",JSONArray(deleted)).put("recoveryCollections",JSONArray(savedCollections))
            .put("recoveryMembers",JSONArray(members)).put("recoveryReceipts",JSONArray(receipts))
        exportedTagPolicy?.let { doc.put("recoveryTagAliases", it) }
        if (exportedNoteFolders.isNotEmpty()) doc.put("recoveryNoteFolders", JSONArray(exportedNoteFolders))
        if (!topics.isEmpty) doc.put(TOPIC_APPEARANCE_ARCHIVE_KEY, topics.encode())
        val bytes = doc.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 16 * 1024 * 1024 && files.values.sumOf { it.bytes } + bytes.size <= LIBRARY_ARCHIVE_LIMIT) {
            "Библиотека превышает предел архива: 2 ГиБ суммарно, 64 МиБ на вложение, 16 МиБ на описание. Архив не создан."
        }
        return ArchiveExport(bytes,files.values.toList())
    }

    internal data class ArchiveBlob(val name: String, val file: File, val sha256: String, val bytes: Long)

    /** Metadata and references are private and immutable; stored content-addressed blobs have no GC writer. */
    class ArchiveExport internal constructor(private val manifest: ByteArray, private val files: List<ArchiveBlob>) {
        fun revalidate() { files.forEach { transfer(it,null) } }

        fun writeTo(openDestination: () -> OutputStream) {
            revalidate()
            writeValidated(openDestination())
        }

        fun writeTo(out: OutputStream) {
            revalidate()
            writeValidated(out)
        }

        private fun writeValidated(out: OutputStream) {
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("library.json")); zip.write(manifest); zip.closeEntry()
                files.forEach { blob ->
                    zip.putNextEntry(ZipEntry("library-media/${blob.name}"))
                    transfer(blob,zip)
                    zip.closeEntry()
                }
            }
        }

        /** Even an unexpected external mutation cannot cause an unbounded read or silent success. */
        private fun transfer(blob: ArchiveBlob, output: OutputStream?) {
            require(blob.file.isFile && blob.file.length() == blob.bytes) { "Вложение изменилось после подготовки архива" }
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            blob.file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(count > 0) { "Нет прогресса чтения вложения" }
                    require(count <= blob.bytes - copied) { "Вложение изменилось после подготовки архива" }
                    digest.update(buffer,0,count); output?.write(buffer,0,count); copied += count
                }
            }
            val actual = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
            require(copied == blob.bytes && actual == blob.sha256) { "Вложение повреждено или изменилось после подготовки архива" }
        }
    }

    @Synchronized fun savePartToCollection(
        sourceId: String,
        part: PostPart,
        collectionId: String?,
        newCollectionName: String? = null,
    ): String = savePart(sourceId, part, collectionId, newCollectionName, saveInNotes = false)

    @Synchronized fun savePartToNotes(sourceId: String, part: PostPart): String =
        savePart(sourceId, part, null, null, saveInNotes = true)

    private fun savePart(sourceId: String, part: PostPart, collectionId: String?, newCollectionName: String?,
        saveInNotes: Boolean): String {
        val source = checkNotNull(find(sourceId)) { "Исходный материал недоступен" }
        require(saveInNotes || (collectionId == null) != (newCollectionName == null))
        val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            val target = if (saveInNotes) null else collectionId ?: createCollection(checkNotNull(newCollectionName))
            target?.let(::requireManualCollection)
            val id = UUID.randomUUID().toString()
            val origin = JSONObject().put("materialId", sourceId)
                .put("url", source.url.ifBlank { source.json.optJSONObject("recoveryPartOrigin")?.text("url").orEmpty() })
            source.authorProfileUrl(origin.text("url"))?.let { origin.put("authorUrl", it) }
            val record = JSONObject().put("id", id).put("recoveryPartKind", part.label)
                .put("state", "READY").put("savedAt", System.currentTimeMillis())
                .put("attachments", JSONArray()).put("recoveryPartOrigin", origin)
            if (saveInNotes) record.put("recoverySavedInNotes", true).put("topic", source.topic)
            val sourceAsset = when (part) {
                is PostPart.Media -> part.prepared?.asset?.let { item ->
                    storedActiveAsset(source,item.text("sourceAttachmentId"),item.text("sourceSha256"))
                } ?: storedActiveAsset(source,part.asset.text("id"),part.asset.text("sha256"))
                is PostPart.Text -> part.source?.let { storedActiveAsset(source,it.text("id"),it.text("sha256")) }
            }
            if (sourceAsset != null) {
                require(source.attachments.any {
                    it.text("id") == sourceAsset.text("id") && it.text("sha256") == sourceAsset.text("sha256")
                }) { "Исходный файл недоступен" }
                origin.put("attachmentId", sourceAsset.text("id")).put("sha256", sourceAsset.text("sha256"))
            }
            when (part) {
                is PostPart.Text -> {
                    require(part.body.isNotBlank()) { "Текст пуст" }
                    record.put("title", part.label).put("originalText", part.body)
                    if (part.blocks.isNotEmpty()) record.put("webPublication",
                        JSONObject().put("readerBlocks", JSONArray(part.blocks)))
                }
                is PostPart.Media -> {
                    val file = partFile(this, part)
                    val attachment = JSONObject(part.asset.toString())
                    attachment.remove("recoveryReplacementVariant")
                    attachment.remove("recoveryRenderedVariantId")
                    attachment.remove("recoveryOriginalSha256")
                    if (part.prepared != null) {
                        attachment.put("sourceAttachmentId",checkNotNull(sourceAsset).text("id"))
                    }
                    if (part.prepared != null) {
                        val blob = File(mediaRoot, attachment.text("sha256"))
                        if (blob.exists()) check(hash(blob) == blob.name) { "Сохранённый файл повреждён" }
                        else check(file.renameTo(blob)) { "Не удалось сохранить копию" }
                    }
                    val name = attachment.text("fileName").ifBlank { attachment.text("sha256") }
                    record.put("title", attachment.text("displayName").takeIf {
                        it.isNotBlank() && !it.startsWith(attachment.text("sha256"))
                    } ?: part.label)
                    attachment.put("fileName", name).put("id", UUID.randomUUID().toString()).put("role", "CONTENT")
                    record.getJSONArray("attachments").put(attachment)
                }
            }
            upsert(LibraryEntry(record))
            if (target != null) db.insertOrThrow("collection_members", null, ContentValues().apply {
                put("collection_id", target)
                put("material_id", id)
            })
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
            if (!nested) refresh()
        }
    }

    private data class CollectionPhotoKey(val attachmentId: String, val digest: String)

    private fun collectionPhotoKey(asset: JSONObject) = CollectionPhotoKey(
        asset.text("recoveryRenderedVariantId").ifBlank { asset.text("id") },
        asset.text("sha256"),
    )

    private fun collectionPhotoCopies(sourceId: String, collectionId: String? = null): Map<String, Map<CollectionPhotoKey, String>> {
        val targetClause = if (collectionId == null) "" else "AND members.collection_id = ?"
        val args = if (collectionId == null) arrayOf(sourceId) else arrayOf(sourceId, collectionId)
        return readableDatabase.rawQuery("""
            SELECT members.collection_id, copy.source_attachment_id, copy.content_sha, copy.material_id
            FROM collection_photo_copies copy
            JOIN collection_members members ON members.material_id = copy.material_id
            JOIN materials item ON item.id = copy.material_id AND item.deleted = 0
            JOIN collections ON collections.id = members.collection_id
            WHERE copy.source_material_id = ? $targetClause
            ORDER BY copy.material_id
        """.trimIndent(), args).use { cursor ->
            val copiesByCollection = mutableMapOf<String, MutableMap<CollectionPhotoKey, String>>()
            while (cursor.moveToNext()) {
                val collection = copiesByCollection.getOrPut(cursor.getString(0)) { mutableMapOf() }
                val key = CollectionPhotoKey(cursor.getString(1), cursor.getString(2))
                collection.putIfAbsent(key, cursor.getString(3))
            }
            copiesByCollection
        }
    }

    @Synchronized fun collectionsWithAllPhotos(id: String): Set<String> {
        val source = find(id) ?: return emptySet()
        val photos = source.collectionPhotos.mapTo(hashSetOf(), ::collectionPhotoKey)
        if (photos.isEmpty()) return emptySet()
        return collectionPhotoCopies(id).filterValues { it.keys.containsAll(photos) }.keys
    }

    @Synchronized fun savePhotosToCollection(sourceId: String, collectionId: String?, newCollectionName: String? = null): List<String> {
        require((collectionId == null) != (newCollectionName == null))
        val source = checkNotNull(find(sourceId)) { "Материал недоступен" }
        val photos = source.collectionPhotos
        require(photos.isNotEmpty()) { "Нет фотографий" }
        photos.forEach { asset ->
            val file = checkNotNull(localFile(asset)) { "Фотография недоступна" }
            check(hash(file) == asset.text("sha256")) { "Фотография повреждена" }
        }
        val db = writableDatabase
        val nested = db.inTransaction()
        var changed = false
        var committed = false
        db.beginTransaction()
        try {
            val target = collectionId ?: createCollection(checkNotNull(newCollectionName))
            requireManualCollection(target)
            val existing = collectionPhotoCopies(sourceId, target)[target].orEmpty().toMutableMap()
            val result = photos.map { asset ->
                existing.getOrPut(collectionPhotoKey(asset)) {
                    savePartToCollection(sourceId, PostPart.Media(asset), target).also { changed = true }
                }
            }
            db.setTransactionSuccessful()
            changed = changed || collectionId == null
            committed = true
            return result
        } finally {
            db.endTransaction()
            if (committed && changed && !nested) refresh()
        }
    }

    @Synchronized fun ensureStarterCollections() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val marked = db.rawQuery("SELECT 1 FROM receipts WHERE name=?", arrayOf(StarterCollectionsReceipt)).use { it.moveToFirst() }
            if (marked) return
            val existing = collectionRecords()
            val existingNames = existing.mapTo(hashSetOf()) { it.name.trim().lowercase(Locale.ROOT) }
            val starterBoard = existing.all { it.name == GENERAL_COLLECTION_NAME }
            starterCollections.forEachIndexed { index, starter ->
                if (starter.name.lowercase(Locale.ROOT) !in existingNames) {
                    db.insertOrThrow("collections", null, ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("name", starter.name)
                        if (starterBoard) put("settings", CollectionSettings(position = index + 1L).encode())
                    })
                }
            }
            db.insertOrThrow("receipts", null, ContentValues().apply { put("name", StarterCollectionsReceipt) })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refreshCollections()
    }

    @Synchronized fun createCollection(name: String, materialId: String? = null, parentId: String? = null,
        rule: CollectionRule? = null, selectedCollections: Set<String> = emptySet(), shownCollections: Set<String> = emptySet()): String {
        require(name.trim().isNotBlank() && name.length <= 120) { "Введите название до 120 символов" }
        require(materialId == null || materialExists(materialId)) { "Материал недоступен" }
        require(materialId == null || rule == null) { "Умная коллекция заполняется по правилам" }
        parentId?.let(::requireCollectionSettings)
        val settings = CollectionSettings.parse(CollectionSettings(parentId = parentId, rule = rule).encode())
        val id = UUID.randomUUID().toString()
        val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            db.insertOrThrow("collections", null, ContentValues().apply {
                put("id", id); put("name", name.trim()); put("settings", settings.encode())
            })
            if (materialId != null) db.insertOrThrow("collection_members", null, ContentValues().apply {
                put("collection_id", id)
                put("material_id", materialId)
            })
            if (materialId != null && shownCollections.isNotEmpty()) {
                setMaterialCollections(materialId, selectedCollections, shownCollections)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (!nested) refreshCollections()
        return id
    }

    private fun requireCollectionSettings(id: String): CollectionSettings = readableDatabase.rawQuery(
        "SELECT settings FROM collections WHERE id=?", arrayOf(id),
    ).use { cursor ->
        check(cursor.moveToFirst()) { "Коллекция недоступна" }
        CollectionSettings.parse(cursor.getString(0))
    }

    private fun requireManualCollection(id: String) {
        require(requireCollectionSettings(id).rule == null) { "Умная коллекция заполняется по правилам" }
    }

    private fun updateCollectionSettings(id: String, settings: CollectionSettings) {
        check(writableDatabase.update("collections", ContentValues().apply { put("settings", settings.encode()) },
            "id=?", arrayOf(id)) == 1) { "Коллекция недоступна" }
    }

    @Synchronized fun setCollectionPinned(id: String, pinned: Boolean) {
        val settings = requireCollectionSettings(id)
        updateCollectionSettings(id, settings.copy(pinned = pinned, position = 0))
        refreshCollections()
    }

    @Synchronized fun setCollectionRule(id: String, rule: CollectionRule) {
        val settings = requireCollectionSettings(id)
        require(settings.rule != null) { "Правила доступны для умных коллекций" }
        updateCollectionSettings(id, settings.copy(rule = CollectionRule.parse(rule.toJson())))
        refreshCollections()
    }

    @Synchronized fun setCollectionParent(id: String, parentId: String?) {
        val all = collectionRecords().associateBy(LibraryCollection::id)
        val current = checkNotNull(all[id]) { "Коллекция недоступна" }
        val visited = mutableSetOf(id)
        var ancestor = parentId
        while (ancestor != null) {
            require(visited.add(ancestor)) { "Нельзя переместить коллекцию внутрь самой себя" }
            ancestor = checkNotNull(all[ancestor]) { "Родительская коллекция недоступна" }.settings.parentId
        }
        if (current.settings.parentId != parentId) {
            updateCollectionSettings(id, current.settings.copy(parentId = parentId, position = 0))
            refreshCollections()
        }
    }

    @Synchronized fun moveCollection(id: String, direction: Int) {
        require(direction == -1 || direction == 1)
        val all = collectionRecords()
        val item = checkNotNull(all.firstOrNull { it.id == id }) { "Коллекция недоступна" }
        val siblings = all.filter { it.settings.parentId == item.settings.parentId && it.settings.pinned == item.settings.pinned }
            .sortedWith(collectionOrder).toMutableList()
        val from = siblings.indexOf(item)
        val to = from + direction
        if (to !in siblings.indices) return
        siblings.add(to, siblings.removeAt(from))
        val db = writableDatabase
        db.beginTransaction()
        try {
            siblings.forEachIndexed { index, collection ->
                val position = index + 1L
                if (collection.settings.position != position) updateCollectionSettings(collection.id, collection.settings.copy(position = position))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        refreshCollections()
    }

    @Synchronized fun memberIds(collectionId: String): Set<String> {
        if (requireCollectionSettings(collectionId).rule != null) {
            if (!hasCatalogSnapshot) refresh()
            return collections.value.firstOrNull { it.id == collectionId }?.visibleMembers.orEmpty()
        }
        return readableDatabase.rawQuery("SELECT material_id FROM collection_members WHERE collection_id=?", arrayOf(collectionId))
            .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
    }

    @Synchronized fun setMaterialCollections(materialId: String, selected: Set<String>, shown: Set<String>) {
        require(selected.all { it in shown })
        require(materialExists(materialId)) { "Материал недоступен" }
        val current = collectionsFor(materialId).intersect(shown)
        val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            (current - selected).forEach { setMembership(it, materialId, false) }
            (selected - current).forEach { setMembership(it, materialId, true) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (!nested) refreshCollections()
    }

    @Synchronized fun setMembership(collectionId:String,materialId:String,member:Boolean) {
        if (!member) {
            removeCollectionMembers(collectionId, setOf(materialId))
            return
        }
        require(materialExists(materialId))
        requireManualCollection(collectionId)
        val db = writableDatabase
        db.insertWithOnConflict("collection_members", null, ContentValues().apply {
            put("collection_id", collectionId); put("material_id", materialId)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (!db.inTransaction()) refreshCollections()
    }

    @Synchronized fun removeCollectionMembers(collectionId: String, materialIds: Set<String>) {
        val settings = requireCollectionSettings(collectionId)
        require(settings.rule == null) { "Умная коллекция заполняется по правилам" }
        if (materialIds.isEmpty()) return
        val db = writableDatabase
        val nested = db.inTransaction()
        db.beginTransaction()
        try {
            for (id in materialIds) db.delete("collection_members", "collection_id=? AND material_id=?", arrayOf(collectionId, id))
            if (settings.materialOrder.any { it in materialIds }) updateCollectionSettings(collectionId,
                settings.copy(materialOrder = settings.materialOrder.filterNot(materialIds::contains)))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        if (!nested) refreshCollections()
    }

    @Synchronized fun moveCollectionMaterial(collectionId: String, materialId: String, direction: Int) {
        require(direction == -1 || direction == 1)
        val settings = requireCollectionSettings(collectionId)
        require(settings.rule == null) { "Умная коллекция заполняется по правилам" }
        val members = memberIds(collectionId)
        val active = manualCollectionOrder(entries.value.filter { it.id in members }, settings.materialOrder).map(LibraryEntry::id).toMutableList()
        val from = active.indexOf(materialId)
        val to = from + direction
        if (from < 0 || to !in active.indices) return
        active.add(to, active.removeAt(from))
        val activeIds = active.toHashSet()
        val reordered = active.iterator()
        val order = buildList {
            for (id in settings.materialOrder) if (id in members) {
                if (id !in activeIds) add(id) else if (reordered.hasNext()) add(reordered.next())
            }
            reordered.forEachRemaining(::add)
        }
        require(order.size <= 10000) { "В ручном порядке коллекции может быть до 10 000 материалов" }
        updateCollectionSettings(collectionId, settings.copy(materialOrder = order))
        refreshCollections()
    }

    private fun materialExists(id: String): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM materials WHERE id=? AND deleted=0", arrayOf(id),
    ).use { it.moveToFirst() }
    companion object {
        private val stores = mutableMapOf<String, LibraryStore>()
        fun get(context: Context, projectId: String = ""): LibraryStore = synchronized(this) {
            val app = context.applicationContext
            // A recreated Application must never inherit another application's open database handle.
            stores[projectId]?.takeIf { it.app === app } ?: LibraryStore(app,
                cancelImport = { id, revision -> cancelScheduledImport(app, id, revision, projectId) },
                projectId = projectId) { id, revision -> scheduleImport(app, id, revision, projectId) }
                .also { stores[projectId] = it }
        }
    }
}

internal data class LibraryCollection(
    val id: String,
    val name: String,
    val count: Int,
    val cover: CollectionCover = CollectionCover(),
    val settings: CollectionSettings = CollectionSettings(),
    val visibleMembers: Set<String> = emptySet(),
)
internal data class DeletedMaterial(val entry: LibraryEntry, val deletedAt: Long)
