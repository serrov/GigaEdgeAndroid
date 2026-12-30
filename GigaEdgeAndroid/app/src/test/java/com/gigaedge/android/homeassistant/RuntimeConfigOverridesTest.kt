package com.gigaedge.android.homeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeConfigOverridesTest {

    private val sampleConfig = """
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
          - name: other_node
            type: something
            params:
              current_room: "Другая"
    """.trimIndent() + "\n"

    @Test
    fun replacesOnlyHaCatalogParamCurrentRoom() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleConfig, "Кухня")
        assertTrue(result.contains("      current_room: speaker_room\n"))
        assertTrue(result.contains("      current_room: \"Кухня\"\n"))
        assertTrue(result.contains("  - name: other_node\n    type: something\n    params:\n      current_room: \"Другая\""))
        assertFalse(result.contains("Гостиная"))
    }

    @Test
    fun nullRoomClearsCurrentRoom() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleConfig, null)
        assertTrue(result.contains("      current_room: \"\"\n"))
        assertFalse(result.contains("Гостиная"))
    }

    @Test
    fun escapesDoubleQuotedYamlScalar() {
        val result = RuntimeConfigOverrides.applyCurrentRoom(sampleConfig, "Комната \"А\" \\ B")
        assertTrue(result.contains("current_room: \"Комната \\\"А\\\" \\\\ B\""))
    }

    @Test(expected = IllegalStateException::class)
    fun throwsWhenRoomParamMissing() {
        RuntimeConfigOverrides.applyCurrentRoom("nodes:\n  - name: ha_catalog\n    params: {}\n", "Кухня")
    }

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun ensureWritesDerivedFileAndKeepsSourceUntouched() {
        val modelDir = tempFolder.newFolder("model")
        val fcDir = java.io.File(modelDir, "function_calling/model").apply { mkdirs() }
        val source = java.io.File(fcDir, "config.yaml")
        source.writeText(sampleConfig, Charsets.UTF_8)

        val derived = RuntimeConfigOverrides.ensureMcpRoomConfig(modelDir, "Спальня")

        assertEquals(RuntimeConfigOverrides.MCP_ROOM_CONFIG_NAME, derived.name)
        assertTrue(derived.isFile)
        assertTrue(derived.readText(Charsets.UTF_8).contains("current_room: \"Спальня\""))
        assertEquals(sampleConfig, source.readText(Charsets.UTF_8))
    }

    @Test
    fun ensureUpdatesExistingDerivedFileWhenRoomChanges() {
        val modelDir = tempFolder.newFolder("model2")
        val fcDir = java.io.File(modelDir, "function_calling/model").apply { mkdirs() }
        java.io.File(fcDir, "config.yaml").writeText(sampleConfig, Charsets.UTF_8)

        RuntimeConfigOverrides.ensureMcpRoomConfig(modelDir, "Кухня")
        val derived = RuntimeConfigOverrides.ensureMcpRoomConfig(modelDir, "Прихожая")

        val text = derived.readText(Charsets.UTF_8)
        assertTrue(text.contains("current_room: \"Прихожая\""))
        assertFalse(text.contains("Кухня"))
    }
}
