package com.abdownloadmanager.desktop.remote

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.integration.remote.RemoteAddRequest
import com.abdownloadmanager.integration.remote.RemoteAddResult
import com.abdownloadmanager.integration.remote.RemoteDownload
import com.abdownloadmanager.integration.remote.RemoteDownloadStatus
import com.abdownloadmanager.integration.remote.RemoteHandler
import com.abdownloadmanager.integration.remote.RemoteQueue
import com.abdownloadmanager.integration.remote.RemoteSpeedLimit
import com.abdownloadmanager.integration.remote.RemoteSpeedLimitMode
import com.abdownloadmanager.integration.remote.RemoteState
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import com.abdownloadmanager.shared.storage.SpeedLimitMode
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.extractors.linkextractor.DownloadCredentialsFromSimpleLink
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.monitor.IDownloadMonitor
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.utils.ExceptionUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** MyIDM: what the phone page may do (D-036); the same calls the main window uses. */
class RemoteHandlerImp(
    private val monitor: IDownloadMonitor,
    private val downloadSystem: DownloadSystem,
    private val queueManager: QueueManager,
    private val appRepository: AppRepository,
) : RemoteHandler, KoinComponent {
    // created with the UI, after this handler
    private val appComponent by inject<AppComponent>()

    override fun state(): RemoteState {
        val active = monitor.activeDownloadListFlow.value
        val completed = monitor.completedDownloadListFlow.value
        val downloads = active.sortedByDescending { it.dateAdded }.map { it.toRemote() } +
                completed.sortedByDescending { it.completeTime }.take(MaxCompleted).map {
                    RemoteDownload(
                        id = it.id,
                        name = it.name,
                        status = RemoteDownloadStatus.Completed,
                        size = it.contentLength,
                        downloaded = it.contentLength,
                        percent = 100,
                        speed = 0,
                        remainingSeconds = null,
                        canPause = false,
                        canResume = false,
                        dateAdded = it.dateAdded,
                        completeTime = it.completeTime,
                    )
                }
        return RemoteState(
            downloads = downloads,
            queues = queueManager.getAll().map {
                val model = it.getQueueModel()
                RemoteQueue(id = model.id, name = model.name, active = it.isQueueActive, items = model.queueItems.size)
            },
            speedLimit = RemoteSpeedLimit(
                mode = when (appRepository.speedLimitMode.value) {
                    SpeedLimitMode.Disabled -> RemoteSpeedLimitMode.Off
                    SpeedLimitMode.Enabled -> RemoteSpeedLimitMode.On
                    SpeedLimitMode.EnabledWhenBessy -> RemoteSpeedLimitMode.WhenBusy
                },
                bytesPerSecond = appRepository.speedLimiter.value,
            ),
            totalSpeed = active.sumOf { it.speed.coerceAtLeast(0) },
        )
    }

    private fun ProcessingDownloadItemState.toRemote(): RemoteDownload {
        val remoteStatus = if (isWaiting) RemoteDownloadStatus.Waiting else when (val s = status) {
            is DownloadJobStatus.Retrying -> RemoteDownloadStatus.Retrying
            DownloadJobStatus.Downloading, DownloadJobStatus.Resuming, is DownloadJobStatus.PreparingFile ->
                RemoteDownloadStatus.Downloading

            is DownloadJobStatus.Canceled ->
                if (ExceptionUtils.isNormalCancellation(s.e)) RemoteDownloadStatus.Paused else RemoteDownloadStatus.Error

            DownloadJobStatus.IDLE -> RemoteDownloadStatus.Added
            DownloadJobStatus.Finished -> RemoteDownloadStatus.Completed
        }
        return RemoteDownload(
            id = id,
            name = name,
            status = remoteStatus,
            size = contentLength,
            downloaded = progress,
            percent = percent,
            speed = speed.coerceAtLeast(0),
            remainingSeconds = remainingTime,
            canPause = canBePaused(),
            canResume = canBeResumed(),
            dateAdded = dateAdded,
            completeTime = completeTime,
        )
    }

    override suspend fun add(request: RemoteAddRequest): RemoteAddResult {
        // one link per line, so that magnet links are found too (the text search only knows http/ftp)
        val parts = request.links.split(Whitespace).filter { it.isNotBlank() }
        val credentials = DownloadCredentialsFromSimpleLink.extract(parts.joinToString("\n"))
            .distinct()
            .take(MaxLinks)
        val ignored = (parts.size - credentials.size).coerceAtLeast(0)
        if (credentials.isEmpty()) return RemoteAddResult(added = 0, ignored = ignored)
        val before = downloadSystem.getAllDownloadIds().toSet()
        // like a silent browser add: the app checks the link, picks name and category; start now or Main queue
        for (credential in credentials) {
            appComponent.openAddDownloadDialog(
                listOf(AddDownloadCredentialsInUiProps(credentials = credential)),
                ImportOptions(silentImport = SilentImportOptions(silentDownload = request.start)),
            )
        }
        // A silent add that needs the user (e.g. the file is already in the list) opens its window on the PC instead.
        // The phone can't see that, so wait a little for the new items (the silent add gives up after ~12 s).
        fun newItems() = (downloadSystem.getAllDownloadIds().toSet() - before).size
        val added = withTimeoutOrNull(AddWaitMillis) {
            var count: Int
            do {
                delay(300)
                count = newItems()
            } while (count < credentials.size)
            count
        } ?: newItems()
        val inList = added.coerceAtMost(credentials.size)
        return RemoteAddResult(added = inList, ignored = ignored, waitingOnPc = credentials.size - inList)
    }

    private fun isKnown(id: Long) = monitor.activeDownloadListFlow.value.any { it.id == id }

    override suspend fun pause(id: Long): Boolean {
        if (!isKnown(id)) return false
        downloadSystem.manualPause(id)
        return true
    }

    override suspend fun resume(id: Long): Boolean {
        if (!isKnown(id)) return false
        downloadSystem.userManualResume(id)
        return true
    }

    private fun queueOf(id: Long) = queueManager.getAll().firstOrNull { it.id == id }

    override suspend fun startQueue(id: Long): Boolean {
        val queue = queueOf(id) ?: return false
        if (!queue.isQueueActive) queue.start()
        return true
    }

    override suspend fun stopQueue(id: Long): Boolean {
        val queue = queueOf(id) ?: return false
        // like the main window: the schedule does not start it again in this time window
        queue.stopByUser()
        return true
    }

    override suspend fun stopAll() {
        queueManager.getAll().filter { it.isQueueActive }.forEach { it.stopByUser() }
        downloadSystem.stopAnything()
    }

    override fun setSpeedLimit(limit: RemoteSpeedLimit) {
        if (limit.bytesPerSecond > 0) appRepository.speedLimiter.value = limit.bytesPerSecond
        appRepository.speedLimitMode.value = when (limit.mode) {
            RemoteSpeedLimitMode.On -> SpeedLimitMode.Enabled
            RemoteSpeedLimitMode.WhenBusy -> SpeedLimitMode.EnabledWhenBessy
            else -> SpeedLimitMode.Disabled
        }
    }

    private companion object {
        const val MaxCompleted = 100
        const val MaxLinks = 50
        const val AddWaitMillis = 13_000L
        val Whitespace = Regex("""\s+""")
    }
}
