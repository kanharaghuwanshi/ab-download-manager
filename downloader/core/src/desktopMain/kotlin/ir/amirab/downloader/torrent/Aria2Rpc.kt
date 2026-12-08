package ir.amirab.downloader.torrent

import kotlinx.coroutines.future.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong

/** aria2 answered with an error, e.g. an unknown GID */
class Aria2RpcException(val code: Int, message: String) : IOException(message)

/** MyIDM: JSON-RPC of an aria2c that listens on 127.0.0.1 only, with a secret token */
internal class Aria2Rpc(port: Int, private val secret: String) {
    private val uri = URI("http://127.0.0.1:$port/jsonrpc")
    private val ids = AtomicLong()

    // never through a proxy
    private val client = HttpClient.newBuilder()
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(Duration.ofSeconds(5))
        .build()

    suspend fun call(method: String, vararg params: JsonElement): JsonElement {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ids.incrementAndGet().toString())
            put("method", method)
            put("params", buildJsonArray {
                add(JsonPrimitive("token:$secret"))
                params.forEach { add(it) }
            })
        }
        val request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        val json = runCatching { Json.parseToJsonElement(response.body()).jsonObject }
            .getOrElse { throw IOException("aria2 answered HTTP ${response.statusCode()} without JSON") }
        (json["error"] as? JsonObject)?.let { error ->
            throw Aria2RpcException(
                code = error["code"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: -1,
                message = error["message"]?.jsonPrimitive?.contentOrNull ?: "aria2 error",
            )
        }
        return json["result"] ?: throw IOException("aria2 answered without a result")
    }

    suspend fun callString(method: String, vararg params: JsonElement): String =
        call(method, *params).jsonPrimitive.content

    suspend fun tellStatus(gid: String, keys: List<String>): JsonObject =
        call("aria2.tellStatus", JsonPrimitive(gid), JsonArray(keys.map(::JsonPrimitive))).jsonObject

    companion object {
        fun options(values: Map<String, Any>): JsonObject = buildJsonObject {
            values.forEach { (key, value) ->
                when (value) {
                    is List<*> -> put(key, JsonArray(value.map { JsonPrimitive(it.toString()) }))
                    else -> put(key, value.toString())
                }
            }
        }
    }
}
