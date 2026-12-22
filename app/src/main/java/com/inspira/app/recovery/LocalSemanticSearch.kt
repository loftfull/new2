package com.inspira.app.recovery

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

private const val Repository = "https://huggingface.co/Vuy/rubert-tiny2-onnx/resolve/b30bfc9ab0662a1996b61c89c97e04dd90904d9d/"
private data class NeuralAsset(val name: String, val bytes: Long, val sha: String)
private val files = listOf(
    NeuralAsset("model_optimized.onnx", 116392715, "39dcd6f039c9dfa269795259cec99ca85c75a2002ba72efe186b8068a8d7ad03"),
    NeuralAsset("vocab.txt", 1080667, "f056a69b097422652053bf87565c35543e5d81540ca4b7dddd28de4157a969e0"),
)
internal fun semanticFolder(context: android.content.Context) = context.noBackupFilesDir.resolve("rubert-tiny2-b30bfc9")
internal fun semanticInstalled(root: File) = files.all { root.resolve(it.name).length() == it.bytes }

private val basic = Regex("""[\p{L}\p{M}\p{N}]+|[\p{P}\p{S}]""")
internal fun wordPieces(text: String, vocabulary: Map<String, Int>): LongArray {
    val ids = mutableListOf(2L)
    for (token in basic.findAll(java.text.Normalizer.normalize(text.take(1200), java.text.Normalizer.Form.NFC))) {
        val word = token.value
        var start = 0
        val pieces = mutableListOf<Long>()
        while (word.length <= 100 && start < word.length) {
            var end = word.length
            var match: Int? = null
            while (end > start) {
                match = vocabulary[(if (start == 0) "" else "##") + word.substring(start, end)]
                if (match != null) break
                end--
            }
            if (match == null) break
            pieces.add(match.toLong())
            start = end
        }
        if (start != word.length) ids.add(1L) else ids.addAll(pieces.take(127 - ids.size))
        if (ids.size >= 127) break
    }
    ids.add(3L)
    return ids.toLongArray()
}

// Remove only introductory search commands. Keep case, numbers, negations and inner punctuation.
internal fun semanticQuestion(text: String): String {
    val plain = text.trim().trimEnd('?', '!', '.', ' ').replace(
        Regex("""^(?:как|найди|покажи|найти|помоги|пожалуйста|что такое)\s+""", RegexOption.IGNORE_CASE), "")
    return plain.takeIf { researchWords(it).size >= 2 } ?: text.trim()
}

internal object LocalSemanticSearch {
    private val installation = Mutex()
    private val cache = android.util.LruCache<String, FloatArray>(512)
    @Volatile private var failed = false
    private var verified: Pair<String, List<Long>>? = null
    fun unavailable() = failed

    @Synchronized fun verifiedFiles(root: File): Boolean {
        if (!semanticInstalled(root)) return false
        val identity = root.absolutePath to files.map { root.resolve(it.name).lastModified() }
        if (verified != identity) {
            if (!files.all { hash(root.resolve(it.name)) == it.sha }) return false
            verified = identity
        }
        return true
    }

    suspend fun install(root: File, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        installation.withLock {
            if (!failed && verifiedFiles(root)) return@withLock
            val temp = root.resolveSibling(root.name + ".part")
            temp.deleteRecursively()
            check(temp.mkdirs() && temp.usableSpace > files.sumOf { it.bytes } + 16_000_000L)
            val client = OkHttpClient.Builder().followSslRedirects(false).callTimeout(6, TimeUnit.MINUTES).build()
            var total = 0L
            try {
                for (spec in files) {
                    val file = temp.resolve(spec.name)
                    client.newCall(Request.Builder().url(Repository + spec.name).build()).execute().use { response ->
                        check(response.isSuccessful)
                        requireNotNull(response.body).byteStream().use { stream ->
                            file.outputStream().use { output ->
                                val buffer = ByteArray(65536)
                                var size = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = stream.read(buffer)
                                    if (n < 0) break
                                    size += n
                                    check(size <= spec.bytes)
                                    output.write(buffer, 0, n)
                                    total += n
                                    progress((total / 1000000).toInt())
                                }
                                check(size == spec.bytes)
                            }
                        }
                    }
                    check(hash(file) == spec.sha)
                }
                currentCoroutineContext().ensureActive()
                publish(temp, root)
            } finally { temp.deleteRecursively() }
        }
    }

    @Synchronized private fun publish(temp: File, root: File) {
        check(!root.exists() || root.deleteRecursively())
        check(temp.renameTo(root))
        failed = false
        verified = null
    }

    @Synchronized fun remove(root: File) {
        check(root.deleteRecursively())
        failed = false
        verified = null
        cache.evictAll()
    }

    @Synchronized fun scores(root: File, query: String, documents: List<String>, checkCancelled: () -> Unit): List<Float> {
        checkCancelled()
        failed = true
        require(verifiedFiles(root))
        val environment = OrtEnvironment.getEnvironment()
        val vocab by lazy {
            root.resolve(files.last().name).useLines { lines -> lines.withIndex().associate { it.value to it.index } }
        }
        var session: OrtSession? = null
        fun embed(value: String): FloatArray {
            checkCancelled()
            val key = aiCenterHash(value)
            cache.get(key)?.let { return it }
            val model = session ?: OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2)
                options.setInterOpNumThreads(1)
                environment.createSession(root.resolve(files.first().name).path, options)
            }.also { session = it }
            val tokens = wordPieces(value, vocab)
            fun tensor(data: LongArray) = OnnxTensor.createTensor(environment, LongBuffer.wrap(data), longArrayOf(1L, data.size.toLong()))
            val vector = FloatArray(312)
            tensor(tokens).use { input ->
                tensor(LongArray(tokens.size) { 1 }).use { mask ->
                    tensor(LongArray(tokens.size)).use { types ->
                        model.run(mapOf("input_ids" to input, "attention_mask" to mask, "token_type_ids" to types)).use { outputs ->
                            val out = outputs.get("last_hidden_state").get() as OnnxTensor
                            require(out.info.shape.last() == vector.size.toLong())
                            out.floatBuffer.get(vector)
                        }
                    }
                }
            }
            val norm = sqrt(vector.sumOf { it.toDouble() * it }).toFloat()
            require(norm.isFinite() && norm > 0f)
            for (i in vector.indices) vector[i] /= norm
            cache.put(key, vector)
            return vector
        }
        try {
            val question = embed(semanticQuestion(query))
            return documents.map { body ->
                val vector = embed(body)
                vector.indices.fold(0f) { sum, index -> sum + question[index] * vector[index] }
            }.also { failed = false }
        } catch (cancelled: CancellationException) {
            failed = false
            throw cancelled
        } finally { session?.close() }
    }
}
