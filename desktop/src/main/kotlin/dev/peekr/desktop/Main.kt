package dev.peekr.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.ui.App
import dev.peekr.desktop.ui.PeekrTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

fun main() = application {
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    val manager = remember { DeviceManager(scope).also { it.start() } }
    val updater = remember { Updater(scope).also { it.startBackgroundChecks() } }
    Window(
        onCloseRequest = {
            manager.shutdown()
            exitApplication()
        },
        title = "Peekr",
        state = rememberWindowState(width = 1400.dp, height = 900.dp),
    ) {
        PeekrTheme { App(manager, updater) }
    }
}
