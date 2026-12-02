package ir.amirab.downloader.testutil

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * A small, controllable HTTP file server for engine tests.
 *
 * Every served file is described by a [FileSpec] whose knobs can be changed while a download runs:
 * range support, ETag, content length header, per-connection throttling, injected error statuses and
 * connections dropped in the middle of the body. [goOffline]/[goOnline] stop and restart the listener on
 * the same port to simulate a lost network (connection refused).
 */
class TestHttpServer : AutoCloseable {
    class FileSpec(
        @Volatile var content: ByteArray,
        @Volatile var supportsRange: Boolean = true,
        @Volatile var etag: String? = "\"v1\"",
        @Volatile var sendContentLength: Boolean = true,
        /** 0 = unlimited. Applies to each connection separately. */
        @Volatile var bytesPerSecondPerConnection: Long = 0,
        @Volatile var contentType: String = "application/octet-stream",
    ) {
        /** The next N requests (any kind) answer with [failStatus] and no body. */
        val failNextRequests = AtomicInteger(0)
        @Volatile var failStatus: Int = 503

        /** The next N body-carrying requests are cut after [dropAfterBytes] body bytes. */
        val dropNextRequests = AtomicInteger(0)
        @Volatile var dropAfterBytes: Long = 64 * 1024

        /**
         * Until this time (epoch ms) every request is accepted and then closed without any response, like a
         * server or firewall that resets connections ("unexpected end of stream" on the client).
         */
        @Volatile var resetConnectionsUntil: Long = 0

        /** request headers (lower case name -> required substring); anything else is answered with 403 */
        @Volatile var requiredHeaders: Map<String, String> = emptyMap()

        /** always answer with this status instead of the file, 0 = off */
        @Volatile var alwaysStatus: Int = 0

        @Volatile var lastRequestHeaders: Map<String, String> = emptyMap()

        val requests = AtomicInteger(0)
        val rangeRequests = AtomicInteger(0)
        val activeConnections = AtomicInteger(0)
        val maxActiveConnections = AtomicInteger(0)
        val bytesSent = AtomicLong(0)
    }

    private val files = ConcurrentHashMap<String, FileSpec>()
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "test-http").apply { isDaemon = true } }

    @Volatile
    private var server: HttpServer? = null
    var port: Int = 0
        private set

    fun start(): TestHttpServer {
        startOn(0)
        return this
    }

    private fun startOn(requestedPort: Int) {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", requestedPort), 64)
        s.executor = executor
        s.createContext("/") { exchange ->
            try {
                handle(exchange)
            } catch (_: IOException) {
                // client went away or we dropped the connection on purpose
            } finally {
                exchange.close()
            }
        }
        s.start()
        server = s
        port = s.address.port
    }

    /** Simulates a lost network: new connections are refused, open ones are cut. */
    fun goOffline() {
        server?.stop(0)
        server = null
    }

    fun goOnline() {
        check(server == null) { "already online" }
        startOn(port)
    }

    fun addFile(path: String, spec: FileSpec): String {
        files[path.removePrefix("/")] = spec
        return url(path)
    }

    fun addRandomFile(path: String, size: Int, seed: Int = path.hashCode()): Pair<String, FileSpec> {
        val spec = FileSpec(Random(seed).nextBytes(size))
        return addFile(path, spec) to spec
    }

    /** serves every file of [dir] under [prefix]; returns the specs by file name */
    fun addDirectory(prefix: String, dir: java.io.File): Map<String, FileSpec> =
        dir.listFiles()!!.filter { it.isFile }.associate { file ->
            val type = if (file.extension == "m3u8") "application/vnd.apple.mpegurl; charset=utf-8" else "application/octet-stream"
            val spec = FileSpec(file.readBytes(), contentType = type, etag = null)
            addFile("$prefix/${file.name}", spec)
            file.name to spec
        }

    fun url(path: String) = "http://127.0.0.1:$port/${path.removePrefix("/")}"

    override fun close() {
        goOffline()
        executor.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.path.removePrefix("/")
        val spec = files[path]
        if (spec == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        spec.requests.incrementAndGet()
        if (System.currentTimeMillis() < spec.resetConnectionsUntil) {
            // close without a status line
            return
        }
        if (spec.failNextRequests.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
            exchange.sendResponseHeaders(spec.failStatus, -1)
            return
        }
        spec.lastRequestHeaders = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() }
        if (spec.alwaysStatus != 0) {
            exchange.sendResponseHeaders(spec.alwaysStatus, -1)
            return
        }
        if (spec.requiredHeaders.any { (k, v) -> spec.lastRequestHeaders[k]?.contains(v) != true }) {
            exchange.sendResponseHeaders(403, -1)
            return
        }
        val content = spec.content
        val total = content.size.toLong()
        val headers = exchange.responseHeaders
        headers.add("Content-Type", spec.contentType)
        spec.etag?.let { headers.add("ETag", it) }

        var start = 0L
        var end = total - 1
        var status = 200
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        if (spec.supportsRange) {
            headers.add("Accept-Ranges", "bytes")
            if (rangeHeader != null) {
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(rangeHeader.trim())
                if (m != null) {
                    start = m.groupValues[1].toLong()
                    end = m.groupValues[2].takeIf { it.isNotEmpty() }?.toLong()?.coerceAtMost(total - 1) ?: (total - 1)
                    if (start > end || start >= total) {
                        headers.add("Content-Range", "bytes */$total")
                        exchange.sendResponseHeaders(416, -1)
                        return
                    }
                    status = 206
                    spec.rangeRequests.incrementAndGet()
                    headers.add("Content-Range", "bytes $start-$end/$total")
                }
            }
        }
        val length = end - start + 1
        val isHead = exchange.requestMethod.equals("HEAD", true)
        if (isHead) {
            if (spec.sendContentLength) headers.add("Content-Length", length.toString())
            exchange.sendResponseHeaders(status, -1)
            return
        }
        exchange.sendResponseHeaders(status, if (spec.sendContentLength) length else 0)

        val dropAt = if (spec.dropNextRequests.getAndUpdate { if (it > 0) it - 1 else 0 } > 0) {
            spec.dropAfterBytes
        } else null

        val active = spec.activeConnections.incrementAndGet()
        spec.maxActiveConnections.updateAndGet { maxOf(it, active) }
        try {
            writeBody(exchange.responseBody, spec, content, start, length, dropAt)
        } finally {
            spec.activeConnections.decrementAndGet()
        }
    }

    private fun writeBody(
        out: OutputStream,
        spec: FileSpec,
        content: ByteArray,
        start: Long,
        length: Long,
        dropAt: Long?,
    ) {
        val chunk = 16 * 1024
        var written = 0L
        val began = System.nanoTime()
        while (written < length) {
            if (dropAt != null && written >= dropAt) {
                // cut the connection without finishing the body
                throw IOException("dropped on purpose")
            }
            var n = minOf(chunk.toLong(), length - written).toInt()
            if (dropAt != null) n = minOf(n.toLong(), dropAt - written).toInt().coerceAtLeast(1)
            out.write(content, (start + written).toInt(), n)
            written += n
            spec.bytesSent.addAndGet(n.toLong())
            val bps = spec.bytesPerSecondPerConnection
            if (bps > 0) {
                val expectedNanos = written * 1_000_000_000L / bps
                val sleep = (expectedNanos - (System.nanoTime() - began)) / 1_000_000L
                if (sleep > 0) Thread.sleep(sleep)
            }
        }
        out.flush()
    }
}
