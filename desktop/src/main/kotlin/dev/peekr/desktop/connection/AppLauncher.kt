package dev.peekr.desktop.connection

import dev.peekr.protocol.ExtraType
import dev.peekr.protocol.LaunchExtra
import dev.peekr.protocol.LaunchRequest
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files

/** Opening deep links and (on Android) the app's screens, with extras. */
interface AppLauncher {
    /** Link prefixes the app says it handles, e.g. "peekrsample://details". */
    fun declaredLinks(): List<String>

    /** Opens [url] the way tapping a link would; with [onlyThisApp], only this app may handle it. */
    fun openLink(url: String, onlyThisApp: Boolean)

    /** Null when the platform has launchable screens; otherwise why it doesn't. */
    val screensNote: String?
    fun screens(): List<AppScreen>

    /** Whether screens the app doesn't export can be opened (needs the SDK on Android). */
    val canOpenPrivateScreens: Boolean
    suspend fun launch(screen: AppScreen, action: String?, data: String?, extras: List<LaunchExtra>)
}

/**
 * Android: deep links and exported screens through `am start` (any debuggable app); private screens
 * through the SDK, which opens them from inside the app. Screens and links come from the APK's manifest.
 */
class AndroidAppLauncher(
    private val adb: Adb,
    private val serial: String,
    private val pkg: String,
    private val connection: AppConnection?,
) : AppLauncher {
    @Volatile private var manifest: AppManifest? = null

    private fun manifest(): AppManifest = manifest ?: run {
        val remote = adb.shell(serial, "pm path $pkg").lines().map { it.trim().removePrefix("package:") }
            .firstOrNull { it.endsWith("base.apk") } ?: error("Couldn't find $pkg's APK on the device")
        val local = Files.createTempFile("peekr-apk", ".apk").toFile()
        try {
            check(adb.pull(serial, remote, local)) { "Couldn't copy $pkg's APK from the device" }
            ApkManifest.read(local).also { manifest = it }
        } finally {
            local.delete()
        }
    }

    override fun declaredLinks() = manifest().deepLinks

    override fun openLink(url: String, onlyThisApp: Boolean) {
        val out = adb.shell(serial, "am start -W -a android.intent.action.VIEW -d ${quote(url)}${if (onlyThisApp) " -p $pkg" else ""}")
        failure(out)?.let { throw IllegalStateException(if ("unable to resolve" in it.lowercase() && onlyThisApp) "$pkg doesn't handle this link. Check the link, or allow other apps to open it." else it) }
    }

    override val screensNote: String? = null
    override fun screens() = manifest().screens
    override val canOpenPrivateScreens get() = connection != null

    override suspend fun launch(screen: AppScreen, action: String?, data: String?, extras: List<LaunchExtra>) {
        extras.forEach(::validate)
        if (!screen.exported) {
            val conn = connection ?: error(
                "${screen.shortName} is private to the app (not exported), so Android only lets the app itself open it. " +
                    "Add the Peekr SDK to open private screens.",
            )
            conn.request(Plugins.LAUNCH, Methods.LAUNCH_ACTIVITY, PeekrProtocol.toPayload(LaunchRequest(screen.name, action, data, extras)))
            return
        }
        val command = buildString {
            append("am start -W -n ").append(quote("$pkg/${screen.name}"))
            action?.takeIf { it.isNotBlank() }?.let { append(" -a ").append(quote(it)) }
            data?.takeIf { it.isNotBlank() }?.let { append(" -d ").append(quote(it)) }
            extras.forEach { e -> append(' ').append(flag(e.type)).append(' ').append(quote(e.key)).append(' ').append(quote(e.value.trim())) }
        }
        failure(adb.shell(serial, command))?.let { throw IllegalStateException(it) }
    }

    // "Warning: Activity not started, … delivered to currently running top-most instance" means the screen
    // was already showing and got the intent: that's a success, so only errors count.
    private fun failure(out: String): String? =
        out.lines().map { it.trim() }.firstOrNull { it.startsWith("Error") || "Exception" in it }
            ?.removePrefix("Error: ")?.substringAfter("Exception: ")

    companion object {
        internal fun quote(s: String) = AndroidAppFiles.quote(s)

        private fun flag(type: ExtraType) = when (type) {
            ExtraType.STRING -> "--es"
            ExtraType.INT -> "--ei"
            ExtraType.LONG -> "--el"
            ExtraType.BOOLEAN -> "--ez"
            ExtraType.FLOAT -> "--ef"
            ExtraType.DOUBLE -> "--ed"
        }

        /** Rejects values that wouldn't parse as their type, with a message naming the extra. */
        fun validate(e: LaunchExtra) {
            require(e.key.isNotBlank()) { "An extra has no name" }
            val v = e.value.trim()
            val ok = when (e.type) {
                ExtraType.STRING -> true
                ExtraType.INT -> v.toIntOrNull() != null
                ExtraType.LONG -> v.toLongOrNull() != null
                ExtraType.BOOLEAN -> v == "true" || v == "false"
                ExtraType.FLOAT, ExtraType.DOUBLE -> v.toDoubleOrNull() != null
            }
            require(ok) { "\"${e.key}\" should be ${e.type.name.lowercase()}, but is \"${e.value}\"" }
        }
    }
}

/**
 * iOS Simulator: links open with `simctl openurl`. The app's URL schemes come from its Info.plist.
 * iOS has no separately launchable screens; apps route links to their screens themselves.
 */
class SimulatorAppLauncher(private val simctl: Simctl, private val udid: String, private val bundleId: String) : AppLauncher {

    override fun declaredLinks(): List<String> {
        val app = simctl.run("get_app_container", udid, bundleId).trim().takeIf { it.endsWith(".app") } ?: return emptyList()
        val json = runCommand(listOf("/usr/bin/plutil", "-convert", "json", "-o", "-", "$app/Info.plist"), 10)
        return runCatching {
            Json.parseToJsonElement(json).jsonObject["CFBundleURLTypes"]?.jsonArray.orEmpty()
                .flatMap { it.jsonObject["CFBundleURLSchemes"]?.jsonArray.orEmpty() }
                .map { it.jsonPrimitive.content + "://" }
        }.getOrDefault(emptyList())
    }

    override fun openLink(url: String, onlyThisApp: Boolean) {
        SimctlOutput.errorMessage(simctl.run("openurl", udid, url))?.let { throw IllegalStateException(it) }
    }

    override val screensNote =
        "iOS apps don't have screens that can be opened from outside; they open screens from links. " +
            "Use a deep link (URL scheme or universal link) to reach a screen."

    override fun screens(): List<AppScreen> = emptyList()
    override val canOpenPrivateScreens = false
    override suspend fun launch(screen: AppScreen, action: String?, data: String?, extras: List<LaunchExtra>) =
        error("iOS apps can't be opened at a specific screen from outside")
}

@Serializable
data class SavedLink(val name: String, val url: String)

@Serializable
data class SavedLaunch(
    val name: String,
    val activity: String,
    val action: String? = null,
    val data: String? = null,
    val extras: List<LaunchExtra> = emptyList(),
)

@Serializable
data class LaunchBook(val links: List<SavedLink> = emptyList(), val launches: List<SavedLaunch> = emptyList())

/** Saved links and screen launches per app, in ~/.peekr/launch/<app id>.json. */
object LaunchStore {
    private val dir = File(System.getProperty("user.home"), ".peekr/launch")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private fun file(appId: String) = File(dir, "${appId.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")

    fun load(appId: String): LaunchBook =
        runCatching { json.decodeFromString(LaunchBook.serializer(), file(appId).readText()) }.getOrDefault(LaunchBook())

    fun save(appId: String, book: LaunchBook) {
        dir.mkdirs()
        file(appId).writeText(json.encodeToString(LaunchBook.serializer(), book))
    }
}
