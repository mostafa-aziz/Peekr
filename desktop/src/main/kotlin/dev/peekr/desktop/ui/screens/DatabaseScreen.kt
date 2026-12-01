package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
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
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.SplitPane
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.formatBytes
import dev.peekr.protocol.DatabaseInfo
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.QueryRequest
import dev.peekr.protocol.QueryResult
import kotlinx.coroutines.launch

@Composable
fun DatabaseScreen(conn: AppTarget) {
    val scope = rememberCoroutineScope()
    var databases by remember { mutableStateOf<List<DatabaseInfo>>(emptyList()) }
    var selectedDb by remember { mutableStateOf<String?>(null) }
    var sql by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<QueryResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }

    fun refresh() = scope.launch {
        runCatching { conn.listDatabases() }
            .onSuccess { list ->
                databases = list.databases
                if (selectedDb == null || list.databases.none { it.name == selectedDb }) selectedDb = list.databases.firstOrNull()?.name
            }
            .onFailure { error = it.message }
    }

    fun run(query: String) {
        val db = selectedDb ?: return
        scope.launch {
            running = true
            error = null
            runCatching {
                conn.query(db, query)
            }.onSuccess { result = it }
                .onFailure { error = it.message; result = null }
            running = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Database", fontWeight = FontWeight.SemiBold)
            if (!conn.canWriteDatabase) {
                Text("Read-only: without the Peekr SDK, Peekr reads a fresh copy of the database for each query",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            SmallButton("Refresh") { refresh() }
        }
        SplitPane(
            leftWidthFraction = 0.22f,
            left = {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    if (databases.isEmpty()) {
                        Text("No databases", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                    }
                    databases.forEach { db ->
                        val isSelected = db.name == selectedDb
                        Column(
                            Modifier.fillMaxWidth()
                                .background(if (isSelected) PeekrPalette.selection else Color.Transparent)
                                .clickable { selectedDb = db.name }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(db.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${db.tables.size} tables · ${formatBytes(db.sizeBytes)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isSelected) {
                            // Your tables first; SQLite/Room bookkeeping tables after, dimmed.
                            db.tables.sortedBy { isInternalTable(it) }.forEach { table ->
                                Text(
                                    table,
                                    fontSize = 13.sp,
                                    fontFamily = Mono,
                                    color = if (isInternalTable(table)) PeekrPalette.muted else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            sql = "SELECT * FROM \"$table\" LIMIT 500"
                                            run(sql)
                                        }
                                        .padding(start = 24.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                                )
                            }
                        }
                    }
                }
            },
            right = {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactTextField(
                            sql,
                            { sql = it },
                            if (conn.canWriteDatabase) "SELECT * FROM my_table   (writes like UPDATE/DELETE are allowed)" else "SELECT * FROM my_table",
                            Modifier.fillMaxWidth().heightIn(min = 72.dp),
                            singleLine = false,
                            mono = true,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SmallButton(if (running) "Running…" else "Run", enabled = !running && selectedDb != null && sql.isNotBlank()) { run(sql) }
                            result?.let { r ->
                                Text(
                                    when {
                                        r.rowsAffected != null -> "${r.rowsAffected} rows affected"
                                        r.truncated -> "${r.rows.size} rows (truncated)"
                                        else -> "${r.rows.size} rows"
                                    },
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    error?.let { ErrorText(it) }
                    val r = result
                    when {
                        r == null && error == null -> EmptyState("Pick a table or run a query")
                        r != null && r.columns.isNotEmpty() -> ResultGrid(r)
                    }
                }
            },
        )
    }
}

private val INTERNAL_TABLES = setOf("android_metadata", "room_master_table")

private fun isInternalTable(name: String) = name in INTERNAL_TABLES || name.startsWith("sqlite_")

@Composable
private fun ResultGrid(result: QueryResult) {
    val cellWidth = 180.dp
    val totalWidth = cellWidth * result.columns.size
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
        Row(Modifier.width(totalWidth).background(colors.surfaceVariant)) {
            result.columns.forEach { column ->
                Text(
                    column,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(cellWidth).padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
        if (result.rows.isEmpty()) {
            SectionLabel("No rows", Modifier.padding(12.dp))
        }
        SelectionContainer {
            LazyColumn(Modifier.width(totalWidth).fillMaxHeight()) {
                itemsIndexed(result.rows) { index, row ->
                    Row(Modifier.background(if (index % 2 == 1) colors.surface else Color.Transparent)) {
                        row.forEach { cell ->
                            Text(
                                cell ?: "NULL",
                                fontSize = 12.sp,
                                fontFamily = Mono,
                                fontStyle = if (cell == null) FontStyle.Italic else FontStyle.Normal,
                                color = if (cell == null) PeekrPalette.muted else colors.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(cellWidth).padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
