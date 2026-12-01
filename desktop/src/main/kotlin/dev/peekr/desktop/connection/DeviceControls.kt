package dev.peekr.desktop.connection

/**
 * Device-wide settings changed over adb. These need shell-level permissions an app
 * doesn't have, so they run from the desktop rather than through the SDK.
 * Values are null when the device doesn't report them.
 */
data class DeviceState(
    val sdkInt: Int,
    val darkMode: Boolean?,
    val fontScale: Float?,
    val boldText: Boolean?,
    val physicalDensity: Int?,
    val density: Int?,
    val airplaneMode: Boolean?,
    val wifi: Boolean?,
    val mobileData: Boolean?,
    val animationScale: Float?,
    val layoutBounds: Boolean?,
    val showTaps: Boolean?,
)

class DeviceControls(private val adb: Adb, val serial: String) {

    /** Wireless adb goes through Wi-Fi, so turning off Wi-Fi or enabling airplane mode drops the connection. */
    val isWireless: Boolean get() = ':' in serial || serial.startsWith("adb-")

    fun read(): DeviceState {
        val reads = listOf(
            "getprop ro.build.version.sdk",
            "cmd uimode night",
            "settings get system font_scale",
            "settings get secure font_weight_adjustment",
            "wm density",
            "settings get global airplane_mode_on",
            "settings get global wifi_on",
            "settings get global mobile_data",
            "settings get global window_animation_scale",
            "getprop debug.layout",
            "settings get system show_touches",
        )
        // One adb round trip for everything; sections are split on a marker line.
        val out = shell(reads.joinToString("; echo $MARKER; "))
        val parts = out.split(MARKER).map { it.trim() }
        fun part(i: Int) = parts.getOrNull(i)?.takeUnless { it.isEmpty() || it == "null" }

        val density = part(4).orEmpty()
        return DeviceState(
            sdkInt = part(0)?.toIntOrNull() ?: 0,
            darkMode = part(1)?.let { it.contains("yes") },
            fontScale = part(2)?.toFloatOrNull() ?: 1f,
            boldText = (part(3)?.toIntOrNull() ?: 0) > 0,
            physicalDensity = Regex("""Physical density: (\d+)""").find(density)?.groupValues?.get(1)?.toInt(),
            density = (Regex("""Override density: (\d+)""").find(density)
                ?: Regex("""Physical density: (\d+)""").find(density))?.groupValues?.get(1)?.toInt(),
            airplaneMode = part(5)?.let { it == "1" },
            wifi = part(6)?.let { it != "0" },
            mobileData = part(7)?.let { it == "1" },
            animationScale = part(8)?.toFloatOrNull() ?: 1f,
            layoutBounds = part(9) == "true",
            showTaps = part(10) == "1",
        )
    }

    fun setDarkMode(on: Boolean) = shell("cmd uimode night ${if (on) "yes" else "no"}")

    fun setFontScale(scale: Float) = shell("settings put system font_scale $scale")

    /** Android 12+ "Bold text" accessibility setting. */
    fun setBoldText(on: Boolean) = shell("settings put secure font_weight_adjustment ${if (on) 300 else 0}")

    /** Display size; null resets to the device default. */
    fun setDensity(dpi: Int?) = shell(if (dpi == null) "wm density reset" else "wm density $dpi")

    fun setAirplaneMode(on: Boolean) = shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")

    fun setWifi(on: Boolean) = shell("svc wifi ${if (on) "enable" else "disable"}")

    fun setMobileData(on: Boolean) = shell("svc data ${if (on) "enable" else "disable"}")

    /** Same scale for window, transition and animator animations (0 = off). */
    fun setAnimationScale(scale: Float) = shell(
        listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
            .joinToString("; ") { "settings put global $it $scale" },
    )

    /** Toggles "Show layout bounds" and pokes running apps so they redraw without a restart. */
    fun setLayoutBounds(on: Boolean) = shell("setprop debug.layout $on; service call activity $SYSPROPS_TRANSACTION")

    fun setShowTaps(on: Boolean) = shell("settings put system show_touches ${if (on) 1 else 0}")

    private fun shell(command: String): String = adb.run("-s", serial, "shell", command)

    private companion object {
        const val MARKER = "@@PEEKR@@"
        // IBinder.SYSPROPS_TRANSACTION ('_SPR'): asks every process to re-read system properties.
        const val SYSPROPS_TRANSACTION = 1599295570
    }
}
