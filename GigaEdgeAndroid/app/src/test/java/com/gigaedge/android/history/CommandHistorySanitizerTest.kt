package com.gigaedge.android.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandHistorySanitizerTest {

    @Test
    fun truncatesUserAndAssistantTextWithLimitAndEllipsis() {
        val longUser = "а".repeat(CommandHistorySanitizer.MAX_USER_TEXT + 20)
        val result = CommandHistorySanitizer.truncateText(longUser, CommandHistorySanitizer.MAX_USER_TEXT)
        assertEquals(CommandHistorySanitizer.MAX_USER_TEXT, result.length)
        assertTrue(result.endsWith("…"))
        assertEquals("коротко", CommandHistorySanitizer.truncateText("  коротко  ", 100))
        assertEquals("a\nb", CommandHistorySanitizer.truncateText("a\r\nb\u0000", 100))
    }

    @Test
    fun normalizesErrorCodeWithoutSecretsOrPayload() {
        assertEquals("mcp_call_error_-2", CommandHistorySanitizer.normalizeErrorCode("mcp_call_error_-2"))
        assertNull(CommandHistorySanitizer.normalizeErrorCode("engine error / secret=token"))
        assertNull(CommandHistorySanitizer.normalizeErrorCode("   "))
        assertNull(CommandHistorySanitizer.normalizeErrorCode("///"))
        assertNull(CommandHistorySanitizer.normalizeErrorCode("a".repeat(200)))
        assertEquals(64, CommandHistorySanitizer.normalizeErrorCode("a".repeat(64))!!.length)
    }

    @Test
    fun sanitizesToolNamesDeduplicatesAndLimits() {
        val input = (1..15).map { "tool_$it" } + listOf("tool_1", "bad tool/name")
        val result = CommandHistorySanitizer.sanitizeToolNames(input)
        assertEquals(CommandHistorySanitizer.MAX_TOOL_NAMES, result.size)
        assertTrue(result.contains("tool_1"))
        assertTrue(result.none { it.contains(' ') || it.contains('/') })
        assertEquals(listOf("badtoolname"), CommandHistorySanitizer.sanitizeToolNames(listOf("bad tool/name")))
    }

    @Test
    fun sanitizeEntryClampsLatencyAndRoom() {
        val entry = CommandHistoryEntry(
            timestampUtcMs = 123L,
            userText = "u".repeat(600),
            assistantText = "a".repeat(1200),
            resultType = HistoryResultType.SUCCESS,
            executionMode = HistoryExecutionMode.TEST_MCP,
            roomName = "  Комната  ",
            wakeSource = HistoryWakeSource.WAKE_WORD,
            totalLatencyMs = -5L,
            asrLatencyMs = 10L,
            llmLatencyMs = null,
            mcpLatencyMs = 20L,
            outputLatencyMs = -1L,
            toolNames = listOf("light.turn_on"),
            errorCode = "err code",
        )
        val clean = CommandHistorySanitizer.sanitizeEntry(entry)
        assertEquals(CommandHistorySanitizer.MAX_USER_TEXT, clean.userText.length)
        assertEquals(CommandHistorySanitizer.MAX_ASSISTANT_TEXT, clean.assistantText.length)
        assertEquals("Комната", clean.roomName)
        assertEquals(0L, clean.totalLatencyMs)
        assertEquals(0L, clean.outputLatencyMs)
        assertNull(clean.errorCode)
        assertEquals(listOf("light.turn_on"), clean.toolNames)
    }

    @Test
    fun retentionCutoffUsesDaysAndClampsRange() {
        val now = 100L * 24 * 3600 * 1000
        assertEquals(now - 24L * 3600 * 1000, CommandHistorySanitizer.retentionCutoffMs(now, 1))
        assertEquals(now - 7L * 24 * 3600 * 1000, CommandHistorySanitizer.retentionCutoffMs(now, 7))
        assertEquals(now - 30L * 24 * 3600 * 1000, CommandHistorySanitizer.retentionCutoffMs(now, 30))
        assertEquals(
            now - 30L * 24 * 3600 * 1000,
            CommandHistorySanitizer.retentionCutoffMs(now, 999),
        )
    }
}
