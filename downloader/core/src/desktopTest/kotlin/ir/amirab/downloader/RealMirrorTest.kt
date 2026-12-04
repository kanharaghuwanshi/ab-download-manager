package ir.amirab.downloader

import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.sha256
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes

/**
 * MyIDM: opt-in real-internet mirror test (uses traffic).
 * ABDM_MIRROR_URLS = "main mirror1 mirror2 ..." (same file), optional ABDM_MIRROR_SHA256, ABDM_MIRROR_CONNECTIONS.
 * The first link may also be a dead one, to see the failover.
 */
class RealMirrorTest {
    @Test
    fun realDownloadWithMirrors() = runBlocking<Unit> {
        val links = System.getenv("ABDM_MIRROR_URLS")?.split(Regex("\\s+"))?.filter { it.isNotBlank() }
        if (links.isNullOrEmpty() || links.size < 2) {
            println("RealMirrorTest skipped: set ABDM_MIRROR_URLS")
            return@runBlocking
        }
        val root = Files.createTempDirectory("abdm-real-mirror").toFile()
        val f = EngineFixture(root).boot()
        try {
            val connections = System.getenv("ABDM_MIRROR_CONNECTIONS")?.toIntOrNull() ?: 8
            val id = f.add(links.first(), "mirror-test.bin", connections = connections, mirrors = links.drop(1))
            val began = System.currentTimeMillis()
            val event = f.startAndAwait(id, 20.minutes)
            if (event is DownloadManagerEvents.OnJobCanceled) throw AssertionError("cancelled: ${event.e}", event.e)
            assertIs<DownloadManagerEvents.OnJobCompleted>(event)
            val out = f.outputFile(id)
            val hash = out.sha256()
            println("RealMirrorTest: ${out.length()} bytes in ${(System.currentTimeMillis() - began) / 1000} s, sha256=$hash")
            System.getenv("ABDM_MIRROR_SHA256")?.takeIf { it.isNotBlank() }?.let {
                assertEquals(it.lowercase(), hash)
            }
        } finally {
            f.close()
            root.deleteRecursively()
        }
    }
}
