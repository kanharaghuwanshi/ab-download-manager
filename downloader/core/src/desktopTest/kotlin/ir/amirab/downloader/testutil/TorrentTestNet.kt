package ir.amirab.downloader.testutil

import com.sun.net.httpserver.HttpServer
import ir.amirab.downloader.downloaditem.torrent.Bencode
import ir.amirab.downloader.downloaditem.torrent.TorrentMetainfo
import ir.amirab.downloader.ytdlp.ToolFinder
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * A BitTorrent network on this computer: a tiny HTTP tracker and a seeding aria2c process, no DHT, nothing from outside.
 * The downloader under test finds the seeder through the tracker.
 */
class TorrentTestNet(private val root: File) : AutoCloseable {
    companion object {
        /** ABDM_ARIA2C, the PATH, or the copy the app has installed */
        fun findAria2(): File? = System.getenv("ABDM_ARIA2C")?.let(::File)?.takeIf { it.isFile }
            ?: ToolFinder.onPath("aria2c")
            ?: File(System.getProperty("user.home"), ".myidm/system/tools/aria2c.exe").takeIf { it.isFile }
            ?: File(System.getProperty("user.home"), ".abdm/system/tools/aria2c.exe").takeIf { it.isFile }

        fun freePort() = ServerSocket(0).use { it.localPort }

        /** for the downloader under test: only local peers */
        fun localArguments() = listOf(
            "--listen-port=${freePort()}",
            "--dht-listen-port=${freePort()}",
            "--enable-dht=false",
            "--enable-peer-exchange=false",
        )
    }

    private val aria2 = requireNotNull(findAria2()) { "aria2c not found" }
    private val peers = ConcurrentHashMap<String, MutableSet<Int>>()
    private val tracker = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/announce") { exchange ->
            val query = exchange.requestURI.rawQuery.orEmpty().split('&').associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
            val hash = URLDecoder.decode(query["info_hash"].orEmpty(), Charsets.ISO_8859_1)
            val port = query["port"]?.toIntOrNull() ?: 0
            val known = peers.computeIfAbsent(hash) { ConcurrentHashMap.newKeySet() }
            val compact = ByteBuffer.allocate(6 * known.size)
            known.filter { it != port }.forEach { compact.put(byteArrayOf(127, 0, 0, 1)).putShort(it.toShort()) }
            if (query["event"] != "stopped") known += port else known -= port
            val body = Bencode.encode(mapOf("interval" to 2, "peers" to compact.array().copyOf(compact.position())))
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    val announce = "http://127.0.0.1:${tracker.address.port}/announce"
    private val seeders = mutableListOf<Process>()

    class Made(val torrentFile: File, val bytes: ByteArray, val metainfo: TorrentMetainfo, val files: Map<String, ByteArray>) {
        val magnet get() = "magnet:?xt=urn:btih:${metainfo.infoHash}&dn=${metainfo.name}"
    }

    /** files with random content under seed/[name]; [files] = path to size; one entry named like the torrent = single file */
    fun makeTorrent(name: String, files: List<Pair<String, Int>>, pieceLength: Int = 64 * 1024): Made {
        val seedFolder = File(root, "seed").apply { mkdirs() }
        val single = files.size == 1 && files[0].first == name
        val contents = files.associate { (path, size) -> path to Random.nextBytes(size) }
        contents.forEach { (path, data) ->
            val file = if (single) File(seedFolder, name) else File(seedFolder, "$name/$path")
            file.parentFile.mkdirs()
            file.writeBytes(data)
        }
        val all = files.map { contents.getValue(it.first) }.fold(ByteArray(0)) { a, b -> a + b }
        val pieces = (all.indices step pieceLength).map {
            MessageDigest.getInstance("SHA-1").digest(all.copyOfRange(it, minOf(it + pieceLength, all.size)))
        }.fold(ByteArray(0)) { a, b -> a + b }
        val info = mutableMapOf<String, Any>("name" to name, "piece length" to pieceLength, "pieces" to pieces)
        if (single) info["length"] = all.size
        else info["files"] = files.map { (path, size) -> mapOf("path" to path.split('/'), "length" to size) }
        val bytes = Bencode.encode(mapOf("announce" to announce, "info" to info))
        val torrentFile = File(root, "$name.torrent").apply { writeBytes(bytes) }
        return Made(torrentFile, bytes, TorrentMetainfo.parse(bytes), contents)
    }

    /** [uploadLimit] bytes per second, so a test can catch the download in the middle */
    fun seed(made: Made, uploadLimit: Long = 0) {
        val process = ProcessBuilder(
            aria2.path, "--no-conf=true", "--quiet=true",
            "--dir=${File(root, "seed").path}",
            "--seed-ratio=0.0", "--check-integrity=true",
            "--enable-dht=false", "--bt-enable-lpd=false", "--enable-peer-exchange=false",
            "--listen-port=${freePort()}",
            "--max-upload-limit=$uploadLimit",
            "--stop-with-process=${ProcessHandle.current().pid()}",
            made.torrentFile.path,
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        seeders += process
    }

    fun stopSeeders() {
        seeders.forEach { it.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
        seeders.clear()
    }

    override fun close() {
        stopSeeders()
        tracker.stop(0)
    }
}
