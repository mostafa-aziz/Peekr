package dev.peekr.desktop.connection

import dev.peekr.protocol.CrashList
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefFile
import dev.peekr.protocol.QueryResult
import kotlinx.coroutines.flow.StateFlow

/**
 * An app Peekr can inspect. Either:
 * - [AppConnection]: the app includes the Peekr SDK (every feature, live), or
 * - [AdbAppSession]: any debuggable app, inspected over plain adb (no network/mocks).
 */
interface AppTarget {
    /** Stable identity across scans, used to keep the selection. */
    val key: String
    val serial: String
    val packageName: String
    val hasSdk: Boolean

    val title: StateFlow<String>
    val subtitle: StateFlow<String>
    val isAlive: StateFlow<Boolean>

    val logs: StateFlow<List<LogEntry>>
    fun clearLogs()

    suspend fun listDatabases(): DatabaseList
    suspend fun query(database: String, sql: String): QueryResult
    /** False when only reads are possible (adb-only works on a copy of the database). */
    val canWriteDatabase: Boolean

    val prefs: StateFlow<List<PrefFile>>
    suspend fun refreshPrefs()
    suspend fun editPref(edit: PrefEdit)
    /** Explains side effects of editing (e.g. the app restarts), or null when edits are live. */
    val prefEditNote: String?

    suspend fun listCrashes(): CrashList
    suspend fun clearCrashes()

    fun close()
}
