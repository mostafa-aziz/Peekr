package dev.peekr.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppSession
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.ui.App
import dev.peekr.desktop.ui.PeekrTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Renders the real desktop UI offscreen against a connected device and saves PNGs,
 * clicking through each screen. Handy for reviewing UI changes without a display.
 *
 * Run with: PEEKR_SCREENSHOTS=<output dir> ./gradlew :desktop:test --tests '*ScreenshotTest*'
 * (needs a device/emulator running the sample app).
 */
@OptIn(ExperimentalComposeUiApi::class)
class ScreenshotTest {

    @Test
    fun captureScreens() {
        val outDir = System.getenv("PEEKR_SCREENSHOTS")?.takeIf { it.isNotBlank() }?.let(::File) ?: run {
            println("Skipping screenshots (set PEEKR_SCREENSHOTS=<dir>)")
            return
        }
        outDir.mkdirs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = DeviceManager(scope).also { it.start() }
        val updater = Updater(scope)
        try {
            ImageComposeScene(width = 1400, height = 900, density = Density(1f)) {
                PeekrTheme { App(manager, updater) }
            }.use { scene ->
                var time = 0L
                fun settle(ms: Long = 1_500) {
                    val end = System.currentTimeMillis() + ms
                    while (System.currentTimeMillis() < end) {
                        scene.render(time)
                        time += 16_000_000
                        Thread.sleep(50)
                    }
                }
                fun click(x: Float, y: Float) {
                    scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
                    scene.sendPointerEvent(PointerEventType.Press, Offset(x, y))
                    scene.sendPointerEvent(PointerEventType.Release, Offset(x, y))
                    settle(800)
                }
                fun shot(name: String) {
                    settle(400)
                    val png = scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes
                    File(outDir, "$name.png").writeBytes(png)
                    println("Saved $name.png")
                }

                // Wait for the device scan to find the app.
                val deadline = System.currentTimeMillis() + 20_000
                while (manager.connections.value.isEmpty() && System.currentTimeMillis() < deadline) settle(500)
                settle(2_000)

                fun run(steps: List<Step>) = steps.forEach { step ->
                    when (step) {
                        is Step.Click -> click(step.x, step.y)
                        is Step.Shot -> shot(step.name)
                    }
                }
                run(CLICKS)

                // adb-only mode: stop the sample so its SDK connection drops; Peekr then lists it as adb-only.
                val adb = Adb.locate()!!
                val serial = adb.devices().first()
                adb.shell(serial, "am force-stop dev.peekr.sample")
                val adbDeadline = System.currentTimeMillis() + 30_000
                while (manager.targets.value.none { it is AdbAppSession } && System.currentTimeMillis() < adbDeadline) settle(500)
                settle(1_500)
                run(ADB_ONLY_CLICKS)

                // Update control states (a source build is never "installed", so force the states the button shows).
                @Suppress("UNCHECKED_CAST")
                val state = Updater::class.java.getDeclaredField("_state").apply { isAccessible = true }
                    .get(updater) as kotlinx.coroutines.flow.MutableStateFlow<Updater.State>
                shot("19-update-not-packaged")
                state.value = Updater.State.UpToDate("0.3.0")
                shot("20-update-up-to-date")
                state.value = Updater.State.Available(current = "0.3.0", latest = "0.3.1", canInstall = true)
                shot("21-update-available")
            }
        } finally {
            manager.shutdown()
            Adb.locate()?.let { adb -> adb.devices().firstOrNull()?.let { adb.shell(it, "am start -n dev.peekr.sample/.MainActivity") } }
        }
    }

    private sealed interface Step {
        data class Click(val x: Float, val y: Float) : Step
        data class Shot(val name: String) : Step
    }

    private companion object {
        // Sidebar items (at density 1): Logs y=224, then every 42px.
        fun sidebar(index: Int) = Step.Click(60f, 224f + index * 42f)

        // Sidebar order: Logs, Network, Mocks, Database, Preferences, Crashes | Device toggles.
        val CLICKS = listOf(
            Step.Shot("01-logs"),
            sidebar(1), Step.Shot("02-network"),
            Step.Click(500f, 80f), Step.Shot("03-network-detail"),
            Step.Click(955f, 82f), Step.Shot("04-network-request"),
            Step.Click(1035f, 82f), Step.Shot("05-network-response"),
            Step.Click(1340f, 82f), Step.Shot("06-mock-from-network"), // "Mock this" opens the Mocks editor
            sidebar(2), Step.Shot("07-mocks"),
            sidebar(3), Step.Shot("08-database"),
            Step.Click(300f, 142f), Step.Shot("09-database-table"), // first (user) table
            sidebar(4), Step.Shot("10-preferences"),
            sidebar(5), Step.Shot("11-crashes"),
            Step.Click(60f, 515f), Step.Shot("12-device-toggles"), // under the "Device" section label
        )

        // Two app rows now (the stopped SDK entry + the adb-only entry), so the sidebar shifts down one row.
        const val ROW = 46f
        val ADB_ONLY_CLICKS = listOf(
            Step.Click(120f, 122f + ROW), Step.Shot("13-adb-only-selected"),
            Step.Click(60f, 224f + ROW), Step.Shot("14-adb-only-logs"),
            Step.Click(60f, 224f + ROW + 42f), Step.Shot("15-adb-only-network-needs-sdk"),
            Step.Click(60f, 224f + ROW + 42f * 3), Step.Shot("16-adb-only-database"),
            Step.Click(300f, 142f), Step.Shot("17-adb-only-database-table"),
            Step.Click(60f, 224f + ROW + 42f * 4), Step.Shot("18-adb-only-preferences"),
        )
    }
}
