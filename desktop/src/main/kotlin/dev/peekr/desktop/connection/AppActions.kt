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

    /** Languages offered in the picker, as (tag, label). */
    val languages: List<Pair<String, String>>
    val languageNote: String

    /** The app's own language, or null when it follows the device. */
    fun appLanguage(): String?

    /** Switches the app to [tag] (null: back to the device language) and restarts it so it shows. */
    fun setAppLanguage(tag: String?)

    /**
     * The device's screen reader (TalkBack on Android), or null where there's none to switch.
     * It's device-wide: it changes how every app is used, not just this one.
     */
    val screenReader: String? get() = null
    /** Shown in the screen reader card: what it does, or why it isn't available. */
    val screenReaderNote: String

    /** Whether the screen reader is on; null when it isn't installed. */
    fun screenReaderOn(): Boolean? = null
    fun setScreenReader(on: Boolean): Unit = throw UnsupportedOperationException("No screen reader to switch")

    /** iOS Simulator only: test push notifications. */
    val canSendPush: Boolean get() = false
    fun sendPush(payload: String): Unit = throw UnsupportedOperationException("Push notifications are iOS-only")
}

/** Languages most apps are tested in, plus right-to-left. */
private val COMMON_LANGUAGES = listOf(
    "en" to "English",
    "de" to "German",
    "fr" to "French",
    "es" to "Spanish",
    "ja" to "Japanese",
    "ar" to "Arabic (RTL)",
)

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

    // Android's pseudo-locales show untranslated strings (en-XA, [Ŀöñĝéŕ]) and mirrored layouts (ar-XB).
    override val languages = COMMON_LANGUAGES + listOf("en-XA" to "Pseudo: long text", "ar-XB" to "Pseudo: RTL")
    override val screenReader = "TalkBack"
    override val screenReaderNote =
        "Reads the screen aloud, to check what users of screen readers hear. While it's on: tap once to " +
            "select, double-tap to activate, scroll with two fingers. It applies to the whole device."

    override fun screenReaderOn(): Boolean? {
        if (TALKBACK_PACKAGE !in shell("pm list packages $TALKBACK_PACKAGE")) return null
        return enabledServices().any { it.startsWith("$TALKBACK_PACKAGE/") }
    }

    /** Adds or removes TalkBack from the enabled accessibility services, keeping any others (e.g. a password manager). */
    override fun setScreenReader(on: Boolean) {
        checkNotNull(screenReaderOn()) { "TalkBack isn't installed on this device. Install \"Android Accessibility Suite\" from the Play Store." }
        val others = enabledServices().filterNot { it.startsWith("$TALKBACK_PACKAGE/") }
        val services = if (on) others + TALKBACK_SERVICE else others
        if (services.isEmpty()) {
            shell("settings delete secure enabled_accessibility_services; settings put secure accessibility_enabled 0")
        } else {
            shell("settings put secure enabled_accessibility_services '${services.joinToString(":")}'; settings put secure accessibility_enabled 1")
        }
    }

    private fun enabledServices(): List<String> =
        shell("settings get secure enabled_accessibility_services").trim().split(':')
            .map { it.trim() }.filter { it.isNotEmpty() && it != "null" }

    override val languageNote =
        "Android 13+ per-app language; the app restarts its screens. Pseudo-locales only work in debug builds with pseudoLocalesEnabled."

    override fun appLanguage(): String? {
        requireAndroid13()
        val out = shell("cmd locale get-app-locales $pkg --user current")
        return Regex("""\[(.*)]""").find(out)?.groupValues?.get(1)?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun setAppLanguage(tag: String?) {
        requireAndroid13()
        val out = shell("cmd locale set-app-locales $pkg --user current --locales '${tag.orEmpty()}'").trim()
        check(!out.contains("Exception") && !out.contains("Error")) { out.lines().first() }
    }

    private fun requireAndroid13() {
        val sdk = shell("getprop ro.build.version.sdk").trim().toIntOrNull() ?: 0
        check(sdk >= 33) { "Per-app language needs Android 13 or newer (this device is API $sdk)" }
    }

    private fun label(id: String) = id.substringAfterLast('.').split('_')
        .joinToString(" ") { it.lowercase().replaceFirstChar(Char::uppercase) }

    private companion object {
        const val TALKBACK_PACKAGE = "com.google.android.marvin.talkback"
        const val TALKBACK_SERVICE = "$TALKBACK_PACKAGE/com.google.android.marvin.talkback.TalkBackService"
    }
}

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

    override val languages = COMMON_LANGUAGES
    override val languageNote = "Sets AppleLanguages for this app only, then relaunches it."

    override val screenReaderNote =
        "VoiceOver isn't available in the iOS Simulator. To check what it would read, use Accessibility " +
            "Inspector (Xcode → Open Developer Tool → Accessibility Inspector) and point it at the Simulator."

    private fun prefsDomain(): String =
        requireNotNull(dataFolder()) { "Couldn't find the app's data folder" }.resolve("Library/Preferences/$bundleId").absolutePath

    override fun appLanguage(): String? {
        val out = simctl.run("spawn", udid, "defaults", "read", prefsDomain(), "AppleLanguages")
        if (out.contains("does not exist")) return null
        // Prints an old-style plist array: ( fr, "en-US" )
        return out.removePrefix("(").lineSequence().map { it.trim().trim(',', '"', ')') }.firstOrNull { it.isNotEmpty() && it != "(" }
    }

    override fun setAppLanguage(tag: String?) {
        val domain = prefsDomain()
        if (tag == null) {
            simctl.run("spawn", udid, "defaults", "delete", domain, "AppleLanguages")
        } else {
            check(simctl.run("spawn", udid, "defaults", "write", domain, "AppleLanguages", "-array", tag))
        }
        // Apps read their language at launch.
        simctl.run("terminate", udid, bundleId)
        check(simctl.run("launch", udid, bundleId))
    }

    override val canSendPush = true

    override fun sendPush(payload: String) {
        PushPayloads.explainFailure(simctl.runWithInput(payload, "push", udid, bundleId, "-"), bundleId)?.let { throw it }
    }

    private fun check(output: String) {
        SimctlOutput.errorMessage(output)?.let { throw IllegalStateException(it) }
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
