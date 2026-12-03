package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkChecker
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpFormat
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class YtDlpLinkChecker(
    credentials: YtDlpCredentials,
    private val tool: YtDlpTool,
) : LinkChecker<YtDlpCredentials, YtDlpInfo, DownloadSize.Bytes>(credentials) {
    private val _videoName = MutableStateFlow<String?>(null)

    // only for an empty name, [suggestedName] would replace what the user has typed
    val videoName = _videoName.asStateFlow()
    override val suggestedName: StateFlow<String?> = MutableStateFlow(null)
    private val _downloadSize = MutableStateFlow<DownloadSize.Bytes?>(null)
    override val downloadSize: StateFlow<DownloadSize.Bytes?> = _downloadSize.asStateFlow()

    // asking yt-dlp takes seconds; another quality of the same page needs no new answer
    @Volatile
    private var last: Triple<String, YtDlpInfo, Long>? = null

    override suspend fun actualCheck(credentials: YtDlpCredentials): YtDlpInfo {
        last?.let { (link, info, time) ->
            if (link == credentials.link && System.currentTimeMillis() - time < CACHE_MS) return info
        }
        return tool.info(credentials.link).also { last = Triple(credentials.link, it, System.currentTimeMillis()) }
    }

    override fun infoUpdated(responseInfo: YtDlpInfo?) {
        val format = YtDlpFormat.parse(credentials.value.selectedFormat)
        _downloadSize.value = responseInfo?.estimatedSize(format)?.let { DownloadSize.Bytes(it) }
        _videoName.value = responseInfo?.let { YtDlpNames.of(it.title, credentials.value) }
    }

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}
