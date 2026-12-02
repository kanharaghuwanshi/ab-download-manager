package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.connection.response.HttpResponseInfo

/**
 * [tracks]: the media playlists to download, main (video) track first.
 * [master]: the choices, when the link is a master playlist.
 */
data class HLSResponseInfo(
    val httpResponseInfo: HttpResponseInfo,
    val tracks: List<HLSTrack>,
    val master: HLSMaster?,
) : IResponseInfo {
    val name: String?
        get() = httpResponseInfo.fileName
    val duration = tracks.first().playlist.mediaSegments()
        .sumOf { it.duration() }
        .takeIf { it > 0 }

    override val isSuccessFul: Boolean
        get() = httpResponseInfo.isSuccessFul
    override val requiresAuth: Boolean
        get() = httpResponseInfo.requireBasicAuth
    override val requireBasicAuth: Boolean
        get() = httpResponseInfo.requireBasicAuth
    override val isWebPage: Boolean
        get() = httpResponseInfo.isWebPage
    override val resumeSupport: Boolean
        get() = true
    override val unsuccessFullException: Throwable?
        get() = httpResponseInfo.unsuccessFullException
}
