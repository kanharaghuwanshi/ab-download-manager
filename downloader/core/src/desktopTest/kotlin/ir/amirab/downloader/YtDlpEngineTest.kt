package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTemporaryException
import ir.amirab.downloader.exception.TooManyErrorException
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.FakeYtDlp
import ir.amirab.downloader.testutil.YtDlpCrashWorker
import ir.amirab.downloader.ytdlp.ExternalYtDlp
import ir.amirab.downloader.ytdlp.ToolFinder
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The yt-dlp download type with [FakeYtDlp] in place of yt-dlp.exe: real processes, real files, no internet. */
class YtDlpEngineTest {
    private lateinit var root: File
    private val fixtures = mutableListOf<EngineFixture>()

    @BeforeTest
    fun setUp() {
        assumeTrue("FFmpeg not on PATH", ToolFinder.onPath("ffmpeg") != null)
        root = Files.createTempDirectory("abdm-ytdlp-test").toFile().canonicalFile
    }

    @AfterTest
    fun tearDown() {
        if (!::root.isInitialized) return
        fixtures.forEach { it.close() }
        workerPid()?.let { ProcessHandle.of(it).ifPresent { p -> p.destroyForcibly() } }
        root.deleteRecursively()
    }

    private suspend fun fixture() = EngineFixture(root, ytDlp = tool(root)).also { fixtures += it }.boot()
    private fun state(name: String) = File(root, "data/fake-state/$name")
    private fun attempts() = state("attempts").takeIf { it.exists() }?.readText()?.toInt() ?: 0
    private fun workerPid() = state("worker.pid").takeIf { it.exists() }?.readText()?.toLongOrNull()
    private fun workerAlive() = workerPid()?.let { ProcessHandle.of(it).map { p -> p.isAlive }.orElse(false) } ?: false
    private fun link(mode: String) = "https://example.com/$mode"
    private fun partial(id: Long, height: Int = 1080) = File(root, "data/$id/media.v$height.part")

    private suspend fun waitFor(what: String, condition: suspend () -> Boolean) {
        runCatching { withTimeout(30.seconds) { while (!condition()) delay(20.milliseconds) } }
            .onFailure { fail("not reached: $what") }
    }

    private suspend fun assertFinished(f: EngineFixture, id: Long, event: DownloadManagerEvents, expected: ByteArray = FakeYtDlp.expected()) {
        if (event is DownloadManagerEvents.OnJobCanceled) fail("cancelled: ${event.e}", event.e)
        val item = f.item(id)
        assertEquals(DownloadStatus.Completed, item.status)
        assertContentEquals(expected, f.outputFile(id).readBytes())
        assertEquals(expected.size.toLong(), item.contentLength)
        assertFalse(state("two-writers").exists(), "two yt-dlp were writing at the same time")
        assertFalse(File(root, "data/$id").exists(), "temp folder must be gone")
        waitFor("no process left") { !workerAlive() }
    }

    private suspend fun assertFails(mode: String): Throwable {
        val f = fixture()
        val id = f.addYtDlp(link(mode), "v.mp4")
        val event = f.startAndAwait(id)
        assertIs<DownloadManagerEvents.OnJobCanceled>(event)
        assertEquals(DownloadStatus.Error, f.item(id).status)
        assertFalse(f.outputFile(id).exists())
        return event.e
    }

    @Test
    fun downloadsAndCleansUp() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("ok"), "v.mp4")
        assertFinished(f, id, f.startAndAwait(id))
        assertEquals(1, attempts())
    }

    @Test
    fun oneFileWithoutTrackList() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("single"), "v.mp4")
        assertFinished(f, id, f.startAndAwait(id), FakeYtDlp.track(FakeYtDlp.VIDEO_SIZE, 1080))
    }

    @Test
    fun linkAndFormatCanNotBecomeOptions() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("ok"), "v.mp4", format = "video:720 --exec calc")
        f.startAndAwait(id)
        val args = state("args").readLines()
        assertEquals(listOf("--", link("ok")), args.takeLast(2))
        assertEquals("bv*+ba/b", args[args.indexOf("-f") + 1], "an unknown format is not passed on")
        assertTrue("--ignore-config" in args && "--abort-on-unavailable-fragments" in args)
        assertIs<YtDlpException.Failed>(runCatching { tool(root).info("--exec=calc") }.exceptionOrNull())
        assertIs<YtDlpException.Failed>(runCatching { tool(root).info("file:///C:/secret") }.exceptionOrNull())
    }

    @Test
    fun pauseEndsEveryProcessAndResumeContinues() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("slow"), "v.mp4")
        f.manager.resume(id)
        waitFor("some progress") { partial(id).length() > 500_000 }
        assertEquals(DownloadJobStatus.Downloading, f.manager.getJobStatusOf(id))
        f.manager.pause(id)
        assertFalse(workerAlive(), "the child of the starter must be gone when pause returns")
        val size = partial(id).length()
        delay(500.milliseconds)
        assertEquals(size, partial(id).length())
        assertEquals(DownloadStatus.Paused, f.item(id).status)
        assertTrue(f.savedProgress(id) in 1..size, "saved progress ${f.savedProgress(id)} of $size")
        assertEquals((FakeYtDlp.VIDEO_SIZE + FakeYtDlp.AUDIO_SIZE).toLong(), f.item(id).contentLength)
        assertFinished(f, id, f.startAndAwait(id))
        assertEquals(2, attempts())
    }

    @Test
    fun hardKilledAppLeavesNoSecondWriter() = runBlocking<Unit> {
        val log = File(root, "worker.log")
        val engine = YtDlpCrashWorker.start(root, link("slowest"), log)
        try {
            waitFor("progress in the other process") {
                root.resolve("data").listFiles().orEmpty().any { partial(it.name.toLongOrNull() ?: -1).length() > 500_000 }
            }
        } finally {
            engine.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        }
        assertTrue(workerAlive(), "this test needs a yt-dlp that survives the app")
        val orphan = workerPid()
        val f = fixture()
        val id = f.manager.getDownloadList().single().id
        val event = f.startAndAwait(id)
        assertFalse(ProcessHandle.of(orphan!!).map { it.isAlive }.orElse(false), "the old yt-dlp must be ended")
        assertFinished(f, id, event)
    }

    @Test
    fun closingTheAppEndsYtDlp() = runBlocking<Unit> {
        val engine = YtDlpCrashWorker.start(root, link("slowest"), File(root, "worker.log"), exitAtBytes = 500_000)
        assertTrue(engine.waitFor(30, TimeUnit.SECONDS))
        // now, not some time later when it has finished by itself
        assertFalse(workerAlive())
        val size = root.resolve("data").listFiles().orEmpty().maxOf { partial(it.name.toLongOrNull() ?: -1).length() }
        assertTrue(size in 500_000 until FakeYtDlp.VIDEO_SIZE, "stopped at $size")
    }

    @Test
    fun anotherProgramWithTheSamePidIsNotEnded() {
        val other = ProcessBuilder(FakeYtDlp.command().first(), "-cp", System.getProperty("java.class.path"), "ir.amirab.downloader.testutil.Sleeper").start()
        try {
            val folder = File(root, "data/5").apply { mkdirs() }
            File(folder, "yt-dlp.pid").writeText("${other.pid()} 12345")
            tool(root).endLeftOver(folder)
            assertTrue(other.isAlive)
            assertFalse(File(folder, "yt-dlp.pid").exists())
        } finally {
            other.destroyForcibly()
        }
    }

    @Test
    fun waitsForTheNetwork() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("offline"), "v.mp4")
        assertFinished(f, id, f.startAndAwait(id))
        assertEquals(3, attempts())
    }

    @Test
    fun refusedMediaLinkIsTriedAgainAndThenReported() = runBlocking<Unit> {
        val e = assertFails("forbidden")
        assertIs<TooManyErrorException>(e)
        assertIs<YtDlpTemporaryException>(e.cause)
        assertEquals(4, attempts(), "one try and three retries")
    }

    @Test
    fun hopelessErrorsStopAtOnce() = runBlocking<Unit> {
        assertIs<YtDlpException.Drm>(assertFails("drm"))
        assertEquals(1, attempts())
    }

    @Test
    fun unsupportedPage() = runBlocking<Unit> {
        val e = assertFails("unsupported")
        assertIs<YtDlpException.Failed>(e)
        assertEquals("Unsupported URL: https://example.com", e.message)
        assertEquals(1, attempts())
    }

    @Test
    fun liveStream() = runBlocking<Unit> { assertIs<YtDlpException.Live>(assertFails("live")) }

    @Test
    fun playlist() = runBlocking<Unit> { assertIs<YtDlpException.Playlist>(assertFails("playlist")) }

    @Test
    fun noFileIsAnError() = runBlocking<Unit> { assertIs<YtDlpException.Failed>(assertFails("nofile")) }

    @Test
    fun fileOutsideTheFolderIsRefused() = runBlocking<Unit> { assertIs<YtDlpException.Failed>(assertFails("outside")) }

    @Test
    fun otherQualityDoesNotContinueTheOldFile() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("slow"), "v.mp4")
        f.manager.resume(id)
        waitFor("some progress") { partial(id).length() > 500_000 }
        f.manager.pause(id)
        f.manager.updateDownloadItem(id, null) { (it as YtDlpDownloadItem).selectedFormat = "video:720" }
        assertFalse(partial(id).exists())
        assertFinished(f, id, f.startAndAwait(id), FakeYtDlp.expected(720))
    }

    private suspend fun pausedInTheMiddle(f: EngineFixture): Pair<Long, File> {
        val id = f.addYtDlp(link("slow"), "v.mp4")
        f.manager.resume(id)
        waitFor("some progress") { partial(id).length() > 500_000 }
        f.manager.pause(id)
        return id to partial(id)
    }

    @Test
    fun killedWhenATrackWasJustComplete() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = pausedInTheMiddle(f)
        // killed after the last byte, before the file got its final name (seen with YouTube: HTTP 416 for ever)
        part.writeBytes(FakeYtDlp.track(FakeYtDlp.VIDEO_SIZE, 1080))
        assertFinished(f, id, f.startAndAwait(id))
    }

    @Test
    fun damagedEndOfAPartialFileIsLoadedAgain() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = pausedInTheMiddle(f)
        // after a power cut the end of a file may be zeros
        java.io.RandomAccessFile(part, "rw").use {
            it.seek(it.length() - 30_000)
            it.write(ByteArray(30_000))
        }
        assertFinished(f, id, f.startAndAwait(id))
    }

    @Test
    fun tooLongPartialFileStartsAgain() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = pausedInTheMiddle(f)
        part.writeBytes(ByteArray(FakeYtDlp.VIDEO_SIZE + 500_000))
        assertFinished(f, id, f.startAndAwait(id))
    }

    private suspend fun fragmentsInTheMiddle(f: EngineFixture): Pair<Long, File> {
        val id = f.addYtDlp(link("fragments"), "v.mp4")
        f.manager.resume(id)
        val part = File(root, "data/$id/media.frag.mp4.part")
        waitFor("some fragments") { part.length() > 1_000_000 }
        f.manager.pause(id)
        return id to part
    }

    @Test
    fun killedBetweenAFragmentAndItsState() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = fragmentsInTheMiddle(f)
        // the fragment is in the file, the state does not know it: it would be there twice
        val state = File(part.path.removeSuffix(".part") + ".ytdl")
        state.writeText("${part.length() / 50_000 - 1}")
        assertFinished(f, id, f.startAndAwait(id), FakeYtDlp.track(FakeYtDlp.VIDEO_SIZE, 1080))
    }

    @Test
    fun killedWhileAFragmentIsAppendedOrLoaded() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = fragmentsInTheMiddle(f)
        part.appendBytes(ByteArray(12_345))
        val next = part.parentFile.listFiles()!!.mapNotNull { Regex("-Frag(\\d+)$").find(it.name)?.groupValues?.get(1)?.toInt() }.max() + 1
        File("${part.path}-Frag$next.part").writeBytes(ByteArray(100))
        assertFinished(f, id, f.startAndAwait(id), FakeYtDlp.track(FakeYtDlp.VIDEO_SIZE, 1080))
    }

    @Test
    fun loadedFragmentsAreNotLoadedAgain() = runBlocking<Unit> {
        val f = fixture()
        val (id, part) = fragmentsInTheMiddle(f)
        val first = File("${part.path}-Frag1")
        val time = first.lastModified()
        f.manager.resume(id)
        waitFor("more fragments") { part.length() > 1_500_000 }
        assertEquals(time, first.lastModified())
        f.manager.pause(id)
    }

    @Test
    fun newSpeedLimitIsUsedWithoutAPause() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("slowest"), "v.mp4")
        f.run {
            val terminal = terminalAsync(id)
            manager.resume(id)
            waitFor("some progress") { partial(id).length() > 100_000 }
            assertFalse("--limit-rate" in state("args").readLines())
            manager.updateDownloadItem(id, null) { it.speedLimit = 123_000 }
            // the first terminal event is the completion: the queue has seen no pause
            assertFinished(this, id, terminal.await())
        }
        assertEquals(2, attempts())
        val args = state("args").readLines()
        assertEquals("123000", args[args.indexOf("--limit-rate") + 1])
    }

    @Test
    fun pauseWhileWaitingForARetry() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("offline"), "v.mp4")
        f.manager.resume(id)
        waitFor("retrying") { f.manager.getJobStatusOf(id) is DownloadJobStatus.Retrying }
        f.manager.pause(id)
        val attempts = attempts()
        delay(3.seconds)
        assertEquals(attempts, attempts())
        assertEquals(DownloadStatus.Paused, f.item(id).status)
    }

    @Test
    fun removingDeletesThePartialFiles() = runBlocking<Unit> {
        val f = fixture()
        val id = f.addYtDlp(link("slowest"), "v.mp4")
        f.manager.resume(id)
        waitFor("some progress") { partial(id).length() > 300_000 }
        f.manager.deleteDownload(id, { true })
        waitFor("no process") { !workerAlive() }
        assertFalse(File(root, "data/$id").exists())
        assertNull(f.manager.dlListDb.getById(id))
    }

    @Test
    fun parsedInfo() = runBlocking<Unit> {
        val info = tool(root).info(link("ok"))
        assertEquals("Nice: video?", info.title)
        assertEquals(listOf(1080), info.qualities.map { it.height })
        assertIs<YtDlpException.Live>(runCatching { tool(root).info(link("live")) }.exceptionOrNull())
        assertIs<YtDlpException.Playlist>(runCatching { tool(root).info(link("playlist")) }.exceptionOrNull())
    }

    companion object {
        fun tool(root: File) = ExternalYtDlp(File(root, "tools").absoluteFile, { FakeYtDlp.command() })
    }
}
