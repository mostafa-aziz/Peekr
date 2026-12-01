package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefType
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
 * Editing darkMode/fontScale in Peekr's Preferences screen restyles the running sample app
 * (through the SDK, no restart). Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LivePreferencesTest*'
 */
class LivePreferencesTest {
    private val pkg = "dev.peekr.sample"

    @Test
    fun darkModeAndFontScaleApplyLive() = runBlocking {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping live preferences test (set PEEKR_E2E=1)")
            return@runBlocking
        }
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        adb.shell(serial, "am force-stop $pkg")
        adb.shell(serial, "am start -n $pkg/.MainActivity")
        delay(3_000)
        val pid = adb.shell(serial, "pidof $pkg").trim()

        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("t", serial, PeekrProtocol.DEFAULT_PORT, local, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build(), scope)
        assertTrue(conn.connectAndAwaitHello(5_000))
        delay(1_000)
        conn.refreshPrefs()
        val dark = conn.prefs.value.firstOrNull { it.name == "settings" }?.entries?.firstOrNull { it.key == "darkMode" }?.value == "true"

        // Only log lines after each edit count (earlier launches logged other values).
        suspend fun editAndExpect(edit: PrefEdit, expected: String) {
            val from = conn.logs.value.size
            conn.editPref(edit)
            val end = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < end) {
                if (conn.logs.value.drop(from).any { expected in it.message }) return
                delay(200)
            }
            fail("The app didn't log '$expected' after editing ${edit.key}")
        }

        editAndExpect(PrefEdit("settings", "darkMode", PrefType.BOOLEAN, (!dark).toString()), "Appearance: dark=${!dark}")
        editAndExpect(PrefEdit("settings", "fontScale", PrefType.FLOAT, "1.3"), "fontScale=1.3")
        assertEquals(pid, adb.shell(serial, "pidof $pkg").trim(), "the app must not restart")
        println("darkMode -> ${!dark} and fontScale -> 1.3 applied live (pid $pid)")

        // Put the sample back the way it was.
        conn.editPref(PrefEdit("settings", "darkMode", PrefType.BOOLEAN, dark.toString()))
        conn.editPref(PrefEdit("settings", "fontScale", PrefType.FLOAT, "1.15"))
        conn.close()
        adb.removeForward(serial, local)
        scope.cancel()
    }
}
