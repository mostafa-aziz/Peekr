package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AndroidAppFiles
import dev.peekr.desktop.connection.AppFiles
import dev.peekr.desktop.connection.SimulatorAppFiles
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The files browser. Parser and folder tests always run; the Android test needs PEEKR_E2E=1 and the
 * sample app on an emulator: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AppFilesTest*'
 */
class AppFilesTest {

    @Test
    fun parsesAndroidListings() {
        val out = """
            total 48
            drwxrws--x 3 u0_a227 u0_a227_cache 4096 2026-12-02 14:52 cache
            drwxrwx--x 2 u0_a227 u0_a227       4096 2026-12-02 14:52 databases
            -rw------- 1 u0_a227 u0_a227 24 2026-12-02 18:56 profileInstalled
            -rw-rw---- 1 u0_a227 u0_a227 1234567 2026-12-03 09:01 my notes (1).txt
            lrwxrwxrwx 1 u0_a227 u0_a227 21 2026-12-03 09:02 lib -> /data/app/lib/x86_64
        """.trimIndent()
        val files = AndroidAppFiles.parseLs(out, "files")
        assertEquals(listOf("cache", "databases", "lib", "my notes (1).txt", "profileInstalled"), files.map { it.name })
        assertTrue(files[0].isDirectory && !files[3].isDirectory)
        assertEquals("files/my notes (1).txt", files[3].path)
        assertEquals(1234567L, files[3].size)
        assertEquals("2026-12-03 09:01", files[3].modified)
        assertEquals("/data/app/lib/x86_64", files[2].linkTarget)
        assertEquals("'it'\\''s here'", AndroidAppFiles.quote("it's here"))
    }

    @Test
    fun browsesAndChangesASimulatorDataFolder() {
        val root = Files.createTempDirectory("peekr-container").toFile()
        File(root, "Documents").mkdirs()
        File(root, "Library/Preferences").mkdirs()
        File(root, "Documents/notes.json").writeText("""{"a":1}""")
        val files: AppFiles = SimulatorAppFiles { root }
        exercise(files, "Documents")
        // Nothing outside the data folder, whatever the path says.
        assertFailsWith<IllegalArgumentException> { files.list("../..") }
        assertFailsWith<IllegalArgumentException> { files.delete("") }
        root.deleteRecursively()
    }

    @Test
    fun browsesAndChangesAnAndroidAppsFiles() {
        if (System.getenv("PEEKR_E2E") != "1") return println("Skipping (set PEEKR_E2E=1)")
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val files = AndroidAppFiles(adb, serial, "dev.peekr.sample")
        val top = files.list("")
        println("Top: ${top.map { it.name + if (it.isDirectory) "/" else "" }}")
        assertTrue(top.any { it.name == "files" && it.isDirectory })
        exercise(files, "files")
        assertFailsWith<IllegalArgumentException> { files.delete("..") }
    }

    /** Upload, list, preview, download and delete a file in [dir]. */
    private fun exercise(files: AppFiles, dir: String) {
        val local = File(Files.createTempDirectory("peekr-up").toFile(), "peekr test 'quoted'.txt")
        local.writeText("Hello from Peekr\nline 2 ✓\n")
        files.upload(local, dir)
        val listed = files.list(dir).firstOrNull { it.name == local.name }
        assertNotNull(listed, "uploaded file listed")
        assertEquals(local.length(), listed.size)

        assertEquals("Hello", String(files.read(listed.path, 5)))
        val back = File(local.parentFile, "back.txt")
        files.download(listed.path, back)
        assertEquals(local.readText(), back.readText())

        files.delete(listed.path)
        assertTrue(files.list(dir).none { it.name == local.name }, "deleted")
        println("Files in $dir: upload, preview, download and delete OK")
        local.parentFile.deleteRecursively()
    }
}
