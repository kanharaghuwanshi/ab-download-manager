package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.priority.DownloadPriorityManager
import ir.amirab.downloader.priority.DownloadShare
import ir.amirab.downloader.priority.PriorityBalancer
import ir.amirab.downloader.queue.ManualDownloadQueue
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.TestHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DownloadPriorityTest {
    private val root: File = Files.createTempDirectory("abdm-priority").toFile()
    private val server = TestHttpServer().start()
    private val engine = EngineFixture(root)
    private val scope = CoroutineScope(SupervisorJob())
    private val stored = MutableStateFlow(emptyList<Long>())
    private val queue = ManualDownloadQueue(engine.manager, scope)
    private val priority = DownloadPriorityManager(engine.manager, queue, scope, stored, tick = 200.milliseconds)

    @AfterTest
    fun tearDown() {
        runBlocking { runCatching { engine.manager.stopAll() } }
        scope.cancel()
        server.close()
        root.deleteRecursively()
    }

    private fun run(block: suspend () -> Unit) = runBlocking {
        engine.boot()
        queue.boot()
        priority.boot()
        delay(200.milliseconds)
        block()
    }

    private class Item(val id: Long, val name: String, val spec: TestHttpServer.FileSpec)

    /** slow on purpose: [perConnection] bytes per second */
    private suspend fun add(name: String, size: Int = 12 * MB, perConnection: Long = 60_000, connections: Int? = null): Item {
        val (url, spec) = server.addRandomFile(name, size)
        spec.bytesPerSecondPerConnection = perConnection
        return Item(engine.add(url, name, connections = connections), name, spec)
    }

    private suspend fun until(what: String, condition: () -> Boolean) {
        val ok = withTimeoutOrNull(20.seconds) { while (!condition()) delay(50.milliseconds) }
        assertTrue(ok != null, "timeout: $what")
    }

    private fun isActive(item: Item) = engine.manager.isJobActive(item.id)
    private fun connections(item: Item) = item.spec.activeConnections.get()

    @Test
    fun laterDownloadOvertakesTheOthers() = run {
        val a = add("a.bin")
        val b = add("b.bin")
        queue.resume(a.id)
        queue.resume(b.id)
        until("both with 8 connections") { connections(a) == 8 && connections(b) == 8 }

        val c = add("c.bin")
        priority.downloadFirst(listOf(c.id))
        until("c boosted, others slow") { connections(c) == 16 && connections(a) == 2 && connections(b) == 2 }
        assertEquals(c.id, priority.boosted.value)
        assertTrue(isActive(a) && isActive(b), "nothing is paused for it")

        // back to normal when it leaves the list
        priority.remove(listOf(c.id))
        until("all normal again") { connections(c) == 8 && connections(a) == 8 && connections(b) == 8 }
        assertNull(priority.boosted.value)
    }

    @Test
    fun startsBeyondTheConcurrentLimit() = run {
        queue.setMaxConcurrent(1)
        val a = add("a.bin")
        val waiting = add("waiting.bin")
        val c = add("c.bin")
        queue.resume(a.id)
        queue.resume(waiting.id)
        until("a runs") { connections(a) == 8 }
        queue.resume(c.id)
        priority.downloadFirst(listOf(c.id))
        until("c runs") { connections(c) == 16 }
        delay(1.seconds)
        assertTrue(isActive(a))
        assertTrue(!isActive(waiting))
    }

    @Test
    fun insertsAtThePlaceWhereItWasDropped() = run {
        val (a, b, c, d) = List(4) { add("insert-$it.bin") }
        priority.addToEnd(listOf(a.id, b.id))
        until("two in the list") { stored.value == listOf(a.id, b.id) }
        priority.insertBefore(c.id, before = b.id)
        until("between them") { stored.value == listOf(a.id, c.id, b.id) }
        priority.insertBefore(d.id, before = null)
        until("at the end") { stored.value == listOf(a.id, c.id, b.id, d.id) }
        priority.insertBefore(d.id, before = a.id)
        until("moved to the front") { stored.value == listOf(d.id, a.id, c.id, b.id) }
        delay(300.milliseconds)
        assertTrue(listOf(a, b, c, d).none(::isActive), "sorting paused downloads starts nothing")
        // in front of the one that downloads: it takes over
        queue.resume(b.id)
        until("b has priority") { priority.boosted.value == b.id }
        priority.insertBefore(c.id, before = d.id)
        until("c took over") { priority.boosted.value == c.id && isActive(b) }
    }

    @Test
    fun theNextOneStartsWhenTheFirstIsFinished() = run {
        val items = List(10) { add("list-$it.bin", size = 300_000, perConnection = 400_000) }
        val order = items.reversed()
        priority.downloadFirst(order.map { it.id })
        until("stored") { stored.value.size == 10 }
        assertEquals(order.map { it.id }, stored.value)
        val finished = mutableListOf<String>()
        withTimeoutOrNull(60.seconds) {
            while (finished.size < 10) {
                for (item in items) {
                    if (item.name !in finished && File(engine.downloadsFolder, item.name).length() == 300_000L &&
                        !isActive(item) && item.id !in stored.value
                    ) finished += item.name
                }
                delay(20.milliseconds)
            }
        }
        assertEquals(order.map { it.name }, finished)
        assertTrue(stored.value.isEmpty())
        for (item in items) assertContentEquals(item.spec.content, File(engine.downloadsFolder, item.name).readBytes())
    }

    @Test
    fun filesStayCorrectWhenPrioritiesChangeAllTheTime() = run {
        val items = List(3) { add("switch-$it.bin", size = 3 * MB, perConnection = 100_000) }
        items.forEach { queue.resume(it.id) }
        until("running") { items.all { connections(it) > 0 } }
        repeat(12) {
            priority.downloadFirst(listOf(items[it % 3].id))
            delay(350.milliseconds)
        }
        items.forEach { it.spec.bytesPerSecondPerConnection = 0 }
        until("finished") { items.none(::isActive) && stored.value.isEmpty() }
        for (item in items) assertContentEquals(item.spec.content, File(engine.downloadsFolder, item.name).readBytes())
    }

    @Test
    fun pausingTheFirstDoesNotStartAnything() = run {
        val a = add("a.bin")
        val b = add("b.bin")
        val c = add("c.bin")
        queue.resume(c.id)
        priority.downloadFirst(listOf(a.id, b.id))
        until("a boosted") { connections(a) == 16 && connections(c) == 2 }
        queue.pause(a.id)
        until("c normal again") { connections(c) == 8 }
        delay(1.seconds)
        assertTrue(!isActive(a) && !isActive(b))
        assertEquals(listOf(a.id, b.id), stored.value)
    }

    @Test
    fun aDeadServerDoesNotSlowDownTheOthers() = run {
        val dead = add("dead.bin")
        val other = add("other.bin")
        queue.resume(other.id)
        priority.downloadFirst(listOf(dead.id))
        until("boosted") { connections(dead) == 16 && connections(other) == 2 }
        dead.spec.resetConnectionsUntil = System.currentTimeMillis() + 60_000
        dead.spec.dropNextRequests.set(0)
        engine.manager.pause(dead.id)
        priority.downloadFirst(listOf(dead.id))
        until("retrying") { engine.manager.getJobStatusOf(dead.id) is DownloadJobStatus.Retrying }
        until("the other one is fast") { connections(other) == 8 }
    }

    @Test
    fun theUsersConnectionCountIsRespected() {
        assertEquals(4, DownloadShare.Boosted.connections(default = 8, chosenByUser = 4))
        assertEquals(16, DownloadShare.Boosted.connections(default = 4, chosenByUser = null))
        assertEquals(32, DownloadShare.Boosted.connections(default = 24, chosenByUser = null))
        assertEquals(64, DownloadShare.Boosted.connections(default = 64, chosenByUser = null))
        assertEquals(1, DownloadShare.Background(2).connections(default = 8, chosenByUser = 1))
        assertEquals(2, DownloadShare.Background(2).connections(default = 8, chosenByUser = null))
    }

    @Test
    fun nothingChangesWithoutAList() = run {
        val a = add("a.bin")
        queue.resume(a.id)
        until("8 connections") { connections(a) == 8 }
        assertIs<DownloadShare.Normal>(engine.manager.downloadJobs.single().share)
    }

    @Test
    fun balancerGivesTheOthersWhatIsLeft() {
        // the server of the first one gives 2 MB/s whatever the others do
        val limitedByServer = PriorityBalancer()
        repeat(200) { limitedByServer.onSecond(2_000_000, maxConnections = 8) }
        assertEquals(8, limitedByServer.connections)

        // the line is the limit: 10 MB/s shared by connections, 16 for the first one and two others
        val limitedByLine = PriorityBalancer()
        val shares = mutableListOf<Double>()
        repeat(600) {
            val share = 16.0 / (16 + 2 * limitedByLine.connections)
            shares += share
            limitedByLine.onSecond((10_000_000 * share).toLong(), maxConnections = 8)
        }
        assertTrue(shares.average() > 0.75, "average share ${shares.average()}")
        assertTrue(shares.min() > 0.7, "lowest share ${shares.min()}")

        // the line gets slower for good: the others still get what the first one can't use later
        repeat(200) { limitedByServer.onSecond(500_000, maxConnections = 8) }
        assertEquals(8, limitedByServer.connections)
    }

    private companion object {
        const val MB = 1024 * 1024
    }
}
