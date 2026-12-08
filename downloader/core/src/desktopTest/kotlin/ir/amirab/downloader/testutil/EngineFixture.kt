package ir.amirab.downloader.testutil

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.DownloadSettings
import ir.amirab.downloader.DownloaderRegistry
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.connection.OkHttpHttpDownloaderClient
import ir.amirab.downloader.connection.UserAgentProvider
import ir.amirab.downloader.connection.proxy.AutoConfigurableProxyProvider
import ir.amirab.downloader.connection.proxy.NoopSystemProxySelectorProvider
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.db.DownloadListFileStorage
import ir.amirab.downloader.db.PartListFileStorage
import ir.amirab.downloader.db.TransactionalFileSaver
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloader
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloader
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloadItem
import ir.amirab.downloader.downloaditem.torrent.TorrentDownloader
import ir.amirab.downloader.downloaditem.torrent.TorrentTool
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloadItem
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpDownloader
import ir.amirab.downloader.downloaditem.ytdlp.YtDlpTool
import ir.amirab.downloader.media.MediaMuxer
import ir.amirab.downloader.part.RangedParts
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import ir.amirab.downloader.utils.OnDuplicateStrategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.File
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Wires a real [DownloadManager] (file-based DB, real OkHttp client, real destinations) in a folder,
 * the same way the desktop app does in `desktop/app/.../di/Di.kt`, minus the UI layers.
 * Creating a second fixture on the same [root] simulates an app restart.
 */
class EngineFixture(
    val root: File,
    private val mediaMuxer: MediaMuxer? = null,
    private val ytDlp: YtDlpTool? = null,
    private val torrent: TorrentTool? = null,
    val settings: DownloadSettings = DownloadSettings(
        defaultThreadCount = 8,
        minPartSize = 64 * 1024L,
        maxDownloadRetryCount = 3,
    ),
) {
    val downloadsFolder = File(root, "downloads").apply { mkdirs() }
    private val listFolder = File(root, "db/downloadlist").apply { mkdirs() }
    private val partsFolder = File(root, "db/parts").apply { mkdirs() }
    private val dataFolder = File(root, "data").apply { mkdirs() }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = Int.MAX_VALUE
            maxRequestsPerHost = Int.MAX_VALUE
        })
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()

    val client = OkHttpHttpDownloaderClient(
        okHttpClient,
        object : UserAgentProvider {
            // like the app's "custom user agent" setting; null = engine default (a Chrome UA)
            override fun getUserAgent(): String? = System.getenv("ABDM_TEST_USER_AGENT")?.takeIf { it.isNotBlank() }
        },
        object : ProxyStrategyProvider {
            override fun getProxyStrategyFor(url: String) = ProxyStrategy.Direct
        },
        NoopSystemProxySelectorProvider(),
        AutoConfigurableProxyProvider.NoOp(),
    )

    private val registry = DownloaderRegistry().apply {
        add(HttpDownloader(lazy { client }))
        add(HLSDownloader(lazy { client }, mediaMuxer))
        ytDlp?.let { add(YtDlpDownloader(it)) }
        torrent?.let { add(TorrentDownloader(it)) }
    }

    val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        serializersModule = SerializersModule {
            polymorphic(IDownloadItem::class) {
                subclass(HttpDownloadItem::class, HttpDownloadItem.serializer())
                subclass(HLSDownloadItem::class, HLSDownloadItem.serializer())
                subclass(YtDlpDownloadItem::class, YtDlpDownloadItem.serializer())
                subclass(TorrentDownloadItem::class, TorrentDownloadItem.serializer())
            }
            polymorphic(IDownloadCredentials::class) {
                subclass(HttpDownloadCredentials::class, HttpDownloadCredentials.serializer())
            }
        }
    }
    private val fileSaver = TransactionalFileSaver(json)
    val listDb = DownloadListFileStorage(listFolder, fileSaver)
    val partsDb = PartListFileStorage(partsFolder, fileSaver)

    val manager = DownloadManager(
        dlListDb = listDb,
        partListDb = partsDb,
        settings = settings,
        emptyFileCreator = EmptyFileCreator(
            diskStat = object : IDiskStat {
                override fun getRemainingSpace(path: File): Long = path.usableSpace
            },
            useSparseFile = { settings.useSparseFileAllocation },
        ),
        downloaderRegistry = registry,
        downloadDataFolder = dataFolder,
    )

    suspend fun boot(): EngineFixture {
        manager.boot()
        return this
    }

    suspend fun add(
        url: String,
        name: String,
        connections: Int? = null,
        speedLimit: Long = 0,
        mirrors: List<String>? = null,
    ): Long {
        return manager.addDownload(
            NewDownloadItemProps(
                downloadItem = HttpDownloadItem(
                    link = url,
                    id = -1,
                    folder = downloadsFolder.absolutePath,
                    name = name,
                    preferredConnectionCount = connections,
                    speedLimit = speedLimit,
                    mirrors = mirrors,
                ),
                extraConfig = null,
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                context = EmptyContext,
            )
        )
    }

    suspend fun addHls(credentials: HLSDownloadCredentials, name: String, connections: Int? = null): Long {
        return manager.addDownload(
            NewDownloadItemProps(
                downloadItem = HLSDownloadItem.createWithCredentials(
                    credentials = credentials,
                    id = -1,
                    folder = downloadsFolder.absolutePath,
                    name = name,
                    preferredConnectionCount = connections,
                ),
                extraConfig = null,
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                context = EmptyContext,
            )
        )
    }

    suspend fun addYtDlp(link: String, name: String, format: String? = null, speedLimit: Long = 0): Long {
        return manager.addDownload(
            NewDownloadItemProps(
                downloadItem = YtDlpDownloadItem(
                    id = -1,
                    folder = downloadsFolder.absolutePath,
                    name = name,
                    link = link,
                    selectedFormat = format,
                    speedLimit = speedLimit,
                ),
                extraConfig = null,
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                context = EmptyContext,
            )
        )
    }

    suspend fun addTorrent(link: String, name: String, selectedFiles: List<Int>? = null, speedLimit: Long = 0): Long {
        return manager.addDownload(
            NewDownloadItemProps(
                downloadItem = TorrentDownloadItem(
                    id = -1,
                    folder = downloadsFolder.absolutePath,
                    name = name,
                    link = link,
                    selectedFiles = selectedFiles,
                    speedLimit = speedLimit,
                ),
                extraConfig = null,
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                context = EmptyContext,
            )
        )
    }

    /** Starts [id] and waits until it completes or is cancelled (paused / error). */
    suspend fun startAndAwait(id: Long, timeout: Duration = 60.seconds): DownloadManagerEvents {
        return coroutineScope {
            val terminal = async(start = CoroutineStart.UNDISPATCHED) { awaitTerminal(id, timeout) }
            manager.resume(id)
            terminal.await()
        }
    }

    /** Starts listening for the terminal event of [id] right away (before the action that triggers it). */
    fun CoroutineScope.terminalAsync(id: Long, timeout: Duration = 60.seconds): Deferred<DownloadManagerEvents> =
        async(start = CoroutineStart.UNDISPATCHED) { awaitTerminal(id, timeout) }

    suspend fun awaitTerminal(id: Long, timeout: Duration = 60.seconds): DownloadManagerEvents {
        return withTimeout(timeout) {
            manager.listOfJobsEvents
                .filter { it.downloadItem.id == id }
                .first { it is DownloadManagerEvents.OnJobCompleted || it is DownloadManagerEvents.OnJobCanceled }
        }
    }

    suspend fun item(id: Long): IDownloadItem = requireNotNull(manager.dlListDb.getById(id))

    suspend fun outputFile(id: Long): File = item(id).let { File(it.folder, it.name) }

    suspend fun savedParts(id: Long): RangedParts? = partsDb.getParts(id) as? RangedParts

    suspend fun savedProgress(id: Long): Long = savedParts(id)?.list?.sumOf { it.howMuchProceed() } ?: 0L

    fun close() {
        okHttpClient.dispatcher.executorService.shutdown()
        okHttpClient.connectionPool.evictAll()
    }
}

fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

fun File.sha256(): String {
    val md = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}
