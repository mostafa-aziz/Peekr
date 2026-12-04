package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppActions
import dev.peekr.desktop.connection.AdbAppSession
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.DeviceControls
import dev.peekr.desktop.ui.screens.toCurl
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
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * App controls, capture, deep links and network replay against the sample app on a device/emulator.
 * Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AppControlsTest*'
 */
class AppControlsTest {
    private val pkg = "dev.peekr.sample"
    private val camera = "android.permission.CAMERA"

    @Test
    fun appControlsCaptureAndReplay() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping app controls test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val actions = AdbAppActions(adb, serial, pkg)
        fun pid() = adb.shell(serial, "pidof $pkg").trim()

        // Restart: a new process.
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        val before = pid()
        actions.restart()
        waitFor("new process") { pid().isNotEmpty() && pid() != before }
        println("Restart: pid $before -> ${pid()}")

        // Permissions: listed with state; grant and revoke.
        val perms = actions.permissions()
        println("Permissions: ${perms.joinToString { "${it.label}=${it.granted}" }}")
        assertTrue(perms.any { it.id == camera })
        actions.setPermission(camera, true)
        assertEquals(true, actions.permissions().first { it.id == camera }.granted)
        actions.setPermission(camera, false)
        assertEquals(false, actions.permissions().first { it.id == camera }.granted)

        // Screenshot, recording, deep link.
        val controls = DeviceControls(adb, serial)
        val shot = controls.screenshot()
        println("Screenshot: ${shot.absolutePath} (${shot.length()} bytes)")
        assertTrue(shot.length() > 1_000)
        shot.delete()
        controls.startRecording()
        delay(4_000)
        val video = controls.stopRecording()
        println("Recording: ${video.name} (${video.length()} bytes)")
        assertTrue(video.length() > 1_000)
        video.delete()
        controls.openUrl("https://example.com")
        println("Deep link: OK")

        // Replay through the SDK: the app sends the request again, Peekr captures it again.
        adb.shell(serial, "am start -n $pkg/.MainActivity")
        delay(3_000)
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("t", serial, PeekrProtocol.DEFAULT_PORT, local, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build(), scope)
        assertTrue(conn.connectAndAwaitHello(5_000))
        // Find the button by its text (its position depends on the app's font size), then tap its middle.
        val get = dev.peekr.desktop.connection.AndroidLayoutInspector(adb, serial).capture().nodes
            .first { it.text.equals("GET request", ignoreCase = true) }.bounds
        adb.shell(serial, "input tap ${(get.left + get.right) / 2} ${(get.top + get.bottom) / 2}")
        waitFor("captured call") { conn.network.value.any { it.request.url.endsWith("/todos/1") && it.response != null } }
        val original = conn.network.value.last { it.request.url.endsWith("/todos/1") }
        println("cURL:\n${toCurl(original.request)}")
        assertTrue(toCurl(original.request).startsWith("# Fill in the redacted"), "Authorization is redacted, so the cURL should say so")
        val count = conn.network.value.count { it.request.url.endsWith("/todos/1") }
        conn.replay(original.request.id)
        waitFor("replayed call") { conn.network.value.count { it.request.url.endsWith("/todos/1") && it.response != null } > count }
        println("Replay: ${conn.network.value.last().response?.code} for ${conn.network.value.last().request.url}")
        conn.close()
        adb.removeForward(serial, local)

        // Clear data: preferences and databases are gone.
        actions.clearData()
        val session = AdbAppSession(adb, serial, pkg, "test", scope)
        session.refreshPrefs()
        assertTrue(session.prefs.value.isEmpty(), "prefs should be gone: ${session.prefs.value}")
        assertTrue(session.listDatabases().databases.isEmpty(), "databases should be gone")
        println("Clear data: OK")
        session.close()
        adb.shell(serial, "am start -n $pkg/.MainActivity")
        scope.cancel()
    }

    private suspend fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            delay(300)
        }
        fail("Timed out waiting for $what")
    }
}
