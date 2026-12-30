package com.gigaedge.android.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class ModelCatalogTest {

    @Test
    fun bundledCatalogIsPinnedValidAndComplete() {
        val file = File("src/main/assets/model-catalog.json")
        assertTrue("catalog asset must exist: ${file.absolutePath}", file.isFile)
        val catalog = ModelCatalogParser.parse(file.readText(Charsets.UTF_8))

        assertEquals(1, catalog.schemaVersion)
        assertEquals("1", catalog.catalogVersion)
        assertEquals("1.35", catalog.sdkMin)
        assertEquals("1.35", catalog.sdkMax)
        val set = catalog.primaryModelSet()
        assertEquals("gigaedge-offline-assistant", set.id)
        assertEquals("1.0.0-d73a095e-90f4c04f", set.version)
        assertEquals(
            listOf("core", "spotter", "offline_assistant", "asr", "eou", "tts", "function_calling"),
            set.parts.map { it.id },
        )
        assertTrue(set.parts.all { it.required })
        assertEquals(77, set.fileCount)
        assertEquals(632_334_018L, set.totalBytes)
        assertEquals("d73a095e41605a0c943b3058d37b63e62c77fb5f", set.parts.first { it.id == "core" }.revision)
        assertEquals("90f4c04fa7611ecec7f8c9294d2055cf5070befc", set.parts.first { it.id == "function_calling" }.revision)
        for ((part, entry) in set.allFiles()) {
            assertTrue(entry.path.startsWith("${part.id}/"))
            assertTrue(ModelCatalogParser.isPinnedRevision(part.revision))
            assertTrue(ModelCatalogParser.isSafeRelativePath(entry.path))
            assertEquals(64, entry.sha256.length)
            assertTrue(entry.size > 0)
        }
        val gguf = set.parts.first { it.id == "function_calling" }.files.first { it.path.endsWith(".gguf") }
        assertEquals("e2b6ee35d856ef5f2f53a1497895e09e95c6b0c3b7ae3e98b05b9c61eaf0bc28", gguf.sha256)
        assertEquals(90_568_288L, gguf.size)
    }

    @Test
    fun sdkCompatibilityChecksRuntimeLibVersion() {
        val catalog = ModelCatalogParser.parse(minimalCatalogJson(sdkMin = "1.35", sdkMax = "1.35"))
        assertTrue(ModelCatalogParser.checkSdkCompatibility(catalog, "1.35").compatible)
        assertFalse(ModelCatalogParser.checkSdkCompatibility(catalog, "1.34").compatible)
        assertFalse(ModelCatalogParser.checkSdkCompatibility(catalog, "1.36").compatible)
        assertFalse(ModelCatalogParser.checkSdkCompatibility(catalog, "2.35").compatible)
        val range = ModelCatalogParser.parse(minimalCatalogJson(sdkMin = "1.35", sdkMax = "1.40"))
        assertTrue(ModelCatalogParser.checkSdkCompatibility(range, "1.35").compatible)
        assertTrue(ModelCatalogParser.checkSdkCompatibility(range, "1.40").compatible)
        assertFalse(ModelCatalogParser.checkSdkCompatibility(range, "1.41").compatible)
    }

    @Test
    fun rejectsUnknownSchema() {
        val error = expectCatalogError(minimalCatalogJson(schema = 2))
        assertEquals("unsupported_catalog_schema", error.code)
    }

    @Test
    fun rejectsUnpinnedRevisionUnsafePathMissingOrZeroSha() {
        assertEquals("catalog_unpinned_revision", expectCatalogError(minimalCatalogJson(revision = "main")).code)
        assertEquals("catalog_unsafe_path", expectCatalogError(minimalCatalogJson(path = "../evil/file.bin")).code)
        assertEquals("catalog_unsafe_path", expectCatalogError(minimalCatalogJson(path = "core/../../evil.bin")).code)
        assertEquals("catalog_invalid_sha", expectCatalogError(minimalCatalogJson(sha = "0".repeat(64))).code)
        assertEquals("catalog_invalid_sha", expectCatalogError(minimalCatalogJson(sha = "abc")).code)
        assertEquals("catalog_invalid", expectCatalogError(minimalCatalogJson(path = "spotter/wrong_part.bin")).code)
        assertEquals("catalog_invalid_json", expectCatalogError("{not json").code)
    }

    private fun expectCatalogError(json: String): ModelCatalogException {
        try {
            ModelCatalogParser.parse(json)
        } catch (error: ModelCatalogException) {
            return error
        }
        fail("expected ModelCatalogException")
        throw AssertionError()
    }

    private fun minimalCatalogJson(
        schema: Int = 1,
        sdkMin: String = "1.35",
        sdkMax: String = "1.35",
        revision: String = "d73a095e41605a0c943b3058d37b63e62c77fb5f",
        path: String = "core/file.bin",
        sha: String = "a".repeat(64),
    ): String = """
        {
          "schemaVersion": $schema,
          "catalogVersion": "1",
          "sdkCompatibility": {"min": "$sdkMin", "max": "$sdkMax"},
          "modelSets": [
            {
              "id": "test-set",
              "version": "1.0.0",
              "parts": [
                {
                  "id": "core",
                  "repo": "ai-sage/GigaEdge-Models",
                  "revision": "$revision",
                  "required": true,
                  "files": [
                    {"path": "$path", "size": 10, "sha256": "$sha"}
                  ]
                }
              ]
            }
          ]
        }
    """.trimIndent()
}
