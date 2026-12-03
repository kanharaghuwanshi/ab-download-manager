package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.ytdlp.YtDlpException
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.YtDlpCrashWorker
import ir.amirab.downloader.testutil.sha256
import ir.amirab.downloader.ytdlp.ExternalYtDlp
import ir.amirab.downloader.ytdlp.ToolFinder
import ir.amirab.downloader.ytdlp.YtDlpInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * Opt-in, real internet: `ABDM_YTDLP_URL` = a video page. Installs yt-dlp from its release into a temp folder, kills the
 * engine hard three times during the download, finishes it and decodes the whole file.
 * Uses traffic: the video is downloaded twice. `ABDM_YTDLP_TOOLS` = folder to keep yt-dlp in.
 * Optional: `ABDM_YTDLP_FORMAT` (video:360, audio:m4a ...), `ABDM_YTDLP_NAME` (v.mp4), `ABDM_YTDLP_KILLS`.
 */
class RealYtDlpTest {
    private fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }

    @Test
    fun killedDownloadIsFinished() = runBlocking<Unit> {
        val url = env("ABDM_YTDLP_URL")
        assumeTrue("ABDM_YTDLP_URL not set", url != null)
        val root = Files.createTempDirectory("abdm-ytdlp-real").toFile().canonicalFile
        try {
            val tool = tool(root)
            val info = tool.info(url!!)
            println("INFO ${info.title} ${info.duration} s, ${info.qualities.map { it.label }}")
            val name = env("ABDM_YTDLP_NAME") ?: "v.mp4"
            val kills = env("ABDM_YTDLP_KILLS")?.toInt() ?: 3
            val log = File(root, "worker.log")
            fun bytes(): Long = File(root, "data").walk().filter { it.isFile && it.name.startsWith("media.") }.sumOf { it.length() }
            var last = 0L
            for (kill in 1..kills) {
                val worker = YtDlpCrashWorker.start(root, url, log, env("ABDM_YTDLP_FORMAT"), name)
                val deadline = System.currentTimeMillis() + 120_000
                val goal = last + 3_000_000
                while (bytes() < goal && worker.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(100)
                val reached = bytes()
                assertTrue(worker.isAlive && reached >= goal, "kill $kill: only $reached of $goal bytes\n${log.readText().takeLast(2000)}")
                worker.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
                println("KILL $kill at $reached bytes")
                last = reached
            }
            val f = EngineFixture(root, ytDlp = tool).boot()
            val id = f.manager.getDownloadList().single().id
            val started = System.currentTimeMillis()
            val event = f.startAndAwait(id, 20.minutes)
            if (event is DownloadManagerEvents.OnJobCanceled) fail("cancelled: ${event.e}", event.e)
            val file = f.outputFile(id)
            val item = f.item(id)
            println("DONE ${file.length()} bytes, last part ${(System.currentTimeMillis() - started) / 1000} s")
            assertEquals(file.length(), item.contentLength)
            val probe = run("ffprobe", "-v", "error", "-show_entries", "format=duration:stream=codec_name,codec_type,height,channels", "-of", "compact", file.path)
            println(probe)
            assertEquals("", run("ffmpeg", "-nostdin", "-v", "error", "-i", file.path, "-f", "null", "-").trim(), "decode errors")
            val duration = Regex("duration=([\\d.]+)").find(probe)!!.groupValues[1].toDouble()
            info.duration?.let { assertTrue(kotlin.math.abs(it - duration) < 2, "duration $duration, page says $it") }
            // the same without any kill: every byte has to be the same
            val other = f.addYtDlp(url, "other.${file.extension}", format = env("ABDM_YTDLP_FORMAT"))
            assertIs<DownloadManagerEvents.OnJobCompleted>(f.startAndAwait(other, 20.minutes))
            assertEquals(f.outputFile(other).sha256(), file.sha256(), "differs from an uninterrupted download")
            println("SAME HASH ${file.sha256()}")
            f.close()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun refusedPages() = runBlocking<Unit> {
        assumeTrue("ABDM_YTDLP_URL not set", env("ABDM_YTDLP_URL") != null)
        val root = Files.createTempDirectory("abdm-ytdlp-real").toFile().canonicalFile
        try {
            val tool = tool(root)
            suspend fun errorOf(link: String) = runCatching { tool.info(link) }.exceptionOrNull().also { println("$link -> $it") }
            assertIs<YtDlpException.Playlist>(errorOf("https://www.youtube.com/@BlenderOfficial/videos"))
            assertIs<YtDlpException.Failed>(errorOf("https://example.com/"))
            assertIs<YtDlpException.Failed>(errorOf("https://www.youtube.com/watch?v=aaaaaaaaaaa"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun run(tool: String, vararg args: String): String {
        val process = ProcessBuilder(listOf(ToolFinder.onPath(tool)!!.path) + args).redirectErrorStream(true).start()
        process.outputStream.close()
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }

    companion object {
        fun tool(root: File): ExternalYtDlp {
            // kept between runs when set, so yt-dlp is not downloaded every time
            val tools = (System.getenv("ABDM_YTDLP_TOOLS")?.let(::File) ?: File(root, "tools")).absoluteFile
            val installer = YtDlpInstaller(tools, { okhttp3.OkHttpClient() }, CoroutineScope(SupervisorJob()))
            return ExternalYtDlp(tools, {
                val (file, failure) = installer.findOrInstall()
                if (failure != null) throw failure
                listOf(file!!.path)
            })
        }
    }
}
