package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.DeviceControls
import dev.peekr.desktop.connection.DeviceState
import dev.peekr.desktop.connection.SimulatorControls
import dev.peekr.desktop.connection.SimulatorState
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.PeekrSwitch
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val FONT_SCALES = listOf("Small" to 0.85f, "Default" to 1f, "Large" to 1.15f, "Larger" to 1.3f, "Largest" to 1.5f, "Huge" to 2f)
private val DISPLAY_SIZES = listOf("Small" to 0.85f, "Default" to 1f, "Large" to 1.1f, "Larger" to 1.2f, "Largest" to 1.3f)
private val ANIMATION_SCALES = listOf("Off" to 0f, "0.5×" to 0.5f, "1×" to 1f, "2×" to 2f, "5× (slow)" to 5f)

@Composable
fun DeviceScreen(controls: DeviceControls?) {
    if (controls == null) {
        EmptyState("adb not available", "Device toggles run through adb. Set ANDROID_HOME or add platform-tools to PATH.")
        return
    }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<DeviceState?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf(controls.isRecording) }
    var url by remember { mutableStateOf("") }

    /** Screenshots, recordings and deep links: report the result instead of re-reading settings. */
    fun capture(action: DeviceControls.() -> String) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { controls.action() } }
            .onSuccess { message = it; error = null }
            .onFailure { error = it.message; message = null }
        recording = controls.isRecording
    }

    fun refresh() = scope.launch {
        runCatching { withContext(Dispatchers.IO) { controls.read() } }
            .onSuccess { state = it; error = null }
            .onFailure { error = it.message }
    }

    // Runs a change, then re-reads so the UI always shows what the device actually reports.
    fun apply(action: DeviceControls.() -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { controls.action(); controls.read() } }
            .onSuccess { state = it; error = null }
            .onFailure { error = it.message }
        busy = false
    }

    LaunchedEffect(controls.serial) { refresh() }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Device toggles", fontWeight = FontWeight.SemiBold)
            Text(
                "${controls.serial} · applies to the whole device",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            if (busy) Text("Applying…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SmallButton("Screenshot") { capture { "Saved ${screenshot().name} to your Desktop" } }
            if (recording) {
                SmallButton("● Stop & save recording") { capture { "Saved ${stopRecording().name} to your Desktop" } }
            } else {
                SmallButton("Record screen") { capture { startRecording(); "Recording… (Android stops after 3 minutes)" } }
            }
            SmallButton("Refresh") { refresh() }
        }
        error?.let { ErrorText(it) }
        message?.let { Text(it, color = PeekrPalette.success, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
        val s = state ?: run {
            EmptyState("Reading device settings…")
            return@Column
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Section("Appearance") {
                SwitchRow("Dark theme", "System-wide night mode", s.darkMode, enabled = !busy) { apply { setDarkMode(it) } }
                Divider()
                ChoiceRow(
                    "Font size",
                    "Scales text in every app (sp units). Current: ${s.fontScale?.let { "%.2f×".format(it) } ?: "?"}",
                    FONT_SCALES,
                    selected = s.fontScale?.let { current -> FONT_SCALES.minByOrNull { abs(it.second - current) }?.second },
                    enabled = !busy,
                ) { apply { setFontScale(it) } }
                Divider()
                SwitchRow(
                    "Bold text",
                    if (s.sdkInt >= 31) "Makes text in every app heavier" else "Needs Android 12 (API 31) or newer",
                    s.boldText,
                    enabled = !busy && s.sdkInt >= 31,
                ) { apply { setBoldText(it) } }
                Divider()
                val physical = s.physicalDensity
                ChoiceRow(
                    "Display size",
                    "Scales everything (dp units). Current: ${s.density ?: "?"} dpi" + (physical?.let { ", device default $it dpi" } ?: ""),
                    DISPLAY_SIZES,
                    selected = if (physical == null || s.density == null) null
                    else DISPLAY_SIZES.minByOrNull { abs(it.second * physical - s.density) }?.second,
                    enabled = !busy && physical != null,
                ) { factor ->
                    apply { setDensity(if (factor == 1f || physical == null) null else (physical * factor).roundToInt()) }
                }
                Divider()
                Note("The system font family can't be changed over adb on stock Android; it's an OEM setting.")
            }

            Section("Connectivity") {
                if (controls.isWireless) {
                    Note(
                        "Connected over wireless adb: turning off Wi-Fi or turning on airplane mode will disconnect Peekr.",
                        warning = true,
                    )
                    Divider()
                }
                SwitchRow("Airplane mode", "Cuts all radios; adb over USB keeps working", s.airplaneMode, enabled = !busy) {
                    apply { setAirplaneMode(it) }
                }
                Divider()
                SwitchRow("Wi-Fi", null, s.wifi, enabled = !busy) { apply { setWifi(it) } }
                Divider()
                SwitchRow("Mobile data", null, s.mobileData, enabled = !busy) { apply { setMobileData(it) } }
            }

            Section("Deep link") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactTextField(url, { url = it }, "myapp://path or https://…", Modifier.weight(1f), mono = true)
                    SmallButton("Open", enabled = url.contains(':')) { capture { openUrl(url.trim()); "Opened $url" } }
                }
            }

            Section("Developer") {
                ChoiceRow(
                    "Animation speed",
                    "Window, transition and animator duration scale",
                    ANIMATION_SCALES,
                    selected = s.animationScale?.let { current -> ANIMATION_SCALES.minByOrNull { abs(it.second - current) }?.second },
                    enabled = !busy,
                ) { apply { setAnimationScale(it) } }
                Divider()
                SwitchRow("Show layout bounds", "Outlines every view's bounds and margins", s.layoutBounds, enabled = !busy) {
                    apply { setLayoutBounds(it) }
                }
                Divider()
                SwitchRow("Show taps", "Draws a dot where the screen is touched", s.showTaps, enabled = !busy) {
                    apply { setShowTaps(it) }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 820.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp)),
        ) { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun SettingText(title: String, subtitle: String?, modifier: Modifier) {
    Column(modifier) {
        Text(title, fontSize = 14.sp)
        if (subtitle != null) {
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingText(title, subtitle, Modifier.weight(1f))
        if (checked == null) {
            Text("Unavailable", fontSize = 12.sp, color = PeekrPalette.muted)
        } else {
            PeekrSwitch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String?,
    options: List<Pair<String, Float>>,
    selected: Float?,
    enabled: Boolean,
    onSelect: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        SettingText(title, subtitle, Modifier)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (label, value) ->
                Pill(label, selected = value == selected) { if (enabled) onSelect(value) }
            }
        }
    }
}

@Composable
private fun Note(text: String, warning: Boolean = false) {
    Text(
        text,
        fontSize = 12.sp,
        color = if (warning) PeekrPalette.warning else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** Toggles and actions for an iOS Simulator (through `xcrun simctl`). */
@Composable
fun SimulatorScreen(controls: SimulatorControls, apps: List<Pair<String, String>>) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<SimulatorState?>(null) }
    var statusBar by remember { mutableStateOf(controls.statusBarOverridden) }
    var recording by remember { mutableStateOf(controls.isRecording) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var location by remember { mutableStateOf<String?>(null) }
    var pushApp by remember { mutableStateOf(apps.firstOrNull()?.first) }
    var payload by remember { mutableStateOf(SimulatorControls.DEFAULT_PUSH) }
    var url by remember { mutableStateOf("") }

    fun apply(done: String? = null, action: SimulatorControls.() -> Unit) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) { controls.action(); controls.read() } }
            .onSuccess { state = it; error = null; message = done }
            .onFailure { error = it.message; message = null }
        statusBar = controls.statusBarOverridden
        busy = false
    }

    LaunchedEffect(controls.simulator.udid) {
        runCatching { withContext(Dispatchers.IO) { controls.read() } }.onSuccess { state = it }.onFailure { error = it.message }
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Simulator", fontWeight = FontWeight.SemiBold)
            Text(controls.simulator.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (busy) Text("Applying…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SmallButton("Screenshot to Desktop") { apply("Screenshot saved to your Desktop") { screenshot() } }
            if (recording) {
                SmallButton("● Stop & save recording") { apply("Recording saved to your Desktop") { stopRecording() }.invokeOnCompletion { recording = controls.isRecording } }
            } else {
                SmallButton("Record screen") { apply("Recording… press Stop to save it") { startRecording() }.invokeOnCompletion { recording = controls.isRecording } }
            }
        }
        error?.let { ErrorText(it) }
        message?.let { Text(it, color = PeekrPalette.success, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
        val s = state ?: run {
            EmptyState("Reading Simulator settings…")
            return@Column
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Section("Appearance") {
                SwitchRow("Dark mode", "Simulator-wide appearance", s.darkMode, enabled = !busy) { apply { setDarkMode(it) } }
                Divider()
                StringChoiceRow(
                    "Text size",
                    "Dynamic Type. Current: ${SimulatorControls.CONTENT_SIZES.firstOrNull { it.first == s.contentSize }?.second ?: s.contentSize ?: "?"}",
                    SimulatorControls.CONTENT_SIZES,
                    selected = s.contentSize,
                    enabled = !busy && s.contentSize != null,
                ) { apply { setContentSize(it) } }
                Divider()
                SwitchRow("Increase contrast", "Accessibility setting", s.increaseContrast, enabled = !busy) { apply { setIncreaseContrast(it) } }
                Divider()
                SwitchRow("Clean status bar", "9:41, full battery and signal, for screenshots", statusBar, enabled = !busy) { apply { setCleanStatusBar(it) } }
            }

            Section("Location") {
                StringChoiceRow(
                    "Simulated location",
                    "What Core Location reports to apps",
                    listOf("off" to "Off") + SimulatorControls.LOCATIONS.map { it.first to it.first },
                    selected = location ?: "off",
                    enabled = !busy,
                ) { choice ->
                    location = choice
                    apply { setLocation(SimulatorControls.LOCATIONS.firstOrNull { it.first == choice }?.second) }
                }
            }

            Section("Push notification") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingText("Send a push", "Delivered as if it came from Apple's servers. The app must have asked for notification permission.", Modifier)
                    if (apps.isEmpty()) {
                        Note("No apps installed on this Simulator yet.")
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            apps.forEach { (bundleId, name) -> Pill(name, selected = bundleId == pushApp) { pushApp = bundleId } }
                        }
                        CompactTextField(payload, { payload = it }, "", Modifier.fillMaxWidth().heightIn(min = 160.dp), singleLine = false, mono = true)
                        val valid = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(payload) }.isSuccess
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("Send push", enabled = !busy && valid && pushApp != null) {
                                val target = pushApp ?: return@SmallButton
                                apply("Push sent to ${apps.firstOrNull { it.first == target }?.second ?: target}") { sendPush(target, payload) }
                            }
                            if (!valid) Text("Invalid JSON", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            Section("Deep link") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactTextField(url, { url = it }, "myapp://path or https://…", Modifier.weight(1f), mono = true)
                    SmallButton("Open", enabled = !busy && url.contains(':')) { apply("Opened $url") { openUrl(url.trim()) } }
                }
            }
        }
    }
}

@Composable
private fun StringChoiceRow(
    title: String,
    subtitle: String?,
    options: List<Pair<String, String>>,
    selected: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        SettingText(title, subtitle, Modifier)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) -> Pill(label, selected = value == selected) { if (enabled) onSelect(value) } }
        }
    }
}
