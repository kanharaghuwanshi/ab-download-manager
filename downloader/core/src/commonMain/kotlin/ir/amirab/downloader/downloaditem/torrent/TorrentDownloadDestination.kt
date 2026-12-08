package ir.amirab.downloader.downloaditem.torrent

import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.destination.DownloadDestination
import ir.amirab.downloader.part.DownloadPart
import java.io.File

/**
 * MyIDM: aria2 writes the torrent itself into [outputFile] (a file, or a folder for several files).
 * Deleting removes only the files of the torrent, never anything else that may be in that folder.
 */
class TorrentDownloadDestination(
    outputFile: File,
    private val dataFolder: File,
    private val metainfo: () -> TorrentMetainfo?,
    private val stopTransfer: () -> Unit,
) : DownloadDestination(outputFile) {

    override fun onAllPartsCompleted(onProgressUpdate: (Int?) -> Unit) {
        // not super: its clean up would stop the seeding
        allPartsDownloaded = true
        updateLastModified()
    }

    /** the download is removed */
    override fun cleanUpJunkFiles() {
        stopTransfer()
        dataFolder.deleteRecursively()
    }

    override fun deleteOutputFile() {
        stopTransfer()
        deleteTorrentFiles(outputFile, metainfo())
    }

    override fun moveOutput(to: File) {
        // a running aria2 keeps the files open, the job pauses first
        super.moveOutput(to)
        val meta = metainfo() ?: return
        controlFileOf(outputFile.parentFile, meta).takeIf { it.exists() }?.renameTo(controlFileOf(to.parentFile, meta))
    }

    override fun getWriterFor(part: DownloadPart): DestWriter = error("aria2 writes the files itself")
    override fun canGetFileWriter() = false
    override suspend fun prepareFile(onProgressUpdate: (Int?) -> Unit) {}
    override suspend fun isDownloadedPartsIsValid() = true
    override fun flush() {}

    companion object {
        /** aria2 names it after the torrent, also when the files are renamed */
        fun controlFileOf(folder: File, metainfo: TorrentMetainfo) = File(folder, "${metainfo.name}.aria2")

        fun filesOf(root: File, metainfo: TorrentMetainfo): List<File> = metainfo.files.map { file ->
            if (metainfo.isMultiFile) file.path.fold(root) { parent, segment -> File(parent, segment) } else root
        }

        fun deleteTorrentFiles(root: File, metainfo: TorrentMetainfo?) {
            if (metainfo == null) {
                // the metadata never came: there can only be a single file
                if (root.isFile) root.delete()
                return
            }
            filesOf(root, metainfo).forEach { it.delete() }
            controlFileOf(root.parentFile, metainfo).delete()
            if (metainfo.isMultiFile) {
                // only folders that are empty now, from the deepest up to the torrent's folder
                metainfo.files.flatMap { file ->
                    (1 until file.path.size).map { file.path.take(it) }
                }.distinct().sortedByDescending { it.size }.forEach { path ->
                    val dir = path.fold(root) { parent, segment -> File(parent, segment) }
                    if (dir.list()?.isEmpty() == true) dir.delete()
                }
                if (root.list()?.isEmpty() == true) root.delete()
            }
        }
    }
}
