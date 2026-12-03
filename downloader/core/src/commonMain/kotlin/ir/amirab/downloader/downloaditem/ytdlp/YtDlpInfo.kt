package ir.amirab.downloader.downloaditem.ytdlp

import ir.amirab.downloader.connection.IResponseInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** a video quality; [label] is the short side, so a portrait video shows 1080p and not 1920p */
data class YtDlpQuality(val height: Int, val label: Int, val fps: Double?, val size: Long?)

/** what yt-dlp says about a page (`-J`) */
data class YtDlpInfo(
    val title: String?,
    val duration: Double?,
    val qualities: List<YtDlpQuality>,
    /** size of the audio track that would be taken, null when unknown */
    val audioSize: Long?,
    /** the videos need a separate audio track */
    val hasAudioTrack: Boolean,
) : IResponseInfo {
    override val isSuccessFul get() = true
    override val requiresAuth get() = false
    override val requireBasicAuth get() = false
    override val resumeSupport get() = true
    override val isWebPage get() = false
    override val unsuccessFullException: Throwable? get() = null

    fun estimatedSize(format: YtDlpFormat): Long? = when (format) {
        is YtDlpFormat.Audio -> if (format.extension == "m4a") audioSize else null
        is YtDlpFormat.Video -> videoSize(qualities.find { it.height == format.height })
        YtDlpFormat.Best -> videoSize(qualities.firstOrNull())
    }

    private fun videoSize(quality: YtDlpQuality?): Long? {
        val video = quality?.size ?: return null
        return if (hasAudioTrack) audioSize?.let { it + video } else video
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): YtDlpInfo {
            val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                ?: throw YtDlpException.Failed("unexpected answer from yt-dlp")
            if (root.string("_type") in setOf("playlist", "multi_video")) throw YtDlpException.Playlist()
            if (root.bool("is_live") == true || root.string("live_status") in setOf("is_live", "is_upcoming")) {
                throw YtDlpException.Live()
            }
            val all = (root["formats"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { it.string("ext") != "mhtml" }
            val formats = all.filter { it.bool("has_drm") != true }
            if (all.isNotEmpty() && formats.isEmpty()) throw YtDlpException.Drm()
            val videos = formats.filter { it.string("vcodec") != "none" && it.number("height") != null }
            val qualities = videos.groupBy { it.number("height")!!.toInt() }.map { (height, list) ->
                // the same preference as for the download (YtDlpArguments), only for the size that is shown
                val best = list.sortedWith(
                    compareByDescending<JsonObject> { it.number("fps") ?: 0.0 }
                        .thenByDescending { it.string("vcodec")?.startsWith("avc") == true }
                        .thenByDescending { it.number("tbr") ?: 0.0 }
                )
                val label = list.mapNotNull { it.number("width") }.maxOrNull()?.toInt()?.let { minOf(it, height) } ?: height
                YtDlpQuality(height, label, list.mapNotNull { it.number("fps") }.maxOrNull(), best.firstNotNullOfOrNull { it.size() })
            }.sortedByDescending { it.height }
            val audio = formats
                .filter { it.string("vcodec") == "none" && it.string("acodec") !in setOf(null, "none") }
                .sortedWith(
                    compareByDescending<JsonObject> { (it.number("audio_channels") ?: 2.0) <= 2 }
                        .thenByDescending { it.string("ext") == "m4a" }
                        .thenByDescending { it.number("abr") ?: it.number("tbr") ?: 0.0 }
                ).firstOrNull()
            return YtDlpInfo(
                title = root.string("title")?.takeIf { it.isNotBlank() },
                duration = root.number("duration"),
                qualities = qualities,
                audioSize = audio?.size(),
                hasAudioTrack = audio != null && videos.any { it.string("acodec") == "none" },
            )
        }

        private fun JsonObject.size() = (number("filesize") ?: number("filesize_approx"))?.toLong()?.takeIf { it > 0 }
        private fun JsonObject.primitive(key: String): JsonPrimitive? = (this[key] as JsonElement?) as? JsonPrimitive
        private fun JsonObject.string(key: String) = primitive(key)?.contentOrNull
        private fun JsonObject.number(key: String) = primitive(key)?.doubleOrNull
        private fun JsonObject.bool(key: String) = primitive(key)?.booleanOrNull
    }
}
