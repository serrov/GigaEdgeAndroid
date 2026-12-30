package com.gigaedge.android.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ModelIntegrityCheckerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private data class Fixture(
        val modelDir: File,
        val manifestFile: File,
        val catalog: ModelCatalog,
        val modelSet: ModelSet,
    )

    private fun sha256(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun createFixture(): Fixture {
        val modelDir = tempFolder.newFolder()
        write(modelDir, "core/config.yaml", "version: core.test.1.0.0\nlib_version: 1.34\n")
        write(modelDir, "core/config.stage6.yaml", "version: core.local.1.0.0\nlib_version: 1.34\n")
        write(modelDir, "spotter/meta.json", """{"versions":{"spotter.test":"config.yaml"}}""")
        write(modelDir, "spotter/model/config.yaml", "version: spotter.test.1.0.0\nlib_version: 1.21\n")
        write(modelDir, "spotter/model/hotword.bin", "TFL3-model-bytes")
        write(modelDir, "function_calling/meta.json", """{"versions":{"function_calling.test":"config.yaml"}}""")
        write(modelDir, "function_calling/model/config.yaml", "version: function_calling.test.1.0.0\nlib_version: 1.35\n")
        write(modelDir, "function_calling/model/config.local_dialogue.yaml", "version: function_calling.local.1.0.0\nlib_version: 1.35\n")
        write(modelDir, "function_calling/model/function_calling.gguf", "GGUF-test-payload")
        write(modelDir, "meta.json", """{"core":"core","parts":{"spotter":"spotter","function_calling":"function_calling"},"optional_parts":[]}""")
        val catalogJson = catalogJsonFor(modelDir)
        val catalog = ModelCatalogParser.parse(catalogJson)
        val manifestFile = File(tempFolder.root, "model-install.json")
        return Fixture(modelDir, manifestFile, catalog, catalog.primaryModelSet())
    }

    private fun write(root: File, path: String, text: String) {
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
    }

    private fun catalogJsonFor(modelDir: File, sdk: String = "1.35"): String {
        fun part(id: String, repo: String, paths: List<String>): String {
            val files = paths.joinToString(",") { path ->
                val bytes = File(modelDir, path).readBytes()
                """{"path":"$path","size":${bytes.size},"sha256":"${sha256(bytes)}"}"""
            }
            return """{"id":"$id","repo":"$repo","revision":"d73a095e41605a0c943b3058d37b63e62c77fb5f","required":true,"files":[$files]}"""
        }
        val parts = listOf(
            part("core", "ai-sage/GigaEdge-Models", listOf("core/config.yaml")),
            part("spotter", "ai-sage/GigaEdge-Models", listOf("spotter/meta.json", "spotter/model/config.yaml", "spotter/model/hotword.bin")),
            part("function_calling", "ai-sage/GigaEdge-LLM", listOf("function_calling/meta.json", "function_calling/model/config.yaml", "function_calling/model/function_calling.gguf")),
        ).joinToString(",")
        return """{"schemaVersion":1,"catalogVersion":"1","sdkCompatibility":{"min":"$sdk","max":"$sdk"},"modelSets":[{"id":"test-set","version":"1.0.0","parts":[$parts]}]}"""
    }

    private fun check(fixture: Fixture, verifyHashes: Boolean = true, manifestFile: File? = fixture.manifestFile): ModelIntegrityReport =
        ModelIntegrityChecker.check(
            modelDir = fixture.modelDir,
            manifestFile = manifestFile,
            catalog = fixture.catalog,
            modelSet = fixture.modelSet,
            verifyHashes = verifyHashes,
            requireLocalOverrides = true,
        )

    @Test
    fun validModelIsInstalledAndReportsPartsVersionsAndHashes() {
        val fixture = createFixture()
        val report = check(fixture)
        assertEquals(ModelState.INSTALLED, report.state)
        assertTrue(report.usable)
        assertEquals("1.0.0", report.installedVersion)
        assertEquals(7, report.checkedFiles)
        assertEquals(7, report.verifiedFiles)
        assertTrue(report.usedCatalogFallback)
        assertEquals(listOf("core", "spotter", "function_calling"), report.parts.map { it.id })
        assertTrue(report.parts.all { it.state == ModelState.INSTALLED })
        assertEquals("core.test.1.0.0", report.parts[0].configVersion)
        assertEquals("spotter.test.1.0.0", report.parts[1].configVersion)
        assertEquals("function_calling.test.1.0.0", report.parts[2].configVersion)
        assertTrue(report.errors.isEmpty())
    }

    @Test
    fun missingDirectoryIsNotInstalled() {
        val fixture = createFixture()
        val report = ModelIntegrityChecker.check(
            modelDir = File(tempFolder.root, "absent"),
            manifestFile = null,
            catalog = fixture.catalog,
            modelSet = fixture.modelSet,
            verifyHashes = true,
        )
        assertEquals(ModelState.NOT_INSTALLED, report.state)
        assertFalse(report.usable)
        assertTrue(report.parts.all { it.state == ModelState.NOT_INSTALLED })
    }

    @Test
    fun corruptedFileFailsShaCheckForThatPart() {
        val fixture = createFixture()
        val hotword = File(fixture.modelDir, "spotter/model/hotword.bin")
        hotword.writeBytes(ByteArray(hotword.length().toInt()) { 'X'.code.toByte() })
        val report = check(fixture)
        assertEquals(ModelState.CORRUPTED, report.state)
        assertFalse(report.usable)
        assertTrue(report.errors.any { it.contains("SHA-256") && it.contains("spotter/model/hotword.bin") })
        assertEquals(ModelState.CORRUPTED, report.parts.first { it.id == "spotter" }.state)
        assertEquals(ModelState.INSTALLED, report.parts.first { it.id == "core" }.state)
    }

    @Test
    fun missingOverrideOrBadGgufOrBrokenMetaIsCorrupted() {
        val fixture = createFixture()
        File(fixture.modelDir, "function_calling/model/config.local_dialogue.yaml").delete()
        var report = check(fixture)
        assertEquals(ModelState.CORRUPTED, report.state)
        assertTrue(report.errors.any { it.contains("config.local_dialogue.yaml") })

        val second = createFixture()
        File(second.modelDir, "function_calling/model/function_calling.gguf").writeText("NOPE-not-gguf", Charsets.UTF_8)
        val catalog2 = ModelCatalogParser.parse(catalogJsonFor(second.modelDir))
        report = ModelIntegrityChecker.check(
            second.modelDir, null, catalog2, catalog2.primaryModelSet(), verifyHashes = true,
        )
        assertEquals(ModelState.CORRUPTED, report.state)
        assertTrue(report.errors.any { it.contains("GGUF") })
        assertEquals(ModelState.CORRUPTED, report.parts.first { it.id == "function_calling" }.state)

        val third = createFixture()
        File(third.modelDir, "spotter/meta.json").writeText("{broken", Charsets.UTF_8)
        val catalog3 = ModelCatalogParser.parse(catalogJsonFor(third.modelDir))
        report = ModelIntegrityChecker.check(
            third.modelDir, null, catalog3, catalog3.primaryModelSet(), verifyHashes = true,
        )
        assertEquals(ModelState.CORRUPTED, report.state)
        assertTrue(report.errors.any { it.contains("spotter/meta.json") })

        val fourth = createFixture()
        File(fourth.modelDir, "meta.json").delete()
        val catalog4 = ModelCatalogParser.parse(catalogJsonFor(fourth.modelDir))
        report = ModelIntegrityChecker.check(
            fourth.modelDir, null, catalog4, catalog4.primaryModelSet(), verifyHashes = true,
        )
        assertEquals(ModelState.CORRUPTED, report.state)
        assertTrue(report.errors.any { it.contains("корневой meta.json") })
    }

    @Test
    fun incompatibleLibVersionOrCatalogIsIncompatible() {
        val fixture = createFixture()
        File(fixture.modelDir, "spotter/model/config.yaml").writeText(
            "version: spotter.test.1.0.0\nlib_version: 1.99\n", Charsets.UTF_8
        )
        val catalog = ModelCatalogParser.parse(catalogJsonFor(fixture.modelDir))
        val report = ModelIntegrityChecker.check(
            fixture.modelDir, null, catalog, catalog.primaryModelSet(), verifyHashes = true,
        )
        assertEquals(ModelState.INCOMPATIBLE, report.state)
        assertFalse(report.usable)
        assertTrue(report.errors.any { it.startsWith("incompatible:") && it.contains("1.99") })
        assertEquals(ModelState.INCOMPATIBLE, report.parts.first { it.id == "spotter" }.state)

        val incompatibleCatalog = ModelCatalogParser.parse(catalogJsonFor(fixture.modelDir, sdk = "2.0"))
        val sdkReport = ModelIntegrityChecker.check(
            fixture.modelDir, null, incompatibleCatalog, incompatibleCatalog.primaryModelSet(), verifyHashes = false,
        )
        assertEquals(ModelState.INCOMPATIBLE, sdkReport.state)
    }

    @Test
    fun installManifestVersionDrivesUpdateAvailableAndVerification() {
        val fixture = createFixture()
        val manifest = ModelInstallManifest.buildFromDirectory(
            filesDir = fixture.modelDir,
            modelSetId = fixture.modelSet.id,
            modelSetVersion = "0.9.0",
            catalogVersion = "1",
            installedAtUtc = "2026-12-01T00:00:00Z",
        )
        fixture.manifestFile.writeText(manifest.toJson(), Charsets.UTF_8)
        var report = check(fixture)
        assertEquals(ModelState.UPDATE_AVAILABLE, report.state)
        assertTrue(report.usable)
        assertEquals("0.9.0", report.installedVersion)
        assertTrue(report.hasInstallManifest)
        assertFalse(report.usedCatalogFallback)
        assertTrue(report.parts.all { it.state == ModelState.UPDATE_AVAILABLE })

        File(fixture.modelDir, "spotter/model/hotword.bin").writeText("TAMPERED", Charsets.UTF_8)
        report = check(fixture)
        assertEquals(ModelState.CORRUPTED, report.state)
        assertEquals(ModelState.CORRUPTED, report.parts.first { it.id == "spotter" }.state)
    }
}
