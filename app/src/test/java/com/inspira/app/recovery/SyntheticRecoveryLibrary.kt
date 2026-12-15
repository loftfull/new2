package com.inspira.app.recovery

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val SYNTHETIC_READER_HOST = "fixture-reader.example"
internal const val SYNTHETIC_READER_QUERY = "fixture-reader"

/**
 * Fictional records and a generated PNG exercise the Recovery catalog and archive
 * contract without requiring production assets or a historical user library.
 */
internal object SyntheticRecoveryLibrary {
    const val materialCount = 21
    const val attachmentCount = 85
    private const val imageName = "example.png"
    private val image = java.util.Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAFCAIAAAD38zoCAAAAMklEQVR42mM0Ci8VkhAUVhaU5/5rbKJoKMr+edfeqwdfsvyEA5a/P3/+/PmTAcqjngQAY/leL7lGXyIAAAAASUVORK5CYII=",
    )
    private val digest = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }

    fun seed(store: LibraryStore) {
        if (store.find("sample-0") != null) return
        archive().inputStream().use { store.importArchive(it) }
    }

    fun archive(): ByteArray {
        val entries = JSONArray()
        repeat(materialCount) { index -> entries.put(material(index)) }
        val library = JSONObject().put("format", "inspira-library").put("schemaVersion", 6).put("entries", entries)
        return ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("library.json"))
                zip.write(library.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("library-media/$imageName"))
                zip.write(image)
                zip.closeEntry()
            }
        }.toByteArray()
    }

    private fun material(index: Int): JSONObject {
        val id = "sample-$index"
        val source = when (index) {
            0 -> "https://$SYNTHETIC_READER_HOST/article"
            1, 2 -> "https://t.me/example_recovery/$index"
            3 -> "https://www.instagram.com/p/ExampleRecovery/"
            else -> "https://catalog.example/articles/$index"
        }
        val attachments = JSONArray()
        repeat(if (index == 0) 5 else 4) { item ->
            attachments.put(JSONObject().put("id", "$id-photo-$item").put("fileName", imageName)
                .put("mimeType", "image/png").put("byteSize", image.size).put("sha256", digest)
                .put("role", if (item == 0) "COVER" else "CONTENT").put("width", 8).put("height", 5))
        }
        val record = JSONObject().put("id", id).put("sourceUrl", source)
            .put("title", "Учебный материал $index").put("state", "READY")
            .put("savedAt", 1_760_000_000_000L - index * 10_000L)
            .put("topic", if (index % 2 == 0) "Дизайн" else "Разработка")
            .put("tags", JSONArray(listOf("Пример", "Материал $index"))).put("attachments", attachments)
        if (index == 0) {
            val blocks = JSONArray()
            repeat(11) { block ->
                blocks.put(JSONObject().put("kind", "PARAGRAPH")
                    .put("runs", JSONArray().put(JSONObject().put("text", "Фрагмент вымышленной статьи $block."))))
            }
            record.put("webPublication", JSONObject().put("title", record.text("title"))
                .put("readableText", "Вымышленная статья для проверки каталога.")
                .put("articleCoverId", "$id-photo-0").put("readerBlocks", blocks))
        }
        return record
    }
}
