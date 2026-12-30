package com.gigaedge.android.models

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class ModelInstallException(message: String, val code: String) : Exception(message)

/**
 * Подготовка локальных overrides и атомарная установка/откат/удаление model set (ТЗ 5.5).
 * Замена каталога выполняется rename в пределах одного filesystem; предыдущий рабочий
 * комплект сохраняется в model.backup для отката и удаляется только при следующем обновлении.
 */
object ModelInstaller {
    private const val TAG = "GigaEdgeModels"

    @Synchronized
    fun prepareOverridesAndMeta(context: Context, modelSet: ModelSet, stagedFilesDir: File) {
        if (!stagedFilesDir.isDirectory) {
            throw ModelInstallException("Каталог подготовленных файлов не найден", "staging_missing")
        }
        val currentModelDir = ModelStorage.modelDir(context)
        for (relative in ModelStorage.REQUIRED_OVERRIDES) {
            val target = File(stagedFilesDir, relative)
            target.parentFile?.mkdirs()
            val existing = File(currentModelDir, relative)
            try {
                if (existing.isFile && existing.length() > 0L) {
                    existing.copyTo(target, overwrite = true)
                } else {
                    context.assets.open(relative).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            } catch (error: Exception) {
                throw ModelInstallException(
                    "Не удалось подготовить локальный override $relative",
                    "override_missing",
                )
            }
            if (!target.isFile || target.length() <= 0L) {
                throw ModelInstallException("Локальный override пуст: $relative", "override_missing")
            }
        }

        // Корневой индекс частей (не входит в upstream-артефакты и создаётся приложением).
        val root = JSONObject()
        val partsJson = JSONObject()
        val optional = JSONArray()
        val corePart = modelSet.parts.firstOrNull { it.id == "core" }
        root.put("core", corePart?.id ?: modelSet.parts.first().id)
        for (part in modelSet.parts) {
            if (part.id == "core") continue
            partsJson.put(part.id, part.id)
            if (!part.required) optional.put(part.id)
        }
        root.put("parts", partsJson)
        root.put("optional_parts", optional)
        ModelStorage.writeTextAtomic(File(stagedFilesDir, "meta.json"), root.toString(2))
    }

    @Synchronized
    fun installStaged(context: Context, catalogVersion: String, modelSet: ModelSet): ModelInstallManifest {
        val root = ModelStorage.rootDir(context)
        val staging = ModelStorage.stagingDir(context)
        val stagingFiles = ModelStorage.stagingFilesDir(context)
        val modelDir = ModelStorage.modelDir(context)
        val backupDir = ModelStorage.backupDir(context)
        val trashDir = ModelStorage.trashDir(context)
        val installManifest = ModelStorage.installManifestFile(context)
        val backupManifest = ModelStorage.backupManifestFile(context)

        if (!stagingFiles.isDirectory) {
            throw ModelInstallException("Подготовленный комплект не найден", "staging_missing")
        }
        val manifest = ModelInstallManifest.buildFromDirectory(
            filesDir = stagingFiles,
            modelSetId = modelSet.id,
            modelSetVersion = modelSet.version,
            catalogVersion = catalogVersion,
            installedAtUtc = utcNow(),
        )
        ModelStorage.writeTextAtomic(ModelStorage.stagingManifestFile(context), manifest.toJson())
        root.mkdirs()
        ModelStorage.deleteRecursivelyQuietly(trashDir)

        var movedCurrentToBackup = false
        var installedNew = false
        try {
            // Старый backup (позапрошлый комплект) больше не нужен; текущий рабочий комплект ещё не тронут.
            ModelStorage.deleteRecursivelyQuietly(backupDir)
            backupManifest.delete()

            val hadCurrent = modelDir.exists()
            if (hadCurrent) {
                if (installManifest.isFile) {
                    try {
                        ModelStorage.writeTextAtomic(
                            backupManifest,
                            installManifest.readText(Charsets.UTF_8),
                        )
                    } catch (_: Exception) {
                        backupManifest.delete()
                    }
                }
                ModelStorage.atomicMove(modelDir, backupDir)
                movedCurrentToBackup = true
            }
            ModelStorage.atomicMove(stagingFiles, modelDir)
            installedNew = true
            ModelStorage.atomicReplace(ModelStorage.stagingManifestFile(context), installManifest)
            ModelStorage.deleteRecursivelyQuietly(staging)
            Log.i(TAG, "model set installed: ${modelSet.id} ${modelSet.version}")
            return manifest
        } catch (error: Exception) {
            Log.e(TAG, "model install failed: ${error.javaClass.simpleName}")
            try {
                if (installedNew && modelDir.exists()) {
                    if (!stagingFiles.exists()) {
                        ModelStorage.atomicMove(modelDir, stagingFiles)
                    } else {
                        ModelStorage.deleteRecursivelyQuietly(modelDir)
                    }
                }
                if (movedCurrentToBackup && backupDir.exists() && !modelDir.exists()) {
                    ModelStorage.atomicMove(backupDir, modelDir)
                    if (backupManifest.isFile) {
                        ModelStorage.writeTextAtomic(
                            installManifest,
                            backupManifest.readText(Charsets.UTF_8),
                        )
                        backupManifest.delete()
                    } else {
                        installManifest.delete()
                    }
                }
            } catch (rollbackError: Exception) {
                Log.e(TAG, "model install rollback failed: ${rollbackError.javaClass.simpleName}")
            }
            throw ModelInstallException(
                "Не удалось безопасно установить модели (${error.javaClass.simpleName})",
                "install_failed",
            )
        }
    }

    @Synchronized
    fun rollbackToBackup(context: Context): ModelInstallManifest? {
        val modelDir = ModelStorage.modelDir(context)
        val backupDir = ModelStorage.backupDir(context)
        val trashDir = ModelStorage.trashDir(context)
        val stagingDir = ModelStorage.stagingDir(context)
        val installManifest = ModelStorage.installManifestFile(context)
        val backupManifest = ModelStorage.backupManifestFile(context)
        if (!backupDir.isDirectory || backupDir.listFiles()?.isEmpty() != false) {
            throw ModelInstallException("Предыдущий комплект для отката не найден", "no_backup")
        }
        ModelStorage.deleteRecursivelyQuietly(trashDir)
        var movedCurrentToTrash = false
        var movedBackupToModel = false
        try {
            if (modelDir.exists()) {
                ModelStorage.atomicMove(modelDir, trashDir)
                movedCurrentToTrash = true
            }
            ModelStorage.atomicMove(backupDir, modelDir)
            movedBackupToModel = true
            if (backupManifest.isFile) {
                ModelStorage.writeTextAtomic(
                    installManifest,
                    backupManifest.readText(Charsets.UTF_8),
                )
                backupManifest.delete()
            } else {
                installManifest.delete()
            }
            ModelStorage.deleteRecursivelyQuietly(trashDir)
            ModelStorage.deleteRecursivelyQuietly(stagingDir)
            Log.i(TAG, "model rollback completed")
            return ModelInstallManifest.read(installManifest)
        } catch (error: Exception) {
            Log.e(TAG, "model rollback failed: ${error.javaClass.simpleName}")
            try {
                if (movedBackupToModel && modelDir.exists()) {
                    ModelStorage.atomicMove(modelDir, backupDir)
                    movedBackupToModel = false
                }
                if (movedCurrentToTrash && trashDir.exists() && !modelDir.exists()) {
                    ModelStorage.atomicMove(trashDir, modelDir)
                }
            } catch (restoreError: Exception) {
                Log.e(TAG, "model rollback restore failed: ${restoreError.javaClass.simpleName}")
            }
            throw ModelInstallException(
                "Не удалось откатиться на предыдущий комплект (${error.javaClass.simpleName})",
                "rollback_failed",
            )
        }
    }

    @Synchronized
    fun deleteInstalled(context: Context) {
        val modelDir = ModelStorage.modelDir(context)
        ModelStorage.deleteRecursivelyQuietly(modelDir)
        ModelStorage.deleteRecursivelyQuietly(ModelStorage.backupDir(context))
        ModelStorage.deleteRecursivelyQuietly(ModelStorage.stagingDir(context))
        ModelStorage.deleteRecursivelyQuietly(ModelStorage.trashDir(context))
        ModelStorage.installManifestFile(context).delete()
        ModelStorage.backupManifestFile(context).delete()
        if (modelDir.exists()) {
            throw ModelInstallException("Не удалось удалить каталог моделей", "delete_failed")
        }
        Log.i(TAG, "installed model set deleted")
    }

    fun utcNow(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
