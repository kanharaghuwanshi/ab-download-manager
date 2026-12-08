package ir.amirab.downloader.torrent

import ir.amirab.downloader.downloaditem.torrent.MagnetLink
import ir.amirab.downloader.downloaditem.torrent.TorrentException
import ir.amirab.downloader.downloaditem.torrent.TorrentFileProgress
import ir.amirab.downloader.downloaditem.torrent.TorrentLinks
import ir.amirab.downloader.downloaditem.torrent.TorrentMetainfo
import ir.amirab.downloader.downloaditem.torrent.TorrentProgress
import ir.amirab.downloader.downloaditem.torrent.TorrentRequest
import ir.amirab.downloader.downloaditem.torrent.TorrentTemporaryException
import ir.amirab.downloader.downloaditem.torrent.TorrentTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * [seedRatio]: stop seeding at this upload/download ratio; [seedMinutes]: or after this time, 0 = no seeding.
 * [maxUploadSpeed]: per torrent, 0 = no limit.
 * [extraTrackers]: announced to as well for public torrents and magnet links, never for private torrents. Many
 * networks block a torrent's own tracker, and the DHT of aria2 finds few peers (D-034).
 */
data class TorrentSettings(
    val seedRatio: Double = 1.0,
    val seedMinutes: Int = 30,
    val maxUploadSpeed: Long = 0,
    val enableDht: Boolean = true,
    val extraTrackers: List<String> = emptyList(),
) {
    /** only plain tracker addresses: a comma or a space would change what aria2 reads */
    fun trackerOption(): String? = extraTrackers
        .map { it.trim() }
        .filter { isTrackerUrl(it) }
        .distinct()
        .takeIf { it.isNotEmpty() }
        ?.joinToString(",")

    companion object {
        val DEFAULT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://open.stealth.si:80/announce",
        )

        fun isTrackerUrl(url: String): Boolean {
            if (url.length > 300 || url.any { it.isWhitespace() || it == ',' || it.code < 32 }) return false
            val scheme = url.substringBefore("://", "").lowercase()
            return scheme in setOf("udp", "http", "https") && url.length > scheme.length + 3
        }
    }
}

/**
 * MyIDM: [TorrentTool] with one aria2c for the whole app (D-034). It listens on 127.0.0.1 with a random secret and ends
 * itself when the app's process is gone (`--stop-with-process`). Everything about a torrent goes over JSON-RPC, nothing
 * from a link or a torrent becomes a command line argument.
 *
 * [dataFolder]: DHT routing table, metadata of magnet links, the log of aria2.
 * [fetch]: loads a `.torrent` from the web, through the app's proxy.
 * [extraArguments]: for tests (ports, no DHT).
 */
class ExternalAria2(
    private val dataFolder: File,
    private val executable: suspend () -> File,
    private val settings: () -> TorrentSettings,
    private val fetch: suspend (url: String) -> ByteArray,
    private val metadataTimeout: Duration = 3.minutes,
    private val extraArguments: List<String> = emptyList(),
) : TorrentTool {
    private class Daemon(val process: Process, val rpc: Aria2Rpc)

    private val daemonLock = Mutex()

    @Volatile
    private var daemon: Daemon? = null

    /** tasks of this app in aria2, by info hash and folder; seeding ones stay here until aria2 ends them */
    private val tasks = ConcurrentHashMap<String, String>()
    private val metadataLocks = ConcurrentHashMap<String, Mutex>()

    private val metadataFolder get() = File(dataFolder, "metadata")

    private suspend fun rpc(): Aria2Rpc = daemonLock.withLock {
        daemon?.takeIf { it.process.isAlive }?.let { return it.rpc }
        // tasks of a daemon that is gone are gone too
        tasks.clear()
        start().also { daemon = it }.rpc
    }

    private suspend fun start(): Daemon {
        val program = executable()
        dataFolder.mkdirs()
        var lastError: Exception? = null
        repeat(3) {
            val port = ServerSocket(0).use { it.localPort }
            val secret = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val log = File(dataFolder, "aria2.log")
            log.delete()
            val arguments = listOf(
                program.path,
                "--no-conf=true",
                "--enable-rpc=true",
                "--rpc-listen-all=false",
                "--rpc-listen-port=$port",
                "--rpc-secret=$secret",
                "--rpc-save-upload-metadata=false",
                "--rpc-max-request-size=64M",
                "--stop-with-process=${ProcessHandle.current().pid()}",
                "--quiet=true",
                "--log=${log.path}",
                "--log-level=warn",
                "--max-concurrent-downloads=1000",
                "--bt-detach-seed-only=true",
                "--continue=true",
                "--auto-save-interval=10",
                "--file-allocation=none",
                "--dht-file-path=${File(dataFolder, "dht.dat").path}",
                "--dht-file-path6=${File(dataFolder, "dht6.dat").path}",
                "--enable-dht=${settings().enableDht}",
                "--dht-entry-point=dht.transmissionbt.com:6881",
                "--bt-enable-lpd=false",
                "--follow-torrent=false",
            ) + extraArguments
            val process = ProcessBuilder(arguments)
                .directory(dataFolder)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            val rpc = Aria2Rpc(port, secret)
            val started = withTimeoutOrNull(10.seconds) {
                while (process.isAlive) {
                    try {
                        rpc.call("aria2.getVersion")
                        return@withTimeoutOrNull true
                    } catch (e: IOException) {
                        lastError = e
                        delay(100.milliseconds)
                    }
                }
                false
            } == true
            if (started) return Daemon(process, rpc)
            process.destroyForcibly()
            lastError = IOException("aria2c did not start: " + log.takeIf { it.isFile }?.readText()?.takeLast(500).orEmpty())
        }
        throw TorrentException.Failed(lastError?.message ?: "aria2c did not start")
    }

    /** ends aria2 now, e.g. in tests; the next call starts a new one */
    fun close() {
        daemon?.process?.let { process ->
            process.destroy()
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
        }
        daemon = null
        tasks.clear()
    }

    override suspend fun metadata(link: String): ByteArray = withContext(Dispatchers.IO) {
        TorrentLinks.localFile(link)?.let { file ->
            if (!file.isFile) throw TorrentException.Failed("${file.path} was not found")
            if (file.length() > MAX_TORRENT_FILE) throw TorrentException.BadTorrent("the file is too big")
            return@withContext file.readBytes()
        }
        val magnet = MagnetLink.parse(link)
        if (magnet == null) {
            val bytes = fetch(link)
            if (bytes.size > MAX_TORRENT_FILE) throw TorrentException.BadTorrent("the file is too big")
            return@withContext bytes
        }
        val cached = File(metadataFolder, "${magnet.infoHash}.torrent")
        metadataLocks.computeIfAbsent(magnet.infoHash) { Mutex() }.withLock {
            if (cached.isFile) return@withContext cached.readBytes()
            val temp = File(metadataFolder, "${magnet.infoHash}-${System.nanoTime()}")
            temp.mkdirs()
            try {
                magnetMetadata(link, magnet, temp)
                val saved = File(temp, "${magnet.infoHash}.torrent")
                if (!saved.isFile) throw TorrentTemporaryException("aria2 did not save the metadata")
                // only what can be read is kept
                TorrentMetainfo.parse(saved.readBytes())
                saved.renameTo(cached)
                cached.readBytes()
            } finally {
                temp.deleteRecursively()
            }
        }
    }

    private suspend fun magnetMetadata(link: String, magnet: MagnetLink, folder: File) {
        val rpc = rpc()
        val gid = rpc.callString(
            "aria2.addUri",
            JsonArray(listOf(JsonPrimitive(link))),
            Aria2Rpc.options(
                mapOf(
                    "dir" to folder.path,
                    "bt-metadata-only" to "true",
                    "bt-save-metadata" to "true",
                    "follow-torrent" to "false",
                ) + listOfNotNull(settings().trackerOption()?.let { "bt-tracker" to it })
            ),
        )
        var done = false
        try {
            val finished = withTimeoutOrNull(metadataTimeout) {
                var complete = false
                while (!complete) {
                    val status = rpc.tellStatus(gid, listOf("status", "errorCode", "errorMessage"))
                    when (status.text("status")) {
                        "complete" -> complete = true
                        "error" -> throw errorOf(status)
                        "removed" -> throw TorrentTemporaryException("the metadata download was removed")
                        else -> delay(500.milliseconds)
                    }
                }
                true
            }
            if (finished != true) {
                throw TorrentTemporaryException(
                    "No peer sent the file list of ${magnet.displayName ?: "this torrent"} within " +
                            "${metadataTimeout.inWholeMinutes} minutes."
                )
            }
            done = true
        } finally {
            withContext(NonCancellable) { removeTask(rpc, gid, stillRunning = !done) }
        }
    }

    override suspend fun download(request: TorrentRequest, onProgress: (TorrentProgress) -> Unit) {
        val meta = request.metainfo
        val key = keyOf(meta.infoHash, request.folder)
        stop(meta.infoHash, request.folder)
        val rpc = rpc()
        val settings = settings()
        var limit = request.speedLimit()
        val options = mutableMapOf<String, Any>(
            "dir" to request.folder.path,
            "check-integrity" to "true",
            "bt-hash-check-seed" to "true",
            "bt-remove-unselected-file" to "true",
            "seed-ratio" to String.format(Locale.ROOT, "%.2f", settings.seedRatio.coerceAtLeast(0.0)),
            "seed-time" to settings.seedMinutes.coerceAtLeast(0).toString(),
            "max-download-limit" to limit.toString(),
            "max-upload-limit" to settings.maxUploadSpeed.coerceAtLeast(0).toString(),
        )
        if (settings.seedMinutes <= 0) options["seed-time"] = "0"
        if (!meta.isPrivate) settings.trackerOption()?.let { options["bt-tracker"] = it }
        request.selectedFiles?.let { selected ->
            require(selected.isNotEmpty()) { "no file is selected" }
            options["select-file"] = selected.sorted().joinToString(",") { (it + 1).toString() }
        }
        if (request.rootName != meta.name) {
            // every file, also the unselected ones: aria2 writes parts of them where pieces overlap
            options["index-out"] = meta.files.map { file ->
                val path = if (meta.isMultiFile) "${request.rootName}/${file.pathString}" else request.rootName
                "${file.index + 1}=$path"
            }
        }
        request.folder.mkdirs()
        val gid = rpc.callString(
            "aria2.addTorrent",
            JsonPrimitive(Base64.getEncoder().encodeToString(request.torrent)),
            JsonArray(emptyList()),
            Aria2Rpc.options(options),
        )
        tasks[key] = gid
        var finished = false
        try {
            while (true) {
                val status = rpc.tellStatus(gid, STATUS_KEYS)
                when (status.text("status")) {
                    "complete" -> {
                        finished = true
                        tasks.remove(key, gid)
                        runCatching { rpc.call("aria2.removeDownloadResult", JsonPrimitive(gid)) }
                        // aria2 keeps it when only some files were selected
                        File(request.folder, "${meta.name}.aria2").delete()
                        return
                    }

                    "error" -> {
                        tasks.remove(key, gid)
                        runCatching { rpc.call("aria2.removeDownloadResult", JsonPrimitive(gid)) }
                        throw errorOf(status)
                    }

                    "removed" -> {
                        tasks.remove(key, gid)
                        throw TorrentTemporaryException("the torrent was stopped in aria2")
                    }
                }
                // without seeding aria2 is waited for: it lets go of the files and deletes its control file at "complete"
                if (status.text("seeder") == "true" && settings.seedMinutes > 0) {
                    // complete; aria2 seeds on and stays in [tasks] for stop()
                    finished = true
                    return
                }
                onProgress(progressOf(status))
                val newLimit = request.speedLimit()
                if (newLimit != limit) {
                    rpc.call(
                        "aria2.changeOption", JsonPrimitive(gid),
                        Aria2Rpc.options(mapOf("max-download-limit" to newLimit.toString())),
                    )
                    limit = newLimit
                }
                delay(1.seconds)
            }
        } finally {
            if (!finished) {
                withContext(NonCancellable) {
                    tasks.remove(key, gid)
                    removeTask(rpc, gid, stillRunning = true)
                }
            }
        }
    }

    override suspend fun stop(infoHash: String, folder: File) {
        val gid = tasks.remove(keyOf(infoHash, folder)) ?: return
        val current = daemon?.takeIf { it.process.isAlive } ?: return
        withContext(NonCancellable) { removeTask(current.rpc, gid, stillRunning = true) }
    }

    /** waits until aria2 has let go of the files and written its control file */
    private suspend fun removeTask(rpc: Aria2Rpc, gid: String, stillRunning: Boolean) {
        try {
            if (stillRunning) {
                try {
                    rpc.call("aria2.remove", JsonPrimitive(gid))
                } catch (_: Aria2RpcException) {
                    // already stopped
                }
                val removed = withTimeoutOrNull(10.seconds) {
                    while (rpc.tellStatus(gid, listOf("status")).text("status") in setOf("active", "waiting", "paused")) {
                        delay(100.milliseconds)
                    }
                    true
                }
                if (removed == null) runCatching { rpc.call("aria2.forceRemove", JsonPrimitive(gid)) }
            }
            rpc.call("aria2.removeDownloadResult", JsonPrimitive(gid))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // unknown GID: already gone
        }
    }

    private fun progressOf(status: JsonObject): TorrentProgress {
        val files = (status["files"] as? JsonArray).orEmpty().map { it.jsonObject }
            .filter { it.text("selected") == "true" }
            .map {
                TorrentFileProgress(
                    index = it.long("index").toInt() - 1,
                    length = it.long("length"),
                    completed = it.long("completedLength"),
                )
            }
        return TorrentProgress(
            files = files,
            downloadSpeed = status.long("downloadSpeed"),
            uploadSpeed = status.long("uploadSpeed"),
            connections = status.long("connections").toInt(),
            seeders = status.long("numSeeders").toInt(),
            isChecking = status["verifiedLength"] != null || status.text("verifyIntegrityPending") == "true",
        )
    }

    private fun errorOf(status: JsonObject): Exception {
        val code = status.text("errorCode")?.toIntOrNull() ?: 1
        val message = status.text("errorMessage")?.takeIf { it.isNotBlank() } ?: "aria2 error $code"
        return when (code) {
            // disk full, file exists, can't open/create/write a file or a folder
            9, 13, 15, 16, 17, 18 -> TorrentException.Failed(message)
            12 -> TorrentException.Failed("This torrent is already being downloaded by another item.")
            // the torrent itself is broken
            25, 26 -> TorrentException.BadTorrent(message)
            else -> TorrentTemporaryException(message)
        }
    }

    private fun keyOf(infoHash: String, folder: File) = "$infoHash|${folder.absoluteFile.normalize().path.lowercase()}"

    private companion object {
        const val MAX_TORRENT_FILE = 50L * 1024 * 1024
        val STATUS_KEYS = listOf(
            "status", "errorCode", "errorMessage", "seeder", "files", "downloadSpeed", "uploadSpeed",
            "connections", "numSeeders", "verifiedLength", "verifyIntegrityPending",
        )

        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.long(key: String) = text(key)?.toLongOrNull() ?: 0L
    }
}
