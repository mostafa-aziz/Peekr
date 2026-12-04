package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import dev.peekr.desktop.connection.AppLauncher
import dev.peekr.desktop.connection.AppScreen
import dev.peekr.desktop.connection.LaunchBook
import dev.peekr.desktop.connection.LaunchStore
import dev.peekr.desktop.connection.SavedLaunch
import dev.peekr.desktop.connection.SavedLink
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import dev.peekr.protocol.ExtraType
import dev.peekr.protocol.LaunchExtra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Deep links (saved, or declared by the app) and, on Android, the app's screens with extras. */
@Composable
fun LinksScreen(launcher: AppLauncher?, appId: String, appTitle: String) {
    if (launcher == null) {
        EmptyState("Not available", "Opening links and screens needs adb (Android) or Xcode's simctl (iOS Simulator).")
        return
    }
    val scope = rememberCoroutineScope()
    var book by remember(appId) { mutableStateOf(LaunchStore.load(appId)) }
    fun update(change: (LaunchBook) -> LaunchBook) { book = change(book); LaunchStore.save(appId, book) }

    var declared by remember { mutableStateOf<List<String>>(emptyList()) }
    var screens by remember { mutableStateOf<List<AppScreen>?>(null) }
    var readProblem by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // Link editor
    var url by remember { mutableStateOf("") }
    var linkName by remember { mutableStateOf("") }
    var onlyThisApp by remember { mutableStateOf(true) }
    // Screen editor
    var screen by remember { mutableStateOf<AppScreen?>(null) }
    var action by remember { mutableStateOf("") }
    var data by remember { mutableStateOf("") }
    var extras by remember { mutableStateOf(listOf<LaunchExtra>()) }
    var launchName by remember { mutableStateOf("") }

    LaunchedEffect(launcher) {
        runCatching {
            withContext(Dispatchers.IO) { launcher.declaredLinks() to (if (launcher.screensNote == null) launcher.screens() else emptyList()) }
        }.onSuccess { (links, s) -> declared = links; screens = s; readProblem = null }
            .onFailure { screens = emptyList(); readProblem = "Couldn't read the app's links and screens: ${it.message}" }
    }

    fun run(done: String, action: suspend () -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { action() } }
            .onSuccess { message = done; error = null }
            .onFailure { error = it.message; message = null }
        busy = false
    }
    fun openLink(target: String) = run("Opened $target") { launcher.openLink(target.trim(), onlyThisApp) }
    fun launch(s: AppScreen, a: String?, d: String?, x: List<LaunchExtra>) =
        run("Opened ${s.shortName}" + if (x.isNotEmpty()) " with ${x.size} extra${if (x.size == 1) "" else "s"}" else "") { launcher.launch(s, a, d, x) }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Links & screens", fontWeight = FontWeight.SemiBold)
            Text(appTitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (busy) Text("Opening…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let { ErrorText(it) }
        message?.let { Text(it, fontSize = 13.sp, color = PeekrPalette.success, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
        readProblem?.let { Text(it, fontSize = 12.sp, color = PeekrPalette.warning, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Card("Open a link") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactTextField(url, { url = it }, "myapp://path or https://…", Modifier.weight(1f), mono = true)
                    WithTooltip("Only let this app handle the link, so it doesn't open in a browser instead") {
                        Pill("Only this app", selected = onlyThisApp) { onlyThisApp = !onlyThisApp }
                    }
                    SmallButton("Open", enabled = !busy && ':' in url) { openLink(url) }
                }
                if (declared.isNotEmpty()) {
                    Text("Links the app says it handles:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        declared.forEach { link -> Pill(link, selected = url.startsWith(link)) { url = link } }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactTextField(linkName, { linkName = it }, "Name, to save this link (optional)", Modifier.width(280.dp))
                    SmallButton("Save link", enabled = ':' in url) {
                        val name = linkName.ifBlank { url.trim() }
                        update { b -> b.copy(links = b.links.filterNot { it.name == name } + SavedLink(name, url.trim())) }
                        linkName = ""
                        message = "Saved \"$name\""
                    }
                }
                if (book.links.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    book.links.forEach { link ->
                        SavedRow(link.name, link.url, onOpen = { openLink(link.url) }, onEdit = { url = link.url; linkName = link.name }) {
                            update { b -> b.copy(links = b.links - link) }
                        }
                    }
                }
            }

            Card("Open a screen") {
                val note = launcher.screensNote
                val list = screens
                when {
                    note != null -> Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    list == null -> Text("Reading the app's screens…", fontSize = 13.sp, color = PeekrPalette.muted)
                    list.isEmpty() -> Text("No screens found in the app's manifest.", fontSize = 13.sp, color = PeekrPalette.muted)
                    else -> {
                        Text(
                            "Every screen (activity) in the app. Exported ones open over adb; private ones need the Peekr SDK" +
                                (if (launcher.canOpenPrivateScreens) ", which this app has." else ", which this app doesn't have.") +
                                " Bring the app to the front first: Android may block screens opened while it's in the background.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            list.forEach { s ->
                                val label = s.shortName + when {
                                    s.launcher -> " · launcher"
                                    !s.exported -> " · private"
                                    else -> ""
                                }
                                WithTooltip(s.name) {
                                    Pill(label, selected = s == screen, color = if (!s.exported && !launcher.canOpenPrivateScreens) PeekrPalette.muted else MaterialTheme.colorScheme.primary) {
                                        screen = s
                                    }
                                }
                            }
                        }
                        screen?.let { s ->
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(s.name, fontSize = 13.sp, fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompactTextField(action, { action = it }, "Action (optional), e.g. android.intent.action.VIEW", Modifier.weight(1f), mono = true)
                                CompactTextField(data, { data = it }, "Data URI (optional)", Modifier.weight(1f), mono = true)
                            }
                            Text("Extras", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            extras.forEachIndexed { i, e ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CompactTextField(e.key, { v -> extras = extras.toMutableList().also { it[i] = e.copy(key = v) } }, "name", Modifier.width(180.dp), mono = true)
                                    TypePicker(e.type) { t -> extras = extras.toMutableList().also { it[i] = e.copy(type = t, value = if (t == ExtraType.BOOLEAN) "true" else e.value) } }
                                    CompactTextField(e.value, { v -> extras = extras.toMutableList().also { it[i] = e.copy(value = v) } }, "value", Modifier.weight(1f), mono = true)
                                    Text("✕", color = PeekrPalette.muted, modifier = Modifier.clickable { extras = extras.filterIndexed { j, _ -> j != i } }.padding(6.dp))
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton("+ Add extra") { extras = extras + LaunchExtra("", ExtraType.STRING, "") }
                                Spacer(Modifier.weight(1f))
                                SmallButton("Open screen", enabled = !busy) {
                                    launch(s, action.ifBlank { null }, data.ifBlank { null }, extras.filter { it.key.isNotBlank() })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompactTextField(launchName, { launchName = it }, "Name, to save this launch (optional)", Modifier.width(280.dp))
                                SmallButton("Save") {
                                    val name = launchName.ifBlank { s.shortName }
                                    val saved = SavedLaunch(name, s.name, action.ifBlank { null }, data.ifBlank { null }, extras.filter { it.key.isNotBlank() })
                                    update { b -> b.copy(launches = b.launches.filterNot { it.name == name } + saved) }
                                    launchName = ""
                                    message = "Saved \"$name\""
                                }
                            }
                        }
                        if (book.launches.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            book.launches.forEach { saved ->
                                val target = list.firstOrNull { it.name == saved.activity }
                                val summary = saved.activity.substringAfterLast('.') +
                                    saved.extras.joinToString("") { "  ${it.key}=${it.value}" }
                                SavedRow(
                                    saved.name, summary,
                                    onOpen = {
                                        if (target == null) error = "${saved.activity} isn't in the app anymore"
                                        else launch(target, saved.action, saved.data, saved.extras)
                                    },
                                    onEdit = {
                                        screen = target; action = saved.action.orEmpty(); data = saved.data.orEmpty()
                                        extras = saved.extras; launchName = saved.name
                                    },
                                ) { update { b -> b.copy(launches = b.launches - saved) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 900.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content() }
    }
}

/** A saved link or launch: its name, what it opens, and buttons to open, edit or remove it. */
@Composable
private fun SavedRow(name: String, detail: String, onOpen: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 12.sp, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SmallButton("Open", onClick = onOpen)
        SmallButton("Edit", onClick = onEdit)
        WithTooltip("Remove from the saved list") {
            Text("✕", color = PeekrPalette.muted, modifier = Modifier.clickable(onClick = onRemove).padding(6.dp))
        }
    }
}

@Composable
private fun TypePicker(type: ExtraType, onPick: (ExtraType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            type.name.lowercase() + " ▾",
            fontSize = 12.sp,
            fontFamily = Mono,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                .clickable { open = true }
                .padding(horizontal = 10.dp, vertical = 7.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ExtraType.entries.forEach { t ->
                DropdownMenuItem(text = { Text(t.name.lowercase(), fontSize = 13.sp, fontFamily = Mono) }, onClick = { open = false; onPick(t) })
            }
        }
    }
}
