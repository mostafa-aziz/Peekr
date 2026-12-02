package dev.peekr.desktop.connection

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Properties

/** Screenshots and screen recordings of a device or Simulator, saved to the folders in [CaptureSettings]. */
interface ScreenCapture {
    /** Shown in file names, e.g. "Pixel 8" or "iPhone 16". */
    val deviceName: String
    val isRecording: Boolean
    /** A note on limits, e.g. Android's 3-minute recording cap; null when there are none worth mentioning. */
    val recordingNote: String?

    fun screenshot(): File
    fun startRecording()
    fun stopRecording(): File
}

/** Where screenshots and recordings go. Remembered on this computer in ~/.peekr/settings.properties. */
object CaptureSettings {
    private val file = File(System.getProperty("user.home"), ".peekr/settings.properties")
    private const val SCREENSHOTS = "capture.screenshotFolder"
    private const val RECORDINGS = "capture.recordingFolder"

    private val props = Properties().apply { runCatching { file.inputStream().use(::load) } }

    private val _screenshotFolder = MutableStateFlow(folder(SCREENSHOTS))
    val screenshotFolder: StateFlow<File> = _screenshotFolder.asStateFlow()

    private val _recordingFolder = MutableStateFlow(folder(RECORDINGS))
    val recordingFolder: StateFlow<File> = _recordingFolder.asStateFlow()

    /** null puts it back to the Desktop. */
    fun setScreenshotFolder(dir: File?) { _screenshotFolder.value = save(SCREENSHOTS, dir) }

    /** null puts it back to the Desktop. */
    fun setRecordingFolder(dir: File?) { _recordingFolder.value = save(RECORDINGS, dir) }

    /** The chosen folder, or the Desktop when none is set or it has been deleted. */
    private fun folder(key: String): File =
        props.getProperty(key)?.let(::File)?.takeIf { it.isDirectory } ?: desktopFolder()

    @Synchronized
    private fun save(key: String, dir: File?): File {
        if (dir == null) props.remove(key) else props.setProperty(key, dir.absolutePath)
        runCatching {
            file.parentFile.mkdirs()
            file.outputStream().use { props.store(it, "Peekr settings") }
        }
        return folder(key)
    }

    /** Where to save a new screenshot, e.g. "Peekr Pixel 8 2026-12-02 at 10.15.03.png". */
    fun newScreenshotFile(deviceName: String, time: String) = newFile(screenshotFolder.value, deviceName, time, "png")

    fun newRecordingFile(deviceName: String, time: String) = newFile(recordingFolder.value, deviceName, time, "mp4")

    private fun newFile(dir: File, deviceName: String, time: String, extension: String): File {
        dir.mkdirs()
        val name = deviceName.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        return File(dir, "Peekr $name $time.$extension")
    }
}
