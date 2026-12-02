package ir.amirab.downloader.downloaditem.dash

import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.downloaditem.hls.HLSMaster
import ir.amirab.downloader.downloaditem.hls.HLSRequests
import ir.amirab.downloader.downloaditem.hls.IHLSCredentials
import ir.amirab.downloader.downloaditem.hls.StreamTrack
import ir.amirab.downloader.part.MediaSegment

/** MyIDM: the segments of one chosen [DashRepresentation] */
class DashTrack(
    private val representation: DashRepresentation,
    private val segments: List<DashSegment>,
) : StreamTrack {
    override val key get() = representation.key
    override val duration get() = segments.sumOf { it.duration }

    override fun plan(trackIndex: Int): List<MediaSegment> = segments.mapIndexed { index, segment ->
        MediaSegment(
            segmentIndex = StreamTrack.firstPartId(trackIndex) + index,
            link = segment.link,
            duration = segment.duration,
            track = trackIndex,
            rangeStart = segment.rangeStart,
            rangeLength = segment.rangeLength,
            trackKey = key,
            timeOffset = representation.timeOffset.takeIf { index == 0 && it != 0.0 },
        )
    }
}

/** MyIDM: turns a DASH manifest into the tracks to download */
class DashLoader(private val client: HttpDownloaderClient) {
    class Result(val tracks: List<DashTrack>, val master: HLSMaster)

    suspend fun load(credentials: IHLSCredentials, url: String, text: String): Result {
        val manifest = DashManifest.parse(url, text)
        val tracks = manifest.select(credentials.selectedVariant, credentials.selectedAudio).map {
            DashTrack(it, if (it.singleFile) splitLast(credentials, it) else it.segments)
        }
        return Result(tracks, manifest.master)
    }

    /** a whole quality in one file: downloaded in ranges, so that it can use several connections and be resumed */
    private suspend fun splitLast(credentials: IHLSCredentials, representation: DashRepresentation): List<DashSegment> {
        val file = representation.segments.last()
        val info = client.test(HLSRequests.forLink(credentials, file.link)).expectSuccess()
        val size = info.totalLength
        if (!info.resumeSupport || size == null || size <= CHUNK) return representation.segments
        val chunks = (0 until size step CHUNK).map { start ->
            val length = minOf(CHUNK, size - start)
            file.copy(rangeStart = start, rangeLength = length, duration = file.duration * length / size)
        }
        return representation.segments.dropLast(1) + chunks
    }

    companion object {
        const val CHUNK = 4L * 1024 * 1024
    }
}
