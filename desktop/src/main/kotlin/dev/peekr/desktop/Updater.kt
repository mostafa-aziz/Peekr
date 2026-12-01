package dev.peekr.desktop

import dev.hydraulic.conveyor.control.SoftwareUpdateController
import dev.hydraulic.conveyor.control.SoftwareUpdateController.Availability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

/**
 * Manual and periodic update checks through Conveyor's control API.
 * Installed copies also update themselves on launch; this covers a long-running session.
 */
class Updater(private val scope: CoroutineScope) {

    sealed interface State {
        /** Running from source / not installed by Conveyor: nothing to update. */
        data object NotPackaged : State
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        /** [canInstall] is false where the OS updates the app itself (Linux uses apt). */
        data class Available(val current: String, val latest: String, val canInstall: Boolean) : State
        data class Failed(val message: String) : State
        data object Installing : State
    }

    // Null when the app isn't running from a Conveyor-installed package (e.g. ./gradlew :desktop:run).
    private val controller: SoftwareUpdateController? = runCatching { SoftwareUpdateController.getInstance() }.getOrNull()

    private val _state = MutableStateFlow(if (controller?.currentVersion == null) State.NotPackaged else State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Quietly checks shortly after launch and then every few hours, so a new release shows up as a badge. */
    fun startBackgroundChecks() {
        if (controller?.currentVersion == null) return
        scope.launch {
            delay(15_000)
            while (isActive) {
                if (_state.value !is State.Available && _state.value !is State.Installing) check(quiet = true)
                delay(BACKGROUND_INTERVAL_MS)
            }
        }
    }

    fun check(quiet: Boolean = false) {
        val controller = controller ?: return
        val current = controller.currentVersion ?: return
        if (!quiet) _state.value = State.Checking
        scope.launch(Dispatchers.IO) {
            _state.value = try {
                val latest = controller.currentVersionFromRepository
                when {
                    latest == null -> State.Failed("Couldn't read the latest version")
                    latest > current -> State.Available(
                        current = current.version,
                        latest = latest.version,
                        canInstall = controller.canTriggerUpdateCheckUI() == Availability.AVAILABLE,
                    )
                    else -> State.UpToDate(current.version)
                }
            } catch (e: Exception) {
                if (quiet) _state.value else State.Failed(e.message ?: "Update check failed")
            }
        }
    }

    /**
     * Windows: Peekr closes, updates and reopens. macOS: downloads, applies and restarts.
     * Where the OS manages updates (Linux), opens the release page instead.
     */
    fun install() {
        val state = _state.value as? State.Available ?: return
        if (!state.canInstall) {
            runCatching { Desktop.getDesktop().browse(URI(RELEASES_URL)) }
            return
        }
        _state.value = State.Installing
        scope.launch(Dispatchers.IO) {
            runCatching { controller?.triggerUpdateCheckUI() }
                .onFailure { _state.value = State.Failed(it.message ?: "Couldn't start the update") }
        }
    }

    private companion object {
        const val BACKGROUND_INTERVAL_MS = 4 * 60 * 60 * 1000L
        const val RELEASES_URL = "https://github.com/mostafa-aziz/Peekr/releases/latest"
    }
}
