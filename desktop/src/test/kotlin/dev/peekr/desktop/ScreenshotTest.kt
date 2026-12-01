package dev.peekr.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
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
        val manager = DeviceManager(CoroutineScope(SupervisorJob() + Dispatchers.Default)).also { it.start() }
        try {
            ImageComposeScene(width = 1400, height = 900, density = Density(1f)) {
                PeekrTheme { App(manager) }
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

                CLICKS.forEach { step ->
                    when (step) {
                        is Step.Click -> click(step.x, step.y)
                        is Step.Shot -> shot(step.name)
                    }
                }
            }
        } finally {
            manager.shutdown()
        }
    }

    private sealed interface Step {
        data class Click(val x: Float, val y: Float) : Step
        data class Shot(val name: String) : Step
    }

    private companion object {
        // Sidebar items (at density 1): Logs y=224, then every 42px.
        fun sidebar(index: Int) = Step.Click(60f, 224f + index * 42f)

        val CLICKS = listOf(
            Step.Shot("1-logs"),
            sidebar(1), Step.Shot("2-network"),
            Step.Click(500f, 80f), Step.Shot("3-network-detail"),
            Step.Click(500f, 210f), // third row (the POST in the sample flow)
            Step.Click(955f, 82f), Step.Shot("4-network-request"),
            Step.Click(1035f, 82f), Step.Shot("5-network-response"),
            sidebar(2), Step.Shot("6-database"),
            Step.Click(300f, 142f), Step.Shot("7-database-table"), // first (user) table
            sidebar(3), Step.Shot("8-preferences"),
            sidebar(4), Step.Shot("9-crashes"),
            Step.Click(60f, 473f), Step.Shot("10-device-toggles"), // under the "Device" section label
        )
    }
}
