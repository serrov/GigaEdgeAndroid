package com.gigaedge.android.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelManifestReaderTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun readsManifestCoreAndPartVersionsWithoutPaths() {
        val root = tempFolder.newFolder("model")
        File(root, "meta.json").writeText(
            """{"core":"core","parts":{"spotter":"spotter","tts":"tts"},"optional_parts":["tts"]}""",
            Charsets.UTF_8,
        )
        val coreDir = File(root, "core").apply { mkdirs() }
        File(coreDir, "config.yaml").writeText("version: core.mcp.1.2.3\nlib_version: 2.0\n", Charsets.UTF_8)
        File(coreDir, "config.stage6.yaml").writeText("version: core.local.1.0.0\nlib_version: 1.34\n", Charsets.UTF_8)
        val spotterModel = File(root, "spotter/model").apply { mkdirs() }
        File(root, "spotter/meta.json").writeText(
            """{"versions":{"spotter.gigaezh":"config.yaml"}}""",
            Charsets.UTF_8,
        )
        File(spotterModel, "config.yaml").writeText("version: spotter.gigaezh.1.0.0\n", Charsets.UTF_8)
        val ttsModel = File(root, "tts/model").apply { mkdirs() }
        File(root, "tts/meta.json").writeText("""{"versions":{"tts":"config.yaml"}}""", Charsets.UTF_8)
        File(ttsModel, "config.yaml").writeText("version: tts.1.0.0\n", Charsets.UTF_8)

        val info = ModelManifestReader.read(root)

        assertEquals("core", info.corePart)
        assertEquals(mapOf("spotter" to "spotter", "tts" to "tts"), info.parts)
        assertEquals(listOf("tts"), info.optionalParts)
        assertEquals("core.mcp.1.2.3", info.coreRuntimeVersion)
        assertEquals("2.0", info.coreLibVersion)
        assertEquals("core.local.1.0.0", info.stage6RuntimeVersion)
        assertEquals("1.34", info.stage6LibVersion)
        assertEquals("spotter.gigaezh.1.0.0", info.partInfo["spotter"]!!.configVersion)
        assertEquals(mapOf("spotter.gigaezh" to "config.yaml"), info.partInfo["spotter"]!!.metaVersions)
        assertEquals("tts.1.0.0", info.partInfo["tts"]!!.configVersion)
        assertFalse(info.toString().contains(root.absolutePath))
    }

    @Test
    fun missingOrMalformedFilesDoNotThrowOrLeakPaths() {
        val root = tempFolder.newFolder("broken")
        File(root, "meta.json").writeText("{not json", Charsets.UTF_8)
        val info = ModelManifestReader.read(root)
        assertNull(info.corePart)
        assertTrue(info.parts.isEmpty())
        assertTrue(info.partInfo.isEmpty())
        assertTrue(ModelManifestReader.read(File(root, "missing")).parts.isEmpty())
    }

    @Test
    fun unsafePartNamesAreIgnored() {
        val root = tempFolder.newFolder("unsafe")
        File(root, "meta.json").writeText(
            """{"core":"../core","parts":{"../evil":"../evil","ok":"ok"}}""",
            Charsets.UTF_8,
        )
        val info = ModelManifestReader.read(root)
        assertNull(info.corePart)
        assertEquals(mapOf("ok" to "ok"), info.parts)
    }
}
