package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.hls.BadHLSResponseException
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSDrmProtectedException
import ir.amirab.downloader.media.FFmpegMediaMuxer
import ir.amirab.downloader.media.MuxerNotAvailableException
import ir.amirab.downloader.media.MediaMuxer
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.HLSTestStreams
import ir.amirab.downloader.testutil.TestHttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * HLS engine against streams generated with FFmpeg. Finished files must decode without errors, and their decoded
 * video frames must be identical to the source.
 */
class HLSDownloadEngineTest {
    private lateinit var server: TestHttpServer
    private lateinit var root: File
    private lateinit var streams: HLSTestStreams
    private val fixtures = mutableListOf<EngineFixture>()
    private val muxer = FFmpegMediaMuxer { null }

    @BeforeTest
    fun setUp() {
        assumeTrue("FFmpeg not on PATH", HLSTestStreams.isAvailable)
        server = TestHttpServer().start()
        root = Files.createTempDirectory("abdm-hls-test").toFile()
        streams = HLSTestStreams(File(root, "streams").apply { mkdirs() })
    }

    @AfterTest
    fun tearDown() {
        if (!HLSTestStreams.isAvailable) return
        fixtures.forEach { it.close() }
        server.close()
        root.deleteRecursively()
    }

    private suspend fun fixture(mediaMuxer: MediaMuxer? = muxer): EngineFixture =
        EngineFixture(root, mediaMuxer).also { fixtures += it }.boot()

    private suspend fun download(
        credentials: HLSDownloadCredentials,
        name: String,
        mediaMuxer: MediaMuxer? = muxer,
        timeout: Duration = 60.seconds,
    ): Triple<EngineFixture, Long, DownloadManagerEvents> {
        val f = fixture(mediaMuxer)
        val id = f.addHls(credentials, name, connections = 4)
        return Triple(f, id, f.startAndAwait(id, timeout))
    }

    private suspend fun assertGood(
        result: Triple<EngineFixture, Long, DownloadManagerEvents>,
        expectedVideoMd5: String = streams.referenceVideoMd5(),
    ): File {
        val (f, id, event) = result
        if (event is DownloadManagerEvents.OnJobCanceled) fail("cancelled: ${event.e}", event.e)
        assertEquals(DownloadStatus.Completed, f.item(id).status)
        val out = f.outputFile(id)
        assertEquals("", HLSTestStreams.decodeErrors(out), "decode errors")
        assertEquals(setOf("video", "audio"), HLSTestStreams.streamTypes(out).toSet())
        assertEquals(expectedVideoMd5, HLSTestStreams.videoMd5(out), "decoded frames differ from the source")
        return out
    }

    private fun credentials(path: String, headers: Map<String, String>? = null) =
        HLSDownloadCredentials(link = server.url(path), headers = headers)

    private fun assertFailedWith(event: DownloadManagerEvents): Throwable {
        assertIs<DownloadManagerEvents.OnJobCanceled>(event)
        return generateSequence(event.e) { it.cause }.last().let { _ -> event.e }
    }

    @Test
    fun plainTs() = runBlocking<Unit> {
        server.addDirectory("ts", streams.ts())
        assertGood(download(credentials("ts/index.m3u8"), "plain.ts", mediaMuxer = null))
    }

    @Test
    fun tsIsRemuxedToMp4() = runBlocking<Unit> {
        server.addDirectory("ts", streams.ts())
        val out = assertGood(download(credentials("ts/index.m3u8"), "plain.mp4"))
        assertTrue("mp4" in HLSTestStreams.format(out), HLSTestStreams.format(out))
    }

    @Test
    fun fmp4WithInitSection() = runBlocking<Unit> {
        server.addDirectory("fmp4", streams.fmp4())
        assertGood(download(credentials("fmp4/index.m3u8"), "fmp4.mp4", mediaMuxer = null))
        assertGood(download(credentials("fmp4/index.m3u8"), "fmp4-muxed.mp4"))
    }

    @Test
    fun byteRangeSegments() = runBlocking<Unit> {
        server.addDirectory("tsr", streams.tsByteRange())
        assertGood(download(credentials("tsr/index.m3u8"), "range.ts"))
        server.addDirectory("fr", streams.fmp4ByteRange())
        assertGood(download(credentials("fr/index.m3u8"), "range.mp4"))
    }

    @Test
    fun byteRangeIgnoredByServerIsAnError() = runBlocking<Unit> {
        server.addDirectory("tsr", streams.tsByteRange()).values.forEach { it.supportsRange = false }
        val (_, _, event) = download(credentials("tsr/index.m3u8"), "range.ts", timeout = 120.seconds)
        assertFailedWith(event)
    }

    @Test
    fun aes128WithExplicitIv() = runBlocking<Unit> {
        server.addDirectory("aes", streams.aes128(explicitIv = true))
        assertGood(download(credentials("aes/index.m3u8"), "aes.mp4"))
    }

    @Test
    fun aes128IvFromMediaSequence() = runBlocking<Unit> {
        server.addDirectory("aes", streams.aes128(explicitIv = false, startNumber = 300))
        assertGood(download(credentials("aes/index.m3u8"), "aes.mp4"))
    }

    @Test
    fun wrongAesKeyFailsInsteadOfProducingGarbage() = runBlocking<Unit> {
        val files = server.addDirectory("aes", streams.aes128(explicitIv = true))
        files.getValue("secret.key").content = ByteArray(16) { 1 }
        val (f, id, event) = download(credentials("aes/index.m3u8"), "aes.mp4")
        assertFailedWith(event)
        assertEquals(DownloadStatus.Error, f.item(id).status)
    }

    @Test
    fun masterPicksBestQualityAndMergesSeparateAudio() = runBlocking<Unit> {
        server.addDirectory("m", streams.masterWithAudio())
        val out = assertGood(download(credentials("m/master.m3u8"), "best.mp4"))
        assertTrue("mp4" in HLSTestStreams.format(out))
    }

    @Test
    fun masterWithChosenVariant() = runBlocking<Unit> {
        server.addDirectory("m", streams.masterWithAudio())
        assertGood(
            download(credentials("m/master.m3u8").copy(selectedVariant = server.url("m/low.m3u8")), "low.mp4"),
            expectedVideoMd5 = streams.referenceLowVideoMd5(),
        )
    }

    @Test
    fun separateAudioWithoutFFmpegKeepsSegmentsAndFinishesLater() = runBlocking<Unit> {
        val files = server.addDirectory("m", streams.masterWithAudio())
        val (f, id, event) = download(credentials("m/master.m3u8"), "later.mp4", mediaMuxer = null)
        assertIs<MuxerNotAvailableException>(assertFailedWith(event))
        val requestsBefore = files.values.sumOf { it.requests.get() }
        f.close()
        // "FFmpeg installed and app restarted": nothing is downloaded again
        val f2 = fixture(muxer)
        assertGood(Triple(f2, id, f2.startAndAwait(id)))
        assertEquals(requestsBefore, files.values.sumOf { it.requests.get() })
    }

    @Test
    fun drmIsReportedAtOnce() = runBlocking<Unit> {
        val dir = streams.ts()
        val playlist = File(dir, "index.m3u8")
        playlist.writeText(
            playlist.readText().replaceFirst(
                "#EXTINF",
                "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\",KEYFORMAT=\"com.apple.streamingkeydelivery\",KEYFORMATVERSIONS=\"1\"\n#EXTINF"
            )
        )
        val files = server.addDirectory("drm", dir)
        val (_, _, event) = download(credentials("drm/index.m3u8"), "drm.mp4", timeout = 15.seconds)
        assertIs<HLSDrmProtectedException>(assertFailedWith(event))
        assertEquals(0, files.filterKeys { it.endsWith(".ts") }.values.sumOf { it.requests.get() })
    }

    @Test
    fun htmlInsteadOfPlaylistFailsInsteadOfRetryingForever() = runBlocking<Unit> {
        server.addFile(
            "expired.m3u8",
            TestHttpServer.FileSpec("<html>session expired</html>".toByteArray(), contentType = "text/html")
        )
        val (_, _, event) = download(credentials("expired.m3u8"), "x.mp4", timeout = 20.seconds)
        assertIs<BadHLSResponseException>(assertFailedWith(event))
    }

    @Test
    fun segmentsKeysAndPlaylistGetTheCapturedHeaders() = runBlocking<Unit> {
        val files = server.addDirectory("cookie", streams.aes128(explicitIv = true))
        files.values.forEach {
            it.requiredHeaders = mapOf("cookie" to "session=abc", "referer" to "https://site.example/", "user-agent" to "MyBrowser")
        }
        val headers = mapOf(
            "Cookie" to "session=abc", "Referer" to "https://site.example/watch", "User-Agent" to "MyBrowser/1",
            "Range" to "bytes=0-10", "If-None-Match" to "x", "Host" to "wrong.example",
        )
        assertGood(download(credentials("cookie/index.m3u8", headers), "cookie.mp4"))
        val segment = files.entries.first { it.key.endsWith(".ts") }.value.lastRequestHeaders
        assertNull(segment["range"])
        assertNull(segment["if-none-match"])
    }

    @Test
    fun cookiesAreNotSentToOtherHosts() = runBlocking<Unit> {
        val dir = streams.ts()
        val playlist = File(dir, "index.m3u8")
        val other = "http://localhost:${server.port}/ts/"
        playlist.writeText(playlist.readText().lines().joinToString("\n") { if (it.endsWith(".ts")) other + it else it })
        val files = server.addDirectory("ts", dir)
        assertGood(download(credentials("ts/index.m3u8", mapOf("Cookie" to "secret=1", "Authorization" to "Bearer t", "Referer" to "https://a/")), "x.ts"))
        val segment = files.entries.first { it.key.endsWith(".ts") }.value.lastRequestHeaders
        assertNull(segment["cookie"])
        assertNull(segment["authorization"])
        assertNotNull(segment["referer"])
    }

    @Test
    fun transientSegmentErrorsAreRetried() = runBlocking<Unit> {
        val files = server.addDirectory("ts", streams.ts())
        files.entries.filter { it.key.endsWith(".ts") }.forEach { it.value.failNextRequests.set(2) }
        assertGood(download(credentials("ts/index.m3u8"), "retry.ts"))
    }

    @Test
    fun oneConnectionNeverStalls() = runBlocking<Unit> {
        // the next segment must start although the finished one is still marked active for a moment
        val playlist = buildString {
            appendLine("#EXTM3U\n#EXT-X-TARGETDURATION:1")
            repeat(400) {
                server.addFile("many/$it.ts", TestHttpServer.FileSpec(ByteArray(188) { 0x47 }, etag = null))
                appendLine("#EXTINF:1,\n$it.ts")
            }
            appendLine("#EXT-X-ENDLIST")
        }
        server.addFile("many/index.m3u8", TestHttpServer.FileSpec(playlist.toByteArray()))
        repeat(3) { run ->
            val f = fixture(null)
            val id = f.addHls(credentials("many/index.m3u8"), "many$run.bin", connections = 1)
            assertIs<DownloadManagerEvents.OnJobCompleted>(f.startAndAwait(id, 45.seconds))
            assertEquals(400L * 188, f.outputFile(id).length())
        }
    }

    @Test
    fun missingSegmentEndsInAnError() = runBlocking<Unit> {
        val files = server.addDirectory("ts", streams.ts())
        files.getValue("index2.ts").alwaysStatus = 404
        val (f, id, event) = download(credentials("ts/index.m3u8"), "missing.ts", timeout = 150.seconds)
        assertFailedWith(event)
        assertEquals(DownloadStatus.Error, f.item(id).status)
    }

    @Test
    fun pausedDownloadContinuesAfterRestart() = runBlocking<Unit> {
        val files = server.addDirectory("ts", streams.aes128(explicitIv = true))
        val segments = files.filterKeys { it.endsWith(".ts") }
        segments.values.forEach { it.bytesPerSecondPerConnection = 40 * 1024 }
        val f = fixture()
        val id = f.addHls(credentials("ts/index.m3u8"), "resume.mp4", connections = 1)
        f.manager.resume(id)
        kotlinx.coroutines.withTimeout(30.seconds) {
            while (segments.values.count { it.requests.get() > 0 } < 4) kotlinx.coroutines.delay(50)
        }
        f.manager.pause(id)
        f.close()
        segments.values.forEach { it.bytesPerSecondPerConnection = 0 }
        // an expired key link must not matter any more
        files.getValue("secret.key").alwaysStatus = 403
        val before = segments.values.sumOf { it.requests.get() }
        val f2 = fixture()
        assertGood(Triple(f2, id, f2.startAndAwait(id)))
        val again = segments.values.sumOf { it.requests.get() } - before
        assertTrue(again < segments.size, "downloaded all $again segments again")
    }
}
