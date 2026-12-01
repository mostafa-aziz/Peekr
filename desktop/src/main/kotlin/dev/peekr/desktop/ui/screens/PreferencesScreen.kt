package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.PeekrSwitch
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.SplitPane
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefEntry
import dev.peekr.protocol.PrefType
import kotlinx.coroutines.launch

@Composable
fun PreferencesScreen(conn: AppTarget) {
    val files by conn.prefs.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedName by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun refresh() = scope.launch {
        runCatching { conn.refreshPrefs() }.onFailure { error = it.message }
    }

    fun edit(edit: PrefEdit) = scope.launch {
        error = null
        runCatching { conn.editPref(edit) }
            .onFailure { error = it.message }
    }

    LaunchedEffect(Unit) { refresh() }

    val selected = files.firstOrNull { it.name == selectedName } ?: files.firstOrNull()

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Shared preferences", fontWeight = FontWeight.SemiBold)
            Text(
                conn.prefEditNote ?: "Live: changes made by the app appear instantly",
                fontSize = 12.sp,
                color = if (conn.prefEditNote != null) PeekrPalette.warning else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            SmallButton("Refresh") { refresh() }
        }
        error?.let { ErrorText(it) }
        if (files.isEmpty()) {
            EmptyState("No SharedPreferences files", "Files appear once the app writes to SharedPreferences.")
            return@Column
        }
        SplitPane(
            leftWidthFraction = 0.22f,
            left = {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    files.forEach { file ->
                        val isSelected = file.name == selected?.name
                        Column(
                            Modifier.fillMaxWidth()
                                .background(if (isSelected) PeekrPalette.selection else Color.Transparent)
                                .clickable { selectedName = file.name }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(file.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${file.entries.size} keys", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            right = {
                val file = selected ?: return@SplitPane
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        SectionLabel("Key", Modifier.weight(0.3f))
                        SectionLabel("Type", Modifier.width(100.dp))
                        SectionLabel("Value", Modifier.weight(0.7f))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LazyColumn(Modifier.weight(1f)) {
                        items(file.entries, key = { it.key }) { entry ->
                            PrefRow(
                                entry = entry,
                                onSave = { value -> edit(PrefEdit(file.name, entry.key, entry.type, value)) },
                                onDelete = { edit(PrefEdit(file.name, entry.key)) },
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    AddPrefRow { key, type, value -> edit(PrefEdit(file.name, key, type, value)) }
                }
            },
        )
    }
}

@Composable
private fun PrefRow(entry: PrefEntry, onSave: (String) -> Unit, onDelete: () -> Unit) {
    var text by remember(entry.value) { mutableStateOf(entry.value) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(entry.key, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(0.3f).padding(end = 8.dp))
        Text(entry.type.name.lowercase(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(100.dp))
        Row(Modifier.weight(0.7f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (entry.readOnly) {
                Text(
                    entry.value,
                    fontFamily = Mono,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("read-only", fontSize = 11.sp, color = PeekrPalette.muted)
            } else if (entry.type == PrefType.BOOLEAN) {
                PeekrSwitch(checked = entry.value == "true", onCheckedChange = { onSave(it.toString()) })
                Spacer(Modifier.weight(1f))
            } else {
                CompactTextField(text, { text = it }, modifier = Modifier.weight(1f), mono = true)
                if (text != entry.value) SmallButton("Save") { onSave(text) }
            }
            SmallButton("Delete", onClick = onDelete)
        }
    }
}

@Composable
private fun AddPrefRow(onAdd: (String, PrefType, String) -> Unit) {
    var key by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(PrefType.STRING) }
    var value by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactTextField(key, { key = it }, "new key", Modifier.weight(0.3f), mono = true)
        Box {
            SmallButton(type.name.lowercase()) { menuOpen = true }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                PrefType.entries.forEach { t ->
                    DropdownMenuItem(text = { Text(t.name.lowercase()) }, onClick = { type = t; menuOpen = false })
                }
            }
        }
        CompactTextField(
            value,
            { value = it },
            if (type == PrefType.STRING_SET) "[\"a\", \"b\"]" else "value",
            Modifier.weight(0.6f),
            mono = true,
        )
        SmallButton("Add", enabled = key.isNotBlank()) {
            onAdd(key.trim(), type, value)
            key = ""
            value = ""
        }
    }
}
