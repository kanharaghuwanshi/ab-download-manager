package com.abdownloadmanager.integration.remote

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

private const val MaxBodyBytes = 64 * 1024L

private val staticFiles = mapOf(
    "/" to ("index.html" to ContentType.Text.Html),
    "/app.js" to ("app.js" to ContentType.Text.JavaScript),
    "/app.css" to ("app.css" to ContentType.Text.CSS),
    "/icon.svg" to ("icon.svg" to ContentType.Image.SVG),
)
private val staticCache = ConcurrentHashMap<String, ByteArray>()

private fun loadStatic(name: String): ByteArray? = staticCache[name] ?: RemoteServer::class.java
    .getResourceAsStream("/remote-web/$name")?.use { it.readBytes() }?.also { staticCache[name] = it }

/** the page never sends the token in a cookie, so no CSRF; no CORS headers, so other sites can't read answers */
private fun ApplicationCall.securityHeaders() {
    response.header(
        "Content-Security-Policy",
        "default-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'",
    )
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Referrer-Policy", "no-referrer")
    response.header("X-Frame-Options", "DENY")
    response.header(HttpHeaders.CacheControl, "no-store")
}

internal fun Application.setupRemoteRouting(
    json: Json,
    handler: RemoteHandler,
    token: () -> String,
    limiter: FailedAuthLimiter,
) {
    suspend fun RoutingContext.error(status: HttpStatusCode, message: String) {
        call.respondText(json.encodeToString(RemoteError.serializer(), RemoteError(message)), ContentType.Application.Json, status)
    }

    suspend fun <T> RoutingContext.ok(serializer: KSerializer<T>, value: T) {
        call.respondText(json.encodeToString(serializer, value), ContentType.Application.Json)
    }

    /** every route: only clients on the local network */
    suspend fun RoutingContext.lanOnly(block: suspend RoutingContext.() -> Unit) {
        call.securityHeaders()
        if (!RemoteAccess.isLocalClient(call.request.local.remoteAddress)) {
            error(HttpStatusCode.Forbidden, "Only devices on the local network may use this page")
            return
        }
        block()
    }

    /** API routes: the token as `Authorization: Bearer <token>` */
    suspend fun RoutingContext.guarded(block: suspend RoutingContext.() -> Unit) = lanOnly {
        val client = call.request.local.remoteAddress
        if (limiter.isBlocked(client)) {
            call.response.header(HttpHeaders.RetryAfter, "600")
            error(HttpStatusCode.TooManyRequests, "Too many wrong tokens, try again later")
            return@lanOnly
        }
        val received = call.request.header(HttpHeaders.Authorization)
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)?.trim()
        if (!RemoteAccess.tokenMatches(token(), received)) {
            limiter.recordFailure(client)
            error(HttpStatusCode.Unauthorized, "Not paired: scan the QR code in the app again")
            return@lanOnly
        }
        block()
    }

    suspend fun <T> RoutingContext.body(serializer: KSerializer<T>): T? {
        val length = call.request.contentLength()
        if (length == null) {
            error(HttpStatusCode.LengthRequired, "Content-Length required")
            return null
        }
        if (length > MaxBodyBytes) {
            error(HttpStatusCode.PayloadTooLarge, "Request too large")
            return null
        }
        return runCatching { json.decodeFromString(serializer, call.receiveText()) }.getOrElse {
            error(HttpStatusCode.BadRequest, "Bad request")
            null
        }
    }

    suspend fun RoutingContext.idAction(action: suspend (Long) -> Boolean) = guarded {
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null || !action(id)) {
            error(HttpStatusCode.NotFound, "Not found")
        } else {
            call.respondText("{}", ContentType.Application.Json)
        }
    }

    routing {
        for ((path, file) in staticFiles) {
            get(path) {
                lanOnly {
                    val bytes = loadStatic(file.first)
                    if (bytes == null) error(HttpStatusCode.NotFound, "Not found")
                    else call.respondBytes(bytes, file.second)
                }
            }
        }
        get("/api/state") {
            guarded { ok(RemoteState.serializer(), handler.state()) }
        }
        post("/api/add") {
            guarded {
                val request = body(RemoteAddRequest.serializer()) ?: return@guarded
                if (request.links.isBlank()) {
                    error(HttpStatusCode.BadRequest, "No link")
                    return@guarded
                }
                ok(RemoteAddResult.serializer(), handler.add(request))
            }
        }
        post("/api/downloads/{id}/pause") { idAction(handler::pause) }
        post("/api/downloads/{id}/resume") { idAction(handler::resume) }
        post("/api/queues/{id}/start") { idAction(handler::startQueue) }
        post("/api/queues/{id}/stop") { idAction(handler::stopQueue) }
        post("/api/stop-all") {
            guarded {
                handler.stopAll()
                call.respondText("{}", ContentType.Application.Json)
            }
        }
        post("/api/speed-limit") {
            guarded {
                val limit = body(RemoteSpeedLimit.serializer()) ?: return@guarded
                if (limit.mode !in RemoteSpeedLimitMode.all || limit.bytesPerSecond < 0) {
                    error(HttpStatusCode.BadRequest, "Bad speed limit")
                    return@guarded
                }
                handler.setSpeedLimit(limit)
                ok(RemoteState.serializer(), handler.state())
            }
        }
    }
}
