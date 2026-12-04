package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppFile
import dev.peekr.desktop.connection.AppFiles
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.desktop.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files

private const val PREVIEW_BYTES = 256 * 1024
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic")

/** What a file looks like in the preview pane. */
private sealed interface Preview {
    data class Text(val text: String, val truncated: Boolean) : Preview
    data class Picture(val image: ImageBitmap) : Preview
    data object Database : Preview
    data class Binary(val size: Long) : Preview
}

/** The app's private data folder: browse it, preview files, and download, upload or delete them. */
@Composable
fun FilesScreen(files: AppFiles?) {
    if (files == null) {
        EmptyState("Not available", "Browsing an app's files needs adb (Android) or Xcode's simctl (iOS Simulator).")
        return
    }
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<AppFile>?>(null) }
    var selected by remember { mutableStateOf<AppFile?>(null) }
    var preview by remember { mutableStateOf<Preview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<AppFile?>(null) }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(dir, refresh) {
        runCatching { withContext(Dispatchers.IO) { files.list(dir) } }
            .onSuccess { entries = it; error = null; if (selected != null && it.none { e -> e.path == selected?.path }) selected = null }
            .onFailure { entries = emptyList(); error = it.message }
    }
    LaunchedEffect(selected) {
        val file = selected
        preview = null
        if (file == null || file.isDirectory) return@LaunchedEffect
        preview = runCatching { withContext(Dispatchers.IO) { makePreview(files, file) } }.getOrElse { Preview.Binary(file.size) }
    }

    fun act(done: String, action: suspend () -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { action() } }
            .onSuccess { message = done; error = null }
            .onFailure { error = it.message; message = null }
        busy = false
        refresh++
    }

    confirmDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete ${file.name}?") },
            text = {
                Text(
                    if (file.isDirectory) "This deletes the folder and everything in it, from the app's data. It can't be undone."
                    else "This deletes the file from the app's data. It can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    selected = null
                    act("Deleted ${file.name}") { files.delete(file.path) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Breadcrumb(files.rootLabel, dir) { dir = it; selected = null }
            Spacer(Modifier.weight(1f))
            if (busy) Text("Working…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            WithTooltip("Copy a file from this computer into the current folder") {
                SmallButton("Upload…", enabled = !busy) {
                    val dialog = FileDialog(null as Frame?, "Upload a file into ${dir.ifEmpty { "the app's data folder" }}", FileDialog.LOAD).apply { isVisible = true }
                    val file = dialog.file?.let { File(dialog.directory, it) } ?: return@SmallButton
                    act("Uploaded ${file.name}") { files.upload(file, dir) }
                }
            }
            SmallButton("Refresh") { refresh++ }
        }
        error?.let { ErrorText(it) }
        message?.let { Text(it, fontSize = 13.sp, color = PeekrPalette.success, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
        Row(Modifier.fillMaxSize()) {
            val list = entries
            Column(Modifier.weight(0.5f).fillMaxHeight()) {
                when {
                    list == null -> EmptyState("Reading files…")
                    list.isEmpty() && error == null -> EmptyState("This folder is empty")
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        if (dir.isNotEmpty()) item(key = "..") {
                            FileRow("..", "Up one folder", true, false) { dir = dir.substringBeforeLast('/', ""); selected = null }
                        }
                        items(list, key = { it.path }) { f ->
                            val details = if (f.isDirectory) f.modified.orEmpty() else listOfNotNull(formatBytes(f.size), f.modified).joinToString("  ·  ")
                            FileRow(f.name + (f.linkTarget?.let { " → $it" } ?: ""), details, f.isDirectory, f.path == selected?.path) {
                                if (f.isDirectory) { dir = f.path; selected = null } else selected = f
                            }
                        }
                    }
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.weight(0.5f).fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val file = selected
                if (file == null) {
                    Text("Select a file", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "These are the app's private files, the ones only the app itself can read: databases, " +
                            "preferences, caches and anything it saves. Click a folder to open it.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    return@Column
                }
                Text(file.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(formatBytes(file.size), file.modified, file.path).joinToString("  ·  "), fontSize = 12.sp, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("Open", enabled = !busy) {
                        act("Opened ${file.name}") {
                            val tmp = File(Files.createTempDirectory("peekr-open").toFile(), file.name)
                            files.download(file.path, tmp)
                            Desktop.getDesktop().open(tmp)
                        }
                    }
                    SmallButton("Download…", enabled = !busy) {
                        val dialog = FileDialog(null as Frame?, "Save ${file.name}", FileDialog.SAVE).apply { this.file = file.name; isVisible = true }
                        val dest = dialog.file?.let { File(dialog.directory, it) } ?: return@SmallButton
                        act("Saved to ${dest.absolutePath}") { files.download(file.path, dest) }
                    }
                    SmallButton("Delete…", enabled = !busy) { confirmDelete = file }
                }
                when (val p = preview) {
                    null -> Text("Loading preview…", fontSize = 12.sp, color = PeekrPalette.muted)
                    is Preview.Text -> {
                        if (p.truncated) Text("Showing the first ${formatBytes(PREVIEW_BYTES.toLong())}. Download it to see everything.", fontSize = 12.sp, color = PeekrPalette.muted)
                        SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                            Text(p.text, fontSize = 12.sp, fontFamily = Mono)
                        }
                    }
                    is Preview.Picture -> Image(p.image, contentDescription = file.name, modifier = Modifier.heightIn(max = 520.dp))
                    Preview.Database -> Text("A SQLite database. Open the Database screen to browse its tables and run queries.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    is Preview.Binary -> Text("No preview for this kind of file. Use Open or Download.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** "/data/data/app › files › peekr", each part clickable. */
@Composable
private fun Breadcrumb(rootLabel: String, dir: String, onNavigate: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Crumb(rootLabel, dir.isEmpty()) { onNavigate("") }
        val parts = if (dir.isEmpty()) emptyList() else dir.split('/')
        parts.forEachIndexed { i, part ->
            Text("›", fontSize = 13.sp, color = PeekrPalette.muted)
            Crumb(part, i == parts.lastIndex) { onNavigate(parts.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun Crumb(text: String, current: Boolean, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 13.sp,
        fontFamily = Mono,
        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
        color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 320.dp).clickable(enabled = !current, onClick = onClick),
    )
}

@Composable
private fun FileRow(name: String, details: String, isDirectory: Boolean, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(if (isDirectory) "▸" else "·", fontSize = 13.sp, color = if (isDirectory) PeekrPalette.info else PeekrPalette.muted, modifier = Modifier.width(10.dp))
        Text(name, fontSize = 13.sp, fontFamily = Mono, fontWeight = if (isDirectory) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(details, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

private fun makePreview(files: AppFiles, file: AppFile): Preview {
    val ext = file.name.substringAfterLast('.', "").lowercase()
    val bytes = files.read(file.path, if (ext in IMAGE_EXTENSIONS) 20 * 1024 * 1024 else PREVIEW_BYTES)
    if (bytes.size >= 16 && String(bytes, 0, 16, Charsets.ISO_8859_1) == "SQLite format 3\u0000") return Preview.Database
    if (ext in IMAGE_EXTENSIONS) {
        runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()?.let { return Preview.Picture(it) }
    }
    // Text if it reads as UTF-8 with no control characters (besides tabs and line breaks). A preview cut
    // mid-character leaves a stray replacement character at the end, so allow a few of those.
    val text = String(bytes, Charsets.UTF_8)
    if (text.count { it == '�' } <= 3 && text.none { it < ' ' && it != '\n' && it != '\r' && it != '\t' }) {
        return Preview.Text(text, truncated = bytes.size >= PREVIEW_BYTES)
    }
    return Preview.Binary(file.size)
}
