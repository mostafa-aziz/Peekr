package dev.peekr.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import dev.peekr.desktop.connection.PushPayloads
import dev.peekr.desktop.connection.SimctlOutput
import dev.peekr.desktop.ui.PeekrTheme
import dev.peekr.desktop.ui.screens.PushComposer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Push payload checks and how simctl failures are explained. No Simulator needed. */
class PushPayloadsTest {

    // ---- payload checks ----

    @Test
    fun validPayloadsPass() {
        val ok = PushPayloads.check("""{ "aps": { "alert": "Hi", "badge": 1 }, "orderId": 42 }""")
        assertNull(ok.error)
        assertEquals(emptyList(), ok.warnings)
    }

    @Test
    fun jsonMistakesPointAtTheSpot() {
        fun error(p: String) = assertNotNull(PushPayloads.check(p).error).also { println("$p\n  -> $it") }

        assertEquals("Line 4, column 5: A comma is missing between two values.",
            error("{\n  \"aps\": {\n    \"alert\": \"Hi\"\n    \"badge\": 1\n  }\n}"))
        assertTrue(error("{\n  \"aps\": {\n    \"alert\": \"Hi\",\n  }\n}").startsWith("Line 3, column 18: Remove the comma"))
        assertEquals("Line 2, column 3: Names and text must be in double quotes, like \"alert\".",
            error("{\n  aps: { \"alert\": \"Hi\" }\n}"))
        assertEquals("The payload ends too early: a closing } or ] is missing.", error("{\n  \"aps\": { \"alert\": \"Hi\" }\n"))
        assertEquals("Line 1, column 21: Text must be in double quotes: \"Hi\" instead of 'Hi'.",
            error("""{ "aps": { "alert": 'Hi' } }"""))
        assertTrue(error("hello").startsWith("The payload must be a JSON object"))
        assertTrue(error("[1, 2]").startsWith("The payload must be a JSON object"))
        assertTrue(error("   ").startsWith("The payload is empty"))
    }

    @Test
    fun warningsDontBlockSending() {
        val noAps = PushPayloads.check("""{ "orderId": 42 }""")
        assertNull(noAps.error)
        assertTrue(noAps.warnings.single().startsWith("There's no \"aps\" dictionary"))

        val big = PushPayloads.check("""{ "aps": { "alert": "${"x".repeat(5000)}" } }""")
        assertNull(big.error)
        assertTrue(big.warnings.single().contains("Apple's limit is 4 KB"), big.warnings.toString())
    }

    // ---- simctl failures ----

    private val notBooted = """
        An error was encountered processing the command (domain=com.apple.CoreSimulator.SimError, code=405):
        Unable to lookup in current state: Shutdown
    """.trimIndent()

    @Test
    fun explainsSimctlFailures() {
        val shutdown = assertNotNull(PushPayloads.explainFailure(notBooted, "dev.peekr.sample.ios"))
        assertEquals("The Simulator isn't running.", shutdown.title)
        assertEquals("Boot it from Xcode or the Simulator app, then send again.", shutdown.hint)
        assertEquals(notBooted, shutdown.details)

        val badJson = assertNotNull(PushPayloads.explainFailure("""
            An error was encountered processing the command (domain=NSCocoaErrorDomain, code=3840):
            The data couldn’t be read because it isn’t in the correct format.
            Underlying error (domain=NSCocoaErrorDomain, code=3840):
            	Unexpected end of file during JSON parse.
        """.trimIndent(), "app"))
        assertEquals("The Simulator couldn't read the payload.", badJson.title)

        val invalidDevice = assertNotNull(PushPayloads.explainFailure("Invalid device: 1234-ABCD", "app"))
        assertEquals("This Simulator isn't available anymore.", invalidDevice.title)

        // Something unknown: a generic title, with simctl's reason (minus its boilerplate) as the hint.
        val unknown = assertNotNull(PushPayloads.explainFailure("""
            An error was encountered processing the command (domain=com.apple.CoreSimulator.SimError, code=999):
            Something unexpected happened
        """.trimIndent(), "app"))
        assertEquals("The Simulator couldn't deliver the push.", unknown.title)
        assertEquals("Something unexpected happened", unknown.hint)

        assertNull(PushPayloads.explainFailure("", "app"), "no output means it was delivered")
    }

    @Test
    fun simctlErrorsSkipTheGenericFirstLine() {
        // Before: Peekr showed only "An error was encountered processing the command (domain=…, code=405):".
        assertEquals("Unable to lookup in current state: Shutdown", SimctlOutput.errorMessage(notBooted))
        assertNull(SimctlOutput.errorMessage("com.example.app: 12345"))
        assertTrue(SimctlOutput.errorMessage("Usage: simctl push <device> [bundle identifier] (json file)")!!.startsWith("simctl didn't accept"))
    }

    // ---- what it looks like ----

    /** Renders the composer after a failed send with details open. Set PEEKR_UI_SHOTS=<dir> to save it. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun rendersAFailedPush() {
        val outDir = System.getenv("PEEKR_UI_SHOTS")?.let(::File) ?: return
        outDir.mkdirs()
        val scale = 1.5f
        ImageComposeScene(width = (760 * scale).toInt(), height = (640 * scale).toInt(), density = Density(scale)) {
            PeekrTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    PushComposer(enabled = true) { throw PushPayloads.explainFailure(notBooted, "dev.peekr.sample.ios")!! }
                }
            }
        }.use { scene ->
            var t = 0L
            fun settle(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { scene.render(t); t += 16_000_000; Thread.sleep(30) } }
            fun click(x: Float, y: Float) {
                val at = Offset(x * scale, y * scale)
                scene.sendPointerEvent(PointerEventType.Move, at); scene.sendPointerEvent(PointerEventType.Press, at); scene.sendPointerEvent(PointerEventType.Release, at)
                settle(600)
            }
            settle(500)
            click(57f, 264f)  // Send push
            click(60f, 370f)  // Show details
            File(outDir, "push-failure.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
