package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.PrefFileList
import dev.peekr.protocol.QueryRequest
import dev.peekr.protocol.QueryResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Talks to the sample app on a real device/emulator through adb, exactly like the desktop UI.
 * Run with: PEEKR_E2E=1 ./gradlew :desktop:test
 * (after using the sample app's buttons so there is data to inspect).
 */
class EndToEndTest {

    @Test
    fun allPluginsRespond() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping end-to-end test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val adb = assertNotNull(Adb.locate(), "adb not found")
        val serial = adb.devices().first()
        val localPort = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val conn = AppConnection("test", serial, PeekrProtocol.DEFAULT_PORT, localPort, client, scope)
        try {
            assertTrue(conn.connectAndAwaitHello(), "No hello from the app")
            val hello = conn.hello.value!!
            println("Connected: ${hello.appName} (${hello.packageName}) on ${hello.deviceModel}, API ${hello.sdkInt}")

            delay(1_000) // let replayed events flush

            val logs = conn.logs.value
            println("Logs: ${logs.size} entries, sample tags: ${logs.map { it.tag }.distinct().take(8)}")
            assertTrue(logs.isNotEmpty(), "Expected replayed logs")

            val calls = conn.network.value
            calls.forEach { println("Network: ${it.request.method} ${it.request.url} -> ${it.response?.code} (${it.response?.durationMs} ms)") }
            calls.firstOrNull()?.let { println("  request headers: ${it.request.headers}") }

            val dbs = conn.call<DatabaseList>(Plugins.DATABASE, Methods.DB_LIST).databases
            dbs.forEach { println("Database: ${it.name} tables=${it.tables}") }
            val notes = dbs.firstOrNull { it.name == "notes.db" }
            if (notes != null) {
                val result = conn.call<QueryResult>(
                    Plugins.DATABASE,
                    Methods.DB_QUERY,
                    PeekrProtocol.toPayload(QueryRequest("notes.db", "SELECT * FROM notes ORDER BY id DESC LIMIT 3")),
                )
                println("Query: columns=${result.columns} rows=${result.rows}")
            }

            val prefs = conn.call<PrefFileList>(Plugins.PREFERENCES, Methods.PREFS_LIST).files
            prefs.forEach { f -> println("Prefs ${f.name}: ${f.entries.joinToString { "${it.key}=${it.value} (${it.type})" }}") }

            val crashes = conn.call<CrashList>(Plugins.CRASHES, Methods.CRASHES_LIST).crashes
            crashes.forEach { println("Crash: ${it.kind} ${it.title}") }
        } finally {
            conn.close()
            adb.removeForward(serial, localPort)
            scope.cancel()
        }
    }
}
