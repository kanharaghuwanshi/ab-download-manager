package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.exception.FileChangedException
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.TestHttpServer
import ir.amirab.downloader.testutil.sha256
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/**
 * End-to-end tests of the HTTP engine against [TestHttpServer]. Every successful case checks the
 * SHA-256 of the output file against the served bytes.
 */
class HttpDownloadEngineTest {
    private lateinit var server: TestHttpServer
    private lateinit var root: File
    private val fixtures = mutableListOf<EngineFixture>()

    @BeforeTest
    fun setUp() {
        server = TestHttpServer().start()
        root = Files.createTempDirectory("abdm-engine-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        fixtures.forEach { it.close() }
        server.close()
        root.deleteRecursively()
    }

    private suspend fun fixture(configure: (DownloadSettings) -> Unit = {}): EngineFixture {
        val f = EngineFixture(root)
        configure(f.settings)
        fixtures += f
        return f.boot()
    }

    private suspend fun EngineFixture.assertCompletedWith(id: Long, event: DownloadManagerEvents, expected: ByteArray) {
        if (event is DownloadManagerEvents.OnJobCanceled) {
            fail("download was cancelled: ${event.e}", event.e)
        }
        assertIs<DownloadManagerEvents.OnJobCompleted>(event)
        assertEquals(DownloadStatus.Completed, item(id).status)
        val out = outputFile(id)
        assertEquals(expected.size.toLong(), out.length(), "output size")
        assertEquals(expected.sha256(), out.sha256(), "output hash")
    }

    private suspend fun EngineFixture.awaitProgress(id: Long, atLeast: Long) {
        withTimeout(30.seconds) {
            while (savedProgress(id) < atLeast) delay(100)
        }
    }

    @Test
    fun multiConnectionDownloadMatchesHash() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("big.bin", 8 * 1024 * 1024)
        val f = fixture()
        val id = f.add(url, "big.bin", connections = 8)
        f.assertCompletedWith(id, f.startAndAwait(id), spec.content)
        assertTrue(spec.maxActiveConnections.get() > 1, "should use several connections, max was ${spec.maxActiveConnections.get()}")
        assertTrue(f.savedParts(id)!!.list.size >= 8, "file should be split into at least 8 parts")
    }

    @Test
    fun serverWithoutRangeSupportUsesOneConnection() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("norange.bin", 3 * 1024 * 1024)
        spec.supportsRange = false
        val f = fixture()
        val id = f.add(url, "norange.bin", connections = 8)
        f.assertCompletedWith(id, f.startAndAwait(id), spec.content)
        assertEquals(1, f.savedParts(id)!!.list.size)
    }

    @Test
    fun unknownLengthDownloadCompletes() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("chunked.bin", 2 * 1024 * 1024)
        spec.supportsRange = false
        spec.sendContentLength = false
        val f = fixture()
        val id = f.add(url, "chunked.bin")
        f.assertCompletedWith(id, f.startAndAwait(id), spec.content)
    }

    @Test
    fun pauseAndResumeKeepsDataIntact() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("pause.bin", 8 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 256 * 1024
        val f = fixture()
        val id = f.add(url, "pause.bin", connections = 4)
        f.manager.resume(id)
        f.awaitProgress(id, 1024 * 1024)
        f.manager.pause(id)
        val pausedAt = f.savedProgress(id)
        assertEquals(DownloadStatus.Paused, f.item(id).status)
        assertTrue(pausedAt in 1..<spec.content.size, "partial progress expected, was $pausedAt")
        val sentBeforeResume = spec.bytesSent.get()

        spec.bytesPerSecondPerConnection = 0
        f.assertCompletedWith(id, f.startAndAwait(id), spec.content)
        val sentAfterResume = spec.bytesSent.get() - sentBeforeResume
        // resume must not re-download what was already saved (small slack for in-flight chunks + probe)
        assertTrue(
            sentAfterResume <= spec.content.size - pausedAt + 512 * 1024,
            "re-downloaded too much: sent $sentAfterResume after resume, remaining was ${spec.content.size - pausedAt}"
        )
    }

    @Test
    fun resumeFailsWhenETagChanged() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("etag.bin", 4 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 256 * 1024
        val f = fixture()
        val id = f.add(url, "etag.bin", connections = 2)
        f.manager.resume(id)
        f.awaitProgress(id, 256 * 1024)
        f.manager.pause(id)

        spec.etag = "\"v2\""
        val event = f.startAndAwait(id)
        assertIs<DownloadManagerEvents.OnJobCanceled>(event)
        assertIs<FileChangedException.ETagChangedException>(event.e)
    }

    @Test
    fun resumeFailsWhenSizeChanged() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("size.bin", 4 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 256 * 1024
        spec.etag = null
        val f = fixture()
        val id = f.add(url, "size.bin", connections = 2)
        f.manager.resume(id)
        f.awaitProgress(id, 256 * 1024)
        f.manager.pause(id)

        spec.content = spec.content.copyOf(spec.content.size + 1000)
        val event = f.startAndAwait(id)
        assertIs<DownloadManagerEvents.OnJobCanceled>(event)
        assertIs<FileChangedException.LengthChangedException>(event.e)
    }

    @Test
    fun droppedConnectionsAreRetried() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("drops.bin", 6 * 1024 * 1024)
        // first probe request is not body-heavy; the next 10 data connections get cut after 100 KB
        spec.dropAfterBytes = 100 * 1024
        spec.dropNextRequests.set(10)
        val f = fixture()
        val id = f.add(url, "drops.bin", connections = 4)
        f.assertCompletedWith(id, f.startAndAwait(id), spec.content)
    }

    @Test
    fun transientServerErrorsDuringDownloadAreRetried() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("503mid.bin", 6 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 1024 * 1024
        val f = fixture()
        val id = f.add(url, "503mid.bin", connections = 4)
        val terminal = with(f) { terminalAsync(id, 90.seconds) }
        f.manager.resume(id)
        f.awaitProgress(id, 512 * 1024)
        // cut every connection, and fail the reconnections a few times
        server.goOffline()
        spec.failNextRequests.set(6)
        spec.bytesPerSecondPerConnection = 0
        server.goOnline()
        f.assertCompletedWith(id, terminal.await(), spec.content)
    }

    @Test
    fun initialServerErrorIsRetried() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("503start.bin", 2 * 1024 * 1024)
        spec.failNextRequests.set(2)
        val f = fixture()
        val id = f.add(url, "503start.bin", connections = 4)
        f.assertCompletedWith(id, f.startAndAwait(id, 60.seconds), spec.content)
    }

    @Test
    fun offlineAtStartWaitsAndCompletes() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("offline-start.bin", 2 * 1024 * 1024)
        server.goOffline()
        val f = fixture()
        val id = f.add(url, "offline-start.bin", connections = 4)
        val terminal = with(f) { terminalAsync(id, 90.seconds) }
        f.manager.resume(id)
        delay(4_000)
        server.goOnline()
        f.assertCompletedWith(id, terminal.await(), spec.content)
    }

    @Test
    fun longNetworkOutageMidDownloadResumesAutomatically() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("outage.bin", 6 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 512 * 1024
        val f = fixture()
        val id = f.add(url, "outage.bin", connections = 4)
        val terminal = with(f) { terminalAsync(id, 150.seconds) }
        f.manager.resume(id)
        f.awaitProgress(id, 1024 * 1024)
        server.goOffline()
        delay(40_000) // longer than the old ~20 s give-up window
        spec.bytesPerSecondPerConnection = 0
        server.goOnline()
        f.assertCompletedWith(id, terminal.await(), spec.content)
    }

    @Test
    fun perDownloadSpeedLimitIsRespected() = runBlocking<Unit> {
        val size = 2 * 1024 * 1024
        val (url, spec) = server.addRandomFile("limited.bin", size)
        val f = fixture()
        val limit = 512 * 1024L
        val id = f.add(url, "limited.bin", connections = 4, speedLimit = limit)
        val began = System.nanoTime()
        val event = f.startAndAwait(id, 60.seconds)
        val seconds = (System.nanoTime() - began) / 1e9
        f.assertCompletedWith(id, event, spec.content)
        val expected = size.toDouble() / limit
        assertTrue(seconds >= expected * 0.8, "took ${"%.1f".format(seconds)}s, expected about ${"%.1f".format(expected)}s")
    }

    @Test
    fun raisingConnectionCountSplitsRunningParts() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("split.bin", 8 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 256 * 1024
        val f = fixture()
        val id = f.add(url, "split.bin", connections = 2)
        f.manager.resume(id)
        f.awaitProgress(id, 256 * 1024)
        assertTrue(spec.maxActiveConnections.get() <= 2)
        f.manager.updateDownloadItem(id, null) { it.preferredConnectionCount = 6 }
        delay(2_000)
        assertTrue(spec.maxActiveConnections.get() >= 5, "dynamic split should open more connections, max ${spec.maxActiveConnections.get()}")
        spec.bytesPerSecondPerConnection = 0
        f.assertCompletedWith(id, f.awaitTerminal(id), spec.content)
    }

    @Test
    fun deadLinkFailsImmediately() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("gone.bin", 1024)
        spec.failStatus = 404
        spec.failNextRequests.set(100)
        val f = fixture()
        val id = f.add(url, "gone.bin")
        val began = System.nanoTime()
        val event = f.startAndAwait(id, 30.seconds)
        assertIs<DownloadManagerEvents.OnJobCanceled>(event)
        assertTrue((System.nanoTime() - began) / 1e9 < 5, "a 404 should be reported at once")
        assertEquals(DownloadStatus.Error, f.item(id).status)
    }

    @Test
    fun serverResettingConnectionsForAWhileIsWaitedOut() = runBlocking<Unit> {
        val (url, spec) = server.addRandomFile("resets.bin", 6 * 1024 * 1024)
        spec.bytesPerSecondPerConnection = 512 * 1024
        val f = fixture()
        val id = f.add(url, "resets.bin", connections = 4)
        val terminal = with(f) { terminalAsync(id, 150.seconds) }
        f.manager.resume(id)
        f.awaitProgress(id, 1024 * 1024)
        // cut the running connections, then reset every new one for 35 s
        // (longer than 3 limited retries with backoff would last)
        spec.resetConnectionsUntil = System.currentTimeMillis() + 35_000
        server.goOffline()
        server.goOnline()
        spec.bytesPerSecondPerConnection = 0
        f.assertCompletedWith(id, terminal.await(), spec.content)
    }
}
