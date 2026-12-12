package com.abdownloadmanager.integration.remote

import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

class RemoteServerTest {
    private class FakeHandler : RemoteHandler {
        val added = mutableListOf<RemoteAddRequest>()
        val paused = mutableListOf<Long>()
        var limit = RemoteSpeedLimit(RemoteSpeedLimitMode.Off, 0)
        var stopAllCalls = 0

        override fun state() = RemoteState(
            downloads = listOf(
                RemoteDownload(
                    id = 7, name = "file <b>.zip", status = RemoteDownloadStatus.Downloading, size = 100, downloaded = 40,
                    percent = 40, speed = 10, remainingSeconds = 6, canPause = true, canResume = false,
                    dateAdded = 1, completeTime = -1,
                )
            ),
            queues = listOf(RemoteQueue(0, "Main", false, 1)),
            speedLimit = limit,
            totalSpeed = 10,
        )

        override suspend fun add(request: RemoteAddRequest): RemoteAddResult {
            added += request
            return RemoteAddResult(added = 1, ignored = 0)
        }

        override suspend fun pause(id: Long) = (id == 7L).also { if (it) paused += id }
        override suspend fun resume(id: Long) = id == 7L
        override suspend fun startQueue(id: Long) = id == 0L
        override suspend fun stopQueue(id: Long) = id == 0L
        override suspend fun stopAll() {
            stopAllCalls++
        }

        override fun setSpeedLimit(limit: RemoteSpeedLimit) {
            this.limit = limit
        }
    }

    private val handler = FakeHandler()
    private val server = RemoteServer(handler)
    private val client = HttpClient.newHttpClient()
    private val token = RemoteAccess.newToken()
    private val port = freePort()

    @AfterTest
    fun stop() = runBlocking { server.apply(null) }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun start(t: String = token, p: Int = port) = runBlocking {
        server.apply(RemoteServerSettings(port = p, token = t, host = "127.0.0.1"))
    }

    private fun call(
        path: String,
        body: String? = null,
        bearer: String? = token,
    ): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
        if (bearer != null) builder.header("Authorization", "Bearer $bearer")
        if (body != null) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun pageIsServedWithSecurityHeaders() {
        start()
        val page = call("/", bearer = null)
        assertEquals(200, page.statusCode())
        assertTrue(page.body().contains("app.js"))
        assertTrue(page.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"))
        assertEquals("nosniff", page.headers().firstValue("X-Content-Type-Options").orElse(""))
        assertEquals(200, call("/app.js", bearer = null).statusCode())
        assertEquals(200, call("/app.css", bearer = null).statusCode())
        assertEquals(404, call("/../build.gradle.kts", bearer = null).statusCode())
        // no CORS: other web sites can't read the answers
        assertFalse(call("/api/state").headers().firstValue("Access-Control-Allow-Origin").isPresent)
    }

    @Test
    fun apiNeedsTheToken() {
        start()
        assertEquals(401, call("/api/state", bearer = null).statusCode())
        assertEquals(401, call("/api/state", bearer = "wrong").statusCode())
        assertEquals(401, call("/api/add", """{"links":"https://example.com/a.zip"}""", bearer = null).statusCode())
        assertEquals(401, call("/api/downloads/7/pause", "{}", bearer = "").statusCode())
        assertEquals(401, call("/api/stop-all", "{}", bearer = token.dropLast(1)).statusCode())
        assertTrue(handler.added.isEmpty())
        assertTrue(handler.paused.isEmpty())
        assertEquals(0, handler.stopAllCalls)

        val state = call("/api/state")
        assertEquals(200, state.statusCode())
        assertTrue(state.body().contains("\"name\":\"file <b>.zip\""))
        assertEquals("no-store", state.headers().firstValue("Cache-Control").orElse(""))
    }

    @Test
    fun actions() {
        start()
        val add = call("/api/add", """{"links":"https://example.com/a.zip","start":false}""")
        assertEquals(200, add.statusCode())
        assertEquals(listOf(RemoteAddRequest("https://example.com/a.zip", start = false)), handler.added)
        assertEquals(400, call("/api/add", """{"links":"  "}""").statusCode())
        assertEquals(400, call("/api/add", "not json").statusCode())
        assertEquals(413, call("/api/add", """{"links":"${"x".repeat(70_000)}"}""").statusCode())

        assertEquals(200, call("/api/downloads/7/pause", "{}").statusCode())
        assertEquals(listOf(7L), handler.paused)
        assertEquals(404, call("/api/downloads/8/pause", "{}").statusCode())
        assertEquals(404, call("/api/downloads/abc/resume", "{}").statusCode())
        assertEquals(200, call("/api/queues/0/start", "{}").statusCode())
        assertEquals(404, call("/api/queues/5/stop", "{}").statusCode())
        assertEquals(200, call("/api/stop-all", "{}").statusCode())
        assertEquals(1, handler.stopAllCalls)

        assertEquals(200, call("/api/speed-limit", """{"mode":"on","bytesPerSecond":1048576}""").statusCode())
        assertEquals(RemoteSpeedLimit(RemoteSpeedLimitMode.On, 1048576), handler.limit)
        assertEquals(400, call("/api/speed-limit", """{"mode":"turbo","bytesPerSecond":1}""").statusCode())
        assertEquals(400, call("/api/speed-limit", """{"mode":"on","bytesPerSecond":-5}""").statusCode())
    }

    @Test
    fun tooManyWrongTokensBlockTheClient() {
        start()
        repeat(10) { assertEquals(401, call("/api/state", bearer = "guess$it").statusCode()) }
        val blocked = call("/api/state")
        assertEquals(429, blocked.statusCode())
        // a new token (the user pressed "New token") clears the list
        val renewed = RemoteAccess.newToken()
        start(t = renewed)
        assertEquals(200, call("/api/state", bearer = renewed).statusCode())
    }

    @Test
    fun newTokenWorksWithoutRestartAndOldOneStops() {
        start()
        assertEquals(200, call("/api/state").statusCode())
        val renewed = RemoteAccess.newToken()
        start(t = renewed)
        assertIs<RemoteServerStatus.Running>(server.status.value)
        assertEquals(401, call("/api/state").statusCode())
        assertEquals(200, call("/api/state", bearer = renewed).statusCode())
    }

    @Test
    fun busyPortIsReportedAndStopWorks() {
        ServerSocket(port, 50, java.net.InetAddress.getByName("127.0.0.1")).use {
            start()
            assertIs<RemoteServerStatus.PortInUse>(server.status.value)
        }
        start()
        assertIs<RemoteServerStatus.Running>(server.status.value)
        runBlocking { server.apply(null) }
        assertEquals(RemoteServerStatus.Off, server.status.value)
        try {
            call("/")
            fail("server still answers after stop")
        } catch (_: java.io.IOException) {
            // refused: expected
        }
    }

    /** a busy port must only show up in the status: an uncaught exception opens the app's crash window */
    @Test
    fun busyPortIsReportedWithoutUncaughtException() {
        val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            ServerSocket(port, 50, java.net.InetAddress.getByName("127.0.0.1")).use {
                start()
                Thread.sleep(500)
                val status = assertIs<RemoteServerStatus.PortInUse>(server.status.value)
                assertEquals(port, status.port)
                assertTrue(status.freePort != null && status.freePort != port)
            }
            assertEquals(emptyList<Throwable>(), uncaught.toList())
            // the port is free again: the same settings work now
            start()
            assertIs<RemoteServerStatus.Running>(server.status.value)
            assertEquals(200, call("/api/state").statusCode())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
