package ir.amirab.downloader.downloaditem.torrent

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.Downloader
import ir.amirab.downloader.downloaditem.IDownloadItem

class TorrentDownloader(
    val tool: TorrentTool,
) : Downloader<TorrentDownloadItem, TorrentDownloadJob, TorrentCredentials> {
    override fun createJob(item: TorrentDownloadItem, downloadManager: DownloadManager) =
        TorrentDownloadJob(item, downloadManager, tool)

    override fun accept(item: IDownloadItem) = item is TorrentDownloadItem
    override val downloadItemClass = TorrentDownloadItem::class
    override val downloadCredentialsClass = TorrentCredentials::class
    override val downloadJobClass = TorrentDownloadJob::class
    override val downloadItemSerializer = TorrentDownloadItem.serializer()
    override val downloadCredentialsSerializer = TorrentCredentials.serializer()
    override fun convertToCredentials(item: TorrentDownloadItem) = TorrentCredentials.from(item)
}
