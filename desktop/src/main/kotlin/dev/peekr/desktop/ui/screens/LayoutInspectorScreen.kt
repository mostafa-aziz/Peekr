package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.A11yIssue
import dev.peekr.desktop.connection.AccessibilityAudit
import dev.peekr.desktop.connection.LayoutSnapshot
import dev.peekr.desktop.connection.LayoutSource
import dev.peekr.desktop.connection.UiNode
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SearchField
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.desktop.ui.formatTime
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage

/**
 * What's on screen right now: the element tree, a screenshot with the elements' bounds, and the
 * details of the selected element (size in px and dp, id, text, state).
 */
@Composable
fun LayoutInspectorScreen(inspector: LayoutSource?, packageName: String, appTitle: String) {
    if (inspector == null) {
        EmptyState("Not available", "The layout inspector reads the screen over adb, which wasn't found.")
        return
    }
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<LayoutSnapshot?>(null) }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var capturing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var hovered by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var allBounds by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(emptySet<String>()) }
    var showIssues by remember { mutableStateOf(false) }

    fun capture() = scope.launch {
        capturing = true
        runCatching { inspector.capture() }
            .onSuccess { s ->
                snapshot = s
                image = s.screenshotPng?.let { runCatching { SkiaImage.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull() }
                error = null
                if (s.nodes.none { it.path == selected }) selected = null
            }
            .onFailure { error = it.message }
        capturing = false
    }
    LaunchedEffect(Unit) { capture() }

    val snap = snapshot
    val issues = remember(snap) { snap?.let { AccessibilityAudit.audit(it, inspector.minTargetDp) }.orEmpty() }
    val selectedNode = snap?.nodes?.firstOrNull { it.path == selected }
    val hoveredNode = snap?.nodes?.firstOrNull { it.path == hovered }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            SearchField(query, { query = it }, "Find by text, id or class", Modifier.width(260.dp))
            WithTooltip("Outline every element on the screenshot") {
                Pill("All bounds", selected = allBounds) { allBounds = !allBounds }
            }
            WithTooltip("Elements without a label, touch targets that are too small, text that may be hard to read") {
                Pill(
                    "Accessibility (${issues.size})",
                    selected = showIssues,
                    color = if (issues.isEmpty()) PeekrPalette.success else PeekrPalette.warning,
                ) { showIssues = !showIssues }
            }
            Spacer(Modifier.weight(1f))
            snap?.let {
                Text(
                    "${it.nodes.size} elements · ${formatTime(it.capturedAt).substringBefore('.')}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            WithTooltip("Read the screen again (takes a few seconds)") {
                SmallButton(if (capturing) "Capturing…" else "Capture", enabled = !capturing) { capture() }
            }
        }
        error?.let { ErrorText(it) }
        val front = snap?.foregroundPackage
        if (snap != null && front != null && front != packageName) {
            Text(
                "Showing $front, the app in front. Bring $appTitle to the front and capture again to inspect it.",
                fontSize = 12.sp,
                color = PeekrPalette.warning,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (snap == null) {
            EmptyState(if (capturing) "Reading the screen…" else "Nothing captured yet", "Press Capture to read what's on screen.")
            return@Column
        }
        Row(Modifier.fillMaxSize()) {
            if (showIssues) {
                IssueList(issues, selected, inspector.unit, onSelect = { selected = it }, onHover = { hovered = it }, Modifier.weight(0.34f).fillMaxHeight())
            } else {
                ElementTree(
                    snap.root, selected, query, collapsed,
                    onSelect = { selected = it }, onHover = { hovered = it },
                    onToggle = { path -> collapsed = if (path in collapsed) collapsed - path else collapsed + path },
                    modifier = Modifier.weight(0.34f).fillMaxHeight(),
                )
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ScreenPreview(
                snap, image, selectedNode, hoveredNode, allBounds,
                matches = if (query.isBlank()) emptyList() else snap.nodes.filter { it.matches(query) },
                issues = if (showIssues) issues else emptyList(),
                onPick = { node ->
                    selected = node?.path
                    // Make sure the picked element is visible in the tree.
                    node?.let { n -> collapsed = collapsed.filterNot { n.path.startsWith("$it.") }.toSet() }
                },
                modifier = Modifier.weight(0.36f).fillMaxHeight(),
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NodeDetails(selectedNode, snap, issues.filter { it.node == selectedNode }, inspector, Modifier.weight(0.30f).fillMaxHeight())
        }
    }
}

/** The element tree, one row per element, indented by depth; collapsible, filtered by [query]. */
@Composable
private fun ElementTree(
    root: UiNode,
    selected: String?,
    query: String,
    collapsed: Set<String>,
    onSelect: (String) -> Unit,
    onHover: (String?) -> Unit,
    onToggle: (String) -> Unit,
    modifier: Modifier,
) {
    // With a search, show the matches and the elements that lead to them.
    val visibleForSearch: Set<String>? = remember(root, query) {
        if (query.isBlank()) null else root.flatten().filter { it.matches(query) }
            .flatMap { n -> n.path.split('.').runningReduce { a, b -> "$a.$b" } }.toSet()
    }
    val rows = remember(root, collapsed, visibleForSearch) {
        buildList {
            fun walk(node: UiNode, depth: Int) {
                if (visibleForSearch != null && node.path !in visibleForSearch) return
                add(node to depth)
                if (visibleForSearch != null || node.path !in collapsed) node.children.forEach { walk(it, depth + 1) }
            }
            walk(root, 0)
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(selected) {
        val index = rows.indexOfFirst { it.first.path == selected }
        if (index >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.animateScrollToItem(index)
    }
    LazyColumn(modifier, state = listState) {
        items(rows, key = { it.first.path }) { (node, depth) ->
            TreeRow(
                node, depth,
                isSelected = node.path == selected,
                isMatch = node.matches(query),
                isCollapsed = node.path in collapsed && visibleForSearch == null,
                onClick = { onSelect(node.path) },
                onHover = onHover,
                onToggle = { onToggle(node.path) },
            )
        }
    }
}

@Composable
private fun TreeRow(
    node: UiNode,
    depth: Int,
    isSelected: Boolean,
    isMatch: Boolean,
    isCollapsed: Boolean,
    onClick: () -> Unit,
    onHover: (String?) -> Unit,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) PeekrPalette.selection else Color.Transparent)
            .pointerInput(node.path) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> onHover(node.path)
                            PointerEventType.Exit -> onHover(null)
                        }
                    }
                }
            }
            .clickable(onClick = onClick)
            .padding(start = (8 + depth * 14).dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            when {
                node.children.isEmpty() -> " "
                isCollapsed -> "▸"
                else -> "▾"
            },
            fontSize = 11.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.width(12.dp).clickable(enabled = node.children.isNotEmpty(), onClick = onToggle),
        )
        Text(
            node.shortClass,
            fontSize = 12.sp,
            fontFamily = Mono,
            fontWeight = FontWeight.SemiBold,
            color = if (isMatch) PeekrPalette.warning else colors.onSurface,
            maxLines = 1,
        )
        node.shortId?.let { Text("#$it", fontSize = 12.sp, fontFamily = Mono, color = PeekrPalette.info, maxLines = 1) }
        val label = node.text ?: node.contentDescription
        if (label != null) {
            Text(
                "“$label”",
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
                fontStyle = if (node.text == null) FontStyle.Italic else FontStyle.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The screenshot with element bounds drawn on top; click to select the element under the cursor. */
@Composable
private fun ScreenPreview(
    snapshot: LayoutSnapshot,
    image: ImageBitmap?,
    selected: UiNode?,
    hovered: UiNode?,
    allBounds: Boolean,
    matches: List<UiNode>,
    issues: List<A11yIssue>,
    onPick: (UiNode?) -> Unit,
    modifier: Modifier,
) {
    // Bounds are in screen pixels; the screenshot has the same size. Without one, use the root's bounds.
    val screenW = (image?.width ?: snapshot.root.bounds.right).coerceAtLeast(1)
    val screenH = (image?.height ?: snapshot.root.bounds.bottom).coerceAtLeast(1)
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.background).padding(16.dp), contentAlignment = Alignment.TopCenter) {
        val scale = minOf(maxWidth.value / screenW, maxHeight.value / screenH)
        val w = (screenW * scale).dp
        val h = (screenH * scale).dp
        var pointer by remember { mutableStateOf<UiNode?>(null) }
        Box(
            Modifier.size(w, h)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                .pointerInput(snapshot) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pos = event.changes.first().position
                            val px = (pos.x / size.width * screenW).toInt()
                            val py = (pos.y / size.height * screenH).toInt()
                            when (event.type) {
                                PointerEventType.Move -> pointer = snapshot.root.nodeAt(px, py)
                                PointerEventType.Exit -> pointer = null
                                PointerEventType.Press -> onPick(snapshot.root.nodeAt(px, py))
                            }
                        }
                    }
                },
        ) {
            if (image != null) Image(image, contentDescription = "Screen", modifier = Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val k = size.width / screenW
                fun outline(node: UiNode, color: Color, fill: Boolean = false, width: Float = 1.5f) {
                    val b = node.bounds
                    val topLeft = Offset(b.left * k, b.top * k)
                    val sz = Size(b.width * k, b.height * k)
                    if (fill) drawRect(color.copy(alpha = 0.18f), topLeft, sz)
                    drawRect(color, topLeft, sz, style = Stroke(width = width))
                }
                if (allBounds) snapshot.nodes.forEach { outline(it, PeekrPalette.muted.copy(alpha = 0.7f), width = 1f) }
                matches.forEach { outline(it, PeekrPalette.warning) }
                issues.forEach { outline(it.node, issueColor(it.kind), width = 2f) }
                (hovered ?: pointer)?.let { outline(it, PeekrPalette.info, fill = true) }
                selected?.let { outline(it, PeekrPalette.success, fill = true, width = 2.5f) }
            }
        }
    }
}

/** Everything known about the selected element. */
@Composable
private fun NodeDetails(node: UiNode?, snapshot: LayoutSnapshot, issues: List<A11yIssue>, source: LayoutSource, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (node == null) {
            Text("Select an element", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(
                "Click one in the tree or on the screenshot. Hovering highlights it.",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
            )
            Text(source.explanation, fontSize = 12.sp, color = PeekrPalette.muted)
            return@Column
        }
        Text(node.shortClass, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        val b = node.bounds
        fun dp(px: Int) = "%.0f".format(snapshot.dp(px))
        val unit = source.unit
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Detail("Size", "${b.width} × ${b.height} px  ·  ${dp(b.width)} × ${dp(b.height)} $unit")
                Detail("Position", "${b.left}, ${b.top} px  ·  ${dp(b.left)}, ${dp(b.top)} $unit")
                Detail("Bounds", b.toString())
                node.resourceId?.let { Detail("Resource id", it) }
                node.text?.let { Detail("Text", it) }
                node.contentDescription?.let { Detail("Content description", it) }
                node.hint?.let { Detail("Hint", it) }
                Detail("Class", node.className.ifEmpty { "(none)" })
                node.packageName?.let { Detail("Package", it) }
                if (node.children.isNotEmpty()) Detail("Children", node.children.size.toString())
            }
        }
        if (node.states.isNotEmpty()) {
            SectionLabel("State")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.states.forEach { state ->
                    Text(
                        state,
                        fontSize = 11.sp,
                        color = if (state == "disabled") PeekrPalette.warning else PeekrPalette.info,
                        modifier = Modifier
                            .border(1.dp, (if (state == "disabled") PeekrPalette.warning else PeekrPalette.info).copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        issues.forEach { issue -> IssueCard(issue) }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, fontFamily = Mono)
    }
}

private fun issueColor(kind: A11yIssue.Kind): Color = when (kind) {
    A11yIssue.Kind.NO_LABEL -> PeekrPalette.danger
    A11yIssue.Kind.SMALL_TARGET -> PeekrPalette.warning
    A11yIssue.Kind.LOW_CONTRAST -> Color(0xFFE48BFF)
}

/** The accessibility issues on screen, grouped by kind; click one to select its element. */
@Composable
private fun IssueList(
    issues: List<A11yIssue>,
    selected: String?,
    unit: String,
    onSelect: (String) -> Unit,
    onHover: (String?) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    if (issues.isEmpty()) {
        Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("No issues found", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = PeekrPalette.success)
            Text(
                "Every tappable element has a label and is at least the minimum size, and text contrast looks fine. " +
                    "Also try the screen with TalkBack or VoiceOver: some problems only show when you listen.",
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(modifier) {
        A11yIssue.Kind.entries.forEach { kind ->
            val ofKind = issues.filter { it.kind == kind }
            if (ofKind.isEmpty()) return@forEach
            item(key = "h-$kind") {
                Text(
                    "${kind.title} (${ofKind.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = issueColor(kind),
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(ofKind, key = { "$kind-${it.node.path}" }) { issue ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (issue.node.path == selected) PeekrPalette.selection else Color.Transparent)
                        .pointerInput(issue.node.path) {
                            awaitPointerEventScope {
                                while (true) {
                                    when (awaitPointerEvent().type) {
                                        PointerEventType.Enter -> onHover(issue.node.path)
                                        PointerEventType.Exit -> onHover(null)
                                    }
                                }
                            }
                        }
                        .clickable { onSelect(issue.node.path) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(issue.node.shortClass, fontSize = 12.sp, fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                        issue.node.shortId?.let { Text("#$it", fontSize = 12.sp, fontFamily = Mono, color = PeekrPalette.info) }
                    }
                    Text(issue.detail, fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

/** One issue for the selected element: what's wrong and how to fix it. */
@Composable
private fun IssueCard(issue: A11yIssue) {
    val color = issueColor(issue.kind)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(issue.kind.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color)
        Text(issue.detail, fontSize = 12.sp)
        Text(issue.kind.fix, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
