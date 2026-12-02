package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig

data class HLSDownloadJobExtraConfig(
    val tracks: List<StreamTrack>? = null
) : DownloadJobExtraConfig
