package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.DeviceControls
import dev.peekr.desktop.connection.DeviceState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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
