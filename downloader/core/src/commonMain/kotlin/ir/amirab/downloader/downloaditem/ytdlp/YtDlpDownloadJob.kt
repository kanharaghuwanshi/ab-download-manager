package ir.amirab.downloader.downloaditem.ytdlp

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.downloaditem.DownloadJob
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadRetryPolicy
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.exception.TooManyErrorException
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.part.RangedParts
import ir.amirab.downloader.utils.printStackIfNOtUsual
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * MyIDM: a download made by an external yt-dlp. Pause ends the process, resume starts it again: yt-dlp continues its
 * own partial files in `downloadData/<id>`. The parts here are one per track and only for showing the progress.
 */
class YtDlpDownloadJob(
    override val downloadItem: YtDlpDownloadItem,
    downloadManager: DownloadManager,
    private val tool: YtDlpTool,
) : DownloadJob(downloadManager) {
    private lateinit var destination: YtDlpDownloadDestination
    override fun getDestination() = destination

    private val tempDirectory get() = downloadManager.downloadDataFolder.resolve(id.toString())

    @Volatile
    private var parts: List<RangedPart> = emptyList()

    // the tracks of [parts]; empty for parts that were loaded from the disk
    @Volatile
    private var trackIds: List<String> = emptyList()

    fun getParts(): List<RangedPart> = parts
    override fun getDownloadedSize(): Long = parts.sumOf { it.howMuchProceed() }

    override suspend fun actualBoot() {
        initializeDestination()
        parts = (downloadManager.partListDb.getParts(id) as? RangedParts)?.list.orEmpty().onEach {
            if (it.isCompleted) it.statusFlow.value = PartDownloadStatus.Completed
        }
    }

    override fun initializeDestination() {
        destination = YtDlpDownloadDestination(tempDirectory, downloadManager.calculateOutputFile(downloadItem))
    }

    // start and stop never overlap, two yt-dlp would write into the same files
    private val runLock = Mutex()

    override suspend fun resume() {
        boot()
        runLock.withLock {
            if (_isDownloadActive.value) return
            _isDownloadActive.value = true
            activeDownloadScope = newScopeBasedOn(scope).also {
                it.launch(Dispatchers.IO) { run() }
                it.launch { startSavingWhenProgressing() }
            }
        }
    }

    override suspend fun pause(throwable: Throwable) {
        boot()
        runLock.withLock {
            stopRunning()
            onDownloadCanceled(throwable)
        }
    }

    private suspend fun stopRunning() {
        activeDownloadScope?.coroutineContext?.job?.cancelAndJoin()
        activeDownloadScope = null
    }

    private suspend fun startSavingWhenProgressing() {
        status.collect {
            if (it == DownloadJobStatus.Downloading) {
                startAutoSaver()
                throw CancellationException("started")
            }
        }
    }

    override suspend fun reset() {
        pause()
        forgetProgress()
        downloadItem.status = DownloadStatus.Added
        downloadItem.startTime = null
        downloadItem.completeTime = null
        saveState()
        downloadManager.onDownloadItemChange(downloadItem)
    }

    private suspend fun forgetProgress() {
        withContext(Dispatchers.IO) {
            tool.endLeftOver(tempDirectory)
            tempDirectory.deleteRecursively()
        }
        parts = emptyList()
        trackIds = emptyList()
        downloadItem.contentLength = IDownloadItem.LENGTH_UNKNOWN
    }

    private suspend fun run() {
        var failures = 0
        var isFirstAttempt = true
        while (true) {
            val sizeBefore = getDownloadedSize()
            onDownloadResuming(isFirstAttempt)
            try {
                // also after a crash of the app: the previous yt-dlp may still be running
                tool.endLeftOver(tempDirectory)
                tempDirectory.mkdirs()
                downloadItem.status = DownloadStatus.Downloading
                if (downloadItem.startTime == null) downloadItem.startTime = System.currentTimeMillis()
                saveState()
                val file = downloadUnlessSpeedLimitChanges()
                if (file != null) {
                    destination.finishedFile = file
                    parts.forEach { it.statusFlow.value = PartDownloadStatus.Completed }
                    onDownloadFinished()
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackIfNOtUsual()
                if (getDownloadedSize() > sizeBefore) failures = 0
                failures++
                val decision = if (e is YtDlpException) {
                    DownloadRetryPolicy.Decision.GiveUp
                } else {
                    DownloadRetryPolicy.decide(
                        error = e,
                        consecutiveFailures = failures,
                        maxRetries = downloadManager.settings.maxDownloadRetryCount,
                        isFirstAttempt = isFirstAttempt,
                        retryNetworkErrorsIndefinitely = downloadManager.settings.retryNetworkErrorsIndefinitely,
                    )
                }
                when (decision) {
                    is DownloadRetryPolicy.Decision.RetryAfter -> {
                        _status.value = DownloadJobStatus.Retrying(decision.delayMs)
                        delay(decision.delayMs.milliseconds)
                    }

                    DownloadRetryPolicy.Decision.GiveUp -> {
                        // not from here, pause() waits for this coroutine
                        scope.launch { pause(if (failures > 1 && e !is YtDlpException) TooManyErrorException(e) else e) }
                        return
                    }
                }
                isFirstAttempt = false
            }
        }
    }

    /** yt-dlp reads its limit only when it starts; null = stopped because the limit is another one now */
    private suspend fun downloadUnlessSpeedLimitChanges(): File? = coroutineScope {
        val limit = effectiveSpeedLimit()
        val download = async { tool.download(request(limit), ::onEvent) }
        var limitChanged = false
        val watcher = launch {
            while (true) {
                delay(2_000.milliseconds)
                if (effectiveSpeedLimit() != limit && status.value == DownloadJobStatus.Downloading) {
                    limitChanged = true
                    download.cancelAndJoin()
                }
            }
        }
        try {
            download.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (limitChanged) null else throw e
        } finally {
            watcher.cancel()
        }
    }

    private fun request(speedLimit: Long) = YtDlpRequest(
        link = downloadItem.link,
        format = YtDlpFormat.parse(downloadItem.selectedFormat),
        extension = destination.outputFile.extension.lowercase(),
        folder = tempDirectory,
        bytesPerSecond = speedLimit,
        // yt-dlp reads it only when it starts, a later change of the share has no effect
        fragmentConnections = connectionsForShare().coerceIn(1, 16),
    )

    // the global limit is shared by all downloads, here it can only be the limit of each one
    private fun effectiveSpeedLimit(): Long =
        listOf(downloadItem.speedLimit, downloadManager.settings.globalSpeedLimit).filter { it > 0 }.minOrNull() ?: 0

    private fun onEvent(event: YtDlpEvent) {
        when (event) {
            is YtDlpEvent.Started -> {
                val ids = event.tracks.map { it.formatId }
                if (ids != trackIds) {
                    // keep what was shown before the restart of the app, if it looks like the same tracks
                    val old = parts.takeIf { trackIds.isEmpty() && it.size == ids.size }
                    parts = event.tracks.mapIndexed { index, track ->
                        partOf(index, track).also { part ->
                            val done = old?.get(index)?.howMuchProceed() ?: return@also
                            part.current = part.from + done.coerceAtMost(track.total ?: Long.MAX_VALUE)
                        }
                    }
                    trackIds = ids
                }
                parts.forEach {
                    it.statusFlow.value = if (it.isCompleted) PartDownloadStatus.Completed else PartDownloadStatus.IDLE
                }
                updateLength()
            }

            is YtDlpEvent.Progress -> {
                val track = event.track
                var index = trackIds.indexOf(track.formatId)
                if (index < 0) {
                    index = trackIds.size
                    parts = parts.take(index) + partOf(index, track)
                    trackIds = trackIds + track.formatId
                }
                val part = parts[index]
                if (track.total != null && track.total != part.partLength) {
                    part.to = part.from + track.total - 1
                }
                part.current = part.from + track.downloaded
                part.statusFlow.value =
                    if (part.isCompleted) PartDownloadStatus.Completed else PartDownloadStatus.ReceivingData
                updateLength()
                if (status.value != DownloadJobStatus.Downloading) onDownloadResumed()
            }

            YtDlpEvent.PostProcessing -> {
                if (status.value !is DownloadJobStatus.PreparingFile) _status.value = DownloadJobStatus.PreparingFile(null)
            }
        }
    }

    private fun partOf(index: Int, track: YtDlpTrackProgress): RangedPart {
        // the start is only an id here, far enough apart for any size
        val from = index * TRACK_DISTANCE
        return RangedPart(from = from, to = track.total?.let { from + it - 1 }, current = from + track.downloaded)
    }

    private fun updateLength() {
        val lengths = parts.map { it.partLength }
        downloadItem.contentLength =
            if (lengths.isEmpty() || lengths.any { it == null }) IDownloadItem.LENGTH_UNKNOWN else lengths.sumOf { it!! }
    }

    override fun onDownloadFinishedBeforeSave() {
        downloadItem.contentLength = destination.outputFile.length()
        activeDownloadScope?.coroutineContext?.job?.cancel()
        activeDownloadScope = null
    }

    override suspend fun changeConfig(
        updater: (IDownloadItem) -> Unit,
        extraConfig: DownloadJobExtraConfig?,
    ): IDownloadItem {
        boot()
        val previous = downloadItem.copy()
        val new = previous.copy().apply(updater)
        val from = downloadManager.calculateOutputFile(previous)
        val to = downloadManager.calculateOutputFile(new)
        val otherVideo = previous.link != new.link || previous.selectedFormat != new.selectedFormat
        val wasActive = _isDownloadActive.value
        if (wasActive && (otherVideo || from != to)) pause()
        if (from != to) destination.moveOutput(to)
        downloadItem.applyFrom(new)
        if (from != to) initializeDestination()
        if (otherVideo && previous.status != DownloadStatus.Completed) {
            // nothing of the old one may be continued
            forgetProgress()
        }
        saveState()
        if (wasActive && otherVideo) scope.launch { resume() }
        return downloadItem
    }

    override suspend fun extraConfigsReceived(config: DownloadJobExtraConfig) {}
    override fun reloadSettings() {}

    private val itemSaveLock = Mutex()

    @Volatile
    private var lastSavedItem: YtDlpDownloadItem? = null

    @Volatile
    private var lastSavedParts: List<RangedPart> = emptyList()

    override suspend fun actualSaveState() {
        itemSaveLock.withLock {
            val item = downloadItem.copy()
            if (item != lastSavedItem) {
                downloadManager.dlListDb.update(downloadItem)
                lastSavedItem = item
            }
            val copy = parts.map { it.copy() }
            if (copy != lastSavedParts) {
                downloadManager.partListDb.setParts(id, RangedParts(copy))
                lastSavedParts = copy
            }
        }
    }

    override suspend fun actualRestoreState() {
        parts = lastSavedParts.map { it.copy() }
    }

    private companion object {
        const val TRACK_DISTANCE = 1L shl 50
    }
}
