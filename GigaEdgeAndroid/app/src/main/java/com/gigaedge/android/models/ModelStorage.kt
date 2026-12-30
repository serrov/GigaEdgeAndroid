package com.gigaedge.android.models

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Единый path resolver моделей (ТЗ 5.5): modelDir, staging, backup и install manifest
 * лежат в одном app-specific каталоге (external files dir с fallback на filesDir).
 */
object ModelStorage {
    private const val TAG = "GigaEdgeModels"

    const val DIR_MODEL = "model"
    const val DIR_STAGING = "model.staging"
    const val DIR_BACKUP = "model.backup"
    const val DIR_TRASH = "model.trash"
    const val SUBDIR_FILES = "files"
    const val INSTALL_MANIFEST = "model-install.json"
    const val BACKUP_MANIFEST = "model-install.backup.json"

    /** App-maintained override-файлы, которые должны пережить обновление upstream-моделей. */
    val REQUIRED_OVERRIDES = listOf(
        "core/config.stage6.yaml",
        "function_calling/model/config.local_dialogue.yaml",
    )

    fun rootDir(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    fun modelDir(context: Context): File = File(rootDir(context), DIR_MODEL)

    fun stagingDir(context: Context): File = File(rootDir(context), DIR_STAGING)

    fun stagingFilesDir(context: Context): File = File(stagingDir(context), SUBDIR_FILES)

    fun stagingManifestFile(context: Context): File = File(stagingDir(context), INSTALL_MANIFEST)

    fun backupDir(context: Context): File = File(rootDir(context), DIR_BACKUP)

    fun trashDir(context: Context): File = File(rootDir(context), DIR_TRASH)

    fun installManifestFile(context: Context): File = File(rootDir(context), INSTALL_MANIFEST)

    fun backupManifestFile(context: Context): File = File(rootDir(context), BACKUP_MANIFEST)

    fun hasBackup(context: Context): Boolean {
        val backup = backupDir(context)
        return backup.isDirectory && backup.listFiles()?.isNotEmpty() == true
    }

    fun backupDirFor(modelDir: File): File = File(modelDir.parentFile, DIR_BACKUP)

    fun stagingDirFor(modelDir: File): File = File(modelDir.parentFile, DIR_STAGING)

    fun trashDirFor(modelDir: File): File = File(modelDir.parentFile, DIR_TRASH)

    /**
     * Восстановление после прерванного переключения каталогов: если model отсутствует,
     * а backup есть — возвращаем backup на место (рабочий комплект не теряется).
     */
    @Synchronized
    fun recoverIfNeeded(context: Context) {
        val root = rootDir(context)
        val model = File(root, DIR_MODEL)
        val backup = File(root, DIR_BACKUP)
        val trash = File(root, DIR_TRASH)
        if (trash.exists()) deleteRecursivelyQuietly(trash)
        if (!model.exists() && backup.isDirectory) {
            try {
                atomicMove(backup, model)
                val backupManifest = File(root, BACKUP_MANIFEST)
                val installManifest = File(root, INSTALL_MANIFEST)
                if (backupManifest.isFile) {
                    atomicReplace(backupManifest, installManifest)
                } else {
                    installManifest.delete()
                }
                Log.i(TAG, "recovered interrupted model install from backup")
            } catch (error: Exception) {
                Log.w(TAG, "model install recovery failed: ${error.javaClass.simpleName}")
            }
        }
    }

    fun atomicMove(from: File, to: File) {
        from.parentFile?.mkdirs()
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath())
        }
        if (!to.exists()) throw IOException("atomic move failed: ${from.name} -> ${to.name}")
    }

    fun atomicReplace(from: File, to: File) {
        from.parentFile?.mkdirs()
        to.parentFile?.mkdirs()
        try {
            Files.move(
                from.toPath(),
                to.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun writeTextAtomic(target: File, text: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        atomicReplace(temp, target)
    }

    fun deleteRecursivelyQuietly(file: File) {
        try {
            file.deleteRecursively()
        } catch (error: Exception) {
            Log.w(TAG, "delete failed for ${file.name}: ${error.javaClass.simpleName}")
        }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun availableBytes(directory: File): Long = try {
        var dir = directory
        while (!dir.exists() && dir.parentFile != null) dir = dir.parentFile!!
        if (dir.exists()) dir.usableSpace else 0L
    } catch (_: Exception) {
        0L
    }
}
