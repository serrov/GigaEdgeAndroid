package com.gigaedge.android.history

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Единственный владелец записи/чтения SQLite журнала команд.
 * Все операции с БД выполняются на одном фоновом executor; ошибки SQLite логируются только
 * классом исключения и никогда не прерывают аудио/Runtime.
 */
class CommandHistoryRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val database = CommandHistoryDatabase(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dbExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GigaEdgeHistoryDb").apply { isDaemon = true }
    }

    /** Асинхронно добавляет запись и применяет retention + лимит записей в одной транзакции. */
    fun recordAsync(entry: CommandHistoryEntry, retentionDays: Int) {
        if (entry.userText.isBlank()) return
        val clean = CommandHistorySanitizer.sanitizeEntry(entry)
        submit {
            try {
                val db = database.writableDatabase
                db.beginTransaction()
                try {
                    db.insertOrThrow(CommandHistoryDatabase.TABLE, null, toValues(clean))
                    pruneStatements(db, retentionDays, System.currentTimeMillis())
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (error: Exception) {
                Log.w(TAG, "history write failed: ${error.javaClass.simpleName}")
            }
        }
    }

    /** Удаляет устаревшие записи по retention; вызывается только когда журнал включён. */
    fun enforceRetentionAsync(retentionDays: Int, onDone: ((Int) -> Unit)? = null) {
        submit {
            val removed = try {
                val db = database.writableDatabase
                var count = 0
                db.beginTransaction()
                try {
                    count = pruneStatements(db, retentionDays, System.currentTimeMillis())
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                count
            } catch (error: Exception) {
                Log.w(TAG, "history retention failed: ${error.javaClass.simpleName}")
                0
            }
            onDone?.let { callback -> mainHandler.post { callback(removed) } }
        }
    }

    /**
     * Читает записи с фильтром (новые первыми). Если [retentionDaysIfEnabled] не null, перед
     * чтением применяется retention (журнал включён); при выключенном журнале старые записи не трогаются.
     */
    fun queryAsync(
        filter: CommandHistoryFilter,
        retentionDaysIfEnabled: Int?,
        limit: Int = DEFAULT_UI_LIMIT,
        onDone: (List<CommandHistoryEntry>) -> Unit,
    ) {
        submit {
            val entries = try {
                val db = database.writableDatabase
                if (retentionDaysIfEnabled != null) {
                    db.beginTransaction()
                    try {
                        pruneStatements(db, retentionDaysIfEnabled, System.currentTimeMillis())
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                querySync(db, filter, limit)
            } catch (error: Exception) {
                Log.w(TAG, "history query failed: ${error.javaClass.simpleName}")
                emptyList()
            }
            mainHandler.post { onDone(entries) }
        }
    }

    fun deleteByIdAsync(id: Long, onDone: (Boolean) -> Unit) {
        submit {
            val deleted = try {
                val db = database.writableDatabase
                db.delete(CommandHistoryDatabase.TABLE, "${CommandHistoryDatabase.COL_ID} = ?", arrayOf(id.toString())) > 0
            } catch (error: Exception) {
                Log.w(TAG, "history delete failed: ${error.javaClass.simpleName}")
                false
            }
            mainHandler.post { onDone(deleted) }
        }
    }

    fun deleteAllAsync(onDone: (Int) -> Unit) {
        submit {
            val deleted = try {
                val db = database.writableDatabase
                var count = 0
                db.beginTransaction()
                try {
                    count = db.delete(CommandHistoryDatabase.TABLE, null, null)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                count
            } catch (error: Exception) {
                Log.w(TAG, "history clear failed: ${error.javaClass.simpleName}")
                0
            }
            mainHandler.post { onDone(deleted) }
        }
    }

    private fun submit(task: () -> Unit) {
        try {
            dbExecutor.execute(task)
        } catch (error: RejectedExecutionException) {
            Log.w(TAG, "history task rejected: ${error.javaClass.simpleName}")
        }
    }

    private fun pruneStatements(db: SQLiteDatabase, retentionDays: Int, nowMs: Long): Int {
        val cutoff = CommandHistorySanitizer.retentionCutoffMs(nowMs, retentionDays)
        val expired = db.delete(
            CommandHistoryDatabase.TABLE,
            "${CommandHistoryDatabase.COL_TIMESTAMP_UTC} < ?",
            arrayOf(cutoff.toString()),
        )
        val overflow = db.delete(
            CommandHistoryDatabase.TABLE,
            "${CommandHistoryDatabase.COL_ID} NOT IN (" +
                "SELECT ${CommandHistoryDatabase.COL_ID} FROM ${CommandHistoryDatabase.TABLE} " +
                "ORDER BY ${CommandHistoryDatabase.COL_TIMESTAMP_UTC} DESC, ${CommandHistoryDatabase.COL_ID} DESC " +
                "LIMIT ${CommandHistorySanitizer.MAX_RECORDS})",
            null,
        )
        return expired + overflow
    }

    private fun querySync(db: SQLiteDatabase, filter: CommandHistoryFilter, limit: Int): List<CommandHistoryEntry> {
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        filter.resultType?.let {
            clauses.add("${CommandHistoryDatabase.COL_RESULT_TYPE} = ?")
            args.add(it.name)
        }
        filter.executionMode?.let {
            clauses.add("${CommandHistoryDatabase.COL_EXECUTION_MODE} = ?")
            args.add(it.name)
        }
        val selection = if (clauses.isEmpty()) null else clauses.joinToString(" AND ")
        val safeLimit = limit.coerceIn(1, CommandHistorySanitizer.MAX_RECORDS).toString()
        val result = ArrayList<CommandHistoryEntry>()
        db.query(
            CommandHistoryDatabase.TABLE,
            CommandHistoryDatabase.ALL_COLUMNS,
            selection,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "${CommandHistoryDatabase.COL_TIMESTAMP_UTC} DESC, ${CommandHistoryDatabase.COL_ID} DESC",
            safeLimit,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(fromCursor(cursor))
            }
        }
        return result
    }

    private fun fromCursor(cursor: android.database.Cursor): CommandHistoryEntry {
        val id = cursor.getLong(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_ID))
        val timestamp = cursor.getLong(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_TIMESTAMP_UTC))
        val userText = cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_USER_TEXT)).orEmpty()
        val assistantText = cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_ASSISTANT_TEXT)).orEmpty()
        val resultType = HistoryResultType.fromStored(
            cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_RESULT_TYPE))
        )
        val mode = HistoryExecutionMode.fromStored(
            cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_EXECUTION_MODE))
        )
        val roomIndex = cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_ROOM_NAME)
        val roomName = if (cursor.isNull(roomIndex)) null else cursor.getString(roomIndex)
        val wakeSource = HistoryWakeSource.fromStored(
            cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_WAKE_SOURCE))
        )
        val errorIndex = cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_ERROR_CODE)
        val errorCode = if (cursor.isNull(errorIndex)) null else cursor.getString(errorIndex)
        val toolNames = parseToolNames(
            cursor.getString(cursor.getColumnIndexOrThrow(CommandHistoryDatabase.COL_TOOL_NAMES))
        )
        return CommandHistoryEntry(
            id = id,
            timestampUtcMs = timestamp,
            userText = userText,
            assistantText = assistantText,
            resultType = resultType,
            executionMode = mode,
            roomName = roomName,
            wakeSource = wakeSource,
            totalLatencyMs = nullableLong(cursor, CommandHistoryDatabase.COL_TOTAL_LATENCY_MS),
            asrLatencyMs = nullableLong(cursor, CommandHistoryDatabase.COL_ASR_LATENCY_MS),
            llmLatencyMs = nullableLong(cursor, CommandHistoryDatabase.COL_LLM_LATENCY_MS),
            mcpLatencyMs = nullableLong(cursor, CommandHistoryDatabase.COL_MCP_LATENCY_MS),
            outputLatencyMs = nullableLong(cursor, CommandHistoryDatabase.COL_OUTPUT_LATENCY_MS),
            toolNames = toolNames,
            errorCode = errorCode,
        )
    }

    private fun nullableLong(cursor: android.database.Cursor, column: String): Long? {
        val index = cursor.getColumnIndexOrThrow(column)
        return if (cursor.isNull(index)) null else cursor.getLong(index)
    }

    private fun parseToolNames(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i, "")
                if (value.isNotBlank()) result.add(value)
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun toValues(entry: CommandHistoryEntry): ContentValues = ContentValues().apply {
        put(CommandHistoryDatabase.COL_TIMESTAMP_UTC, entry.timestampUtcMs)
        put(CommandHistoryDatabase.COL_USER_TEXT, entry.userText)
        put(CommandHistoryDatabase.COL_ASSISTANT_TEXT, entry.assistantText)
        put(CommandHistoryDatabase.COL_RESULT_TYPE, entry.resultType.name)
        put(CommandHistoryDatabase.COL_EXECUTION_MODE, entry.executionMode.name)
        if (entry.roomName == null) putNull(CommandHistoryDatabase.COL_ROOM_NAME) else put(CommandHistoryDatabase.COL_ROOM_NAME, entry.roomName)
        put(CommandHistoryDatabase.COL_WAKE_SOURCE, entry.wakeSource.name)
        putNullableLong(CommandHistoryDatabase.COL_TOTAL_LATENCY_MS, entry.totalLatencyMs)
        putNullableLong(CommandHistoryDatabase.COL_ASR_LATENCY_MS, entry.asrLatencyMs)
        putNullableLong(CommandHistoryDatabase.COL_LLM_LATENCY_MS, entry.llmLatencyMs)
        putNullableLong(CommandHistoryDatabase.COL_MCP_LATENCY_MS, entry.mcpLatencyMs)
        putNullableLong(CommandHistoryDatabase.COL_OUTPUT_LATENCY_MS, entry.outputLatencyMs)
        put(CommandHistoryDatabase.COL_TOOL_NAMES, JSONArray(entry.toolNames).toString())
        if (entry.errorCode == null) putNull(CommandHistoryDatabase.COL_ERROR_CODE) else put(CommandHistoryDatabase.COL_ERROR_CODE, entry.errorCode)
    }

    private fun ContentValues.putNullableLong(key: String, value: Long?) {
        if (value == null) putNull(key) else put(key, value)
    }

    companion object {
        private const val TAG = "GigaEdgeHistory"
        const val DEFAULT_UI_LIMIT = 500
        const val EXPORT_LIMIT = CommandHistorySanitizer.MAX_RECORDS

        @Volatile
        private var instance: CommandHistoryRepository? = null

        fun getInstance(context: Context): CommandHistoryRepository =
            instance ?: synchronized(this) {
                instance ?: CommandHistoryRepository(context.applicationContext).also { instance = it }
            }
    }
}
