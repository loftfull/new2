package com.inspira.app.recovery

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class LibraryProject(val id: String, val name: String)

private val projectWriteLock = Any()
private val restoringProjectIds = mutableSetOf<String>()
private val homeProject = LibraryProject("", "Дом")
private val projectIdPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

internal fun validLibraryProjectId(id: String): Boolean = id.isEmpty() || projectIdPattern.matches(id)

internal fun libraryDatabaseName(projectId: String): String {
    require(validLibraryProjectId(projectId))
    return if (projectId.isEmpty()) "recovery-library.db" else "recovery-library-$projectId.db"
}

internal class LibraryProjectSettings(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("library-projects", Context.MODE_PRIVATE)

    fun list(): List<LibraryProject> {
        val saved = runCatching { JSONArray(preferences.getString("projects", "[]")) }.getOrDefault(JSONArray())
        return buildList {
            add(homeProject.copy(name = preferences.getString("homeName", null) ?: homeProject.name))
            repeat(saved.length()) { index ->
                val item = saved.optJSONObject(index) ?: return@repeat
                val id = item.text("id")
                val name = item.text("name")
                if (id.isNotEmpty() && validLibraryProjectId(id) && name.isNotBlank()) add(LibraryProject(id, name))
            }
        }.distinctBy(LibraryProject::id)
    }

    fun active(): LibraryProject = list().firstOrNull { it.id == preferences.getString("active", "") } ?: homeProject

    fun activate(project: LibraryProject) {
        require(project in list())
        check(preferences.edit().putString("active", project.id).commit()) { "Не удалось переключить проект" }
    }

    fun planNew(name: String) = LibraryProject(UUID.randomUUID().toString(), validatedName(name, list()))

    /** No visible profile or queued work until the archive has committed successfully. */
    fun restoreNew(target: LibraryProject, input: java.io.InputStream): ArchiveImportReport {
        require(target.id.isNotEmpty() && validLibraryProjectId(target.id))
        val dbName = libraryDatabaseName(target.id)
        synchronized(projectWriteLock) {
            val profiles = list()
            require(profiles.none { it.id == target.id } && !app.getDatabasePath(dbName).exists())
            require(validatedName(target.name, profiles) == target.name)
            check(restoringProjectIds.add(target.id)) { "Этот профиль уже восстанавливается" }
        }
        return try {
            val report = LibraryStore(app, projectId = target.id).use { it.importPortableArchive(input) }
            synchronized(projectWriteLock) {
                val current = list()
                validatedName(target.name, current)
                save(current + target)
            }
            // Pending work is scheduled on activation, just like after an app restart.
            report
        } catch (failure: Exception) {
            synchronized(projectWriteLock) {
                // A failed preference commit may already have published the profile in memory.
                if (list().none { it.id == target.id }) {
                    app.deleteDatabase(dbName)
                    app.deleteSharedPreferences("catalog-${target.id}")
                }
            }
            throw failure
        } finally {
            synchronized(projectWriteLock) { restoringProjectIds.remove(target.id) }
        }
    }

    fun create(name: String): LibraryProject = synchronized(projectWriteLock) {
        val existing = list()
        val project = LibraryProject(UUID.randomUUID().toString(), validatedName(name, existing))
        save(existing + project)
        project
    }

    fun rename(id: String, name: String): LibraryProject = synchronized(projectWriteLock) {
        val existing = list()
        val project = requireNotNull(existing.find { it.id == id }) { "Профиль не найден" }
        val updated = project.copy(name = validatedName(name, existing.filterNot { it.id == id }))
        save(existing.map { if (it.id == id) updated else it })
        updated
    }

    private fun validatedName(name: String, otherProfiles: List<LibraryProject>): String {
        val clean = name.trim()
        require(clean.isNotEmpty() && clean.length <= 60) { "Введите название до 60 символов" }
        require(otherProfiles.none { it.name.equals(clean, ignoreCase = true) }) { "Профиль с таким названием уже есть" }
        return clean
    }

    private fun save(projects: List<LibraryProject>) {
        val saved = JSONArray(projects.drop(1).map {
            JSONObject().put("id", it.id).put("name", it.name)
        })
        check(preferences.edit().putString("homeName", projects.first().name)
            .putString("projects", saved.toString()).commit()) { "Не удалось сохранить профиль" }
    }
}

@Composable
internal fun LibraryProjectSheet(
    active: LibraryProject,
    projects: List<LibraryProject>,
    onClose: () -> Unit,
    onOpen: (LibraryProject) -> Unit,
    onCreate: (String) -> Unit,
    importing: Boolean = false,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    fun create(value: String) {
        runCatching { onCreate(value) }.onFailure { error = it.message }
    }
    RecoverySheet(onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecoverySheetHeader(if (importing) "Куда объединить архив" else "Проекты", "Закрыть", onClose)
            projects.forEach { project ->
                val selected = project == active
                val label = if (selected) "${project.name} · текущий" else project.name
                PostAction(if (selected) "check" else "folder", label) { onOpen(project) }
            }
            if (!importing) {
                listOf("Работа", "Проект").filter { example ->
                    projects.none { it.name.equals(example, ignoreCase = true) }
                }.forEach { example -> PostAction("add", "Создать «$example»") { create(example) } }
            }
            OutlinedTextField(name, { name = it.take(60); error = null }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Название нового проекта") }, singleLine = true,
                isError = error != null, supportingText = error?.let { detail -> { Text(detail) } })
            Button(onClick = { create(name) }, modifier = Modifier.fillMaxWidth(), enabled = name.isNotBlank()) {
                Text(if (importing) "Создать проект и импортировать" else "Создать проект")
            }
        }
    }
}
