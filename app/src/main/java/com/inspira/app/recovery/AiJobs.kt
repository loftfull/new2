package com.inspira.app.recovery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class AiJobState(val label: String) {
    Queued("В очереди"), Running("Выполняется"), Partial("Частичный результат"), Done("Готово"),
    Failed("Ошибка"), Interrupted("Прервано"), Cancelled("Отменено");

    val active: Boolean get() = this == Queued || this == Running
    val retryable: Boolean get() = this == Partial || this == Failed || this == Interrupted || this == Cancelled
}

internal enum class AiJobKind(val label: String) {
    Cloud("Облачная модель"), PhotoOcr("Локальное распознавание"), CarouselOcr("Распознавание карусели"),
    VideoLocal("Локальный анализ видео"), Research("Локальный подбор источников"),
    Chat("Диалог"), NoteEdit("Правка заметки"), Import("AI при импорте");

    val hasStoredRetry: Boolean get() = this !in setOf(Chat, NoteEdit, Import)
}

internal data class AiJobInput(
    val task: AiCenterTask,
    val kind: AiJobKind,
    val references: List<JSONObject>,
    val parameter: String = "",
    val destination: String = "",
    val materialIds: List<String> = references.map { it.text("materialId") }.distinct(),
    val resumeData: String = "",
    val recoverLocally: Boolean = false,
)

internal data class AiJobOutcome(val result: AiCenterResult, val partial: Boolean = false)
internal data class AiJobExecution(val id: String, val completion: Deferred<AiJobOutcome>)

internal data class AiJobRecord(
    val id: String,
    val input: AiJobInput,
    val state: AiJobState,
    val updatedAt: Long,
    val diagnostic: String = "",
    val result: AiCenterResult? = null,
    val noteId: String? = null,
) {
    val canRetry: Boolean get() = state.retryable && input.kind.hasStoredRetry
    val referenceTitles: List<String> get() = input.references.map { it.text("title") }.filter(String::isNotBlank).distinct()
}

internal fun createAiJobsTable(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE IF NOT EXISTS ai_processing_jobs(
        id TEXT PRIMARY KEY NOT NULL, state TEXT NOT NULL, input TEXT NOT NULL, result TEXT,
        diagnostic TEXT, note_id TEXT, updated_at INTEGER NOT NULL)""")
    db.execSQL("CREATE INDEX IF NOT EXISTS ai_processing_jobs_latest ON ai_processing_jobs(updated_at DESC)")
    db.execSQL("""CREATE TABLE IF NOT EXISTS ai_video_checkpoints(
        job_id TEXT NOT NULL, window INTEGER NOT NULL, result TEXT NOT NULL, partial INTEGER NOT NULL,
        PRIMARY KEY(job_id, window))""")
    db.execSQL("""CREATE TRIGGER IF NOT EXISTS ai_video_checkpoint_cleanup AFTER DELETE ON ai_processing_jobs
        BEGIN DELETE FROM ai_video_checkpoints WHERE job_id = OLD.id; END""")
}

private const val JobTable = "ai_processing_jobs"
private const val JobHistoryLimit = 240
private val ActiveJobStates = arrayOf(AiJobState.Queued.name, AiJobState.Running.name)
private val LiveAiJobs = ConcurrentHashMap.newKeySet<String>()

internal class AiJobStore(private val library: LibraryStore, private val executionDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate) {
    private val mutableJobs = MutableStateFlow<List<AiJobRecord>>(emptyList())
    val records = mutableJobs.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + executionDispatcher)
    private val queue = Mutex()
    private val executing = ConcurrentHashMap<String, Deferred<AiJobOutcome>>()
    private var loaded = false

    suspend fun refresh() = withContext(Dispatchers.IO) {
        synchronized(library) { loadOrRecover(); publish() }
    }

    suspend fun restoreLocalJobs(app: Context) {
        refresh()
        records.value.filter { it.state == AiJobState.Interrupted && it.input.recoverLocally && it.input.kind.hasStoredRetry && it.input.kind != AiJobKind.Cloud }
            .asReversed().forEach { record ->
                withContext(NonCancellable + executionDispatcher) {
                    val restored = withContext(Dispatchers.IO) {
                        synchronized(library) {
                            if (!LiveAiJobs.add(record.id)) return@synchronized false
                            var changed = false
                            try {
                                changed = library.writableDatabase.update(JobTable, ContentValues().apply {
                                    put("state", AiJobState.Queued.name)
                                    putNull("diagnostic")
                                }, "id=? AND state=?", arrayOf(record.id, AiJobState.Interrupted.name)) == 1
                                changed
                            } finally { if (!changed) LiveAiJobs.remove(record.id) }
                        }
                    }
                    if (restored) launchJob(record.id) { runLocalRetry(app, library, record, record.input.materialIds.toSet()) }
                }
            }
    }

    private fun loadOrRecover() {
        if (loaded) return
        val db = library.writableDatabase
        val interrupted = db.rawQuery("SELECT id FROM $JobTable WHERE state IN (?,?)", ActiveJobStates).use { rows ->
            buildList { while (rows.moveToNext()) rows.getString(0).takeUnless(LiveAiJobs::contains)?.let(::add) }
        }
        interrupted.forEach { id ->
            db.update(JobTable, ContentValues().apply {
                put("state", AiJobState.Interrupted.name)
                put("diagnostic", "Приложение закрылось во время задачи. Подтвердите повторный запуск.")
                put("updated_at", System.currentTimeMillis())
            }, "id=? AND state IN (?,?)", arrayOf(id, *ActiveJobStates))
        }
        loaded = true
    }

    suspend fun start(input: AiJobInput, work: suspend () -> AiJobOutcome): AiJobExecution =
        startWithId(input) { work() }

    suspend fun execute(input: AiJobInput, work: suspend () -> AiJobOutcome): AiJobOutcome {
        val execution = start(input, work)
        try {
            return execution.completion.await()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { cancel(execution.id) }
            throw cancelled
        }
    }

    suspend fun startWithId(input: AiJobInput, work: suspend (String) -> AiJobOutcome): AiJobExecution {
        val id = UUID.randomUUID().toString()
        // Attach the runnable even if its screen disappears immediately after enqueueing.
        return withContext(NonCancellable + executionDispatcher) {
            LiveAiJobs.add(id)
            try { withContext(Dispatchers.IO) {
                synchronized(library) {
                    loadOrRecover()
                    library.writableDatabase.insertOrThrow(JobTable, null, ContentValues().apply {
                        put("id", id)
                        put("state", AiJobState.Queued.name)
                        put("input", input.encode().toString())
                        put("updated_at", System.currentTimeMillis())
                    })
                    publish()
                }
            } } catch (failure: Exception) {
                LiveAiJobs.remove(id)
                throw failure
            }
            launchJob(id) { work(id) }
        }
    }

    private fun launchJob(id: String, work: suspend () -> AiJobOutcome): AiJobExecution {
        val completion = scope.async(start = CoroutineStart.LAZY) {
            try {
                queue.withLock {
                    if (!transition(id, AiJobState.Running)) throw CancellationException("Задача отменена")
                    val output = work()
                    val terminal = if (output.partial) AiJobState.Partial else AiJobState.Done
                    if (!transition(id, terminal, result = output.result)) throw CancellationException("Задача отменена")
                    output
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { transition(id, AiJobState.Cancelled) }
                throw cancelled
            } catch (failure: Exception) {
                withContext(NonCancellable) { transition(id, AiJobState.Failed, diagnostic = aiJobDiagnostic(failure)) }
                throw failure
            } finally { executing.remove(id); LiveAiJobs.remove(id) }
        }

        executing[id] = completion
        completion.start()
        return AiJobExecution(id, completion)
    }

    suspend fun cancel(id: String) {
        if (transition(id, AiJobState.Cancelled)) executing[id]?.cancel()
    }

    suspend fun videoCheckpoint(id: String, window: Long): AiJobOutcome? = withContext(Dispatchers.IO) {
        synchronized(library) {
            library.readableDatabase.rawQuery(
                "SELECT result,partial FROM ai_video_checkpoints WHERE job_id=? AND window=?", arrayOf(id, window.toString()),
            ).use { rows ->
                if (!rows.moveToFirst()) null
                else AiJobOutcome(decodeAiJobResult(JSONObject(rows.getString(0)), AiCenterTask.Video), rows.getInt(1) != 0)
            }
        }
    }

    suspend fun saveVideoCheckpoint(id: String, window: Long, outcome: AiJobOutcome) = withContext(Dispatchers.IO) {
        synchronized(library) {
            val db = library.writableDatabase
            val running = db.rawQuery("SELECT 1 FROM $JobTable WHERE id=? AND state=?",
                arrayOf(id, AiJobState.Running.name)).use { it.moveToFirst() }
            if (!running) throw CancellationException("Задача отменена")
            db.execSQL("INSERT OR REPLACE INTO ai_video_checkpoints(job_id,window,result,partial) VALUES(?,?,?,?)",
                arrayOf<Any>(id, window, outcome.result.encodeAiJobResult().toString(), if (outcome.partial) 1 else 0))
        }
    }

    suspend fun attachNote(id: String, noteId: String) = withContext(Dispatchers.IO) {
        synchronized(library) {
            loadOrRecover()
            library.writableDatabase.update(JobTable, ContentValues().apply { put("note_id", noteId) },
                "id=? AND state IN (?,?)", arrayOf(id, AiJobState.Partial.name, AiJobState.Done.name))
            publish()
        }
    }

    private suspend fun transition(id: String, state: AiJobState, result: AiCenterResult? = null,
        diagnostic: String = ""): Boolean = withContext(Dispatchers.IO) {
        synchronized(library) {
            loadOrRecover()
            val states = when (state) {
                AiJobState.Running -> arrayOf(AiJobState.Queued.name)
                AiJobState.Cancelled -> ActiveJobStates
                else -> arrayOf(AiJobState.Running.name)
            }
            val marks = states.joinToString(",") { "?" }
            val rows = library.writableDatabase.update(JobTable, ContentValues().apply {
                put("state", state.name)
                if (result != null) put("result", result.encodeAiJobResult().toString())
                if (diagnostic.isNotBlank()) put("diagnostic", diagnostic)
                put("updated_at", System.currentTimeMillis())
            }, "id=? AND state IN ($marks)", arrayOf(id, *states))
            if (rows != 0) publish()
            rows == 1
        }
    }

    private fun publish() {
        val db = library.writableDatabase
        db.execSQL("DELETE FROM $JobTable WHERE state NOT IN (?,?) AND id IN " +
            "(SELECT id FROM $JobTable WHERE state NOT IN (?,?) ORDER BY updated_at DESC,rowid DESC LIMIT -1 OFFSET $JobHistoryLimit)",
            arrayOf(*ActiveJobStates, *ActiveJobStates))
        mutableJobs.value = db.rawQuery("SELECT id,state,input,result,diagnostic,note_id,updated_at FROM $JobTable " +
            "ORDER BY updated_at DESC,rowid DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val task = runCatching {
                        val state = AiJobState.valueOf(rows.getString(1))
                        val input = decodeAiJobInput(JSONObject(rows.getString(2)))
                        val result = rows.getString(3)?.let { decodeAiJobResult(JSONObject(it), input.task) }
                        AiJobRecord(rows.getString(0), input, state, rows.getLong(6), rows.getString(4).orEmpty(), result, rows.getString(5))
                    }.getOrNull()
                    if (task != null) add(task)
                }
            }
        }
    }
}

private fun AiJobInput.encode(): JSONObject = JSONObject().put("task", task.name).put("kind", kind.name)
    .put("references", JSONArray(references.take(AiCarouselReferenceLimit)))
    .put("parameter", recoveryAiPrefix(parameter, 400)).put("destination", recoveryAiPrefix(destination, 160))
    .put("materialIds", JSONArray(materialIds.take(4_000))).put("resume", recoveryAiPrefix(resumeData, 2_000))
    .put("recoverLocally", recoverLocally && materialIds.size <= 4_000)

private fun decodeAiJobInput(json: JSONObject): AiJobInput = AiJobInput(
    AiCenterTask.valueOf(json.getString("task")), AiJobKind.valueOf(json.getString("kind")),
    json.optJSONArray("references")?.objects().orEmpty(), json.text("parameter"), json.text("destination"),
    json.optJSONArray("materialIds")?.strings().orEmpty(), json.text("resume"), json.optBoolean("recoverLocally"),
)

private fun AiCenterResult.encodeAiJobResult(): JSONObject = JSONObject()
    .put("text", recoveryAiPrefix(text, AiCenterAnswerLimit)).put("engine", recoveryAiPrefix(engine, 500))
    .put("references", JSONArray(sources.take(AiCarouselReferenceLimit).map(AiCenterSource::reference)))

private fun decodeAiJobResult(json: JSONObject, task: AiCenterTask): AiCenterResult = AiCenterResult(
    task, json.text("text"), json.optJSONArray("references")?.objects().orEmpty().map(::aiSourceFromReference), json.text("engine"),
)

private fun aiJobDiagnostic(failure: Exception): String = when (failure) {
    is RecoveryAiServiceException -> "Провайдер не вернул результат. Проверьте подключение и доступность модели."
    is IllegalArgumentException, is IllegalStateException -> "Исходные данные или настройки изменились либо не подходят для задачи."
    else -> "Ошибка обработки. Можно открыть материал или повторить действие."
}
