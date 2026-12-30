package com.gigaedge.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMigrationTest {

    @Test
    fun defaultsMatchUserChoice() {
        val defaults = SettingsMigration.decode(emptyMap())
        assertEquals(ReplyOutputMode.VOICE, defaults.replyOutputMode)
        assertEquals(ReplyStyle.NORMAL, defaults.replyStyle)
        assertEquals(WakeSensitivityPreset.NORMAL, defaults.wakeSensitivity)
        assertEquals(false, defaults.conversationContinuationEnabled)
        assertEquals(10, defaults.conversationWindowSeconds)
        assertEquals(false, defaults.commandHistoryEnabled)
        assertEquals(7, defaults.commandHistoryRetentionDays)
        assertEquals(false, defaults.noiseSuppressionEnabled)
        assertEquals(false, defaults.volumeNormalizationEnabled)
        assertNull(defaults.roomId)
        assertNull(defaults.roomName)
        assertNull(defaults.wakeThresholdOverride)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val original = AssistantSettings(
            replyOutputMode = ReplyOutputMode.BEEP,
            roomId = "living room",
            roomName = "Гостиная",
            wakeSensitivity = WakeSensitivityPreset.HIGH,
            wakeThresholdOverride = 0.61f,
            conversationContinuationEnabled = true,
            conversationWindowSeconds = 20,
            replyStyle = ReplyStyle.DETAILED,
            commandHistoryEnabled = true,
            commandHistoryRetentionDays = 30,
            noiseSuppressionEnabled = true,
            volumeNormalizationEnabled = true,
        )
        val decoded = SettingsMigration.decode(SettingsMigration.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun invalidValuesFallBackToDefaultsAndReportOnlyKeys() {
        val invalidKeys = mutableListOf<String>()
        val decoded = SettingsMigration.decode(
            mapOf(
                SettingsMigration.KEY_SCHEMA_VERSION to "1",
                SettingsMigration.KEY_REPLY_OUTPUT_MODE to "LOUD",
                SettingsMigration.KEY_REPLY_STYLE to "TINY",
                SettingsMigration.KEY_WAKE_SENSITIVITY to "EXTREME",
                SettingsMigration.KEY_WAKE_THRESHOLD_OVERRIDE to "NaN",
                SettingsMigration.KEY_CONVERSATION_WINDOW_SECONDS to "99",
                SettingsMigration.KEY_COMMAND_HISTORY_RETENTION_DAYS to "0",
                SettingsMigration.KEY_CONVERSATION_CONTINUATION_ENABLED to "maybe",
                SettingsMigration.KEY_VOLUME_NORMALIZATION_ENABLED to "sometimes",
            )
        ) { key -> invalidKeys.add(key) }

        assertEquals(ReplyOutputMode.VOICE, decoded.replyOutputMode)
        assertEquals(ReplyStyle.NORMAL, decoded.replyStyle)
        assertEquals(WakeSensitivityPreset.NORMAL, decoded.wakeSensitivity)
        assertNull(decoded.wakeThresholdOverride)
        assertEquals(10, decoded.conversationWindowSeconds)
        assertEquals(7, decoded.commandHistoryRetentionDays)
        assertEquals(false, decoded.conversationContinuationEnabled)
        assertTrue(invalidKeys.contains(SettingsMigration.KEY_REPLY_OUTPUT_MODE))
        assertTrue(invalidKeys.contains(SettingsMigration.KEY_CONVERSATION_WINDOW_SECONDS))
        assertTrue(invalidKeys.contains(SettingsMigration.KEY_WAKE_THRESHOLD_OVERRIDE))
        assertTrue(invalidKeys.contains(SettingsMigration.KEY_VOLUME_NORMALIZATION_ENABLED))
        assertEquals(false, decoded.volumeNormalizationEnabled)
        assertTrue(invalidKeys.none { it.contains("=") || it.contains("LOUD") })
    }

    @Test
    fun futureSchemaReturnsSafeDefaults() {
        val decoded = SettingsMigration.decode(
            mapOf(
                SettingsMigration.KEY_SCHEMA_VERSION to "2",
                SettingsMigration.KEY_REPLY_STYLE to "SHORT",
                SettingsMigration.KEY_CONVERSATION_CONTINUATION_ENABLED to "true",
            )
        )
        assertEquals(AssistantSettings(), decoded)
    }

    @Test
    fun roomNameWithoutIdDerivesIdAndBlankRoomIsNull() {
        val withName = SettingsMigration.decode(
            mapOf(SettingsMigration.KEY_ROOM_NAME to "  Кухня  ")
        )
        assertEquals("Кухня", withName.roomName)
        assertEquals("Кухня", withName.roomId)

        val blank = SettingsMigration.decode(
            mapOf(
                SettingsMigration.KEY_ROOM_ID to "  ",
                SettingsMigration.KEY_ROOM_NAME to " ",
            )
        )
        assertNull(blank.roomId)
        assertNull(blank.roomName)
    }

    @Test
    fun encodeDropsRoomWhenNull() {
        val encoded = SettingsMigration.encode(AssistantSettings(roomId = null, roomName = null))
        assertNull(encoded[SettingsMigration.KEY_ROOM_ID])
        assertNull(encoded[SettingsMigration.KEY_ROOM_NAME])
        assertEquals("NORMAL", encoded[SettingsMigration.KEY_REPLY_STYLE])
    }
}
