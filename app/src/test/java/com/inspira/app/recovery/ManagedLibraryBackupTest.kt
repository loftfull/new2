package com.inspira.app.recovery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagedLibraryBackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun documentProviderPublishesOnlyVerifiedVersionsAndKeepsThePreviousCopy() = runBlocking {
        val profile = UUID.randomUUID().toString()
        val authority = "knowledge.hub.backup.test"
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "backups")
        val provider = ArchiveDocuments(context.cacheDir.resolve(profile).apply { mkdirs() }, tree)
        provider.attachInfo(context, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        context.getSharedPreferences("managed-library-backup", Context.MODE_PRIVATE).edit()
            .putString("$profile-Google", tree.toString()).commit()
        val backup = ManagedLibraryBackup(context, profile)
        val store = LibraryStore.get(context, profile)
        val note = store.saveSharedContent("Моя заметка", JSONArray(), saveInNotes = true)

        backup.write(BackupDisk.Google, periodic = false)
        val version = backup.versions(tree).single()
        backup.verifyVersion(version)
        context.contentResolver.openInputStream(version.uri)!!.use { archive ->
            LibraryStore(context, projectId = UUID.randomUUID().toString()).use { restored ->
                restored.importPortableArchive(archive)
                assertEquals("Моя заметка", restored.find(note)?.readerBody)
            }
        }
        provider.corruptRead = true
        val error = runCatching { backup.write(BackupDisk.Google, periodic = false) }.exceptionOrNull()
        assertEquals("Прочитанная копия отличается от отправленной", error?.message)
        assertEquals(listOf(version), backup.versions(tree))
        assertEquals(listOf(version.name), provider.names())

        provider.corruptRead = false
        provider.refuseRename = true
        assertNotNull(runCatching { backup.write(BackupDisk.Google, periodic = false) }.exceptionOrNull())
        assertEquals(listOf(version.name), provider.names())
    }

    private class ArchiveDocuments(private val directory: File, private val tree: Uri) : ContentProvider() {
        var corruptRead = false
        var refuseRename = false
        private val damage = directory.parentFile!!.resolve("unreadable-backup").apply { writeText("interrupted") }

        fun names() = directory.list().orEmpty().sorted()
        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/zip"
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) =
            MatrixCursor(projection ?: emptyArray()).apply {
                if (uri.lastPathSegment == "children") names().forEach { name -> addRow(arrayOf(name, name)) }
                else uri.lastPathSegment?.takeIf { directory.resolve(it).isFile }?.let { addRow(arrayOf(it)) }
            }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            val document = extras?.getParcelable("uri", Uri::class.java)
            val newName = extras?.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME).orEmpty()
            fun reply(name: String) = Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(tree, name)) }
            return when (method) {
                "android:createDocument" -> {
                    check(directory.resolve(newName).createNewFile())
                    reply(newName)
                }
                "android:renameDocument" -> {
                    if (refuseRename) return Bundle()
                    check(directory.resolve(DocumentsContract.getDocumentId(document)).renameTo(directory.resolve(newName)))
                    reply(newName)
                }
                "android:deleteDocument" -> {
                    directory.resolve(DocumentsContract.getDocumentId(document)).delete()
                    Bundle()
                }
                else -> super.call(method, arg, extras)
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val name = DocumentsContract.getDocumentId(uri)
            val file = if (mode == "r" && corruptRead && name.endsWith(".partial")) damage else directory.resolve(name)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }
    }
}
