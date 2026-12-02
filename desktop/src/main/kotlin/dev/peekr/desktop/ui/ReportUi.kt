package dev.peekr.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.report.BugReports
import dev.peekr.desktop.report.ReportTarget
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Asks what went wrong, then saves a .peekr file for [target]. */
@Composable
fun SaveReportDialog(target: AppTarget, manager: DeviceManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val title by target.title.collectAsState()

    fun save() {
        val dialog = FileDialog(null as Frame?, "Save bug report", FileDialog.SAVE).apply {
            file = BugReports.defaultFileName(target.packageName)
            isVisible = true
        }
        val chosen = dialog.file?.let { File(dialog.directory, it) } ?: return
        val file = if (chosen.extension.equals(BugReports.EXTENSION, true)) chosen else File(chosen.path + "." + BugReports.EXTENSION)
        busy = true
        scope.launch {
            runCatching {
                val (report, screenshot) = BugReports.capture(target, manager, note, APP_VERSION)
                BugReports.write(file, report, screenshot)
            }.onSuccess { saved = file; error = null }.onFailure { error = "Couldn't save the report: ${it.message}" }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (saved == null) "Save bug report" else "Bug report saved") },
        text = {
            Column(Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val done = saved
                if (done == null) {
                    Text(
                        "One file with $title's logs, " +
                            (if (target is AppConnection) "network calls, " else "") +
                            "crashes, preferences, flag overrides, device info and a screenshot. " +
                            "Attach it to a ticket; anyone with Peekr can open it.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CompactTextField(
                        note,
                        { note = it },
                        "What did you do, and what went wrong? (optional)",
                        Modifier.fillMaxWidth().heightIn(min = 90.dp),
                        singleLine = false,
                    )
                    Text(
                        "Reports can contain personal data from the app (tokens are redacted in network headers).",
                        fontSize = 11.sp,
                        color = PeekrPalette.muted,
                    )
                } else {
                    Text(done.absolutePath, fontSize = 13.sp, fontFamily = Mono)
                }
                error?.let { ErrorText(it) }
            }
        },
        confirmButton = {
            if (saved == null) {
                TextButton(onClick = ::save, enabled = !busy) { Text(if (busy) "Saving…" else "Save…") }
            } else {
                TextButton(onClick = { saved?.parentFile?.let(::openFolder); onDismiss() }) { Text("Show in folder") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(if (saved == null) "Cancel" else "Done") }
        },
    )
}

/** Shows a file picker for .peekr files; returns the chosen file, or null. */
fun pickReportFile(): File? {
    val dialog = FileDialog(null as Frame?, "Open bug report", FileDialog.LOAD).apply {
        setFilenameFilter { _, name -> name.endsWith(".${BugReports.EXTENSION}", ignoreCase = true) }
        isVisible = true
    }
    return dialog.file?.let { File(dialog.directory, it) }
}

private fun openFolder(dir: File) {
    runCatching { Desktop.getDesktop().open(dir) }
}

/** Above every screen of an opened report: what it is, the reporter's note, the screenshot. */
@Composable
fun ReportBanner(report: ReportTarget, onClose: () -> Unit) {
    val info = report.report.info
    val colors = MaterialTheme.colorScheme
    var showScreenshot by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(PeekrPalette.selection.copy(alpha = 0.5f)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Bug report", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PeekrPalette.warning)
            Text(
                listOfNotNull(
                    info.appName + (info.appVersion?.let { " $it" } ?: ""),
                    info.device,
                    "saved ${formatDateTime(info.createdAt)}",
                    if (!info.hasSdk) "no SDK: no network calls" else null,
                ).joinToString("  ·  "),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (report.report.flagOverrides.isNotEmpty()) {
                WithTooltip(report.report.flagOverrides.entries.joinToString("\n") { "${it.key} = ${it.value}" }) {
                    Text("${report.report.flagOverrides.size} flag override(s)", fontSize = 12.sp, color = PeekrPalette.info)
                }
            }
            if (report.screenshot != null) SmallButton("Screenshot") { showScreenshot = true }
            SmallButton("Close report", onClick = onClose)
        }
        if (info.note.isNotBlank()) {
            Text("“${info.note}”", fontSize = 13.sp, color = colors.onSurface, modifier = Modifier.padding(top = 4.dp))
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
    if (showScreenshot && report.screenshot != null) {
        val bitmap = remember(report) { SkiaImage.makeFromEncoded(report.screenshot).toComposeImageBitmap() }
        AlertDialog(
            onDismissRequest = { showScreenshot = false },
            confirmButton = { TextButton(onClick = { showScreenshot = false }) { Text("Close") } },
            title = { Text("Screen when the report was saved") },
            text = { Image(bitmap, contentDescription = "Screenshot", modifier = Modifier.heightIn(max = 640.dp)) },
        )
    }
}
