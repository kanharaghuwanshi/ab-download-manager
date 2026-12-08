package ir.amirab.downloader.downloaditem.torrent

import arrow.core.Option
import arrow.core.getOrElse
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import kotlinx.serialization.Serializable

/**
 * MyIDM: a torrent. [name] is the name of its file, or of its folder when it has several files.
 * [contentLength] counts only the [selectedFiles].
 */
@Serializable
data class TorrentDownloadItem(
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
    override var selectedFiles: List<Int>? = null,
    /** known after the metadata was loaded once */
    var infoHash: String? = null,
) : IDownloadItem, ITorrentCredentials {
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

    override fun copy(link: Option<String>, downloadPage: Option<String?>): TorrentDownloadItem = copy(
        link = link.getOrElse { this.link },
        downloadPage = downloadPage.getOrElse { this.downloadPage },
    )

    override fun validateItem() {
        validateCredentials()
        require(TorrentMetainfo.isSafeSegment(name)) { "the name of a torrent can't be a path" }
    }

    override fun validateCredentials() = TorrentLinks.validate(link)

    override fun withCredentials(credentials: IDownloadCredentials): TorrentDownloadItem = apply {
        if (credentials is ITorrentCredentials) {
            link = credentials.link
            downloadPage = credentials.downloadPage
            selectedFiles = credentials.selectedFiles
        }
    }

    fun applyFrom(other: TorrentDownloadItem) {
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
        selectedFiles = other.selectedFiles
        infoHash = other.infoHash
    }
}
