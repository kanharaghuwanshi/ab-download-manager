package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.MirrorSources
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.TestHttpServer
import ir.amirab.downloader.testutil.sha256
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/**
 * MyIDM: downloads with mirrors. Two local servers serve the same bytes (with different ETags, like
 * two real servers); the output hash is checked every time.
 */
class MirrorDownloadTest {
    private lateinit var main: TestHttpServer
    private lateinit var mirror: TestHttpServer
    private lateinit var root: File
    private val fixtures = mutableListOf<EngineFixture>()

    @BeforeTest
    fun setUp() {
        main = TestHttpServer().start()
        mirror = TestHttpServer().start()
        root = Files.createTempDirectory("abdm-mirror-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        fixtures.forEach { it.close() }
        main.close()
        runCatching { mirror.close() }
        root.deleteRecursively()
    }

    private suspend fun fixture(): EngineFixture {
        val f = EngineFixture(root)
        fixtures += f
        return f.boot()
    }

    private fun sameFileOnBoth(size: Int, bps: Long = 0): Triple<String, String, Pair<TestHttpServer.FileSpec, TestHttpServer.FileSpec>> {
        val bytes = Random(42).nextBytes(size)
        val a = TestHttpServer.FileSpec(bytes, etag = "\"main\"", bytesPerSecondPerConnection = bps)
        val b = TestHttpServer.FileSpec(bytes, etag = "\"mirror\"", bytesPerSecondPerConnection = bps)
        return Triple(main.addFile("f.bin", a), mirror.addFile("f.bin", b), a to b)
    }

    private suspend fun EngineFixture.assertCompleted(id: Long, event: DownloadManagerEvents, expected: ByteArray) {
        if (event is DownloadManagerEvents.OnJobCanceled) fail("download was cancelled: ${event.e}", event.e)
        assertIs<DownloadManagerEvents.OnJobCompleted>(event)
        assertEquals(DownloadStatus.Completed, item(id).status)
        assertEquals(expected.sha256(), outputFile(id).sha256(), "output hash")
    }

    @Test
    fun partsAreSpreadOverMainLinkAndMirror() = runBlocking<Unit> {
        val (mainUrl, mirrorUrl, specs) = sameFileOnBoth(4 * 1024 * 1024, bps = 2 * 1024 * 1024)
        val f = fixture()
        val id = f.add(mainUrl, "f.bin", connections = 4, mirrors = listOf(mirrorUrl))
        f.assertCompleted(id, f.startAndAwait(id), specs.first.content)
        val fromMain = specs.first.bytesSent.get()
        val fromMirror = specs.second.bytesSent.get()
        assertTrue(fromMain > 0 && fromMirror > 0, "both should send data: main=$fromMain mirror=$fromMirror")
    }

    @Test
    fun mainServerGoesDownMidwayMirrorFinishes() = runBlocking<Unit> {
        val (mainUrl, mirrorUrl, specs) = sameFileOnBoth(6 * 1024 * 1024, bps = 512 * 1024)
        val f = fixture()
        val id = f.add(mainUrl, "f.bin", connections = 4, mirrors = listOf(mirrorUrl))
        val done = with(f) { terminalAsync(id, 90.seconds) }
        f.manager.resume(id)
        withTimeout(30.seconds) { while (f.savedProgress(id) < 1024 * 1024) delay(100) }
        main.goOffline()
        f.assertCompleted(id, done.await(), specs.first.content)
        assertTrue(specs.second.bytesSent.get() > 0)
    }

    @Test
    fun mainLinkDeadAtStartMirrorIsUsed() = runBlocking<Unit> {
        val (mainUrl, mirrorUrl, specs) = sameFileOnBoth(2 * 1024 * 1024)
        specs.first.alwaysStatus = 503
        val f = fixture()
        val id = f.add(mainUrl, "f.bin", connections = 4, mirrors = listOf(mirrorUrl))
        f.assertCompleted(id, f.startAndAwait(id, 90.seconds), specs.first.content)
        // the main link never answered, so its ETag is unknown; the mirror's is not taken as the main one
        assertNull((f.item(id) as ir.amirab.downloader.downloaditem.http.HttpDownloadItem).serverETag)
    }

    @Test
    fun mirrorWithAnotherSizeIsNotUsed() = runBlocking<Unit> {
        val bytes = Random(7).nextBytes(2 * 1024 * 1024)
        val a = TestHttpServer.FileSpec(bytes, bytesPerSecondPerConnection = 2 * 1024 * 1024)
        val b = TestHttpServer.FileSpec(bytes.copyOf(bytes.size - 1))
        val mainUrl = main.addFile("f.bin", a)
        val mirrorUrl = mirror.addFile("f.bin", b)
        val f = fixture()
        val id = f.add(mainUrl, "f.bin", connections = 4, mirrors = listOf(mirrorUrl))
        f.assertCompleted(id, f.startAndAwait(id), bytes)
        // only the probe (bytes 0-255) may reach it
        assertTrue(b.bytesSent.get() <= 256, "a mirror with another size must not send file data, sent ${b.bytesSent.get()}")
    }

    @Test
    fun cookiesStayOnTheirHost() {
        val mainCredentials = HttpDownloadCredentials(
            link = "https://files.example.com/a.iso",
            headers = mapOf("Cookie" to "s=1", "Referer" to "https://example.com/"),
            username = "u", password = "p",
        )
        val other = MirrorSources.mirrorCredentials(mainCredentials, "https://mirror.example.org/a.iso")
        assertEquals(mapOf("Referer" to "https://example.com/"), other.headers)
        assertNull(other.username)
        val sameHost = MirrorSources.mirrorCredentials(mainCredentials, "https://files.example.com/b/a.iso")
        assertEquals(mainCredentials.headers, sameHost.headers)
        assertEquals("u", sameHost.username)
    }

    @Test
    fun restingLinkIsSkippedUntilAllRest() {
        var time = 0L
        val sources = MirrorSources(main = { HttpDownloadCredentials("http://a/f") }, now = { time })
        sources.setMirrors(listOf("http://b/f"))
        sources.onFailure("http://a/f"); sources.onFailure("http://a/f")
        assertEquals("http://b/f", sources.pick(mapOf("http://b/f" to 5)).link, "resting main link must be skipped")
        time += 31_000
        assertEquals("http://a/f", sources.pick(mapOf("http://b/f" to 1)).link, "rested link is used again")
    }
}
