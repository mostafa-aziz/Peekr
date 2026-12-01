package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppActions
import dev.peekr.desktop.connection.AdbPerformance
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.DeviceControls
import dev.peekr.desktop.ui.screens.niceCeiling
import dev.peekr.desktop.ui.screens.parseLatLon
import dev.peekr.protocol.NetworkConditions
import dev.peekr.desktop.connection.NetworkCall
import dev.peekr.protocol.PeekrProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Network conditions, performance sampling, per-app language and emulator GPS.
 * The parser tests always run; the device tests need PEEKR_E2E=1 and the sample app on an emulator:
 * PEEKR_E2E=1 ./gradlew :desktop:test --tests '*ConditionsPerformanceTest*'
 */
class ConditionsPerformanceTest {

    // ---- parsers (no device) ----

    @Test
    fun parsesProcStatMeminfoAndGfxinfo() {
        val stat = "27600 (ev.peekr sample) S 582 582 0 0 -1 4194624 23736 0 3930 0 100 1069 0 0 10 -10 41 0"
        assertEquals(1169L, AdbPerformance.parseCpuTicks(stat))
        assertEquals(49313L, AdbPerformance.parsePssKb("           TOTAL PSS:    49313            TOTAL RSS:   113372"))
        assertEquals(51234L, AdbPerformance.parsePssKb("  Native Heap  100 \n        TOTAL    51234    40000"))
        assertEquals(309 to 130, AdbPerformance.parseFrames("Total frames rendered: 309\nJanky frames: 130 (42.07%)\nJanky frames (legacy): 292 (94.50%)"))
        assertEquals(null to null, AdbPerformance.parseFrames(""))
    }

    @Test
    fun conditionsMatchUrlsAndCoordinatesParse() {
        val c = NetworkConditions(enabled = true, delayMs = 100, urlFilter = " api.example ")
        assertTrue(c.appliesTo("https://API.example.com/x"))
        assertTrue(!c.appliesTo("https://cdn.other.com/x"))
        assertTrue(!c.copy(enabled = false).appliesTo("https://api.example.com"))
        assertTrue(NetworkConditions(enabled = true).isNoop)
        assertEquals(59.91 to 10.75, parseLatLon("59.91, 10.75"))
        assertEquals(-33.9 to 151.2, parseLatLon("-33.9 151.2"))
        assertNull(parseLatLon("91, 10"))
        assertNull(parseLatLon("hello"))
        assertEquals(50.0, niceCeiling(41.0))
        assertEquals(200.0, niceCeiling(101.0))
        assertEquals(1.0, niceCeiling(0.0))
    }

    // ---- device ----

    private val e2e = System.getenv("PEEKR_E2E") == "1"
    private val adb by lazy { assertNotNull(Adb.locate(), "adb not found") }
    private val serial by lazy { adb.devices().first() }
    private val pkg = "dev.peekr.sample"

    @Test
    fun networkConditionsSlowFailAndCutOffRequests() = runBlocking {
        if (!e2e) return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        adb.shell(serial, "am force-stop $pkg")
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        Thread.sleep(2_000)
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("e2e", serial, PeekrProtocol.DEFAULT_PORT, local, client, scope)
        assertTrue(conn.connectAndAwaitHello(5_000), "No hello from the app")
        try {
            conn.refreshMocks()
            assertNotNull(conn.conditions.value, "SDK didn't report network conditions (old SDK installed?)")

            conn.setConditions(NetworkConditions(enabled = true, offline = true))
            val offline = tapGetAndAwait(conn)
            println("Offline: ${offline.response?.error}")
            assertTrue(offline.response?.error.orEmpty().contains("simulated offline"))

            conn.setConditions(NetworkConditions(enabled = true, failurePercent = 100))
            val failed = tapGetAndAwait(conn)
            println("Flaky: ${failed.response?.error}")
            assertTrue(failed.response?.error.orEmpty().contains("simulated failure"))

            conn.setConditions(NetworkConditions(enabled = true, delayMs = 1_500, urlFilter = "/todos/"))
            val slow = tapGetAndAwait(conn)
            println("Slow: ${slow.response?.code} in ${slow.response?.durationMs} ms")
            assertEquals(200, slow.response?.code)
            assertTrue(slow.response!!.durationMs >= 1_500, "delay not applied")

            // A filter that doesn't match leaves requests alone.
            conn.setConditions(NetworkConditions(enabled = true, offline = true, urlFilter = "does-not-match"))
            assertEquals(200, tapGetAndAwait(conn).response?.code)
        } finally {
            conn.setConditions(NetworkConditions())
            conn.close()
            scope.cancel()
        }
        assertEquals(NetworkConditions(), conn.conditions.value)
    }

    @Test
    fun samplesCpuMemoryAndFrames() {
        if (!e2e) return println("Skipping (set PEEKR_E2E=1)")
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        val perf = AdbPerformance(adb, serial, pkg)
        val first = assertNotNull(perf.sample(), "app not running")
        assertTrue(first.memoryMb!! > 5, "memory: ${first.memoryMb}")
        // Scroll/tap so frames get drawn between samples.
        adb.shell(serial, "input swipe 540 1600 540 900 300; input swipe 540 900 540 1600 300")
        Thread.sleep(1_000)
        val second = assertNotNull(perf.sample())
        println("Sample: $second")
        assertNotNull(second.cpuPercent)
        assertNotNull(second.frames)
        adb.shell(serial, "am force-stop $pkg")
        assertNull(perf.sample(), "a stopped app should give no sample")
        // Leave the sample running for the tests that follow.
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        Thread.sleep(2_000)
    }

    @Test
    fun perAppLanguageAndEmulatorLocation() {
        if (!e2e) return println("Skipping (set PEEKR_E2E=1)")
        val actions = AdbAppActions(adb, serial, pkg)
        try {
            actions.setAppLanguage("fr")
            assertEquals("fr", actions.appLanguage())
            actions.setAppLanguage("ar-XB")
            assertEquals("ar-XB", actions.appLanguage())
        } finally {
            actions.setAppLanguage(null)
        }
        assertNull(actions.appLanguage())

        val device = DeviceControls(adb, serial)
        if (device.isEmulator) {
            // setLocation throws unless the emulator console answers OK. Android only records the
            // fix while some app is listening, so dumpsys can't confirm it here.
            device.setLocation(52.3676, 4.9041)
        }
    }

    private fun tapGet() = adb.shell(serial, "input tap 540 351")

    /** Taps "GET request" and waits for a new /todos/1 call that finished (or failed). */
    private suspend fun tapGetAndAwait(conn: AppConnection): NetworkCall {
        fun done() = conn.network.value.filter { it.request.url.contains("/todos/1") && it.response != null }
        delay(800)
        val before = done().size
        tapGet()
        repeat(75) {
            done().takeIf { it.size > before }?.let { return it.last() }
            delay(200)
        }
        error("No new /todos/1 call seen")
    }
}
