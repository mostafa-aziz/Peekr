package dev.peekr.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/**
 * Wire format shared by the Android SDK and the desktop app.
 *
 * Every frame is one [Envelope] encoded as JSON text over a WebSocket.
 * - Events: device -> desktop, `id == null` (e.g. a new log line).
 * - Requests: desktop -> device, `id != null`.
 * - Responses: device -> desktop, `method == "response"`, same `id`, `payload` or `error`.
 */
@Serializable
data class Envelope(
    val plugin: String,
    val method: String,
    val id: Long? = null,
    val payload: JsonElement = JsonNull,
    val error: String? = null,
)

object PeekrProtocol {
    const val VERSION = 1

    /** The device listens on the first free port in [DEFAULT_PORT] until DEFAULT_PORT + PORT_RANGE - 1. */
    const val DEFAULT_PORT = 8765
    const val PORT_RANGE = 5

    const val RESPONSE = "response"

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)

    fun decode(text: String): Envelope = json.decodeFromString(Envelope.serializer(), text)

    inline fun <reified T> toPayload(value: T): JsonElement = json.encodeToJsonElement(value)

    inline fun <reified T> fromPayload(element: JsonElement): T = json.decodeFromJsonElement(element)
}

object Plugins {
    const val CORE = "core"
    const val LOGS = "logs"
    const val NETWORK = "network"
    const val DATABASE = "database"
    const val PREFERENCES = "preferences"
    const val CRASHES = "crashes"
    const val MOCKS = "mocks"
    const val FLAGS = "flags"
    const val WORK = "work"
    const val LAUNCH = "launch"
}

object Methods {
    // core
    const val HELLO = "hello"

    // logs
    const val LOG_ENTRY = "entry"

    // network
    const val NETWORK_REQUEST = "request"
    const val NETWORK_RESPONSE = "response_received"
    /** Desktop -> device: run a captured request again through the app's own OkHttpClient. */
    const val NETWORK_REPLAY = "replay"

    // database
    const val DB_LIST = "list"
    const val DB_QUERY = "query"

    // preferences
    const val PREFS_LIST = "list"
    const val PREFS_EDIT = "edit"
    const val PREFS_FILE_CHANGED = "fileChanged"

    // crashes
    const val CRASHES_LIST = "list"
    const val CRASHES_CLEAR = "clear"

    // mocks (each returns the full MockRuleList)
    const val MOCKS_LIST = "list"
    const val MOCKS_SAVE = "save"
    const val MOCKS_DELETE = "delete"
    /** Sets [NetworkConditions]; also returns the full MockRuleList. */
    const val MOCKS_CONDITIONS = "conditions"

    // flags: the flags the app has read so far (FlagDefinitionList)
    const val FLAGS_LIST = "list"

    // work: WorkManager actions that need code in the app (listing and running work go through adb)
    /** Desktop -> device: cancel one WorkManager request ([WorkCancel]). */
    const val WORK_CANCEL = "cancel"

    // launch: opening the app's own screens, including ones it doesn't export
    /** Desktop -> device: start one of the app's activities ([LaunchRequest]). */
    const val LAUNCH_ACTIVITY = "activity"
}
