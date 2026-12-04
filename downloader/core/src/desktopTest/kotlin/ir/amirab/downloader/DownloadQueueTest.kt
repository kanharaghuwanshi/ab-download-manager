@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader

import ir.amirab.downloader.db.DownloadQueuePersistedDataAccess
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.downloaditem.DownloadItemContext
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.queue.DownloadQueue
import ir.amirab.downloader.queue.QueueEvent
import ir.amirab.downloader.queue.ScheduleTimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** what a queue says about its end; a power action (shutdown) depends on it */
class DownloadQueueTest {
    private val control = FakeControl()
    private val globalSchedule = MutableStateFlow<ScheduleTimes?>(null)

    @Volatile
    private var now: Instant = at(9)
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime(2026, 12, 4, hour, minute).toInstant(TimeZone.currentSystemDefault())
    private val tenToTwelve = ScheduleTimes.default()
        .copy(startTime = LocalTime(10, 0), endTime = LocalTime(12, 0), enabledStartTime = true, enabledEndTime = true)
    private val events = CopyOnWriteArrayList<QueueEvent>()
    private val queue = newQueue()
    private fun newQueue() = DownloadQueue(
        persistedModel = QueueModel(id = 0, name = "q", maxConcurrent = 2, queueItems = listOf(1, 2)),
        persistedData = object : DownloadQueuePersistedDataAccess {
            override suspend fun setModel(queue: QueueModel) {}
            override suspend fun getModel() = error("not used")
        },
        downloadEvents = control,
        onQueueEvent = { events += it },
        globalSchedule = globalSchedule,
        clock = object : Clock {
            override fun now() = now
        },
    )
    private val completions get() = events.filterIsInstance<QueueEvent.OnQueueBecomesEmpty>().filter { it.isComplete }

    @AfterTest
    fun tearDown() = queue.dispose()

    private fun run(block: suspend () -> Unit) = runBlocking {
        queue.boot()
        delay(100.milliseconds) // the listener
        queue.start()
        settle()
        block()
    }

    private suspend fun settle() = delay(900.milliseconds) // longer than the debounce of the queue

    @Test
    fun allFinished() = run {
        control.finish(1)
        settle()
        assertEquals(0, completions.size)
        control.finish(2)
        settle()
        assertEquals(1, completions.size)
    }

    @Test
    fun pausedByTheUserIsNotComplete() = run {
        control.finish(1)
        settle()
        control.cancel(2, CancellationException())
        settle()
        assertEquals(0, completions.size)
    }

    @Test
    fun failedIsNotComplete() = run {
        control.cancel(1, IOException("x"))
        settle()
        control.finish(2)
        settle()
        assertEquals(0, completions.size)
        assertFalse(control.active.isNotEmpty())
    }

    @Test
    fun itemThatIsDownloadedOutsideOfTheQueueIsWaitedFor() = run {
        control.cancel(2, CancellationException())
        settle()
        control.startOutside(2)
        settle()
        control.finish(1)
        settle()
        assertEquals(0, completions.size)
        control.finish(2)
        settle()
        assertEquals(1, completions.size)
    }

    @Test
    fun quickEventsAreNotLost() = run {
        control.finish(1)
        control.finish(2)
        queue.setStopQueueOnEmpty(true)
        queue.setMaxConcurrent(3)
        settle()
        assertEquals(1, completions.size)
        assertFalse(queue.isQueueActive)
    }

    @Test
    fun globalScheduleStartsAndStops() = runBlocking {
        queue.boot()
        now = at(10) - 300.milliseconds
        globalSchedule.value = tenToTwelve
        settle()
        assertFalse(queue.isQueueActive, "the clock stands still")
        now = at(10, 1)
        settle()
        assertTrue(queue.isQueueActive)
        globalSchedule.value = null
        settle()
        now = at(12) - 300.milliseconds
        globalSchedule.value = tenToTwelve
        settle()
        now = at(12) + 1.seconds
        settle()
        assertFalse(queue.isQueueActive)
        assertEquals(listOf(true), events.filterIsInstance<QueueEvent.QueueEndTimeReached>().map { it.wasActive })
    }

    @Test
    fun theOwnScheduleWins() = runBlocking {
        queue.boot()
        queue.setScheduledTimes { tenToTwelve.copy(startTime = LocalTime(20, 0), endTime = LocalTime(21, 0)) }
        globalSchedule.value = tenToTwelve
        now = at(11)
        queue.startIfScheduleWasMissed()
        assertFalse(queue.isQueueActive)
        now = at(20, 30)
        queue.startIfScheduleWasMissed()
        assertTrue(queue.isQueueActive)
    }

    @Test
    fun missedStartIsMadeUpForUnlessTheUserHasStoppedIt() = runBlocking {
        globalSchedule.value = tenToTwelve
        now = at(9, 30)
        queue.boot()
        queue.startIfScheduleWasMissed()
        assertFalse(queue.isQueueActive)
        queue.dispose()
        val queue = newQueue()
        now = at(11)
        queue.boot()
        queue.startIfScheduleWasMissed()
        assertTrue(queue.isQueueActive)
        queue.stopByUser()
        settle()
        queue.startIfScheduleWasMissed()
        assertFalse(queue.isQueueActive)
        now = at(11) + 24.hours
        queue.startIfScheduleWasMissed()
        assertTrue(queue.isQueueActive)
        queue.dispose()
    }

    @Test
    fun globalScheduleLeavesAnEmptyQueueAlone() = runBlocking {
        globalSchedule.value = tenToTwelve
        queue.boot()
        queue.clearQueue()
        now = at(11)
        queue.startIfScheduleWasMissed()
        assertFalse(queue.isQueueActive)
    }

    private class FakeControl : DownloadManagerMinimalControl {
        val active: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        private val done: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        override val listOfJobsEvents = MutableSharedFlow<DownloadManagerEvents>(extraBufferCapacity = 64)

        private fun item(id: Long): IDownloadItem = HttpDownloadItem(id = id, folder = "f", name = "n$id", link = "http://localhost/$id")

        override suspend fun startJob(id: Long, context: DownloadItemContext) {
            active += id
            listOfJobsEvents.emit(DownloadManagerEvents.OnJobStarting(item(id), EmptyContext))
        }

        suspend fun startOutside(id: Long) = startJob(id, EmptyContext)
        override suspend fun stopJob(id: Long, context: DownloadItemContext) = cancel(id, CancellationException())
        override fun isJobActive(id: Long) = id in active
        override fun canActivateJob(id: Long) = id !in active && id !in done

        suspend fun finish(id: Long) {
            assertTrue(active.remove(id), "$id is not active")
            done += id
            listOfJobsEvents.emit(DownloadManagerEvents.OnJobCompleted(item(id), EmptyContext))
        }

        suspend fun cancel(id: Long, e: Throwable) {
            active -= id
            listOfJobsEvents.emit(DownloadManagerEvents.OnJobCanceled(item(id), EmptyContext, e))
        }
    }
}
