package ir.amirab.downloader

import com.sun.net.httpserver.HttpServer
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpErrors
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpEvent
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpFormat
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpInfo
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpNetworkException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTemporaryException
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTrackProgress
import ir.amirab.downloader.testutil.sha256
import ir.amirab.downloader.ytdlp.ExternalYtDlp
import ir.amirab.downloader.ytdlp.ToolFinder
import ir.amirab.downloader.ytdlp.YtDlpInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

class YtDlpUnitTest {
    private val root = Files.createTempDirectory("abdm-ytdlp-unit").toFile()
    private val scope = CoroutineScope(SupervisorJob())
    private val assetRequests = AtomicInteger()

    @Volatile
    private var asset = "first version".toByteArray()

    @Volatile
    private var checksumOf: () -> ByteArray = { asset }

    @Volatile
    private var online = true
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        val name = ToolFinder.executableName("yt-dlp")
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body: ByteArray? = when {
                !online -> null
                path == "/releases/latest" -> {
                    exchange.responseHeaders["Location"] = "http://127.0.0.1:${address.port}/releases/tag/2026.11.23"
                    exchange.sendResponseHeaders(302, -1)
                    exchange.close()
                    return@createContext
                }

                path.endsWith("/2026.11.23/SHA2-256SUMS") ->
                    "${"0".repeat(64)}  ${name}_other\n${checksumOf().sha256()}  $name\n".toByteArray()

                path.endsWith("/2026.11.23/$name") -> asset.also { assetRequests.incrementAndGet() }
                else -> null
            }
            exchange.sendResponseHeaders(if (body == null) 503 else 200, if (body == null) -1 else body.size.toLong())
            body?.let { exchange.responseBody.write(it) }
            exchange.close()
        }
        start()
    }
    private val tools = File(root, "tools").absoluteFile
    private val exe = File(tools, ToolFinder.executableName("yt-dlp"))

    private fun installer(interval: Duration = 7.days) =
        YtDlpInstaller(tools, { OkHttpClient() }, scope, "http://127.0.0.1:${server.address.port}/releases", interval)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.stop(0)
        root.deleteRecursively()
    }

    @Test
    fun installsOnce() = runBlocking {
        assertEquals(exe to null, installer().findOrInstall())
        assertContentEquals(asset, exe.readBytes())
        installer().findOrInstall()
        assertEquals(1, assetRequests.get())
    }

    @Test
    fun wrongChecksumIsNeverUsed() = runBlocking {
        checksumOf = { "something else".toByteArray() }
        val (file, failure) = installer().findOrInstall()
        assertNotNull(failure)
        assertFalse(exe.exists())
        assertEquals(ToolFinder.onPath("yt-dlp"), file, "only a copy the user has installed")
        assertEquals(emptyList(), tools.listFiles().orEmpty().filter { it.name.endsWith(".download") })
    }

    @Test
    fun updatesInTheBackgroundAndKeepsTheOldOneWhenOffline() = runBlocking {
        installer().findOrInstall()
        val old = asset
        asset = "second version".toByteArray()
        online = false
        assertEquals(exe to null, installer(Duration.ZERO).findOrInstall())
        delay(500.milliseconds)
        assertContentEquals(old, exe.readBytes())
        online = true
        installer(Duration.ZERO).findOrInstall()
        for (i in 1..50) if (exe.readBytes().contentEquals(asset)) break else delay(100.milliseconds)
        assertContentEquals(asset, exe.readBytes())
    }

    @Test
    fun formatKeys() {
        assertEquals(YtDlpFormat.Video(720), YtDlpFormat.parse("video:720"))
        assertEquals(YtDlpFormat.Audio("mp3"), YtDlpFormat.parse("audio:mp3"))
        for (bad in listOf(null, "", "video:", "video:-1", "video:72 0", "video:999999", "audio:wav", "audio:m4a --exec x", "best")) {
            assertEquals(YtDlpFormat.Best, YtDlpFormat.parse(bad), "$bad")
        }
    }

    @Test
    fun errors() {
        fun of(text: String) = YtDlpErrors.of("WARNING: x\n$text\n", 1)
        assertIs<YtDlpNetworkException>(of("ERROR: [youtube] a: Unable to download webpage: [Errno 11001] getaddrinfo failed"))
        assertIs<YtDlpNetworkException>(of("ERROR: Unable to download video data: The read operation timed out"))
        assertIs<YtDlpTemporaryException>(of("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertIs<YtDlpTemporaryException>(of("ERROR: Unable to download webpage: HTTP Error 503: Service Unavailable"))
        assertIs<YtDlpException.Failed>(of("ERROR: Unable to download webpage: HTTP Error 403: Forbidden"))
        assertIs<YtDlpException.Failed>(of("ERROR: Unable to download webpage: HTTP Error 404: Not Found"))
        assertIs<YtDlpException.Failed>(of("ERROR: [youtube] x: Private video. Sign in if you've been granted access"))
        assertIs<YtDlpException.Drm>(of("ERROR: [x] This video is DRM protected"))
        assertEquals("yt-dlp stopped with exit code 1", YtDlpErrors.of("WARNING: only this", 1).message)
    }

    @Test
    fun progressLines() {
        assertEquals(
            YtDlpEvent.Progress(YtDlpTrackProgress("137", 10, 100)), ExternalYtDlp.parse("ABDM|P|137|downloading|10|100|NA")
        )
        assertEquals(
            YtDlpEvent.Progress(YtDlpTrackProgress("hls", 10, 99)), ExternalYtDlp.parse("ABDM|P|hls|downloading|10|NA|99.7")
        )
        assertEquals(
            YtDlpEvent.Progress(YtDlpTrackProgress("137", 100, 100)), ExternalYtDlp.parse("ABDM|P|137|finished|NA|100|NA")
        )
        assertEquals(
            YtDlpEvent.Progress(YtDlpTrackProgress("x", 10, null)), ExternalYtDlp.parse("ABDM|P|x|downloading|10|NA|NA")
        )
        for (line in listOf("", "hello", "ABDM|P|x", "ABDM|I|NA", "ABDM|I|{", "ABDM|P|x|downloading|NA|NA|NA", "ABDM|?")) {
            assertNull(ExternalYtDlp.parse(line), line)
        }
    }

    @Test
    fun info() {
        val info = YtDlpInfo.parse(
            """{"title":"A","duration":10,"formats":[
            {"format_id":"sb","ext":"mhtml","vcodec":"none","acodec":"none","height":27},
            {"format_id":"a","ext":"m4a","vcodec":"none","acodec":"mp4a","abr":128,"audio_channels":2,"filesize":1000},
            {"format_id":"s","ext":"m4a","vcodec":"none","acodec":"mp4a","abr":384,"audio_channels":6,"filesize":3000},
            {"format_id":"o","ext":"webm","vcodec":"none","acodec":"opus","abr":140,"filesize":1100},
            {"format_id":"1","ext":"mp4","height":1920,"width":1080,"fps":30,"vcodec":"vp9","acodec":"none","tbr":9,"filesize":70},
            {"format_id":"2","ext":"mp4","height":1920,"width":1080,"fps":30,"vcodec":"avc1","acodec":"none","tbr":5,"filesize_approx":50.5},
            {"format_id":"3","ext":"mp4","height":640,"width":360,"fps":30,"vcodec":"avc1","acodec":"none","tbr":5,"has_drm":true}]}"""
        )
        assertEquals(listOf(1920), info.qualities.map { it.height })
        assertEquals(1080, info.qualities.single().label, "short side of a portrait video")
        assertEquals(1050L, info.estimatedSize(YtDlpFormat.Best))
        assertEquals(1000L, info.estimatedSize(YtDlpFormat.Audio("m4a")))
        assertNull(info.estimatedSize(YtDlpFormat.Audio("mp3")))
        assertFailsWith<YtDlpException.Drm> { YtDlpInfo.parse("""{"formats":[{"has_drm":true,"height":1,"vcodec":"x"}]}""") }
        assertFailsWith<YtDlpException.Live> { YtDlpInfo.parse("""{"live_status":"is_upcoming"}""") }
        assertFailsWith<YtDlpException.Failed> { YtDlpInfo.parse("null") }
    }
}
