package dev.peekr.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import dev.peekr.desktop.Updater
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.SimulatorAppSession
import dev.peekr.desktop.ui.screens.SimulatorScreen
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.connection.DeviceRef
import dev.peekr.desktop.ui.screens.AppControlsScreen
import dev.peekr.desktop.ui.screens.CrashesScreen
import dev.peekr.desktop.ui.screens.DatabaseScreen
import dev.peekr.desktop.ui.screens.DeviceScreen
import dev.peekr.desktop.ui.screens.FlagsScreen
import dev.peekr.desktop.ui.screens.LogsScreen
import dev.peekr.desktop.ui.screens.MocksScreen
import dev.peekr.desktop.ui.screens.NetworkScreen
import dev.peekr.desktop.ui.screens.PreferencesScreen
import dev.peekr.desktop.ui.screens.PerformanceScreen
import dev.peekr.desktop.ui.screens.BackgroundWorkScreen
import dev.peekr.desktop.ui.screens.CaptureScreen
import dev.peekr.desktop.ui.screens.LayoutInspectorScreen
import dev.peekr.desktop.ui.screens.FilesScreen
import dev.peekr.desktop.ui.screens.LinksScreen
import dev.peekr.desktop.ui.screens.NetworkScreen as NetworkCallsScreen
import dev.peekr.desktop.report.ReportTarget

/** The released version, baked in at build time (see generateVersionResource in desktop/build.gradle.kts). */
val APP_VERSION: String = Screen::class.java.getResource("/peekr-version.txt")?.readText()?.trim() ?: "dev"


enum class Screen(
    val label: String,
    val icon: ImageVector,
    val deviceLevel: Boolean = false,
    /** Needs code inside the app, so it's unavailable in adb-only mode. */
    val sdkOnly: Boolean = false,
    /** Android only (nothing equivalent can be read from a Simulator). */
    val androidOnly: Boolean = false,
    /** Part of a saved bug report. */
    val inReports: Boolean = false,
) {
    Logs("Logs", Icons.Outlined.Terminal, inReports = true),
    Network("Network", Icons.Outlined.SwapVert, sdkOnly = true, inReports = true),
    Mocks("Mocks", Icons.Outlined.DataObject, sdkOnly = true),
    Database("Database", Icons.Outlined.Storage),
    Preferences("Preferences", Icons.Outlined.Tune, inReports = true),
    Files("Files", Icons.Outlined.Folder),
    Crashes("Crashes", Icons.Outlined.BugReport, inReports = true),
    Performance("Performance", Icons.Outlined.Speed),
    LayoutInspector("Layout inspector", Icons.Outlined.AccountTree, androidOnly = true),
    BackgroundWork("Background work", Icons.Outlined.Schedule, androidOnly = true),
    FeatureFlags("Feature flags", Icons.Outlined.Flag),
    Links("Links & screens", Icons.Outlined.Link),
    AppControls("App controls", Icons.Outlined.Apps),

    // Device-wide, driven over adb rather than the SDK.
    DeviceToggles("Device toggles", Icons.Outlined.PhoneAndroid, deviceLevel = true),
    Capture("Capture", Icons.Outlined.PhotoCamera, deviceLevel = true),
}

@Composable
fun App(manager: DeviceManager, updater: Updater? = null) {
    val liveTargets by manager.targets.collectAsState()
    val reports by manager.reports.collectAsState()
    val targets = liveTargets + reports
    val devices by manager.devices.collectAsState()
    val status by manager.status.collectAsState()
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(Screen.Logs) }
    // Side by side: a second pane with its own app and screen.
    var split by remember { mutableStateOf(false) }
    var secondKey by remember { mutableStateOf<String?>(null) }
    var secondScreen by remember { mutableStateOf(Screen.Logs) }
    var reportFor by remember { mutableStateOf<AppTarget?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }

    val selected = targets.firstOrNull { it.key == selectedKey }
        ?: targets.firstOrNull { it.hasSdk && it.isAlive.value }
        ?: targets.firstOrNull { it.isAlive.value }
        ?: targets.firstOrNull()
    // By default the second pane shows another app, ideally on a different device.
    val second = targets.firstOrNull { it.key == secondKey }
        ?: targets.firstOrNull { it != selected && it.serial != selected?.serial && it.isAlive.value }
        ?: targets.firstOrNull { it != selected }
        ?: selected

    reportFor?.let { SaveReportDialog(it, manager) { reportFor = null } }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Row {
            Sidebar(
                targets = targets,
                selected = selected,
                onSelect = { selectedKey = it.key },
                screen = screen,
                onScreen = { screen = it },
                status = status,
                updater = updater,
                split = split,
                onSplit = { split = it },
                onSaveReport = { reportFor = selected },
                onOpenReport = {
                    pickReportFile()?.let { file ->
                        runCatching { manager.openReport(file) }
                            .onSuccess { selectedKey = it.key; openError = null }
                            .onFailure { openError = it.message }
                    }
                },
                openError = openError,
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (!split) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    ContentPane(manager, devices, selected, screen, onScreen = { screen = it })
                }
            } else {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    PaneHeader(targets, selected, { selectedKey = it.key }, screen, { screen = it })
                    Box(Modifier.weight(1f)) { ContentPane(manager, devices, selected, screen, onScreen = { screen = it }) }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    PaneHeader(targets, second, { secondKey = it.key }, secondScreen, { secondScreen = it }, onClose = { split = false })
                    Box(Modifier.weight(1f)) { ContentPane(manager, devices, second, secondScreen, onScreen = { secondScreen = it }) }
                }
            }
        }
    }
}

/** App and screen pickers above each pane in side-by-side mode. */
@Composable
private fun PaneHeader(
    targets: List<AppTarget>,
    target: AppTarget?,
    onTarget: (AppTarget) -> Unit,
    screen: Screen,
    onScreen: (Screen) -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Picker(
            label = target?.let { "${it.title.value} · ${it.subtitle.value}" } ?: "No app",
            options = targets.map { "${it.title.value} · ${it.subtitle.value}" to it },
            modifier = Modifier.weight(1f),
            onPick = onTarget,
        )
        Picker(label = screen.label, options = Screen.entries.map { it.label to it }, onPick = onScreen)
        if (onClose != null) SmallButton("Close") { onClose() }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun <T> Picker(label: String, options: List<Pair<String, T>>, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Row(
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, colors.outline, RoundedCornerShape(6.dp))
                .clickable { open = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text("  ▾", fontSize = 11.sp, color = colors.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (text, value) ->
                DropdownMenuItem(text = { Text(text, fontSize = 13.sp) }, onClick = { open = false; onPick(value) })
            }
        }
    }
}

/** What one pane shows: [screen] for [selected], or an empty state explaining what's missing. */
@Composable
private fun ContentPane(
    manager: DeviceManager,
    devices: List<DeviceRef>,
    selected: AppTarget?,
    screen: Screen,
    onScreen: (Screen) -> Unit,
) {
    if (selected is ReportTarget && !screen.deviceLevel) {
        Column(Modifier.fillMaxSize()) {
            ReportBanner(selected) { manager.closeReport(selected) }
            Box(Modifier.weight(1f)) {
                key(selected) {
                    when (screen) {
                        Screen.Logs -> LogsScreen(selected)
                        Screen.Network -> NetworkCallsScreen(selected.network, live = null, onMock = null)
                        Screen.Preferences -> PreferencesScreen(selected)
                        Screen.Crashes -> CrashesScreen(selected)
                        else -> EmptyState(
                            "${screen.label} isn't part of a bug report",
                            "A report holds the logs, network calls, crashes, preferences, flag overrides and a screenshot " +
                                "from the moment it was saved.",
                        )
                    }
                }
            }
        }
        return
    }
    // Device toggles only need a device (or Simulator), not an app.
    val device = devices.firstOrNull { it.id == selected?.serial } ?: devices.firstOrNull()
    when {
        screen == Screen.Capture && device != null -> key(device.id) {
            CaptureScreen(remember(device.id) { manager.capture(device) }, device.label)
        }

        screen == Screen.DeviceToggles && device != null -> key(device.id) {
            if (device.isIos) {
                val controls = remember(device.id) { manager.simulatorControls(device.id) }
                if (controls != null) SimulatorScreen(controls, manager.simulatorApps(device.id))
                else EmptyState("Simulator not available")
            } else {
                DeviceScreen(remember(device.id) { manager.deviceControls(device.id) })
            }
        }

        selected == null -> EmptyState(
            if (devices.isEmpty()) "No device connected" else "No debuggable app running",
            if (devices.isEmpty()) {
                "Connect an Android phone with USB debugging, start an emulator, or boot an iOS Simulator (on a Mac). " +
                    "Peekr finds it automatically."
            } else {
                "Open a debug build of your app (anything you run from Android Studio). " +
                    "Peekr lists debuggable apps automatically; add the Peekr SDK for network inspection and mocks."
            },
        )

        screen.androidOnly && selected is SimulatorAppSession -> EmptyState(
            "${screen.label} isn't available for iOS yet",
            if (screen == Screen.LayoutInspector) {
                "Layout inspection for Simulator apps is coming. Until then, Xcode's View Debugger " +
                    "(Debug → View Debugging → Capture View Hierarchy) shows the same."
            } else {
                "iOS background tasks (BGTaskScheduler) can't be listed or triggered from outside the app."
            },
        )

        screen.sdkOnly && selected is SimulatorAppSession -> EmptyState(
            "${screen.label} isn't available for iOS yet",
            "Peekr inspects Simulator apps from the outside, which can't see their network traffic. " +
                "Logs, databases, preferences, crashes and the Simulator toggles all work.",
        )

        screen.sdkOnly && selected !is AppConnection -> SdkRequiredState(screen)

        // A new target object (e.g. the app restarted with the SDK) resets screen state.
        else -> key(selected) {
            when (screen) {
                Screen.Logs -> LogsScreen(selected)
                Screen.Network -> NetworkScreen(selected as AppConnection) { draft ->
                    selected.mockDraft.value = draft
                    onScreen(Screen.Mocks)
                }
                Screen.Mocks -> MocksScreen(selected as AppConnection)
                Screen.Database -> DatabaseScreen(selected)
                Screen.Preferences -> PreferencesScreen(selected)
                Screen.Crashes -> CrashesScreen(selected)
                Screen.Files -> FilesScreen(remember(selected.key) { manager.appFiles(selected) })
                Screen.Performance -> PerformanceScreen(selected, remember(selected.key) { manager.performance(selected) })
                Screen.LayoutInspector -> LayoutInspectorScreen(
                    remember(selected.key) { manager.layoutInspector(selected) },
                    selected.packageName,
                    selected.title.value,
                )
                Screen.BackgroundWork -> BackgroundWorkScreen(remember(selected.key) { manager.backgroundWork(selected) })
                Screen.FeatureFlags -> FlagsScreen(selected)
                Screen.Links -> LinksScreen(remember(selected.key) { manager.appLauncher(selected) }, selected.packageName, selected.title.value)
                Screen.AppControls -> AppControlsScreen(selected, remember(selected.key) { manager.appActions(selected) })
                Screen.DeviceToggles, Screen.Capture -> Unit // handled above
            }
        }
    }
}

@Composable
private fun SdkRequiredState(screen: Screen) {
    EmptyState(
        "${screen.label} needs the Peekr SDK",
        "This app is inspected over adb only, which can't see its network traffic. " +
            "Add two lines to its build.gradle.kts and rebuild:\n\n" +
            "debugImplementation(\"io.github.mostafa-aziz:peekr:$APP_VERSION\")\n" +
            "releaseImplementation(\"io.github.mostafa-aziz:peekr-noop:$APP_VERSION\")\n\n" +
            "Then add PeekrInterceptor() to your OkHttpClient. See the README for details.",
    )
}

@Composable
private fun Sidebar(
    targets: List<AppTarget>,
    selected: AppTarget?,
    onSelect: (AppTarget) -> Unit,
    screen: Screen,
    onScreen: (Screen) -> Unit,
    status: String,
    updater: Updater?,
    split: Boolean,
    onSplit: (Boolean) -> Unit,
    onSaveReport: () -> Unit,
    onOpenReport: () -> Unit,
    openError: String?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(250.dp).fillMaxHeight().background(colors.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
                Text("P", color = colors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Text("Peekr", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(start = 10.dp))
        }

        // Everything but the bottom buttons. The app list takes the height that's left (at least one
        // row) and scrolls on its own, so the plugin and device entries always stay in view.
        Column(Modifier.weight(1f)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Apps", Modifier.weight(1f))
            Text(
                if (split) "Single view" else "Side by side",
                fontSize = 11.sp,
                color = colors.primary,
                modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { onSplit(!split) }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.weight(1f, fill = false).heightIn(min = 56.dp).verticalScroll(rememberScrollState())) {
            if (targets.isEmpty()) {
                Text("None yet", color = colors.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            targets.forEach { target -> AppRow(target, target == selected) { onSelect(target) } }
        }

        SectionLabel("Plugins", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
        Screen.entries.filterNot { it.deviceLevel }.forEach { item ->
            NavItem(
                item,
                item == screen,
                dimmed = when (selected) {
                    is ReportTarget -> !item.inReports
                    is SimulatorAppSession -> item.sdkOnly || item.androidOnly
                    null -> false
                    else -> item.sdkOnly && !selected.hasSdk
                },
                dimLabel = when (selected) {
                    is ReportTarget -> ""
                    is SimulatorAppSession -> "ANDROID"
                    else -> "SDK"
                },
            ) { onScreen(item) }
        }

        SectionLabel("Device", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
        Screen.entries.filter { it.deviceLevel }.forEach { item -> NavItem(item, item == screen) { onScreen(item) } }

        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WithTooltip("Save this app's logs, network calls, crashes, preferences and a screenshot to one file") {
                    SmallButton("Bug report", enabled = selected != null && selected !is ReportTarget, onClick = onSaveReport)
                }
                WithTooltip("Open a .peekr bug report someone sent you") {
                    SmallButton("Open…", onClick = onOpenReport)
                }
            }
            openError?.let { Text(it, fontSize = 11.sp, color = colors.error) }
            if (updater != null) UpdateControl(updater)
            Text("Peekr $APP_VERSION · $status", fontSize = 11.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun UpdateControl(updater: Updater) {
    val state by updater.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    when (val s = state) {
        Updater.State.NotPackaged ->
            Text("Running from source: updates off", fontSize = 11.sp, color = PeekrPalette.muted)

        is Updater.State.Available -> Button(
            onClick = { updater.install() },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.fillMaxWidth().height(34.dp),
        ) {
            Text(if (s.canInstall) "Update to ${s.latest}" else "Download ${s.latest}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        Updater.State.Installing ->
            Text("Updating: Peekr will restart…", fontSize = 11.sp, color = colors.primary)

        else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton(if (s == Updater.State.Checking) "Checking…" else "Check for updates", enabled = s != Updater.State.Checking) {
                updater.check()
            }
            when (s) {
                is Updater.State.UpToDate -> Text("✓ Up to date", fontSize = 11.sp, color = PeekrPalette.success)
                is Updater.State.Failed -> WithTooltip(s.message) {
                    Text("Check failed", fontSize = 11.sp, color = colors.error)
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun NavItem(item: Screen, isSelected: Boolean, dimmed: Boolean = false, dimLabel: String = "SDK", onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = when {
        isSelected -> colors.primary
        dimmed -> PeekrPalette.muted.copy(alpha = 0.6f)
        else -> colors.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(
            item.label,
            fontSize = 14.sp,
            color = when {
                isSelected -> colors.primary
                dimmed -> PeekrPalette.muted
                else -> colors.onSurface
            },
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(start = 12.dp).weight(1f),
        )
        if (dimmed) Text(dimLabel, fontSize = 9.sp, color = PeekrPalette.muted, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AppRow(target: AppTarget, selected: Boolean, onClick: () -> Unit) {
    val title by target.title.collectAsState()
    val subtitle by target.subtitle.collectAsState()
    val alive by target.isAlive.collectAsState()
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Green: SDK connected. Blue: adb-only. Grey: app not running.
        val dot = when {
            !alive -> PeekrPalette.muted
            target.hasSdk -> PeekrPalette.success
            else -> PeekrPalette.info
        }
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!target.hasSdk) {
            Text(
                when (target) {
                    is ReportTarget -> "report"
                    is SimulatorAppSession -> "iOS"
                    else -> "adb"
                },
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = PeekrPalette.info,
                modifier = Modifier
                    .border(1.dp, PeekrPalette.info.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}
