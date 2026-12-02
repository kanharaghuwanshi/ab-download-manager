package com.abdownloadmanager.shared.downloaderinui.hls

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkChecker
import com.abdownloadmanager.shared.util.FilenameFixer
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSPlaylistLoader
import ir.amirab.downloader.downloaditem.hls.HLSResponseInfo
import ir.amirab.util.HttpUrlUtils
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class HLSLinkChecker(
    credentials: HLSDownloadCredentials,
    private val client: HttpDownloaderClient,
) : LinkChecker<HLSDownloadCredentials, HLSResponseInfo, DownloadSize.Duration>(
    initialCredentials = credentials
) {
    private val _streamName: MutableStateFlow<String?> = MutableStateFlow(null)

    // MyIDM: for links without a name from the browser; [suggestedName] would replace that one
    val streamName = _streamName.asStateFlow()
    override val suggestedName: StateFlow<String?> = MutableStateFlow(null)
    private val _duration: MutableStateFlow<Double?> = MutableStateFlow(null)
    val duration: StateFlow<Double?> = _duration.asStateFlow()
    override val downloadSize: StateFlow<DownloadSize.Duration?> = _duration.mapStateFlow {
        it?.let(DownloadSize::Duration)
    }
    override fun infoUpdated(responseInfo: HLSResponseInfo?) {
        _streamName.value = responseInfo?.let { streamNameOf(it.name, credentials.value.link) }
        _duration.value = responseInfo?.duration
    }

    override suspend fun actualCheck(credentials: HLSDownloadCredentials): HLSResponseInfo {
        return HLSPlaylistLoader(client).load(credentials)
    }

    companion object {
        private val extensions = setOf("m3u8", "mpd")

        fun isStreamLink(link: String): Boolean {
            return HttpUrlUtils.isValidUrl(link) &&
                    HttpUrlUtils.createURL(link).encodedPath.substringAfterLast('.', "").lowercase() in extensions
        }

        /** the playlist is named .m3u8/.mpd, the file that is downloaded is a video */
        fun streamNameOf(name: String?, link: String): String {
            val base = (name ?: HttpUrlUtils.extractNameFromLink(link)).orEmpty()
            return FilenameFixer.fix(base.substringBeforeLast('.').ifBlank { "video" } + ".mp4")
        }
    }
}
