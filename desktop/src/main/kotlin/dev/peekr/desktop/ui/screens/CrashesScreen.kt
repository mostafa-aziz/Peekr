package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.SplitPane
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.formatDateTime
import dev.peekr.protocol.CrashKind
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.CrashReport
import dev.peekr.protocol.Methods
import dev.peekr.protocol.Plugins
import kotlinx.coroutines.launch

@Composable
fun CrashesScreen(conn: AppConnection) {
    val scope = rememberCoroutineScope()
    var crashes by remember { mutableStateOf<List<CrashReport>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun refresh() = scope.launch {
        runCatching { conn.call<CrashList>(Plugins.CRASHES, Methods.CRASHES_LIST) }
            .onSuccess { crashes = it.crashes; error = null }
            .onFailure { error = it.message }
    }

    LaunchedEffect(Unit) { refresh() }
    val selected = crashes.firstOrNull { it.id == selectedId } ?: crashes.firstOrNull()

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Crashes", fontWeight = FontWeight.SemiBold)
            Text(
                "Recorded when the app dies; shown after it restarts. ANRs & native crashes need API 30+.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            SmallButton("Refresh") { refresh() }
            SmallButton("Clear") {
                scope.launch {
                    runCatching { conn.request(Plugins.CRASHES, Methods.CRASHES_CLEAR) }.onFailure { error = it.message }
                    refresh()
                }
            }
        }
        error?.let { ErrorText(it) }
        if (crashes.isEmpty()) {
            EmptyState("No crashes recorded", "Nice.")
            return@Column
        }
        SplitPane(
            leftWidthFraction = 0.35f,
            left = {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(crashes, key = { it.id }) { crash ->
                        CrashRow(crash, crash.id == selected?.id) { selectedId = crash.id }
                    }
                }
            },
            right = {
                val crash = selected ?: return@SplitPane
                SelectionContainer {
                    Column(
                        Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        Text(crash.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = PeekrPalette.danger)
                        Text(
                            "${formatDateTime(crash.timestamp)} · ${crash.kind.label()}" + (crash.threadName?.let { " · $it" } ?: ""),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                        )
                        StackTrace(crash.stackTrace, conn.hello.value?.packageName)
                    }
                }
            },
        )
    }
}

@Composable
private fun CrashRow(crash: CrashReport, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(if (selected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    crash.kind.label(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (crash.kind == CrashKind.ANR) PeekrPalette.warning else PeekrPalette.danger,
                )
                Spacer(Modifier.weight(1f))
                Text(formatDateTime(crash.timestamp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(crash.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Frames from the app's own package stand out; framework frames are dimmed. */
@Composable
private fun StackTrace(trace: String, appPackage: String?) {
    val normal = MaterialTheme.colorScheme.onSurface
    val text = remember(trace, appPackage) {
        buildAnnotatedString {
            trace.lines().forEachIndexed { i, line ->
                if (i > 0) append('\n')
                val trimmed = line.trimStart()
                val isFrame = trimmed.startsWith("at ")
                val color = when {
                    !isFrame -> normal
                    appPackage != null && trimmed.removePrefix("at ").startsWith(appPackage) -> PeekrPalette.warning
                    else -> PeekrPalette.muted
                }
                withStyle(SpanStyle(color = color)) { append(line) }
            }
        }
    }
    Text(text, fontFamily = Mono, fontSize = 12.sp, softWrap = false)
}

private fun CrashKind.label() = when (this) {
    CrashKind.JAVA_CRASH -> "CRASH"
    CrashKind.NATIVE_CRASH -> "NATIVE"
    CrashKind.ANR -> "ANR"
}
