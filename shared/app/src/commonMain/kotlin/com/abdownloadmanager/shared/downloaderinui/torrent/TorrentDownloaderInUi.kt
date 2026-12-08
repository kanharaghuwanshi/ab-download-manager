package com.abdownloadmanager.shared.downloaderinui.torrent

import com.abdownloadmanager.shared.downloaderinui.BasicDownloadItem
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUi
import com.abdownloadmanager.shared.downloaderinui.edit.DownloadConflictDetector
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.torrent.ITorrentCredentials
import ir.amirab.downloader.downloaditem.torrent.TorrentCredentials
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloadItem
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloadJob
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloader
import ir.amirab.downloader.downloaditem.torrent.TorrentLinks
import ir.amirab.downloader.monitor.ProcessingDownloadItemFactoryInputs
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState
import ir.amirab.downloader.monitor.UiRangedPart
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Duration.Companion.minutes

/** MyIDM: the torrent download type in the app */
class TorrentDownloaderInUi(
    downloader: TorrentDownloader,
    private val sizeAndSpeedUnitProvider: SizeAndSpeedUnitProvider,
) : DownloaderInUi<
        TorrentCredentials,
        TorrentInfo,
        DownloadSize.Bytes,
        TorrentLinkChecker,
        TorrentDownloadItem,
        TorrentNewDownloadInputs,
        TorrentEditDownloadInputs,
        TorrentMapper,
        TorrentDownloadJob,
        TorrentDownloader,
        >(downloader) {
    override val name: StringSource = "Torrent".asStringSource()

    override fun acceptDownloadCredentials(item: IDownloadCredentials) = item is ITorrentCredentials
    override fun supportsThisLink(link: String) = TorrentLinks.isTorrentLink(link)
    override fun prefersThisLink(link: String) = TorrentLinks.isTorrentLink(link)

    // the name of a magnet link comes with its metadata, from the peers
    override val silentNameTimeout = 3.minutes
    override fun createMinimumCredentials(link: String) = TorrentCredentials(link.trim())
    override fun createLinkChecker(initialCredentials: TorrentCredentials) =
        TorrentLinkChecker(initialCredentials, downloader.tool)

    override fun createBareDownloadItem(credentials: TorrentCredentials, basicDownloadItem: BasicDownloadItem) =
        TorrentDownloadItem(
            id = -1,
            folder = basicDownloadItem.folder,
            name = basicDownloadItem.name,
            link = credentials.link,
            contentLength = basicDownloadItem.contentLength,
            speedLimit = basicDownloadItem.speedLimit,
        ).withCredentials(credentials)

    override fun newDownloadUiChecker(
        initialCredentials: TorrentCredentials,
        initialFolder: String,
        initialName: String,
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) = TorrentNewDownloadUiChecker(
        initCredentials = initialCredentials,
        linkCheckerFactory = this,
        initialFolder = initialFolder,
        initialName = initialName,
        downloadSystem = downloadSystem,
        scope = scope,
    )

    override fun createNewDownloadInputs(
        initialCredentials: TorrentCredentials,
        initialFolder: String,
        initialName: String,
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) = TorrentNewDownloadInputs(
        newDownloadUiChecker(initialCredentials, initialFolder, initialName, downloadSystem, scope),
        sizeAndSpeedUnitProvider,
    )

    override fun createEditDownloadChecker(
        currentDownloadItem: MutableStateFlow<TorrentDownloadItem>,
        editedDownloadItem: MutableStateFlow<TorrentDownloadItem>,
        linkChecker: TorrentLinkChecker,
        conflictDetector: DownloadConflictDetector,
        scope: CoroutineScope,
    ) = TorrentEditDownloadChecker(currentDownloadItem, editedDownloadItem, linkChecker, conflictDetector, scope)

    override fun createEditDownloadInputs(
        currentDownloadItem: MutableStateFlow<TorrentDownloadItem>,
        editedDownloadItem: MutableStateFlow<TorrentDownloadItem>,
        conflictDetector: DownloadConflictDetector,
        scope: CoroutineScope,
    ) = TorrentEditDownloadInputs(
        currentDownloadItem = currentDownloadItem,
        editedDownloadItem = editedDownloadItem,
        mapper = TorrentMapper(),
        conflictDetector = conflictDetector,
        linkCheckerFactory = this,
        editDownloadCheckerFactory = this,
        scope = scope,
        units = sizeAndSpeedUnitProvider,
    )

    override fun createProcessingDownloadItemState(
        props: ProcessingDownloadItemFactoryInputs<TorrentDownloadJob>,
    ): ProcessingDownloadItemState {
        val job = props.downloadJob
        val item = job.downloadItem
        return RangeBasedProcessingDownloadItemState(
            id = item.id,
            folder = item.folder,
            name = item.name,
            contentLength = item.contentLength,
            dateAdded = item.dateAdded,
            startTime = item.startTime ?: -1,
            completeTime = item.completeTime ?: -1,
            status = job.status.value,
            saveLocation = item.name,
            parts = job.getParts().map { UiRangedPart.fromPart(it, item.contentLength) },
            speed = props.speed,
            supportResume = true,
            downloadLink = item.link,
            isWaiting = props.isWaiting,
        )
    }
}
