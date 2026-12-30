package com.gigaedge.android.models

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections

class ModelRepositoryClientTest {

    private data class Request(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
    ) {
        fun header(name: String): String? = headers[name.lowercase()]
    }

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private lateinit var server: LocalHttpServer
    private lateinit var baseUrl: String
    private var handler: (Request, OutputStream) -> Unit = { _, _ -> }
    private val requests: MutableList<Pair<String, String?>> = Collections.synchronizedList(ArrayList())

    @Before
    fun setUp() {
        server = LocalHttpServer { request, output ->
            requests.add(request.path to request.header("Range"))
            try {
                handler(request, output)
            } catch (_: Exception) {
            }
        }
        baseUrl = "http://127.0.0.1:${server.port}"
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun client(sleeper: (Long) -> Unit = {}, requireHttps: Boolean = false): ModelRepositoryClient =
        ModelRepositoryClient(
            baseUrl = baseUrl,
            requireHttps = requireHttps,
            maxRetries = 2,
            sleeper = sleeper,
        )

    private fun file(path: String, data: ByteArray): CatalogFile =
        CatalogFile(path, data.size.toLong(), sha256(data))

    private fun destination(path: String): File = File(tempFolder.root, "staging/${path.substringAfter('/')}")

    private fun partOf(destination: File): File = File(destination.parentFile, "${destination.name}.part")

    @Test
    fun downloadsDirectlyAndReportsBytes() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        handler = { _, out -> respond(out, 200, data) }
        val onBytes = ArrayList<Long>()
        val dest = destination("core/model.bin")
        client().downloadFile(file("core/model.bin", data), "ai-sage/GigaEdge-Models", "rev", dest, onBytes = { onBytes.add(it) })
        assertArrayEquals(data, partOf(dest).readBytes())
        assertEquals(data.size.toLong(), onBytes.last())
        assertEquals(1, requests.size)
        assertNull(requests[0].second)
    }

    @Test
    fun followsHttpsRedirectChainWithinLimit() {
        val data = "redirected model bytes".toByteArray()
        handler = { request, out ->
            when (request.path) {
                "/ai-sage/GigaEdge-Models/resolve/rev/core/model.bin" ->
                    respond(out, 302, ByteArray(0), mapOf("Location" to "/step1"))
                "/step1" -> respond(out, 307, ByteArray(0), mapOf("Location" to "/final-data"))
                "/final-data" -> respond(out, 200, data)
                else -> respond(out, 404, ByteArray(0))
            }
        }
        val dest = destination("core/model.bin")
        client().downloadFile(file("core/model.bin", data), "ai-sage/GigaEdge-Models", "rev", dest)
        assertArrayEquals(data, partOf(dest).readBytes())
        assertEquals(3, requests.size)
    }

    @Test
    fun rejectsTooManyRedirects() {
        handler = { _, out -> respond(out, 302, ByteArray(0), mapOf("Location" to "/loop")) }
        val error = expectDownloadError {
            client().downloadFile(file("core/model.bin", "x".toByteArray()), "ai-sage/GigaEdge-Models", "rev", destination("core/model.bin"))
        }
        assertEquals("too_many_redirects", error.code)
    }

    @Test
    fun rejectsHttpWhenHttpsRequired() {
        val error = expectDownloadError {
            client(requireHttps = true).downloadFile(
                file("core/model.bin", "x".toByteArray()),
                "ai-sage/GigaEdge-Models",
                "rev",
                destination("core/model.bin"),
            )
        }
        assertEquals("insecure_url", error.code)
        assertEquals(0, requests.size)
    }

    @Test
    fun resumesFromPartWithValidRangeResponse() {
        val data = ByteArray(50_000) { (it % 239).toByte() }
        val catalogFile = file("core/model.bin", data)
        val dest = destination("core/model.bin")
        dest.parentFile.mkdirs()
        val part = partOf(dest)
        part.writeBytes(data.copyOfRange(0, 10_000))
        handler = { request, out ->
            if (request.header("Range") == "bytes=10000-") {
                respond(
                    out, 206, data.copyOfRange(10_000, data.size),
                    mapOf("Content-Range" to "bytes 10000-49999/50000"),
                )
            } else {
                respond(out, 200, data)
            }
        }
        client().downloadFile(catalogFile, "ai-sage/GigaEdge-Models", "rev", dest)
        assertArrayEquals(data, part.readBytes())
        assertEquals(1, requests.size)
        assertEquals("bytes=10000-", requests[0].second)
    }

    @Test
    fun restartsFromZeroWhenServerIgnoresRange() {
        val data = ByteArray(20_000) { 7 }
        val dest = destination("core/model.bin")
        dest.parentFile.mkdirs()
        val part = partOf(dest)
        part.writeBytes(data.copyOfRange(0, 5_000))
        handler = { _, out -> respond(out, 200, data) }
        client().downloadFile(file("core/model.bin", data), "ai-sage/GigaEdge-Models", "rev", dest)
        assertArrayEquals(data, part.readBytes())
        assertEquals(1, requests.size)
        assertEquals("bytes=5000-", requests[0].second)
    }

    @Test
    fun restartsFromZeroOnInvalidContentRangeOr416() {
        val data = ByteArray(12_000) { 3 }
        val catalogFile = file("core/model.bin", data)
        val dest = destination("core/model.bin")
        dest.parentFile.mkdirs()
        val part = partOf(dest)
        part.writeBytes(data.copyOfRange(0, 4_000))
        handler = { request, out ->
            if (request.header("Range") != null) {
                respond(
                    out, 206, data.copyOfRange(3_999, data.size),
                    mapOf("Content-Range" to "bytes 3999-11999/12000"),
                )
            } else {
                respond(out, 200, data)
            }
        }
        client().downloadFile(catalogFile, "ai-sage/GigaEdge-Models", "rev", dest)
        assertArrayEquals(data, part.readBytes())
        assertEquals(2, requests.size)
        assertEquals("bytes=4000-", requests[0].second)
        assertNull(requests[1].second)

        requests.clear()
        part.writeBytes(data.copyOfRange(0, 4_000))
        handler = { request, out ->
            if (request.header("Range") != null) {
                respond(out, 416, ByteArray(0))
            } else {
                respond(out, 200, data)
            }
        }
        client().downloadFile(catalogFile, "ai-sage/GigaEdge-Models", "rev", dest)
        assertArrayEquals(data, part.readBytes())
        assertEquals(2, requests.size)
        assertEquals("bytes=4000-", requests[0].second)
        assertNull(requests[1].second)
    }

    @Test
    fun retries429And5xxWithBoundedBackoff() {
        val data = "ok after retries".toByteArray()
        val delays = ArrayList<Long>()
        var count = 0
        handler = { _, out ->
            count += 1
            when (count) {
                1 -> respond(out, 429, ByteArray(0), mapOf("Retry-After" to "1"))
                2 -> respond(out, 503, ByteArray(0))
                else -> respond(out, 200, data)
            }
        }
        val dest = destination("core/model.bin")
        client(sleeper = { delays.add(it) }).downloadFile(
            file("core/model.bin", data), "ai-sage/GigaEdge-Models", "rev", dest
        )
        assertArrayEquals(data, partOf(dest).readBytes())
        assertEquals(listOf(1000L, 2000L), delays)
        assertEquals(3, requests.size)
    }

    @Test
    fun exhaustsRetriesOn5xx() {
        val delays = ArrayList<Long>()
        handler = { _, out -> respond(out, 502, ByteArray(0)) }
        val error = expectDownloadError {
            client(sleeper = { delays.add(it) }).downloadFile(
                file("core/model.bin", "data".toByteArray()),
                "ai-sage/GigaEdge-Models",
                "rev",
                destination("core/model.bin"),
            )
        }
        assertEquals("http_502", error.code)
        assertEquals(3, requests.size)
        assertEquals(listOf(1000L, 2000L), delays)
    }

    @Test
    fun cancelStopsStreamingAndKeepsPartialPartForResume() {
        val data = ByteArray(300_000) { (it % 127).toByte() }
        handler = { _, out -> respond(out, 200, data) }
        val dest = destination("core/model.bin")
        var cancelled = false
        try {
            client().downloadFile(
                file("core/model.bin", data),
                "ai-sage/GigaEdge-Models",
                "rev",
                dest,
                isCancelled = { cancelled },
                onBytes = { bytes -> if (bytes >= 64 * 1024) cancelled = true },
            )
            fail("expected ModelCancelledException")
        } catch (_: ModelCancelledException) {
        }
        val part = partOf(dest)
        assertTrue(part.isFile)
        assertTrue(part.length() >= 64 * 1024)
        assertTrue(part.length() < data.size)
    }

    @Test
    fun rejectsOversizedAndIncompleteBodies() {
        val expected = "0123456789".toByteArray()
        handler = { _, out -> respond(out, 200, ByteArray(20) { 1 }) }
        val oversized = expectDownloadError {
            client().downloadFile(file("core/model.bin", expected), "ai-sage/GigaEdge-Models", "rev", destination("core/model.bin"))
        }
        assertEquals("size_mismatch", oversized.code)
        assertFalse(partOf(destination("core/model.bin")).exists())

        handler = { _, out -> respond(out, 200, expected.copyOfRange(0, 4)) }
        val incomplete = expectDownloadError {
            client().downloadFile(file("core/model.bin", expected), "ai-sage/GigaEdge-Models", "rev", destination("core/model.bin"))
        }
        assertEquals("incomplete_download", incomplete.code)
    }

    private fun expectDownloadError(block: () -> Unit): ModelDownloadException {
        try {
            block()
        } catch (error: ModelDownloadException) {
            return error
        }
        fail("expected ModelDownloadException")
        throw AssertionError()
    }

    private fun respond(
        out: OutputStream,
        code: Int,
        body: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ) {
        val header = buildString {
            append("HTTP/1.1 $code Error\r\n")
            for ((key, value) in headers) append("$key: $value\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun sha256(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private class LocalHttpServer(
        private val onRequest: (Request, OutputStream) -> Unit,
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = serverSocket.localPort

        init {
            Thread({ acceptLoop() }, "ModelTestHttpServer").apply {
                isDaemon = true
                start()
            }
        }

        private fun acceptLoop() {
            while (!serverSocket.isClosed) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                Thread({ handle(socket) }, "ModelTestHttpConn").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        private fun handle(socket: Socket) {
            try {
                socket.use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
                    val requestLine = reader.readLine() ?: return
                    val parts = requestLine.split(' ')
                    val path = parts.getOrNull(1)?.substringBefore('?') ?: "/"
                    val headers = LinkedHashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                        }
                    }
                    onRequest(Request(parts.getOrNull(0) ?: "GET", path, headers), client.getOutputStream())
                }
            } catch (_: Exception) {
            }
        }

        override fun close() {
            try {
                serverSocket.close()
            } catch (_: Exception) {
            }
        }
    }
}
