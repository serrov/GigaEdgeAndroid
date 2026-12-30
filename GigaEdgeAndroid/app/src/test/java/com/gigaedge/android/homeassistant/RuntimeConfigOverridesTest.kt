package com.gigaedge.android.homeassistant

import com.gigaedge.android.dialogue.ReplyStylePrompts
import com.gigaedge.android.settings.ReplyStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeConfigOverridesTest {

    private val sampleMcpConfig = """
        nodes:
          - name: ha_catalog
            type: ha_catalog
            inputs:
              mcp_catalog_snapshot: mcp_catalog_snapshot
            outputs:
              ha_catalog: ha_catalog
              current_room: speaker_room
            params:
              environment_name: mcp
              # comment
              current_room: "Гостиная"
              refresh_interval_ms: 60000
          - name: persona_system_prompt
            type: persona_system_prompt
            inputs:
              gender: gender
              pronoun: pronoun
              room: speaker_room
            outputs:
              system_prompt: persona_system_prompt
            params:
              default: ""
              room_template: "Ты стоишь в «{room}»."
              prompts:
                male/informal: "Ты — мужской персонаж. Обращайся к пользователю на «ты»."
                male/formal: "Ты — мужской персонаж. Обращайся к пользователю на «вы»."
                female/informal: "Ты — женский персонаж. Обращайся к пользователю на «ты»."
                female/formal: "Ты — женский персонаж. Обращайся к пользователю на «вы»."
          - name: other_node
            type: something
            params:
              current_room: "Другая"
    """.trimIndent() + "\n"

    private val sampleLocalConfig = """
        version: local
        nodes:
          - name: request
            type: dialogue_request_builder
            inputs:
              text: text
            outputs:
              request: assistant_request
            params:
              system_prompt: ""
              include_scene: false
          - name: other
            type: something
            params:
              system_prompt: "keep me"
    """.trimIndent() + "\n"

    private val sampleOfflineConfig = """
        version: offline
        nodes:
          - name: session_timer
            type: timer
            inputs:
              start: asr_reset
              reset: no_session_continuation
            outputs:
              alarm: is_timeout
            params:
              timer: 140 # * 50ms = 7s
          - name: other_timer
            type: timer
            params:
              timer: 10
    """.trimIndent() + "\n"

    @Test
    fun replacesOnlyHaCatalogParamCurrentRoom() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleMcpConfig, "Кухня")
        assertTrue(result.contains("      current_room: speaker_room\n"))
        assertTrue(result.contains("      current_room: \"Кухня\"\n"))
        assertTrue(result.contains("  - name: other_node\n    type: something\n    params:\n      current_room: \"Другая\""))
        assertFalse(result.contains("Гостиная"))
    }

    @Test
    fun nullRoomClearsCurrentRoom() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleMcpConfig, null)
        assertTrue(result.contains("      current_room: \"\"\n"))
        assertFalse(result.contains("Гостиная"))
    }

    @Test
    fun escapesDoubleQuotedYamlScalar() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleMcpConfig, "Комната \"А\" \\ B")
        assertTrue(result.contains("current_room: \"Комната \\\"А\\\" \\\\ B\""))
    }

    @Test(expected = IllegalStateException::class)
    fun throwsWhenRoomParamMissing() {
        RuntimeConfigOverrides.applyCurrentRoom("nodes:\n  - name: ha_catalog\n    params: {}\n", "Кухня")
    }

    @Test
    fun appliesStyleToDefaultAndAllMcpPromptsWithoutLosingText() {
        val style = ReplyStyle.SHORT
        val styleText = ReplyStylePrompts.forStyle(style)
        val result = RuntimeConfigOverrides.applyMcpStylePrompt(sampleMcpConfig, style)

        assertTrue(result.contains("      default: \"$styleText\""))
        assertTrue(result.contains("Ты — мужской персонаж. Обращайся к пользователю на «ты». $styleText"))
        assertTrue(result.contains("Ты — женский персонаж. Обращайся к пользователю на «вы». $styleText"))
        assertTrue(result.contains("      room_template: \"Ты стоишь в «{room}».\""))
        assertTrue(result.contains("      current_room: \"Гостиная\""))
        assertEquals(5, Regex(Regex.escape(styleText)).findAll(result).count())
    }

    @Test
    fun appliesStyleOnlyToRequestParamsInLocalConfig() {
        val result = RuntimeConfigOverrides.applyLocalStylePrompt(sampleLocalConfig, ReplyStyle.DETAILED)
        val prompt = ReplyStylePrompts.forStyle(ReplyStyle.DETAILED)
        assertTrue(result.contains("      system_prompt: \"$prompt\""))
        assertTrue(result.contains("  - name: other\n    type: something\n    params:\n      system_prompt: \"keep me\""))
    }

    @Test
    fun continuationTimerOverridesOnlySessionTimer() {
        val result = RuntimeConfigOverrides.applyContinuationTimer(sampleOfflineConfig, 10)
        assertTrue(result.contains("      timer: 340"))
        assertTrue(result.contains("  - name: other_timer\n    type: timer\n    params:\n      timer: 10"))
        assertFalse(result.contains("timer: 140"))
        assertTrue(RuntimeConfigOverrides.applyContinuationTimer(sampleOfflineConfig, 5).contains("      timer: 240"))
        assertTrue(RuntimeConfigOverrides.applyContinuationTimer(sampleOfflineConfig, 20).contains("      timer: 540"))
    }

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private fun writeMcpModel(name: String): java.io.File {
        val modelDir = tempFolder.newFolder(name)
        val fcDir = java.io.File(modelDir, "function_calling/model").apply { mkdirs() }
        java.io.File(fcDir, "config.yaml").writeText(sampleMcpConfig, Charsets.UTF_8)
        return modelDir
    }

    @Test
    fun ensureMcpConfigWritesDerivedFileAndKeepsSourceUntouched() {
        val modelDir = writeMcpModel("mcpModel")
        val source = java.io.File(modelDir, "function_calling/model/config.yaml")

        val derived = RuntimeConfigOverrides.ensureMcpConfig(modelDir, "Спальня", ReplyStyle.SHORT)

        assertEquals(RuntimeConfigOverrides.MCP_ROOM_CONFIG_NAME, derived.name)
        assertTrue(derived.isFile)
        val text = derived.readText(Charsets.UTF_8)
        assertTrue(text.contains("current_room: \"Спальня\""))
        assertTrue(text.contains(ReplyStylePrompts.forStyle(ReplyStyle.SHORT)))
        assertEquals(sampleMcpConfig, source.readText(Charsets.UTF_8))
    }

    @Test
    fun ensureLocalStyleConfigWritesDerivedFileAndKeepsSourceUntouched() {
        val modelDir = tempFolder.newFolder("localModel")
        val fcDir = java.io.File(modelDir, "function_calling/model").apply { mkdirs() }
        val source = java.io.File(fcDir, "config.local_dialogue.yaml")
        source.writeText(sampleLocalConfig, Charsets.UTF_8)

        val derived = RuntimeConfigOverrides.ensureLocalStyleConfig(modelDir, ReplyStyle.NORMAL)

        assertEquals(RuntimeConfigOverrides.LOCAL_STYLE_CONFIG_NAME, derived.name)
        assertTrue(derived.readText(Charsets.UTF_8).contains(ReplyStylePrompts.forStyle(ReplyStyle.NORMAL)))
        assertEquals(sampleLocalConfig, source.readText(Charsets.UTF_8))
    }

    @Test
    fun ensureContinuationConfigWritesAndDeletesOverride() {
        val modelDir = tempFolder.newFolder("continuationModel")
        val oaDir = java.io.File(modelDir, "offline_assistant/model").apply { mkdirs() }
        val source = java.io.File(oaDir, "config.yaml")
        source.writeText(sampleOfflineConfig, Charsets.UTF_8)

        val derived = RuntimeConfigOverrides.ensureContinuationConfig(modelDir, 20)
        assertNotNull(derived)
        assertEquals(RuntimeConfigOverrides.CONTINUATION_CONFIG_NAME, derived!!.name)
        assertTrue(derived.readText(Charsets.UTF_8).contains("timer: 540"))
        assertEquals(sampleOfflineConfig, source.readText(Charsets.UTF_8))

        val removed = RuntimeConfigOverrides.ensureContinuationConfig(modelDir, null)
        assertNull(removed)
        assertFalse(derived.exists())
        assertEquals(sampleOfflineConfig, source.readText(Charsets.UTF_8))
    }

    @Test
    fun ensureMcpConfigUpdatesDerivedFileWhenRoomChanges() {
        val modelDir = writeMcpModel("mcpModel2")

        RuntimeConfigOverrides.ensureMcpConfig(modelDir, "Кухня", ReplyStyle.NORMAL)
        val derived = RuntimeConfigOverrides.ensureMcpConfig(modelDir, "Прихожая", ReplyStyle.DETAILED)

        val text = derived.readText(Charsets.UTF_8)
        assertTrue(text.contains("current_room: \"Прихожая\""))
        assertFalse(text.contains("Кухня"))
        assertTrue(text.contains(ReplyStylePrompts.forStyle(ReplyStyle.DETAILED)))
    }

    private val sampleSpotterConfig = """
        version: spotter.gigaezh.1.0.0
        nodes:
          - type: features
            name: features
            params:
              threshold: 9.9
          - type: event_generator
            name: event_generator
            params:
              activation_mode: all
              classes:
                - hotword: wake
                  ru_hotword: "Гига Ёж"
                  hotword_group: main
                  threshold: 0.518
                  sub_threshold: 0.518
                  hotword_length_ms: 1300
                - hotword: background
                  threshold: 2.0
                  sub_threshold: 2.0
                  hotword_length_ms: 0
    """.trimIndent() + "\n"

    @Test
    fun spotterThresholdsReplaceOnlyWakeClassAndKeepBackground() {
        val result = RuntimeConfigOverrides.applySpotterThresholds(sampleSpotterConfig, 0.6f)

        assertTrue(result.contains("          threshold: 0.6\n          sub_threshold: 0.6\n"))
        assertTrue(result.contains("      threshold: 9.9\n"))
        assertTrue(result.contains("          threshold: 2.0\n          sub_threshold: 2.0\n"))
        assertFalse(result.contains("threshold: 0.518"))
        assertEquals(5, Regex("(?m)^\\s*(?:sub_)?threshold:").findAll(result).count())
    }

    @Test
    fun spotterThresholdFormattingMatchesYamlNumbers() {
        assertTrue(RuntimeConfigOverrides.applySpotterThresholds(sampleSpotterConfig, 0.44f).contains("threshold: 0.44\n"))
        assertTrue(RuntimeConfigOverrides.applySpotterThresholds(sampleSpotterConfig, 0.518f).contains("threshold: 0.518\n"))
    }

    @Test(expected = IllegalStateException::class)
    fun spotterThresholdsThrowWhenWakeClassMissing() {
        RuntimeConfigOverrides.applySpotterThresholds(
            "nodes:\n  - type: event_generator\n    params:\n      classes:\n        - hotword: background\n          threshold: 2.0\n",
            0.5f
        )
    }

    @Test
    fun ensureSpotterConfigWritesDerivedFileAndUpdatesIt() {
        val modelDir = tempFolder.newFolder("spotterModel")
        val spotterDir = java.io.File(modelDir, "spotter/model").apply { mkdirs() }
        val source = java.io.File(spotterDir, "config.yaml")
        source.writeText(sampleSpotterConfig, Charsets.UTF_8)

        val derived = RuntimeConfigOverrides.ensureSpotterSensitivityConfig(modelDir, 0.44f)
        assertEquals(RuntimeConfigOverrides.SPOTTER_CONFIG_NAME, derived.name)
        assertTrue(derived.isFile)
        assertTrue(derived.readText(Charsets.UTF_8).contains("threshold: 0.44\n"))
        assertEquals(sampleSpotterConfig, source.readText(Charsets.UTF_8))

        val updated = RuntimeConfigOverrides.ensureSpotterSensitivityConfig(modelDir, 0.6f)
        val text = updated.readText(Charsets.UTF_8)
        assertTrue(text.contains("threshold: 0.6\n"))
        assertFalse(text.contains("threshold: 0.44"))
        assertEquals(sampleSpotterConfig, source.readText(Charsets.UTF_8))
    }

    @Test(expected = IllegalStateException::class)
    fun ensureSpotterConfigThrowsWhenModelConfigMissing() {
        val modelDir = tempFolder.newFolder("spotterMissing")
        RuntimeConfigOverrides.ensureSpotterSensitivityConfig(modelDir, 0.518f)
    }
}
