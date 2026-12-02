package dev.peekr.desktop.connection

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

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

class DeviceControls(private val adb: Adb, val serial: String, override val deviceName: String = serial) : ScreenCapture {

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

    /** Only emulators accept a fake GPS position from adb; real phones need a mock-location app. */
    val isEmulator: Boolean get() = serial.startsWith("emulator-")

    /**
     * Puts every toggle on this screen back to Android's default: light theme, normal font and
     * display size, radios on, normal animations, no layout bounds or taps, and (on an emulator)
     * the default GPS position.
     */
    fun resetAll() {
        shell(
            listOf(
                "cmd uimode night no",
                "settings put system font_scale 1.0",
                "settings put secure font_weight_adjustment 0",
                "wm density reset",
                "cmd connectivity airplane-mode disable",
                "svc wifi enable",
                "svc data enable",
                "settings put global window_animation_scale 1",
                "settings put global transition_animation_scale 1",
                "settings put global animator_duration_scale 1",
                "setprop debug.layout false",
                "service call activity $SYSPROPS_TRANSACTION",
                "settings put system show_touches 0",
            ).joinToString("; "),
        )
        if (isEmulator) resetLocation()
    }

    /**
     * The emulator can't "clear" a fake position, only move it, so this moves it back to where
     * a fresh emulator starts (Google's campus in Mountain View).
     */
    fun resetLocation() = setLocation(DEFAULT_EMULATOR_LOCATION.first, DEFAULT_EMULATOR_LOCATION.second)

    /** Moves the emulator's GPS. `geo fix` takes longitude first. */
    fun setLocation(lat: Double, lon: Double) {
        val out = adb.run("-s", serial, "emu", "geo", "fix", lon.toString(), lat.toString()).trim()
        check(out.isEmpty() || out.startsWith("OK")) { out.lines().first() }
    }

    private fun shell(command: String): String = adb.run("-s", serial, "shell", command)

    // ---- capture and deep links ----

    @Volatile private var recorder: Process? = null
    override val isRecording: Boolean get() = recorder?.isAlive == true
    override val recordingNote = "Android stops a recording after 3 minutes."

    /** Saves a PNG screenshot to the screenshot folder. */
    override fun screenshot(): File {
        val file = CaptureSettings.newScreenshotFile(deviceName, now())
        check(adb.execOutToFile(serial, "screencap -p", file) && file.length() > 0) { "Couldn't take a screenshot" }
        return file
    }

    /** Starts `screenrecord` on the device (Android stops it automatically after 3 minutes). */
    override fun startRecording() {
        shell("rm -f $RECORDING")
        recorder = adb.start("-s", serial, "shell", "screenrecord", "--bit-rate", "8000000", RECORDING)
    }

    /** Stops recording cleanly (SIGINT finalizes the MP4) and saves it to the recording folder. */
    override fun stopRecording(): File {
        shell("pkill -INT screenrecord")
        recorder?.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)
        recorder = null
        Thread.sleep(500)
        val file = CaptureSettings.newRecordingFile(deviceName, now())
        adb.execOutToFile(serial, "cat $RECORDING", file)
        shell("rm -f $RECORDING")
        check(file.length() > 0) { "The recording was empty" }
        return file
    }

    /** Opens a deep link (or any URL) the way tapping a link would. */
    fun openUrl(url: String) {
        val out = shell("am start -a android.intent.action.VIEW -d '${url.replace("'", "")}'")
        check(!out.contains("Error")) { out.lines().first { it.contains("Error") }.trim() }
    }

    private fun now(): String = LocalDateTime.now().format(FILE_TIME)

    companion object {
        /** Where a fresh Android emulator reports itself. */
        val DEFAULT_EMULATOR_LOCATION = 37.4219983 to -122.084

        private const val RECORDING = "/sdcard/peekr-recording.mp4"
        private val FILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd 'at' HH.mm.ss")
        private const val MARKER = "@@PEEKR@@"
        // IBinder.SYSPROPS_TRANSACTION ('_SPR'): asks every process to re-read system properties.
        private const val SYSPROPS_TRANSACTION = 1599295570
    }
}

/** The user's Desktop, even when Windows has moved it into OneDrive. */
fun desktopFolder(): File {
    val home = File(System.getProperty("user.home"))
    // On Windows the shell's "home" is the real Desktop (also when it's in OneDrive or has a translated name).
    val windowsDesktop = if (System.getProperty("os.name").lowercase().contains("win")) {
        runCatching { javax.swing.filechooser.FileSystemView.getFileSystemView().homeDirectory }.getOrNull()
    } else {
        null
    }
    return listOfNotNull(windowsDesktop, File(home, "Desktop")).firstOrNull { it.isDirectory } ?: home
}
