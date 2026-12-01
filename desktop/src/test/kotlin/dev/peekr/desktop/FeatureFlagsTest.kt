package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppSession
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.flags.FlagImport
import dev.peekr.desktop.flags.FlagOverrides
import dev.peekr.desktop.flags.mergeFlags
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.PeekrProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Feature-flag overrides change what the sample app reads: live through the SDK, and through the
 * adb-only path (the app restarts). Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*FeatureFlagsTest*'
 */
class FeatureFlagsTest {
    private val pkg = "dev.peekr.sample"
    private val newCheckout = FlagDefinition("new_checkout", FlagType.BOOLEAN, "false")
    private val welcomeTitle = FlagDefinition("welcome_title", FlagType.STRING, "Welcome")

    @Test
    fun overridesReachTheApp() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping feature flags test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        adb.shell(serial, "am force-stop $pkg")
        adb.shell(serial, "am start -n $pkg/.MainActivity")
        delay(3_000)

        // The example files import cleanly.
        val imported = FlagImport.parse(File("../examples/flags.json").readText())
        val firebase = FlagImport.parse(File("../examples/firebase-remote-config-template.json").readText())
        println("Imported ${imported.size} flags from examples/flags.json, ${firebase.size} from the Firebase template")

        // ---- With the SDK: discovered automatically, overrides apply live (no restart) ----
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("t", serial, PeekrProtocol.DEFAULT_PORT, local, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build(), scope)
        assertTrue(conn.connectAndAwaitHello(5_000))
        val flags = FlagOverrides(conn)
        val discovered = flags.discovered()
        println("Discovered: ${discovered.map { "${it.key}:${it.type}=${it.defaultValue}" }}")
        assertTrue(discovered.map { it.key }.containsAll(listOf("new_checkout", "welcome_title", "max_items")))
        val rows = mergeFlags(imported, discovered, flags.current())
        assertEquals("Redesigned checkout flow", rows.first { it.definition.key == "new_checkout" }.definition.description)

        val pidBefore = adb.shell(serial, "pidof $pkg").trim()
        flags.set(newCheckout, "true")
        assertEquals("true", flags.current()["new_checkout"])
        tapReadFlags(adb, serial)
        waitForLog(conn.logs, "new_checkout=true")
        assertEquals(pidBefore, adb.shell(serial, "pidof $pkg").trim(), "with the SDK the app must not restart")
        println("SDK: override applied live, same process")
        flags.clear("new_checkout")
        tapReadFlags(adb, serial)
        waitForLog(conn.logs, "new_checkout=false")
        conn.close()
        adb.removeForward(serial, local)

        // ---- Without the SDK (adb-only): written to the app's prefs, app restarts and reads it ----
        val session = AdbAppSession(adb, serial, pkg, "test", scope).also { it.start() }
        val adbFlags = FlagOverrides(session)
        adbFlags.set(welcomeTitle, "From Peekr")
        waitForLog(session.logs, "welcome_title=From Peekr", timeoutMs = 30_000)
        println("adb-only: override picked up after the restart")
        adbFlags.clear("welcome_title")
        assertTrue("welcome_title" !in adbFlags.current())
        session.close()
        scope.cancel()
    }

    // "Read feature flags" is the 8th button (centers 126px apart from y=225 at 1080x2400).
    private fun tapReadFlags(adb: Adb, serial: String) {
        adb.shell(serial, "input tap 540 1107")
    }

    private suspend fun waitForLog(logs: StateFlow<List<LogEntry>>, text: String, timeoutMs: Long = 15_000) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (logs.value.any { text in it.message }) return
            delay(300)
        }
        fail("Timed out waiting for a log line containing '$text'. Last: ${logs.value.takeLast(3).map { it.message }}")
    }
}
