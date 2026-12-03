package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.shared.downloaderinui.CredentialAndItemMapper
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem

class YtDlpMapper : CredentialAndItemMapper<YtDlpCredentials, YtDlpDownloadItem> {
    override fun itemToCredentials(item: YtDlpDownloadItem) =
        YtDlpCredentials(item.link, item.downloadPage, item.selectedFormat)

    override fun appliedCredentialsToItem(item: YtDlpDownloadItem, credentials: YtDlpCredentials) =
        item.copy().withCredentials(credentials).let { it.copy(name = YtDlpNames.withExtensionFor(it.name, credentials)) }

    override fun itemWithEditedName(item: YtDlpDownloadItem, name: String) = item.copy(name = name)
    override fun credentialsWithEditedLink(credentials: YtDlpCredentials, link: String) = credentials.copy(link = link)
}
