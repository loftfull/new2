package com.inspira.app.recovery

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechModelArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun acceptsRootDirectoryWithTrailingSeparatorAndRejectsEntriesOutsideIt() {
        val model = "official-model"
        val staging = temporary.newFolder()
        val valid = zip("$model/", "$model/am/", "$model/am/final.mdl")
        val alias = temporary.newFolder().resolve("android-data")
        Files.createSymbolicLink(alias.toPath(), staging.toPath())
        val rootEntry = alias.resolve("$model/")
        assertFalse(rootEntry.canonicalFile.toPath().startsWith(rootEntry.toPath()))
        assertEquals("model bytes", unpackSpeechModel(valid, alias, model) {}.resolve("am/final.mdl").readText())
        for (name in listOf("../escaped", "$model/../escaped", "$model/../../../escaped", "$model\\escaped")) {
            assertThrows(IllegalArgumentException::class.java) {
                unpackSpeechModel(zip("$model/", name), temporary.newFolder(), model) {}
            }
        }
    }

    @Test fun verifiesAndInstallsBothOfficialArchivesThenRepairsTruncatedFile() = runBlocking {
        val path = System.getenv("KH_SPEECH_TEST_ARCHIVES")
        assumeTrue("Requires both pinned Vosk archives", path != null)
        val source = File(checkNotNull(path))
        for (language in LocalSpeechLanguage.entries) {
            val archive = source.resolve("${language.model}.zip")
            assertTrue(archive.toString(), archive.isFile)
            val destination = temporary.newFolder().resolve(language.model)
            val stages = mutableListOf<SpeechModelStage>()
            installSpeechModelArchive(archive, destination, language) { stages += it }
            assertEquals(listOf(SpeechModelStage.Checking, SpeechModelStage.Installing, SpeechModelStage.Ready), stages)
            assertTrue(speechModelReady(destination, language))
            val graph = destination.resolve("graph/HCLr.fst")
            RandomAccessFile(graph, "rw").use { it.setLength(0) }
            assertFalse(speechModelReady(destination, language))
            try {
                installSpeechModelArchive(archive, destination, language) {
                    if (it == SpeechModelStage.Installing) throw CancellationException()
                }
                fail("Expected cancellation")
            } catch (_: CancellationException) {
                assertTrue(destination.isDirectory)
                assertEquals(0L, graph.length())
                assertEquals(listOf(destination.name), destination.parentFile!!.list()?.toList())
            }
            installSpeechModelArchive(archive, destination, language)
            assertTrue(speechModelReady(destination, language))
            val root = destination.parentFile!!
            val staging = root.resolve(".speech-stage-${language.model}-interrupted").apply { mkdir() }
            val other = root.resolve(".speech-stage-unrelated").apply { mkdir() }
            Files.move(destination.toPath(), staging.resolve("previous").toPath())
            assertTrue(destination.mkdir())
            val download = root.resolve(".speech-download-interrupted.zip").apply { writeText("unfinished") }
            recoverSpeechModelInstallation(destination, language)
            assertTrue(speechModelReady(destination, language))
            assertFalse(staging.exists())
            assertFalse(download.exists())
            assertTrue(other.isDirectory)
            val corrupted = temporary.newFile()
            archive.copyTo(corrupted, overwrite = true)
            RandomAccessFile(corrupted, "rw").use { it.write(0) }
            try {
                installSpeechModelArchive(corrupted, destination, language)
                fail("Expected digest mismatch")
            } catch (_: IllegalArgumentException) {
                assertTrue(speechModelReady(destination, language))
            }
        }
    }

    private fun zip(vararg names: String): File = temporary.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                if (!name.endsWith('/')) zip.write("model bytes".toByteArray())
                zip.closeEntry()
            }
        }
    }
}
