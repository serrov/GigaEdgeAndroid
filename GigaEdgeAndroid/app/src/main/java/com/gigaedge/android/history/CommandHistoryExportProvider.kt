package com.gigaedge.android.history

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Read-only ContentProvider для передачи экспортированного журнала через Sharesheet (без AndroidX). */
class CommandHistoryExportProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolveFile(uri) ?: return null
        val columns: Array<String> = projection?.map { it }?.toTypedArray()
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val values: Array<Any?> = columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }.toTypedArray()
        return MatrixCursor(columns).apply { addRow(values) }
    }

    override fun getType(uri: Uri): String {
        val name = uri.lastPathSegment.orEmpty()
        return if (name.endsWith(".csv", ignoreCase = true)) "text/csv" else "application/json"
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("history export is read-only")
        val file = resolveFile(uri) ?: throw FileNotFoundException("history export not found")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun resolveFile(uri: Uri): File? {
        if (uri.authority != AUTHORITY) return null
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != PATH_EXPORT) return null
        val name = segments[1]
        if (!isSafeFileName(name)) return null
        val context = context ?: return null
        return try {
            val directory = exportDirectory(context).canonicalFile
            val file = File(directory, name).canonicalFile
            if (file.parentFile?.absolutePath == directory.absolutePath && file.isFile) file else null
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val AUTHORITY = "com.gigaedge.android.history.provider"
        const val PATH_EXPORT = "export"
        const val EXPORT_DIR = "history_exports"

        fun exportDirectory(context: Context): File = File(context.cacheDir, EXPORT_DIR)

        fun isSafeFileName(name: String): Boolean =
            name.isNotBlank() &&
                name.length <= 128 &&
                name != "." &&
                name != ".." &&
                !name.startsWith(".") &&
                name.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' } &&
                !name.contains("..")
    }
}
