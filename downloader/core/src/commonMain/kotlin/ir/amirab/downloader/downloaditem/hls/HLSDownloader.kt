package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.Downloader
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.media.MediaMuxer
import kotlinx.serialization.KSerializer
import kotlin.reflect.KClass


class HLSDownloader(
    client: Lazy<HttpDownloaderClient>,
    // MyIDM: merges separate audio / converts the container, null = not supported on this platform
    private val muxer: MediaMuxer? = null,
) : Downloader<HLSDownloadItem, HLSDownloadJob, HLSDownloadCredentials> {

    val client: HttpDownloaderClient by client

    override fun createJob(
        item: HLSDownloadItem,
        downloadManager: DownloadManager
    ): HLSDownloadJob {
        return HLSDownloadJob(
            downloadItem = item,
            downloadManager = downloadManager,
            client = client,
            muxer = muxer,
        )
    }

    override fun accept(item: IDownloadItem): Boolean {
        return item is HLSDownloadItem
    }

    override val downloadItemClass: KClass<HLSDownloadItem> = HLSDownloadItem::class
    override val downloadCredentialsClass: KClass<HLSDownloadCredentials> = HLSDownloadCredentials::class
    override val downloadJobClass: KClass<HLSDownloadJob> = HLSDownloadJob::class
    override val downloadItemSerializer: KSerializer<HLSDownloadItem> = HLSDownloadItem.serializer()
    override val downloadCredentialsSerializer: KSerializer<HLSDownloadCredentials> =
        HLSDownloadCredentials.serializer()

    override fun convertToCredentials(item: HLSDownloadItem): HLSDownloadCredentials {
        return HLSDownloadCredentials.from(item)
    }
}
