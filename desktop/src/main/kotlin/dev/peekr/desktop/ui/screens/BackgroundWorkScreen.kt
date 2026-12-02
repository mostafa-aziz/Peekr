package dev.peekr.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.peekr.desktop.connection.AndroidBackgroundWork
import dev.peekr.desktop.connection.BackgroundTask
import dev.peekr.desktop.ui.EmptyState
import dev.peekr.desktop.ui.ErrorText
import dev.peekr.desktop.ui.Mono
import dev.peekr.desktop.ui.PeekrPalette
import dev.peekr.desktop.ui.Pill
import dev.peekr.desktop.ui.SmallButton
import dev.peekr.desktop.ui.Toolbar
import dev.peekr.desktop.ui.WithTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackgroundWorkScreen(source: AndroidBackgroundWork?) {
    if (source == null) {
        EmptyState("Not available", "Background work is read over adb, which wasn't found.")
        return
    }
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<BackgroundTask>?>(null) }
    var showFinished by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }

    suspend fun reload() {
        runCatching { source.load() }
            .onSuccess { tasks = it; error = null }
            .onFailure { error = "Couldn't read background work: ${it.message}" }
    }
    // Refresh every few seconds: jobs become ready, run and finish on their own.
    LaunchedEffect(refreshTick) {
        while (true) {
            reload()
            delay(4_000)
        }
    }

    fun act(done: String, action: suspend () -> Unit) = scope.launch {
        runCatching { withContext(Dispatchers.IO) { action() } }
            .onSuccess { message = done; error = null }
            .onFailure { error = it.message; message = null }
        delay(800) // let the app pick it up before reading the new state
        refreshTick++
    }

    val all = tasks
    val visible = all.orEmpty().filter { showFinished || !it.finished }
    val finishedCount = all.orEmpty().count { it.finished }

    Column(Modifier.fillMaxSize()) {
        Toolbar {
            Text("WorkManager and JobScheduler", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            WithTooltip("Also show WorkManager work that succeeded, failed or was cancelled") {
                Pill("Finished ($finishedCount)", selected = showFinished) { showFinished = !showFinished }
            }
            message?.let { Text(it, fontSize = 12.sp, color = PeekrPalette.success, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Spacer(Modifier.weight(1f))
            SmallButton("Refresh") { refreshTick++ }
        }
        error?.let { Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { ErrorText(it) } }
        when {
            all == null -> EmptyState("Reading background work…")
            visible.isEmpty() -> EmptyState(
                if (all.isEmpty()) "No background work scheduled" else "Nothing pending",
                "Work the app schedules with WorkManager or JobScheduler shows up here, " +
                    "with what it's waiting for and a button to run it now.",
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(visible, key = { it.key }) { task ->
                    TaskCard(
                        task,
                        canCancel = !task.isWorkManager || source.canCancelWork,
                        onRun = { act("Started ${task.name}") { source.runNow(task) } },
                        onCancel = { act("Cancelled ${task.name}") { source.cancel(task) } },
                    )
                }
                if (visible.any { it.isWorkManager } && !source.canCancelWork) {
                    item {
                        Text(
                            "Cancelling WorkManager work needs the Peekr SDK in the app: cancelling only the system job " +
                                "would be undone the next time the app starts.",
                            fontSize = 12.sp,
                            color = PeekrPalette.muted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskCard(task: BackgroundTask, canCancel: Boolean, onRun: () -> Unit, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val stateColor = when (task.state) {
        "Running", "Ready" -> PeekrPalette.success
        "Succeeded" -> PeekrPalette.muted
        "Failed" -> PeekrPalette.danger
        "Cancelled" -> PeekrPalette.muted
        else -> PeekrPalette.warning
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WithTooltip(task.fullName) {
                Text(task.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Badge(if (task.isWorkManager) "WorkManager" else "JobScheduler", PeekrPalette.info)
            Badge(task.state, stateColor)
            Spacer(Modifier.weight(1f))
            if (!task.finished) {
                WithTooltip(
                    if (task.canRun) "Start it now, even if its constraints or delay aren't met yet"
                    else "Not scheduled with JobScheduler right now, so there's nothing to start",
                ) {
                    SmallButton("Run now", enabled = task.canRun, onClick = onRun)
                }
                WithTooltip(if (canCancel) "Cancel this work" else "Needs the Peekr SDK in the app") {
                    SmallButton("Cancel", enabled = canCancel, onClick = onCancel)
                }
            }
        }
        val facts = buildList {
            task.schedule?.let { add("Repeats $it") }
            task.job?.earliest?.takeIf { !task.finished }?.let { add("Earliest run $it") }
            task.work?.uniqueNames?.takeIf { it.isNotEmpty() }?.let { add("Name: ${it.joinToString()}") }
            task.work?.tags?.takeIf { it.isNotEmpty() }?.let { add("Tags: ${it.joinToString()}") }
            task.work?.runAttempts?.takeIf { it > 0 }?.let { add("$it failed attempt${if (it == 1) "" else "s"}") }
            task.job?.let { add("Job id ${it.id}") }
        }
        if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), fontSize = 12.sp, color = colors.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                "Needs: " + task.constraints.ifEmpty { listOf("nothing") }.joinToString(),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
            val waiting = task.job?.waitingFor.orEmpty()
            if (waiting.isNotEmpty() && !task.finished) {
                Text("Waiting for: ${waiting.joinToString()}", fontSize = 12.sp, color = PeekrPalette.warning)
            }
        }
        if (task.work != null) Text(task.work.id, fontSize = 11.sp, fontFamily = Mono, color = PeekrPalette.muted)
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
