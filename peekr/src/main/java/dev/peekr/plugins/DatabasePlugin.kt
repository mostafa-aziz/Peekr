package dev.peekr.plugins

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.DatabaseInfo
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.QueryRequest
import dev.peekr.protocol.QueryResult
import kotlinx.serialization.json.JsonElement

/**
 * Inspects every SQLite database in the app's databases dir. Room databases are plain
 * SQLite files, so they work out of the box. Each request opens its own short-lived
 * connection; with WAL (Room's default) this runs alongside the app's own connection.
 */
internal class DatabasePlugin(private val context: Context) : PeekrPlugin {
    override val id = Plugins.DATABASE

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.DB_LIST -> PeekrProtocol.toPayload(listDatabases())
        Methods.DB_QUERY -> PeekrProtocol.toPayload(query(PeekrProtocol.fromPayload(payload)))
        else -> super.handle(method, payload)
    }

    private fun listDatabases(): DatabaseList {
        val names = context.databaseList()
            .filterNot { name -> SIDE_FILES.any { name.endsWith(it) } }
            .sorted()
        val dbs = names.mapNotNull { name ->
            val file = context.getDatabasePath(name)
            if (!file.isFile) return@mapNotNull null
            val tables = runCatching {
                open(name, readOnly = true).use { db ->
                    db.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type IN ('table','view') ORDER BY name",
                        null,
                    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                }
            }.getOrDefault(emptyList())
            DatabaseInfo(name = name, path = file.absolutePath, sizeBytes = file.length(), tables = tables)
        }
        return DatabaseList(dbs)
    }

    private fun query(request: QueryRequest): QueryResult {
        val sql = request.sql.trim().trimEnd(';')
        require(sql.isNotEmpty()) { "Empty query" }
        val firstWord = sql.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("--") }
            ?.substringBefore(' ')
            ?.uppercase()
            .orEmpty()

        return if (firstWord in READ_STATEMENTS) {
            open(request.database, readOnly = true).use { db ->
                db.rawQuery(sql, null).use { it.toResult() }
            }
        } else {
            open(request.database, readOnly = false).use { db ->
                db.compileStatement(sql).use { QueryResult(rowsAffected = it.executeUpdateDelete()) }
            }
        }
    }

    private fun open(name: String, readOnly: Boolean): SQLiteDatabase {
        val file = context.getDatabasePath(name)
        require(file.isFile) { "No database named '$name'" }
        val flags = if (readOnly) SQLiteDatabase.OPEN_READONLY else SQLiteDatabase.OPEN_READWRITE
        return SQLiteDatabase.openDatabase(file.absolutePath, null, flags)
    }

    private fun Cursor.toResult(): QueryResult {
        val columns = columnNames.toList()
        val rows = ArrayList<List<String?>>()
        while (rows.size < MAX_ROWS && moveToNext()) {
            rows += columns.indices.map { i ->
                when (getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> null
                    Cursor.FIELD_TYPE_BLOB -> "<blob ${getBlob(i).size} bytes>"
                    else -> getString(i)
                }
            }
        }
        return QueryResult(columns = columns, rows = rows, truncated = !isAfterLast && count > MAX_ROWS)
    }

    companion object {
        private const val MAX_ROWS = 1_000
        private val SIDE_FILES = listOf("-journal", "-wal", "-shm")
        private val READ_STATEMENTS = setOf("SELECT", "PRAGMA", "WITH", "EXPLAIN")
    }
}
