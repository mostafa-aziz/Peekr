package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.UrlMatch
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
 * Creates a mock, makes the sample app call the mocked URL, checks the app got the mock,
 * restarts the app to check the mock persisted, then deletes it and checks the real API answers.
 * Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*MocksEndToEndTest*'
 * (sample app installed on a device/emulator; taps its "GET request" button).
 */
class MocksEndToEndTest {

    private val adb by lazy { assertNotNull(Adb.locate(), "adb not found") }
    private val serial by lazy { adb.devices().first() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    @Test
    fun mockIsServedPersistsAndCanBeRemoved() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping mocks end-to-end test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val rule = MockRule(
            id = "e2e-todo",
            name = "E2E todo",
            method = "GET",
            urlPattern = "/todos/1",
            match = UrlMatch.CONTAINS,
            statusCode = 418,
            body = """{"id":1,"title":"Served by Peekr","completed":true}""",
            delayMs = 300,
        )

        restartApp()
        var conn = connect()
        conn.saveMock(rule)
        println("Saved mock; rules on device: ${conn.mocks.value.map { it.name }}")

        val mocked = tapGetAndAwait(conn)
        println("Mocked call: ${mocked.response?.code} ${mocked.response?.body} in ${mocked.response?.durationMs} ms")
        assertEquals(418, mocked.response?.code)
        assertEquals(rule.id, mocked.response?.mockRuleId)
        assertTrue(mocked.response!!.body!!.contains("Served by Peekr"))
        assertTrue(mocked.response!!.durationMs >= 300, "delay not applied")
        conn.close()

        // Rules are stored on the device: a fresh process still has them.
        restartApp()
        conn = connect()
        conn.refreshMocks()
        println("After restart, rules on device: ${conn.mocks.value.map { it.name }}")
        assertEquals(listOf(rule.id), conn.mocks.value.map { it.id })

        conn.deleteMock(rule.id)
        assertTrue(conn.mocks.value.isEmpty())
        val real = tapGetAndAwait(conn)
        println("Real call after delete: ${real.response?.code} mockRuleId=${real.response?.mockRuleId}")
        assertEquals(200, real.response?.code)
        assertNull(real.response?.mockRuleId)
        conn.close()
        scope.cancel()
    }

    private fun restartApp() {
        adb.run("-s", serial, "shell", "am force-stop dev.peekr.sample")
        adb.run("-s", serial, "shell", "am start -W -n dev.peekr.sample/.MainActivity")
        Thread.sleep(2_000)
    }

    // "GET request" is the second button in the sample (bounds [48,288][1032,414] at 1080x2400).
    private fun tapGet() {
        adb.run("-s", serial, "shell", "input tap 540 351")
    }

    private suspend fun connect(): AppConnection {
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("e2e", serial, PeekrProtocol.DEFAULT_PORT, local, client, scope)
        assertTrue(conn.connectAndAwaitHello(5_000), "No hello from the app")
        return conn
    }

    /** Taps GET and waits for a *new* completed /todos/1 call (device and host clocks can differ). */
    private suspend fun tapGetAndAwait(conn: AppConnection) = run {
        fun done() = conn.network.value.filter { it.request.url.contains("/todos/1") && it.response != null }
        delay(1_000) // let replayed history arrive first
        val before = done().size
        tapGet()
        repeat(75) {
            done().takeIf { it.size > before }?.let { return@run it.last() }
            delay(200)
        }
        error("No new /todos/1 call seen")
    }
}
