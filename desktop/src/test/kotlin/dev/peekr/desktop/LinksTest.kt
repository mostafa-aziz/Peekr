package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AndroidAppLauncher
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.ApkManifest
import dev.peekr.protocol.ExtraType
import dev.peekr.protocol.LaunchExtra
import dev.peekr.protocol.PeekrProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Links & screens. The manifest and validation tests always run (the manifest one needs the sample's
 * APK, built by ./gradlew :sample:assembleDebug); the device test needs PEEKR_E2E=1 and the sample:
 * PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LinksTest*'
 */
class LinksTest {

    @Test
    fun readsScreensAndLinksFromTheApk() {
        val apk = File("../sample/build/outputs/apk/debug/sample-debug.apk")
        if (!apk.isFile) return println("Skipping: build the sample first")
        val manifest = ApkManifest.read(apk)
        assertEquals("dev.peekr.sample", manifest.packageName)
        assertEquals(listOf("peekrsample://details"), manifest.deepLinks)
        val byName = manifest.screens.associateBy { it.shortName }
        assertTrue(byName.getValue("MainActivity").launcher)
        assertTrue(byName.getValue("LinkActivity").exported)
        assertTrue(!byName.getValue("DetailsActivity").exported)
        assertEquals("MainActivity", manifest.screens.first().shortName, "the launcher screen comes first")
    }

    @Test
    fun checksExtraValues() {
        AndroidAppLauncher.validate(LaunchExtra("id", ExtraType.INT, " 42 "))
        AndroidAppLauncher.validate(LaunchExtra("on", ExtraType.BOOLEAN, "true"))
        val bad = assertFailsWith<IllegalArgumentException> { AndroidAppLauncher.validate(LaunchExtra("id", ExtraType.INT, "forty")) }
        assertEquals("\"id\" should be int, but is \"forty\"", bad.message)
        assertFailsWith<IllegalArgumentException> { AndroidAppLauncher.validate(LaunchExtra("", ExtraType.STRING, "x")) }
    }

    @Test
    fun opensLinksAndScreensOnADevice() = runBlocking<Unit> {
        if (System.getenv("PEEKR_E2E") != "1") return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val pkg = "dev.peekr.sample"
        fun log() = adb.run("-s", serial, "logcat", "-d", "-s", "PeekrSample:I")
        suspend fun waitForLog(text: String) {
            repeat(30) { if (text in log()) return; delay(300) }
            error("Didn't see \"$text\" in the log")
        }
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        Thread.sleep(1_500)

        // Without the SDK connection: links and exported screens only.
        val adbOnly = AndroidAppLauncher(adb, serial, pkg, connection = null)
        assertEquals(listOf("peekrsample://details"), adbOnly.declaredLinks())
        val screens = adbOnly.screens().associateBy { it.shortName }
        println("Screens: ${screens.values.map { "${it.shortName}${if (!it.exported) " (private)" else ""}" }}")

        adb.run("-s", serial, "logcat", "-c")
        adbOnly.openLink("peekrsample://details?id=5&tab=info", onlyThisApp = true)
        waitForLog("Details opened with extras: id = 5, tab = info")

        adbOnly.launch(screens.getValue("MainActivity"), null, null, emptyList())
        val refused = assertFailsWith<IllegalStateException> { adbOnly.launch(screens.getValue("DetailsActivity"), null, null, emptyList()) }
        assertTrue("Peekr SDK" in refused.message.orEmpty(), refused.message)
        val unknownLink = assertFailsWith<IllegalStateException> { adbOnly.openLink("nobody-handles-this://x", onlyThisApp = true) }
        println("Unknown link: ${unknownLink.message}")

        // With the SDK: the private Details screen, with typed extras.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val conn = AppConnection("e2e", serial, PeekrProtocol.DEFAULT_PORT, local, OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build(), scope)
        assertTrue(conn.connectAndAwaitHello(5_000), "No hello from the app")
        try {
            adb.shell(serial, "am start -W -n $pkg/.MainActivity") // in front, so Android allows the launch
            adb.run("-s", serial, "logcat", "-c")
            val withSdk = AndroidAppLauncher(adb, serial, pkg, conn)
            withSdk.launch(
                screens.getValue("DetailsActivity"), null, null,
                listOf(LaunchExtra("id", ExtraType.INT, "42"), LaunchExtra("tab", ExtraType.STRING, "reviews"), LaunchExtra("flag", ExtraType.BOOLEAN, "true")),
            )
            waitForLog("Details opened with extras: flag = true, id = 42, tab = reviews")
            println("Links & screens: link, exported screen, private screen via the SDK OK")
        } finally {
            conn.close()
            scope.cancel()
            adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        }
    }
}
