package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.PeekrSwitch
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.SplitPane
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.prettyPrintIfJson
import dev.peekr.protocol.HttpHeader
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.UrlMatch
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID

private val METHODS = listOf(null, "GET", "POST", "PUT", "PATCH", "DELETE")
private val QUICK_STATUS = listOf(200, 201, 204, 400, 401, 404, 500, 503)

fun newMockRule() = MockRule(id = UUID.randomUUID().toString(), urlPattern = "", body = "{\n  \n}")

@Composable
fun MocksScreen(conn: AppConnection) {
    val rules by conn.mocks.collectAsState()
    val conditions by conn.conditions.collectAsState()
    val calls by conn.network.collectAsState()
    val draftFromNetwork by conn.mockDraft.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<MockRule?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save(rule: MockRule) = scope.launch {
        runCatching { conn.saveMock(rule) }
            .onSuccess { error = null; editing = rule }
            .onFailure { error = it.message }
    }

    LaunchedEffect(Unit) { runCatching { conn.refreshMocks() }.onFailure { error = it.message } }
    LaunchedEffect(draftFromNetwork) {
        draftFromNetwork?.let {
            editing = it
            conn.mockDraft.value = null
        }
    }

    val active = rules.count { it.enabled }
    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Mocks", fontWeight = FontWeight.SemiBold)
            Text(
                if (active > 0) "$active active: matching requests get these responses instead of the network"
                else "Serve canned JSON instead of calling the network. Saved on the device.",
                fontSize = 12.sp,
                color = if (active > 0) PeekrPalette.warning else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            SmallButton("New mock") { editing = newMockRule() }
        }
        error?.let { ErrorText(it) }
        NetworkConditionsBar(conditions) { next ->
            scope.launch { runCatching { conn.setConditions(next) }.onSuccess { error = null }.onFailure { error = it.message } }
        }

        SplitPane(
            leftWidthFraction = 0.36f,
            left = {
                if (rules.isEmpty()) {
                    if (editing != null) EmptyState("Not saved yet", "Press \"Create mock\" at the bottom of the editor to start serving it.")
                    else EmptyState("No mocks yet", "Create one, or open a request in Network and press \"Mock this\".")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(rules, key = { it.id }) { rule ->
                            RuleRow(
                                rule = rule,
                                hits = calls.count { it.response?.mockRuleId == rule.id },
                                selected = rule.id == editing?.id,
                                onClick = { editing = rule },
                                onToggle = { save(rule.copy(enabled = it)) },
                            )
                        }
                    }
                }
            },
            right = {
                val rule = editing
                if (rule == null) {
                    EmptyState("Select a mock or create a new one")
                } else {
                    key(rule) {
                        RuleEditor(
                            initial = rule,
                            isNew = rules.none { it.id == rule.id },
                            capturedUrls = calls.map { it.request.method to it.request.url },
                            onSave = { save(it) },
                            onDelete = {
                                scope.launch {
                                    runCatching { conn.deleteMock(rule.id) }
                                        .onSuccess { editing = null }
                                        .onFailure { error = it.message }
                                }
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun RuleRow(rule: MockRule, hits: Int, selected: Boolean, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .background(if (selected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    rule.name.ifBlank { rule.urlPattern.ifBlank { "Untitled" } },
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (rule.enabled) MaterialTheme.colorScheme.onSurface else PeekrPalette.muted,
                )
                Text(
                    "${rule.method ?: "ANY"} · ${rule.match.name.lowercase()} · ${rule.statusCode}" +
                        (if (rule.delayMs > 0) " · ${rule.delayMs} ms" else "") +
                        (if (hits > 0) " · $hits hits" else ""),
                    fontSize = 11.sp,
                    fontFamily = Mono,
                    color = PeekrPalette.status(rule.statusCode).takeIf { rule.enabled } ?: PeekrPalette.muted,
                )
            }
            PeekrSwitch(checked = rule.enabled, onCheckedChange = onToggle)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun RuleEditor(
    initial: MockRule,
    isNew: Boolean,
    capturedUrls: List<Pair<String, String>>,
    onSave: (MockRule) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var method by remember { mutableStateOf(initial.method) }
    var match by remember { mutableStateOf(initial.match) }
    var pattern by remember { mutableStateOf(initial.urlPattern) }
    var status by remember { mutableStateOf(initial.statusCode.toString()) }
    var delay by remember { mutableStateOf(initial.delayMs.toString()) }
    var headers by remember { mutableStateOf(initial.headers.joinToString("\n") { "${it.name}: ${it.value}" }) }
    var body by remember { mutableStateOf(initial.body) }

    val statusCode = status.trim().toIntOrNull()?.takeIf { it in 100..599 }
    val delayMs = delay.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it in 0..120_000 }
    val parsedHeaders = headers.lines().filter { it.isNotBlank() }.map { line ->
        HttpHeader(line.substringBefore(':').trim(), line.substringAfter(':', "").trim())
    }
    val headerProblem = parsedHeaders.firstOrNull { it.name.isEmpty() || !it.name.all { c -> c in '!'..'~' && c != ':' } }
    val isJson = parsedHeaders.any { it.name.equals("Content-Type", true) && it.value.contains("json", true) }
    val jsonError = if (isJson && body.isNotBlank()) {
        runCatching { Json.parseToJsonElement(body) }.exceptionOrNull()?.message?.lineSequence()?.firstOrNull()
    } else null
    val regexError = if (match == UrlMatch.REGEX) runCatching { Regex(pattern) }.exceptionOrNull()?.message else null

    val rule = MockRule(
        id = initial.id,
        name = name.trim(),
        enabled = initial.enabled,
        method = method,
        urlPattern = pattern.trim(),
        match = match,
        statusCode = statusCode ?: 200,
        headers = parsedHeaders,
        body = body,
        delayMs = delayMs ?: 0,
    )
    val matching = capturedUrls.count { (m, url) -> rule.copy(enabled = true).matches(m, url) }
    val canSave = pattern.isNotBlank() && statusCode != null && delayMs != null && headerProblem == null && regexError == null

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Field("Name") { CompactTextField(name, { name = it }, "e.g. Empty todo list", Modifier.fillMaxWidth()) }

        Field("Method") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                METHODS.forEach { m -> Pill(m ?: "Any", selected = method == m) { method = m } }
            }
        }

        Field("URL") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                Pill("Contains", match == UrlMatch.CONTAINS) { match = UrlMatch.CONTAINS }
                Pill("Exact", match == UrlMatch.EXACT) { match = UrlMatch.EXACT }
                Pill("Regex", match == UrlMatch.REGEX) { match = UrlMatch.REGEX }
            }
            CompactTextField(pattern, { pattern = it }, "/todos  or  https://api.example.com/users/1", Modifier.fillMaxWidth(), mono = true)
            Hint(
                regexError?.let { "Invalid regex: $it" }
                    ?: if (pattern.isBlank()) "Required" else "Matches $matching of ${capturedUrls.size} captured requests",
                isError = regexError != null,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Field("Status", Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactTextField(status, { status = it }, "200", Modifier.width(70.dp), mono = true)
                    QUICK_STATUS.forEach { code ->
                        Pill(code.toString(), selected = statusCode == code, color = PeekrPalette.status(code)) { status = code.toString() }
                    }
                }
                if (statusCode == null) Hint("Enter a status between 100 and 599", isError = true)
            }
        }

        Field("Delay (ms)") {
            CompactTextField(delay, { delay = it }, "0", Modifier.width(120.dp), mono = true)
            Hint(if (delayMs == null) "0 to 120000" else "Simulates a slow server", isError = delayMs == null)
        }

        Field("Headers (one per line, Name: value)") {
            CompactTextField(headers, { headers = it }, "Content-Type: application/json", Modifier.fillMaxWidth().heightIn(min = 52.dp), singleLine = false, mono = true)
            headerProblem?.let { Hint("Invalid header name: \"${it.name}\"", isError = true) }
        }

        Field("Body") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                SmallButton("Format JSON", enabled = isJson && jsonError == null && body.isNotBlank()) { body = prettyPrintIfJson(body) }
                Hint(
                    when {
                        jsonError != null -> "Invalid JSON: $jsonError"
                        isJson -> "Valid JSON"
                        else -> "Sent as-is (Content-Type isn't JSON)"
                    },
                    isError = jsonError != null,
                )
            }
            CompactTextField(body, { body = it }, "{ }", Modifier.fillMaxWidth().heightIn(min = 260.dp), singleLine = false, mono = true)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallButton(if (isNew) "Create mock" else "Save", enabled = canSave) { onSave(rule) }
            if (!isNew) SmallButton("Delete", onClick = onDelete)
            if (jsonError != null && canSave) Hint("The body isn't valid JSON; it will be served as typed.", isError = true)
        }
    }
}

@Composable
private fun Field(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier) {
        SectionLabel(label, Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Composable
private fun Hint(text: String, isError: Boolean = false) {
    Text(
        text,
        fontSize = 12.sp,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}
