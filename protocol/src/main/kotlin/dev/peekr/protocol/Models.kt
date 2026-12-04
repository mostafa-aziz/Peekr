package dev.peekr.protocol

import kotlinx.serialization.Serializable

// ---- core ----

@Serializable
data class Hello(
    val protocolVersion: Int,
    val appName: String,
    val packageName: String,
    val versionName: String?,
    val deviceModel: String,
    val manufacturer: String,
    val sdkInt: Int,
    val plugins: List<String>,
)

// ---- logs ----

@Serializable
enum class LogLevel { VERBOSE, DEBUG, INFO, WARN, ERROR, ASSERT }

@Serializable
data class LogEntry(
    val time: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val pid: Int,
    val tid: Int,
)

// ---- network ----

@Serializable
data class HttpHeader(val name: String, val value: String)

@Serializable
data class NetworkRequest(
    val id: String,
    val timestamp: Long,
    val method: String,
    val url: String,
    val headers: List<HttpHeader>,
    val body: String? = null,
    val bodySize: Long = 0,
    val bodyTruncated: Boolean = false,
)

@Serializable
data class NetworkResponse(
    val id: String,
    val timestamp: Long,
    val durationMs: Long,
    val code: Int? = null,
    val message: String? = null,
    val protocol: String? = null,
    val headers: List<HttpHeader> = emptyList(),
    val body: String? = null,
    val bodySize: Long = 0,
    val bodyTruncated: Boolean = false,
    val error: String? = null,
    /** Set when the response came from a [MockRule] instead of the network. */
    val mockRuleId: String? = null,
)

@Serializable
data class NetworkReplay(val id: String)

// ---- mocks ----

@Serializable
enum class UrlMatch { CONTAINS, EXACT, REGEX }

/**
 * Serves a canned response for matching requests instead of hitting the network.
 * The first enabled rule that matches wins.
 */
@Serializable
data class MockRule(
    val id: String,
    val name: String = "",
    val enabled: Boolean = true,
    /** HTTP method to match, or null for any method. */
    val method: String? = null,
    val urlPattern: String,
    val match: UrlMatch = UrlMatch.CONTAINS,
    val statusCode: Int = 200,
    val headers: List<HttpHeader> = listOf(HttpHeader("Content-Type", "application/json")),
    val body: String = "",
    val delayMs: Long = 0,
) {
    /** Shared by the device (to serve mocks) and the desktop (to preview matches). */
    fun matches(requestMethod: String, url: String): Boolean {
        if (!enabled || urlPattern.isBlank()) return false
        if (method != null && !method.equals(requestMethod, ignoreCase = true)) return false
        return when (match) {
            UrlMatch.CONTAINS -> url.contains(urlPattern, ignoreCase = true)
            UrlMatch.EXACT -> url == urlPattern
            UrlMatch.REGEX -> runCatching { Regex(urlPattern).containsMatchIn(url) }.getOrDefault(false)
        }
    }
}

@Serializable
data class MockRuleList(
    val rules: List<MockRule>,
    /** Absent from SDKs older than 0.6, which can't simulate network conditions. */
    val conditions: NetworkConditions? = null,
)

/**
 * Makes matching requests slow, flaky or offline, to test loading states, retries and error
 * screens. Applied before mocks, so mocked responses are slowed down too.
 */
@Serializable
data class NetworkConditions(
    val enabled: Boolean = false,
    /** Extra time before each request goes out. */
    val delayMs: Long = 0,
    /** Share of requests (0-100) that fail with a timeout. */
    val failurePercent: Int = 0,
    /** Every matching request fails as if the device had no connection. */
    val offline: Boolean = false,
    /** Only URLs containing this text are affected; blank means every request. */
    val urlFilter: String = "",
) {
    fun appliesTo(url: String): Boolean =
        enabled && (urlFilter.isBlank() || url.contains(urlFilter.trim(), ignoreCase = true))

    val isNoop: Boolean get() = !offline && delayMs <= 0 && failurePercent <= 0
}

@Serializable
data class MockRuleId(val id: String)

// ---- database ----

@Serializable
data class DatabaseInfo(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val tables: List<String>,
)

@Serializable
data class DatabaseList(val databases: List<DatabaseInfo>)

@Serializable
data class QueryRequest(val database: String, val sql: String)

@Serializable
data class QueryResult(
    val columns: List<String> = emptyList(),
    val rows: List<List<String?>> = emptyList(),
    val rowsAffected: Int? = null,
    val truncated: Boolean = false,
)

// ---- preferences ----

@Serializable
enum class PrefType { STRING, INT, LONG, FLOAT, BOOLEAN, STRING_SET }

/**
 * [value] is the string form; a STRING_SET is encoded as a JSON array.
 * [readOnly] marks values Peekr can show but not edit (e.g. iOS dictionaries, dates and data).
 */
@Serializable
data class PrefEntry(val key: String, val type: PrefType, val value: String, val readOnly: Boolean = false)

@Serializable
data class PrefFile(val name: String, val entries: List<PrefEntry>)

@Serializable
data class PrefFileList(val files: List<PrefFile>)

/** Set [key] to [value] of [type]; a null [type] removes the key. */
@Serializable
data class PrefEdit(
    val file: String,
    val key: String,
    val type: PrefType? = null,
    val value: String? = null,
)

// ---- crashes ----

@Serializable
enum class CrashKind { JAVA_CRASH, NATIVE_CRASH, ANR }

@Serializable
data class CrashReport(
    val id: String,
    val timestamp: Long,
    val kind: CrashKind,
    val title: String,
    val stackTrace: String,
    val threadName: String? = null,
)

@Serializable
data class CrashList(val crashes: List<CrashReport>)

// ---- feature flags ----

@Serializable
enum class FlagType { BOOLEAN, STRING, NUMBER }

/** A flag Peekr knows about: imported from a file, or reported by the app (Android SDK). */
@Serializable
data class FlagDefinition(
    val key: String,
    val type: FlagType,
    /** The value the app uses when nothing is overridden, as a string; null when unknown. */
    val defaultValue: String? = null,
    val description: String = "",
    val group: String = "",
)

@Serializable
data class FlagDefinitionList(val flags: List<FlagDefinition>)

/**
 * Where overrides live, so they work with the SDK, without it (adb-only) and on iOS alike.
 * Values are always stored as strings ("true", "42.5", "text").
 */
object FeatureFlags {
    /** Android: a SharedPreferences file, one key per flag. */
    const val ANDROID_PREFS_FILE = "peekr_flags"
    /** iOS: keys in the app's standard UserDefaults. */
    const val IOS_KEY_PREFIX = "peekr.flag."
}

/** Cancels the WorkManager request with this id (a WorkSpec UUID). */
@Serializable
data class WorkCancel(val id: String)

/** The type of an intent extra, as `am start` and Intent.putExtra know them. */
@Serializable
enum class ExtraType { STRING, INT, LONG, BOOLEAN, FLOAT, DOUBLE }

@Serializable
data class LaunchExtra(val key: String, val type: ExtraType, val value: String)

/** Starts [activity] (a full class name) of the app, optionally with an action, data URI and extras. */
@Serializable
data class LaunchRequest(
    val activity: String,
    val action: String? = null,
    val data: String? = null,
    val extras: List<LaunchExtra> = emptyList(),
)
