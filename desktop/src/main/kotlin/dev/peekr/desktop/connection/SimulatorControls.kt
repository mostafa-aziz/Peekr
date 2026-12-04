package dev.peekr.desktop.connection

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class SimulatorState(
    /** null when this Simulator doesn't report it (older runtimes). */
    val darkMode: Boolean?,
    val contentSize: String?,
    val increaseContrast: Boolean?,
)

/** Simulator-wide settings and actions through `xcrun simctl`. */
class SimulatorControls(private val simctl: Simctl, val simulator: Simulator) : ScreenCapture {
    override val deviceName: String get() = simulator.name
    override val recordingNote: String? = null

    private val udid get() = simulator.udid

    /** simctl has no "read" for status bar overrides, so remember what Peekr set this session. */
    var statusBarOverridden = false
        private set

    fun read(): SimulatorState {
        fun ui(option: String) = simctl.run("ui", udid, option).trim().lowercase().takeUnless { it.isEmpty() || "unsupported" in it || "error" in it || "usage" in it }
        return SimulatorState(
            darkMode = ui("appearance")?.let { it == "dark" },
            contentSize = ui("content_size"),
            increaseContrast = ui("increase_contrast")?.let { it == "enabled" },
        )
    }

    fun setDarkMode(on: Boolean) = check(simctl.run("ui", udid, "appearance", if (on) "dark" else "light"))

    fun setContentSize(size: String) = check(simctl.run("ui", udid, "content_size", size))

    fun setIncreaseContrast(on: Boolean) = check(simctl.run("ui", udid, "increase_contrast", if (on) "enabled" else "disabled"))

    /** The classic screenshot status bar: 9:41, full battery, full signal. */
    fun setCleanStatusBar(on: Boolean) {
        if (on) {
            check(simctl.run("status_bar", udid, "override", "--time", "9:41", "--batteryState", "charged", "--batteryLevel", "100", "--cellularMode", "active", "--cellularBars", "4", "--wifiBars", "3"))
        } else {
            check(simctl.run("status_bar", udid, "clear"))
        }
        statusBarOverridden = on
    }

    /** Light mode, default text size, normal contrast, real status bar and no simulated location. */
    fun resetAll() {
        setDarkMode(false)
        setContentSize("large")
        setIncreaseContrast(false)
        setCleanStatusBar(false)
        setLocation(null)
    }

    fun setLocation(latLon: Pair<Double, Double>?) =
        check(if (latLon == null) simctl.run("location", udid, "clear") else simctl.run("location", udid, "set", "${latLon.first},${latLon.second}"))

    /** Delivers a push notification payload (APNs JSON) to [bundleId], as if it came from Apple's servers. */
    fun sendPush(bundleId: String, payload: String) {
        PushPayloads.explainFailure(simctl.runWithInput(payload, "push", udid, bundleId, "-"), bundleId)?.let { throw it }
    }

    fun openUrl(url: String) = check(simctl.run("openurl", udid, url))

    @Volatile private var recorder: Process? = null
    @Volatile private var recording: File? = null
    override val isRecording: Boolean get() = recorder?.isAlive == true

    /** What simctl printed while recording, for error messages. */
    private val recorderOutput = StringBuffer()

    /**
     * Starts `simctl io recordVideo` and waits (up to 15 s) until it says "Recording started": stopping
     * before that, which a short recording on a busy Simulator can do, leaves no file at all.
     */
    override fun startRecording() {
        val file = CaptureSettings.newRecordingFile(deviceName, LocalDateTime.now().format(FILE_TIME))
        recording = file
        recorderOutput.setLength(0)
        val process = simctl.start("io", udid, "recordVideo", "--codec=h264", "--force", file.absolutePath)
        recorder = process
        val started = java.util.concurrent.CountDownLatch(1)
        Thread({
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    recorderOutput.append(line).append('\n')
                    if ("started" in line.lowercase()) started.countDown()
                }
            }
            started.countDown() // the process ended
        }, "peekr-sim-recorder").apply { isDaemon = true }.start()
        started.await(15, java.util.concurrent.TimeUnit.SECONDS)
        check(process.isAlive) { "The Simulator didn't start recording: ${recorderOutput.toString().trim().ifEmpty { "no output" }}" }
    }

    /** SIGINT tells simctl to finish writing the video; killing it outright would corrupt the file. */
    override fun stopRecording(): File {
        val process = recorder ?: throw IllegalStateException("Not recording")
        ProcessBuilder("kill", "-INT", process.pid().toString()).start().waitFor()
        process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)
        recorder = null
        val file = requireNotNull(recording)
        check(file.isFile && file.length() > 0) {
            "The recording wasn't saved: ${recorderOutput.toString().trim().lines().lastOrNull()?.ifEmpty { null } ?: "simctl gave no reason"}"
        }
        return file
    }

    /** Saves a screenshot to the screenshot folder and returns the file. */
    override fun screenshot(): File {
        val file = CaptureSettings.newScreenshotFile(deviceName, LocalDateTime.now().format(FILE_TIME))
        check(simctl.run("io", udid, "screenshot", file.absolutePath))
        require(file.isFile) { "The screenshot wasn't saved" }
        return file
    }

    private fun check(output: String): String {
        SimctlOutput.errorMessage(output)?.let { throw IllegalStateException(it) }
        return output
    }

    companion object {
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd 'at' HH.mm.ss")

        /** Dynamic Type sizes, smallest to largest, as simctl names them. */
        val CONTENT_SIZES = listOf(
            "extra-small" to "XS", "small" to "S", "medium" to "M", "large" to "L (default)",
            "extra-large" to "XL", "extra-extra-large" to "XXL", "extra-extra-extra-large" to "XXXL",
            "accessibility-medium" to "AX1", "accessibility-large" to "AX2", "accessibility-extra-large" to "AX3",
            "accessibility-extra-extra-large" to "AX4", "accessibility-extra-extra-extra-large" to "AX5",
        )

        val LOCATIONS = listOf(
            "Amsterdam" to (52.3676 to 4.9041),
            "London" to (51.5072 to -0.1276),
            "New York" to (40.7128 to -74.0060),
            "San Francisco" to (37.7749 to -122.4194),
            "Tokyo" to (35.6762 to 139.6503),
        )

        /** Ready-made APNs payloads, as (name, JSON). */
        val PUSH_TEMPLATES = listOf(
            "Alert" to """{
  "aps": {
    "alert": { "title": "Hello from Peekr", "body": "This push was sent from the desktop." },
    "sound": "default",
    "badge": 1
  }
}""",
            "Badge only" to """{
  "aps": { "badge": 5 }
}""",
            "Silent (background)" to """{
  "aps": { "content-available": 1 },
  "type": "sync"
}""",
            "With deep link" to """{
  "aps": {
    "alert": { "title": "New message", "body": "Tap to open it in the app." },
    "sound": "default"
  },
  "url": "myapp://messages/42"
}""",
        )

        const val DEFAULT_PUSH = """{
  "aps": {
    "alert": {
      "title": "Hello from Peekr",
      "body": "This push was sent from the desktop."
    },
    "sound": "default",
    "badge": 1
  }
}"""
    }
}
