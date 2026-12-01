package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.PerfSample
import dev.peekr.desktop.connection.PerformanceSource
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.SectionLabel
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.log10
import kotlin.math.pow

/** How many samples the charts keep (2 s × 150 = 5 minutes on Android). */
private const val WINDOW = 150

@Composable
fun PerformanceScreen(target: AppTarget, source: PerformanceSource?) {
    if (source == null) {
        EmptyState("Not available", "Performance needs adb (Android) or Xcode's simctl (iOS Simulator).")
        return
    }
    var samples by remember { mutableStateOf<List<PerfSample>>(emptyList()) }
    var paused by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    // Samples only while this screen is open and not paused.
    LaunchedEffect(target.key, paused) {
        while (!paused) {
            runCatching { withContext(Dispatchers.IO) { source.sample() } }
                .onSuccess { sample ->
                    error = null
                    running = sample != null
                    if (sample != null) samples = (samples + sample).takeLast(WINDOW)
                }
                .onFailure { error = it.message }
            delay(source.intervalMs)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("Performance", fontWeight = FontWeight.SemiBold)
            Text(
                "Sampled every ${source.intervalMs / 1000} s from outside the app" + if (!running) " · app not running" else "",
                fontSize = 12.sp,
                color = if (running) MaterialTheme.colorScheme.onSurfaceVariant else PeekrPalette.warning,
            )
            Spacer(Modifier.weight(1f))
            SmallButton(if (paused) "Resume" else "Pause") { paused = !paused }
            SmallButton("Clear") { samples = emptyList() }
        }
        error?.let { ErrorText(it) }

        if (samples.isEmpty()) {
            EmptyState(if (running) "Collecting the first samples…" else "Start the app to see its performance")
            return@Column
        }

        val memory = samples.mapNotNull { it.memoryMb }
        val cpu = samples.mapNotNull { it.cpuPercent }
        val frames = samples.sumOf { it.frames ?: 0 }
        val janky = samples.sumOf { it.jankyFrames ?: 0 }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Memory (${source.memoryLabel})", memory.lastOrNull()?.let { "%.0f MB".format(it) }, memory.maxOrNull()?.let { "peak %.0f MB".format(it) })
                Stat("CPU", cpu.lastOrNull()?.let { "%.0f%%".format(it) }, cpu.takeIf { it.isNotEmpty() }?.let { "avg %.0f%% · peak %.0f%%".format(it.average(), it.max()) })
                if (source.supportsFrames) {
                    Stat(
                        "Janky frames",
                        if (frames > 0) "%.1f%%".format(janky * 100.0 / frames) else "–",
                        if (frames > 0) "$janky of $frames frames" else "No frames drawn yet; use the app",
                        warn = frames > 0 && janky * 100.0 / frames > 10,
                    )
                }
            }

            ChartCard("Memory · MB (${source.memoryLabel})") {
                LineChart(samples.map { it.memoryMb }, PeekrPalette.info, unit = "MB")
            }
            ChartCard("CPU · % of one core") {
                LineChart(samples.map { it.cpuPercent }, PeekrPalette.success, unit = "%")
            }
            if (source.supportsFrames) {
                ChartCard("Frames per sample · janky in orange") {
                    FrameChart(samples)
                }
            } else {
                Text(
                    "Frame timing isn't available for iOS Simulator apps from outside; use Instruments for that.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String?, detail: String?, warn: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(min = 180.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(label, fontSize = 12.sp, color = colors.onSurfaceVariant)
        Text(value ?: "–", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = if (warn) PeekrPalette.warning else colors.onSurface)
        detail?.let { Text(it, fontSize = 11.sp, color = colors.onSurfaceVariant) }
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 1000.dp)) {
        SectionLabel(title, Modifier.padding(bottom = 8.dp))
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(10.dp))
                .padding(12.dp),
        ) { content() }
    }
}

/** A round axis maximum: 1, 2 or 5 × 10^n, at least [value]. */
internal fun niceCeiling(value: Double): Double {
    if (value <= 0) return 1.0
    val magnitude = 10.0.pow(kotlin.math.floor(log10(value)))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }.first { it >= value }
}

@Composable
private fun LineChart(values: List<Double?>, color: Color, unit: String) {
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val max = niceCeiling((values.filterNotNull().maxOrNull() ?: 0.0) * 1.1)
    Canvas(Modifier.fillMaxWidth().height(160.dp)) {
        val left = 44.dp.toPx()
        val plot = Size(size.width - left, size.height - 4.dp.toPx())
        for (i in 0..2) {
            val y = plot.height * (1 - i / 2f)
            drawLine(grid, Offset(left, y), Offset(size.width, y), strokeWidth = 1f)
            val v = max * i / 2
            drawText(measurer, "${if (v >= 10 || v == 0.0) "%.0f".format(v) else "%.1f".format(v)} $unit", Offset(0f, (y - 7.dp.toPx()).coerceAtLeast(0f)), label)
        }
        val step = plot.width / (WINDOW - 1)
        // Newest sample on the right edge.
        val offset = WINDOW - values.size
        val path = Path()
        var started = false
        values.forEachIndexed { i, v ->
            if (v == null) {
                started = false
                return@forEachIndexed
            }
            val p = Offset(left + (offset + i) * step, plot.height * (1 - (v / max).toFloat()))
            if (started) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            started = true
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
        values.lastOrNull()?.let { v ->
            drawCircle(color, 3.5.dp.toPx(), Offset(left + (WINDOW - 1) * step, plot.height * (1 - (v / max).toFloat())))
        }
    }
}

@Composable
private fun FrameChart(samples: List<PerfSample>) {
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val smooth = PeekrPalette.info.copy(alpha = 0.55f)
    val janky = PeekrPalette.warning
    val label = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val max = niceCeiling((samples.maxOfOrNull { it.frames ?: 0 } ?: 0).toDouble())
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val left = 44.dp.toPx()
            val h = size.height - 4.dp.toPx()
            for (i in 0..2) {
                val y = h * (1 - i / 2f)
                drawLine(grid, Offset(left, y), Offset(size.width, y), strokeWidth = 1f)
                drawText(measurer, "%.0f".format(max * i / 2), Offset(0f, (y - 7.dp.toPx()).coerceAtLeast(0f)), label)
            }
            val slot = (size.width - left) / WINDOW
            val bar = (slot * 0.7f).coerceAtLeast(1f)
            val offset = WINDOW - samples.size
            samples.forEachIndexed { i, s ->
                val total = s.frames ?: return@forEachIndexed
                val bad = (s.jankyFrames ?: 0).coerceAtMost(total)
                val x = left + (offset + i) * slot
                val totalH = (h * total / max).toFloat()
                val badH = (h * bad / max).toFloat()
                drawRect(smooth, Offset(x, h - totalH), Size(bar, totalH - badH))
                if (bad > 0) drawRect(janky, Offset(x, h - badH), Size(bar, badH))
            }
        }
        Text(
            "Janky = missed its deadline (Android's own count). Frames only appear while something on screen changes.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
