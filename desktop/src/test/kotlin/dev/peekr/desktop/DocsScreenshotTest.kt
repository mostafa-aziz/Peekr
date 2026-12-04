package dev.peekr.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.CaptureSettings
import dev.peekr.desktop.connection.desktopFolder
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.flags.FlagOverrides
import dev.peekr.desktop.report.BugReports
import dev.peekr.desktop.ui.App
import dev.peekr.desktop.ui.PeekrTheme
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType
import dev.peekr.protocol.HttpHeader
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.NetworkConditions
import dev.peekr.protocol.UrlMatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Renders the README screenshots (docs/screenshots) from the real UI, against the Android sample
 * app on a device/emulator. Sets up some realistic data first and removes it afterwards.
 * Run with: PEEKR_DOCS_SCREENSHOTS=../docs/screenshots ./gradlew :desktop:test --tests '*DocsScreenshotTest*'
 */
@OptIn(ExperimentalComposeUiApi::class)
class DocsScreenshotTest {
    private val pkg = "dev.peekr.sample"
    private val scale = 1.5f // 1400x1080 window rendered at 2100x1620

    @Test
    fun renderReadmeScreenshots() {
        val outDir = System.getenv("PEEKR_DOCS_SCREENSHOTS")?.takeIf { it.isNotBlank() }?.let(::File) ?: run {
            println("Skipping docs screenshots (set PEEKR_DOCS_SCREENSHOTS=<dir>)")
            return
        }
        outDir.mkdirs()
        val adb = Adb.locate()!!
        val serial = adb.devices().first()
        fun tap(y: Int) { adb.shell(serial, "input tap 540 $y"); Thread.sleep(1_500) }

        // Realistic data: a crash from the previous run, fresh prefs, a few requests.
        adb.shell(serial, "am force-stop $pkg")
        adb.shell(serial, "am start -n $pkg/.MainActivity"); Thread.sleep(3_000)
        tap(1044) // Crash the app
        // After repeated crashes Android shows "app keeps stopping"; close it so later taps reach the app.
        fun closeDialogs() = adb.shell(serial, "am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
        Thread.sleep(1_500); closeDialogs()
        adb.shell(serial, "am start -n $pkg/.MainActivity"); Thread.sleep(3_000); closeDialogs()
        tap(731) // Insert Room row
        tap(731)
        tap(857) // Write preferences
        tap(227) // Write logs
        tap(353) // GET
        tap(479) // POST
        tap(605) // 404
        Thread.sleep(2_000)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = DeviceManager(scope).also { it.start() }
        // Everything the scene does (composition, layout, drawing, and the screens' own coroutines once
        // they come back from background work) runs on this one thread's event loop, as in the real app.
        // With the scene's default dispatcher, a coroutine resuming on an IO thread could lay out there
        // while this thread draws, which made clicks go missing now and then.
        try { runBlocking {
            ImageComposeScene(width = (1400 * scale).toInt(), height = (1080 * scale).toInt(), density = Density(scale), coroutineContext = coroutineContext) {
                PeekrTheme { App(manager) } // no updater: hides the "running from source" note
            }.use { scene ->
                var time = 0L
                suspend fun settle(ms: Long = 1_000) {
                    val end = System.currentTimeMillis() + ms
                    while (System.currentTimeMillis() < end) { scene.render(time); time += 16_000_000; delay(40) }
                }
                suspend fun click(x: Float, y: Float) {
                    val at = Offset(x * scale, y * scale)
                    scene.sendPointerEvent(PointerEventType.Move, at)
                    scene.sendPointerEvent(PointerEventType.Press, at)
                    scene.sendPointerEvent(PointerEventType.Release, at)
                    settle(900)
                }
                suspend fun shot(name: String) {
                    settle(600)
                    File(outDir, "$name.png").writeBytes(scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    println("Saved $name.png")
                }
                // Sidebar geometry (dp, 1080-tall window): app rows are 66 tall from y=93 and the menu sits
                // below them, so it moves down with every other running app or opened report, until the
                // app list fills the free space (~157 dp here, so 3 rows) and scrolls instead.
                fun appRows() = (manager.targets.value.size + manager.reports.value.size).coerceAtLeast(1)
                fun navY(index: Int) = 221f + minOf((appRows() - 1) * 66f, 157f) + index * 38.7f
                suspend fun sidebar(index: Int) = click(60f, navY(index))
                suspend fun device(index: Int) = click(60f, navY(12) + 80f + index * 38.7f) // below the "Device" label
                suspend fun appRow(index: Int) = click(120f, 126f + index * 66f)

                val deadline = System.currentTimeMillis() + 30_000
                while (manager.connections.value.isEmpty() && System.currentTimeMillis() < deadline) settle(500)
                // Clicks only register reliably once the first device scan is done (status no longer "Starting…").
                while (manager.status.value.startsWith("Starting") && System.currentTimeMillis() < deadline + 30_000) settle(500)
                settle(2_000)
                val conn = manager.connections.value.first()

                // A mock and a flag override, so those screens have something to show.
                val mock = MockRule(
                    id = "docs-mock", name = "Checkout outage", method = "POST", urlPattern = "/posts",
                    match = UrlMatch.CONTAINS, statusCode = 503, delayMs = 800,
                    headers = listOf(HttpHeader("Content-Type", "application/json")),
                    body = "{\n  \"error\": \"service_unavailable\",\n  \"retryAfter\": 30\n}",
                )
                runBlocking { conn.saveMock(mock) }
                runBlocking { conn.setConditions(NetworkConditions(enabled = true, delayMs = 2_000, urlFilter = "/posts")) }
                val flags = FlagOverrides(conn)
                runBlocking { flags.set(FlagDefinition("new_checkout", FlagType.BOOLEAN), "true") }
                try {
                    shot("logs")
                    sidebar(1); click(500f, 141f); click(955f, 82f); shot("network") // the POST, Request tab (pretty JSON body)
                    sidebar(2); settle(1_500); click(450f, 175f); shot("mocks")
                    sidebar(3); click(300f, 142f); shot("database")
                    sidebar(4); shot("preferences")
                    sidebar(5); settle(1_500); click(420f, 250f); settle(1_500); click(420f, 116f); settle(1_500); shot("files") // shared_prefs, then settings.xml
                    sidebar(6); shot("crashes")
                    // Something to draw while performance is sampled.
                    sidebar(7)
                    repeat(6) { adb.shell(serial, "input swipe 540 1600 540 900 200; input swipe 540 900 540 1600 200") }
                    settle(8_000); shot("performance")
                    sidebar(8); settle(6_000); click(848f, 190f); shot("layout-inspector") // the "GET request" button
                    sidebar(9); settle(3_000); shot("background-work")
                    sidebar(10); shot("feature-flags")
                    sidebar(11); settle(4_000); click(624f, 445f); settle(800); shot("links") // the private Details screen
                    sidebar(12); shot("app-controls")
                    device(0); shot("device-toggles")
                    // Capture: one screenshot into a temporary folder, so the preview shows.
                    val shotsBefore = CaptureSettings.screenshotFolder.value.takeIf { it != desktopFolder() }
                    val shotsDir = java.nio.file.Files.createTempDirectory("peekr-docs-shots").toFile()
                    CaptureSettings.setScreenshotFolder(shotsDir)
                    try {
                        device(1); click(330f, 122f); settle(3_000) // "Take screenshot"
                        CaptureSettings.setScreenshotFolder(shotsBefore); settle(300) // show the usual folder
                        shot("capture")
                    } finally {
                        CaptureSettings.setScreenshotFolder(shotsBefore)
                        shotsDir.deleteRecursively()
                    }
                    sidebar(0); click(205f, 67f); settle(2_000); shot("side-by-side") // "Side by side" next to "Apps"
                    click(205f, 67f) // back to a single view

                    // A bug report, opened as a reader would: it's listed last under Apps.
                    val (report, screenshot) = runBlocking {
                        BugReports.capture(conn, manager, "Tapped Post twice: the second request hangs and the app logs an error.", "docs")
                    }
                    val reportFile = File(System.getProperty("java.io.tmpdir"), BugReports.defaultFileName(pkg))
                    BugReports.write(reportFile, report, screenshot)
                    manager.openReport(reportFile)
                    settle(500)
                    appRow(appRows() - 1); sidebar(1) // the report (listed last), then Network
                    click(500f, 250f); shot("bug-report") // the POST
                    reportFile.delete()
                } finally {
                    runBlocking {
                        runCatching { conn.setConditions(NetworkConditions()) }
                        runCatching { conn.deleteMock(mock.id) }
                        runCatching { flags.clear("new_checkout") }
                    }
                }
            }
        } } finally {
            manager.shutdown()
        }
    }
}
