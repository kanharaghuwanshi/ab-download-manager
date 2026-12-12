package com.abdownloadmanager.integration.remote

import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

data class RemoteServerSettings(
    val port: Int,
    /** see [RemoteAccess.newToken]; the server refuses every API call while it is empty */
    val token: String,
    /** all interfaces by default; clients outside the local network are refused anyway */
    val host: String = "0.0.0.0",
)

sealed interface RemoteServerStatus {
    data object Off : RemoteServerStatus
    data class Running(val port: Int) : RemoteServerStatus
    data class Failed(val message: String) : RemoteServerStatus

    /** [port] is taken (or reserved by Windows); [freePort] is a nearby one that works, if any */
    data class PortInUse(val port: Int, val freePort: Int?) : RemoteServerStatus
}

/**
 * MyIDM: the phone / LAN server (D-036). It is a server of its own: the browser integration server
 * (`integration:server`) stays on 127.0.0.1 and none of its routes are served here.
 */
class RemoteServer(
    private val handler: RemoteHandler,
    private val json: Json = defaultJson,
) {
    private val _status = MutableStateFlow<RemoteServerStatus>(RemoteServerStatus.Off)
    val status: StateFlow<RemoteServerStatus> = _status.asStateFlow()

    private val mutex = Mutex()
    private val token = AtomicReference("")
    private val limiter = FailedAuthLimiter()
    private var server: EmbeddedServer<*, *>? = null
    private var boundTo: Pair<String, Int>? = null

    /** starts, restarts or stops the server; null stops it. A new token alone does not restart it. */
    suspend fun apply(settings: RemoteServerSettings?) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (settings == null) {
                stopServer()
                _status.value = RemoteServerStatus.Off
                return@withContext
            }
            if (token.getAndSet(settings.token) != settings.token) limiter.clear()
            val target = settings.host to settings.port
            if (server != null && boundTo == target) return@withContext
            stopServer()
            try {
                val created = createServer(settings)
                created.start(wait = false)
                server = created
                boundTo = target
                _status.value = RemoteServerStatus.Running(settings.port)
            } catch (e: Throwable) {
                stopServer()
                _status.value = if (generateSequence(e) { it.cause }.any { it is BindException }) {
                    RemoteServerStatus.PortInUse(settings.port, findFreePort(settings.host, settings.port))
                } else {
                    RemoteServerStatus.Failed(e.message ?: e::class.simpleName ?: "error")
                }
            }
        }
    }

    /**
     * Not inside a coroutine block: there `embeddedServer` resolves to Ktor's `CoroutineScope.embeddedServer`, the server
     * becomes a child of that block and [apply] never returns.
     *
     * It gets a scope of its own with an exception handler: when the port is taken Ktor throws from `start` (handled in
     * [apply]) and also fails a root coroutine, which would reach the app's uncaught exception handler (crash window).
     */
    private fun createServer(settings: RemoteServerSettings): EmbeddedServer<*, *> =
        CoroutineScope(CoroutineExceptionHandler { _, _ -> }).embeddedServer(CIO, port = settings.port, host = settings.host) {
            setupRemoteRouting(json, handler, token::get, limiter)
        }

    private fun findFreePort(host: String, near: Int): Int? =
        (near + 1..minOf(near + 20, 65535)).firstOrNull { port ->
            runCatching { ServerSocket(port, 1, InetAddress.getByName(host)).close() }.isSuccess
        }

    private fun stopServer() {
        val running = server ?: return
        server = null
        boundTo = null
        runCatching { running.stop(gracePeriodMillis = 200, timeoutMillis = 1000) }
    }

    companion object {
        val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
