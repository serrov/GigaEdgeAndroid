package com.gigaedge.android.history

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** SQLiteOpenHelper без Room (ТЗ 0.7.0, раздел 12.2). */
class CommandHistoryDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_TIMESTAMP_UTC INTEGER NOT NULL,
                $COL_USER_TEXT TEXT NOT NULL,
                $COL_ASSISTANT_TEXT TEXT NOT NULL,
                $COL_RESULT_TYPE TEXT NOT NULL,
                $COL_EXECUTION_MODE TEXT NOT NULL,
                $COL_ROOM_NAME TEXT,
                $COL_WAKE_SOURCE TEXT NOT NULL,
                $COL_TOTAL_LATENCY_MS INTEGER,
                $COL_ASR_LATENCY_MS INTEGER,
                $COL_LLM_LATENCY_MS INTEGER,
                $COL_MCP_LATENCY_MS INTEGER,
                $COL_OUTPUT_LATENCY_MS INTEGER,
                $COL_TOOL_NAMES TEXT NOT NULL DEFAULT '[]',
                $COL_ERROR_CODE TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_command_history_timestamp ON $TABLE($COL_TIMESTAMP_UTC)")
        db.execSQL("CREATE INDEX idx_command_history_result_type ON $TABLE($COL_RESULT_TYPE)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Версия 1 — первая схема; будущие миграции добавляются сюда без потери данных.
    }

    companion object {
        const val DATABASE_NAME = "command_history.db"
        const val DATABASE_VERSION = 1
        const val TABLE = "command_history"
        const val COL_ID = "id"
        const val COL_TIMESTAMP_UTC = "timestamp_utc"
        const val COL_USER_TEXT = "user_text"
        const val COL_ASSISTANT_TEXT = "assistant_text"
        const val COL_RESULT_TYPE = "result_type"
        const val COL_EXECUTION_MODE = "execution_mode"
        const val COL_ROOM_NAME = "room_name"
        const val COL_WAKE_SOURCE = "wake_source"
        const val COL_TOTAL_LATENCY_MS = "total_latency_ms"
        const val COL_ASR_LATENCY_MS = "asr_latency_ms"
        const val COL_LLM_LATENCY_MS = "llm_latency_ms"
        const val COL_MCP_LATENCY_MS = "mcp_latency_ms"
        const val COL_OUTPUT_LATENCY_MS = "output_latency_ms"
        const val COL_TOOL_NAMES = "tool_names"
        const val COL_ERROR_CODE = "error_code"

        val ALL_COLUMNS = arrayOf(
            COL_ID,
            COL_TIMESTAMP_UTC,
            COL_USER_TEXT,
            COL_ASSISTANT_TEXT,
            COL_RESULT_TYPE,
            COL_EXECUTION_MODE,
            COL_ROOM_NAME,
            COL_WAKE_SOURCE,
            COL_TOTAL_LATENCY_MS,
            COL_ASR_LATENCY_MS,
            COL_LLM_LATENCY_MS,
            COL_MCP_LATENCY_MS,
            COL_OUTPUT_LATENCY_MS,
            COL_TOOL_NAMES,
            COL_ERROR_CODE,
        )
    }
}
