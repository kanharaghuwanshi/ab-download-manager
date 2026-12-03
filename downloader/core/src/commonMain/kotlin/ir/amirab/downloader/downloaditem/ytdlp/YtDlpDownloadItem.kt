package ir.amirab.downloader.downloaditem.ytdlp

import arrow.core.Option
import arrow.core.getOrElse
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.util.HttpUrlUtils
import kotlinx.serialization.Serializable

@Serializable
data class YtDlpDownloadItem(
    override var id: Long,
    override var folder: String,
    override var name: String,
    override var link: String,
    override var contentLength: Long = IDownloadItem.LENGTH_UNKNOWN,
    override var downloadPage: String? = null,
    override var dateAdded: Long = 0,
    override var startTime: Long? = null,
    override var completeTime: Long? = null,
    override var status: DownloadStatus = DownloadStatus.Added,
    override var preferredConnectionCount: Int? = null,
    override var speedLimit: Long = 0,
    override var fileChecksum: String? = null,
    override var selectedFormat: String? = null,
) : IDownloadItem, IYtDlpCredentials {
    override fun copy(
        id: Option<Long>,
        folder: Option<String>,
        name: Option<String>,
        link: Option<String>,
        contentLength: Option<Long>,
        downloadPage: Option<String?>,
        dateAdded: Option<Long>,
        startTime: Option<Long?>,
        completeTime: Option<Long?>,
        status: Option<DownloadStatus>,
        preferredConnectionCount: Option<Int?>,
        speedLimit: Option<Long>,
        fileChecksum: Option<String?>,
    ): IDownloadItem = copy(
        id = id.getOrElse { this.id },
        folder = folder.getOrElse { this.folder },
        name = name.getOrElse { this.name },
        link = link.getOrElse { this.link },
        contentLength = contentLength.getOrElse { this.contentLength },
        downloadPage = downloadPage.getOrElse { this.downloadPage },
        dateAdded = dateAdded.getOrElse { this.dateAdded },
        startTime = startTime.getOrElse { this.startTime },
        completeTime = completeTime.getOrElse { this.completeTime },
        status = status.getOrElse { this.status },
        preferredConnectionCount = preferredConnectionCount.getOrElse { this.preferredConnectionCount },
        speedLimit = speedLimit.getOrElse { this.speedLimit },
        fileChecksum = fileChecksum.getOrElse { this.fileChecksum },
    )

    override fun copy(link: Option<String>, downloadPage: Option<String?>): YtDlpDownloadItem = copy(
        link = link.getOrElse { this.link },
        downloadPage = downloadPage.getOrElse { this.downloadPage },
    )

    override fun validateItem() = validateCredentials()

    override fun validateCredentials() {
        require(HttpUrlUtils.isValidUrl(link)) { "only http(s) links are supported" }
    }

    override fun withCredentials(credentials: IDownloadCredentials): YtDlpDownloadItem = apply {
        if (credentials is IYtDlpCredentials) {
            link = credentials.link
            downloadPage = credentials.downloadPage
            selectedFormat = credentials.selectedFormat
        }
    }

    fun applyFrom(other: YtDlpDownloadItem) {
        id = other.id
        folder = other.folder
        name = other.name
        link = other.link
        contentLength = other.contentLength
        downloadPage = other.downloadPage
        dateAdded = other.dateAdded
        startTime = other.startTime
        completeTime = other.completeTime
        status = other.status
        preferredConnectionCount = other.preferredConnectionCount
        speedLimit = other.speedLimit
        fileChecksum = other.fileChecksum
        selectedFormat = other.selectedFormat
    }
}
