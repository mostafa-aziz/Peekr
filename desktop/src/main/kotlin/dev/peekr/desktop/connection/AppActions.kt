package dev.peekr.desktop.connection

import java.io.File

/** [granted] is null when the platform can't report the current state (the iOS Simulator). */
data class AppPermission(val id: String, val label: String, val granted: Boolean?)

/** Things you can do *to* an app: restart it, wipe it, change its permissions. */
interface AppActions {
    /** Shown under the permissions list, e.g. platform limitations. */
    val permissionsNote: String?
    val canResetPermissions: Boolean

    fun restart()
    fun stop()
    /** Deletes the app's databases, preferences and files. */
    fun clearData()
    fun permissions(): List<AppPermission>
    fun setPermission(id: String, grant: Boolean)
    fun resetPermissions()
}

/** Android, over adb. Works for any installed app, with or without the SDK. */
class AdbAppActions(private val adb: Adb, private val serial: String, private val pkg: String) : AppActions {
    override val permissionsNote = "Runtime permissions the app declares. Revoking one stops the app (Android's rule)."
    override val canResetPermissions = false

    private fun shell(cmd: String) = adb.shell(serial, cmd)

    override fun restart() {
        shell("am force-stop $pkg")
        shell("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
    }

    override fun stop() {
        shell("am force-stop $pkg")
    }

    override fun clearData() {
        val out = shell("pm clear $pkg").trim()
        check(out.contains("Success")) { "Couldn't clear data: $out" }
    }

    /** Parses the "runtime permissions:" block of `dumpsys package`. */
    override fun permissions(): List<AppPermission> {
        val lines = shell("dumpsys package $pkg").lines()
        val start = lines.indexOfFirst { it.trim() == "runtime permissions:" }
        if (start < 0) return emptyList()
        return lines.drop(start + 1)
            .takeWhile { it.trim().matches(Regex("""[\w.]+: granted=(true|false).*""")) }
            .map { line ->
                val id = line.trim().substringBefore(':')
                AppPermission(id, label(id), granted = line.contains("granted=true"))
            }
            .distinctBy { it.id }
            .sortedBy { it.label }
    }

    override fun setPermission(id: String, grant: Boolean) {
        val out = shell("pm ${if (grant) "grant" else "revoke"} $pkg $id").trim()
        check(!out.contains("Exception") && !out.contains("Error", ignoreCase = false)) { out.lines().first() }
    }

    override fun resetPermissions() = throw UnsupportedOperationException()

    private fun label(id: String) = id.substringAfterLast('.').split('_')
        .joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercase) }
}

/** iOS Simulator, through `xcrun simctl`. */
class SimulatorAppActions(
    private val simctl: Simctl,
    private val udid: String,
    private val bundleId: String,
    private val dataFolder: () -> File?,
) : AppActions {
    override val permissionsNote =
        "The Simulator doesn't report the current permission state, so use Grant, Revoke or Reset. " +
            "Notification permission can't be changed from outside the app."
    override val canResetPermissions = true

    override fun restart() {
        simctl.run("terminate", udid, bundleId)
        check(simctl.run("launch", udid, bundleId))
    }

    override fun stop() {
        simctl.run("terminate", udid, bundleId)
    }

    /** Stops the app, forgets its UserDefaults and empties its sandbox (Documents, Library, tmp). */
    override fun clearData() {
        val root = requireNotNull(dataFolder()) { "Couldn't find the app's data folder" }
        simctl.run("terminate", udid, bundleId)
        simctl.run("spawn", udid, "defaults", "delete", root.resolve("Library/Preferences/$bundleId").absolutePath)
        listOf("Documents", "Library", "tmp").map(root::resolve).filter(File::isDirectory).forEach { dir ->
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    override fun permissions(): List<AppPermission> = SERVICES.map { (id, label) -> AppPermission(id, label, granted = null) }

    override fun setPermission(id: String, grant: Boolean) {
        check(simctl.run("privacy", udid, if (grant) "grant" else "revoke", id, bundleId))
    }

    override fun resetPermissions() {
        check(simctl.run("privacy", udid, "reset", "all", bundleId))
    }

    private fun check(output: String) {
        val problem = output.lines().firstOrNull { it.contains("error", true) || it.contains("Invalid") || it.contains("Usage:") }
        if (problem != null) throw IllegalStateException(problem.trim())
    }

    private companion object {
        /** Services `simctl privacy` can change. */
        val SERVICES = listOf(
            "location" to "Location (while using)",
            "location-always" to "Location (always)",
            "photos" to "Photos",
            "photos-add" to "Photos (add only)",
            "camera" to "Camera",
            "microphone" to "Microphone",
            "contacts" to "Contacts",
            "calendar" to "Calendar",
            "reminders" to "Reminders",
            "media-library" to "Media library",
            "motion" to "Motion & fitness",
            "siri" to "Siri",
        )
    }
}
