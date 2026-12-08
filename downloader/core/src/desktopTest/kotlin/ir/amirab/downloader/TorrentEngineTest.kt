package ir.amirab.downloader

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloadItem
import ir.amirab.downloader.testutil.EngineFixture
import ir.amirab.downloader.testutil.TorrentTestNet
import ir.amirab.downloader.torrent.ExternalAria2
import ir.amirab.downloader.torrent.TorrentSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Torrents with a real aria2c, a local tracker and a local seeder. Skipped without aria2c. */
class TorrentEngineTest {
    private lateinit var root: File
    private lateinit var net: TorrentTestNet
    private val fixtures = mutableListOf<EngineFixture>()
    private val tools = mutableListOf<ExternalAria2>()

    @BeforeTest
    fun setUp() {
        assumeTrue("aria2c not found", TorrentTestNet.findAria2() != null)
        root = Files.createTempDirectory("abdm-torrent-test").toFile().canonicalFile
        net = TorrentTestNet(root)
    }

    @AfterTest
    fun tearDown() {
        if (!::root.isInitialized) return
        tools.forEach { it.close() }
        net.close()
        fixtures.forEach { it.close() }
        root.deleteRecursively()
    }

    private fun tool(seedMinutes: Int = 0) = ExternalAria2(
        dataFolder = File(root, "aria2"),
        executable = { requireNotNull(TorrentTestNet.findAria2()) },
        settings = { TorrentSettings(seedMinutes = seedMinutes, enableDht = false) },
        fetch = { error("no web in this test") },
        metadataTimeout = 30.seconds,
        extraArguments = TorrentTestNet.localArguments(),
    ).also { tools += it }

    private suspend fun fixture(tool: ExternalAria2 = tool()) =
        EngineFixture(root, torrent = tool).also { fixtures += it }.boot()

    private suspend fun waitFor(what: String, condition: suspend () -> Boolean) {
        runCatching { withTimeout(60.seconds) { while (!condition()) delay(50.milliseconds) } }
            .onFailure { fail("not reached: $what") }
    }

    private fun assertCompleted(event: DownloadManagerEvents) {
        if (event is DownloadManagerEvents.OnJobCanceled) fail("cancelled: ${event.e}", event.e)
    }

    @Test
    fun selectedFilesUnderAnotherNameAndRemoveKeepsOtherFiles() = runBlocking {
        val made = net.makeTorrent("pack", listOf("a.bin" to 300_000, "sub/b.bin" to 500_001, "c.bin" to 200_000))
        net.seed(made)
        val f = fixture()
        val id = f.addTorrent(made.torrentFile.path, "renamed", selectedFiles = listOf(0, 1))
        assertCompleted(f.startAndAwait(id, 60.seconds))
        val out = File(f.downloadsFolder, "renamed")
        assertContentEquals(made.files.getValue("a.bin"), File(out, "a.bin").readBytes())
        assertContentEquals(made.files.getValue("sub/b.bin"), File(out, "sub/b.bin").readBytes())
        assertFalse(File(out, "c.bin").exists(), "an unselected file is left")
        assertFalse(File(f.downloadsFolder, "pack").exists(), "files under the torrent's own name")
        assertFalse(File(f.downloadsFolder, "pack.aria2").exists(), "control file left")
        val item = f.item(id) as TorrentDownloadItem
        assertEquals(DownloadStatus.Completed, item.status)
        assertEquals(800_001L, item.contentLength)
        assertEquals(made.metainfo.infoHash, item.infoHash)

        val other = File(out, "mine.txt").apply { writeText("not from the torrent") }
        f.manager.deleteDownload(id, alsoRemoveFile = { true })
        assertTrue(other.exists(), "a file that is not from the torrent was deleted")
        assertFalse(File(out, "a.bin").exists())
        assertFalse(File(out, "sub").exists())
    }

    @Test
    fun pauseInTheMiddleAndResume() = runBlocking {
        val made = net.makeTorrent("big.bin", listOf("big.bin" to 6_000_000), pieceLength = 256 * 1024)
        net.seed(made, uploadLimit = 1_000_000)
        val f = fixture()
        val id = f.addTorrent(made.torrentFile.path, "big.bin")
        f.manager.resume(id)
        waitFor("1 MB downloaded") { f.savedProgress(id) > 1_000_000 }
        f.manager.pause(id)
        waitFor("paused") { f.item(id).status == DownloadStatus.Paused }
        val saved = f.savedProgress(id)
        assertTrue(saved in 1_000_000 until 6_000_000, "saved progress $saved")
        assertTrue(File(f.downloadsFolder, "big.bin.aria2").exists(), "control file for the next run")
        assertCompleted(f.startAndAwait(id, 60.seconds))
        assertContentEquals(made.files.getValue("big.bin"), File(f.downloadsFolder, "big.bin").readBytes())
        assertFalse(File(f.downloadsFolder, "big.bin.aria2").exists())
    }

    @Test
    fun magnetLinkGetsItsFilesFromThePeers() = runBlocking {
        val made = net.makeTorrent("song.ogg", listOf("song.ogg" to 700_000))
        net.seed(made)
        val f = fixture()
        val tracker = java.net.URLEncoder.encode(net.announce, Charsets.UTF_8)
        val id = f.addTorrent("${made.magnet}&tr=$tracker", "song.ogg")
        assertCompleted(f.startAndAwait(id, 60.seconds))
        assertContentEquals(made.files.getValue("song.ogg"), File(f.downloadsFolder, "song.ogg").readBytes())
        assertTrue(File(root, "data/$id/meta.torrent").isFile, "the metadata is kept with the download")
    }

    @Test
    fun aria2KilledInTheMiddleIsStartedAgain() = runBlocking {
        val made = net.makeTorrent("iso.bin", listOf("iso.bin" to 5_000_000), pieceLength = 256 * 1024)
        net.seed(made, uploadLimit = 1_000_000)
        val tool = tool()
        val f = fixture(tool)
        val id = f.addTorrent(made.torrentFile.path, "iso.bin")
        val done = async { f.awaitTerminal(id, 90.seconds) }
        f.manager.resume(id)
        waitFor("1 MB downloaded") { f.savedProgress(id) > 1_000_000 }
        tool.close() // hard kill on Windows
        assertCompleted(done.await())
        assertContentEquals(made.files.getValue("iso.bin"), File(f.downloadsFolder, "iso.bin").readBytes())
    }

    @Test
    fun seedingTorrentCanBeDeletedWithItsFiles() = runBlocking {
        val made = net.makeTorrent("seed.bin", listOf("seed.bin" to 400_000))
        net.seed(made)
        val f = fixture(tool(seedMinutes = 5))
        val id = f.addTorrent(made.torrentFile.path, "seed.bin")
        assertCompleted(f.startAndAwait(id, 60.seconds))
        val out = File(f.downloadsFolder, "seed.bin")
        assertContentEquals(made.files.getValue("seed.bin"), out.readBytes())
        // Windows can't delete a file that the seeding aria2 still has open
        f.manager.deleteDownload(id, alsoRemoveFile = { true })
        assertFalse(out.exists(), "seeding was not stopped")
        assertFalse(File(f.downloadsFolder, "seed.bin.aria2").exists())
    }
}
