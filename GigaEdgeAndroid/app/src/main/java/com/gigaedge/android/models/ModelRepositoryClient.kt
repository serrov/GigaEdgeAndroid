package com.gigaedge.android.models

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.min

class ModelDownloadException(message: String, val code: String, cause: Throwable? = null) : Exception(message, cause)

class ModelCancelledException : Exception("download cancelled")

private class RangeMismatchException(message: String) : Exception(message)
private class RangeNotSatisfiableException(message: String) : Exception(message)

/**
 * HTTPS-клиент публичных Hugging Face repositories (ТЗ 5.3):
 *  - ручная обработка redirects (лимит, только HTTPS в production);
 *  - потоковая загрузка в .part без загрузки файла в RAM;
 *  - возобновление через Range только при корректном 206 + Content-Range, иначе повтор с нуля;
 *  - ограниченный backoff на 429/5xx/408;
 *  - отмена через isCancelled() с сохранением .part для последующего resume.
 */
class ModelRepositoryClient(
    private val baseUrl: String = "https://huggingface.co",
    private val requireHttps: Boolean = true,
    private val maxRedirects: Int = 5,
    private val maxRetries: Int = 3,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    fun downloadFile(
        catalogFile: CatalogFile,
        repo: String,
        revision: String,
        destination: File,
        isCancelled: () -> Boolean = { false },
        onBytes: (Long) -> Unit = {},
    ) {
        require(ModelCatalogParser.isSafeRelativePath(catalogFile.path)) { "unsafe catalog path" }
        destination.parentFile?.mkdirs()
        val part = File(destination.parentFile, "${destination.name}.part")
        if (part.isFile && part.length() > catalogFile.size) {
            part.delete()
        }
        var restarted = false
        while (true) {
            if (isCancelled()) throw ModelCancelledException()
            val partSize = if (part.isFile) part.length() else 0L
            val resumeFrom = if (partSize in 1 until catalogFile.size) partSize else 0L
            try {
                downloadAttempt(
                    catalogFile = catalogFile,
                    repo = repo,
                    revision = revision,
                    part = part,
                    resumeFrom = resumeFrom,
                    isCancelled = isCancelled,
                    onBytes = onBytes,
                )
                return
            } catch (_: RangeMismatchException) {
                part.delete()
                if (restarted) {
                    throw ModelDownloadException(
                        "Сервер вернул некорректный Content-Range для возобновления загрузки",
                        "invalid_content_range",
                    )
                }
                restarted = true
            } catch (_: RangeNotSatisfiableException) {
                part.delete()
                if (restarted) {
                    throw ModelDownloadException(
                        "Сервер отклонил Range-запрос возобновления",
                        "range_not_satisfiable",
                    )
                }
                restarted = true
            }
        }
    }

    fun buildUrl(repo: String, revision: String, path: String): URL =
        URL("${baseUrl.trimEnd('/')}/$repo/resolve/$revision/${encodePath(path)}")

    private fun downloadAttempt(
        catalogFile: CatalogFile,
        repo: String,
        revision: String,
        part: File,
        resumeFrom: Long,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ) {
        var attempt = 0
        while (true) {
            if (isCancelled()) throw ModelCancelledException()
            val initialUrl = buildUrl(repo, revision, catalogFile.path)
            var currentUrl = initialUrl
            var redirects = 0
            var connection: HttpURLConnection? = null
            try {
                var responseCode: Int
                while (true) {
                    connection?.disconnect()
                    connection = openConnection(currentUrl, resumeFrom)
                    responseCode = connection.responseCode
                    if (responseCode in REDIRECT_CODES) {
                        if (redirects >= maxRedirects) {
                            throw ModelDownloadException(
                                "Слишком много redirects при загрузке ${catalogFile.path}",
                                "too_many_redirects",
                            )
                        }
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank()) {
                            throw ModelDownloadException(
                                "Redirect без Location для ${catalogFile.path}",
                                "redirect_without_location",
                            )
                        }
                        val next = try {
                            URL(currentUrl, location)
                        } catch (error: Exception) {
                            throw ModelDownloadException(
                                "Некорректный redirect URL для ${catalogFile.path}",
                                "invalid_redirect",
                                error,
                            )
                        }
                        validateScheme(next)
                        currentUrl = next
                        redirects += 1
                        continue
                    }
                    break
                }

                if (responseCode == 429 || responseCode == 408 || responseCode in 500..599) {
                    val retryAfter = parseRetryAfter(connection.getHeaderField("Retry-After"))
                    connection.disconnect()
                    connection = null
                    if (attempt >= maxRetries) {
                        throw ModelDownloadException(
                            "Сервер временно недоступен (HTTP $responseCode) для ${catalogFile.path}",
                            "http_$responseCode",
                        )
                    }
                    val delayMs = retryAfter ?: min(5_000L, 1_000L * (1L shl attempt))
                    attempt += 1
                    sleepWithCancelCheck(delayMs, isCancelled)
                    continue
                }
                if (responseCode == 416) {
                    throw RangeNotSatisfiableException("HTTP 416")
                }
                if (responseCode != 200 && responseCode != 206) {
                    throw ModelDownloadException(
                        "Ошибка загрузки ${catalogFile.path}: HTTP $responseCode",
                        "http_$responseCode",
                    )
                }

                var actualResume = resumeFrom
                var append = resumeFrom > 0L
                if (responseCode == 206) {
                    val contentRange = connection.getHeaderField("Content-Range")
                    val parsed = parseContentRange(contentRange)
                    if (parsed == null || parsed.first != resumeFrom || parsed.third != catalogFile.size ||
                        parsed.second < parsed.first || parsed.second >= catalogFile.size
                    ) {
                        throw RangeMismatchException("bad Content-Range: $contentRange")
                    }
                } else if (resumeFrom > 0L) {
                    // Сервер проигнорировал Range: безопасно начинаем файл заново.
                    actualResume = 0L
                    append = false
                }
                if (actualResume == 0L) onBytes(0L)
                var totalForFile = actualResume
                val buffer = ByteArray(64 * 1024)
                connection.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        while (true) {
                            if (isCancelled()) throw ModelCancelledException()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            if (isCancelled()) throw ModelCancelledException()
                            output.write(buffer, 0, read)
                            totalForFile += read
                            if (totalForFile > catalogFile.size) {
                                throw ModelDownloadException(
                                    "Размер загруженного файла превышает ожидаемый: ${catalogFile.path}",
                                    "size_mismatch",
                                )
                            }
                            onBytes(totalForFile)
                        }
                        output.flush()
                    }
                }
                if (part.length() != catalogFile.size) {
                    throw ModelDownloadException(
                        "Загрузка ${catalogFile.path} неполная (${part.length()} из ${catalogFile.size} байт)",
                        "incomplete_download",
                    )
                }
                onBytes(catalogFile.size)
                return
            } catch (error: ModelCancelledException) {
                throw error
            } catch (error: ModelDownloadException) {
                if (error.code == "size_mismatch") part.delete()
                throw error
            } catch (error: RangeMismatchException) {
                throw error
            } catch (error: RangeNotSatisfiableException) {
                throw error
            } catch (error: IOException) {
                throw ModelDownloadException(
                    "Сетевая ошибка при загрузке ${catalogFile.path}: ${error.javaClass.simpleName}",
                    "network_error",
                    error,
                )
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun openConnection(url: URL, resumeFrom: Long): HttpURLConnection {
        validateScheme(url)
        val connection = connectionFactory(url)
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "GigaEdgeAndroid/0.7.0")
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (resumeFrom > 0L) {
            connection.setRequestProperty("Range", "bytes=$resumeFrom-")
        }
        return connection
    }

    private fun validateScheme(url: URL) {
        val scheme = url.protocol.lowercase()
        if (scheme != "https" && !(scheme == "http" && !requireHttps)) {
            throw ModelDownloadException("Разрешён только HTTPS: ${url.protocol}", "insecure_url")
        }
    }

    private fun parseContentRange(value: String?): Triple<Long, Long, Long?>? {
        if (value.isNullOrBlank()) return null
        val match = CONTENT_RANGE.matchEntire(value.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
        return Triple(start, end, total)
    }

    private fun parseRetryAfter(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val seconds = value.trim().toLongOrNull() ?: return null
        if (seconds < 0L) return null
        return min(5_000L, seconds * 1000L)
    }

    private fun sleepWithCancelCheck(delayMs: Long, isCancelled: () -> Boolean) {
        if (delayMs <= 0L) return
        if (isCancelled()) throw ModelCancelledException()
        sleeper(delayMs)
        if (isCancelled()) throw ModelCancelledException()
    }

    private fun encodePath(path: String): String = path.split('/').joinToString("/") { encodeSegment(it) }

    private fun encodeSegment(segment: String): String {
        val bytes = segment.toByteArray(Charsets.UTF_8)
        val out = StringBuilder()
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            if (ch.isLetterOrDigit() && value < 128 || ch in "-._~") {
                out.append(ch)
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[value shr 4])
                out.append("0123456789ABCDEF"[value and 0x0F])
            }
        }
        return out.toString()
    }

    companion object {
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
    }
}
