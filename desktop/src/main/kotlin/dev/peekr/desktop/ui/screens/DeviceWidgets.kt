package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import dev.peekr.desktop.connection.PushFailedException
import dev.peekr.desktop.connection.PushPayloads
import dev.peekr.desktop.connection.SimulatorControls
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.WithTooltip

/** "52.37, 4.90" (or with a space instead of the comma) to a lat/lon pair, if both are in range. */
internal fun parseLatLon(text: String): Pair<Double, Double>? {
    val parts = text.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size != 2) return null
    val lat = parts[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
    val lon = parts[1].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
    return lat to lon
}

/**
 * City presets plus a "lat, lon" field. [onPick] gets null coordinates for [offLabel], which
 * clears the simulated position; tapping the selected city again does the same.
 * A new [resetKey] (e.g. after "Reset all") shows the position as off again.
 */
@Composable
internal fun LocationPicker(
    enabled: Boolean,
    offLabel: String,
    offHint: String,
    resetKey: Int = 0,
    onPick: (name: String, latLon: Pair<Double, Double>?) -> Unit,
) {
    var selected by remember(resetKey) { mutableStateOf<String?>(if (resetKey > 0) offLabel else null) }
    fun turnOff() { selected = offLabel; onPick(offLabel, null) }
    var custom by remember { mutableStateOf("") }
    val parsed = parseLatLon(custom)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Simulated GPS position: what apps get from the location APIs", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WithTooltip(offHint) {
                Pill(offLabel, selected = selected == offLabel) { if (enabled) turnOff() }
            }
            SimulatorControls.LOCATIONS.forEach { (name, latLon) ->
                Pill(name, selected = selected == name) {
                    if (!enabled) return@Pill
                    if (selected == name) turnOff() else { selected = name; onPick(name, latLon) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactTextField(custom, { custom = it }, "Latitude, longitude (e.g. 59.91, 10.75)", Modifier.width(300.dp), mono = true)
            SmallButton("Set", enabled = enabled && parsed != null) {
                parsed?.let { selected = null; onPick("%.4f, %.4f".format(it.first, it.second), it) }
            }
            if (custom.isNotBlank() && parsed == null) Text("Use \"lat, lon\"", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * Template pills, an editable APNs JSON payload and a Send button. The payload is checked as you
 * type; [send] delivers it (blocking, off the UI thread) and throws when it can't, ideally a
 * [PushFailedException] that says why in plain words.
 */
@Composable
internal fun PushComposer(enabled: Boolean, send: (String) -> Unit) {
    var template by remember { mutableStateOf(SimulatorControls.PUSH_TEMPLATES.first().first) }
    var payload by remember { mutableStateOf(SimulatorControls.PUSH_TEMPLATES.first().second) }
    val check = remember(payload) { PushPayloads.check(payload) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val scope = rememberCoroutineScope()

    fun edited(newPayload: String) { payload = newPayload; sent = false; failure = null }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Delivered as if it came from Apple's servers. Alerts only show if the app has notification permission.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SimulatorControls.PUSH_TEMPLATES.forEach { (name, json) ->
                Pill(name, selected = name == template) { template = name; edited(json) }
            }
        }
        CompactTextField(payload, { edited(it); template = "" }, "", Modifier.fillMaxWidth().heightIn(min = 150.dp), singleLine = false, mono = true)
        check.error?.let { Notice(it, PeekrPalette.danger) }
        check.warnings.forEach { Notice(it, PeekrPalette.warning) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallButton(if (sending) "Sending…" else "Send push", enabled = enabled && check.ok && !sending) {
                scope.launch {
                    sending = true
                    failure = null
                    sent = false
                    runCatching { withContext(Dispatchers.IO) { send(payload) } }
                        .onSuccess { sent = true }
                        .onFailure { failure = it }
                    sending = false
                }
            }
            if (sent) Text("✓ Sent", fontSize = 13.sp, color = PeekrPalette.success)
        }
        failure?.let { PushFailure(it) }
    }
}

/** One line of feedback about the payload, coloured by how serious it is. */
@Composable
private fun Notice(text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (color == PeekrPalette.danger) "✕" else "!", fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold)
        Text(text, fontSize = 12.sp, color = color)
    }
}

/** Why the push failed, what to do about it, and simctl's own output behind "Show details". */
@Composable
private fun PushFailure(error: Throwable) {
    val failure = error as? PushFailedException
    val title = failure?.title ?: "The push couldn't be sent."
    val hint = failure?.hint ?: error.message?.takeIf { failure == null }
    val details = failure?.details
    var showDetails by remember(error) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(PeekrPalette.danger.copy(alpha = 0.10f))
            .border(1.dp, PeekrPalette.danger.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PeekrPalette.danger)
        hint?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface) }
        if (details != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 2.dp)) {
                Text(
                    if (showDetails) "Hide details" else "Show details",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { showDetails = !showDetails },
                )
                if (showDetails) {
                    Text(
                        "Copy",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(details), null)
                        },
                    )
                }
            }
            if (showDetails) {
                SelectionContainer {
                    Text(details, fontSize = 12.sp, fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
