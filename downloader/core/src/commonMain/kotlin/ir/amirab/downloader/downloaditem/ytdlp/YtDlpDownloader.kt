package ir.amirab.downloader.downloaditem.ytdlp

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.Downloader
import ir.amirab.downloader.downloaditem.IDownloadItem

class YtDlpDownloader(
    val tool: YtDlpTool,
) : Downloader<YtDlpDownloadItem, YtDlpDownloadJob, YtDlpCredentials> {
    override fun createJob(item: YtDlpDownloadItem, downloadManager: DownloadManager) =
        YtDlpDownloadJob(item, downloadManager, tool)

    override fun accept(item: IDownloadItem) = item is YtDlpDownloadItem
    override val downloadItemClass = YtDlpDownloadItem::class
    override val downloadCredentialsClass = YtDlpCredentials::class
    override val downloadJobClass = YtDlpDownloadJob::class
    override val downloadItemSerializer = YtDlpDownloadItem.serializer()
    override val downloadCredentialsSerializer = YtDlpCredentials.serializer()
    override fun convertToCredentials(item: YtDlpDownloadItem) = YtDlpCredentials.from(item)
}
