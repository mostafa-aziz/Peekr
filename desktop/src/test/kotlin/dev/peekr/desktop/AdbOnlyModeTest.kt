package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppSession
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.protocol.CrashKind
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * adb-only mode against the sample app (debuggable). Inspects it the way Peekr does for apps
 * without the SDK, and checks discovery lists it as adb-only once its SDK connection is gone.
 * Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AdbOnlyModeTest*'
 */
class AdbOnlyModeTest {
    private val pkg = "dev.peekr.sample"

    @Test
    fun adbOnlyFeaturesAndDiscovery() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping adb-only test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val adb = assertNotNull(Adb.locate(), "adb not found")
        val serial = adb.devices().first()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        adb.shell(serial, "am start -n $pkg/.MainActivity")
        delay(3_000)
        // Make sure there's data to inspect, even if another test cleared the app's data:
        // tap "Insert Room row" and "Write preferences" (button centers at 1080x2400).
        adb.shell(serial, "input tap 540 729")
        delay(1_500)
        adb.shell(serial, "input tap 540 855")
        delay(1_500)

        // ---- features, exactly as used for an app without the SDK ----
        val session = AdbAppSession(adb, serial, pkg, "test device", scope).also { it.start() }
        try {
            waitFor("logs") { session.logs.value.isNotEmpty() }
            println("Logs: ${session.logs.value.size} lines, e.g. ${session.logs.value.last().tag}: ${session.logs.value.last().message.take(60)}")

            val dbs = session.listDatabases().databases
            println("Databases: ${dbs.map { "${it.name} ${it.tables}" }}")
            val notes = assertNotNull(dbs.firstOrNull { it.name == "notes.db" }, "notes.db not listed")
            assertTrue("notes" in notes.tables)
            val count = session.query("notes.db", "SELECT COUNT(*) AS n FROM notes")
            println("Query: ${count.columns} -> ${count.rows}")
            val readOnly = runCatching { session.query("notes.db", "DELETE FROM notes") }.exceptionOrNull()
            println("Write attempt rejected: ${readOnly?.message}")
            assertNotNull(readOnly, "writes must be rejected in adb-only mode")

            session.refreshPrefs()
            val settings = assertNotNull(session.prefs.value.firstOrNull { it.name == "settings" }, "settings prefs not found")
            println("Prefs before: ${settings.entries.joinToString { "${it.key}=${it.value}" }}")
            val newValue = (System.currentTimeMillis() % 1000).toString()
            session.editPref(PrefEdit("settings", "launchCount", PrefType.INT, newValue))
            val after = session.prefs.value.first { it.name == "settings" }.entries
            println("Prefs after edit: ${after.joinToString { "${it.key}=${it.value}" }}")
            assertEquals(newValue, after.first { it.key == "launchCount" }.value)
            assertEquals(settings.entries.size, after.size, "other keys must survive the edit")
            waitFor("app relaunched after the edit") { adb.shell(serial, "pidof $pkg").isNotBlank() }

            val crashes = session.listCrashes().crashes
            crashes.forEach { println("Crash: ${it.kind} ${it.title}") }
            assertTrue(crashes.any { it.kind == CrashKind.JAVA_CRASH && it.title.contains("Peekr sample crash") }, "sample crash not found")
        } finally {
            session.close()
        }

        // ---- discovery: shown as SDK while connected, as adb-only once the SDK connection is gone ----
        val manager = DeviceManager(CoroutineScope(SupervisorJob() + Dispatchers.Default)).also { it.start() }
        try {
            waitFor("SDK connection", 30_000) { manager.targets.value.any { it is AppConnection && it.packageName == pkg } }
            delay(5_000) // let a few scans run discovery
            val visible = manager.targets.value.filter { it.packageName == pkg }
            println("While SDK connected: ${visible.map { it::class.simpleName }}")
            assertEquals(listOf("AppConnection"), visible.map { it::class.simpleName }, "app should be listed once, as SDK")

            adb.shell(serial, "am force-stop $pkg")
            waitFor("adb-only entry after SDK disconnect", 30_000) { manager.targets.value.any { it is AdbAppSession && it.packageName == pkg } }
            println("After SDK disconnect: ${manager.targets.value.filter { it.packageName == pkg }.map { it::class.simpleName }}")
        } finally {
            manager.shutdown()
            adb.shell(serial, "am start -n $pkg/.MainActivity")
            scope.cancel()
        }
    }

    private suspend fun waitFor(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            delay(300)
        }
        fail("Timed out waiting for $what")
    }
}
