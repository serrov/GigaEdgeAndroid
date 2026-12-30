package com.gigaedge.android.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ModelInstallManifestTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun buildsFromDirectoryAndRoundTripsJson() {
        val dir = tempFolder.newFolder("files")
        File(dir, "core").mkdirs()
        File(dir, "core/config.yaml").writeText("version: test\n", Charsets.UTF_8)
        File(dir, "meta.json").writeText("{}", Charsets.UTF_8)
        File(dir, "function_calling/model").mkdirs()
        File(dir, "function_calling/model/function_calling.gguf").writeBytes(ByteArray(16) { 1 })

        val manifest = ModelInstallManifest.buildFromDirectory(
            filesDir = dir,
            modelSetId = "gigaedge-offline-assistant",
            modelSetVersion = "1.0.0",
            catalogVersion = "1",
            installedAtUtc = "2026-12-30T12:00:00Z",
        )
        assertEquals(3, manifest.files.size)
        assertEquals(
            listOf("core/config.yaml", "function_calling/model/function_calling.gguf", "meta.json"),
            manifest.files.map { it.path },
        )
        val decoded = ModelInstallManifest.parse(manifest.toJson())
        assertNotNull(decoded)
        assertEquals(manifest, decoded)
        assertEquals(16L, decoded!!.fileMap()["function_calling/model/function_calling.gguf"]!!.size)
        assertTrue(decoded.fileMap()["core/config.yaml"]!!.sha256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun rejectsInvalidManifest() {
        assertNull(ModelInstallManifest.parse("{not json"))
        assertNull(ModelInstallManifest.parse("""{"schemaVersion":2,"modelSetId":"a","modelSetVersion":"1","files":[]}"""))
        assertNull(
            ModelInstallManifest.parse(
                """{"schemaVersion":1,"modelSetId":"a","modelSetVersion":"1","files":[{"path":"../x","size":1,"sha256":"${"a".repeat(64)}"}]}"""
            )
        )
        assertNull(
            ModelInstallManifest.parse(
                """{"schemaVersion":1,"modelSetId":"a","modelSetVersion":"1","files":[{"path":"core/x","size":1,"sha256":"bad"}]}"""
            )
        )
        assertNull(ModelInstallManifest.read(File(tempFolder.root, "missing.json")))
    }
}
