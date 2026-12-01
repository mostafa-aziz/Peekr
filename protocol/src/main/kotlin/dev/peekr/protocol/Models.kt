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
)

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

/** [value] is the string form; a STRING_SET is encoded as a JSON array. */
@Serializable
data class PrefEntry(val key: String, val type: PrefType, val value: String)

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
