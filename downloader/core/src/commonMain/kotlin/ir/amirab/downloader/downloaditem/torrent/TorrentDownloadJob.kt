package ir.amirab.downloader.downloaditem.torrent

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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

/**
 * MyIDM: a torrent downloaded by aria2 ([TorrentTool]). Pause stops the transfer, aria2 continues from its control file.
 * The parts are one per selected file and only show the progress. The `.torrent` is kept in `downloadData/<id>`.
 */
class TorrentDownloadJob(
    override val downloadItem: TorrentDownloadItem,
    downloadManager: DownloadManager,
    private val tool: TorrentTool,
) : DownloadJob(downloadManager) {
    private lateinit var destination: TorrentDownloadDestination
    override fun getDestination() = destination

    private val dataFolder get() = downloadManager.downloadDataFolder.resolve(id.toString())
    private val torrentFile get() = dataFolder.resolve("meta.torrent")

    @Volatile
    private var metainfo: TorrentMetainfo? = null

    @Volatile
    private var parts: List<RangedPart> = emptyList()

    fun getParts(): List<RangedPart> = parts
    fun getMetainfo(): TorrentMetainfo? = metainfo

    @Volatile
    var lastProgress: TorrentProgress? = null
        private set

    override fun getDownloadedSize(): Long = parts.sumOf { it.howMuchProceed() }

    override suspend fun actualBoot() {
        metainfo = withContext(Dispatchers.IO) {
            runCatching { TorrentMetainfo.parse(torrentFile.readBytes()) }.getOrNull()
        }
        initializeDestination()
        val meta = metainfo
        if (downloadItem.status == DownloadStatus.Completed && meta != null) {
            // left by seeding that the end of the app has stopped; nothing seeds this before the job is booted
            withContext(Dispatchers.IO) {
                TorrentDownloadDestination.controlFileOf(destination.outputFile.parentFile, meta).delete()
            }
        }
        parts = (downloadManager.partListDb.getParts(id) as? RangedParts)?.list.orEmpty().onEach {
            if (it.isCompleted) it.statusFlow.value = PartDownloadStatus.Completed
        }
    }

    override fun initializeDestination() {
        destination = TorrentDownloadDestination(
            outputFile = downloadManager.calculateOutputFile(downloadItem),
            dataFolder = dataFolder,
            metainfo = { metainfo },
            stopTransfer = { stopTransferBlocking() },
        )
    }

    private fun stopTransferBlocking() {
        val hash = metainfo?.infoHash ?: return
        val folder = File(downloadItem.folder)
        runBlocking { runCatching { tool.stop(hash, folder) } }
    }

    // start and stop never overlap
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
            activeDownloadScope?.coroutineContext?.job?.cancelAndJoin()
            activeDownloadScope = null
            lastProgress = null
            onDownloadCanceled(throwable)
        }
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

    /** the files go too: aria2 would continue them */
    private suspend fun forgetProgress() {
        val meta = metainfo
        withContext(Dispatchers.IO) {
            meta?.let { tool.stop(it.infoHash, File(downloadItem.folder)) }
            TorrentDownloadDestination.deleteTorrentFiles(destination.outputFile, meta)
        }
        parts = emptyList()
        updateLength()
    }

    private suspend fun loadMetainfo(): Pair<ByteArray, TorrentMetainfo> {
        if (torrentFile.isFile) {
            val bytes = torrentFile.readBytes()
            runCatching { TorrentMetainfo.parse(bytes) }.getOrNull()?.let { return bytes to it }
        }
        val bytes = tool.metadata(downloadItem.link)
        val meta = try {
            TorrentMetainfo.parse(bytes)
        } catch (e: Exception) {
            throw TorrentException.BadTorrent(e.message ?: "unreadable")
        }
        MagnetLink.parse(downloadItem.link)?.let {
            if (it.infoHash != meta.infoHash) throw TorrentException.BadTorrent("the metadata belongs to another torrent")
        }
        dataFolder.mkdirs()
        val partial = dataFolder.resolve("meta.torrent.tmp")
        partial.writeBytes(bytes)
        if (!partial.renameTo(torrentFile)) {
            torrentFile.delete()
            partial.renameTo(torrentFile)
        }
        return bytes to meta
    }

    private suspend fun run() {
        var failures = 0
        var isFirstAttempt = true
        while (true) {
            val sizeBefore = getDownloadedSize()
            onDownloadResuming(isFirstAttempt)
            try {
                downloadItem.status = DownloadStatus.Downloading
                if (downloadItem.startTime == null) downloadItem.startTime = System.currentTimeMillis()
                saveState()
                val (bytes, meta) = loadMetainfo()
                onMetainfo(meta)
                tool.download(
                    TorrentRequest(
                        torrent = bytes,
                        metainfo = meta,
                        folder = File(downloadItem.folder),
                        rootName = downloadItem.name,
                        selectedFiles = downloadItem.selectedFiles,
                        speedLimit = ::effectiveSpeedLimit,
                    ),
                    ::onProgress,
                )
                parts.forEach {
                    it.current = it.from + (it.partLength ?: 0)
                    it.statusFlow.value = PartDownloadStatus.Completed
                }
                onDownloadFinished()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackIfNOtUsual()
                if (getDownloadedSize() > sizeBefore) failures = 0
                failures++
                val decision = if (e is TorrentException) {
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
                        scope.launch { pause(if (failures > 1 && e !is TorrentException) TooManyErrorException(e) else e) }
                        return
                    }
                }
                isFirstAttempt = false
            }
        }
    }

    private fun onMetainfo(meta: TorrentMetainfo) {
        metainfo = meta
        if (downloadItem.infoHash != meta.infoHash) downloadItem.infoHash = meta.infoHash
        val selected = selectedFilesOf(meta)
        val wanted = selected.map { it.length }
        if (parts.map { it.partLength } != wanted) {
            var from = 0L
            parts = selected.map { file ->
                RangedPart(from = from, to = from + file.length - 1, current = from).also { from += file.length }
            }
        }
        updateLength()
    }

    private fun selectedFilesOf(meta: TorrentMetainfo): List<TorrentFile> {
        val selected = downloadItem.selectedFiles
        return meta.files.filter { selected == null || it.index in selected }
            // empty files have no bytes to show
            .filter { it.length > 0 }
    }

    private fun onProgress(progress: TorrentProgress) {
        lastProgress = progress
        val meta = metainfo ?: return
        val selected = selectedFilesOf(meta)
        progress.files.forEach { file ->
            val index = selected.indexOfFirst { it.index == file.index }
            val part = parts.getOrNull(index) ?: return@forEach
            part.current = part.from + file.completed.coerceIn(0, part.partLength ?: 0)
            part.statusFlow.value = when {
                part.isCompleted -> PartDownloadStatus.Completed
                progress.downloadSpeed > 0 -> PartDownloadStatus.ReceivingData
                else -> PartDownloadStatus.IDLE
            }
        }
        if (progress.isChecking) {
            if (status.value !is DownloadJobStatus.PreparingFile) _status.value = DownloadJobStatus.PreparingFile(null)
        } else if (status.value != DownloadJobStatus.Downloading) {
            onDownloadResumed()
        }
    }

    private fun updateLength() {
        downloadItem.contentLength = metainfo?.let { meta -> selectedFilesOf(meta).sumOf { it.length } }
            ?: IDownloadItem.LENGTH_UNKNOWN
    }

    // the global limit is shared by all downloads, here it can only be the limit of each one
    // MyIDM (D-044): peers can't be counted like connections, behind a priority download a torrent gets a speed limit
    private fun effectiveSpeedLimit(): Long =
        listOf(downloadItem.speedLimit, downloadManager.settings.globalSpeedLimit, share.torrentBytesPerSecond).filter { it > 0 }.minOrNull() ?: 0

    override fun onDownloadFinishedBeforeSave() {
        activeDownloadScope?.coroutineContext?.job?.cancel()
        activeDownloadScope = null
        lastProgress = null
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
        val otherTorrent = previous.link != new.link
        val otherFiles = previous.selectedFiles != new.selectedFiles
        val wasActive = _isDownloadActive.value
        if (wasActive && (otherTorrent || otherFiles || from != to)) pause()
        if (from != to) {
            // a seeding aria2 keeps the files open
            withContext(NonCancellable + Dispatchers.IO) { metainfo?.let { tool.stop(it.infoHash, File(previous.folder)) } }
            destination.moveOutput(to)
        }
        if (otherTorrent && previous.status != DownloadStatus.Completed) forgetProgress()
        downloadItem.applyFrom(new)
        if (otherTorrent) {
            withContext(Dispatchers.IO) { dataFolder.deleteRecursively() }
            metainfo = null
            downloadItem.infoHash = null
            parts = emptyList()
            updateLength()
        } else if (otherFiles) {
            metainfo?.let { onMetainfo(it) }
            if (previous.status == DownloadStatus.Completed) downloadItem.status = DownloadStatus.Paused
        }
        initializeDestination()
        saveState()
        if (wasActive && (otherTorrent || otherFiles)) scope.launch { resume() }
        return downloadItem
    }

    override suspend fun extraConfigsReceived(config: DownloadJobExtraConfig) {}
    override fun reloadSettings() {}

    private val itemSaveLock = Mutex()

    @Volatile
    private var lastSavedItem: TorrentDownloadItem? = null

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
}
