package ir.amirab.downloader.testutil

import ir.amirab.downloader.YtDlpEngineTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import java.io.File

/** The engine with a running yt-dlp download in a JVM of its own, to be killed hard. */
object YtDlpCrashWorker {
    fun start(root: File, link: String, log: File): Process = ProcessBuilder(
        File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"),
        "ir.amirab.downloader.testutil.YtDlpCrashWorker", root.path, link,
    ).redirectErrorStream(true).redirectOutput(log).start()

    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        val root = File(args[0])
        val fixture = EngineFixture(root, ytDlp = YtDlpEngineTest.tool(root)).boot()
        fixture.manager.resume(fixture.addYtDlp(args[1], "v.mp4"))
        awaitCancellation()
    }
}

object Sleeper {
    @JvmStatic
    fun main(args: Array<String>) = Thread.sleep(60_000)
}
