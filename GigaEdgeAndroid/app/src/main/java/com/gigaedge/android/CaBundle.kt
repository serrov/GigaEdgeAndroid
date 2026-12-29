package com.gigaedge.android

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Этап 10: CA-сертификаты для HTTPS-подключения к Home Assistant.
 *
 * libcurl/OpenSSL в runtime не использует хранилище сертификатов Android, поэтому в APK
 * упакован Mozilla CA bundle (`assets/cacert.pem`, снимок curl.se от 2026-12-03).
 * Перед запуском движка он копируется в app-private каталог, а его путь передаётся
 * в CurlWebTransportOptions::ca_info. Сертификат сервера проверяется curl/OpenSSL
 * штатно (CURLOPT_SSL_VERIFYPEER=ON, CURLOPT_SSL_VERIFYHOST=2).
 */
object CaBundle {
    private const val TAG = "GigaEdgeRuntime"
    private const val ASSET_NAME = "cacert.pem"
    private const val FILE_NAME = "cacert.pem"

    /** Копирует bundle из assets в filesDir и возвращает абсолютный путь или null при ошибке. */
    fun ensure(context: Context): String? {
        return try {
            val dir = context.filesDir
            val out = File(dir, FILE_NAME)
            val tmp = File(dir, "$FILE_NAME.tmp")
            context.assets.open(ASSET_NAME).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (tmp.length() <= 0L) {
                tmp.delete()
                Log.e(TAG, "CA bundle asset is empty")
                return null
            }
            if (out.exists() && !out.delete()) {
                tmp.delete()
                Log.e(TAG, "CA bundle replace failed")
                return null
            }
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            if (out.length() > 0L) out.absolutePath else null
        } catch (error: Exception) {
            Log.e(TAG, "CA bundle extraction failed: ${error.javaClass.simpleName}")
            null
        }
    }
}
