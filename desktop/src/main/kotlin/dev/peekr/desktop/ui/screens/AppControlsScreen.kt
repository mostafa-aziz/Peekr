package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppActions
import dev.peekr.desktop.connection.AppPermission
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.PeekrSwitch
import dev.peekr.desktop.ui.ReportActions
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppControlsScreen(target: AppTarget, actions: AppActions?, reports: ReportActions? = null) {
    val title by target.title.collectAsState()
    if (actions == null) {
        EmptyState("Not available", "App controls need adb (Android) or Xcode's simctl (iOS Simulator).")
        return
    }
    val scope = rememberCoroutineScope()
    var permissions by remember { mutableStateOf<List<AppPermission>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    // null = not installed / not read yet.
    var screenReaderOn by remember { mutableStateOf<Boolean?>(null) }

    fun readScreenReader() = scope.launch {
        screenReaderOn = runCatching { withContext(Dispatchers.IO) { actions.screenReaderOn() } }.getOrNull()
    }

    // "" = follows the device; null = not read yet or unsupported.
    var language by remember { mutableStateOf<String?>(null) }
    var languageProblem by remember { mutableStateOf<String?>(null) }

    fun readLanguage() = scope.launch {
        runCatching { withContext(Dispatchers.IO) { actions.appLanguage() } }
            .onSuccess { language = it.orEmpty(); languageProblem = null }
            .onFailure { language = null; languageProblem = it.message }
    }

    fun run(done: String, action: AppActions.() -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { actions.action(); actions.permissions() } }
            .onSuccess { permissions = it; error = null; message = done }
            .onFailure { error = it.message; message = null }
        busy = false
    }

    LaunchedEffect(target.key) {
        runCatching { withContext(Dispatchers.IO) { actions.permissions() } }.onSuccess { permissions = it }.onFailure { error = it.message }
        readLanguage()
        readScreenReader()
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all data for $title?") },
            text = { Text("This deletes the app's databases, preferences and files, as if it was just installed. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    run("Cleared all data for $title") { clearData() }
                }) { Text("Clear data", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("App controls", fontWeight = FontWeight.SemiBold)
            Text("${target.packageName} · ${target.subtitle.value}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (busy) Text("Working…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let { ErrorText(it) }
        message?.let { Text(it, color = PeekrPalette.success, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Card("App") {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallButton("Restart", enabled = !busy) { run("Restarted $title") { restart() } }
                    SmallButton("Stop", enabled = !busy) { run("Stopped $title") { stop() } }
                    SmallButton("Clear data…", enabled = !busy) { confirmClear = true }
                }
            }

            Card("Language") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(actions.languageNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (languageProblem != null) {
                        Text(languageProblem!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Device language", selected = language == "") {
                                if (!busy) run("$title follows the device language again") { setAppLanguage(null) }.invokeOnCompletion { readLanguage() }
                            }
                            actions.languages.forEach { (tag, label) ->
                                Pill(label, selected = language.equals(tag, ignoreCase = true)) {
                                    if (!busy) run("$title is now in $label") { setAppLanguage(tag) }.invokeOnCompletion { readLanguage() }
                                }
                            }
                        }
                    }
                }
            }

            Card("Screen reader") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val reader = actions.screenReader
                    if (reader != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(reader, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            when (val on = screenReaderOn) {
                                null -> Text("Not installed", fontSize = 12.sp, color = PeekrPalette.muted)
                                else -> PeekrSwitch(checked = on, enabled = !busy, onCheckedChange = { value ->
                                    run(if (value) "$reader is on" else "$reader is off") { setScreenReader(value) }
                                        .invokeOnCompletion { readScreenReader() }
                                })
                            }
                        }
                    }
                    Text(actions.screenReaderNote, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (reader != null && screenReaderOn == null) {
                        Text(
                            "$reader isn't installed on this device. Emulator images with Google Play include it; " +
                                "on a phone, install \"Android Accessibility Suite\" from the Play Store.",
                            fontSize = 12.sp,
                            color = PeekrPalette.warning,
                        )
                    }
                    if (screenReaderOn == true) {
                        Text(
                            "$reader is on for the whole device. Turn it off here when you're done.",
                            fontSize = 12.sp,
                            color = PeekrPalette.warning,
                        )
                    }
                }
            }

            if (reports != null) {
                Card("Bug report") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Save $title's logs, network calls, crashes, preferences, flag overrides and a screenshot to one " +
                                ".peekr file to attach to a ticket, or open one someone sent you.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        var openProblem by remember { mutableStateOf<String?>(null) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("Save bug report…") { reports.save(target) }
                            SmallButton("Open report…") { openProblem = reports.open() }
                        }
                        openProblem?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            if (actions.canSendPush) {
                Card("Push notification") {
                    PushComposer(enabled = !busy) { payload -> actions.sendPush(payload) }
                }
            }

            Card("Permissions") {
                if (permissions.isEmpty()) {
                    Text("This app doesn't request any runtime permissions.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                }
                permissions.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.label, fontSize = 14.sp)
                            Text(p.id, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when (p.granted) {
                            true -> Text("Granted", fontSize = 12.sp, color = PeekrPalette.success, modifier = Modifier.padding(end = 12.dp))
                            false -> Text("Denied", fontSize = 12.sp, color = PeekrPalette.muted, modifier = Modifier.padding(end = 12.dp))
                            null -> Unit
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (p.granted != true) SmallButton("Grant", enabled = !busy) { run("Granted ${p.label}") { setPermission(p.id, true) } }
                            if (p.granted != false) SmallButton("Revoke", enabled = !busy) { run("Revoked ${p.label}") { setPermission(p.id, false) } }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    actions.permissionsNote?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)) }
                    if (actions.canResetPermissions) SmallButton("Reset all", enabled = !busy) { run("Reset all permissions") { resetPermissions() } }
                }
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 820.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp)),
        ) { content() }
    }
}
