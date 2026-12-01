package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SearchField
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.LogLevel

@Composable
fun LogsScreen(conn: AppConnection) {
    val logs by conn.logs.collectAsState()
    var query by remember { mutableStateOf("") }
    var minLevel by remember { mutableStateOf(LogLevel.VERBOSE) }
    var follow by remember { mutableStateOf(true) }

    val filtered = remember(logs, query, minLevel) {
        logs.filter { entry ->
            entry.level >= minLevel &&
                (query.isBlank() || entry.tag.contains(query, true) || entry.message.contains(query, true))
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(filtered.size, follow) {
        if (follow && filtered.isNotEmpty()) listState.scrollToItem(filtered.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            SearchField(query, { query = it }, "Filter by tag or message", Modifier.width(320.dp))
            Text("Level", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // A threshold, like logcat: picking "Warn" shows Warn, Error and Assert, so those stay highlighted.
            LogLevel.entries.forEach { level ->
                WithTooltip(
                    if (level == LogLevel.ASSERT) "Show only Assert (wtf) logs"
                    else "Show ${level.label()} and above",
                ) {
                    Pill(level.label(), selected = level >= minLevel, color = PeekrPalette.level(level)) {
                        minLevel = level
                    }
                }
            }
            WithTooltip("Auto-scroll to the newest log line") {
                Pill("Follow", selected = follow) { follow = !follow }
            }
            Spacer(Modifier.weight(1f))
            Text("${filtered.size} / ${logs.size}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SmallButton("Clear") { conn.clearLogs() }
        }
        if (filtered.isEmpty()) {
            EmptyState(
                if (logs.isEmpty()) "No logs yet" else "No logs match the filter",
                if (logs.isEmpty()) "Anything the app writes to logcat shows up here." else null,
            )
        } else {
            SelectionContainer {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(filtered) { LogRow(it) }
                }
            }
        }
    }
}

private fun LogLevel.label() = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun LogRow(entry: LogEntry) {
    val color = PeekrPalette.level(entry.level)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp)) {
        Text(entry.time, fontFamily = Mono, fontSize = 12.sp, color = PeekrPalette.muted, modifier = Modifier.width(150.dp))
        Text(
            entry.level.name.first().toString(),
            fontFamily = Mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.width(20.dp),
        )
        Text(
            entry.tag,
            fontFamily = Mono,
            fontSize = 12.sp,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(200.dp).padding(end = 8.dp),
        )
        Text(
            entry.message,
            fontFamily = Mono,
            fontSize = 12.sp,
            color = if (entry.level >= LogLevel.WARN) color else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}
