package com.inspira.app.recovery

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val SOURCE_ICON_BYTES = 64 * 1024
private const val ICON_TTL = 7L * 24 * 60 * 60 * 1000
private const val ICON_RETRY = 24L * 60 * 60 * 1000
private const val ICON_ORIGINS = 96
private val iconFileName = Regex("[a-f0-9]{64}-[a-f0-9]{64}[.]icon")
private val iconCacheSlots = Semaphore(2)
private val iconCacheWriteLock = Any()
private val activeIconOrigins = ConcurrentHashMap.newKeySet<String>()
internal val sourceIconCacheRevision = MutableStateFlow(0L)

/** A favicon receives only the imported public origin, never the post path/query or a proxy service. */
internal fun sourceIconOrigin(raw: String): String? = runCatching {
    val uri = URI(raw.trim())
    val host = uri.host.orEmpty().lowercase(Locale.ROOT).trimEnd('.')
    if (uri.scheme?.lowercase(Locale.ROOT) != "https" || uri.rawUserInfo != null || uri.port !in setOf(-1, 443) ||
        host.none(Char::isLetter) || '.' !in host || ':' in host ||
        host.endsWith(".localhost") || host == "localhost") return@runCatching null
    "https://$host"
}.getOrNull()

internal fun sourceIconOriginForKey(key: String, url: String? = null): String? =
    if (url != null) sourceIconOrigin(url) else key.takeIf { it.startsWith("web:") }
        ?.removePrefix("web:")?.let { sourceIconOrigin("https://$it") }

internal fun orbitSourceIconCacheKey(key: String): String = when (key) {
    "VC" -> "web:vc.ru"
    "Smart-lab" -> "web:smart-lab.ru"
    else -> key
}

internal fun sourceIconOriginDigest(origin: String): String = MessageDigest.getInstance("SHA-256")
    .digest(origin.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal data class SourceIconResponse(val bytes: ByteArray, val mimeType: String, val resolvedUrl: String)

private val faviconHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).also {
                require(it.isNotEmpty() && it.all(::publicAddress)) { "Недоступный адрес источника" }
            }
        })
        .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS).build()
}

private fun fetchSourceIcon(start: String, deadline: Long): SourceIconResponse {
    val origin = sourceIconOrigin(start) ?: error("Нужен публичный HTTPS-источник")
    var url = start
    repeat(3) {
        require(sourceIconOrigin(url) == origin) { "Значок находится вне источника" }
        val remaining = deadline - System.nanoTime()
        require(remaining > 0) { "Время загрузки значка истекло" }
        val request = Request.Builder().url(url).header("User-Agent", "KnowledgeHub-Favicon/1.0")
            .header("Accept", "image/*").build()
        val call = faviconHttp.newCall(request)
        call.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
        call.execute().use { response ->
            if (response.code in setOf(301, 302, 303, 307, 308)) {
                url = URI(url).resolve(response.header("Location") ?: error("Нет адреса значка")).toString()
                return@repeat
            }
            check(response.isSuccessful) { "Значок недоступен" }
            val body = response.body ?: error("Пустой значок")
            require(body.contentLength() <= SOURCE_ICON_BYTES) { "Значок слишком большой" }
            val bytes = body.byteStream().use { input ->
                java.io.ByteArrayOutputStream().also { copyBounded(input, it, SOURCE_ICON_BYTES.toLong()) }.toByteArray()
            }
            return SourceIconResponse(bytes, response.header("Content-Type").orEmpty(), url)
        }
    }
    error("Слишком много перенаправлений значка")
}

/** Decode bounded local ICO entries: embedded PNG or classic uncompressed 32-bit DIB. */
internal fun sourceIconImageBytes(bytes: ByteArray): ByteArray? {
    if (bytes.size !in 1..SOURCE_ICON_BYTES) return null
    fun bounds(candidate: ByteArray): Long {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(candidate, 0, candidate.size, options)
        return if (options.outWidth in 1..512 && options.outHeight in 1..512)
            options.outWidth.toLong() * options.outHeight else 0L
    }
    if (bytes.size >= 6 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
        bytes[2] == 1.toByte() && bytes[3] == 0.toByte()) {
        fun uint16(offset: Int) = (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8)
        fun uint32(offset: Int): Long = (0..3).sumOf { (bytes[offset + it].toLong() and 255) shl (it * 8) }
        val count = uint16(4)
        if (count !in 1..64 || 6 + count * 16 > bytes.size) return null
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val candidates = (0 until count).mapNotNull { index ->
            val entry = 6 + index * 16
            val length = uint32(entry + 8)
            val offset = uint32(entry + 12)
            if (length < 8 || offset < 6L + count * 16 || offset + length > bytes.size) return@mapNotNull null
            val begin = offset.toInt()
            val payload = bytes.copyOfRange(begin, begin + length.toInt())
            val encoded = if (png.indices.all { payload[it] == png[it] }) payload
                else classicIcoPng(payload, (bytes[entry].toInt() and 255).takeIf { it > 0 } ?: 256,
                    (bytes[entry + 1].toInt() and 255).takeIf { it > 0 } ?: 256) ?: return@mapNotNull null
            encoded.let { it to bounds(it) }
        }.filter { it.second > 0 }
        candidates.maxByOrNull { it.second }?.let { return it.first }
    }
    return bytes.takeIf { bounds(it) > 0 }
}

/** Only rel=icon hints already present in the imported page, resolved within the exact source origin. */
internal fun sameOriginIconCandidates(document: org.jsoup.nodes.Document, baseUrl: String): List<String> {
    val origin = sourceIconOrigin(baseUrl) ?: return emptyList()
    val base = document.selectFirst("base[href]")?.attr("href")?.let { href ->
        runCatching { URI(baseUrl).resolve(href).toString() }.getOrNull()?.takeIf { sourceIconOrigin(it) == origin }
    } ?: baseUrl
    return document.select("link[rel][href]").take(64).mapNotNull { link ->
        val rel = link.attr("rel").lowercase(Locale.ROOT).split(Regex("\\s+"))
        if (rel.none { it == "icon" || it == "apple-touch-icon" || it == "apple-touch-icon-precomposed" }) return@mapNotNull null
        val type = link.attr("type").lowercase(Locale.ROOT)
        if (type.contains("svg") || type.contains("avif")) return@mapNotNull null
        val url = runCatching { URI(base).resolve(link.attr("href")).toString() }.getOrNull()
            ?.takeIf { sourceIconOrigin(it) == origin } ?: return@mapNotNull null
        if (runCatching { URI(url).path.orEmpty().substringAfterLast('.').lowercase() in setOf("svg", "avif") }.getOrDefault(true)) return@mapNotNull null
        val sizes = Regex("([0-9]{1,4})x([0-9]{1,4})").findAll(link.attr("sizes"))
            .mapNotNull { size ->
                val w = size.groupValues[1].toInt(); val h = size.groupValues[2].toInt()
                (w * h).takeIf { w in 1..512 && h in 1..512 }
            }.maxOrNull() ?: 1
        url to sizes
    }.sortedByDescending { it.second }.map { it.first }.distinct().take(4)
}

/** Cosmetic private cache: a catalog render reads disk only and never starts a request. */
internal class SourceIconCache(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val root = File(context.applicationContext.cacheDir, "source-icons")

    private fun meta(origin: String): File = File(root, "${sourceIconOriginDigest(origin)}.json")
    private fun readMeta(origin: String): JSONObject? = runCatching {
        val file = meta(origin)
        if (file.length() !in 1L..2048L) null else JSONObject(file.readText())
    }.getOrNull()

    fun cachedIcon(key: String, url: String? = null): File? {
        val origin = sourceIconOriginForKey(key, url) ?: return null
        return cachedOrigin(origin) ?: if (url == null && key.startsWith("web:"))
            cachedOrigin(origin.replaceFirst("https://", "https://www.")) else null
    }

    private fun cachedOrigin(origin: String): File? = runCatching {
        val name = readMeta(origin)?.text("file").orEmpty()
        if (!iconFileName.matches(name) || !name.startsWith(sourceIconOriginDigest(origin) + "-")) return@runCatching null
        val file = File(root, name)
        if (!file.isFile || file.length() !in 1L..SOURCE_ICON_BYTES.toLong()) return@runCatching null
        if (hash(file) != name.substringAfter('-').removeSuffix(".icon")) return@runCatching null
        file
    }.getOrNull()

    /** Called only by an explicit publication import; failure does not change the imported post. */
    fun cacheForImportedUrl(url: String, declaredIcons: List<String> = emptyList(),
        fetch: ((String) -> SourceIconResponse)? = null): Boolean {
        if (hasOrbitBrandArtwork(catalogSourceKey(url))) return false
        val origin = sourceIconOrigin(url) ?: return false
        val previous = readMeta(origin)
        val safeDeclared = declaredIcons.filter { sourceIconOrigin(it) == origin }.distinct().take(4)
        val candidates = (safeDeclared + "$origin/favicon.ico").distinct()
        val candidatesDigest = sourceIconOriginDigest(candidates.joinToString("\n"))
        val newlyDeclared = safeDeclared.isNotEmpty() && previous?.text("file").isNullOrBlank() &&
            previous?.text("candidates") != candidatesDigest
        if (!newlyDeclared && (previous?.optLong("retryAfter") ?: 0L) > now() &&
            (previous?.text("file").isNullOrBlank() || cachedOrigin(origin) != null)) return false
        if (!activeIconOrigins.add(origin)) return false
        if (!iconCacheSlots.tryAcquire()) { activeIconOrigins.remove(origin); return false }
        try {
            root.mkdirs()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
            var selected: ByteArray? = null
            for (candidate in candidates) {
                if (System.nanoTime() >= deadline) break
                try {
                    val response = fetch?.invoke(candidate) ?: fetchSourceIcon(candidate, deadline)
                    require(sourceIconOrigin(response.resolvedUrl) == origin) { "Значок находится вне источника" }
                    require(response.bytes.size in 1..SOURCE_ICON_BYTES) { "Некорректный размер значка" }
                    val mime = response.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
                    require(mime.isBlank() || mime in setOf("image/png", "image/jpeg", "image/webp", "image/gif", "image/x-icon",
                        "image/vnd.microsoft.icon", "image/x-ico", "image/ico", "application/octet-stream")) { "Неподдерживаемый значок" }
                    selected = sourceIconImageBytes(response.bytes) ?: error("Неподдерживаемое изображение значка")
                    break
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { /* Try the next declared same-origin image within the shared deadline. */ }
            }
            val image = selected ?: error("Значок недоступен")
            val digest = MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }
            synchronized(iconCacheWriteLock) {
                val file = File(root, "${sourceIconOriginDigest(origin)}-$digest.icon")
                val stage = File.createTempFile("icon-", ".part", root)
                try {
                    java.io.FileOutputStream(stage).use { it.write(image); it.fd.sync() }
                    if (file.exists() && hash(file) != digest) require(file.delete())
                    if (!file.exists()) require(stage.renameTo(file))
                } finally { stage.delete() }
                writeMeta(origin, JSONObject().put("file", file.name).put("retryAfter", now() + ICON_TTL).put("candidates", candidatesDigest))
                trim()
            }
            sourceIconCacheRevision.update { it + 1 }
            return true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            runCatching { synchronized(iconCacheWriteLock) {
                writeMeta(origin, JSONObject().put("file", previous?.text("file").orEmpty())
                    .put("retryAfter", now() + ICON_RETRY).put("candidates", candidatesDigest))
                trim()
            } }
            return false
        } finally {
            iconCacheSlots.release()
            activeIconOrigins.remove(origin)
        }
    }

    private fun writeMeta(origin: String, value: JSONObject) {
        root.mkdirs()
        val target = meta(origin)
        val atomic = android.util.AtomicFile(target)
        val output = atomic.startWrite()
        try { output.write(value.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(output) }
        catch (failure: Exception) { atomic.failWrite(output); throw failure }
    }

    private fun trim() {
        val retained = root.listFiles().orEmpty().filter { it.name.matches(Regex("[a-f0-9]{64}[.]json")) }
            .sortedByDescending(File::lastModified)
        for (file in retained.drop(ICON_ORIGINS)) file.delete()
        val used = retained.take(ICON_ORIGINS).mapNotNull { file ->
            runCatching { JSONObject(file.readText()).text("file").takeIf(iconFileName::matches) }.getOrNull()
        }.toSet()
        root.listFiles().orEmpty().filter { iconFileName.matches(it.name) && it.name !in used }.forEach(File::delete)
    }
}

/** Fair, stable rotation prevents unchanged newest origins from starving older imported sites. */
internal fun sourceIconBackfillUrls(entries: List<LibraryEntry>, afterDigest: String? = null): List<String> {
    val candidates = entries.asSequence().filterNot { it.collectionOnly }
        .map { it.url }.filterNot { hasOrbitBrandArtwork(catalogSourceKey(it)) }
        .mapNotNull { url -> sourceIconOrigin(url)?.let { it to url } }.distinctBy { it.first }
        .sortedBy { it.first }.toList()
    if (candidates.isEmpty()) return emptyList()
    val previous = candidates.indexOfFirst { sourceIconOriginDigest(it.first) == afterDigest }
    val start = (previous + 1).coerceAtLeast(0) % candidates.size
    return (candidates.drop(start) + candidates.take(start)).take(12).map { it.second }
}

/** Once per real application startup, not per render. At most twelve origins and two requests at once. */
internal suspend fun backfillSourceIcons(context: Context, entries: List<LibraryEntry>) {
    val preferences = context.applicationContext.getSharedPreferences("source-icon-backfill", Context.MODE_PRIVATE)
    val urls = sourceIconBackfillUrls(entries, preferences.getString("last-origin", null))
    val cache = SourceIconCache(context)
    for (batch in urls.chunked(2)) {
        kotlinx.coroutines.coroutineScope {
            batch.map { url -> async(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                cache.cacheForImportedUrl(url)
            } }.forEach { it.await() }
        }
        batch.lastOrNull()?.let(::sourceIconOrigin)?.let { origin ->
            preferences.edit().putString("last-origin", sourceIconOriginDigest(origin)).apply()
        }
    }
}
