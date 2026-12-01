package dev.peekr.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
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
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.ui.screens.CrashesScreen
import dev.peekr.desktop.ui.screens.DatabaseScreen
import dev.peekr.desktop.ui.screens.DeviceScreen
import dev.peekr.desktop.ui.screens.LogsScreen
import dev.peekr.desktop.ui.screens.MocksScreen
import dev.peekr.desktop.ui.screens.NetworkScreen
import dev.peekr.desktop.ui.screens.PreferencesScreen

/** The released version, baked in at build time (see generateVersionResource in desktop/build.gradle.kts). */
val APP_VERSION: String = Screen::class.java.getResource("/peekr-version.txt")?.readText()?.trim() ?: "dev"

enum class Screen(val label: String, val icon: ImageVector, val deviceLevel: Boolean = false) {
    Logs("Logs", Icons.Outlined.Terminal),
    Network("Network", Icons.Outlined.SwapVert),
    Mocks("Mocks", Icons.Outlined.DataObject),
    Database("Database", Icons.Outlined.Storage),
    Preferences("Preferences", Icons.Outlined.Tune),
    Crashes("Crashes", Icons.Outlined.BugReport),

    // Device-wide, driven over adb rather than the SDK.
    DeviceToggles("Device toggles", Icons.Outlined.PhoneAndroid, deviceLevel = true),
}

@Composable
fun App(manager: DeviceManager) {
    val connections by manager.connections.collectAsState()
    val status by manager.status.collectAsState()
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var screen by remember { mutableStateOf(Screen.Logs) }

    val selected = connections.firstOrNull { it.key == selectedKey }
        ?: connections.firstOrNull { it.status.value == AppConnection.Status.CONNECTED }
        ?: connections.firstOrNull()

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Row {
            Sidebar(
                connections = connections,
                selected = selected,
                onSelect = { selectedKey = it.key },
                screen = screen,
                onScreen = { screen = it },
                status = status,
            )
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (selected == null) {
                    EmptyState(
                        "Waiting for an app",
                        "Connect a device with USB debugging (or start an emulator) and launch a debug build " +
                            "that includes the Peekr SDK. Peekr finds it automatically.\n\n$status",
                    )
                } else {
                    // A new connection object (app restarted) resets screen state.
                    key(selected) {
                        when (screen) {
                            Screen.Logs -> LogsScreen(selected)
                            Screen.Network -> NetworkScreen(selected) { draft ->
                                selected.mockDraft.value = draft
                                screen = Screen.Mocks
                            }
                            Screen.Mocks -> MocksScreen(selected)
                            Screen.Database -> DatabaseScreen(selected)
                            Screen.Preferences -> PreferencesScreen(selected)
                            Screen.Crashes -> CrashesScreen(selected)
                            Screen.DeviceToggles -> DeviceScreen(selected, remember(selected.serial) { manager.deviceControls(selected.serial) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(
    connections: List<AppConnection>,
    selected: AppConnection?,
    onSelect: (AppConnection) -> Unit,
    screen: Screen,
    onScreen: (Screen) -> Unit,
    status: String,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(250.dp).fillMaxHeight().background(colors.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(colors.primary), contentAlignment = Alignment.Center) {
                Text("P", color = colors.onPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Text("Peekr", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(start = 10.dp))
        }

        SectionLabel("Apps", Modifier.padding(start = 16.dp, top = 4.dp, bottom = 6.dp))
        Column(Modifier.weight(0.45f, fill = false).verticalScroll(rememberScrollState())) {
            if (connections.isEmpty()) {
                Text("None yet", color = colors.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            connections.forEach { conn -> AppRow(conn, conn == selected) { onSelect(conn) } }
        }

        SectionLabel("Plugins", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
        Screen.entries.filterNot { it.deviceLevel }.forEach { item -> NavItem(item, item == screen) { onScreen(item) } }

        SectionLabel("Device", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
        Screen.entries.filter { it.deviceLevel }.forEach { item -> NavItem(item, item == screen) { onScreen(item) } }

        Spacer(Modifier.weight(1f))
        Text(
            "Peekr $APP_VERSION · $status",
            fontSize = 11.sp,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun NavItem(item: Screen, isSelected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (isSelected) colors.primary else colors.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) PeekrPalette.selection else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(
            item.label,
            fontSize = 14.sp,
            color = if (isSelected) colors.primary else colors.onSurface,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun AppRow(conn: AppConnection, selected: Boolean, onClick: () -> Unit) {
    val hello by conn.hello.collectAsState()
    val status by conn.status.collectAsState()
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
        val dot = if (status == AppConnection.Status.CONNECTED) PeekrPalette.success else PeekrPalette.muted
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Column(Modifier.padding(start = 10.dp)) {
            Text(hello?.appName ?: conn.displayName, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${hello?.deviceModel ?: conn.serial} · API ${hello?.sdkInt ?: "?"}",
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(0.dp))
    }
}
