package ir.amirab.downloader

import ir.amirab.downloader.testutil.CrashHarness
import ir.amirab.downloader.testutil.sha256
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Manual test against a real server on the internet. Skipped unless `ABDM_REAL_URL` is set.
 *
 * Environment:
 * - `ABDM_REAL_URL`     file to download
 * - `ABDM_REAL_SHA256`  expected hash (optional; without it only size and saved-state consistency are checked)
 * - `ABDM_REAL_DIR`     work folder (default: a temp folder); deleted afterwards unless `ABDM_REAL_KEEP=true`
 * - `ABDM_REAL_KILLS`   kill points as fractions, e.g. `0.25,0.5,0.75` (default)
 * - `ABDM_REAL_CONNECTIONS` connection count (default 8)
 *
 * PowerShell example:
 * ```
 * $env:ABDM_REAL_URL="https://proof.ovh.net/files/1Gb.dat"; .\gradlew.bat :downloader:core:desktopTest --tests "*RealDownloadKillTest*"
 * ```
 */
class RealDownloadKillTest {
    @Test
    fun realDownloadSurvivesHardKills() {
        val url = System.getenv("ABDM_REAL_URL")
        assumeTrue("ABDM_REAL_URL not set", !url.isNullOrBlank())
        val expectedSha = System.getenv("ABDM_REAL_SHA256")?.lowercase()?.takeIf { it.isNotBlank() }
        val kills = (System.getenv("ABDM_REAL_KILLS") ?: "0.25,0.5,0.75").split(",").map { it.trim().toDouble() }
        val connections = System.getenv("ABDM_REAL_CONNECTIONS") ?: "8"
        val root = System.getenv("ABDM_REAL_DIR")?.let { File(it) }
            ?: kotlin.io.path.createTempDirectory("abdm-real").toFile()
        root.mkdirs()
        val harness = CrashHarness(root)
        val name = url.substringAfterLast('/').substringBefore('?').ifBlank { "download.bin" }
        val began = System.nanoTime()
        try {
            var worker = harness.start("add", url, name, connections)
            assertTrue(worker.awaitStarted(), "worker did not start")
            // wait until the size is known
            val total = run {
                val deadline = System.currentTimeMillis() + 60_000
                var size = -1L
                while (System.currentTimeMillis() < deadline && size <= 0) {
                    size = harness.savedState()?.item?.contentLength ?: -1
                    Thread.sleep(200)
                }
                size
            }
            assertTrue(total > 0, "content length not known")
            println("REAL: $url size=$total connections=$connections")

            var last = 0L
            for ((i, point) in kills.withIndex()) {
                val reached = harness.awaitProgress((total * point).toLong(), 30 * 60_000, worker)
                worker.kill()
                val claimed = harness.verifySavedBytesOnDisk(null)
                val parts = harness.savedState()?.parts?.list?.size
                val secs = (System.nanoTime() - began) / 1e9
                println("REAL: kill #${i + 1} at ${"%.0f".format(secs)}s: saved $claimed / $total (${"%.1f".format(claimed * 100.0 / total)}%), parts=$parts, seen=$reached")
                assertTrue(claimed >= last, "progress went backwards")
                last = claimed
                worker = harness.start("resume")
                assertTrue(worker.awaitStarted(), "worker did not restart")
            }
            val result = worker.awaitResult()
            worker.process.waitFor(60, TimeUnit.SECONDS)
            val secs = (System.nanoTime() - began) / 1e9
            assertEquals("DONE", result)
            val file = harness.savedState()!!.file
            assertEquals(total, file.length())
            val sha = file.sha256()
            println("REAL: finished in ${"%.0f".format(secs)}s, avg ${"%.1f".format(total / secs / 1024 / 1024)} MB/s, sha256=$sha")
            if (expectedSha != null) assertEquals(expectedSha, sha, "sha256 mismatch")
        } finally {
            if (System.getenv("ABDM_REAL_KEEP") != "true") root.deleteRecursively()
        }
    }
}
