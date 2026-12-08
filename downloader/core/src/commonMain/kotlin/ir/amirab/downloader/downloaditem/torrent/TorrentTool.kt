package ir.amirab.downloader.downloaditem.torrent

import ir.amirab.downloader.exception.DownloadValidationException
import java.io.File
import java.io.IOException

/** [completed] bytes of the file [index] that are on the disk */
data class TorrentFileProgress(val index: Int, val length: Long, val completed: Long)

data class TorrentProgress(
    /** only the selected files */
    val files: List<TorrentFileProgress>,
    val downloadSpeed: Long,
    val uploadSpeed: Long,
    val connections: Int,
    val seeders: Int,
    /** aria2 checks the pieces that are already on the disk */
    val isChecking: Boolean,
)

/**
 * [folder]/[rootName] is where the torrent goes: its file, or its folder when it has several.
 * [speedLimit] is asked again while it downloads, 0 = no limit.
 */
class TorrentRequest(
    val torrent: ByteArray,
    val metainfo: TorrentMetainfo,
    val folder: File,
    val rootName: String,
    val selectedFiles: List<Int>?,
    val speedLimit: () -> Long,
)

/** MyIDM: torrents through an external program (aria2c, D-034) */
interface TorrentTool {
    /** the `.torrent` file of a magnet link, a web link or a file on this computer */
    suspend fun metadata(link: String): ByteArray

    /**
     * Returns when all selected files are complete. Seeding goes on in the background, within the limits of the settings.
     * Cancelling stops the transfer and keeps the files for the next run.
     */
    suspend fun download(request: TorrentRequest, onProgress: (TorrentProgress) -> Unit)

    /** ends seeding or anything else that still runs for this torrent in [folder] */
    suspend fun stop(infoHash: String, folder: File)
}

/** problems that do not get better by trying again */
sealed class TorrentException(message: String) : DownloadValidationException(message) {
    override fun isCritical() = true

    class NotAvailable(details: String? = null) : TorrentException(
        "aria2c was not found and could not be downloaded" + details?.let { " ($it)" }.orEmpty() +
                ". Put aria2c.exe into the app's system/tools folder and try again."
    )

    class BadTorrent(details: String) : TorrentException("This is not a usable torrent: $details")
    class Failed(message: String) : TorrentException(message)
}

/** no peers, tracker down, the metadata did not come in time: worth trying again later */
class TorrentTemporaryException(message: String) : IOException(message)
