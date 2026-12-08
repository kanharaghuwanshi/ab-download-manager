package com.abdownloadmanager.shared.downloaderinui.torrent

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkChecker
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.downloaditem.torrent.MagnetLink
import ir.amirab.downloader.downloaditem.torrent.TorrentCredentials
import ir.amirab.downloader.downloaditem.torrent.TorrentFile
import ir.amirab.downloader.downloaditem.torrent.TorrentLinks
import ir.amirab.downloader.downloaditem.torrent.TorrentMetainfo
import ir.amirab.downloader.downloaditem.torrent.TorrentTool
import ir.amirab.util.HttpUrlUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** the metadata of a torrent */
class TorrentInfo(val metainfo: TorrentMetainfo) : IResponseInfo {
    override val isSuccessFul get() = true
    override val requiresAuth get() = false
    override val requireBasicAuth get() = false
    override val resumeSupport get() = true
    override val isWebPage get() = false
    override val unsuccessFullException: Throwable? get() = null
}

class TorrentLinkChecker(
    credentials: TorrentCredentials,
    private val tool: TorrentTool,
) : LinkChecker<TorrentCredentials, TorrentInfo, DownloadSize.Bytes>(credentials) {
    // only set, never cleared: a check after another file selection must not overwrite what the user has typed
    private val _suggestedName = MutableStateFlow(MagnetLink.parse(credentials.link)?.displayName?.let(::safeName))
    override val suggestedName: StateFlow<String?> = _suggestedName.asStateFlow()
    private val _downloadSize = MutableStateFlow<DownloadSize.Bytes?>(null)
    override val downloadSize: StateFlow<DownloadSize.Bytes?> = _downloadSize.asStateFlow()
    private val _files = MutableStateFlow<List<TorrentFile>>(emptyList())

    /** stays when the link is checked again */
    val files = _files.asStateFlow()

    // another file selection needs no new metadata
    @Volatile
    private var last: Pair<String, TorrentInfo>? = null

    override fun isCheckable(link: String) = TorrentLinks.isTorrentLink(link) || HttpUrlUtils.isValidUrl(link)

    override suspend fun actualCheck(credentials: TorrentCredentials): TorrentInfo {
        last?.let { (link, info) -> if (link == credentials.link) return info }
        val info = TorrentInfo(TorrentMetainfo.parse(tool.metadata(credentials.link)))
        last = credentials.link to info
        return info
    }

    override fun infoUpdated(responseInfo: TorrentInfo?) {
        val meta = responseInfo?.metainfo ?: return
        _files.value = meta.files
        _suggestedName.value = safeName(meta.name)
        _downloadSize.value = DownloadSize.Bytes(meta.lengthOf(credentials.value.selectedFiles))
    }

    private fun safeName(name: String) = name.takeIf { TorrentMetainfo.isSafeSegment(it) }
}
