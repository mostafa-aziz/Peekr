package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.ui.CompactTextField
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.PeekrSwitch
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.protocol.NetworkConditions

/** One-click setups; each turns conditions on. */
internal val CONDITION_PRESETS = listOf(
    "Slow (+2 s)" to NetworkConditions(enabled = true, delayMs = 2_000),
    "Very slow (+8 s)" to NetworkConditions(enabled = true, delayMs = 8_000),
    "Flaky (30% fail)" to NetworkConditions(enabled = true, delayMs = 500, failurePercent = 30),
    "Offline" to NetworkConditions(enabled = true, offline = true),
)

/** Plain-language summary, e.g. "+2000 ms, 30% fail, only *api*". */
internal fun NetworkConditions.describe(): String = buildList {
    if (offline) add("offline")
    if (delayMs > 0) add("+$delayMs ms")
    if (failurePercent > 0) add("$failurePercent% fail")
    if (urlFilter.isNotBlank()) add("only URLs with \"${urlFilter.trim()}\"")
}.joinToString(", ").ifEmpty { "no changes" }

/**
 * Slows down, fails or cuts off the app's requests (through the SDK's interceptor).
 * [conditions] is null when the app's SDK is too old to support it.
 */
@Composable
fun NetworkConditionsBar(conditions: NetworkConditions?, onChange: (NetworkConditions) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surface)) {
        if (conditions == null) {
            Text(
                "Network conditions (slow, flaky, offline) need Peekr SDK 0.6.0 or newer in the app.",
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        } else {
            // Text fields edit a draft; presets and the switch apply straight away.
            var delay by remember(conditions) { mutableStateOf(conditions.delayMs.takeIf { it > 0 }?.toString() ?: "") }
            var failures by remember(conditions) { mutableStateOf(conditions.failurePercent.takeIf { it > 0 }?.toString() ?: "") }
            var filter by remember(conditions) { mutableStateOf(conditions.urlFilter) }
            val delayMs = delay.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it in 0..120_000 }
            val failurePercent = failures.trim().ifEmpty { "0" }.toIntOrNull()?.takeIf { it in 0..100 }
            val draft = delayMs?.let { d -> failurePercent?.let { f -> conditions.copy(delayMs = d, failurePercent = f, urlFilter = filter.trim()) } }
            val active = conditions.enabled && !conditions.isNoop

            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Network conditions", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                PeekrSwitch(checked = conditions.enabled, onCheckedChange = { onChange(conditions.copy(enabled = it)) })
                Text(
                    if (active) "Active: ${conditions.describe()}" else "Off: requests use the real network",
                    fontSize = 12.sp,
                    color = if (active) PeekrPalette.warning else colors.onSurfaceVariant,
                )
            }
            Row(
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CONDITION_PRESETS.forEach { (label, preset) ->
                    val selected = conditions.enabled &&
                        conditions.copy(urlFilter = "") == preset
                    Pill(label, selected = selected, color = PeekrPalette.warning) {
                        onChange(preset.copy(urlFilter = conditions.urlFilter))
                    }
                }
                CompactTextField(delay, { delay = it }, "Delay ms", Modifier.width(90.dp), mono = true)
                CompactTextField(failures, { failures = it }, "Fail %", Modifier.width(70.dp), mono = true)
                CompactTextField(filter, { filter = it }, "Only URLs containing…", Modifier.width(190.dp))
                SmallButton("Apply", enabled = draft != null && draft != conditions) {
                    draft?.let { onChange(it.copy(enabled = true)) }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}
