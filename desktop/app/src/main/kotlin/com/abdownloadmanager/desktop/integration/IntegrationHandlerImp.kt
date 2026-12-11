package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.integration.model.YtDlpCredentialsFromIntegration
import com.abdownloadmanager.shared.downloaderinui.ytdlp.YtDlpNames
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpCredentials
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.integration.IntegrationHandler
import com.abdownloadmanager.integration.model.*
import com.abdownloadmanager.shared.downloaderinui.BasicDownloadItem
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.downloaderinui.hls.HLSLinkChecker
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import com.abdownloadmanager.shared.util.DownloadSystem
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.utils.OnDuplicateStrategy
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class IntegrationHandlerImp : IntegrationHandler, KoinComponent {
    val appComponent by inject<AppComponent>()
    val downloadSystem by inject<DownloadSystem>()
    val queueManager by inject<QueueManager>()
    val appSettings by inject<AppRepository>()
    private val downloaderInUiRegistry by inject<DownloaderInUiRegistry>()
    private val pageButtonOptions by inject<com.abdownloadmanager.desktop.pagebutton.PageButtonOptionsStorage>()
    private val linkRefreshManager by inject<com.abdownloadmanager.desktop.linkrefresh.LinkRefreshManager>()

    override suspend fun addDownloadByGui(
        request: AddDownloadsFromIntegration
    ) {
        val options = request.options
        // MyIDM: a download the user caught to refresh the link of an existing item is not added
        val list = request.items.filterNot { item ->
            item is HttpDownloadCredentialsFromIntegration && linkRefreshManager.tryTake(
                HttpDownloadCredentials(link = item.link, headers = item.headers, downloadPage = item.downloadPage),
                item.suggestedName,
            )
        }
        if (list.isEmpty()) return
        appComponent.externalCredentialComingIntoApp(
            list.map {
                convertToDownloadSystemCredentials(it)
            },
            options = ImportOptions(
                silentImport = if (options.silentAdd) {
                    SilentImportOptions(
                        silentDownload = options.silentStart
                    )
                } else if (options.fromPageButton && !pageButtonOptions.showAddDialog.value) {
                    // MyIDM: the user turned the window off for page buttons
                    SilentImportOptions(silentDownload = true)
                } else null,
                fromPageButton = options.fromPageButton,
            )
        )
    }

    override fun listQueues(): List<ApiQueueModel> {
        return queueManager.getAll().map { downloadQueue ->
            val queueModel = downloadQueue.getQueueModel()
            ApiQueueModel(id = queueModel.id, name = queueModel.name)
        }
    }

    override suspend fun addDownload(task: NewDownloadTask): Long {
        val addDownloaderInUiProps = convertToDownloadSystemCredentials(task.downloadSource)
        val downloaderInUi = downloaderInUiRegistry.getDownloaderOf(
            addDownloaderInUiProps.credentials
        ) ?: error("Downloader for ${addDownloaderInUiProps.credentials::class.qualifiedName} not found")
        val downloadItem = downloaderInUi.createBareDownloadItem(
            addDownloaderInUiProps.credentials,
            basicDownloadItem = BasicDownloadItem(
                folder = task.folder ?: appSettings.saveLocation.value,
                name = task.name ?: addDownloaderInUiProps.extraConfig.suggestedName
                ?: task.downloadSource.link.let {
                    val credentials = addDownloaderInUiProps.credentials
                    if (credentials is HLSDownloadCredentials) HLSLinkChecker.streamNameOf(null, it)
                    else if (credentials is YtDlpCredentials) YtDlpNames.of(null, credentials)
                    // MyIDM: the name in the magnet link, or of the .torrent file
                    else if (credentials is ir.amirab.downloader.downloaditem.torrent.TorrentCredentials)
                        ir.amirab.downloader.downloaditem.torrent.MagnetLink.parse(it)?.displayName
                            ?: it.substringAfterLast('/').substringAfterLast('\\').removeSuffix(".torrent").ifBlank { "torrent" }
                    else it.substringAfterLast("/")
                },
            ),
        )
        val id = downloadSystem.addDownload(
            newDownload = NewDownloadItemProps(
                downloadItem = downloadItem,
                onDuplicateStrategy = OnDuplicateStrategy.default(),
                extraConfig = null,
                context = EmptyContext,
            ),
            queueId = task.queueId,
            categoryId = task.categoryId,
        )
        val queueId = task.queueId
        // either start the queue or manually start the download
        // both of them at the same time is not good idea
        if (task.startQueue && queueId != null) {
            val queue = queueManager.getQueue(queueId)
            queue.start()
        } else {
            if (task.startDownload) {
                downloadSystem.userManualResume(id)
            }
        }
        return id
    }

    companion object {
        private fun convertToDownloadSystemCredentials(it: IDownloadCredentialsFromIntegration): AddDownloadCredentialsInUiProps {
            val credentials = when (it) {
                is HttpDownloadCredentialsFromIntegration -> {
                    // MyIDM: a magnet link that the browser has given like a normal link
                    if (ir.amirab.downloader.downloaditem.torrent.MagnetLink.parse(it.link) != null) {
                        ir.amirab.downloader.downloaditem.torrent.TorrentCredentials(link = it.link, downloadPage = it.downloadPage)
                    } else HttpDownloadCredentials(
                        link = it.link,
                        headers = it.headers,
                        downloadPage = it.downloadPage,
                    )
                }

                is HLSDownloadCredentialsFromIntegration -> {
                    HLSDownloadCredentials(
                        link = it.link,
                        headers = it.headers,
                        downloadPage = it.downloadPage,
                        selectedVariant = it.selectedVariant,
                        capturedPlaylists = it.playlists,
                    )
                }

                is com.abdownloadmanager.integration.model.TorrentCredentialsFromIntegration -> {
                    ir.amirab.downloader.downloaditem.torrent.TorrentCredentials(
                        link = it.link,
                        downloadPage = it.downloadPage,
                    )
                }

                is YtDlpCredentialsFromIntegration -> {
                    YtDlpCredentials(
                        link = it.link,
                        downloadPage = it.downloadPage,
                        selectedFormat = it.selectedFormat,
                    )
                }
            }
            return AddDownloadCredentialsInUiProps(
                credentials = credentials,
                extraConfig = AddDownloadCredentialsInUiProps.Configs(
                    suggestedName = it.suggestedName,
                )
            )
        }
    }
}
