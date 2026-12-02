package ir.amirab.downloader.downloaditem.hls

import io.lindstrom.m3u8.model.MasterPlaylist
import io.lindstrom.m3u8.model.MediaPlaylist
import io.lindstrom.m3u8.model.MediaType
import io.lindstrom.m3u8.parser.MasterPlaylistParser
import io.lindstrom.m3u8.parser.MediaPlaylistParser
import io.lindstrom.m3u8.parser.ParsingMode
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.downloaditem.dash.DashLoader
import ir.amirab.downloader.downloaditem.dash.DashManifest
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.exception.DownloadValidationException
import ir.amirab.downloader.exception.UnSuccessfulResponseException
import ir.amirab.downloader.part.MediaSegment
import ir.amirab.util.HttpUrlUtils
import okio.Buffer

/** MyIDM: one media playlist that belongs to a download. [url] is the base of its relative links. */
data class HLSTrack(
    val url: String,
    val playlist: MediaPlaylist,
    override val key: String? = null,
) : StreamTrack {
    override val duration get() = playlist.mediaSegments().sumOf { it.duration() }
    override fun plan(trackIndex: Int) = HLSSegmentPlanner.plan(this, trackIndex)
}

/**
 * MyIDM: the choices of a master playlist (links are absolute) or a DASH manifest (links are only keys),
 * best quality first.
 */
data class HLSMaster(
    val variants: List<HLSVariant>,
    val audios: List<HLSAudio>,
) {
    fun variantOf(link: String?): HLSVariant = variants.find { it.link == link }
        // same file with another token
        ?: link?.let { variants.filter { v -> samePath(v.link, it) }.singleOrNull() }
        ?: variants.first()

    private fun samePath(a: String?, b: String?) =
        a != null && b != null && a.substringBefore('?') == b.substringBefore('?')

    /** audio that can be played with [variant]; those without a link are inside the video itself */
    fun audiosOf(variant: HLSVariant): List<HLSAudio> = audios.filter { it.groupId == variant.audioGroup }

    fun audioOf(variant: HLSVariant, link: String?): HLSAudio? {
        val choices = audiosOf(variant)
        return choices.find { link != null && it.link == link }
            ?: choices.filter { samePath(it.link, link) }.singleOrNull()
            ?: choices.find { it.isDefault }
            ?: choices.firstOrNull()
    }
}

data class HLSVariant(
    val link: String,
    val bandwidth: Long,
    val width: Int?,
    val height: Int?,
    val frameRate: Double?,
    val audioGroup: String?,
    val codec: String? = null,
) {
    val key get() = "v:$height:$bandwidth"
}

data class HLSAudio(
    val link: String?,
    val groupId: String,
    val name: String,
    val language: String?,
    val isDefault: Boolean,
) {
    val key get() = "a:$groupId:$name:$language"
}

class HLSDrmProtectedException(method: String) : DownloadValidationException(
    "This stream is DRM protected or uses an unsupported encryption ($method). It can't be downloaded."
) {
    override fun isCritical() = true
}

class BadHLSResponseException(
    message: String, cause: Throwable? = null
) : DownloadValidationException(message, cause) {
    // the answer is not a playlist (login page, expired link...): asking again and again does not help
    override fun isCritical() = true
}

/**
 * MyIDM: loads a media playlist, or a master playlist with the selected (default: best) variant and its audio.
 */
class HLSPlaylistLoader(
    private val client: HttpDownloaderClient,
) {
    private class Loaded(val info: HttpResponseInfo, val text: String) {
        val url get() = info.requestUrl
    }

    suspend fun load(credentials: IHLSCredentials): HLSResponseInfo {
        val first = fetch(credentials, credentials.link)
        if (DashManifest.isDash(first.text)) {
            val dash = DashLoader(client).load(credentials, first.url, first.text)
            return HLSResponseInfo(first.info, dash.tracks, dash.master)
        }
        if (!isMaster(first.text)) {
            return HLSResponseInfo(first.info, listOf(HLSTrack(first.url, parseMedia(first.text))), null)
        }
        val master = parseMaster(first)
        val variant = master.variantOf(credentials.selectedVariant)
        val audio = master.audioOf(variant, credentials.selectedAudio)
        val links = listOfNotNull(variant.link to variant.key, audio?.link?.let { it to audio.key }).distinctBy { it.first }
        val tracks = links.map { (link, key) ->
            val loaded = fetch(credentials, link)
            HLSTrack(loaded.url, parseMedia(loaded.text), key)
        }
        return HLSResponseInfo(first.info, tracks, master)
    }

    private suspend fun fetch(credentials: IHLSCredentials, link: String): Loaded {
        return try {
            fetchFromServer(credentials, link)
        } catch (e: Exception) {
            // a playlist that works only once (or is made by the page): use the text the browser got
            val refused = e is UnSuccessfulResponseException || e is BadHLSResponseException
            val captured = credentials.capturedPlaylists?.get(link)?.let(::clean)
            if (!refused || captured == null || !isPlaylist(captured)) throw e
            Loaded(HttpResponseInfo(statusCode = 200, message = "captured by the browser", requestUrl = link), captured)
        }
    }

    private fun clean(text: String) = text.removePrefix("\uFEFF").trimStart()
    private fun isPlaylist(text: String) = text.startsWith("#EXTM3U") || DashManifest.isDash(text)

    private suspend fun fetchFromServer(credentials: IHLSCredentials, link: String): Loaded {
        return client.connect(HLSRequests.forLink(credentials, link), null, null).use { connection ->
            connection.responseInfo.expectSuccess()
            val buffer = Buffer()
            while (buffer.size <= MAX_PLAYLIST_SIZE) {
                if (connection.source.read(buffer, 64 * 1024) == -1L) break
            }
            if (buffer.size > MAX_PLAYLIST_SIZE) {
                throw BadHLSResponseException("the response is too big for a HLS or DASH playlist")
            }
            val text = clean(buffer.readUtf8())
            if (!isPlaylist(text)) {
                throw BadHLSResponseException(
                    "the link does not return a HLS or DASH playlist (content type: ${connection.responseInfo.responseHeaders["content-type"]})"
                )
            }
            Loaded(connection.responseInfo, text)
        }
    }

    private fun isMaster(text: String) = text.lineSequence().any { it.startsWith("#EXT-X-STREAM-INF") }

    private fun parseMaster(loaded: Loaded): HLSMaster {
        val playlist: MasterPlaylist = try {
            MasterPlaylistParser(ParsingMode.LENIENT).readPlaylist(loaded.text)
        } catch (e: Exception) {
            throw BadHLSResponseException("can't parse HLS master playlist", e)
        }
        val variants = playlist.variants().map {
            HLSVariant(
                link = resolve(loaded.url, it.uri()),
                bandwidth = it.bandwidth(),
                width = it.resolution().map { r -> r.width() }.orElse(null),
                height = it.resolution().map { r -> r.height() }.orElse(null),
                frameRate = it.frameRate().orElse(null),
                audioGroup = it.audio().orElse(null),
            )
        }.distinctBy { it.link }
        if (variants.isEmpty()) throw BadHLSResponseException("the master playlist has no variants")
        val audios = playlist.alternativeRenditions().filter { it.type() == MediaType.AUDIO }.map {
            HLSAudio(
                link = it.uri().map { uri -> resolve(loaded.url, uri) }.orElse(null),
                groupId = it.groupId(),
                name = it.name(),
                language = it.language().orElse(null),
                isDefault = it.defaultRendition().orElse(false),
            )
        }
        return HLSMaster(
            variants = variants.sortedWith(compareByDescending<HLSVariant> { it.height ?: 0 }.thenByDescending { it.bandwidth }),
            audios = audios,
        )
    }

    private fun parseMedia(text: String): MediaPlaylist {
        // looked up in the text: a key line the parser does not know must not slip through as "not encrypted"
        KEY_LINE.findAll(text).forEach { line ->
            val attributes = line.groupValues[1]
            val method = METHOD.find(attributes)?.groupValues?.get(1).orEmpty().trim()
            val keyFormat = KEY_FORMAT.find(attributes)?.groupValues?.get(1) ?: "identity"
            if (method != "NONE" && (method != "AES-128" || keyFormat != "identity")) {
                throw HLSDrmProtectedException(listOf(method, keyFormat).filter { it.isNotEmpty() }.joinToString(", "))
            }
        }
        val playlist = try {
            MediaPlaylistParser(ParsingMode.LENIENT).readPlaylist(text)
        } catch (e: Exception) {
            throw BadHLSResponseException("can't parse HLS playlist", e)
        }
        if (playlist.mediaSegments().isEmpty()) throw BadHLSResponseException("playlist has no segments")
        return playlist
    }

    companion object {
        private const val MAX_PLAYLIST_SIZE = 8L * 1024 * 1024
        private val KEY_LINE = Regex("^#EXT-X-KEY:(.*)$", RegexOption.MULTILINE)
        private val METHOD = Regex("(?:^|,)\\s*METHOD=([^,\\r\\n]+)")
        private val KEY_FORMAT = Regex("(?:^|,)\\s*KEYFORMAT=\"([^\"]*)\"")

        fun resolve(base: String, link: String): String {
            val resolved = link.takeIf { HttpUrlUtils.isValidUrl(it) }
                ?: HttpUrlUtils.createURL(base).resolve(link)?.toString()
            return resolved ?: throw BadHLSResponseException("invalid link in playlist: $link")
        }
    }
}

/** MyIDM: which of the captured headers go along with the segments, keys and sub playlists of a stream */
object HLSRequests {
    private val perHost = setOf("cookie", "authorization")
    private val never = setOf(
        "host", "range", "connection", "content-length", "content-type", "transfer-encoding", "accept-encoding",
        "te", "upgrade", "expect",
    )

    fun forLink(credentials: IHLSCredentials, link: String): HttpDownloadCredentials {
        val sameHost = hostOf(link).equals(hostOf(credentials.link), ignoreCase = true)
        val headers = credentials.headers?.filterKeys { name ->
            val key = name.lowercase()
            // conditional headers would give an empty 304; cookies belong to the host they were captured for
            key !in never && !key.startsWith("if-") && !key.startsWith("proxy-") && !key.startsWith("sec-") &&
                    (sameHost || key !in perHost)
        }
        return HttpDownloadCredentials(
            link = link,
            headers = headers,
            username = credentials.username.takeIf { sameHost },
            password = credentials.password.takeIf { sameHost },
            userAgent = credentials.userAgent,
        )
    }

    private fun hostOf(link: String): String? = runCatching { HttpUrlUtils.createURL(link).host }.getOrNull()
}

/** MyIDM: turns the media playlists of a stream into the parts to download */
object HLSSegmentPlanner {
    fun plan(track: HLSTrack, trackIndex: Int): List<MediaSegment> {
        val result = mutableListOf<MediaSegment>()
        fun nextId() = StreamTrack.firstPartId(trackIndex) + result.size
        var key: Pair<String, String?>? = null // link, IV
        var lastMap: String? = null
        var lastRangeLink: String? = null
        var nextRangeStart = 0L
        track.playlist.mediaSegments().forEachIndexed { index, segment ->
            // a key applies to all following segments until the next one
            segment.segmentKeys().lastOrNull()?.let {
                key = it.uri().orElse(null)?.let { uri ->
                    HLSPlaylistLoader.resolve(track.url, uri) to it.iv().orElse(null)
                }
            }
            segment.segmentMap().orElse(null)?.let { map ->
                val link = HLSPlaylistLoader.resolve(track.url, map.uri())
                val range = map.byteRange().orElse(null)
                val start = range?.let { it.offset().orElse(0L) }
                val identity = "$link@$start+${range?.length()}"
                if (identity != lastMap) {
                    lastMap = identity
                    result += MediaSegment(
                        segmentIndex = nextId(),
                        link = link,
                        duration = 0.0,
                        track = trackIndex,
                        rangeStart = start,
                        rangeLength = range?.length(),
                        keyLink = key?.first,
                        iv = key?.second,
                        trackKey = track.key,
                    )
                }
            }
            val link = HLSPlaylistLoader.resolve(track.url, segment.uri())
            val range = segment.byteRange().orElse(null)
            val start = range?.let {
                it.offset().orElse(null) ?: nextRangeStart.takeIf { link == lastRangeLink } ?: 0L
            }
            if (range != null && start != null) {
                lastRangeLink = link
                nextRangeStart = start + range.length()
            }
            val sequence = track.playlist.mediaSequence().toLong() + index
            result += MediaSegment(
                segmentIndex = nextId(),
                link = link,
                duration = segment.duration(),
                track = trackIndex,
                rangeStart = start,
                rangeLength = range?.length(),
                keyLink = key?.first,
                iv = key?.let { it.second ?: sequence.toString(16) },
                trackKey = track.key,
            )
        }
        return result
    }
}
