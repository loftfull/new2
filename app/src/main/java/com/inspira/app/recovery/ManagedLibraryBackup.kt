package com.inspira.app.recovery

import android.app.backup.BackupManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class BackupVersion(val uri: Uri, val name: String)
internal enum class BackupDisk(val label: String) { Google("Google Диск"), Yandex("Яндекс Диск") }

internal class ManagedLibraryBackup(context: Context, private val projectId: String) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("managed-library-backup", Context.MODE_PRIVATE)
    private val resolver = app.contentResolver
    private val key = projectId.ifEmpty { "home" }
    private fun prefix(disk: BackupDisk) = "$key-${disk.name}"
    private fun workName(disk: BackupDisk) = "library-backup-${prefix(disk)}"
    private val cloudName = Regex("Knowledge-Hub-([0-9]{13})-[a-f0-9]{8}\\.zip")

    fun destination(disk: BackupDisk): Uri? = prefs.getString(prefix(disk), null)?.let(Uri::parse)
    fun automatic(disk: BackupDisk): Boolean = prefs.getBoolean("${prefix(disk)}-auto", false)
    fun status(disk: BackupDisk): String? = prefs.getString("${prefix(disk)}-status", null)

    fun folderLabel(uri: Uri): String {
        val provider = uri.authority?.let { app.packageManager.resolveContentProvider(it, 0) }
        val label = provider?.applicationInfo?.loadLabel(app.packageManager)?.toString() ?: uri.authority.orEmpty()
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val name = displayName(document)
        return listOfNotNull(label.takeIf(String::isNotBlank), name).distinct().joinToString(" · ")
    }

    private fun displayName(document: Uri): String? =
        resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    fun connect(disk: BackupDisk, uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(uri))
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val previous = destination(disk)
        resolver.takePersistableUriPermission(uri, flags)
        check(prefs.edit().putString(prefix(disk), uri.toString()).remove("${prefix(disk)}-status").commit())
        if (previous != null && previous != uri) releaseUnused(previous)
        if (automatic(disk)) schedule(disk)
    }

    fun disconnect(disk: BackupDisk) {
        val previous = destination(disk)
        setAutomatic(disk, false)
        WorkManager.getInstance(app).cancelUniqueWork("${workName(disk)}-manual")
        check(prefs.edit().remove(prefix(disk)).remove("${prefix(disk)}-status").commit())
        previous?.let(::releaseUnused)
    }

    private fun releaseUnused(uri: Uri) {
        if (prefs.all.values.none { it == uri.toString() }) runCatching {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }

    fun setAutomatic(disk: BackupDisk, enabled: Boolean) {
        require(!enabled || destination(disk) != null)
        check(prefs.edit().putBoolean("${prefix(disk)}-auto", enabled).commit())
        if (enabled) schedule(disk)
        else WorkManager.getInstance(app).cancelUniqueWork(workName(disk))
    }

    private fun input(disk: BackupDisk) = workDataOf("profile" to projectId, "disk" to disk.name)

    private fun schedule(disk: BackupDisk) {
        val request = PeriodicWorkRequestBuilder<LibraryBackupWorker>(7, TimeUnit.DAYS)
            .setInputData(workDataOf("profile" to projectId, "disk" to disk.name, "periodic" to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(workName(disk), ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun backupNow(disk: BackupDisk) {
        require(destination(disk) != null)
        val queued = OneTimeWorkRequestBuilder<LibraryBackupWorker>().setInputData(input(disk)).build()
        WorkManager.getInstance(app).enqueueUniqueWork("${workName(disk)}-manual", ExistingWorkPolicy.KEEP, queued)
    }

    fun verifyVersion(version: BackupVersion) {
        checkNotNull(resolver.openInputStream(version.uri)) { "Копия недоступна" }.buffered().use { input ->
            val signature = ByteArray(4)
            var offset = 0
            while (offset < signature.size) {
                val count = input.read(signature, offset, signature.size - offset)
                check(count > 0) { "Файл копии пуст или недоступен" }
                offset += count
            }
            check(signature.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))) { "Файл копии повреждён" }
        }
    }

    fun latestVersion(tree: Uri): BackupVersion =
        versions(tree).firstOrNull() ?: error("В папке нет копий Knowledge Hub")

    fun versions(tree: Uri): List<BackupVersion> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val id = DocumentsContract.Document.COLUMN_DOCUMENT_ID
        val name = DocumentsContract.Document.COLUMN_DISPLAY_NAME
        val files = resolver.query(children, arrayOf(id, name), null, null, null)
            ?: error("Папка недоступна")
        return files.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val title = cursor.getString(1) ?: continue
                    if (cloudName.matches(title) || title.startsWith("Knowledge-Hub-") && title.endsWith(".zip", true)) {
                        add(BackupVersion(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)), title))
                    }
                }
            }.sortedByDescending { version ->
                cloudName.matchEntire(version.name)?.groupValues?.get(1)
                    ?: version.name.substringBeforeLast('.').substringAfterLast('-').takeIf { it.length == 13 }.orEmpty()
            }
        }
    }

    suspend fun write(disk: BackupDisk, periodic: Boolean) = writeLock.withLock {
        if (periodic && !automatic(disk)) return@withLock
        val work = currentCoroutineContext()
        val tree = checkNotNull(destination(disk)) { "Выберите папку заново" }
        val base = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val fileName = "Knowledge-Hub-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}.zip"
        val local = File.createTempFile("library-copy-", ".zip", app.cacheDir)
        var written: Uri? = null
        try {
            prefs.edit().putString("${prefix(disk)}-status", "Подготавливаем копию").apply()
            LibraryStore.get(app, projectId).prepareArchiveExport().writeTo { local.outputStream() }
            work.ensureActive()
            val target = checkNotNull(DocumentsContract.createDocument(resolver, base, "application/octet-stream", "$fileName.partial")) {
                "Диск не создал файл"
            }
            written = target
            checkNotNull(resolver.openOutputStream(target, "w")) { "Диск не открыл файл для записи" }.use { output ->
                local.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        work.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        output.write(buffer, 0, size)
                    }
                }
            }
            val verified = checkNotNull(resolver.openInputStream(target)) { "Диск не вернул записанную копию" }.use { remote ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(65536)
                val expectedBytes = local.length()
                var bytes = 0L
                while (bytes <= expectedBytes) {
                    work.ensureActive()
                    val size = remote.read(buffer)
                    if (size < 0) break
                    check(size > 0) { "Диск не вернул данные" }
                    bytes += size
                    digest.update(buffer, 0, size)
                }
                bytes == expectedBytes && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash(local)
            }
            check(verified) { "Прочитанная копия отличается от отправленной" }
            work.ensureActive()
            if (periodic && !automatic(disk)) throw CancellationException("Копирование отключено")
            check(destination(disk) == tree) { "Папка была изменена во время копирования" }
            val published = checkNotNull(DocumentsContract.renameDocument(resolver, target, fileName)) {
                "Диск не завершил создание версии"
            }
            written = published
            check(displayName(published) == fileName) { "Диск не подтвердил имя готовой копии" }
            prefs.edit().putString("${prefix(disk)}-status", "Копия проверена · $fileName").apply()
        } catch (failure: Exception) {
            written?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            if (failure !is CancellationException) prefs.edit().putString("${prefix(disk)}-status",
                "Копия не подтверждена · ${failure.localizedMessage.orEmpty().take(120)}").apply()
            throw failure
        } finally {
            local.delete()
        }
    }

    companion object { private val writeLock = Mutex() }
}

class LibraryBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val profile = inputData.getString("profile").orEmpty()
        if (inputData.getBoolean("device", false)) {
            if (!deviceBackupEnabled(applicationContext)) return@withContext Result.success()
            return@withContext try {
                saveDeviceLibrarySnapshot(applicationContext, LibraryStore.get(applicationContext, ""))
                setDeviceBackupStatus(applicationContext, "Копия подготовлена для Android Backup")
                Result.success()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                setDeviceBackupStatus(applicationContext, failure.localizedMessage ?: "Не удалось подготовить копию")
                Result.failure()
            }
        }
        val disk = BackupDisk.entries.firstOrNull { it.name == inputData.getString("disk") }
            ?: return@withContext Result.failure()
        if (!validLibraryProjectId(profile) || LibraryProjectSettings(applicationContext).list().none { it.id == profile }) {
            return@withContext Result.failure()
        }
        try {
            ManagedLibraryBackup(applicationContext, profile).write(disk, inputData.getBoolean("periodic", false))
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            Result.failure()
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

private val deviceSnapshotLock = Any()
private val deviceExportLock = Mutex()
private const val DeviceSnapshotDirectory = "device-recovery"
private const val DeviceSnapshotLimit = 24L * 1024 * 1024
private fun deviceSnapshot(context: Context) = AtomicFile(context.filesDir.resolve("$DeviceSnapshotDirectory/library.zip"))
private fun installationMarker(context: Context) = context.noBackupFilesDir.resolve("recovery-installation-seen")

internal fun deviceBackupAvailable(context: Context): Boolean = deviceSnapshot(context).baseFile.isFile
internal fun deviceBackupSupported(): Boolean = android.os.Build.VERSION.SDK_INT >= 28

internal suspend fun saveDeviceLibrarySnapshot(context: Context, store: LibraryStore) = deviceExportLock.withLock {
    if (!deviceBackupEnabled(context)) return@withLock
    val snapshot = deviceSnapshot(context)
    val staging = File.createTempFile("device-recovery-", ".zip", context.cacheDir)
    try {
        store.prepareArchiveExport().writeTo { LimitedDeviceSnapshot(staging.outputStream()) }
        currentCoroutineContext().ensureActive()
        synchronized(deviceSnapshotLock) {
            if (!deviceBackupEnabled(context)) return@withLock
            val output = snapshot.startWrite()
            try {
                staging.inputStream().use { it.copyTo(output) }
                snapshot.finishWrite(output)
            } catch (failure: Exception) {
                snapshot.failWrite(output)
                throw failure
            }
            installationMarker(context).createNewFile()
            BackupManager(context).dataChanged()
        }
    } finally { staging.delete() }
}

/** A system-restored snapshot can populate an empty new installation once. */
internal fun restoreDeviceLibrarySnapshot(context: Context): Boolean = synchronized(deviceSnapshotLock) {
    val marker = installationMarker(context)
    if (marker.exists()) return@synchronized false
    val snapshot = deviceSnapshot(context)
    if (!snapshot.baseFile.isFile) {
        marker.createNewFile()
        return@synchronized false
    }
    val home = LibraryStore.get(context, "")
    synchronized(home) restore@{
        if (!home.canRestoreStartupSnapshot()) {
            marker.createNewFile()
            return@restore false
        }
        snapshot.openRead().use { home.importPortableArchive(it) }
        marker.createNewFile()
        snapshot.delete()
        BackupManager(context).dataChanged()
        true
    }
}

private class LimitedDeviceSnapshot(out: OutputStream) : FilterOutputStream(out) {
    private var remaining = DeviceSnapshotLimit
    private fun reserve(count: Int) {
        remaining -= count
        require(remaining >= 0) { "Копия превышает 24 МБ. Используйте ZIP на диске." }
    }
    override fun write(value: Int) {
        reserve(1)
        out.write(value)
    }
    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        reserve(length)
        out.write(buffer, offset, length)
    }
}

private fun deviceBackupPreferences(context: Context) =
    context.getSharedPreferences("device-recovery", Context.MODE_PRIVATE)

internal fun deviceBackupEnabled(context: Context): Boolean = deviceBackupPreferences(context).getBoolean("enabled", false)
internal fun deviceBackupStatus(context: Context): String? = deviceBackupPreferences(context).getString("status", null)
private fun setDeviceBackupStatus(context: Context, status: String) =
    deviceBackupPreferences(context).edit().putString("status", status).apply()

internal fun configureDeviceBackup(context: Context, enabled: Boolean) = synchronized(deviceSnapshotLock) {
    val work = WorkManager.getInstance(context)
    if (enabled) {
        require(deviceBackupSupported())
        deviceBackupPreferences(context).edit().putBoolean("enabled", true).commit()
        work.enqueueUniquePeriodicWork("library-device-periodic", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<LibraryBackupWorker>(1, TimeUnit.DAYS)
                .setInputData(workDataOf("device" to true)).build())
        refreshDeviceBackup(context)
    } else {
        deviceBackupPreferences(context).edit().clear().commit()
        work.cancelUniqueWork("library-device-periodic")
        work.cancelUniqueWork("library-device-manual")
        deviceSnapshot(context).delete()
        BackupManager(context).dataChanged()
    }
}

internal fun refreshDeviceBackup(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork("library-device-manual", ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<LibraryBackupWorker>().setInputData(workDataOf("device" to true)).build())
}
