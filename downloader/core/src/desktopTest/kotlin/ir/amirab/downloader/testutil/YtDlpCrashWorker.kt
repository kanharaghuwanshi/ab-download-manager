package ir.amirab.downloader.testutil

import ir.amirab.downloader.RealYtDlpTest
import ir.amirab.downloader.YtDlpEngineTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * The engine with a running yt-dlp download in a JVM of its own, to be killed hard. The first start adds the download,
 * later ones resume it. A format and a name ("real" mode) use the real yt-dlp.
 */
object YtDlpCrashWorker {
    fun start(root: File, link: String, log: File, format: String? = null, realName: String? = null): Process = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"),
        "ir.amirab.downloader.testutil.YtDlpCrashWorker", root.path, link, format.orEmpty(), realName.orEmpty(),
    ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log)).start()

    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val root = File(args[0])
        val realName = args.getOrNull(3)?.takeIf { it.isNotEmpty() }
        val tool = if (realName != null) RealYtDlpTest.tool(root) else YtDlpEngineTest.tool(root)
        val fixture = EngineFixture(root, ytDlp = tool).boot()
        val id = fixture.manager.getDownloadList().singleOrNull()?.id
            ?: fixture.addYtDlp(args[1], realName ?: "v.mp4", format = args.getOrNull(2)?.takeIf { it.isNotEmpty() })
        fixture.manager.resume(id)
        awaitCancellation()
    }
}

object Sleeper {
    @JvmStatic
    fun main(args: Array<String>) = Thread.sleep(60_000)
}
