package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.CaptureSettings
import dev.peekr.desktop.connection.ScreenCapture
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

/** Screenshots and screen recordings of a device or Simulator, and where they're saved. */
@Composable
fun CaptureScreen(capture: ScreenCapture?, deviceLabel: String) {
    if (capture == null) {
        EmptyState("Capture not available", "Screenshots and recordings need adb (Android) or Xcode's simctl (iOS Simulator).")
        return
    }
    val scope = rememberCoroutineScope()
    val screenshotFolder by CaptureSettings.screenshotFolder.collectAsState()
    val recordingFolder by CaptureSettings.recordingFolder.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var lastShot by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var lastVideo by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(capture.isRecording) }
    var recordingStarted by remember { mutableStateOf(if (capture.isRecording) System.currentTimeMillis() else 0L) }
    var elapsed by remember { mutableStateOf(0L) }

    // Recording clock; also notices when the device stopped on its own (Android's 3-minute cap).
    LaunchedEffect(recording) {
        while (recording) {
            elapsed = (System.currentTimeMillis() - recordingStarted) / 1000
            delay(500)
        }
    }

    fun run(action: suspend () -> Unit) = scope.launch {
        busy = true
        runCatching { action() }.onSuccess { error = null }.onFailure { error = it.message }
        recording = capture.isRecording
        busy = false
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Capture", fontWeight = FontWeight.SemiBold)
            Text(deviceLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (busy) Text("Working…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let { ErrorText(it) }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            CaptureSection("Screenshot") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("Take screenshot", enabled = !busy) {
                        run {
                            val file = withContext(Dispatchers.IO) { capture.screenshot() }
                            lastShot = file
                            preview = withContext(Dispatchers.IO) { runCatching { SkiaImage.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull() }
                        }
                    }
                    lastShot?.let { SavedFile(it) }
                }
                preview?.let { image ->
                    Image(
                        image,
                        contentDescription = "Last screenshot",
                        modifier = Modifier.padding(top = 4.dp).heightIn(max = 420.dp).clip(RoundedCornerShape(8.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                    )
                }
            }

            CaptureSection("Screen recording") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (recording) {
                        SmallButton("■ Stop & save", enabled = !busy) {
                            run { lastVideo = withContext(Dispatchers.IO) { capture.stopRecording() } }
                        }
                        Text("● Recording  %d:%02d".format(elapsed / 60, elapsed % 60), fontSize = 13.sp, color = PeekrPalette.danger)
                    } else {
                        SmallButton("Start recording", enabled = !busy) {
                            run {
                                withContext(Dispatchers.IO) { capture.startRecording() }
                                recordingStarted = System.currentTimeMillis()
                                elapsed = 0
                            }
                        }
                        lastVideo?.let { SavedFile(it) }
                    }
                }
                capture.recordingNote?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }

            CaptureSection("Save to") {
                FolderRow("Screenshots", screenshotFolder) { CaptureSettings.setScreenshotFolder(it) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                FolderRow("Recordings", recordingFolder) { CaptureSettings.setRecordingFolder(it) }
                Text(
                    "Remembered on this computer. If a folder is removed, Peekr saves to the Desktop instead.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CaptureSection(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 820.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

/** "Saved Peekr Pixel 8 ….png" with buttons to open it or show it in its folder. */
@Composable
private fun RowScope.SavedFile(file: File) {
    Text("Saved ${file.name}", fontSize = 12.sp, color = PeekrPalette.success, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    SmallButton("Open") { openFile(file) }
    SmallButton("Show in folder") { revealFile(file) }
}

@Composable
private fun FolderRow(label: String, folder: File, onChange: (File?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 14.sp, modifier = Modifier.width(110.dp))
        WithTooltip(folder.absolutePath) {
            Text(shortPath(folder), fontSize = 12.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 380.dp))
        }
        Spacer(Modifier.weight(1f))
        SmallButton("Change…") { chooseFolder("Save ${label.lowercase()} to", folder)?.let(onChange) }
        SmallButton("Open folder") { openFile(folder) }
        WithTooltip("Save to the Desktop") { SmallButton("Desktop") { onChange(null) } }
    }
}

/** The path with the home folder shown as "~", e.g. ~\OneDrive\Desktop. */
private fun shortPath(dir: File): String {
    val home = System.getProperty("user.home")
    return if (dir.absolutePath.startsWith(home)) "~" + dir.absolutePath.removePrefix(home) else dir.absolutePath
}

/** A native-looking folder picker. */
private fun chooseFolder(title: String, current: File): File? {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser(current).apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    return if (chooser.showDialog(null, "Choose") == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun openFile(file: File) {
    runCatching { Desktop.getDesktop().open(file) }
}

/** Opens the file's folder with the file selected (Explorer / Finder), or just the folder elsewhere. */
private fun revealFile(file: File) {
    val os = System.getProperty("os.name").lowercase()
    runCatching {
        when {
            // Full paths, so nothing earlier on PATH can stand in for Explorer or open.
            "win" in os -> {
                val windows = System.getenv("SystemRoot")?.takeIf { it.isNotBlank() } ?: "C:/Windows"
                ProcessBuilder(File(windows, "explorer.exe").path, "/select,", file.absolutePath).start()
            }
            "mac" in os -> ProcessBuilder("/usr/bin/open", "-R", file.absolutePath).start()
            else -> Desktop.getDesktop().open(file.parentFile)
        }
    }
}
