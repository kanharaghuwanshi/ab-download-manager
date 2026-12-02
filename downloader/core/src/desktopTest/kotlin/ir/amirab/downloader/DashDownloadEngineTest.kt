package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.dash.DashLoader
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.hls.HLSDrmProtectedException
import ir.amirab.downloader.downloaditem.hls.HLSPlaylistLoader
import ir.amirab.downloader.media.FFmpegMediaMuxer
import ir.amirab.downloader.part.MediaSegments
import ir.amirab.downloader.testutil.DashTestStreams
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.HLSTestStreams
import ir.amirab.downloader.testutil.TestHttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/** DASH streams generated with FFmpeg: the decoded frames of the result must be identical to the source */
class DashDownloadEngineTest {
    private lateinit var server: TestHttpServer
    private lateinit var root: File
    private lateinit var sources: HLSTestStreams
    private lateinit var streams: DashTestStreams
    private val fixtures = mutableListOf<EngineFixture>()

    @BeforeTest
    fun setUp() {
        assumeTrue("FFmpeg not on PATH", HLSTestStreams.isAvailable)
        server = TestHttpServer().start()
        root = Files.createTempDirectory("abdm-dash-test").toFile()
        sources = HLSTestStreams(File(root, "streams").apply { mkdirs() })
        streams = DashTestStreams(sources)
    }

    @AfterTest
    fun tearDown() {
        if (!HLSTestStreams.isAvailable) return
        fixtures.forEach { it.close() }
        server.close()
        root.deleteRecursively()
    }

    private suspend fun fixture() = EngineFixture(root, FFmpegMediaMuxer { null }).also { fixtures += it }.boot()

    private fun credentials(path: String, headers: Map<String, String>? = null) =
        HLSDownloadCredentials(link = server.url(path), headers = headers)

    private suspend fun download(credentials: HLSDownloadCredentials, name: String = "out.mp4") = fixture().let {
        val id = it.addHls(credentials, name, connections = 4)
        Triple(it, id, it.startAndAwait(id))
    }

    private suspend fun assertGood(
        result: Triple<EngineFixture, Long, DownloadManagerEvents>,
        expectedVideoMd5: String = sources.referenceVideoMd5(),
        knownErrors: (String) -> Boolean = { false },
    ): File {
        val (f, id, event) = result
        if (event is DownloadManagerEvents.OnJobCanceled) fail("cancelled: ${event.e}", event.e)
        assertEquals(DownloadStatus.Completed, f.item(id).status)
        val out = f.outputFile(id)
        assertEquals(emptyList(), HLSTestStreams.decodeErrors(out).lines().filter { it.isNotBlank() && !knownErrors(it) }, "decode errors")
        assertEquals(setOf("video", "audio"), HLSTestStreams.streamTypes(out).toSet())
        assertEquals(expectedVideoMd5, HLSTestStreams.videoMd5(out), "decoded frames differ from the source")
        return out
    }

    private fun assertFailed(event: DownloadManagerEvents): Throwable = assertIs<DownloadManagerEvents.OnJobCanceled>(event).e

    /** audio start minus video start */
    private fun audioDelay(file: File) = HLSTestStreams.startTime(file, "a") - HLSTestStreams.startTime(file, "v")

    @Test
    fun timelineWithNumbers() = runBlocking<Unit> {
        server.addDirectory("d", streams.timelineNumber())
        val out = assertGood(download(credentials("d/out.mpd")))
        assertEquals(sources.audioMd5(sources.reference), sources.audioMd5(out), "decoded audio differs")
    }

    @Test
    fun timelineWithTimes() = runBlocking<Unit> {
        server.addDirectory("d", streams.timelineTime())
        assertGood(download(credentials("d/out.mpd")))
    }

    @Test
    fun numbersWithDuration() = runBlocking<Unit> {
        server.addDirectory("d", streams.numberDuration())
        assertGood(download(credentials("d/out.mpd")))
    }

    @Test
    fun segmentList() = runBlocking<Unit> {
        server.addDirectory("d", streams.segmentList())
        assertGood(download(credentials("d/out.mpd")))
    }

    @Test
    fun segmentBaseIsDownloadedInRanges() = runBlocking<Unit> {
        val files = server.addDirectory("d", streams.segmentBase(padding = (DashLoader.CHUNK * 5 / 2).toInt()))
        assertGood(download(credentials("d/out.mpd")))
        assertTrue(files.getValue("v.mp4").rangeRequests.get() >= 3, "not split")
    }

    @Test
    fun segmentBaseWithoutRangeSupport() = runBlocking<Unit> {
        val files = server.addDirectory("d", streams.segmentBase(padding = (DashLoader.CHUNK * 5 / 2).toInt()))
        files.values.forEach { it.supportsRange = false }
        assertGood(download(credentials("d/out.mpd")))
    }

    @Test
    fun chosenQuality() = runBlocking<Unit> {
        server.addDirectory("d", streams.timelineNumber())
        assertGood(download(credentials("d/out.mpd").copy(selectedVariant = "dash:0")), sources.referenceLowVideoMd5())
    }

    @Test
    fun webm() = runBlocking<Unit> {
        val dir = runCatching { streams.webm() }.getOrNull()
        assumeTrue("FFmpeg without VP9/Opus", dir != null)
        server.addDirectory("w", dir!!)
        val expected = HLSTestStreams.videoMd5(File(dir, "v.webm"))
        // FFmpeg prints this for its own Opus files too, for the end of the last packet
        val known = { line: String -> "Error parsing Opus packet header" in line }
        val mkv = assertGood(download(credentials("w/out.mpd"), "out.mkv"), expected, known)
        assertEquals(sources.audioMd5(File(dir, "a.webm")), sources.audioMd5(mkv), "decoded audio differs")
        assertGood(download(credentials("w/out.mpd"), "out2.mp4"), expected, known)
    }

    @Test
    fun segmentsGetTheCapturedHeaders() = runBlocking<Unit> {
        server.addDirectory("d", streams.timelineNumber()).values.forEach {
            it.requiredHeaders = mapOf("cookie" to "session=abc", "referer" to "https://site.example/")
        }
        assertGood(download(credentials("d/out.mpd", mapOf("Cookie" to "session=abc", "Referer" to "https://site.example/x"))))
    }

    @Test
    fun drmInTheManifestIsReportedAtOnce() = runBlocking<Unit> {
        val dir = streams.timelineNumber()
        File(dir, "out.mpd").let { it.writeText(it.readText().replace("<Representation ", "<ContentProtection schemeIdUri=\"urn:uuid:edef8ba9\"/><Representation ")) }
        val files = server.addDirectory("d", dir)
        val (_, _, event) = download(credentials("d/out.mpd"))
        assertIs<HLSDrmProtectedException>(assertFailed(event))
        assertEquals(0, files.filterKeys { it.endsWith(".m4s") }.values.sumOf { it.requests.get() })
    }

    @Test
    fun drmOnlyInTheMediaIsReported() = runBlocking<Unit> {
        val key = "00112233445566778899aabbccddeeff"
        val dir = streams.dash("dash-enc", "-single_file", "1")
        // a real CENC file, announced as if it was clear
        HLSTestStreams.ffmpeg(
            "-i", sources.reference.path, "-map", "0:v", "-c", "copy", "-encryption_scheme", "cenc-aes-ctr",
            "-encryption_key", key, "-encryption_kid", key, "-movflags", "+frag_keyframe+empty_moov+default_base_moof",
            "-f", "mp4", File(dir, "enc.mp4").path,
        )
        File(dir, "out.mpd").writeText(
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT6S"><Period>
            <AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="1"><BaseURL>enc.mp4</BaseURL></Representation></AdaptationSet></Period></MPD>"""
        )
        server.addDirectory("d", dir)
        val (f, id, event) = download(credentials("d/out.mpd"))
        assertIs<HLSDrmProtectedException>(assertFailed(event))
        assertTrue(!f.outputFile(id).exists() || f.outputFile(id).length() == 0L, "an encrypted file was saved as finished")
    }

    @Test
    fun separateAudioKeepsItsDelay() = runBlocking<Unit> {
        server.addDirectory("h", streams.delayedAudioHls(0.5))
        val out = assertGood(download(credentials("h/master.m3u8")))
        val expected = 0.5 - 1024.0 / 44100 // minus the encoder delay of AAC
        assertTrue(abs(audioDelay(out) - expected) < 0.03, "audio starts ${audioDelay(out)} s after the video, expected $expected")
    }

    @Test
    fun presentationTimeOffsetsAreApplied() = runBlocking<Unit> {
        server.addDirectory("plain", streams.timelineNumber())
        val plain = audioDelay(assertGood(download(credentials("plain/out.mpd"), "plain.mp4")))
        server.addDirectory("d", streams.timeOffsets())
        val out = assertGood(download(credentials("d/out.mpd"), "offset.mp4"))
        assertTrue(abs(audioDelay(out) - plain) < 0.03, "audio moved by ${audioDelay(out) - plain} s")
        assertTrue(HLSTestStreams.startTime(out, "v") < 0.2, "video starts at ${HLSTestStreams.startTime(out, "v")}")
    }

    private suspend fun pausedInTheMiddle(credentials: HLSDownloadCredentials, files: Map<String, TestHttpServer.FileSpec>): Pair<EngineFixture, Long> {
        val media = files.filterKeys { it.startsWith("chunk-") }
        media.values.forEach { it.bytesPerSecondPerConnection = 20 * 1024 }
        val f = fixture()
        val id = f.addHls(credentials, "out.mp4", connections = 1)
        f.manager.resume(id)
        withTimeout(30.seconds) { while (media.values.count { it.requests.get() > 0 } < 4) delay(50) }
        f.manager.pause(id)
        media.values.forEach { it.bytesPerSecondPerConnection = 0 }
        return f to id
    }

    @Test
    fun pausedDownloadContinuesAfterRestart() = runBlocking<Unit> {
        val files = server.addDirectory("d", streams.timelineNumber())
        val (f, id) = pausedInTheMiddle(credentials("d/out.mpd"), files)
        f.close()
        // the manifest is not needed any more
        files.getValue("out.mpd").alwaysStatus = 403
        val f2 = fixture()
        assertGood(Triple(f2, id, f2.startAndAwait(id)))
    }

    @Test
    fun anotherQualityIsNeverMixedWithDownloadedParts() = runBlocking<Unit> {
        val files = server.addDirectory("d", streams.timelineNumber())
        val (f, id) = pausedInTheMiddle(credentials("d/out.mpd").copy(selectedVariant = "dash:0"), files)
        // like the edit dialog of a paused download: the same durations, other quality
        val high = HLSPlaylistLoader(f.client).load(credentials("d/out.mpd").copy(selectedVariant = "dash:1"))
        f.manager.updateDownloadItem(id, HLSDownloadJobExtraConfig(high.tracks)) { }
        val parts = (f.partsDb.getParts(id) as MediaSegments).list
        assertTrue(parts.filter { it.track == 0 }.none { it.isCompleted }, "kept parts of the other quality")
        assertGood(Triple(f, id, f.startAndAwait(id)))
    }

    @Test
    fun playlistThatWorksOnlyOnceIsTakenFromTheBrowser() = runBlocking<Unit> {
        val files = server.addDirectory("d", streams.timelineNumber())
        val text = String(files.getValue("out.mpd").content)
        files.getValue("out.mpd").alwaysStatus = 403
        val link = server.url("d/out.mpd")
        val (f, id, event) = download(credentials("d/out.mpd").copy(capturedPlaylists = mapOf(link to text)))
        assertGood(Triple(f, id, event))
        assertNull((f.item(id) as HLSDownloadItem).capturedPlaylists, "kept after it is finished")
    }

    @Test
    fun capturedPlaylistSurvivesARestart() = runBlocking<Unit> {
        val dir = sources.masterWithAudio()
        val files = server.addDirectory("m", dir)
        val playlists = files.filterKeys { it.endsWith(".m3u8") }
        // the web page answers with its login page instead
        playlists.values.forEach { it.content = "<html>expired</html>".toByteArray() }
        val captured = playlists.keys.associate { server.url("m/$it") to File(dir, it).readText() }
        val f = fixture()
        val id = f.addHls(credentials("m/master.m3u8").copy(capturedPlaylists = captured), "later.mp4")
        f.close()
        val f2 = fixture()
        assertGood(Triple(f2, id, f2.startAndAwait(id)))
    }

    @Test
    fun aWorkingLinkIsPreferredToTheCapturedText() = runBlocking<Unit> {
        server.addDirectory("d", streams.timelineNumber())
        val old = mapOf(server.url("d/out.mpd") to "#EXTM3U\n#EXTINF:1,\ngone.ts\n")
        assertGood(download(credentials("d/out.mpd").copy(capturedPlaylists = old)))
    }
}
