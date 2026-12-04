@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader.queue

import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.DownloadManagerMinimalControl
import ir.amirab.downloader.db.DownloadQueuePersistedDataAccess
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.downloaditem.contexts.Queue
import ir.amirab.downloader.downloaditem.contexts.ResumedBy
import ir.amirab.downloader.downloaditem.contexts.StoppedBy
import ir.amirab.downloader.utils.swap
import ir.amirab.downloader.utils.swapped
import ir.amirab.util.coroutines.debounce
import ir.amirab.util.guardedEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ir.amirab.downloader.utils.ExceptionUtils
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime


class DownloadQueue(
    persistedModel: QueueModel,
    val persistedData: DownloadQueuePersistedDataAccess,
    val downloadEvents: DownloadManagerMinimalControl,
    val onQueueEvent: (QueueEvent) -> Unit,
    // MyIDM: used when this queue has no schedule of its own; null = there is none
    private val globalSchedule: StateFlow<ScheduleTimes?> = MutableStateFlow(null),
    private val clock: Clock = Clock.System,
) {
    private val scope = CoroutineScope(SupervisorJob())

    //    private val mutex = Mutex()
    private var booted = guardedEntry()

    private val _queueModel = MutableStateFlow(
        persistedModel
    )
    val queueModel = _queueModel.asStateFlow()
    fun getQueueModel() = queueModel.value

    // this must not change
    val id: Long = getQueueModel().id
    private val stopQueueOnEmpty: Boolean
        get() = getQueueModel().stopQueueOnEmpty
    private val maxConcurrent
        get() = getQueueModel().maxConcurrent
    private val scheduleTimes: ScheduleTimes
        get() = getQueueModel().scheduledTimes

    private val activeItems = mutableSetOf<Long>()
    private val canceledItems = mutableSetOf<Long>()
    private val trimmedItems = mutableSetOf<Long>()

    // MyIDM: for the summary of OnQueueBecomesEmpty
    private val failedItems = mutableSetOf<Long>()
    private var completedCount = 0

    // what happened since the last OnQueueBecomesEmpty; kept here, an argument of the debounced call can get lost
    private enum class Change { Finished, Canceled }

    @Volatile
    private var lastChange: Change? = null

    private val _queueActiveFlow = MutableStateFlow(false)
    val activeFlow = _queueActiveFlow.asStateFlow()
    val isQueueActive: Boolean get() = activeFlow.value

    fun onEvent(event: QueueEvent) {
        this.onQueueEvent(event)
    }

    fun boot() {
        booted.action {
            startListenerJob()
            setupAutoStartAndStop()
            globalSchedule.drop(1).onEach { setupAutoStartAndStop() }.launchIn(scope)
            setupAutoSave()
        }
    }

    private fun setupAutoSave() {
        queueModel.onEach {
            persist()
        }.launchIn(scope)
    }

    private fun setActive(v: Boolean) {
        _queueActiveFlow.value = v
        if (v) {
//            println("start queue job")
        } else {
//            println("stop queue job")
        }
    }

    private fun onDownloadCanceled(id: Long, e: Throwable) {
        activeItems.remove(id)
        if (isQueueActive) {
            if (!trimmedItems.remove(id)) {
                canceledItems.add(id)
                if (!ExceptionUtils.isNormalCancellation(e)) failedItems.add(id)
                lastChange = Change.Canceled
            }
        }
        shake()
    }


    private fun onDownloadFinished(id: Long) {
        removeFromQueue(id)
        if (isQueueActive) {
            completedCount++
            lastChange = Change.Finished
        }
        shake()
    }

    fun start() {
        if (stopping) return
//        println("on start queue")
        canceledItems.clear()
        trimmedItems.clear()
        failedItems.clear()
        completedCount = 0
        lastChange = null
        stoppedByUserAt(null)
        ensureBooted()
        setActive(true)
//        println("starting")
        shake(
            delayed = false
        )
        return
    }

    private fun ensureBooted() {
        if (!booted.isDone()) {
            error("queue is not booted!")
        }
    }

    private fun shake(
        delayed: Boolean = true,
    ) {
        if (delayed) {
            debouncedShake()
        } else {
            actualShake()
        }
    }

    private fun actualShake() {
//        println("shake queue")
        when {
            !isQueueActive -> {}
            activeItems.isEmpty() && (getDownloadableItemFromQueue() == null) -> {
                // MyIDM: an item that the user downloads outside of the queue isn't done yet
                if (getQueueModel().queueItems.any { it !in canceledItems && downloadEvents.isJobActive(it) }) return
                if (stopQueueOnEmpty) {
                    stop()
                }
                lastChange?.let { change ->
                    lastChange = null
                    val left = getQueueModel().queueItems.filter { it in canceledItems }
                    onEvent(
                        QueueEvent.OnQueueBecomesEmpty(
                            queueId = id,
                            completed = completedCount,
                            failed = left.count { it in failedItems },
                            paused = left.count { it !in failedItems },
                            // removing the last item is not the end of the work
                            lastOneFinished = change == Change.Finished,
                        )
                    )
                    completedCount = 0
                }
            }

            else -> {
                if (activeItems.size < maxConcurrent) {
                    extend()
                } else if (activeItems.size > maxConcurrent) {
                    trim()
                }
            }
        }
    }

    // Note: it mostly happens in ManualDownloadQueue. couldn't fully reproduce it here yet. adding it just for safety.
    // If multiple downloads are canceled at the same time, multiple `shake` calls may occur.
    // In these situations, there is an issue where other downloads might resume
    // (even though they are already being stopped but their events have not been received yet).
    // So we use a debounced call to ensure all events are received first.
    val debouncedShake = scope.debounce(
        fn = ::actualShake,
        delayMillis = 500,
    )

    private var listenerJob: Job? = null
    private fun startListenerJob() {
        listenerJob = downloadEvents.listOfJobsEvents.onEach {
            if (!getQueueModel().queueItems.contains(it.downloadItem.id)) {
                //skip this event
                return@onEach
            }
//            println("we (${getQueueModel().name}) found ${it.downloadItem.id} in ${getQueueModel().queueItems} command ${it}")
            when (it) {
                is DownloadManagerEvents.OnJobAdded -> {
                }

                is DownloadManagerEvents.OnJobCanceled -> onDownloadCanceled(
                    it.downloadItem.id,
                    it.e
                )

                is DownloadManagerEvents.OnJobCompleted -> onDownloadFinished(it.downloadItem.id)
                is DownloadManagerEvents.OnJobStarted -> {}
                is DownloadManagerEvents.OnJobStarting -> {
                    // MyIDM: resumed by the user, not a left over item any more
                    canceledItems.remove(it.downloadItem.id)
                    failedItems.remove(it.downloadItem.id)
                }
                is DownloadManagerEvents.OnJobChanged -> {}
                is DownloadManagerEvents.OnJobRemoved -> onDownloadRemoved(it.downloadItem.id)
            }
        }.launchIn(scope)
    }

    // MyIDM: one job looks at the clock. A single long delay is not enough: it does not count the time the PC sleeps.
    private var scheduleJob: Job? = null

    private fun effectiveSchedule(): ScheduleTimes? = scheduleTimes.takeIf { it.isEnabled } ?: globalSchedule.value?.takeIf { it.isEnabled }
    private fun startsEmpty() = scheduleTimes.isEnabled

    @Synchronized
    private fun setupAutoStartAndStop() {
        scheduleJob?.cancel()
        val times = effectiveSchedule() ?: return
        val schedule = QueueSchedule(times)
        scheduleJob = scope.launch {
            var last = clock.now()
            while (true) {
                val next = schedule.nextChange(last)
                val wait = next?.let { it - clock.now() } ?: MAX_SCHEDULE_WAIT
                delay(wait.coerceIn(100.milliseconds, MAX_SCHEDULE_WAIT))
                val now = clock.now()
                when (val change = schedule.changeBetween(last, now)) {
                    is QueueSchedule.Change.Start -> startBySchedule()
                    is QueueSchedule.Change.Stop -> {
                        // long ago (the PC has slept): stop, but don't shut down a PC that was just woken up
                        val onTime = now - change.at < 2.minutes
                        val wasActive = isQueueActive
                        stopAsync()
                        onEvent(QueueEvent.QueueEndTimeReached(id, wasActive && onTime))
                    }

                    null -> {}
                }
                last = now
            }
        }
    }

    private fun startBySchedule() {
        // the global schedule is for all queues, an empty one would start the next download that is added "for later"
        if (getQueueModel().queueItems.isEmpty() && !startsEmpty()) return
        onEvent(QueueEvent.OnQueueStartTimeReached(id, isQueueActive))
        if (!isQueueActive) start()
    }

    /** MyIDM: the app was not running at the start time. Not again when the user has stopped the queue in this time window. */
    fun startIfScheduleWasMissed() {
        val windowStart = effectiveSchedule()?.let { QueueSchedule(it).windowStart(clock.now()) } ?: return
        val stoppedAt = getQueueModel().stoppedByUserAt
        if (stoppedAt != null && stoppedAt >= windowStart.toEpochMilliseconds()) return
        startBySchedule()
    }

    /** MyIDM: [stop] by a button, see [startIfScheduleWasMissed] */
    fun stopByUser() {
        stoppedByUserAt(clock.now().toEpochMilliseconds())
        stop()
    }

    private fun stoppedByUserAt(time: Long?) = _queueModel.update { it.copy(stoppedByUserAt = time) }

    private fun onDownloadRemoved(id: Long) {
        removeFromQueue(id)
    }

    fun stop() {
        scope.launch {
//            println("stopping")
            stopAsync()
        }
    }

    @Volatile
    var stopping = false
    suspend fun stopAsync() {
        if (stopping) return
        setActive(false)
        stopping = true
        //active item is a synchronized list so we should iterate over it FAST!
        val stopJobs = activeItems.map {
            scope.async {
                downloadEvents.stopJob(it, StoppedBy(me))
            }
        }
        kotlin.runCatching {
            stopJobs.awaitAll()
        }.onFailure {
            // should not happen!
//            it.printStackTrace()
        }
        stopping = false
    }


    fun setScheduledTimes(
        updater: ScheduleTimes.() -> ScheduleTimes
    ) {
        _queueModel.update {
            it.copy(scheduledTimes = updater(it.scheduledTimes))
        }
        setupAutoStartAndStop()
    }

    fun setName(newValue: String) {
        _queueModel.update {
            it.copy(name = newValue)
        }
    }

    fun setMaxConcurrent(value: Int) {
        _queueModel.update {
            it.copy(maxConcurrent = value)
        }
        shake()
    }

    fun setStopQueueOnEmpty(enabled: Boolean) {
        _queueModel.update {
            it.copy(
                stopQueueOnEmpty = enabled
            )
        }
        shake()
    }

    fun move(listOfIds: List<Long>, diff: Int) {
        if (diff == 0) return
        _queueModel.update { q ->
            val movingIndexes = listOfIds.mapNotNull {
                q.queueItems.indexOf(it).takeIf { index -> index != -1 }
            }
                //from big to small
                .sortedDescending()
                .let {
                    if (diff < 0) it.reversed()
                    else it
                }
            if (movingIndexes.isEmpty()) {
                return@update q
            }
            val m = q.queueItems.toMutableList()
            val queueIndices = q.queueItems.indices
            val dontMovedPositions = mutableSetOf<Int>()
//            println("moving indexes $movingIndexes")
            for (index in movingIndexes) {
                val newPosition = index + diff
                //don't move out of list index
                if (newPosition !in queueIndices) {
//                    println("we don't move index $index to $newPosition")
                    dontMovedPositions.add(index)
                    continue
                }
                //we don't want to swap to an item that already wants swap
                if (newPosition in dontMovedPositions) {
//                    println("we don't move index $index to $newPosition cause of $dontMovedPositions")
                    dontMovedPositions.add(index)
                    continue
                }
                m.swap(index, newPosition)
            }
            q.copy(
                queueItems = m.toList()
            )
        }
    }

    fun moveUp(listOfIds: List<Long>) {
        move(listOfIds, -1)
    }

    fun moveDown(listOfIds: List<Long>) {
        move(listOfIds, 1)
    }

    fun swapOrders(order: Int, toOrder: (List<Long>) -> Int) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems.swapped(order, toOrder(it.queueItems))
            )
        }
    }

    fun swapQueueItem(item: Long, toPosition: (List<Long>) -> Int) {
        _queueModel.update {
            val q = it.queueItems
            val currentIndex = q.indexOf(item).takeIf { it >= 0 }
            if (currentIndex == null) {
                it
            } else {
                val swapToThisPosition = toPosition(q)
                val modifiedItems = q
                    .swapped(currentIndex, swapToThisPosition)
                it.copy(
                    queueItems = modifiedItems
                )
            }

        }
//        println("going to swipe $currentIndex , ${queue.size}")
    }


    private fun trim() {
        val count = activeItems.size - maxConcurrent
        repeat(count) {
            if (!removeAnActiveQueueItem()) {
                return
            }
        }
    }

    private val me by lazy { Queue(id) }
    private fun removeAnActiveQueueItem(): Boolean {
        val id = activeItems.lastOrNull() ?: return false
        trimmedItems.add(id)
        val result = activeItems.remove(id)
        scope.launch { downloadEvents.stopJob(id, StoppedBy(me)) }
        return result
    }

    private fun extend() {
        repeat(maxConcurrent - activeItems.size) {
            val queueItemStarted = downloadAQueueItemIfPossible()
            if (!queueItemStarted) {
                return
            }
        }
    }

    /**
     * @return is any item from queue started ?
     */
    private fun downloadAQueueItemIfPossible(): Boolean {
        return getDownloadableItemFromQueue()?.let {
            activeItems.add(it)
            scope.launch {
                downloadEvents.startJob(it, ResumedBy(me))
            }
            true
        } ?: false
    }

    private fun getDownloadableItemFromQueue(): Long? {
//        println(queue)
        return getQueueModel().queueItems.firstOrNull {
            when {
                it in activeItems -> {
//                    println("it is not in active items")
                    false
                }

                it in canceledItems -> {
//                    println("it is in canceled items")
                    false
                }

                !downloadEvents.canActivateJob(it) -> {
//                    println("it is not cultivatable")
                    false
                }

                else -> true
            }
        }.also {
//            println("found downloadable queue item $it")
        }
    }


    private suspend fun persist() {
        val queue = getQueueModel()
        persistedData.setModel(queue)
    }

    //    suspend fun swapQueueItemToEnd(item: Long){
//        val currentIndex = queue.indexOf(item).takeIf { it > 0 } ?: return
//        queue.removeAt(currentIndex)
//        queue.add(item)
//        saveQueue()
//    }

    fun getOrder(item: Long): Int {
        return getQueueModel().queueItems.indexOf(item)
    }

    fun getQueueItemFromOrder(order: Int): Long {
        return getQueueModel().queueItems.toList()[order]
    }

    suspend fun addToQueue(item: Long) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems
                    .plus(item)
                    .distinct()
            )
        }
        shake()
    }

    fun clearQueue() {
        _queueModel.update {
            it.copy(queueItems = emptyList())
        }
        activeItems.clear()
        canceledItems.clear()
        trimmedItems.clear()
        failedItems.clear()
    }

    fun removeFromQueue(ids: List<Long>) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems.filter {
                    it !in ids
                }.distinct()
            )
        }
        for (id in ids) {
            activeItems.remove(id)
            canceledItems.remove(id)
            trimmedItems.remove(id)
            failedItems.remove(id)
        }
    }

    fun removeFromQueue(id: Long) {
        removeFromQueue(listOf(id))
    }

    fun dispose() {
        scheduleJob?.cancel()
        listenerJob?.cancel()
        scope.cancel()
        listenerJob = null
    }

    private companion object {
        val MAX_SCHEDULE_WAIT = 20.seconds
    }
}
