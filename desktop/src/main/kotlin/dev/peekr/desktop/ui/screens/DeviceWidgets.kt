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
import dev.peekr.desktop.connection.SimulatorControls
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.WithTooltip
import kotlinx.serialization.json.Json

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

/** Template pills, an editable APNs JSON payload and a Send button. */
@Composable
internal fun PushComposer(enabled: Boolean, onSend: (String) -> Unit) {
    var template by remember { mutableStateOf(SimulatorControls.PUSH_TEMPLATES.first().first) }
    var payload by remember { mutableStateOf(SimulatorControls.PUSH_TEMPLATES.first().second) }
    val valid = remember(payload) { runCatching { Json.parseToJsonElement(payload) }.isSuccess }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Delivered as if it came from Apple's servers. Alerts only show if the app has notification permission.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SimulatorControls.PUSH_TEMPLATES.forEach { (name, json) ->
                Pill(name, selected = name == template) { template = name; payload = json }
            }
        }
        CompactTextField(payload, { payload = it; template = "" }, "", Modifier.fillMaxWidth().heightIn(min = 150.dp), singleLine = false, mono = true)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallButton("Send push", enabled = enabled && valid) { onSend(payload) }
            if (!valid) Text("Invalid JSON", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}
