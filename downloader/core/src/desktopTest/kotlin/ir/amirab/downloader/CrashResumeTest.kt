package ir.amirab.downloader

import ir.amirab.downloader.testutil.CrashHarness
import ir.amirab.downloader.testutil.TestHttpServer
import ir.amirab.downloader.testutil.sha256
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hard-kills the engine process several times in the middle of a download, restarts it on the same data,
 * and checks that (1) every byte the saved part state claims is really on disk and correct, and
 * (2) the download finally completes with the right hash.
 */
class CrashResumeTest {
    private lateinit var server: TestHttpServer
    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        server = TestHttpServer().start()
        root = Files.createTempDirectory("abdm-crash-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        server.close()
        root.deleteRecursively()
    }

    @Test
    fun hardKillMidDownloadThenResume() {
        val size = 16 * 1024 * 1024
        val (url, spec) = server.addRandomFile("crash.bin", size)
        spec.bytesPerSecondPerConnection = 512 * 1024 // 4 connections -> about 8 s total
        val harness = CrashHarness(root)

        var worker = harness.start("add", url, "crash.bin", "4")
        assertTrue(worker.awaitStarted(), "worker did not start")

        var lastClaimed = 0L
        for ((index, point) in listOf(0.15, 0.40, 0.65).withIndex()) {
            harness.awaitProgress((size * point).toLong(), 60_000, worker)
            worker.kill()
            val claimed = harness.verifySavedBytesOnDisk { from, length ->
                spec.content.copyOfRange(from.toInt(), from.toInt() + length)
            }
            println("kill #${index + 1}: saved progress $claimed / $size")
            assertTrue(claimed >= lastClaimed, "progress went backwards")
            assertTrue(claimed < size, "download finished before the kill, make it slower")
            lastClaimed = claimed

            worker = harness.start("resume")
            assertTrue(worker.awaitStarted(), "worker did not restart")
        }
        spec.bytesPerSecondPerConnection = 0
        val result = worker.awaitResult()
        worker.process.waitFor(30, TimeUnit.SECONDS)
        assertEquals("DONE", result)

        val file = harness.savedState()!!.file
        assertEquals(size.toLong(), file.length())
        assertEquals(spec.content.sha256(), file.sha256())
    }
}
