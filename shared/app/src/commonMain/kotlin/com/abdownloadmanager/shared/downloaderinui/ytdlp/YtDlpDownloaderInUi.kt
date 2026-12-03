package com.abdownloadmanager.shared.downloaderinui.ytdlp

import com.abdownloadmanager.shared.downloaderinui.BasicDownloadItem
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUi
import com.abdownloadmanager.shared.downloaderinui.edit.DownloadConflictDetector
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.SizeAndSpeedUnitProvider
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.ytdlp.IYtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadJob
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloader
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.downloader.monitor.ProcessingDownloadItemFactoryInputs
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.RangeBasedProcessingDownloadItemState
import ir.amirab.downloader.monitor.UiRangedPart
import ir.amirab.util.HttpUrlUtils
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Duration.Companion.minutes

/** MyIDM: the yt-dlp download type in the app */
class YtDlpDownloaderInUi(
    downloader: YtDlpDownloader,
    private val sizeAndSpeedUnitProvider: SizeAndSpeedUnitProvider,
) : DownloaderInUi<
        YtDlpCredentials,
        YtDlpInfo,
        DownloadSize.Bytes,
        YtDlpLinkChecker,
        YtDlpDownloadItem,
        YtDlpNewDownloadInputs,
        YtDlpEditDownloadInputs,
        YtDlpMapper,
        YtDlpDownloadJob,
        YtDlpDownloader,
        >(downloader) {
    override val name: StringSource = "yt-dlp".asStringSource()

    override fun acceptDownloadCredentials(item: IDownloadCredentials) = item is IYtDlpCredentials
    override fun supportsThisLink(link: String) = HttpUrlUtils.isValidUrl(link)
    override fun prefersThisLink(link: String) = YtDlpNames.isVideoPage(link)
    // the title, also the first download of yt-dlp itself
    override val silentNameTimeout = 2.minutes
    override fun createMinimumCredentials(link: String) = YtDlpCredentials(link)
    override fun createLinkChecker(initialCredentials: YtDlpCredentials) =
        YtDlpLinkChecker(initialCredentials, downloader.tool)

    override fun createBareDownloadItem(credentials: YtDlpCredentials, basicDownloadItem: BasicDownloadItem) =
        YtDlpDownloadItem(
            id = -1,
            folder = basicDownloadItem.folder,
            name = basicDownloadItem.name,
            link = credentials.link,
            contentLength = basicDownloadItem.contentLength,
            preferredConnectionCount = basicDownloadItem.preferredConnectionCount,
            speedLimit = basicDownloadItem.speedLimit,
            fileChecksum = basicDownloadItem.fileChecksum,
        ).withCredentials(credentials)

    override fun newDownloadUiChecker(
        initialCredentials: YtDlpCredentials,
        initialFolder: String,
        initialName: String,
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) = YtDlpNewDownloadUiChecker(
        initCredentials = initialCredentials,
        linkCheckerFactory = this,
        initialFolder = initialFolder,
        initialName = initialName,
        downloadSystem = downloadSystem,
        scope = scope,
    )

    override fun createNewDownloadInputs(
        initialCredentials: YtDlpCredentials,
        initialFolder: String,
        initialName: String,
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) = YtDlpNewDownloadInputs(
        newDownloadUiChecker(initialCredentials, initialFolder, initialName, downloadSystem, scope),
        sizeAndSpeedUnitProvider,
        scope,
    )

    override fun createEditDownloadChecker(
        currentDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
        editedDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
        linkChecker: YtDlpLinkChecker,
        conflictDetector: DownloadConflictDetector,
        scope: CoroutineScope,
    ) = YtDlpEditDownloadChecker(currentDownloadItem, editedDownloadItem, linkChecker, conflictDetector, scope)

    override fun createEditDownloadInputs(
        currentDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
        editedDownloadItem: MutableStateFlow<YtDlpDownloadItem>,
        conflictDetector: DownloadConflictDetector,
        scope: CoroutineScope,
    ) = YtDlpEditDownloadInputs(
        currentDownloadItem = currentDownloadItem,
        editedDownloadItem = editedDownloadItem,
        mapper = YtDlpMapper(),
        conflictDetector = conflictDetector,
        linkCheckerFactory = this,
        editDownloadCheckerFactory = this,
        scope = scope,
        sizeAndSpeedUnitProvider = sizeAndSpeedUnitProvider,
    )

    override fun createProcessingDownloadItemState(
        props: ProcessingDownloadItemFactoryInputs<YtDlpDownloadJob>,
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
