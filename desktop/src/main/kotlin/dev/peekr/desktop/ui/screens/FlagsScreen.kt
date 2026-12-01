package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.SimulatorAppSession
import dev.peekr.desktop.flags.FlagDefinitionStore
import dev.peekr.desktop.flags.FlagImport
import dev.peekr.desktop.flags.FlagOverrides
import dev.peekr.desktop.flags.FlagRow
import dev.peekr.desktop.flags.FlagSnippets
import dev.peekr.desktop.flags.mergeFlags
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SearchField
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
fun FlagsScreen(target: AppTarget) {
    val scope = rememberCoroutineScope()
    val overrides = remember(target.key) { FlagOverrides(target) }
    var rows by remember { mutableStateOf<List<FlagRow>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val imported = FlagDefinitionStore.load(target.packageName)
        val discovered = overrides.discovered()
        rows = mergeFlags(imported, discovered, overrides.current())
        loaded = true
    }

    fun act(done: String? = null, action: suspend () -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { action(); reload() } }
            .onSuccess { error = null; message = done }
            .onFailure { error = it.message; message = null }
        busy = false
    }

    fun import() {
        val dialog = FileDialog(null as Frame?, "Import feature flags (JSON or Firebase Remote Config template)", FileDialog.LOAD).apply {
            setFilenameFilter { _, name -> name.endsWith(".json", ignoreCase = true) }
            isVisible = true
        }
        val file = dialog.file?.let { File(dialog.directory, it) } ?: return
        act("Imported flags from ${file.name}") {
            val flags = FlagImport.parse(file.readText())
            FlagDefinitionStore.import(target.packageName, flags)
        }
    }

    LaunchedEffect(target.key) { act { } }

    val filtered = rows.filter {
        query.isBlank() || it.definition.key.contains(query, true) || it.definition.description.contains(query, true) || it.definition.group.contains(query, true)
    }
    val overriddenCount = rows.count { it.override != null }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            SearchField(query, { query = it }, "Filter flags", Modifier.width(260.dp))
            if (overriddenCount > 0) Text("$overriddenCount overridden", fontSize = 12.sp, color = PeekrPalette.warning)
            if (busy) Text("Applying…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            WithTooltip("A Peekr flags JSON file, a plain {\"flag\": default} map, or a Firebase Remote Config template") {
                SmallButton("Import JSON / Firebase…", enabled = !busy) { import() }
            }
            SmallButton("Reset all", enabled = !busy && overriddenCount > 0) {
                act("All overrides removed") { rows.filter { it.override != null }.forEach { overrides.clear(it.definition.key) } }
            }
            SmallButton("Refresh", enabled = !busy) { act { } }
        }
        error?.let { ErrorText(it) }
        val note = target.prefEditNote
        (message ?: note)?.let {
            Text(it, fontSize = 12.sp, color = if (message != null) PeekrPalette.success else PeekrPalette.warning, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }

        when {
            !loaded -> Unit
            rows.isEmpty() -> FlagsHelp(target)
            else -> LazyColumn(Modifier.fillMaxSize()) {
                var lastGroup: String? = null
                filtered.forEach { row ->
                    val group = row.definition.group
                    if (group != lastGroup) {
                        lastGroup = group
                        item(key = "group:$group") {
                            SectionLabel(group.ifEmpty { "Flags" }, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp))
                        }
                    }
                    item(key = row.definition.key) {
                        FlagRowView(row, enabled = !busy, onSet = { value -> act { overrides.set(row.definition, value) } }, onClear = { act { overrides.clear(row.definition.key) } })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlagRowView(row: FlagRow, enabled: Boolean, onSet: (String) -> Unit, onClear: () -> Unit) {
    val def = row.definition
    val overridden = row.override != null
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(def.key, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(def.type.name.lowercase(), fontSize = 11.sp, color = PeekrPalette.muted)
                if (overridden) {
                    Text(
                        "OVERRIDDEN",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = PeekrPalette.warning,
                        modifier = Modifier.border(1.dp, PeekrPalette.warning, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            val details = listOfNotNull(
                def.description.takeIf { it.isNotBlank() },
                "default: ${def.defaultValue ?: "set by the app"}",
                "seen in the app".takeIf { row.discovered },
            ).joinToString(" · ")
            Text(details, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        when (def.type) {
            FlagType.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("App default", selected = !overridden) { if (enabled && overridden) onClear() }
                Pill("On", selected = row.override == "true", color = PeekrPalette.success) { if (enabled) onSet("true") }
                Pill("Off", selected = row.override == "false", color = PeekrPalette.danger) { if (enabled) onSet("false") }
            }
            else -> ValueEditor(row, enabled, onSet, onClear)
        }
    }
}

@Composable
private fun ValueEditor(row: FlagRow, enabled: Boolean, onSet: (String) -> Unit, onClear: () -> Unit) {
    var text by remember(row.override) { mutableStateOf(row.override ?: "") }
    val valid = row.definition.type != FlagType.NUMBER || text.isBlank() || text.trim().toDoubleOrNull() != null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactTextField(text, { text = it }, row.definition.defaultValue ?: "override", Modifier.width(240.dp), mono = true)
        SmallButton("Set", enabled = enabled && valid && text.isNotBlank() && text != row.override) { onSet(text) }
        if (row.override != null) SmallButton("Clear", enabled = enabled) { onClear() }
        if (!valid) Text("Not a number", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun FlagsHelp(target: AppTarget) {
    val colors = MaterialTheme.colorScheme
    val ios = target is SimulatorAppSession
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("No feature flags yet", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Text(
            buildString {
                append("Import a flags JSON file or a Firebase Remote Config template with the button above")
                if (target is AppConnection) append(", or read flags through PeekrFlags in the app and they'll appear here automatically")
                append(". To make overrides take effect, the app checks Peekr first:")
            },
            fontSize = 13.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 760.dp),
        )
        SelectionContainer {
            Text(
                if (ios) FlagSnippets.IOS else FlagSnippets.ANDROID,
                fontFamily = Mono,
                fontSize = 12.sp,
                modifier = Modifier.widthIn(max = 900.dp).clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant)
                    .horizontalScroll(rememberScrollState()).padding(14.dp),
            )
        }
        Text(
            "A flags file can be as simple as {\"new_checkout\": false, \"max_items\": 20}. See the README for the full format.",
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
        )
    }
}
