package com.gigaedge.android

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * HTTP-транспорт для проверки подключения к Home Assistant MCP.
 *
 * Для https использует тот же CA bundle (assets/cacert.pem), что и native curl-транспорт
 * (CURLOPT_CAINFO); проверка hostname остаётся включённой. Токен передаётся только
 * в заголовке Authorization; тело ответа читается с ограничением 1 МиБ.
 */
class AndroidMcpHttpTransport(context: Context) : McpHttpTransport {
    private val sslSocketFactory: SSLSocketFactory? = runCatching {
        CaBundle.ensure(context.applicationContext)
            ?.takeIf { it.isNotBlank() }
            ?.let { createSslSocketFactory(File(it)) }
    }.getOrNull()

    override fun post(url: String, headers: Map<String, String>, body: String): McpHttpResponse {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                doInput = true
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                for ((name, value) in headers) {
                    setRequestProperty(name, value)
                }
            }
            if (connection is HttpsURLConnection && sslSocketFactory != null) {
                connection.sslSocketFactory = sslSocketFactory
            }
            connection.outputStream.use { output ->
                output.write(body.toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.use { readLimited(it) } ?: ""
            val sessionId = connection.headerFields.entries
                .firstOrNull { it.key?.equals("Mcp-Session-Id", ignoreCase = true) == true }
                ?.value
                ?.firstOrNull()
            McpHttpResponse(
                code = code,
                contentType = connection.contentType,
                sessionId = sessionId,
                body = responseBody,
            )
        } catch (_: SocketTimeoutException) {
            McpHttpResponse(code = -1, error = "timeout", timedOut = true)
        } catch (error: SSLException) {
            McpHttpResponse(
                code = -1,
                error = "${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                tlsError = true,
            )
        } catch (error: Exception) {
            McpHttpResponse(
                code = -1,
                error = "${error.javaClass.simpleName}: ${error.message.orEmpty()}",
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): String {
        val buffer = ByteArray(8192)
        val output = ByteArrayOutputStream()
        var total = 0
        while (total < MAX_BODY_BYTES) {
            val read = stream.read(buffer)
            if (read < 0) break
            val take = minOf(read, MAX_BODY_BYTES - total)
            if (take > 0) {
                output.write(buffer, 0, take)
                total += take
            }
        }
        return output.toString("UTF-8")
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 6_000
        const val READ_TIMEOUT_MS = 15_000
        const val MAX_BODY_BYTES = 1_048_576

        fun createSslSocketFactory(caFile: File): SSLSocketFactory? = try {
            if (!caFile.isFile) {
                null
            } else {
                val certificateFactory = CertificateFactory.getInstance("X.509")
                val certificates = caFile.inputStream().use { input ->
                    certificateFactory.generateCertificates(input)
                }
                if (certificates.isEmpty()) {
                    null
                } else {
                    val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                        load(null, null)
                    }
                    var index = 0
                    for (certificate in certificates) {
                        keyStore.setCertificateEntry("gigaedge_ca_${index++}", certificate)
                    }
                    val trustManagerFactory = TrustManagerFactory.getInstance(
                        TrustManagerFactory.getDefaultAlgorithm()
                    ).apply { init(keyStore) }
                    SSLContext.getInstance("TLS").apply {
                        init(null, trustManagerFactory.trustManagers, null)
                    }.socketFactory
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
