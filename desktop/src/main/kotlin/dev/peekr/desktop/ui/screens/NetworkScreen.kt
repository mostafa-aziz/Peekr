package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.NetworkCall
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SearchField
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.SplitPane
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.UrlMatch
import dev.peekr.desktop.ui.formatBytes
import dev.peekr.desktop.ui.formatDateTime
import dev.peekr.desktop.ui.formatTime
import dev.peekr.desktop.ui.prettyPrintIfJson
import dev.peekr.protocol.HttpHeader
import dev.peekr.protocol.NetworkRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.net.URI

/** A mock pre-filled from a real call: same method, exact URL, captured status, headers' content type and body. */
private fun mockFrom(call: NetworkCall): MockRule {
    val response = call.response
    val uri = runCatching { URI(call.request.url) }.getOrNull()
    val contentType = response?.headers?.firstOrNull { it.name.equals("Content-Type", true) }?.value ?: "application/json"
    return newMockRule().copy(
        name = "${call.request.method} ${uri?.rawPath ?: call.request.url}",
        method = call.request.method,
        urlPattern = call.request.url,
        match = UrlMatch.EXACT,
        statusCode = response?.code ?: 200,
        headers = listOf(HttpHeader("Content-Type", contentType)),
        body = response?.body?.takeUnless { it.startsWith("<binary") }?.let(::prettyPrintIfJson).orEmpty(),
    )
}

@Composable
fun NetworkScreen(conn: AppConnection, onMock: (MockRule) -> Unit) = NetworkScreen(conn.network, conn, onMock)

/** [live] is null for a bug report: the calls can be browsed, but not replayed, mocked or cleared. */
@Composable
fun NetworkScreen(network: StateFlow<List<NetworkCall>>, live: AppConnection?, onMock: ((MockRule) -> Unit)?) {
    val calls by network.collectAsState()
    var query by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var searchBodies by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val filtered = remember(calls, query, searchBodies) {
        calls.filter { call ->
            query.isBlank() || call.request.url.contains(query, true) || call.request.method.contains(query, true) ||
                (searchBodies && (call.request.body?.contains(query, true) == true || call.response?.body?.contains(query, true) == true))
        }.asReversed()
    }
    val selected = calls.firstOrNull { it.request.id == selectedId }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            SearchField(query, { query = it }, if (searchBodies) "Filter by URL, method or body text" else "Filter by URL or method", Modifier.width(360.dp))
            WithTooltip("Also match request and response bodies") {
                Pill("Search bodies", selected = searchBodies) { searchBodies = !searchBodies }
            }
            notice?.let { Text(it, fontSize = 12.sp, color = PeekrPalette.success) }
            Spacer(Modifier.weight(1f))
            Text("${filtered.size} requests", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (live != null) SmallButton("Clear") {
                live.clearNetwork()
                selectedId = null
            }
        }
        if (calls.isEmpty()) {
            if (live == null) EmptyState("No requests in this report", "Network calls are only captured in apps with the Peekr SDK.")
            else EmptyState("No requests yet", "Add PeekrInterceptor() to your OkHttpClient to capture traffic.")
            return@Column
        }
        SplitPane(
            leftWidthFraction = 0.5f,
            left = {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(filtered, key = { it.request.id }) { call ->
                        CallRow(call, call.request.id == selectedId) { selectedId = call.request.id }
                    }
                }
            },
            right = {
                if (selected == null) {
                    EmptyState("Select a request")
                } else {
                    CallDetail(
                        call = selected,
                        onMock = onMock?.let { mock -> { mock(mockFrom(selected)) } },
                        onCopyCurl = {
                            copyToClipboard(toCurl(selected.request))
                            notice = "Copied as cURL"
                        },
                        onReplay = live?.let { conn -> {
                            scope.launch {
                                notice = runCatching { conn.replay(selected.request.id) }
                                    .fold({ "Replayed: it appears at the top of the list" }, { "Replay failed: ${it.message}" })
                            }
                        } },
                    )
                }
            },
        )
    }
}

@Composable
private fun CallRow(call: NetworkCall, selected: Boolean, onClick: () -> Unit) {
    val response = call.response
    val uri = runCatching { URI(call.request.url) }.getOrNull()
    val statusText = when {
        response == null -> "…"
        response.error != null -> "ERR"
        else -> response.code.toString()
    }
    val statusColor = if (response?.error != null) PeekrPalette.danger else PeekrPalette.status(response?.code)

    Column(
        Modifier
            .fillMaxWidth()
            .background(if (selected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(statusText, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = statusColor, modifier = Modifier.width(44.dp))
            Text(call.request.method, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(64.dp))
            if (response?.mockRuleId != null) {
                Text(
                    "MOCK",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = PeekrPalette.warning,
                    modifier = Modifier.padding(end = 8.dp)
                        .border(1.dp, PeekrPalette.warning, RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    (uri?.rawPath ?: call.request.url).ifEmpty { "/" } + (uri?.rawQuery?.let { "?$it" } ?: ""),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(uri?.host ?: "", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(90.dp)) {
                Text(response?.let { "${it.durationMs} ms" } ?: "pending", fontSize = 12.sp, fontFamily = Mono)
                Text(
                    response?.let { formatBytes(it.bodySize) } ?: formatTime(call.request.timestamp),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun CallDetail(call: NetworkCall, onMock: (() -> Unit)?, onCopyCurl: () -> Unit, onReplay: (() -> Unit)?) {
    var tab by remember { mutableStateOf(0) }
    val request = call.request
    val response = call.response

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("Overview", tab == 0) { tab = 0 }
            Pill("Request", tab == 1) { tab = 1 }
            Pill("Response", tab == 2) { tab = 2 }
            Spacer(Modifier.weight(1f))
            if (onReplay != null) WithTooltip("Send this request again from the app, through its own OkHttpClient") {
                SmallButton("Replay", onClick = onReplay)
            }
            WithTooltip("Copy as a cURL command (redacted headers need their real values)") {
                SmallButton("Copy as cURL", onClick = onCopyCurl)
            }
            if (onMock != null) WithTooltip("Create a mock pre-filled with this response") {
                SmallButton("Mock this", onClick = onMock)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SelectionContainer {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                when (tab) {
                    0 -> {
                        KeyValues(
                            listOfNotNull(
                                "URL" to request.url,
                                "Method" to request.method,
                                "Status" to (response?.error ?: response?.let { "${it.code} ${it.message.orEmpty()}" } ?: "Pending"),
                                response?.mockRuleId?.let { "Served by" to "Peekr mock (no network call made)" },
                                response?.protocol?.let { "Protocol" to it },
                                "Started" to formatDateTime(request.timestamp),
                                response?.let { "Duration" to "${it.durationMs} ms" },
                                "Request size" to if (request.body == null) "—" else formatBytes(request.bodySize),
                                response?.let { "Response size" to formatBytes(it.bodySize) },
                            ),
                        )
                    }
                    1 -> {
                        Headers(request.headers)
                        Body(request.body, request.bodyTruncated)
                    }
                    else -> if (response == null) {
                        Text("Waiting for response…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        if (response.error != null) {
                            Text(response.error!!, color = PeekrPalette.danger, fontFamily = Mono, fontSize = 13.sp)
                        }
                        Headers(response.headers)
                        Body(response.body, response.bodyTruncated)
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyValues(items: List<Pair<String, String>>, keyWidth: androidx.compose.ui.unit.Dp = 130.dp) {
    items.forEach { (k, v) ->
        Row(Modifier.padding(vertical = 3.dp)) {
            Text(k, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(keyWidth).padding(end = 12.dp))
            Text(v, fontSize = 13.sp, fontFamily = Mono, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Headers(headers: List<HttpHeader>) {
    SectionLabel("Headers", Modifier.padding(bottom = 6.dp))
    if (headers.isEmpty()) Text("None", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // Wide enough for names like access-control-allow-credentials on one line.
    KeyValues(headers.map { it.name to it.value }, keyWidth = 250.dp)
}

@Composable
private fun Body(body: String?, truncated: Boolean) {
    SectionLabel("Body" + if (truncated) " (truncated)" else "", Modifier.padding(top = 18.dp, bottom = 6.dp))
    val text = remember(body) { body?.let(::prettyPrintIfJson) }
    Text(
        text ?: "Empty",
        fontFamily = Mono,
        fontSize = 12.sp,
        color = if (text == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/** A runnable cURL command for [request]. Redacted headers (██) are marked so they're easy to spot. */
internal fun toCurl(request: NetworkRequest): String = buildString {
    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    val newline = " \\\n  "
    if (request.headers.any { it.value == "██" }) append("# Fill in the redacted (██) header values before running\n")
    append("curl")
    if (request.method != "GET" || request.body != null) append(" -X ${request.method}")
    append(" ").append(quote(request.url))
    request.headers.forEach { append(newline).append("-H ").append(quote("${it.name}: ${it.value}")) }
    val body = request.body
    if (body != null && !(body.startsWith("<") && body.endsWith(">"))) append(newline).append("--data-raw ").append(quote(body))
}

private fun copyToClipboard(text: String) {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
}
