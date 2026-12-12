package ir.amirab.downloader.priority

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.downloaditem.DownloadJob
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.contexts.ResumedBy
import ir.amirab.downloader.downloaditem.contexts.User
import ir.amirab.downloader.queue.ManualDownloadQueue
import ir.amirab.downloader.utils.ExceptionUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * MyIDM (D-044): "download first". [items] is an ordered list of downloads. The first one that downloads gets most of the
 * connections ([DownloadShare.Boosted]), every other download goes on with a few ([DownloadShare.Background]). When it is
 * finished the next one of the list starts. Without a running download of the list nothing is changed at all.
 *
 * The first one starts at once, even when the limit of concurrent downloads is reached; nothing is paused for it.
 */
class DownloadPriorityManager(
    private val downloadManager: DownloadManager,
    private val manualDownloadQueue: ManualDownloadQueue?,
    private val scope: CoroutineScope,
    /** saved by the owner */
    private val storedItems: MutableStateFlow<List<Long>>,
    private val tick: Duration = 1.seconds,
) {
    val items: StateFlow<List<Long>> = storedItems.asStateFlow()

    private val _boosted = MutableStateFlow<Long?>(null)

    /** the download that has priority now */
    val boosted: StateFlow<Long?> = _boosted.asStateFlow()

    // everything below runs one after the other
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val balancer = PriorityBalancer()

    /** paused by the user or failed: not started again on its own */
    private val held = HashSet<Long>()

    /** its server didn't like so many connections */
    private val notBoostable = HashSet<Long>()
    private val retryingSince = HashMap<Long, Int>()
    private var lastSize: Pair<Long, Long>? = null
    private var ticker: Job? = null
    private var booted = false

    fun boot() {
        if (booted) return
        booted = true
        // subscribed before boot() returns, no event is missed
        scope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
            downloadManager.listOfJobsEvents.collect { event -> scope.launch(dispatcher) { onEvent(event) } }
        }
        scope.launch(dispatcher) {
            downloadManager.awaitBoot()
            // ids can be used again after a download was removed
            val unfinished = downloadManager.getDownloadList().filter { it.status != DownloadStatus.Completed }.map { it.id }.toSet()
            storedItems.update { list -> list.filter { it in unfinished }.distinct() }
            refresh()
        }
    }

    /** in this order before everything else; the first one starts now */
    fun downloadFirst(ids: List<Long>) = change {
        val wanted = ids.distinct().filter(::isUnfinished)
        if (wanted.isEmpty()) return@change
        held -= wanted.toSet()
        storedItems.update { wanted + (it - wanted.toSet()) }
        startNext()
    }

    /** after the ones that are in the list already */
    fun addToEnd(ids: List<Long>) = change {
        val wanted = ids.distinct().filter(::isUnfinished)
        storedItems.update { it + (wanted - it.toSet()) }
    }

    /** back to normal, it goes on downloading */
    fun remove(ids: List<Long>) = change { storedItems.update { it - ids.toSet() } }

    /** a new order for the same downloads */
    fun setOrder(ids: List<Long>) = change {
        storedItems.update { current -> ids.filter { it in current } + (current - ids.toSet()) }
        // only when the list is being worked on, sorting paused downloads must not start one
        if (storedItems.value.any(downloadManager::isJobActive)) startNext()
    }

    /** into the list (or to another place of it) in front of [before]; at the end without it */
    fun insertBefore(id: Long, before: Long?) = change {
        if (id == before || !isUnfinished(id)) return@change
        storedItems.update { current ->
            val others = current - id
            val place = others.indexOf(before).takeIf { it >= 0 } ?: others.size
            others.take(place) + id + others.drop(place)
        }
        if (storedItems.value.any(downloadManager::isJobActive)) startNext()
    }

    private fun change(block: suspend () -> Unit) {
        scope.launch(dispatcher) {
            block()
            refresh()
        }
    }

    private fun isUnfinished(id: Long) = downloadManager.getJobStatusOf(id).let { it != null && it != DownloadJobStatus.Finished }

    private suspend fun onEvent(event: DownloadManagerEvents) {
        val id = event.downloadItem.id
        when (event) {
            is DownloadManagerEvents.OnJobStarting -> {
                held -= id
            }

            is DownloadManagerEvents.OnJobCompleted, is DownloadManagerEvents.OnJobRemoved -> {
                held -= id
                notBoostable -= id
                val wasFirst = _boosted.value == id
                if (id in storedItems.value) {
                    storedItems.update { it - id }
                    if (wasFirst) startNext()
                }
            }

            is DownloadManagerEvents.OnJobCanceled -> if (id in storedItems.value) {
                held += id
                // after a pause by the user ("stop all" too) nothing else is started
                val failed = !ExceptionUtils.isNormalCancellation(event.e)
                if (failed && _boosted.value == id) startNext()
            }

            else -> {}
        }
        refresh()
    }

    /** the first one that can download, unless it does already */
    private suspend fun startNext() {
        val next = storedItems.value.firstOrNull {
            it !in held && (downloadManager.isJobActive(it) || downloadManager.canActivateJob(it))
        } ?: return
        if (downloadManager.isJobActive(next)) return
        // it doesn't wait for a free place
        manualDownloadQueue?.removeFromQueue(next)
        // not in this coroutine: it returns only when the server has answered
        scope.launch { downloadManager.startJob(next, ResumedBy(User)) }
    }

    private fun refresh() {
        val isUsed = storedItems.value.isNotEmpty()
        if (isUsed && ticker?.isActive != true) {
            ticker = scope.launch(dispatcher) {
                while (true) {
                    delay(tick)
                    onTick()
                }
            }
        }
        applyShares()
        if (!isUsed) {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun onTick() {
        for (id in storedItems.value) {
            if (downloadManager.getJobStatusOf(id) is DownloadJobStatus.Retrying) {
                retryingSince[id] = (retryingSince[id] ?: 0) + 1
                // may be because of the many connections
                if (id == _boosted.value) notBoostable += id
            } else {
                retryingSince -= id
            }
        }
        applyShares()
        val first = _boosted.value ?: return
        val size = jobOf(first)?.getDownloadedSize() ?: return
        lastSize?.takeIf { it.first == first }?.let { (_, before) ->
            val speed = ((size - before).coerceAtLeast(0) / (tick / 1.seconds)).toLong()
            balancer.onSecond(speed, maxConnections = downloadManager.settings.defaultThreadCount)
        }
        lastSize = first to size
    }

    private fun jobOf(id: Long): DownloadJob? = downloadManager.downloadJobs.find { it.id == id }

    private fun canUseBandwidth(id: Long) = when (downloadManager.getJobStatusOf(id)) {
        DownloadJobStatus.Downloading, DownloadJobStatus.Resuming -> true
        // a short hiccup doesn't change anything
        is DownloadJobStatus.Retrying -> (retryingSince[id] ?: 0) < RETRYING_TICKS
        else -> false
    }

    private fun applyShares() {
        val first = storedItems.value.firstOrNull(::canUseBandwidth)
        if (first != _boosted.value) {
            _boosted.value = first
            lastSize = null
            balancer.reset()
        }
        for (job in downloadManager.downloadJobs) {
            job.changeShare(
                when {
                    first == null -> DownloadShare.Normal
                    job.id != first -> background()
                    first in notBoostable -> DownloadShare.Normal
                    else -> DownloadShare.Boosted
                }
            )
        }
    }

    private fun background(): DownloadShare {
        val connections = balancer.connections
        return DownloadShare.Background(
            maxConnections = connections,
            torrentBytesPerSecond = when {
                connections >= downloadManager.settings.defaultThreadCount -> 0
                balancer.best == 0L -> FIRST_TORRENT_LIMIT
                else -> (balancer.best / 10 * (connections - 1)).coerceAtLeast(MIN_TORRENT_LIMIT)
            },
        )
    }

    private companion object {
        const val RETRYING_TICKS = 5
        const val FIRST_TORRENT_LIMIT = 256 * 1024L
        const val MIN_TORRENT_LIMIT = 64 * 1024L
    }
}
