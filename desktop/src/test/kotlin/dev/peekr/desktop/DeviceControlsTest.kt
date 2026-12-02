package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.DeviceControls
import dev.peekr.desktop.connection.CaptureSettings
import dev.peekr.desktop.connection.DeviceState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Flips every device toggle, checks the device reports the new value, then restores the original.
 * Run with: PEEKR_E2E=1 ./gradlew :desktop:test --tests '*DeviceControlsTest*'
 * Don't run it over wireless adb (it toggles Wi-Fi and airplane mode).
 */
class DeviceControlsTest {

    @Test
    fun everyToggleRoundTrips() {
        if (System.getenv("PEEKR_E2E") != "1") {
            println("Skipping device toggles test (set PEEKR_E2E=1)")
            return
        }
        val adb = assertNotNull(Adb.locate(), "adb not found")
        val controls = DeviceControls(adb, adb.devices().first())
        check(!controls.isWireless) { "Refusing to toggle Wi-Fi/airplane mode over wireless adb" }

        val original = controls.read()
        println("Before: $original")

        fun <T> roundTrip(name: String, get: (DeviceState) -> T?, set: (T) -> Unit, value: T, restore: T) {
            set(value)
            val after = waitFor { get(controls.read()) == value }
            assertEquals(value, after?.let(get), "$name did not change")
            set(restore)
            waitFor { get(controls.read()) == restore }
            println("OK  $name: -> $value -> $restore")
        }

        val dark = original.darkMode ?: false
        roundTrip("dark mode", { it.darkMode }, controls::setDarkMode, !dark, dark)

        val font = original.fontScale ?: 1f
        roundTrip("font scale", { it.fontScale }, controls::setFontScale, 1.3f, font)

        if (original.sdkInt >= 31) {
            val bold = original.boldText ?: false
            roundTrip("bold text", { it.boldText }, controls::setBoldText, !bold, bold)
        }

        val physical = assertNotNull(original.physicalDensity)
        controls.setDensity((physical * 1.2f).toInt())
        assertEquals((physical * 1.2f).toInt(), waitFor { it.density != physical }?.density, "display size did not change")
        controls.setDensity(null)
        assertEquals(physical, waitFor { it.density == physical }?.density, "display size did not reset")
        println("OK  display size: -> ${(physical * 1.2f).toInt()} dpi -> reset ($physical)")

        val anim = original.animationScale ?: 1f
        roundTrip("animation scale", { it.animationScale }, controls::setAnimationScale, 0f, anim)

        val bounds = original.layoutBounds ?: false
        roundTrip("layout bounds", { it.layoutBounds }, controls::setLayoutBounds, !bounds, bounds)

        val taps = original.showTaps ?: false
        roundTrip("show taps", { it.showTaps }, controls::setShowTaps, !taps, taps)

        val airplane = original.airplaneMode ?: false
        roundTrip("airplane mode", { it.airplaneMode }, controls::setAirplaneMode, !airplane, airplane)

        original.wifi?.let { wifi -> roundTrip("wifi", { it.wifi }, controls::setWifi, !wifi, wifi) }
        original.mobileData?.let { data -> roundTrip("mobile data", { it.mobileData }, controls::setMobileData, !data, data) }

        println("After: ${controls.read()}")
    }

    @Test
    fun capturesSaveToTheChosenFolders() {
        if (System.getenv("PEEKR_E2E") != "1") return println("Skipping capture test (set PEEKR_E2E=1)")
        val adb = assertNotNull(Adb.locate(), "adb not found")
        val controls = DeviceControls(adb, adb.devices().first(), "Test device")
        val desktop = dev.peekr.desktop.connection.desktopFolder()
        // Remember the user's own choices so the test leaves them as they were.
        val shotsBefore = CaptureSettings.screenshotFolder.value.takeIf { it != desktop }
        val videosBefore = CaptureSettings.recordingFolder.value.takeIf { it != desktop }
        val shots = java.nio.file.Files.createTempDirectory("peekr-shots").toFile()
        val videos = java.nio.file.Files.createTempDirectory("peekr-videos").toFile()
        try {
            CaptureSettings.setScreenshotFolder(shots)
            CaptureSettings.setRecordingFolder(videos)
            val png = controls.screenshot()
            assertEquals(shots, png.parentFile)
            assertTrue(png.name.startsWith("Peekr Test device ") && png.length() > 1_000, png.name)

            controls.startRecording()
            Thread.sleep(3_000)
            val mp4 = controls.stopRecording()
            assertEquals(videos, mp4.parentFile)
            assertTrue(mp4.length() > 1_000, "recording size ${mp4.length()}")
            println("Capture: ${png.absolutePath} (${png.length()} B), ${mp4.absolutePath} (${mp4.length()} B)")

            // A folder that disappears falls back to the Desktop.
            val gone = java.nio.file.Files.createTempDirectory("peekr-gone").toFile()
            gone.delete()
            CaptureSettings.setScreenshotFolder(gone)
            assertEquals(desktop, CaptureSettings.screenshotFolder.value)
        } finally {
            CaptureSettings.setScreenshotFolder(shotsBefore)
            CaptureSettings.setRecordingFolder(videosBefore)
            shots.deleteRecursively()
            videos.deleteRecursively()
        }
    }

    @Test
    fun resetAllRestoresDefaults() {
        if (System.getenv("PEEKR_E2E") != "1") return println("Skipping reset test (set PEEKR_E2E=1)")
        val adb = assertNotNull(Adb.locate(), "adb not found")
        val controls = DeviceControls(adb, adb.devices().first())
        check(!controls.isWireless) { "Refusing to toggle Wi-Fi/airplane mode over wireless adb" }

        // Move away from the defaults, including the GPS position, then reset everything at once.
        val physical = assertNotNull(controls.read().physicalDensity)
        controls.setDarkMode(true)
        controls.setFontScale(1.3f)
        controls.setDensity((physical * 1.2f).toInt())
        controls.setAnimationScale(0f)
        controls.setLayoutBounds(true)
        controls.setShowTaps(true)
        controls.setMobileData(false)
        if (controls.isEmulator) controls.setLocation(35.6762, 139.6503)
        println("Changed: ${controls.read()}")

        controls.resetAll()
        val reset = assertNotNull(waitFor { it.darkMode == false && it.density == physical && it.mobileData == true })
        println("Reset: $reset")
        assertEquals(false, reset.darkMode)
        assertEquals(1f, reset.fontScale)
        if (reset.sdkInt >= 31) assertEquals(false, reset.boldText)
        assertEquals(physical, reset.density)
        assertEquals(false, reset.airplaneMode)
        assertEquals(true, reset.wifi)
        assertEquals(true, reset.mobileData)
        assertEquals(1f, reset.animationScale)
        assertEquals(false, reset.layoutBounds)
        assertEquals(false, reset.showTaps)
    }

    private fun waitFor(timeoutMs: Long = 8_000, condition: (DeviceState) -> Boolean): DeviceState? {
        val adb = Adb.locate()!!
        val controls = DeviceControls(adb, adb.devices().first())
        val end = System.currentTimeMillis() + timeoutMs
        var last: DeviceState? = null
        while (System.currentTimeMillis() < end) {
            last = controls.read()
            if (condition(last)) return last
            Thread.sleep(300)
        }
        return last
    }
}
